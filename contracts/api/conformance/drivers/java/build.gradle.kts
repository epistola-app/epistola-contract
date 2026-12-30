// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

plugins {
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

// One driver for both Java clients: this compiles the Jakarta client's, with the package of the
// client under test in its imports. Client.java and Reply.java, next to this file, are its own.
val shareDriver = tasks.register<Sync>("shareDriver") {
    from("../jakarta/src/main/java") { include("**/Driver.java") }
    filter { line -> line.replace("app.epistola.client.jakarta", "app.epistola.client.java") }
    into(layout.buildDirectory.dir("shared-driver"))
}

sourceSets.main {
    java.srcDir(shareDriver)
}

dependencies {
    // Substituted from source by the includeBuild in ../settings.gradle.kts. Nothing else goes with
    // it: the client is complete with the JDK and the Jackson it brings, and a scenario that needed
    // more would show that here.
    implementation("app.epistola.contract:client-java")

    // The shared driver reads its instructions with JSON-P. Its own bookkeeping only: everything it
    // sends or receives goes through the client.
    implementation(libs.jakarta.json.api)
    runtimeOnly(libs.parsson)
}
