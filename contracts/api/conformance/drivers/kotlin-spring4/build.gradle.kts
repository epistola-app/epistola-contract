// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
}

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.java.toolchain.get().toInt()))
    }
}

// The harness runs `java -cp @classpath.txt` once per scenario, so it needs no Gradle daemon per
// scenario — eight scenarios would otherwise mean eight Gradle invocations.
val conformanceDriverClasspath by tasks.registering {
    description = "Compiles the driver and writes its runtime classpath for the conformance harness"
    group = "verification"

    val runtimeClasspath = sourceSets["main"].runtimeClasspath
    val outFile = layout.buildDirectory.file("conformance/classpath.txt")
    // inputs.files, not just dependsOn(classes): the classpath carries the client, and without
    // declaring it Gradle never builds the included build's jar for this task. The harness then
    // runs against whatever jar happened to be lying in the client's build directory — which it
    // did, silently testing a stale client after a regeneration.
    inputs.files(runtimeClasspath)
    dependsOn(tasks.named("classes"))
    outputs.file(outFile)

    doLast {
        val file = outFile.get().asFile
        file.parentFile.mkdirs()
        file.writeText(runtimeClasspath.files.joinToString(File.pathSeparator) { it.absolutePath })
    }
}

// The Kotlin driver's own source, run against client-spring4-restclient: one driver, so both clients
// are held to the same scenarios by the same code.
sourceSets {
    main {
        kotlin.srcDir("../kotlin/src/main/kotlin")
    }
}

dependencies {
    // Substituted from source by the includeBuild in ../settings.gradle.kts. The client's Spring
    // and Jackson dependencies are `api`, so they come along, which is exactly what a consumer gets.
    implementation("app.epistola.contract:client-kotlin-spring4-restclient")
    // The driver reads its instructions with Jackson 2, which this client no longer brings. Its own
    // bookkeeping only: everything it sends or receives goes through the client's Jackson 3.
    implementation(libs.jackson2.databind)
}

kotlin {
    compilerOptions {
        // protocol-java's package is @NullMarked; without this Kotlin reads those signatures as
        // platform types. The clients set the same flag, and the driver compiles against them.
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xjspecify-annotations=strict")
    }
}
