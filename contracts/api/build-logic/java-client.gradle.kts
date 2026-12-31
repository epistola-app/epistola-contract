// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// What the Java clients generate from the contract besides the generator's own output: the problem
// slugs, the validation codes, the problem members, the constraint checks, the identity constants,
// the media types and the contract version. Shared by `client-jakarta` and `client-java`, whose
// generated models have the same names and getters, so that a constant or a check cannot reach one
// of them and not the other. Only the Java package differs.
//
// Applied after the openapi-generator plugin and the java-library plugin. The applying build
// configures `openApiGenerate` itself (that is where the two differ) and passes in:
//
//   extra["epistolaReadSpec"] = ::readSpec
//   extra["epistolaClientPackage"] = "app.epistola.client.jakarta"
//   apply(from = "$rootDir/../../build-logic/java-client.gradle.kts")
//
// It then wires the output directories below into its source sets. Script plugins see neither the
// applying build's plugin classes nor its type-safe accessors, so tasks are looked up by name and
// the spec is read through the function the build hands over.

val generatedDir = layout.buildDirectory.dir("generated")
val bundledSpec = file("$rootDir/../../build/openapi.yaml")

@Suppress("UNCHECKED_CAST")
val readSpec = extra["epistolaReadSpec"] as (File) -> Map<String, Any>

val clientPackage = extra["epistolaClientPackage"] as String
val clientPath = clientPackage.replace('.', '/')

// --- Problem-slug constants generated from the spec's x-problem-types registry ---
val generatedProblemSlugsDir = layout.buildDirectory.dir("generated-problem-slugs/src/main/java")

val generateProblemSlugs by tasks.registering {
    description = "Generates KnownProblemSlugs and KnownValidationCodes from the spec's x-problem-types and x-validation-codes extensions"
    group = "openapi tools"

    inputs.file(bundledSpec)
    outputs.dir(generatedProblemSlugsDir)

    val outDir = generatedProblemSlugsDir
    val spec = bundledSpec

    @Suppress("UNCHECKED_CAST")
    doLast {
        val model = readSpec(spec)
        val base = model["problemTypeBase"] as String
        val types = model["problemTypes"] as List<Map<String, Any?>>

        val constants = types.joinToString("\n\n") { entry ->
            "    /** ${entry["status"]} — ${entry["description"]} */\n" +
                "    public static final String ${entry["constantName"]} = \"${entry["slug"]}\";"
        }
        val allSlugs = types.joinToString(",\n") { "            ${it["constantName"]}" }

        val extensionMembers = (model["problemExtensionMembers"] as Map<String, List<String>>)
            .entries
            .sortedBy { it.key }
            .flatMap { (schema, members) -> members.map { schema to it } }
            .joinToString("\n\n") { (schema, member) ->
                "    /** The {@code $member} extension member of {@code $schema}. */\n" +
                    "    static final String ${member.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()} = \"$member\";"
            }

        val outFile = outDir.get().file("$clientPath/error/KnownProblemSlugs.java").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-problem-types extension — do not edit.
            |package $clientPackage.error;
            |
            |import java.util.Arrays;
            |import java.util.Collections;
            |import java.util.List;
            |
            |/**
            | * The canonical problem {@code type} slugs the Epistola API emits, from the contract's
            | * error-type registry (the spec's {@code x-problem-types} extension /
            | * {@code docs/error-types.md}).
            | *
            | * <p>These are convenience constants for {@code switch (e.getTypeSlug())}. The slug is
            | * deliberately a plain {@code String} (not an enum) so the API can introduce new problem
            | * types without forcing a client release — always keep a {@code default} branch.
            | */
            |public final class KnownProblemSlugs {
            |
            |    /** Base URI from the spec's x-problem-types registry; must equal {@link ProblemTypes#TYPE_BASE}. */
            |    public static final String GENERATED_PROBLEM_TYPE_BASE = "$base";
            |
            |$constants
            |
            |    /** Every slug in the registry, in declaration order. */
            |    public static final List<String> ALL = Collections.unmodifiableList(Arrays.asList(
            |$allSlugs
            |    ));
            |
            |    private KnownProblemSlugs() {
            |    }
            |}
            """.trimMargin() + "\n",
        )

        val membersFile = outDir.get()
            .file("$clientPath/error/ProblemExtensionMembers.java").asFile
        membersFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's problem schemas — do not edit.
            |package $clientPackage.error;
            |
            |/**
            | * The names of the members Epistola problem bodies carry on top of the RFC 9457 base,
            | * derived from the problem schemas the registry names.
            | *
            | * <p>The server writes them and this client reads them back out of the raw body by name,
            | * so both generate the names from the contract: a rename would otherwise make the
            | * extension silently vanish rather than fail.
            | */
            |final class ProblemExtensionMembers {
            |
            |$extensionMembers
            |
            |    private ProblemExtensionMembers() {
            |    }
            |}
            """.trimMargin() + "\n",
        )
        logger.lifecycle("Generated KnownProblemSlugs with ${types.size} slug(s) → ${outFile.relativeTo(project.projectDir)}")

        val codes = model["validationCodes"] as List<Map<String, Any?>>
        val codeConstants = codes.joinToString("\n\n") { entry ->
            "    /** ${entry["kind"]} — ${entry["description"]} */\n" +
                "    public static final String ${entry["constantName"]} = \"${entry["code"]}\";"
        }
        val allCodes = codes.joinToString(",\n") { "            ${it["constantName"]}" }
        val codesFile = outDir.get().file("$clientPath/error/KnownValidationCodes.java").asFile
        codesFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-validation-codes extension — do not edit.
            |package $clientPackage.error;
            |
            |import java.util.Arrays;
            |import java.util.Collections;
            |import java.util.List;
            |
            |/**
            | * The codes that say why a field of a {@code validation-error} failed
            | * ({@link $clientPackage.model.ValidationError#getCode()}), from the contract's
            | * validation-code registry (the spec's {@code x-validation-codes} extension /
            | * {@code docs/error-types.md}): {@code constraint} codes name the JSON Schema keyword a value
            | * broke, {@code template} codes a finding in template or stencil content, {@code domain}
            | * codes a rule the server applies beyond the schema.
            | *
            | * <p>These are convenience constants for {@code switch (error.getCode())}. The code is
            | * deliberately a plain {@code String} (not an enum) so the API can introduce new codes in a
            | * minor version without forcing a client release — always keep a {@code default} branch.
            | */
            |public final class KnownValidationCodes {
            |
            |$codeConstants
            |
            |    /** Every code in the registry, in declaration order. */
            |    public static final List<String> ALL = Collections.unmodifiableList(Arrays.asList(
            |$allCodes
            |    ));
            |
            |    private KnownValidationCodes() {
            |    }
            |}
            """.trimMargin() + "\n",
        )
        logger.lifecycle("Generated KnownValidationCodes with ${codes.size} code(s) → ${codesFile.relativeTo(project.projectDir)}")
    }
}

// --- Client-side validation helpers generated from the spec's schema constraints ---
val generatedValidationDir = layout.buildDirectory.dir("generated-validation/src/main/java")

val generateValidation by tasks.registering {
    description = "Generates ModelValidation.validate(...) helpers from OpenAPI schema constraints"
    group = "openapi tools"
    dependsOn(tasks.named("openApiGenerate"))

    inputs.file(bundledSpec)
    outputs.dir(generatedValidationDir)

    val outDir = generatedValidationDir
    val spec = bundledSpec
    val modelDir = generatedDir.map { it.dir("src/main/java/$clientPath/model") }

    @Suppress("UNCHECKED_CAST")
    doLast {
        val modelSources = modelDir.get().asFile

        fun escapeJava(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")

        fun check(property: String, constraint: Map<String, Any?>): String = when (constraint["kind"]) {
            "length" -> {
                val min = constraint["min"] as Int?
                val max = constraint["max"] as Int?
                when {
                    min != null && max != null ->
                        """require(value.length() >= $min && value.length() <= $max, "$property: length must be between $min and $max");"""
                    min != null ->
                        """require(value.length() >= $min, "$property: length must be at least $min");"""
                    else ->
                        """require(value.length() <= $max, "$property: length must be at most $max");"""
                }
            }

            "pattern" -> {
                val pattern = escapeJava(constraint["pattern"] as String)
                """require(value.matches("$pattern"), "$property: must match pattern $pattern");"""
            }

            "range" -> {
                val min = constraint["min"] as Long?
                val max = constraint["max"] as Long?
                when {
                    min != null && max != null ->
                        """require(value.longValue() >= $min && value.longValue() <= $max, "$property: must be between $min and $max");"""
                    min != null ->
                        """require(value.longValue() >= $min, "$property: must be at least $min");"""
                    else ->
                        """require(value.longValue() <= $max, "$property: must be at most $max");"""
                }
            }

            "minItems" -> {
                val min = constraint["min"] as Int
                """require(value.size() >= $min, "$property: must have at least $min item(s)");"""
            }

            else -> throw GradleException("unhandled constraint kind: ${constraint["kind"]}")
        }

        val methods = (readSpec(spec)["constrainedSchemas"] as List<Map<String, Any?>>).map { schema ->
            val schemaName = schema["name"] as String
            if (!modelSources.resolve("$schemaName.java").exists()) {
                throw GradleException(
                    "schema '$schemaName' carries constraints but no generated model " +
                        "${modelSources.resolve("$schemaName.java")} exists — the generator no longer emits " +
                        "the class name the spec declares",
                )
            }

            val body = (schema["fields"] as List<Map<String, Any?>>).joinToString("\n") { field ->
                val property = field["property"] as String
                val getter = "get" + property.replaceFirstChar { it.uppercase() }
                val checks = (field["constraints"] as List<Map<String, Any?>>).map { check(property, it) }
                buildString {
                    append("        {\n")
                    append("            var value = model.$getter();\n")
                    if (field["nullable"] as Boolean) {
                        append("            if (value != null) {\n")
                        append(checks.joinToString("\n") { "                $it" })
                        append("\n            }\n")
                    } else {
                        // Required in the contract, but nullable in Java — say so, rather than
                        // letting the constraint check below throw a bare NullPointerException.
                        append("            require(value != null, \"$property: is required\");\n")
                        append(checks.joinToString("\n") { "            $it" })
                        append("\n")
                    }
                    append("        }")
                }
            }

            "    /** Validates every {@code $schemaName} constraint the contract declares. */\n" +
                "    public static $schemaName validate($schemaName model) {\n" +
                "$body\n" +
                "        return model;\n" +
                "    }"
        }

        val outFile = outDir.get().file("$clientPath/validation/ModelValidation.java").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            buildString {
                appendLine("// Generated from the bundled OpenAPI spec's schema constraints — do not edit.")
                appendLine("package $clientPackage.validation;")
                appendLine()
                appendLine("import $clientPackage.model.*;")
                appendLine()
                appendLine("/**")
                appendLine(" * Fail-fast checks for the {@code minLength} / {@code maxLength} / {@code pattern} /")
                appendLine(" * {@code minimum} / {@code maximum} / {@code minItems} constraints the contract declares,")
                appendLine(" * so a malformed request is rejected locally instead of costing a round trip.")
                appendLine(" *")
                appendLine(" * <p>Each overload returns its argument, so it composes into a call chain:")
                appendLine(" * {@code api.createTenant(ModelValidation.validate(request))}.")
                appendLine(" */")
                appendLine("public final class ModelValidation {")
                appendLine()
                append(methods.joinToString("\n\n"))
                appendLine()
                appendLine()
                appendLine("    private static void require(boolean condition, String message) {")
                appendLine("        if (!condition) {")
                appendLine("            throw new IllegalArgumentException(message);")
                appendLine("        }")
                appendLine("    }")
                appendLine()
                appendLine("    private ModelValidation() {")
                appendLine("    }")
                appendLine("}")
            },
        )
        logger.lifecycle("Generated validation for ${methods.size} model(s) → ${outFile.relativeTo(project.projectDir)}")
    }
}

// --- Client-identity constants generated from the spec's x-client-identity extension ---
//
// The header name and the User-Agent product token are the wire contract this client writes and
// the server module parses. Generated on both sides, so they cannot disagree.
val generatedIdentityDir = layout.buildDirectory.dir("generated-identity/src/main/java")

val generateClientIdentityConstants by tasks.registering {
    description = "Generates the client-identity constants from the spec's x-client-identity extension"
    group = "openapi tools"

    inputs.file(bundledSpec)
    outputs.dir(generatedIdentityDir)

    val outDir = generatedIdentityDir
    val spec = bundledSpec

    @Suppress("UNCHECKED_CAST")
    doLast {
        val model = readSpec(spec)
        val identity = model["clientIdentity"] as Map<String, String>
        val mediaTypes = model["vendorMediaTypes"] as Map<String, String>

        val outFile = outDir.get().file("$clientPath/identity/ContractIdentity.java").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-client-identity extension — do not edit.
            |package $clientPackage.identity;
            |
            |/**
            | * The client-identity wire contract, from the spec's {@code x-client-identity} extension.
            | *
            | * <p>This client writes these headers and the Epistola server module parses them; both
            | * generate from this one registry, so the two halves cannot drift apart.
            | */
            |final class ContractIdentity {
            |
            |    /** Header carrying the caller's node identifier. */
            |    static final String NODE_ID_HEADER = "${identity["nodeIdHeader"]}";
            |
            |    /** The product token every Epistola client's {@code User-Agent} must lead with. */
            |    static final String CONTRACT_PRODUCT = "${identity["contractProduct"]}";
            |
            |    /** Separator between {@code User-Agent} product tokens. */
            |    static final String PRODUCT_SEPARATOR = "${identity["userAgentProductSeparator"]}";
            |
            |    /** Separator between a product name and its version. */
            |    static final String VERSION_SEPARATOR = "${identity["userAgentVersionSeparator"]}";
            |
            |    private ContractIdentity() {
            |    }
            |}
            """.trimMargin() + "\n",
        )
        val mediaTypeFile = outDir.get()
            .file("$clientPath/ContractMediaTypes.java").asFile
        mediaTypeFile.parentFile.mkdirs()
        mediaTypeFile.writeText(
            """
            |// Generated from the media types the bundled OpenAPI spec declares — do not edit.
            |package $clientPackage;
            |
            |/**
            | * The versioned vendor media types this API speaks.
            | *
            | * <p>Generated because they carry the API major version: hand-writing them in the request
            | * paths the generator does not cover would leave those paths behind at the next bump.
            | * Public because a consumer building its own request needs the same values, and because
            | * JAX-RS annotations need them as compile-time constants.
            | */
            |public final class ContractMediaTypes {
            |
            |    /** Request and response bodies. */
            |    public static final String VENDOR_JSON = "${mediaTypes["json"]}";
            |
            |    /** Streamed NDJSON responses, as used by result collection. */
            |    public static final String VENDOR_NDJSON = "${mediaTypes["ndjson"]}";
            |
            |    private ContractMediaTypes() {
            |    }
            |}
            """.trimMargin() + "\n",
        )
        logger.lifecycle("Generated ContractIdentity + ContractMediaTypes → ${outFile.relativeTo(project.projectDir)}")
    }
}

// --- Contract version resource, read at runtime by ClientIdentity for the User-Agent ---
val generatedResourcesDir = layout.buildDirectory.dir("generated-resources")

val generateContractVersionResource by tasks.registering {
    description = "Writes the contract version to a resource file for ClientIdentity"
    group = "openapi tools"
    inputs.file(bundledSpec)
    outputs.dir(generatedResourcesDir)

    val outDir = generatedResourcesDir
    val spec = bundledSpec

    doLast {
        val specVersion = readSpec(spec)["version"] as String
        val outFile = outDir.get().file("epistola-contract-version.txt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(specVersion)
        logger.lifecycle("Wrote contract version $specVersion → ${outFile.relativeTo(project.projectDir)}")
    }
}
