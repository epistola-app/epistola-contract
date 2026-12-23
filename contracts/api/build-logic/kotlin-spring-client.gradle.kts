// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// What the Kotlin Spring clients generate from the contract besides the generator's own output, and
// the fixes applied to that output. Shared by `client-spring3-restclient` (Spring 6 / Jackson 2) and
// `client-spring4-restclient` (Spring 7 / Jackson 3): they are generated from one spec with the same
// generator, so a patch or a generated constant that went into only one of them would be a
// difference between two artifacts that must behave alike.
//
// Applied after the openapi-generator plugin and the java-library plugin. The applying build
// configures `openApiGenerate` itself (that is where the two differ) and passes the spec reader in:
//
//   extra["epistolaReadSpec"] = ::readSpec
//   apply(from = "$rootDir/../../build-logic/kotlin-spring-client.gradle.kts")
//
// It then wires the output directories below into its source sets. Script plugins see neither the
// applying build's plugin classes nor its type-safe accessors, so tasks are looked up by name and
// the spec is read through the function the build hands over.

val generatedDir = layout.buildDirectory.dir("generated")
val bundledSpec = file("$rootDir/../../build/openapi.yaml")

@Suppress("UNCHECKED_CAST")
val readSpec = extra["epistolaReadSpec"] as (File) -> Map<String, Any>

// A multipart form field typed by a shared enum schema (importCatalog's former `catalogType` was
// one; none is left, and the patch stays for the next) reaches the part as the enum itself, and
// Spring writes a non-String part with the first converter that takes it: Jackson, which honours
// the enum's @JsonValue and sends the JSON string with its quotes — a value the server cannot match. A form field is text, so
// the generated ApiClient is patched to send an enum part as its wire value (`toString()` returns
// it on every generated enum). Fails the build if the generator's output stops matching.
tasks.named("openApiGenerate") {
    doLast {
        val apiClient = generatedDir.get().asFile.resolve("src/main/kotlin/app/epistola/client/infrastructure/ApiClient.kt")
        val anchor = "parts.add(name, part.body)"
        val source = apiClient.readText()
        check(source.contains(anchor)) {
            "ApiClient.kt no longer contains `$anchor`; the multipart enum patch in build.gradle.kts needs updating"
        }
        apiClient.writeText(source.replace(anchor, "parts.add(name, (part.body as? Enum<*>)?.toString() ?: part.body)"))
    }
}

// An enum-typed query parameter is written with toString(), which returns the constant's name.
// "original" naming above makes that the wire value only while the two are equal; a parameter whose
// constants are renamed with x-enum-varnames (`name` is reserved on a Kotlin enum) sent its constant
// name: `sort=byName` for listTemplates, `sort=byRelevance` for searchTenant. Each parameter enum
// the generator nests in an API class gets a toString() returning its wire value. Fails the build if
// the generator's output stops matching, since the conformance scenario would otherwise be the only
// thing to notice.
tasks.named("openApiGenerate") {
    doLast {
        val apiDir = generatedDir.get().asFile.resolve("src/main/kotlin/app/epistola/client/api")
        val parameterEnum = Regex("""(enum class \w+\(val value: kotlin\.String\) \{(?:\n\s*@JsonProperty[^\n]*)+)\n(\s*)\}""")
        var patched = 0
        apiDir.listFiles { file -> file.name.endsWith("Api.kt") }!!.forEach { file ->
            val source = file.readText()
            val result = parameterEnum.replace(source) { match ->
                patched++
                val indent = match.groupValues[2]
                "${match.groupValues[1]};\n\n$indent    override fun toString(): kotlin.String = value\n$indent}"
            }
            if (result != source) file.writeText(result)
        }
        check(patched > 0) {
            "No enum query parameter matched in the generated APIs; the toString patch in build.gradle.kts needs updating"
        }
    }
}

// --- Client-side validation extension generation ---
val generatedValidationDir = layout.buildDirectory.dir("generated-validation/src/main/kotlin")

val generateValidation by tasks.registering {
    description = "Generates .validate() extension functions from OpenAPI schema constraints"
    dependsOn("openApiGenerate")

    inputs.file(bundledSpec)
    outputs.dir(generatedValidationDir)

    @Suppress("UNCHECKED_CAST")
    doLast {
        fun escapeKotlin(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\$", "\\\$")

        fun check(property: String, constraint: Map<String, Any?>): String = when (constraint["kind"]) {
            "length" -> {
                val min = constraint["min"] as Int?
                val max = constraint["max"] as Int?
                when {
                    min != null && max != null ->
                        """require(it.length in $min..$max) { "$property: length must be between $min and $max" }"""
                    min != null ->
                        """require(it.length >= $min) { "$property: length must be at least $min" }"""
                    else ->
                        """require(it.length <= $max) { "$property: length must be at most $max" }"""
                }
            }

            "pattern" -> {
                val esc = escapeKotlin(constraint["pattern"] as String)
                """require(it.matches(Regex("$esc"))) { "$property: must match pattern $esc" }"""
            }

            "range" -> {
                val min = (constraint["min"] as Long?)?.toInt()
                val max = (constraint["max"] as Long?)?.toInt()
                when {
                    min != null && max != null ->
                        """require(it in $min..$max) { "$property: must be between $min and $max" }"""
                    min != null ->
                        """require(it >= $min) { "$property: must be at least $min" }"""
                    else ->
                        """require(it <= $max) { "$property: must be at most $max" }"""
                }
            }

            "minItems" -> {
                val min = constraint["min"] as Int
                """require(it.size >= $min) { "$property: must have at least $min item(s)" }"""
            }

            else -> throw GradleException("unhandled constraint kind: ${constraint["kind"]}")
        }

        val validations = (readSpec(bundledSpec)["constrainedSchemas"] as List<Map<String, Any?>>).map { schema ->
            val schemaName = schema["name"] as String
            val body = (schema["fields"] as List<Map<String, Any?>>).joinToString("\n") { field ->
                val property = field["property"] as String
                val indent = "        "
                val checksBlock = (field["constraints"] as List<Map<String, Any?>>)
                    .joinToString("\n") { "$indent${check(property, it)}" }
                if (field["nullable"] as Boolean) {
                    "    $property?.let {\n$checksBlock\n    }"
                } else {
                    "    $property.let {\n$checksBlock\n    }"
                }
            }
            "fun $schemaName.validate(): $schemaName {\n$body\n    return this\n}"
        }

        val outFile = generatedValidationDir.get()
            .file("app/epistola/client/validation/ModelValidation.kt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            buildString {
                appendLine("package app.epistola.client.validation")
                appendLine()
                appendLine("import app.epistola.client.model.*")
                appendLine()
                append(validations.joinToString("\n\n"))
                appendLine()
            },
        )
        logger.lifecycle("Generated validation for ${validations.size} model(s) → ${outFile.relativeTo(project.projectDir)}")
    }
}

// --- Problem-slug constants generated from the spec's x-problem-types registry ---
val generatedProblemSlugsDir = layout.buildDirectory.dir("generated-problem-slugs/src/main/kotlin")

val generateProblemSlugs by tasks.registering {
    description = "Generates KnownProblemSlugs and KnownValidationCodes from the spec's x-problem-types and x-validation-codes extensions"

    inputs.file(bundledSpec)
    outputs.dir(generatedProblemSlugsDir)

    @Suppress("UNCHECKED_CAST")
    doLast {
        val model = readSpec(bundledSpec)
        val base = model["problemTypeBase"] as String
        val types = model["problemTypes"] as List<Map<String, Any?>>

        val constants = types.joinToString("\n\n") { entry ->
            "    /** ${entry["status"]} — ${entry["description"]} */\n" +
                "    const val ${entry["constantName"]}: String = \"${entry["slug"]}\""
        }

        val extensionMembers = (model["problemExtensionMembers"] as Map<String, List<String>>)
            .entries
            .sortedBy { it.key }
            .flatMap { (schema, members) -> members.map { schema to it } }
            .joinToString("\n\n") { (schema, member) ->
                "    /** The `$member` extension member of `$schema`. */\n" +
                    "    const val ${member.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()}: String = \"$member\""
            }

        val outFile = generatedProblemSlugsDir.get()
            .file("app/epistola/client/error/KnownProblemSlugs.kt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-problem-types extension — do not edit.
            |package app.epistola.client.error
            |
            |/** Base URI from the spec's x-problem-types registry; must equal [ProblemTypes.TYPE_BASE]. */
            |internal const val GENERATED_PROBLEM_TYPE_BASE: String = "$base"
            |
            |/**
            | * The canonical problem `type` slugs the Epistola API emits, from the contract's
            | * error-type registry (the spec's `x-problem-types` extension / `docs/error-types.md`).
            | *
            | * These are convenience constants for `when (e.typeSlug)` switches. `typeSlug` is deliberately a
            | * plain `String?` (not an enum) so the API can introduce new problem types without forcing a
            | * client release — always keep an `else` branch.
            | */
            |object KnownProblemSlugs {
            |$constants
            |}
            |
            |/**
            | * The names of the members Epistola problem bodies carry on top of the RFC 9457 base,
            | * derived from the problem schemas the registry names.
            | *
            | * The server writes them and this client reads them back out of the raw body by name, so
            | * both generate the names from the contract: a rename would otherwise make the extension
            | * silently vanish rather than fail.
            | */
            |internal object ProblemExtensionMembers {
            |$extensionMembers
            |}
            """.trimMargin() + "\n",
        )
        logger.lifecycle("Generated KnownProblemSlugs with ${types.size} slug(s) → ${outFile.relativeTo(project.projectDir)}")

        val codes = model["validationCodes"] as List<Map<String, Any?>>
        val codeConstants = codes.joinToString("\n\n") { entry ->
            "    /** ${entry["kind"]} — ${entry["description"]} */\n" +
                "    const val ${entry["constantName"]}: String = \"${entry["code"]}\""
        }
        val codeList = codes.joinToString(",\n") { "        ${it["constantName"]}" }
        val codesFile = generatedProblemSlugsDir.get()
            .file("app/epistola/client/error/KnownValidationCodes.kt").asFile
        codesFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-validation-codes extension — do not edit.
            |package app.epistola.client.error
            |
            |import app.epistola.client.model.ValidationError
            |
            |/**
            | * The codes that say why a field of a `validation-error` failed ([ValidationError.code]), from the
            | * contract's validation-code registry (the spec's `x-validation-codes` extension /
            | * `docs/error-types.md`): `constraint` codes name the JSON Schema keyword a value broke,
            | * `template` codes a finding in template or stencil content, `domain` codes a rule the server
            | * applies beyond the schema.
            | *
            | * These are convenience constants for `when (error.code)` switches. `code` is deliberately a
            | * plain `String?` (not an enum) so the API can introduce new codes in a minor version without
            | * forcing a client release — always keep an `else` branch.
            | */
            |object KnownValidationCodes {
            |$codeConstants
            |
            |    /** Every code the registry lists, in registry order. */
            |    val ALL: List<String> = listOf(
            |$codeList,
            |    )
            |}
            """.trimMargin() + "\n",
        )
        logger.lifecycle("Generated KnownValidationCodes with ${codes.size} code(s) → ${codesFile.relativeTo(project.projectDir)}")
    }
}

// --- Client-identity constants generated from the spec's x-client-identity extension ---
//
// The header name and the User-Agent product token are the wire contract this client writes and
// the server module parses. Generated on both sides, so they cannot disagree.
val generatedIdentityDir = layout.buildDirectory.dir("generated-identity/src/main/kotlin")

val generateClientIdentityConstants by tasks.registering {
    description = "Generates the client-identity constants from the spec's x-client-identity extension"

    inputs.file(bundledSpec)
    outputs.dir(generatedIdentityDir)

    @Suppress("UNCHECKED_CAST")
    doLast {
        val model = readSpec(bundledSpec)
        val identity = model["clientIdentity"] as Map<String, String>
        val mediaTypes = model["vendorMediaTypes"] as Map<String, String>

        val outFile = generatedIdentityDir.get()
            .file("app/epistola/client/identity/ContractIdentity.kt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-client-identity extension — do not edit.
            |package app.epistola.client.identity
            |
            |/**
            | * The client-identity wire contract, from the spec's `x-client-identity` extension.
            | *
            | * This client writes these headers and the Epistola server module parses them; both
            | * generate from this one registry, so the two halves cannot drift apart.
            | */
            |internal object ContractIdentity {
            |    /** Header carrying the caller's node identifier. */
            |    const val NODE_ID_HEADER: String = "${identity["nodeIdHeader"]}"
            |
            |    /** The product token every Epistola client's `User-Agent` must lead with. */
            |    const val CONTRACT_PRODUCT: String = "${identity["contractProduct"]}"
            |
            |    /** Separator between `User-Agent` product tokens. */
            |    const val PRODUCT_SEPARATOR: String = "${identity["userAgentProductSeparator"]}"
            |
            |    /** Separator between a product name and its version. */
            |    const val VERSION_SEPARATOR: String = "${identity["userAgentVersionSeparator"]}"
            |}
            """.trimMargin() + "\n",
        )
        val mediaTypeFile = generatedIdentityDir.get()
            .file("app/epistola/client/ContractMediaTypes.kt").asFile
        mediaTypeFile.parentFile.mkdirs()
        mediaTypeFile.writeText(
            """
            |// Generated from the media types the bundled OpenAPI spec declares — do not edit.
            |package app.epistola.client
            |
            |/**
            | * The versioned vendor media types this API speaks.
            | *
            | * Generated because they carry the API major version: hand-writing them in the request
            | * paths the generator does not cover would leave those paths behind at the next bump.
            | * Public because a consumer building its own request needs the same values.
            | */
            |object ContractMediaTypes {
            |    /** Request and response bodies. */
            |    const val VENDOR_JSON: String = "${mediaTypes["json"]}"
            |
            |    /** Streamed NDJSON responses, as used by result collection. */
            |    const val VENDOR_NDJSON: String = "${mediaTypes["ndjson"]}"
            |}
            """.trimMargin() + "\n",
        )
        logger.lifecycle("Generated ContractIdentity + ContractMediaTypes → ${outFile.relativeTo(project.projectDir)}")
    }
}

// Generate a resource file with the contract version so ClientIdentity can read it at runtime.
// Uses the version from the spec (which is updated to the full version on each release).
val generateContractVersionResource by tasks.registering {
    description = "Writes the contract version to a resource file for ClientIdentity"
    inputs.file(bundledSpec)
    val outputDir = layout.buildDirectory.dir("generated-resources")
    outputs.dir(outputDir)

    doLast {
        val version = readSpec(bundledSpec)["version"] as String
        val outFile = outputDir.get().file("epistola-contract-version.txt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(version)
        logger.lifecycle("Wrote contract version $version → ${outFile.relativeTo(project.projectDir)}")
    }
}

// --- Dependency hygiene ---
//
// This is a library for *calling* HTTP. It declared spring-boot-starter-web for a long time, which
// put embedded Tomcat and Spring MVC on every consumer's classpath. The report below is what
// DependencyHygieneTest asserts on, so that cannot come back unnoticed.
val dependencyReportDir = layout.buildDirectory.dir("generated-test-resources")

val generateDependencyReport by tasks.registering {
    description = "Records the resolved runtime classpath for DependencyHygieneTest"
    group = "verification"

    val runtimeClasspath = configurations.named("runtimeClasspath")
    val outDir = dependencyReportDir
    outputs.dir(outDir)

    doLast {
        val outFile = outDir.get().file("runtime-dependencies.txt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            buildString {
                appendLine("# Generated by the generateDependencyReport task — do not edit.")
                runtimeClasspath.get().resolvedConfiguration.resolvedArtifacts
                    .map { with(it.moduleVersion.id) { "$group:$name" } }
                    .sorted()
                    .distinct()
                    .forEach { appendLine(it) }
            },
        )
    }
}

val testSourceSet = the<SourceSetContainer>()["test"]
testSourceSet.resources.srcDir(dependencyReportDir)

tasks.named("processTestResources") {
    dependsOn(generateDependencyReport)
}
