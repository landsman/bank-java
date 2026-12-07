# Installing

One jar, on [Maven Central](https://central.sonatype.com/artifact/cz.insuit/bank-notifications), so no repository
block or token is needed:

| Artifact | For |
|----------|-----|
| `cz.insuit:bank-notifications` | reading a bank's notification e-mail, its DKIM verification included |
| `cz.insuit:spayd` | printing a QR Platba (SPAYD) for a bank transfer, from 0.1.6; brings ZXing |

Both need Java 21 or newer. `bank-notifications` brings Jakarta Mail, Angus Mail, Apache James jDKIM, dnsjava, jsoup and JSpecify with it.

## Gradle

```kotlin
dependencies {
    implementation("cz.insuit:bank-notifications:0.1.5")
}
```

## Maven

```xml
<dependency>
    <groupId>cz.insuit</groupId>
    <artifactId>bank-notifications</artifactId>
    <version>0.1.5</version>
</dependency>
```

## Older versions

0.1.4 and earlier are only on this repository's
[GitHub Packages](https://github.com/landsman?tab=packages&repo_name=bank-java), which asks for a token with the
`read:packages` scope even for a public package. The
[previous version of this page](https://github.com/landsman/bank-java/blob/0fa0280/.docs/install.md) shows the
repository block that needs.

## Snapshots

None are published: only tags are. To try `main` before its next release, `make publish-local` in a checkout installs
the jar into `~/.m2` as the next `-SNAPSHOT`, where `mavenLocal()` finds it.
