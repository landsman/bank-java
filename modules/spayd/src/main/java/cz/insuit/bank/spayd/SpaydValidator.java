package cz.insuit.bank.spayd;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import org.jspecify.annotations.Nullable;

/**
 * Checks a QR Platba string against the SPAYD 1.0 specification,
 * <a href="https://qr-platba.cz/pro-vyvojare/specifikace-formatu/">qr-platba.cz</a>, and lists what is wrong with it.
 *
 * <p>Stricter than a bank app on purpose. The spec lets a reader cut an over-long value to its maximum and carry on,
 * but a QR code we print has to be read the same way by every bank. So a value that would be cut is an error here, and
 * so are an unknown key, a repeated key and an IBAN with a wrong check digit.
 *
 * <p>The messages are for a developer and a log line. A payer never sees them, and none carries an account number.
 */
public final class SpaydValidator {

    /** What breaks the spec, one sentence each; empty when nothing does. */
    public static List<String> problems(String spd) {
        if (!StandardCharsets.ISO_8859_1.newEncoder().canEncode(spd)) {
            return List.of("not ISO-8859-1");
        }
        String body = spd.endsWith("*") ? spd.substring(0, spd.length() - 1) : spd;
        List<String> parts = List.of(body.split("\\*", -1));
        if (parts.size() < 2 || !parts.get(0).equals("SPD") || !parts.get(1).equals("1.0")) {
            return List.of("does not start with SPD*1.0*");
        }
        List<String> problems = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 2; i < parts.size(); i++) {
            String field = parts.get(i);
            int colon = field.indexOf(':');
            String key = colon < 0 ? "" : field.substring(0, colon);
            String value = colon < 0 ? "" : field.substring(colon + 1);
            if (!KEY.matcher(key).matches()) {
                // Not the field itself: a malformed one may be an account number, and this goes to a log line.
                problems.add("field " + (i - 1) + " is not KEY:value");
                continue;
            }
            // A key the spec names, or the field's place: an unknown key may be an account number someone wrote there.
            String name = KNOWN_KEYS.contains(key) ? key : "field " + (i - 1);
            if (!seen.add(key)) {
                problems.add(name + " appears twice");
            } else if (value.isEmpty()) {
                problems.add(name + " is empty");
            } else if (isSpace(value.charAt(0)) || isSpace(value.charAt(value.length() - 1))) {
                problems.add(name + " has whitespace around its value");
            } else if (value.chars().anyMatch(c -> c < 0x20 || (c >= 0x7F && c <= 0x9F))) {
                problems.add(name + " has a control character");
            } else {
                String problem = fieldProblem(key, value);
                if (problem != null) {
                    problems.add(name + ": " + problem);
                }
            }
        }
        if (!seen.contains("ACC")) {
            problems.add("ACC is missing");
        }
        if (seen.contains("CRC32")) {
            String problem = crcProblem(parts);
            if (problem != null) {
                problems.add(problem);
            }
        }
        return problems;
    }

    private static @Nullable String fieldProblem(String key, String value) {
        return switch (key) {
            case "ACC" -> accountProblem(value);
            case "ALT-ACC" -> altAccountsProblem(value);
            case "AM" -> AMOUNT.matcher(value).matches() ? null : "not an amount up to 9999999.99";
            case "CC" -> CURRENCY.matcher(value).matches() && isCurrency(value) ? null : "not an ISO 4217 code";
            case "RF" -> digits(value, 16);
            case "RN" -> longerThan(value, 35);
            case "DT" -> isDate(value) ? null : "not a YYYYMMDD date";
            case "PT" -> longerThan(value, 3);
            case "MSG" -> longerThan(value, 60);
            case "CRC32" -> CRC.matcher(value).matches() ? null : "not 8 hex digits";
            case "NT" -> value.equals("P") || value.equals("E") ? null : "not P or E";
            case "NTA" -> longerThan(value, 320);
            case "X-VS", "X-SS", "X-KS" -> digits(value, 10);
            case "X-PER" -> {
                String digits = digits(value, 2);
                yield digits != null ? digits : Integer.parseInt(value) <= 30 ? null : "not 0 to 30 days";
            }
            case "X-ID" -> longerThan(value, 20);
            case "X-URL" -> longerThan(value, 140);
            default -> key.startsWith("X-") ? null : "unknown key";
        };
    }

    /** IBAN, optionally {@code +BIC}. The IBAN's check digits are verified (ISO 13616, mod 97). */
    private static @Nullable String accountProblem(String value) {
        int plus = value.indexOf('+');
        String iban = plus < 0 ? value : value.substring(0, plus);
        String bic = plus < 0 ? "" : value.substring(plus + 1);
        if (value.length() > 46) {
            return "longer than 46";
        }
        // Not the value itself: this message ends up in a log line, and an account number is the payee's.
        if (!IBAN.matcher(iban).matches() || !ibanChecksumHolds(iban)) {
            return "not a valid IBAN";
        }
        if (plus >= 0 && !BIC.matcher(bic).matches()) {
            return "what follows + is not a BIC";
        }
        return null;
    }

    private static @Nullable String altAccountsProblem(String value) {
        String tooLong = longerThan(value, 93);
        if (tooLong != null) {
            return tooLong;
        }
        for (String account : value.split(",", -1)) {
            String problem = accountProblem(account);
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    private static boolean ibanChecksumHolds(String iban) {
        String rearranged = iban.substring(4) + iban.substring(0, 4);
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < rearranged.length(); i++) {
            digits.append(Character.digit(rearranged.charAt(i), 36));
        }
        return new BigInteger(digits.toString()).mod(NINETY_SEVEN).equals(BigInteger.ONE);
    }

    /**
     * The spec's canonical form: the header, then every field but CRC32 sorted by key and then value, joined by
     * {@code *}; the CRC32 of that, in hex.
     */
    private static @Nullable String crcProblem(List<String> parts) {
        List<String> crcFields = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        for (String field : parts.subList(2, parts.size())) {
            (field.startsWith("CRC32:") ? crcFields : fields).add(field);
        }
        // A repeated CRC32 is already reported as a repeated key; there is no one value to compare.
        if (crcFields.size() != 1) {
            return null;
        }
        fields.sort(Comparator.comparing((String f) -> f.substring(0, Math.max(0, f.indexOf(':'))))
                .thenComparing(Comparator.naturalOrder()));
        String canonical = "SPD*" + parts.get(1) + "*" + String.join("*", fields);
        CRC32 crc = new CRC32();
        crc.update(canonical.getBytes(StandardCharsets.ISO_8859_1));
        String expected = String.format(Locale.ROOT, "%08X", crc.getValue());
        String stated = crcFields.get(0).substring("CRC32:".length());
        return stated.equals(expected) ? null : "CRC32 is " + stated + ", the content gives " + expected;
    }

    private static @Nullable String digits(String value, int max) {
        return value.length() <= max && value.chars().allMatch(c -> c >= '0' && c <= '9')
                ? null
                : "not up to " + max + " digits";
    }

    private static @Nullable String longerThan(String value, int max) {
        return value.length() > max ? "longer than " + max : null;
    }

    /** A space the spec's "no whitespace around a value" means, the no-break space ISO-8859-1 carries included. */
    private static boolean isSpace(char c) {
        return c <= 0x20 || c == 0xA0;
    }

    private static boolean isCurrency(String code) {
        try {
            Currency.getInstance(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isDate(String value) {
        if (value.length() != 8) {
            return false;
        }
        try {
            LocalDate.parse(value, DATE);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    // STRICT, so 20250231 is refused rather than read as the last day of February.
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> KNOWN_KEYS = Set.of(
            "ACC", "ALT-ACC", "AM", "CC", "RF", "RN", "DT", "PT", "MSG", "CRC32", "NT", "NTA", "X-VS", "X-SS", "X-KS",
            "X-PER", "X-ID", "X-URL");
    private static final Pattern KEY = Pattern.compile("[A-Z][A-Z0-9-]*");
    private static final Pattern AMOUNT = Pattern.compile("\\d{1,7}(\\.\\d{1,2})?");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern CRC = Pattern.compile("[0-9A-F]{8}");
    private static final Pattern IBAN = Pattern.compile("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}");
    private static final Pattern BIC = Pattern.compile("[A-Z]{6}[A-Z0-9]{2}([A-Z0-9]{3})?");
    private static final BigInteger NINETY_SEVEN = BigInteger.valueOf(97);

    private SpaydValidator() {}
}
