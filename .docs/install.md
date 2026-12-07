# Installing

Two jars on this repository's [GitHub Packages](https://github.com/landsman?tab=packages&repo_name=bank-java):

| Artifact | For |
|----------|-----|
| `cz.insuit:bank-notifications` | reading a bank's notification e-mail, its DKIM verification included |
| `cz.insuit:spayd` | printing a QR Platba (SPAYD) for a bank transfer, from 0.1.6; brings ZXing |

Both need Java 21 or newer. `bank-notifications` brings Jakarta Mail, Angus Mail, Apache James jDKIM, dnsjava, jsoup and JSpecify with it.

**GitHub Packages asks for a token even for a public package.** A personal access token (classic) with the
`read:packages` scope is enough; keep it out of the build file.

## Gradle

```kotlin
repositories {
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/landsman/bank-java")
        credentials {
            username = providers.gradleProperty("gpr.user").get()
            password = providers.gradleProperty("gpr.key").get()
        }
    }
}

dependencies {
    implementation("cz.insuit:bank-notifications:0.1.7")
}
```

with `gpr.user` and `gpr.key` in `~/.gradle/gradle.properties`, not in the project.

## Maven

```xml
<repositories>
    <repository>
        <id>github-bank-java</id>
        <url>https://maven.pkg.github.com/landsman/bank-java</url>
    </repository>
</repositories>

<dependency>
    <groupId>cz.insuit</groupId>
    <artifactId>bank-notifications</artifactId>
    <version>0.1.7</version>
</dependency>
```

and in `~/.m2/settings.xml` a `<server>` with the same `id`, your GitHub user and the token.

## Which registry has which version

| Versions | Where |
|----------|-------|
| up to 0.1.4 | GitHub Packages |
| 0.1.5, 0.1.6 | [Maven Central](https://central.sonatype.com/artifact/cz.insuit/bank-notifications) only, no token needed |
| 0.1.7 on | GitHub Packages, while this project is over Central's monthly release size; Central again once it is not |

## Snapshots

None are published: only tags are. To try `main` before its next release, `make publish-local` in a checkout installs
the jar into `~/.m2` as the next `-SNAPSHOT`, where `mavenLocal()` finds it.
