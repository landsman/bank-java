package cz.insuit.bank.spayd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SpaydValidatorTest {

    @Test
    void acceptsTheExamplesFromQrPlatbaCz() {
        // The validator page's example and the specification's, verbatim.
        assertEquals(
                List.of(),
                SpaydValidator.problems(
                        "SPD*1.0*ACC:CZ7603000000000076327632*AM:200.00*CC:CZK*X-VS:1234567890*MSG:CLOVEK V TISNI"));
        assertEquals(
                List.of(),
                SpaydValidator.problems(
                        "SPD*1.0*ACC:CZ5855000000001265098001+RZBCCZPP*AM:480.55*CC:CZK*RN:PETR DVORAK*DT:20121231*"));
    }

    @ParameterizedTest(name = "{1}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "SPD*1.0*AM:1.00                                                 | ACC is missing",
                "QR*1.0*ACC:CZ7603000000000076327632                             | does not start with SPD*1.0*",
                "SPD*1.0*ACC:CZ7603000000000076327633                            | ACC: not a valid IBAN",
                "SPD*1.0*ACC:CZ7603000000000076327632+XX                         | ACC: what follows + is not a BIC",
                "SPD*1.0*ACC:CZ7603000000000076327632*AM:10000000.00             | AM: not an amount up to 9999999.99",
                "SPD*1.0*ACC:CZ7603000000000076327632*AM:1,50                    | AM: not an amount up to 9999999.99",
                "SPD*1.0*ACC:CZ7603000000000076327632*CC:XYZ                     | CC: not an ISO 4217 code",
                "SPD*1.0*ACC:CZ7603000000000076327632*DT:20250231                | DT: not a YYYYMMDD date",
                "SPD*1.0*ACC:CZ7603000000000076327632*X-VS:12345678901           | X-VS: not up to 10 digits",
                "SPD*1.0*ACC:CZ7603000000000076327632*X-PER:31                   | X-PER: not 0 to 30 days",
                "SPD*1.0*ACC:CZ7603000000000076327632*X-PER:+5                   | X-PER: not up to 2 digits",
                "SPD*1.0*ACC:CZ7603000000000076327632*NT:S                       | NT: not P or E",
                "SPD*1.0*ACC:CZ7603000000000076327632*FOO:1                      | field 2: unknown key",
                "SPD*1.0*ACC:CZ7603000000000076327632*AM:1*AM:2                  | AM appears twice",
                "SPD*1.0*ACC:CZ7603000000000076327632*MSG:                       | MSG is empty",
                "SPD*1.0*ACC:CZ7603000000000076327632*MSG: X                     | MSG has whitespace around its value",
                "SPD*9.9*ACC:CZ7603000000000076327632                            | does not start with SPD*1.0*",
                "SPD*1.0*ACC:CZ7603000000000076327632**AM:1                      | field 2 is not KEY:value",
                "SPD*1.0*ACC:CZ7603000000000076327632*CRC32:00000000             | CRC32 is 00000000, the content gives F29E99CC",
                "SPD*1.0*ACC:CZ7603000000000076327632*CRC32:00000000*CRC32:00000000 | CRC32 appears twice",
                "SPD*1.0*ACC:CZ7603000000000076327632*ALT-ACC:CZ7603000000000076327632,CZ7603000000000076327632,CZ7603000000000076327632,CZ7603000000000076327632 | ALT-ACC: longer than 93",
            })
    void namesWhatBreaksTheSpec(String spd, String problem) {
        assertEquals(List.of(problem), SpaydValidator.problems(spd.trim()));
    }

    @Test
    void noMessageRepeatsAnAccountNumber() {
        for (String spd : List.of(
                "SPD*1.0*CZ7603000000000076327632",
                "SPD*1.0*acc:CZ7603000000000076327632",
                "SPD*1.0*ACC:CZ6508000000192000145399*CZ7603000000000076327632:X",
                "SPD*1.0*ACC:CZ6508000000192000145399*CZ7603000000000076327632:",
                "SPD*1.0*ACC:CZ6508000000192000145399*CZ7603000000000076327632:X*CZ7603000000000076327632:X",
                "SPD*1.0*ACC:CZ7603000000000076327632+19-2000145399/0800")) {
            for (String problem : SpaydValidator.problems(spd)) {
                assertFalse(problem.contains("2000145399") || problem.contains("76327632"), problem);
            }
        }
    }

    @Test
    void aNoBreakSpaceAroundAValueAndAControlCharacterAreRefused() {
        String acc = "SPD*1.0*ACC:CZ7603000000000076327632*MSG:";
        assertEquals(List.of("MSG has whitespace around its value"), SpaydValidator.problems(acc + "A\u00A0"));
        assertEquals(List.of("MSG has a control character"), SpaydValidator.problems(acc + "A\nB"));
        assertEquals(List.of("MSG has a control character"), SpaydValidator.problems(acc + "A\u0085B"));
    }

    @Test
    void refusesWhatIso88591CannotCarry() {
        assertEquals(List.of("not ISO-8859-1"), SpaydValidator.problems("SPD*1.0*ACC:CZ7603000000000076327632*MSG:☕"));
    }

    @Test
    void aCrc32OverTheSortedFieldsIsAcceptedWhereverItStands() {
        String problem = SpaydValidator.problems("SPD*1.0*ACC:CZ7603000000000076327632*CRC32:00000000")
                .get(0);
        String crc = problem.substring(problem.length() - 8);
        assertTrue(SpaydValidator.problems("SPD*1.0*CRC32:" + crc + "*ACC:CZ7603000000000076327632")
                .isEmpty());
    }
}
