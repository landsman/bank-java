package cz.insuit.bank.spayd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SpaydTest {

    private static final String IBAN = "CZ6508000000192000145399";

    @Test
    void buildsACanonicalString() {
        assertEquals(
                "SPD*1.0*ACC:CZ6508000000192000145399*AM:450.00*CC:CZK*X-VS:1234567890*MSG:KAVARNA NAMESTI",
                Spayd.build(IBAN, new BigDecimal("450"), "CZK", "1234567890", "Kavarna Namesti"));
    }

    @Test
    void aEurPaymentIsPrinted() {
        assertEquals(
                "SPD*1.0*ACC:CZ6508000000192000145399*AM:12.30*CC:EUR",
                Spayd.build(IBAN, new BigDecimal("12.3"), "EUR", null, null));
    }

    @Test
    void amountHasTwoDecimalPlaces() {
        assertTrue(Spayd.build(IBAN, new BigDecimal("12.5"), "CZK", "1", "x").contains("*AM:12.50*"));
    }

    @Test
    void anAmountWithAThirdDecimalIsRefusedNotRounded() {
        assertThrows(
                IllegalArgumentException.class, () -> Spayd.build(IBAN, new BigDecimal("12.345"), "CZK", "1", "x"));
    }

    @Test
    void trailingZerosPastTwoPlacesAreNotAThirdDecimal() {
        assertTrue(Spayd.build(IBAN, new BigDecimal("12.500"), "CZK", "1", "x").contains("*AM:12.50*"));
    }

    @Test
    void messageLosesDiacriticsAndNonAsciiAndEscapesTheSeparator() {
        String spd = Spayd.build(IBAN, BigDecimal.TEN, "CZK", "42", "Kavárna* Náměstí ☕");
        assertEquals("KAVARNA%2A NAMESTI", msg(spd));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u00A0", "\u202F", "\t", "\n", "  ", " \u2615 "})
    void anyWhitespaceBetweenWordsIsOneSpace(String between) {
        assertEquals(
                "KAVARNA U ZLATEHO",
                msg(Spayd.build(IBAN, BigDecimal.ONE, "CZK", null, "Kavárna U" + between + "Zlatého")));
    }

    @Test
    void theSeparatorTheEscapeAndThePlusAreEscapedLikeTheReferenceImplementation() {
        assertEquals(
                "50%25 SLEVA C%2BC 2%2A3", msg(Spayd.build(IBAN, BigDecimal.ONE, "CZK", null, "50% sleva C+C 2*3")));
    }

    @Test
    void escapesCountTowardsSixtyAndAreNeverSplit() {
        String spd = Spayd.build(IBAN, BigDecimal.ONE, "CZK", null, "%".repeat(30));
        assertEquals("%25".repeat(20), msg(spd));
    }

    @Test
    void aDashStaysADash() {
        assertEquals("PRAHA-BRNO", msg(Spayd.build(IBAN, BigDecimal.ONE, "CZK", null, "Praha\u2013Brno")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1*ALT-ACC:CZ7603000000000076327632", "1*MSG:JINY PRIJEMCE", " 123 ", "12a"})
    void aVariableSymbolCannotAddAField(String symbol) {
        assertThrows(IllegalArgumentException.class, () -> Spayd.build(IBAN, BigDecimal.ONE, "CZK", symbol, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CZK*DT:20991231", "czk", "CZ"})
    void aCurrencyCannotAddAField(String currency) {
        assertThrows(IllegalArgumentException.class, () -> Spayd.build(IBAN, BigDecimal.ONE, currency, null, null));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "CZ65 0800 0000 1920 0014 5399",
                "CZ65\u00A00800\u202F0000-1920\u200B00145399",
                "cz6508000000192000145399"
            })
    void anIbanKeepsOnlyItsLettersAndDigits(String iban) {
        assertEquals(
                "SPD*1.0*ACC:CZ6508000000192000145399*AM:1.00*CC:CZK",
                Spayd.build(iban, BigDecimal.ONE, "CZK", null, null));
    }

    @Test
    void anIbanKeepsItsBic() {
        assertEquals(
                "SPD*1.0*ACC:CZ6508000000192000145399+GIBACZPX*AM:1.00*CC:CZK",
                Spayd.build(IBAN + "+gibaczpx", BigDecimal.ONE, "CZK", null, null));
    }

    @ParameterizedTest
    // Each one, dropped as letters and digits were dropped before, joins a valid IBAN that mod 97 can still pass.
    @ValueSource(
            strings = {"CZ0530300000009668805482+AIRACZPP!", "CZ65\uFF100800000019200014539", "CZ65*0800000019200014539"
            })
    void aCharacterThatDoesNotBelongInAnIbanIsRefused(String iban) {
        assertThrows(IllegalArgumentException.class, () -> Spayd.build(iban, BigDecimal.ONE, "CZK", null, null));
    }

    @Test
    void aHugeAmountIsRefusedBeforeItIsWrittenOut() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Spayd.build(IBAN, new BigDecimal("1E+30000000"), "CZK", null, null));
    }

    @Test
    void aMessageKeepsTheAsciiFormOfCompatibilityCharacters() {
        assertEquals(
                "ABC 50 M2 1/2 FILE...",
                msg(Spayd.build(
                        IBAN, BigDecimal.ONE, "CZK", null, "\uFF21\uFF22\uFF23 50 m\u00B2 \u00BD \uFB01le\u2026")));
    }

    @Test
    void anIbanThatFailsNamesNoAccountNumber() {
        var e = assertThrows(
                IllegalArgumentException.class,
                () -> Spayd.build("CZ6508000000192000145398", BigDecimal.ONE, "CZK", null, null));
        assertFalse(String.valueOf(e.getMessage()).contains("192000145398"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1"})
    void anAmountOfZeroOrLessIsRefused(String amount) {
        assertThrows(
                IllegalArgumentException.class, () -> Spayd.build(IBAN, new BigDecimal(amount), "CZK", null, null));
    }

    @Test
    void aStringPastAsciiIsNotDrawn() {
        assertThrows(IllegalArgumentException.class, () -> Spayd.png("SPD*1.0*ACC:" + IBAN + "*MSG:K\u010D"));
        // ISO-8859-1, but a reader without an ECI header guesses UTF-8 for it.
        assertThrows(
                IllegalArgumentException.class,
                () -> Spayd.png("SPD*1.0*ACC:" + IBAN + "*MSG:\u00C0\u00C9\u00CD\u00D3"));
    }

    @Test
    void aLongMessageIsCutAtTheLastWordThatFits() {
        String name = "Kavárna a pražírna U Zlatého kohouta na Malostranském náměstí v Praze";
        assertEquals(
                "KAVARNA A PRAZIRNA U ZLATEHO KOHOUTA NA MALOSTRANSKEM",
                msg(Spayd.build(IBAN, BigDecimal.ONE, "CZK", null, name)));
    }

    @Test
    void oneWordOverSixtyIsCutAtSixty() {
        assertEquals("A".repeat(60), msg(Spayd.build(IBAN, BigDecimal.ONE, "CZK", null, "A".repeat(70))));
    }

    @Test
    void aVariableSymbolABankWouldCutIsRefused() {
        assertThrows(
                IllegalArgumentException.class, () -> Spayd.build(IBAN, BigDecimal.TEN, "CZK", "12345678901", "x"));
    }

    @Test
    void anAmountTheSpecWouldCutIsRefused() {
        assertThrows(
                IllegalArgumentException.class, () -> Spayd.build(IBAN, new BigDecimal("10000000"), "CZK", "1", "x"));
    }

    @Test
    void anIbanWithAWrongCheckDigitIsRefused() {
        assertThrows(
                IllegalArgumentException.class,
                () -> Spayd.build("CZ7603000000000076327633", BigDecimal.TEN, "CZK", "1", "x"));
    }

    @Test
    void blankSymbolAndMessageAreOmitted() {
        assertEquals(
                "SPD*1.0*ACC:CZ6508000000192000145399*AM:10.00*CC:CZK",
                Spayd.build(IBAN, BigDecimal.TEN, "CZK", " ", ""));
    }

    @Test
    void theQrCodeReadsBackAsTheStringAtLevelM() throws Exception {
        String spd = Spayd.build(IBAN, new BigDecimal("450"), "CZK", "1234567890", "Kavárna");
        Result result = decode(Spayd.png(spd));
        assertEquals(spd, result.getText());
        assertEquals("M", result.getResultMetadata().get(ResultMetadataType.ERROR_CORRECTION_LEVEL));
    }

    @Test
    void aMessageInByteModeCarriesNoEciHeader() throws Exception {
        String spd = Spayd.build(IBAN, new BigDecimal("450"), "CZK", "1234567890", "Café & Co, s.r.o.");
        Result result = decode(Spayd.png(spd));
        assertEquals(spd, result.getText());
        // ]Q1 is a QR code without ECI; ]Q2 would mean one was written.
        assertEquals("]Q1", result.getResultMetadata().get(ResultMetadataType.SYMBOLOGY_IDENTIFIER));
    }

    @Test
    void theQuietZoneIsFourModules() throws Exception {
        var image = ImageIO.read(
                new ByteArrayInputStream(Spayd.png(Spayd.build(IBAN, BigDecimal.ONE, "CZK", "1234567890", "Kavarna"))));
        // The top-left finder pattern starts the first black row: 7 modules of black, after the quiet zone.
        int top = 0;
        while (firstBlack(image, top) < 0) {
            top++;
        }
        int left = firstBlack(image, top);
        int run = 0;
        while (isBlack(image, left + run, top)) {
            run++;
        }
        // At least 4: ZXing adds what is left over when the size does not divide into whole modules.
        assertTrue(left >= 4 * run / 7, left + " px of quiet zone, a module is " + run / 7.0);
        assertEquals(left, top);
    }

    private static int firstBlack(BufferedImage image, int y) {
        for (int x = 0; x < image.getWidth(); x++) {
            if (isBlack(image, x, y)) {
                return x;
            }
        }
        return -1;
    }

    private static boolean isBlack(BufferedImage image, int x, int y) {
        return (image.getRGB(x, y) & 0xFFFFFF) == 0;
    }

    @Test
    void theDataUriIsThePng() {
        String spd = Spayd.build(IBAN, BigDecimal.TEN, "CZK", null, null);
        assertTrue(Spayd.pngDataUri(spd).startsWith("data:image/png;base64,iVBOR"));
        assertFalse(spd.contains("MSG"));
    }

    private static String msg(String spd) {
        String after = spd.substring(spd.indexOf("MSG:") + 4);
        int star = after.indexOf('*');
        return star < 0 ? after : after.substring(0, star);
    }

    private static Result decode(byte[] png) throws Exception {
        var image = ImageIO.read(new ByteArrayInputStream(png));
        return new MultiFormatReader()
                .decode(
                        new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image))),
                        Map.of(DecodeHintType.PURE_BARCODE, true));
    }
}
