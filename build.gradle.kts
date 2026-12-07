import com.vanniktech.maven.publish.DeploymentValidation
import com.vanniktech.maven.publish.MavenPublishBaseExtension
import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("com.diffplug.spotless") version "8.12.0"
    id("com.autonomousapps.dependency-analysis") version "3.20.4"
    id("net.ltgt.errorprone") version "5.2.0" apply false
    id("com.vanniktech.maven.publish") version "0.37.0" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
    kotlin("jvm") version "2.4.21" apply false
}

// The tests run on the JDK -PtestsJdk names, so CI's matrix checks the jars on each JDK they support.
val testsJdk = providers.gradleProperty("testsJdk")

// A tag vX.Y.Z releases X.Y.Z (-PreleaseVersion); anything else is the next snapshot.
val releaseVersion = providers.gradleProperty("releaseVersion").orElse("0.1.6-SNAPSHOT")

allprojects {
    group = "cz.insuit"
    version = releaseVersion.get()

    repositories {
        mavenCentral()
    }
}

// Every project's tests run on the JDK -PtestsJdk names, testing/ included.
subprojects {
    plugins.withType<JavaPlugin> {
        val toolchains = extensions.getByType<JavaToolchainService>()
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            if (testsJdk.isPresent) {
                javaLauncher = toolchains.launcherFor { languageVersion = JavaLanguageVersion.of(testsJdk.get()) }
            }
        }
    }
    tasks.withType<JavaCompile>().configureEach {
        // Built on any current JDK, usable from Java 21.
        options.release = 21
    }
}

// What ships is held to the strictest checks: every warning fails, and JSpecify is enforced by NullAway. testing/ is
// callers and stays ordinary.
subprojects {
    if (!path.startsWith(":modules:")) return@subprojects
    apply(plugin = "net.ltgt.errorprone")
    apply(plugin = "com.autonomousapps.dependency-analysis")
    dependencies {
        "errorprone"("com.google.errorprone:error_prone_core:2.53.0")
        "errorprone"("com.uber.nullaway:nullaway:0.14.4")
    }
    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.addAll(listOf("-Xlint:all,-serial", "-Werror"))
        options.errorprone {
            check("NullAway", CheckSeverity.ERROR)
            option("NullAway:JSpecifyMode", "true")
            option("NullAway:OnlyNullMarked", "true")
        }
    }
    tasks.withType<Javadoc>().configureEach {
        (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:all,-missing", "-quiet")
        // JDK 23+ bundles about 4 MB of DejaVu fonts into every javadoc jar, which counts against Central's monthly
        // release size; the browser's own fonts read the same. Older javadoc bundles none and refuses the flag.
        if (JavaVersion.current() >= JavaVersion.VERSION_23) {
            (options as StandardJavadocDocletOptions).addBooleanOption("-no-fonts", true)
        }
    }
    // The POM, signing and the Central Portal set-up; Central is paused, see GitHubPackages below. .docs/development.md
    // says how a release is cut.
    apply(plugin = "com.vanniktech.maven.publish")
    configure<MavenPublishBaseExtension> {
        // Released as soon as the Portal has validated it: the tag was the decision. The job waits for that validation,
        // so a refused deployment fails the release run; not for publishing, which once took Central longer than the
        // plugin's 15 minutes and turned a good release red.
        publishToMavenCentral(automaticRelease = true, validateDeployment = DeploymentValidation.VALIDATED)
        // Central refuses unsigned artifacts. The key comes from the environment (.docs/development.md); without one,
        // publishToMavenLocal still works, unsigned.
        if (providers.gradleProperty("signingInMemoryKey").isPresent) {
            signAllPublications()
        }
        pom {
            name = project.name
            // Lazily: the module sets its description after this block has run.
            description = provider { project.description }
            url = "https://github.com/landsman/bank-java"
            licenses {
                license {
                    name = "Apache License 2.0"
                    url = "https://www.apache.org/licenses/LICENSE-2.0"
                }
            }
            developers {
                developer {
                    id = "landsman"
                    name = "Michal Landsman"
                    url = "https://www.insuit.cz"
                }
            }
            scm {
                url = "https://github.com/landsman/bank-java"
                connection = "scm:git:https://github.com/landsman/bank-java.git"
                developerConnection = "scm:git:ssh://git@github.com/landsman/bank-java.git"
            }
        }
    }
    // Where a release goes: `make publish` runs this one only, while the project is over Central's monthly release size.
    // The Central setup above stays, so resuming it is `publishToMavenCentral` back in `make publish`.
    configure<PublishingExtension> {
        repositories {
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/landsman/bank-java")
                // GitHubPackagesUsername and GitHubPackagesPassword, as ORG_GRADLE_PROJECT_* in release.yml.
                credentials(PasswordCredentials::class)
            }
        }
    }
}

// A dependency declared and unused ships in the POM for nothing; one used and undeclared breaks when it drops out.
dependencyAnalysis {
    structure {
        bundle("junit-jupiter") { includeGroup("org.junit.jupiter") }
    }
    issues { all { onAny { severity("fail") } } }
}

spotless {
    java {
        target("modules/*/src/**/*.java", "testing/**/src/**/*.java")
        palantirJavaFormat("2.103.0")
    }
    kotlin {
        target("testing/**/src/**/*.kt")
        ktlint()
    }
    kotlinGradle {
        target("*.gradle.kts", "modules/*/*.gradle.kts", "testing/**/*.gradle.kts")
        ktlint()
    }
}
