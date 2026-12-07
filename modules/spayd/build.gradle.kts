plugins {
    `java-library`
}

description = "QR Platba (SPAYD), the Czech QR code for a bank transfer: the string, its validator against the spec, and the image"

dependencies {
    api("org.jspecify:jspecify:1.0.1")
    // QR encoding only; the SPAYD string itself is a handful of fields and needs nothing.
    implementation("com.google.zxing:core:3.5.4")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    // Decodes the PNG back in the tests; main draws it without javase.
    testImplementation("com.google.zxing:javase:3.5.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.jar {
    manifest {
        attributes(
            "Automatic-Module-Name" to "cz.insuit.bank.spayd",
            "Implementation-Version" to project.version,
        )
    }
}

// Trivy reads Gradle only through gradle.lockfile; see bank-notifications/build.gradle.kts.
configurations.named("runtimeClasspath") {
    resolutionStrategy.activateDependencyLocking()
}

val verifyLocks =
    tasks.register("verifyLocks") {
        description = "Fails when gradle.lockfile no longer matches the runtime classpath."
        group = "verification"
        inputs.files(configurations.runtimeClasspath)
        doLast {}
    }

tasks.check {
    dependsOn(verifyLocks)
}
