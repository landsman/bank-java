package cz.insuit.bank.spayd;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.jspecify.annotations.Nullable;

/**
 * QR Platba: the SPAYD 1.0 string a Czech banking app reads to pre-fill a bank transfer, and the QR code that carries
 * it. The format is in {@code .docs/spayd.md}.
 *
 * <p>Every string {@link #build} returns has passed {@link SpaydValidator}. A bank app cuts an over-long value and
 * carries on, so a string we got wrong would be a payment that never matches its order; it throws here instead of
 * being printed. The message is the one exception: it is cut to fit on purpose, see {@link #build}.
 */
public final class Spayd {

    /**
     * A SPAYD string for a transfer.
     *
     * <p>Each argument is checked on its own before the fields are joined, so none can carry a {@code *} and add a
     * field of its own, such as a second account.
     *
     * @param iban the payee's IBAN; anything but ASCII letters and digits is dropped, so spaces of any kind and dashes
     *     do not matter
     * @param amount more than zero, at most two decimal places, written with two
     * @param currencyCode ISO 4217 in uppercase, {@code CZK} for a payment every Czech bank reads
     * @param variableSymbol up to 10 digits, or {@code null} or blank for none
     * @param message the payee name or text for the payer's statement, cut to what every bank shows the same way, or
     *     {@code null} for none
     * @throws IllegalArgumentException when an argument cannot make a string every bank reads as meant: an amount
     *     rounding would change, a variable symbol a bank would cut, an IBAN whose check digits fail
     */
    public static String build(
            String iban,
            BigDecimal amount,
            String currencyCode,
            @Nullable String variableSymbol,
            @Nullable String message) {
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount is not more than zero");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("amount has more than two decimal places");
        }
        if (!CURRENCY.matcher(currencyCode).matches()) {
            throw new IllegalArgumentException("currency is not three uppercase letters");
        }
        String symbol = variableSymbol == null || variableSymbol.isBlank() ? null : variableSymbol;
        if (symbol != null && !VARIABLE_SYMBOL.matcher(symbol).matches()) {
            throw new IllegalArgumentException("variable symbol is not 1 to 10 digits");
        }
        List<String> fields = new ArrayList<>();
        fields.add("ACC:" + lettersAndDigits(iban));
        // A plain decimal with two places and a dot, never grouped or in exponent form; exact after the check above.
        fields.add("AM:" + amount.setScale(2).toPlainString());
        fields.add("CC:" + currencyCode);
        if (symbol != null) {
            fields.add("X-VS:" + symbol);
        }
        if (message != null) {
            String text = toMessage(message);
            if (!text.isBlank()) {
                fields.add("MSG:" + text);
            }
        }
        String spd = "SPD*1.0*" + String.join("*", fields);
        List<String> problems = SpaydValidator.problems(spd);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(
                    "QR Platba string breaks the SPAYD spec: " + String.join("; ", problems));
        }
        return spd;
    }

    /** Uppercase ASCII letters and digits only: what a pasted IBAN keeps of its spaces, dashes and zero-width marks. */
    private static String lettersAndDigits(String value) {
        StringBuilder kept = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 128 && Character.isLetterOrDigit(c)) {
                kept.append(Character.toUpperCase(c));
            }
        }
        return kept.toString();
    }

    /**
     * Free text cut down to what every bank app shows the same way: no diacritics, uppercase ASCII, no {@code *} (the
     * separator) or {@code %} (the escape), 60 characters, cut at a word. Uppercase also keeps the QR code in its
     * denser alphanumeric mode, unless the text holds anything else, such as {@code ,} or {@code &}.
     *
     * <p>Any whitespace, a no-break space included (Czech puts one after {@code U}, {@code v}, {@code a}), becomes one
     * plain space, and any dash, an en dash or an em dash, a plain {@code -}, so two words do not join. A letter with no
     * ASCII base, such as {@code Ł}, is dropped.
     */
    private static String toMessage(String text) {
        String plain = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD))
                .replaceAll("")
                .toUpperCase(Locale.ROOT);
        StringBuilder kept = new StringBuilder(plain.length());
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                // One space for a run, also where a dropped character stood between two.
                if (!kept.isEmpty() && kept.charAt(kept.length() - 1) != ' ') {
                    kept.append(' ');
                }
            } else if (Character.getType(c) == Character.DASH_PUNCTUATION) {
                kept.append('-');
            } else if (c > 0x20 && c <= 0x7E && c != '*' && c != '%') {
                kept.append(c);
            }
        }
        return cutAtWord(kept.toString()).trim();
    }

    /**
     * Over {@link #MAX_MESSAGE}, cut at the last space that fits, so a name does not end mid-word; a single word that
     * long is cut where it must be.
     */
    private static String cutAtWord(String text) {
        if (text.length() <= MAX_MESSAGE) {
            return text;
        }
        int space = text.substring(0, MAX_MESSAGE + 1).lastIndexOf(' ');
        return space > 0 ? text.substring(0, space) : text.substring(0, MAX_MESSAGE);
    }

    /** As {@link #png(String, int)}, 320 pixels square. */
    public static byte[] png(String spd) {
        return png(spd, DEFAULT_SIZE);
    }

    /**
     * The QR code as a PNG, at error correction level M, which the spec asks for in print.
     *
     * <p>No character set hint: ISO-8859-1 is already QR's default for byte mode, and naming it makes ZXing write an
     * ECI header that changes no byte and that every reader then has to handle.
     *
     * @throws IllegalArgumentException when {@code spd} holds a character ISO-8859-1 cannot carry, which ZXing would
     *     otherwise print as {@code ?}, or {@code size} is not positive
     */
    public static byte[] png(String spd, int size) {
        if (!StandardCharsets.ISO_8859_1.newEncoder().canEncode(spd)) {
            throw new IllegalArgumentException("not ISO-8859-1, the QR code would not read back as this string");
        }
        if (size < 1) {
            throw new IllegalArgumentException("size is not positive");
        }
        Map<EncodeHintType, Object> hints =
                Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 1);
        try {
            BitMatrix matrix = new QRCodeWriter().encode(spd, BarcodeFormat.QR_CODE, size, size, hints);
            // Drawn here rather than by zxing:javase, whose MatrixToImageWriter is this loop and which would bring a
            // command-line parser and an imaging plugin to every caller.
            BufferedImage image =
                    new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    image.setRGB(x, y, matrix.get(x, y) ? BLACK : WHITE);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "png", out)) {
                throw new IllegalStateException("this JDK has no PNG writer");
            }
            return out.toByteArray();
        } catch (WriterException e) {
            // Only a string too long for any QR code gets here; one build returned never is.
            throw new IllegalArgumentException("does not fit a QR code", e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** As {@link #pngDataUri(String, int)}, 320 pixels square. */
    public static String pngDataUri(String spd) {
        return pngDataUri(spd, DEFAULT_SIZE);
    }

    /** {@link #png} as a {@code data:} URI for an {@code <img>}, so the page makes no request of its own for it. */
    public static String pngDataUri(String spd, int size) {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(png(spd, size));
    }

    private static final int MAX_MESSAGE = 60;
    private static final int DEFAULT_SIZE = 320;
    private static final int BLACK = 0xFF000000;
    private static final int WHITE = 0xFFFFFFFF;
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern VARIABLE_SYMBOL = Pattern.compile("[0-9]{1,10}");

    private Spayd() {}
}
