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

description = "Epistola API Client for Kotlin using Spring RestClient"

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
            "useSpringBoot3" to "true",
        ),
    )
    // A minor version may add an enum value. Without this a response carrying one fails to parse;
    // with it every generated enum gains `unknown_default_open_api`, which `decode` returns for a
    // value the client does not know. The kotlin generator reads it as an additional property
    // only: in configOptions it is silently ignored.
    additionalProperties.set(mapOf("enumUnknownDefaultCase" to "true"))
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
// generation and the dependency report: shared with client-spring4-restclient.
apply(from = "$rootDir/../../build-logic/kotlin-spring-client.gradle.kts")

val generatedValidationDir = layout.buildDirectory.dir("generated-validation/src/main/kotlin")
val generatedProblemSlugsDir = layout.buildDirectory.dir("generated-problem-slugs/src/main/kotlin")
val generatedIdentityDir = layout.buildDirectory.dir("generated-identity/src/main/kotlin")
val codeGeneration = listOf("generateValidation", "generateProblemSlugs", "generateClientIdentityConstants")

sourceSets {
    main {
        kotlin.srcDir(generatedDir.map { it.dir("src/main/kotlin") })
        kotlin.srcDir(generatedValidationDir)
        kotlin.srcDir(generatedProblemSlugsDir)
        kotlin.srcDir(generatedIdentityDir)
        java.srcDir(epistolaProtocolSources)
        resources.srcDir(layout.buildDirectory.dir("generated-resources"))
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
    api(libs.spring.web)
    api(libs.jackson2.module.kotlin)
    api(libs.jackson2.datatype.jsr310)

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
    testImplementation(libs.json.schema.validator)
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
    }
}

// Configure vanniktech plugin's jar tasks to depend on code generation since sources are generated
tasks.matching { it.name == "plainJavadocJar" || it.name == "sourcesJar" }.configureEach {
    dependsOn(codeGeneration + "generateContractVersionResource")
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

    coordinates(rootProject.group.toString(), "client-spring3-restclient", rootProject.version.toString())

    pom {
        name.set("Epistola Kotlin Client (Spring Boot 3, deprecated)")
        description.set(
            "Kotlin client library for Epistola API using Spring RestClient. Deprecated: removed in " +
                "contract 3.0; use client-spring4-restclient (Spring Boot 4 / Jackson 3).",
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
