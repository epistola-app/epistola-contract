// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.kover)
    alias(libs.plugins.openapi.generator)
    alias(libs.plugins.maven.publish)
    `java-library`
}

// Sets group + version from the OpenAPI spec (shared across builds)
apply(from = "$rootDir/../../build-logic/contract-version.gradle.kts")

description = "Epistola API Client for Kotlin using Spring RestClient (Spring Boot 4 / Jackson 3)"

// client-spring3-restclient's build, for Spring Framework 7 and Jackson 3. The two are generated
// from one spec with the same generator and the same build-logic, and share every hand-written
// source that does not touch Jackson: they are compiled here from ../kotlin-spring-restclient. What
// does touch it has a Jackson 3 version in this module's src/, listed in jackson2Sources below.

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.java.toolchain.get().toInt()))
    }
}

kover {
    reports {
        total {
            xml {
                onCheck = false
            }
            html {
                onCheck = false
            }
        }
    }
}

// The shared wire-protocol logic is compiled in rather than depended on: it is not published, so
// consumers see no extra coordinate and nothing to resolve. Its own build (contracts/api/protocol-java)
// keeps it under test in isolation.
val epistolaProtocolSources = file("$rootDir/../../protocol-java/src/main/java")

require(epistolaProtocolSources.isDirectory) {
    "shared protocol sources not found at $epistolaProtocolSources"
}

val generatedDir = layout.buildDirectory.dir("generated")
val bundledSpec = file("$rootDir/../../build/openapi.yaml")

// Fail early if bundled spec doesn't exist
if (!bundledSpec.exists()) {
    throw GradleException(
        """
        Bundled OpenAPI spec not found at: ${bundledSpec.absolutePath}

        Run from the repository root:
            make bundle

        Or use: make bundle
        """.trimIndent(),
    )
}

openApiGenerate {
    generatorName.set("kotlin")
    inputSpec.set(bundledSpec.absolutePath)
    outputDir.set(generatedDir)
    packageName.set("app.epistola.client")
    apiPackage.set("app.epistola.client.api")
    modelPackage.set("app.epistola.client.model")
    // Every `format: binary` operation — downloadDocument, previewDocument, image content,
    // uploadImage, importCatalog — generates as java.io.File by default, and Spring has no message
    // converter that produces one: those calls fail outright with UnknownContentTypeException,
    // always, whatever the consumer configures. Resource is converted by Spring on both the
    // response and the multipart-upload side with zero configuration.
    //
    // The generator's internal type key for a binary schema is "file" regardless of language
    // (org.openapitools.codegen.utils.ModelUtils.isFileSchema), and its toModelName() mangles a
    // dotted typeMapping value (org.springframework.core.io.Resource -> OrgspringframeworkcoreioResource)
    // rather than treating it as already-qualified — so the short name goes through typeMapping and
    // the qualification through importMappings, the same two-step every other codegen in this
    // family uses for a type outside its own package.
    typeMappings.set(mapOf("file" to "Resource"))
    importMappings.set(mapOf("Resource" to "org.springframework.core.io.Resource"))
    // ProblemDetail is hand-written (src/main/kotlin/app/epistola/client/model/ProblemDetail.kt) so
    // it can carry a catch-all for extension members the six named fields don't model — a closed
    // generated data class silently drops anything else Jackson doesn't recognize. Same
    // fully-qualified name, so schemaMappings substitutes it with no call-site changes.
    schemaMappings.set(mapOf("ProblemDetail" to "app.epistola.client.model.ProblemDetail"))
    configOptions.set(
        mapOf(
            "library" to "jvm-spring-restclient",
            "serializationLibrary" to "jackson",
            "dateLibrary" to "java8",
            "omitGradleWrapper" to "true",
            "omitGradlePluginVersions" to "true",
            // "original", not "UPPERCASE", however un-idiomatic the constant names look.
            // Enum-typed query parameters are serialized with toString(), which returns the
            // constant's name and ignores the @JsonProperty wire value — so UPPERCASE sent
            // "direction=DESC" where the contract declares enum [asc, desc], on 39 operations,
            // by default, without the caller asking for anything. Model enums are unaffected
            // either way because Jackson reads @JsonProperty; only parameters use toString().
            "enumPropertyNaming" to "original",
            // Spring 7's RestClient and Jackson 3 (tools.jackson): the generated APIs install a
            // JSON converter bound to the generated Serializer instead of Spring's default one.
            "useSpringBoot4" to "true",
            "useJackson3" to "true",
        ),
    )
    // A minor version may add an enum value. Without this a response carrying one fails to parse;
    // with it every generated enum gains `unknown_default_open_api`, which `decode` returns for a
    // value the client does not know. The kotlin generator reads it as an additional property
    // only: in configOptions it is silently ignored.
    additionalProperties.set(mapOf("enumUnknownDefaultCase" to "true"))
}

// jackson-module-kotlin 3 enables StrictNullChecks by default, which 2.x did not: a `null` member
// inside a free-form object — typed `Map<String, Any>`, as every `additionalProperties` object is
// generated — then fails the whole response. The contract allows those nulls (a merge side's
// `"description": null`, a data model's `"default": null`), so the generated Serializer reads them
// as the Spring 6 client does. A missing required property is a separate check and still fails.
// Fails the build if the generator's output stops matching.
tasks.openApiGenerate {
    doLast {
        val serializer = generatedDir.get().asFile.resolve("src/main/kotlin/app/epistola/client/infrastructure/Serializer.kt")
        val source = serializer.readText()
        val anchor = "addModule(kotlinModule())"
        check(source.contains(anchor)) {
            "Serializer.kt no longer contains `$anchor`; the StrictNullChecks patch in build.gradle.kts needs updating"
        }
        serializer.writeText(
            source
                .replace(anchor, "addModule(kotlinModule { disable(tools.jackson.module.kotlin.KotlinFeature.StrictNullChecks) })"),
        )
    }
}

// The spec-walking these three tasks share with the Jakarta client lives in build-logic; only the
// emitted syntax differs, so only the emitted syntax is here.
apply(from = "$rootDir/../../build-logic/contract-spec-model.gradle.kts")

@Suppress("UNCHECKED_CAST")
val specModel = extra["epistolaSpecModel"] as (Map<String, Any>) -> Map<String, Any>

@Suppress("UNCHECKED_CAST")
fun readSpec(spec: File): Map<String, Any> = specModel(org.yaml.snakeyaml.Yaml().load<Map<String, Any>>(spec.readText()))

extra["epistolaReadSpec"] = ::readSpec

// Patches to the generator's output, the validation / problem-slug / client-identity / contract-version
// generation and the dependency report: shared with client-spring3-restclient.
apply(from = "$rootDir/../../build-logic/kotlin-spring-client.gradle.kts")

val generatedValidationDir = layout.buildDirectory.dir("generated-validation/src/main/kotlin")
val generatedProblemSlugsDir = layout.buildDirectory.dir("generated-problem-slugs/src/main/kotlin")
val generatedIdentityDir = layout.buildDirectory.dir("generated-identity/src/main/kotlin")
val codeGeneration = listOf("generateValidation", "generateProblemSlugs", "generateClientIdentityConstants")

// The Spring 6 / Jackson 2 client, whose Jackson-free sources this one compiles too.
val springBoot3Client = file("$rootDir/../kotlin-spring-restclient")

// Its sources that are bound to Jackson 2, each of which has a Jackson 3 version under this module's
// own src/ at the same path. Everything else under its src/ is compiled into both clients.
val jackson2Sources = mapOf(
    "main" to setOf(
        "app/epistola/client/EpistolaJson.kt",
        "app/epistola/client/collect/ResultCollector.kt",
        "app/epistola/client/error/ProblemDetailErrorHandler.kt",
    ),
    "test" to setOf(
        "app/epistola/client/DependencyHygieneTest.kt",
        "app/epistola/client/collect/ResultCollectorTest.kt",
        "app/epistola/client/validation/schema/local/NetworkntTemplateDataValidator.kt",
    ),
)

fun sharedSourceDir(sourceSet: String) = springBoot3Client.resolve("src/$sourceSet/kotlin")

/** Whether [element] is one of the Spring 6 client's Jackson 2 sources, which this client replaces. */
fun isJackson2Source(element: FileTreeElement, sourceSet: String): Boolean = element.file.toPath().startsWith(sharedSourceDir(sourceSet).toPath()) &&
    element.relativePath.pathString in jackson2Sources.getValue(sourceSet)

fun SourceDirectorySet.shareFromSpringBoot3Client(sourceSet: String) {
    srcDir(sharedSourceDir(sourceSet))
    exclude { isJackson2Source(it, sourceSet) }
}

sourceSets {
    main {
        kotlin.shareFromSpringBoot3Client("main")
        kotlin.srcDir(generatedDir.map { it.dir("src/main/kotlin") })
        kotlin.srcDir(generatedValidationDir)
        kotlin.srcDir(generatedProblemSlugsDir)
        kotlin.srcDir(generatedIdentityDir)
        java.srcDir(epistolaProtocolSources)
        resources.srcDir(layout.buildDirectory.dir("generated-resources"))
    }
    test {
        kotlin.shareFromSpringBoot3Client("test")
    }
}

tasks.processResources {
    dependsOn("generateContractVersionResource")
}

tasks.compileKotlin {
    dependsOn(codeGeneration)
    compilerOptions {
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_0)
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_0)
        // -Xjsr305=strict for the Spring annotations; -Xjspecify for protocol-java, whose package
        // is @NullMarked — without it Kotlin reads those signatures as platform types and silently
        // drops null-safety exactly where null carries meaning.
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xjspecify-annotations=strict")
    }
}

dependencies {
    // Needed to compile the shared protocol sources, whose package is @NullMarked. compileOnly:
    // nothing needs the annotation classes at runtime.
    compileOnly(libs.jspecify)

    // `api`, not `implementation`: RestClient.Builder, RestClientResponseException and
    // ClientHttpRequestInterceptor all appear in this client's public signatures, so a consumer
    // catching ProblemDetailException has to compile against them.
    //
    // spring-web rather than spring-boot-starter-web: this library calls HTTP, it does not serve
    // it. The starter resolved 33 artifacts including embedded Tomcat and Spring MVC, all of which
    // landed on every consumer's classpath.
    api(libs.spring7.web)
    // Jackson 3 reads and writes java.time itself: there is no jsr310 module to add.
    api(libs.jackson3.client.module.kotlin)

    // Kept for tests only: JwtSignerTest parses and verifies the tokens with a real, third-party
    // JOSE library, which is a stronger check of the hand-rolled signer than verifying it with
    // our own code would be.
    testImplementation(libs.nimbus.jose.jwt)
    testImplementation(kotlin("test"))
    testImplementation(libs.mockk)
    // Test-scope only, for the reference TemplateDataValidator adapter under
    // src/test/.../validation/schema/local/. The published client ships no JSON Schema engine: it
    // validates through the server by default and lets a consumer plug in their own (see
    // TemplateDataValidator). Keeping one real engine here proves the interface is implementable
    // and gives consumers something to copy, without putting a dependency on their classpath.
    // networknt 3.x, which reads Jackson 3 trees.
    testImplementation(libs.networknt.json.schema.validator)
    // Discoverable on the classpath like the Scala module a host such as Operaton brings, so
    // Jackson3MapperTest can show the client's mappers leave it out.
    testImplementation(libs.jackson3.client.module.blackbird)
}

tasks.test {
    useJUnitPlatform()
}

// Exclude generated build files from ktlint
tasks.withType<org.jlleitschuh.gradle.ktlint.tasks.KtLintCheckTask> {
    dependsOn(codeGeneration)
}

tasks.withType<org.jlleitschuh.gradle.ktlint.tasks.KtLintFormatTask> {
    dependsOn(codeGeneration)
}

// Configure ktlint to exclude generated sources
configure<org.jlleitschuh.gradle.ktlint.KtlintExtension> {
    filter {
        exclude { it.file.path.contains("/build/") }
        // The sources shared with client-spring3-restclient are checked, and formatted, by its build.
        exclude { it.file.toPath().startsWith(springBoot3Client.toPath()) }
    }
}

// Configure vanniktech plugin's jar tasks to depend on code generation since sources are generated
tasks.matching { it.name == "plainJavadocJar" || it.name == "sourcesJar" }.configureEach {
    dependsOn(codeGeneration + "generateContractVersionResource")
}

// The sources jar collects the source directories itself, without the source set's filter, so it
// needs the same exclusion: otherwise it ships both versions of each replaced file.
tasks.withType<Jar>().matching { it.name == "sourcesJar" }.configureEach {
    exclude { isJackson2Source(it, "main") }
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
    publishToMavenCentral(automaticRelease = true)

    // Only sign when GPG credentials are available (CI or release builds)
    if (project.findProperty("signing.keyId") != null || System.getenv("ORG_GRADLE_PROJECT_signingInMemoryKey") != null) {
        signAllPublications()
    }

    coordinates(rootProject.group.toString(), "client-spring4-restclient", rootProject.version.toString())

    pom {
        name.set("Epistola Kotlin Client (Spring Boot 4)")
        description.set("Kotlin client library for Epistola API using Spring RestClient, for Spring Framework 7 and Jackson 3")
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
