// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar

plugins {
    alias(libs.plugins.openapi.generator)
    alias(libs.plugins.maven.publish)
    `java-library`
}

// Sets group + version from the OpenAPI spec (shared across builds)
apply(from = "$rootDir/../../build-logic/contract-version.gradle.kts")

description = "Epistola API Client for plain Java (java.net.http.HttpClient and Jackson 2)"

repositories {
    mavenCentral()
}

// The shared wire-protocol logic is compiled in rather than depended on: it is not published, so
// consumers see no extra coordinate and nothing to resolve. Its own build
// (contracts/api/protocol-java) keeps it under test in isolation.
val epistolaProtocolSources = file("$rootDir/../../protocol-java/src/main/java")

require(epistolaProtocolSources.isDirectory) {
    "shared protocol sources not found at $epistolaProtocolSources"
}

val clientPackage = "app.epistola.client.java"
val clientPath = clientPackage.replace('.', '/')

val generatedDir = layout.buildDirectory.dir("generated")
val bundledSpec = file("$rootDir/../../build/openapi.yaml")

// Fail early if bundled spec doesn't exist
if (!bundledSpec.exists()) {
    throw GradleException(
        """
        Bundled OpenAPI spec not found at: ${bundledSpec.absolutePath}

        Run from the repository root:
            make bundle
        """.trimIndent(),
    )
}

// --- Generated API + model sources (java.net.http.HttpClient, Jackson 2 models) ---
openApiGenerate {
    generatorName.set("java")
    inputSpec.set(bundledSpec.absolutePath)
    outputDir.set(generatedDir)
    // Wipe first: the generator only ever adds files, so a schema removed from the spec would
    // otherwise keep compiling from a stale generated source.
    cleanupOutput.set(true)
    packageName.set(clientPackage)
    invokerPackage.set(clientPackage)
    apiPackage.set("$clientPackage.api")
    modelPackage.set("$clientPackage.model")
    // The APIs, the models and the four supporting files they need. Left out on purpose:
    // `Configuration`, a static mutable default client that would send no identity; `JSON`, a
    // second mapper next to EpistolaJson; and Maven scaffolding, docs and placeholder tests.
    globalProperties.set(
        mapOf(
            "apis" to "",
            "models" to "",
            "supportingFiles" to "ApiClient.java,ApiException.java,ApiResponse.java,Pair.java",
            "apiTests" to "false",
            "modelTests" to "false",
            "apiDocs" to "false",
            "modelDocs" to "false",
        ),
    )
    configOptions.set(
        mapOf(
            "library" to "native",
            "serializationLibrary" to "jackson",
            "useJakartaEe" to "true",
            "dateLibrary" to "java8",
            // ApiException extends RuntimeException, matching the other clients' unchecked
            // failure model.
            "useRuntimeException" to "true",
            // `useJspecify` stays off. Its annotations are type annotations, and JDK 25's compiler
            // looks those up when it reports a mistake in a call. Without the JSpecify jar, which this
            // client does not bring, it crashes instead. DependencyHygieneTest checks there are none.
            //
            // `containerDefaultToNull`: without it an optional list starts out empty rather than
            // unset, and goes out as `[]`. That is a value: `attributes: []` next to a `variantKey`
            // is refused.
            "containerDefaultToNull" to "true",
            // A minor version may add an enum value. Without this a response carrying one fails to
            // parse; with it every generated enum gains UNKNOWN_DEFAULT_OPEN_API, which `fromValue`
            // returns for a value the client does not know.
            "enumUnknownDefaultCase" to "true",
            "hideGenerationTimestamp" to "true",
            "openApiNullable" to "false",
            "supportUrlQuery" to "false",
        ),
    )
}

// --- Fixes to the generated sources ---
//
// Each is a rewrite of the stock output rather than a forked template, for the reason the other
// builds give: a forked template drifts from the generator silently, where a rewrite that stops
// matching fails the build. Part of generation rather than a task of its own: a separate task would
// run again on an incremental build and fail on the sources it had already rewritten.
tasks.openApiGenerate {
    val sources = generatedDir.map { it.dir("src/main/java/$clientPath") }
    val packageName = clientPackage
    doLast {
        fun changed(what: String): Nothing = throw GradleException(
            "$what — the generator's emitted shape changed; update the rewrites in clients/java/build.gradle.kts",
        )

        // One JSON configuration, hand-written and explained in EpistolaJson. The generated one
        // also drops null members inside free-form `data`, and reads its decimals as doubles.
        val apiClient = sources.get().file("ApiClient.java").asFile
        val mapper = Regex(
            """( {2}public static ObjectMapper createDefaultObjectMapper\(\) \{\n).*?\n {2}\}\n""",
            RegexOption.DOT_MATCHES_ALL,
        )
        val apiClientSource = apiClient.readText()
        if (mapper.findAll(apiClientSource).count() != 1) changed("ApiClient has no createDefaultObjectMapper()")
        apiClient.writeText(
            mapper.replace(apiClientSource) { "${it.groupValues[1]}    return EpistolaJson.objectMapper();\n  }\n" }
                .replace(Regex("""import com\.fasterxml\.jackson\.(?!databind\.ObjectMapper;)[^\n]*\n"""), ""),
        )

        var textBodies = 0
        var downloads = 0
        var uploads = 0
        val apiFiles = fileTree(sources.map { it.dir("api") }) { include("**/*Api.java") }.files
        apiFiles.forEach { file ->
            var source = file.readText()

            // The no-argument constructor, which uses the static default client left out above.
            val defaultConstructor = Regex(
                """ {2}public \w+Api\(\) \{\n {4}this\(Configuration\.getDefaultApiClient\(\)\);\n {2}\}\n\n""",
            )
            if (!defaultConstructor.containsMatchIn(source)) changed("${file.name} has no default constructor")
            source = source.replace(defaultConstructor, "")
                .replace("import $packageName.Configuration;\n", "")

            // An error response becomes the exception the hand-written code raises everywhere: a
            // typed ProblemDetailException for problem+json. The same block holds the generated
            // download-to-a-file, which goes: it leaves every document on disk until the JVM stops,
            // and names the file after a response header without checking it for path separators.
            val errorsAndDownloads = Regex(
                """ {2}protected ApiException getApiException\(.*?\n {4}return file;\n {2}\}\n""",
                RegexOption.DOT_MATCHES_ALL,
            )
            if (errorsAndDownloads.findAll(source).count() != 1) changed("${file.name} has no getApiException()")
            source = source.replace(
                errorsAndDownloads,
                "  private ApiException getApiException(String operationId, HttpResponse<InputStream> response) {\n" +
                    "    return ApiExceptions.from(operationId, response);\n" +
                    "  }\n",
            )

            // A binary response is the caller's bytes: nothing to clean up, nothing left behind.
            val download = "File responseValue = downloadFileFromResponse(localVarResponse, localVarResponseBody);"
            downloads += source.split(download).size - 1
            source = source.replace(download, "byte[] responseValue = localVarResponseBody.readAllBytes();")
                .replace("ApiResponse<File>", "ApiResponse<byte[]>")
                .replace("ApiResponse&lt;File&gt;", "ApiResponse&lt;byte[]&gt;")
                .replace("  public File ", "  public byte[] ")
                .replace("   * @return File\n", "   * @return the content\n")

            // A response that is not JSON but text, which is result collection's NDJSON.
            val text = "memberVarObjectMapper.readValue(responseBody, new TypeReference<String>() {})"
            textBodies += source.split(text).size - 1
            source = source.replace(text, "responseBody")

            // JSON is UTF-8. `new String(bytes)` reads it in the platform's charset, which on Java 17
            // is not UTF-8 on every platform.
            source = source.replace(
                "new String(localVarResponseBody.readAllBytes())",
                "new String(localVarResponseBody.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)",
            )

            // The JDK's timeout ends when the response starts; this one also covers what follows.
            val body = "HttpResponse.BodyHandlers.ofInputStream()"
            if (!source.contains(body)) changed("${file.name} reads no response as a stream")
            source = source.replace(body, "ResponseBodies.ofInputStream(memberVarReadTimeout)")

            // An upload is built by the hand-written MultipartForm: no Apache HttpClient to ship, no
            // thread per request, and content that need not be a file on disk.
            val multipart = Regex(
                """ {4}MultipartEntityBuilder multiPartBuilder = .*?\n {8}\.method\("(\w+)", formDataPublisher\);\n""",
                RegexOption.DOT_MATCHES_ALL,
            )
            source = multipart.replace(source) { match ->
                val parts = Regex("""\.add(Binary|Text)Body\("([^"]+)", (\w+)(?:\.toString\(\))?\);""")
                    .findAll(match.value).toList()
                if (parts.none { it.groupValues[1] == "Binary" }) changed("an upload in ${file.name} has no file part")
                uploads++
                "    MultipartForm localVarForm = MultipartForm.create()" +
                    parts.joinToString("") { part ->
                        val (kind, name, variable) = part.destructured
                        "\n        .${if (kind == "Binary") "file" else "field"}(\"$name\", $variable)"
                    } + ";\n" +
                    "    localVarRequestBuilder\n" +
                    "        .header(\"Content-Type\", localVarForm.contentType())\n" +
                    "        .method(\"${match.groupValues[1]}\", localVarForm.bodyPublisher());\n"
            }
            source = source.replace(Regex("""\bFile _file\b"""), "FileUpload _file")
                .replace(Regex("""import org\.apache\.http[^\n]*\n"""), "")
                .replace("import java.io.File;\n", "")
                .replaceFirst(
                    "import $packageName.Pair;\n",
                    "import $packageName.Pair;\n" +
                        "import $packageName.ResponseBodies;\n" +
                        "import $packageName.error.ApiExceptions;\n" +
                        "import $packageName.multipart.FileUpload;\n" +
                        "import $packageName.multipart.MultipartForm;\n",
                )

            // Whatever a rewrite above no longer recognised would still show one of these.
            val code = source.lines().filterNot { it.trimStart().startsWith("*") }.joinToString("\n")
            listOf("""org\.apache""", """Pipe\.open""", """\bConfiguration\b""", """\bFile\b""", """\bBodyHandlers\b""", """new String\([^,\n]*\);""")
                .filter { Regex(it).containsMatchIn(code) }
                .forEach { changed("${file.name} still matches `$it`") }
            file.writeText(source)
        }
        if (downloads == 0) changed("no operation downloads a file")
        if (uploads == 0) changed("no operation uploads a file")
        if (textBodies == 0) changed("no operation answers with text")
        logger.lifecycle(
            "Rewrote ${apiFiles.size} API class(es): $downloads download(s), $uploads upload(s), $textBodies text response(s)",
        )
    }
}

// The spec-walking shared with the Kotlin clients lives in build-logic, and so does the Java it is
// turned into, which client-jakarta shares.
apply(from = "$rootDir/../../build-logic/contract-spec-model.gradle.kts")

@Suppress("UNCHECKED_CAST")
val specModel = extra["epistolaSpecModel"] as (Map<String, Any>) -> Map<String, Any>

@Suppress("UNCHECKED_CAST")
fun readSpec(spec: File): Map<String, Any> =
    specModel(org.yaml.snakeyaml.Yaml().load<Map<String, Any>>(spec.readText()))

extra["epistolaReadSpec"] = ::readSpec
extra["epistolaClientPackage"] = clientPackage

// The problem slugs, validation codes, constraint checks, identity constants, media types and
// contract version, generated for this client and for client-jakarta by the same tasks.
apply(from = "$rootDir/../../build-logic/java-client.gradle.kts")

val generatedProblemSlugsDir = layout.buildDirectory.dir("generated-problem-slugs/src/main/java")
val generatedValidationDir = layout.buildDirectory.dir("generated-validation/src/main/java")
val generatedIdentityDir = layout.buildDirectory.dir("generated-identity/src/main/java")
val generatedResourcesDir = layout.buildDirectory.dir("generated-resources")

// --- Sources shared with client-jakarta ---
//
// What the Jakarta client wrote by hand and is plain Java already: the result collector, the types a
// problem lists, the media types of an upload, and the validation of template data. Compiled from
// there under this client's package, as client-spring4-restclient compiles the Spring 6 client's
// sources, so that a fix reaches both. What touches HTTP or JSON is this client's own, in src/.
val jakartaClient = file("$rootDir/../jakarta")
val jakartaPackage = "app.epistola.client.jakarta"
val jakartaPath = jakartaPackage.replace('.', '/')

val sharedSources = mapOf(
    "main" to listOf(
        "collect/ResultCollector.java",
        "error/CatalogDraftRef.java",
        "error/CatalogReleaseRef.java",
        "error/MissingDependency.java",
        "error/ProblemTypes.java",
        "error/UnreleasedDependency.java",
        "multipart/MediaTypes.java",
        "validation/schema/ServerTemplateDataValidator.java",
        "validation/schema/TemplateDataProblems.java",
        "validation/schema/TemplateDataValidationException.java",
        "validation/schema/TemplateDataValidator.java",
        "validation/schema/TemplateSchemaValidator.java",
        "validation/schema/ValidatingGenerationApi.java",
    ),
    "test" to listOf(
        "StubServer.java",
        "collect/ResultCollectorTest.java",
        "error/ProblemDetailParserTest.java",
        "error/ProblemRegistryTest.java",
        "multipart/MediaTypesTest.java",
        "validation/ModelValidationTest.java",
    ),
)

fun sharedSourcesDir(sourceSet: String) = layout.buildDirectory.dir("shared-sources/$sourceSet")

val shareSources = sharedSources.map { (sourceSet, files) ->
    tasks.register<Sync>("share${sourceSet.replaceFirstChar { it.uppercase() }}Sources") {
        description = "Copies the $sourceSet sources shared with client-jakarta into this client's package"
        group = "build"
        val from = jakartaClient.resolve("src/$sourceSet/java")
        val into = sharedSourcesDir(sourceSet)
        // Copied into locals: a task action may not reach into the script it is written in.
        val shared = files
        val fromPackage = jakartaPackage
        val fromPath = jakartaPath
        val toPackage = clientPackage
        val toPath = clientPath
        from(from) {
            include(shared.map { "$fromPath/$it" })
            eachFile { path = path.replace(fromPath, toPath) }
            includeEmptyDirs = false
            filter { line: String -> line.replace(fromPackage, toPackage) }
        }
        into(into)
        filteringCharset = "UTF-8"
        doLast {
            shared.forEach { name ->
                val copy = into.get().file("$toPath/$name").asFile
                check(copy.isFile) { "$name is no longer in client-jakarta; update sharedSources in clients/java/build.gradle.kts" }
                check(!Regex("""\bjakarta\.\w""").containsMatchIn(copy.readText())) {
                    "$name uses a Jakarta API, so client-java cannot share it; keep that in a class of client-jakarta's own"
                }
            }
        }
    }
}

val codeGeneration = listOf("generateProblemSlugs", "generateValidation", "generateClientIdentityConstants", "shareMainSources")

sourceSets {
    main {
        java.srcDir(generatedDir.map { it.dir("src/main/java") })
        java.srcDir(generatedProblemSlugsDir)
        java.srcDir(generatedValidationDir)
        java.srcDir(generatedIdentityDir)
        java.srcDir(sharedSourcesDir("main"))
        java.srcDir(epistolaProtocolSources)
        resources.srcDir(generatedResourcesDir)
    }
    test {
        java.srcDir(sharedSourcesDir("test"))
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.java.toolchain.get().toInt()))
    }
}

tasks.withType<JavaCompile>().configureEach {
    // The hosts this client is written for run on Java 17; the client stays loadable there even
    // though the build toolchain is newer.
    options.release.set(17)
    options.encoding = "UTF-8"
}

tasks.compileJava {
    dependsOn(tasks.openApiGenerate, codeGeneration)
}

tasks.compileTestJava {
    dependsOn("shareTestSources")
}

tasks.processResources {
    dependsOn("generateContractVersionResource")
}

dependencies {
    // Jackson 2, and nothing else: this client is for applications that chose no framework for it,
    // and for plugins that share a host's classpath, where every jar brought along can conflict with
    // one that is there. `api`, because the ObjectMapper is part of the public surface.
    // DependencyHygieneTest asserts the list.
    api(libs.jackson2.databind)
    api(libs.jackson2.datatype.jsr310)

    // Annotations, read from the class file and never loaded: nothing for a consumer to resolve.
    compileOnly(libs.jakarta.annotation.api)
    // For the shared protocol package only, whose classes no consumer calls.
    compileOnly(libs.jspecify)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    // A platform whose own charset is not UTF-8, as Java 17 has on Windows: what the client reads and
    // writes must not depend on it. GeneratedApiTest checks that this took effect.
    environment("LC_ALL", "C")
    systemProperty("file.encoding", "COMPAT")
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// --- Dependency hygiene ---
//
// Writes the resolved runtime classpath to a test resource; DependencyHygieneTest asserts on it, so
// "Jackson and nothing else" is a failing test rather than a reviewer reading a dependency tree.
val dependencyReportDir = layout.buildDirectory.dir("generated-test-resources")

val generateDependencyReport = tasks.register("generateDependencyReport") {
    description = "Records the resolved runtime classpath for DependencyHygieneTest"
    group = "verification"

    val runtimeClasspath = configurations.named("runtimeClasspath")
    val outDir = dependencyReportDir
    outputs.dir(outDir)

    doLast {
        val coordinates = runtimeClasspath.get().resolvedConfiguration.resolvedArtifacts
            .map { with(it.moduleVersion.id) { "$group:$name" } }
            .sorted()
            .distinct()
        val outFile = outDir.get().file("dependency-report.txt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(coordinates.joinToString("\n", postfix = "\n"))
    }
}

sourceSets {
    test {
        resources.srcDir(dependencyReportDir)
    }
}

tasks.processTestResources {
    dependsOn(generateDependencyReport)
}

tasks.javadoc {
    (options as StandardJavadocDocletOptions).apply {
        addStringOption("Xdoclint:none", "-quiet")
        encoding = "UTF-8"
    }
}

// The EUPL asks that a copy of the licence goes with every copy of the work, and an application that
// bundles the jar passes one on.
val licenceText = file("$rootDir/../../../../LICENSE")

require(licenceText.isFile) {
    "licence not found at $licenceText"
}

tasks.withType<Jar>().configureEach {
    from(licenceText) {
        into("META-INF")
    }
}

// The vanniktech plugin's jar tasks need the generated sources to exist first.
tasks.matching { it.name == "javadocJar" || it.name == "sourcesJar" || it.name == "plainJavadocJar" }.configureEach {
    dependsOn(tasks.openApiGenerate, codeGeneration, "generateContractVersionResource")
}

// GitHub Packages repository for snapshot publishing (standard Gradle publishing plugin)
publishing {
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/epistola-app/epistola-contract")
            credentials {
                username = System.getenv("GITHUB_ACTOR") ?: ""
                password = System.getenv("GITHUB_TOKEN") ?: ""
            }
        }
    }
}

mavenPublishing {
    configure(JavaLibrary(javadocJar = JavadocJar.Javadoc(), sourcesJar = true))

    publishToMavenCentral(automaticRelease = true)

    // Only sign when GPG credentials are available (CI or release builds)
    if (project.findProperty("signing.keyId") != null || System.getenv("ORG_GRADLE_PROJECT_signingInMemoryKey") != null) {
        signAllPublications()
    }

    coordinates(project.group.toString(), "client-java", project.version.toString())

    pom {
        name.set("Epistola Java Client")
        description.set(
            "Java client library for the Epistola API without a framework, " +
                "using the JDK's HTTP client and Jackson 2",
        )
        url.set("https://github.com/epistola-app/epistola-contract")

        licenses {
            license {
                name.set("EUPL-1.2")
                url.set("https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12")
            }
        }

        developers {
            developer {
                id.set("sdegroot")
                name.set("Sander de Groot")
            }
        }

        scm {
            connection.set("scm:git:git://github.com/epistola-app/epistola-contract.git")
            developerConnection.set("scm:git:ssh://github.com/epistola-app/epistola-contract.git")
            url.set("https://github.com/epistola-app/epistola-contract")
        }
    }
}
