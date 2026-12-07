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
     * @param iban the payee's IBAN, optionally {@code +BIC}; spaces of any kind, dashes and zero-width marks are
     *     dropped, anything else is kept, so a character that does not belong fails the check digits rather than
     *     vanish
     * @param amount more than zero and at most 9999999.99, at most two decimal places, written with two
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
        // Before the amount is written out: 1E+30000000 would otherwise be a string of 30 million digits first.
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new IllegalArgumentException("amount is over 9999999.99");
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
        fields.add("ACC:" + withoutSeparators(iban));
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

    /**
     * A pasted IBAN without its separators: whitespace of any kind, dashes and zero-width marks. Everything else stays,
     * the {@code +} before a BIC included, so a stray character fails the check rather than shift the digits.
     */
    private static String withoutSeparators(String value) {
        StringBuilder kept = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            int type = Character.getType(c);
            if (!Character.isWhitespace(c)
                    && !Character.isSpaceChar(c)
                    && type != Character.DASH_PUNCTUATION
                    && type != Character.FORMAT) {
                kept.append(c);
            }
        }
        return kept.toString().toUpperCase(Locale.ROOT);
    }

    /**
     * Free text cut down to what every bank app shows the same way: no diacritics, uppercase ASCII, 60 characters
     * once escaped, cut at a word. Uppercase also keeps the QR code in its denser alphanumeric mode, unless the text
     * holds anything else, such as {@code ,} or {@code &}.
     *
     * <p>{@code *} (the separator), {@code %} (the escape) and {@code +} (a space to a reader that URL-decodes) are
     * written as {@code %2A}, {@code %25} and {@code %2B}, as the format's reference implementation, spayd-java, does.
     *
     * <p>Any whitespace, a no-break space included (Czech puts one after {@code U}, {@code v}, {@code a}), becomes one
     * plain space, and any dash, an en dash or an em dash, a plain {@code -}, so two words do not join. A letter with no
     * ASCII base, such as {@code Ł}, is dropped.
     */
    private static String toMessage(String text) {
        // NFKD, so a full-width letter, a ligature or m² keeps its ASCII form; the fraction slash in ½ becomes a slash.
        String plain = MARKS.matcher(
                        Normalizer.normalize(text, Normalizer.Form.NFKD).replace('\u2044', '/'))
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
            } else if (c > 0x20 && c <= 0x7E) {
                kept.append(c);
            }
        }
        String ascii = kept.toString();
        // Cut before escaping, so an escape is never split, and cut shorter while the escapes push it over.
        for (int max = MAX_MESSAGE; ; max--) {
            String escaped = escape(cutAtWord(ascii, max).trim());
            if (escaped.length() <= MAX_MESSAGE) {
                return escaped;
            }
        }
    }

    private static String escape(String text) {
        return text.replace("%", "%25").replace("*", "%2A").replace("+", "%2B");
    }

    /**
     * Over {@code max}, cut at the last space that fits, so a name does not end mid-word; a single word that long is
     * cut where it must be.
     */
    private static String cutAtWord(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int space = text.substring(0, max + 1).lastIndexOf(' ');
        return space > 0 ? text.substring(0, space) : text.substring(0, max);
    }

    /** As {@link #png(String, int)}, 320 pixels square. */
    public static byte[] png(String spd) {
        return png(spd, DEFAULT_SIZE);
    }

    /**
     * The QR code as a PNG, at error correction level M, which the spec asks for in print.
     *
     * <p>ASCII only, and no character set hint. Without an ECI header a reader guesses the encoding of anything past
     * ASCII, and ZXing's own guesses UTF-8 for {@code ÀÉÍÓ}; with one, every bank app would have to handle it. Every
     * string {@link #build} returns is ASCII.
     *
     * @throws IllegalArgumentException when {@code spd} holds anything but printable ASCII, or {@code size} is not
     *     positive
     */
    public static byte[] png(String spd, int size) {
        if (!spd.chars().allMatch(c -> c >= 0x20 && c <= 0x7E)) {
            throw new IllegalArgumentException("not printable ASCII, a reader may not read it back as this string");
        }
        if (size < 1) {
            throw new IllegalArgumentException("size is not positive");
        }
        Map<EncodeHintType, Object> hints =
                // No MARGIN: ZXing's default is the 4-module quiet zone the QR standard asks for, which spayd-java
                // keeps
                // too. A narrower one fails to scan next to text or on a dark background.
                Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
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
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999.99");
    private static final int DEFAULT_SIZE = 320;
    private static final int BLACK = 0xFF000000;
    private static final int WHITE = 0xFFFFFFFF;
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern VARIABLE_SYMBOL = Pattern.compile("[0-9]{1,10}");

    private Spayd() {}
}
