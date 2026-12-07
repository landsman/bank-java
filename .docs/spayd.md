# Printing a QR Platba (SPAYD)

`cz.insuit:spayd` builds the SPAYD string a Czech banking app reads to pre-fill a transfer, validates it against
the spec, and draws the QR code. Which code to print for which payer is in [payment QR codes](payment-qr.md).

```java
String spd = Spayd.build("CZ6508000000192000145399", new BigDecimal("450"), "CZK", "1234567890", "Kavárna Náměstí");
// SPD*1.0*ACC:CZ6508000000192000145399*AM:450.00*CC:CZK*X-VS:1234567890*MSG:KAVARNA NAMESTI
Spayd.pngDataUri(spd);              // for an <img> on a page; Spayd.png(spd) for the bytes
SpaydValidator.problems(anyString); // empty when it meets the spec
```

**`build` throws rather than return a string that breaks the spec.** A bank app cuts an over-long value to its
maximum and carries on, so a variable symbol of 11 digits would be paid as 10, and the payment would never match its
order. The validator is stricter than a reader on purpose: what a bank would cut is an error here. Each argument is
checked on its own first (`IllegalArgumentException`), so a `*` in a symbol or a currency cannot add a field, such as a
second account. The message is the exception: it is free text, so `build` cuts it at a word to 60 characters.

**Any ISO 4217 currency is a valid string, but only `CZK` is read by every bank.** `EUR` works where the payer's bank
supports it; one that ignores `CC` may fill in the amount as crowns. For a EUR payer, [payment QR codes](payment-qr.md)
says which code to print instead.

**In an e-mail, attach the PNG** and point the `<img>` at it (`cid:`). Gmail and Outlook do not show a `data:` image,
so `pngDataUri` is for a web page.

`symbols().variable()` of the [transaction](usage.md) the payment's e-mail turns into is the `X-VS` printed here.

## The format

SPAYD 1.0, unchanged since 2012. Specification: <https://qr-platba.cz/pro-vyvojare/specifikace-formatu/>
(read 2026-11-03; the page carries no date or version history). An online checker:
<https://qr-platba.cz/pro-vyvojare/validator/>, which does not publish its rules.

    SPD*1.0*ACC:CZ7603000000000076327632*AM:200.00*CC:CZK*X-VS:1234567890*MSG:CLOVEK V TISNI

- `SPD*1.0*`, then `KEY:value` fields separated by `*`; a trailing `*` is allowed.
- **ISO-8859-1.** Digits, `A-Z`, space and `$ % * + - . / :` keep the QR code in alphanumeric mode, which
  is denser; that is why `build` writes the message uppercase, without diacritics. Readers URL-decode a
  value, so `build` writes `*`, `%` and `+` in the message as `%2A`, `%25` and `%2B`, as the format's
  reference implementation does. `png` draws printable ASCII only: without an ECI header a reader guesses
  the encoding of anything else, and ZXing's own guesses UTF-8 for `ÀÉÍÓ`.
- No whitespace around `:` or `*`. A value may contain `:`, never a bare `*`.
- Unknown keys are vendor keys and start with `X-`.

| Key | Max | Format | Every Czech bank reads it |
|-----|-----|--------|---------------------------|
| `ACC` | 46 | IBAN, optionally `+BIC` — **required** | yes, one account |
| `ALT-ACC` | 93 | comma-separated `ACC` values, at most two recommended | no |
| `AM` | 10 | decimal, up to two places, dot — at most 9999999.99 | yes |
| `CC` | 3 | ISO 4217 | yes, CZK only for a domestic payment |
| `RF` | 16 | digits, the payee's reference | no |
| `RN` | 35 | payee name | no |
| `DT` | 8 | `YYYYMMDD`, due date | yes |
| `PT` | 3 | payment type; `IP` asks for an instant payment | no |
| `MSG` | 60 | message for the payee | yes |
| `CRC32` | 8 | `[A-F0-9]` | — |
| `NT` / `NTA` | 1 / 320 | `P` (phone) or `E` (e-mail) notification, and the number or address | no |
| `X-VS` `X-SS` `X-KS` | 10 | digits: variable, specific, constant symbol | yes |
| `X-PER` | 2 | 0–30, days to retry a failed payment | no |
| `X-ID` | 20 | the payer's own id | no |
| `X-URL` | 140 | a URL | no |

"Every Czech bank reads it" is the spec's own table 3; a key outside it may be ignored by some banks, so
nothing that matters can depend on one.

**CRC32** is optional. It is the CRC-32 of the canonical string: `SPD*1.0*`, then every other field sorted
by key and then by value, joined by `*`, written as eight uppercase hex digits. The page names neither
the CRC variant nor the case; standard CRC-32 (`java.util.zip.CRC32`) in uppercase is what `[A-F0-9]{8}`
allows.

**The QR code**: error correction level **M** for print. File type `application/x-shortpaymentdescriptor`,
extension `.spayd`.

## What the validator adds to the spec

The IBAN's check digits (ISO 13616, mod 97), a BIC's shape, `CC` against `java.util.Currency`, `DT` as a
real calendar date, and no key twice.

## Why not a library

- [spayd-java](https://github.com/spayd/spayd-java), the format authors' own: last commit 2016-06-11, no
  Gradle or Maven build, not on Maven Central, and it imports `com.sun.media.sound.InvalidFormatException`,
  a JDK-internal class. Its validator allows `RN` up to 40, and skips the IBAN check digit, the symbols,
  `X-PER`, CRC32 and repeated keys.
- `cz.geek:geek-spayd`: 0.2.0, released 2014-02-10, nothing since.
