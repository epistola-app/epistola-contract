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

description = "Epistola API Client for Jakarta EE application servers (MicroProfile Rest Client)"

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

// --- Generated API + model sources (MicroProfile Rest Client interfaces, JSON-B models) ---
openApiGenerate {
    generatorName.set("java")
    inputSpec.set(bundledSpec.absolutePath)
    outputDir.set(generatedDir)
    // Wipe first: the generator only ever adds files, so a schema removed from the spec would
    // otherwise keep compiling from a stale generated source.
    cleanupOutput.set(true)
    packageName.set("app.epistola.client.jakarta")
    apiPackage.set("app.epistola.client.jakarta.api")
    modelPackage.set("app.epistola.client.jakarta.model")
    // Generate the APIs, the models and exactly one supporting file. Maven scaffolding, docs
    // and the generator's placeholder tests are replaced by this Gradle build and the
    // hand-written tests. ApiExceptionMapper is deliberately absent: src/main/java owns it,
    // because it parses RFC 9457 problem bodies instead of wrapping the raw Response.
    globalProperties.set(
        mapOf(
            "apis" to "",
            "models" to "",
            "supportingFiles" to "ApiException.java",
            "apiTests" to "false",
            "modelTests" to "false",
            "apiDocs" to "false",
            "modelDocs" to "false",
        ),
    )
    configOptions.set(
        mapOf(
            "library" to "microprofile",
            "serializationLibrary" to "jsonb",
            "useJakartaEe" to "true",
            "dateLibrary" to "java8",
            // ApiException extends RuntimeException, matching the other clients' unchecked
            // failure model. The interfaces still declare it for documentation value.
            "useRuntimeException" to "true",
            // The generator wants the *spec* level ("3.0"), not the artifact version ("3.0.1"),
            // so derive it from the catalog rather than pinning a second number that can drift.
            "microprofileRestClientVersion" to libs.versions.microprofile.rest.client.get()
                .split(".").take(2).joinToString("."),
            // Every generated interface carries @RegisterProvider(ApiExceptionMapper.class), so
            // the hand-written mapper applies in CDI and programmatic use alike, with nothing
            // for the consumer to register.
            "microprofileRegisterExceptionMapper" to "true",
            // ...but it must not become a @Provider: a global mapper would also intercept the
            // consumer's own JAX-RS clients and resources.
            "microprofileGlobalExceptionMapper" to "false",
            "hideGenerationTimestamp" to "true",
            "openApiNullable" to "false",
            // A minor version may add an enum value. Without this a response carrying one fails to
            // parse; with it every generated enum gains UNKNOWN_DEFAULT_OPEN_API, which `fromValue`
            // returns for a value the client does not know.
            "enumUnknownDefaultCase" to "true",
        ),
    )
}

// --- Multipart rewrite of the generated interfaces ---
//
// The generator emits an upload as `@FormParam("file") File _fileDetail` and friends. A
// MicroProfile Rest Client implementation reads that as a *form*, not as multipart: RESTEasy sends
// `application/x-www-form-urlencoded` carrying `file=/tmp/whatever/logo.png` — the local path of
// the file, url-encoded, with none of its bytes. Every upload the client offered therefore
// uploaded nothing and leaked a filesystem path, whatever the @Consumes annotation said.
//
// Jakarta REST 3.1 (which Jakarta EE 10 requires, and this client targets) has EntityPart for
// exactly this. So each multipart method becomes two: the request-carrying one takes
// `List<EntityPart>`, and a default method keeps the generated signature and builds the parts, so
// callers' source is unchanged.
//
// This is a post-process rather than a forked api.mustache, for the reason the server stubs give
// for theirs: a whole forked template drifts from the generator silently, where a rewrite that
// stops matching fails the build loudly (see the guards at the end).
fun rewriteMultipartMethods(source: String): String {
    // One method per line, as the generator emits it. The parameter list is matched up to the
    // trailing `throws` rather than to the first `)`, because an annotation carries its own.
    //   ImageDto uploadImage(@PathParam("tenantKey") String tenantKey,  @FormParam("file") File x, …) throws …;
    val declaration = Regex(
        """^ {4}(\S+(?:<[^>]*>)?) (\w+)\((.*@FormParam.*)\) throws ApiException, ProcessingException;$""",
        RegexOption.MULTILINE,
    )

    // Commas inside a generic type or an annotation's arguments do not separate parameters.
    fun splitParameters(parameterList: String): List<String> {
        val parameters = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var quoted = false
        for (character in parameterList) {
            when {
                character == '"' -> quoted = !quoted
                quoted -> {}
                character == '<' || character == '(' -> depth++
                character == '>' || character == ')' -> depth--
                character == ',' && depth == 0 -> {
                    parameters.add(current.toString())
                    current.clear()
                    continue
                }
            }
            current.append(character)
        }
        parameters.add(current.toString())
        return parameters
    }

    return declaration.replace(source) { match ->
        val (returnType, method, parameterList) = match.destructured
        val parameters = splitParameters(parameterList).map { it.trim().replace(Regex(" {2,}"), " ") }
        val formParameters = parameters.filter { it.contains("@FormParam(") }
        val passedThrough = parameters.filterNot { it.contains("@FormParam(") }

        fun nameOf(parameter: String) = parameter.substringAfterLast(' ')
        fun fieldOf(parameter: String) = Regex("""@FormParam\("([^"]+)"\)""").find(parameter)!!.groupValues[1]
        fun isFile(parameter: String) = Regex("""(?:^|\s)File \w+$""").containsMatchIn(parameter)

        val partBuilders = formParameters.joinToString("\n") { parameter ->
            val adder = if (isFile(parameter)) "file" else "field"
            """                .$adder("${fieldOf(parameter)}", ${nameOf(parameter)})"""
        }
        val arguments = (passedThrough.map(::nameOf) + "parts").joinToString(", ")
        val returns = if (returnType == "void") "" else "return "

        """    $returnType $method(${(passedThrough + "List<EntityPart> parts").joinToString(", ")}) throws ApiException, ProcessingException;

    /**
     * The same operation with one argument per form field, sent as {@code multipart/form-data}.
     *
     * <p>A null field is left out of the body, and the file part's media type is taken from its
     * filename. Build the parts yourself for content that is not a file on disk.
     */
    default $returnType $method(${parameters.map { it.replace(Regex("""@FormParam\("[^"]+"\) """), "") }.joinToString(", ")}) throws ApiException, ProcessingException {
        $returns$method(${passedThrough.map(::nameOf).joinToString("") { "$it, " }}MultipartForm.create()
$partBuilders
                .build());
    }"""
    }
}

// Part of generation rather than a task of its own: a separate task would run again on an
// incremental build, find the sources it had already rewritten, and fail its own guard.
tasks.openApiGenerate {
    val apiDir = generatedDir.map { it.dir("src/main/java/app/epistola/client/jakarta/api") }

    // A JSON null for an enum member. The generator's JSON-B enum deserializer reads every value
    // with `parser.getString()`, which JSON-P refuses on VALUE_NULL, so a nullable enum such as
    // `CatalogDraftReleasePreview.changeKind` failed the whole response instead of reading as null
    // (found by the `preview-catalog-draft-first-release` conformance scenario). A null now reads
    // as null, as it does for every other member type. `currentEvent()` is JSON-P 2.1, which
    // Jakarta EE 10 requires.
    //
    // An enum value the client does not know. enumUnknownDefaultCase gives every enum
    // UNKNOWN_DEFAULT_OPEN_API and makes a top-level enum's `fromValue` return it, but the
    // deserializer of an enum declared inline on a model still throws, failing the whole response
    // (found by `newer-server-unknown-values-in-a-list`). It now returns UNKNOWN_DEFAULT_OPEN_API.
    val modelDir = generatedDir.map { it.dir("src/main/java/app/epistola/client/jakarta/model") }
    doLast {
        val deserialize = Regex(
            """( +)public \w+ deserialize\(JsonParser parser, DeserializationContext ctx, Type rtType\) \{\n""",
        )
        val unknownThrow = Regex(
            """(for \((\w+) b : \2\.values\(\)\) \{\n\s+if \(String\.valueOf\(b\.value\)\.equals\(parser\.getString\(\)\)\) \{\n""" +
                """\s+return b;\n\s+}\n\s+}\n\s+)throw new IllegalArgumentException\("Unexpected value '" \+ parser\.getString\(\) \+ "'"\);""",
        )
        var deserializers = 0
        var unknownDefaults = 0
        fileTree(modelDir) { include("**/*.java") }.forEach { modelFile ->
            val source = modelFile.readText()
            if (!source.contains("implements JsonbDeserializer<")) {
                return@forEach
            }
            val declared = Regex("""implements JsonbDeserializer<""").findAll(source).count()
            val matched = deserialize.findAll(source).count()
            check(matched == declared) {
                "${modelFile.name} has $declared enum deserializer(s) but the null rewrite matched " +
                    "$matched — the generator's emitted shape changed; update this rewrite"
            }
            val nullSafe = deserialize.replace(source) { match ->
                val indent = match.groupValues[1] + "    "
                match.value +
                    "${indent}if (parser.currentEvent() == JsonParser.Event.VALUE_NULL) {\n" +
                    "$indent    return null;\n" +
                    "$indent}\n"
            }
            unknownDefaults += unknownThrow.findAll(nullSafe).count()
            val tolerant = unknownThrow.replace(nullSafe) { match ->
                val enumName = match.groupValues[2]
                // UNKNOWN_DEFAULT_OPEN_API, or NUMBER_unknown_default_open_api for an integer enum.
                val unknown = Regex(
                    """enum $enumName \{\s*[^;]*?\b(\w*(?:UNKNOWN_DEFAULT_OPEN_API|unknown_default_open_api))\(""",
                ).find(nullSafe)?.groupValues?.get(1)
                    ?: throw GradleException("${modelFile.name}: $enumName has no unknown-default constant")
                "${match.groupValues[1]}return $enumName.$unknown;"
            }
            check(!tolerant.contains("""throw new IllegalArgumentException("Unexpected value '" + parser.getString()""")) {
                "${modelFile.name} has an enum deserializer that still throws on an unknown value — " +
                    "the generator's emitted shape changed; update the unknown-value rewrite"
            }
            modelFile.writeText(tolerant)
            deserializers += matched
        }
        if (deserializers == 0) {
            throw GradleException(
                "the enum null rewrite matched no generated deserializer — the generator no longer " +
                    "emits JSON-B enum deserializers; check that a null enum member still reads as null",
            )
        }
        logger.lifecycle("Taught $deserializers enum deserializer(s) to read a JSON null as null")
        logger.lifecycle("Taught $unknownDefaults inline enum deserializer(s) to read an unknown value as UNKNOWN_DEFAULT_OPEN_API")
    }

    // The response headers of an operation that answers with an `ETag`, a `Location`, or the
    // `X-EP-Preview-Markings` of a preview, whose body is a PDF and so cannot say it. A
    // MicroProfile Rest Client method returns its body alone, and the generator has no option to
    // return the Response as well, so a caller had no way to read the `ETag` of a read and send it
    // back as `If-Match` (optimistic locking was unusable from this client), nor the `Location` a
    // create or an accepted generation answers with. Each such operation gains a sibling,
    // `<operation>WithHttpInfo`, with the same annotations and parameters, returning the
    // `jakarta.ws.rs.core.Response` (the name the other generated clients give the same thing).
    // Found by the `get-variant-content` conformance scenario.
    val spec = bundledSpec
    doLast {
        @Suppress("UNCHECKED_CAST")
        val paths = (org.yaml.snakeyaml.Yaml().load<Map<String, Any>>(spec.readText())["paths"] as Map<String, Map<String, Any>>)
        val exposedHeaders = setOf("etag", "location", "x-ep-preview-markings")
        val headerOperations = paths.values
            .flatMap { pathItem -> pathItem.values.filterIsInstance<Map<String, Any>>() }
            .filter { operation ->
                @Suppress("UNCHECKED_CAST")
                val responses = operation["responses"] as? Map<String, Map<String, Any>> ?: emptyMap()
                responses.any { (status, response) ->
                    status.startsWith("2") && (response["headers"] as? Map<*, *>)?.keys?.any { "$it".lowercase() in exposedHeaders } == true
                }
            }
            .map { it["operationId"] as String }
            .toSortedSet()
        check(headerOperations.isNotEmpty()) {
            "no operation in the spec answers with an ETag, Location or X-EP-Preview-Markings header any more — remove the WithHttpInfo rewrite"
        }

        val rewritten = mutableSetOf<String>()
        fileTree(apiDir) { include("**/*Api.java") }.forEach { apiFile ->
            var source = apiFile.readText()
            for (operation in headerOperations) {
                // The annotations directly above the declaration, which the generator emits one per
                // line (an absent @Path leaves an indented blank line), and the declaration itself.
                val declaration = Regex(
                    """((?:^ {4}(?:@[^\n]*)?\n)+)^ {4}(\S+(?:<[^>]*>)?) ($operation)\((.*)\) throws ApiException, ProcessingException;$""",
                    RegexOption.MULTILINE,
                )
                val match = declaration.find(source) ?: continue
                val (annotations, returnType, _, parameters) = match.destructured
                val sibling = """

    /**
     * {@code $operation}, answering with the whole {@link Response} rather than its body alone: its
     * status, its headers (the {@code ETag} to send back as {@code If-Match}, or the {@code Location}
     * of what it created, or a preview's {@code X-EP-Preview-Markings}, among them), and its
     * body, read with {@code readEntity($returnType.class)}. Close the response when done with it.
     * An error response still arrives as a {@code ProblemDetailException}.
     */
$annotations    Response ${operation}WithHttpInfo($parameters) throws ApiException, ProcessingException;"""
                source = source.substring(0, match.range.last + 1) + sibling + source.substring(match.range.last + 1)
                rewritten += operation
            }
            apiFile.writeText(source)
        }
        val missing = headerOperations - rewritten
        check(missing.isEmpty()) {
            "the WithHttpInfo rewrite found no generated method for $missing — the generator's emitted " +
                "method shape changed; update this rewrite"
        }
        logger.lifecycle("Gave ${rewritten.size} operation(s) answering with an ETag, a Location or preview markings a WithHttpInfo sibling")
    }

    // After the WithHttpInfo rewrite, so an upload's sibling is rewritten onto EntityPart too and
    // gains the same one-argument-per-field convenience overload.
    doLast {
        var rewritten = 0
        fileTree(apiDir) { include("**/*Api.java") }.forEach { apiFile ->
            val source = apiFile.readText()
            if (!source.contains("@FormParam")) {
                return@forEach
            }
            check(source.contains("""@Consumes({ "multipart/form-data" })""")) {
                "${apiFile.name} has form parameters but does not consume multipart/form-data — " +
                    "the contract gained a form-urlencoded operation, which this rewrite does not cover"
            }
            val body = rewriteMultipartMethods(source)
            check(!body.contains("@FormParam")) {
                "${apiFile.name} still has @FormParam after the multipart rewrite — the generator's " +
                    "emitted method shape changed; update rewriteMultipartMethods in this build file"
            }
            apiFile.writeText(
                body.replaceFirst(
                    "import jakarta.ws.rs.core.Response;",
                    "import jakarta.ws.rs.core.EntityPart;\n" +
                        "import jakarta.ws.rs.core.Response;\n" +
                        "import app.epistola.client.jakarta.multipart.MultipartForm;",
                ),
            )
            rewritten++
        }
        if (rewritten == 0) {
            throw GradleException(
                "the multipart rewrite matched no generated API — the contract's upload operations " +
                    "are gone, or the generator no longer emits them as @FormParam",
            )
        }
        logger.lifecycle("Rewrote multipart uploads onto EntityPart in $rewritten API interface(s)")
    }
}

// The spec-walking these three tasks share with the Kotlin client lives in build-logic; only the
// emitted syntax differs, so only the emitted syntax is here.
apply(from = "$rootDir/../../build-logic/contract-spec-model.gradle.kts")

@Suppress("UNCHECKED_CAST")
val specModel = extra["epistolaSpecModel"] as (Map<String, Any>) -> Map<String, Any>

@Suppress("UNCHECKED_CAST")
fun readSpec(spec: File): Map<String, Any> =
    specModel(org.yaml.snakeyaml.Yaml().load<Map<String, Any>>(spec.readText()))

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

        val outFile = outDir.get().file("app/epistola/client/jakarta/error/KnownProblemSlugs.java").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-problem-types extension — do not edit.
            |package app.epistola.client.jakarta.error;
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
            .file("app/epistola/client/jakarta/error/ProblemExtensionMembers.java").asFile
        membersFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's problem schemas — do not edit.
            |package app.epistola.client.jakarta.error;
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
        val codesFile = outDir.get().file("app/epistola/client/jakarta/error/KnownValidationCodes.java").asFile
        codesFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-validation-codes extension — do not edit.
            |package app.epistola.client.jakarta.error;
            |
            |import java.util.Arrays;
            |import java.util.Collections;
            |import java.util.List;
            |
            |/**
            | * The codes that say why a field of a {@code validation-error} failed
            | * ({@link app.epistola.client.jakarta.model.ValidationError#getCode()}), from the contract's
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
    dependsOn(tasks.openApiGenerate)

    inputs.file(bundledSpec)
    outputs.dir(generatedValidationDir)

    val outDir = generatedValidationDir
    val spec = bundledSpec
    val modelDir = generatedDir.map { it.dir("src/main/java/app/epistola/client/jakarta/model") }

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

        val outFile = outDir.get().file("app/epistola/client/jakarta/validation/ModelValidation.java").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            buildString {
                appendLine("// Generated from the bundled OpenAPI spec's schema constraints — do not edit.")
                appendLine("package app.epistola.client.jakarta.validation;")
                appendLine()
                appendLine("import app.epistola.client.jakarta.model.*;")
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

        val outFile = outDir.get().file("app/epistola/client/jakarta/identity/ContractIdentity.java").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            """
            |// Generated from the bundled OpenAPI spec's x-client-identity extension — do not edit.
            |package app.epistola.client.jakarta.identity;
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
            .file("app/epistola/client/jakarta/ContractMediaTypes.java").asFile
        mediaTypeFile.parentFile.mkdirs()
        mediaTypeFile.writeText(
            """
            |// Generated from the media types the bundled OpenAPI spec declares — do not edit.
            |package app.epistola.client.jakarta;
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

sourceSets {
    main {
        java.srcDir(generatedDir.map { it.dir("src/main/java") })
        java.srcDir(generatedProblemSlugsDir)
        java.srcDir(generatedValidationDir)
        java.srcDir(generatedIdentityDir)
        java.srcDir(epistolaProtocolSources)
        resources.srcDir(generatedResourcesDir)
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.java.toolchain.get().toInt()))
    }
}

tasks.withType<JavaCompile>().configureEach {
    // Jakarta EE 10 servers run on Java 17; the client stays loadable there even though the
    // build toolchain is newer. Deliberately lower than the java-toolchain used elsewhere.
    options.release.set(17)
    options.encoding = "UTF-8"
}

tasks.compileJava {
    dependsOn(generateProblemSlugs, generateValidation, generateClientIdentityConstants)
}

tasks.processResources {
    dependsOn(generateContractVersionResource)
}

dependencies {
    // Everything the application server provides. compileOnly on purpose: shipping any of
    // these would put a second copy of a container API (or an implementation) into the
    // consumer's WAR, which is the classloading hazard this client exists to avoid.
    // DependencyHygieneTest asserts the published artifact has no runtime dependencies at all.
    compileOnly(libs.jakarta.ws.rs.api)
    compileOnly(libs.jakarta.json.api)
    compileOnly(libs.jakarta.json.bind.api)
    compileOnly(libs.jakarta.annotation.api)
    compileOnly(libs.microprofile.rest.client.api)
    compileOnly(libs.microprofile.config.api)

    // Needed to compile the shared protocol sources, whose package is @NullMarked.
    compileOnly(libs.jspecify)


    // Tests run against a real MicroProfile Rest Client implementation, so the generated
    // interfaces are exercised over the wire rather than merely compiled.
    testCompileOnly(libs.jakarta.annotation.api)
    testImplementation(libs.jakarta.ws.rs.api)
    testImplementation(libs.jakarta.json.api)
    testImplementation(libs.jakarta.json.bind.api)
    testImplementation(libs.microprofile.rest.client.api)
    testImplementation(libs.microprofile.config.api)
    testImplementation(libs.resteasy.client)
    testImplementation(libs.resteasy.json.binding.provider)
    // The uploads build jakarta.ws.rs.core.EntityPart, whose implementation comes from the Jakarta
    // REST provider rather than the API jar. An application server has one; this test JVM must add it.
    testImplementation(libs.resteasy.multipart.provider)
    testImplementation(libs.resteasy.microprofile.rest.client)
    testImplementation(libs.yasson)
    testImplementation(libs.smallrye.config)
    testImplementation(libs.parsson)
    // Test-scope only, for the reference TemplateDataValidator adapter under
    // src/test/.../validation/schema/local/. The published client ships no JSON Schema engine: it
    // validates through the server by default and lets a consumer plug in their own (see
    // TemplateDataValidator). Keeping one real engine here proves the interface is implementable
    // and gives consumers something to copy, without asking them to add a dependency to use a
    // class this artifact ships.
    testImplementation(libs.json.schema.validator)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// --- Dependency hygiene ---
//
// The artifact must resolve with no javax.*, no Spring and no bundled JAX-RS implementation.
// This writes the resolved classpaths to a test resource; DependencyHygieneTest asserts on it,
// so the guarantee is a failing test rather than a reviewer reading a dependency tree.
val dependencyReportDir = layout.buildDirectory.dir("generated-test-resources")

val generateDependencyReport by tasks.registering {
    description = "Records the resolved compile/runtime classpaths for DependencyHygieneTest"
    group = "verification"

    val runtimeClasspath = configurations.named("runtimeClasspath")
    val compileClasspath = configurations.named("compileClasspath")
    val outDir = dependencyReportDir
    outputs.dir(outDir)

    doLast {
        fun coordinates(configuration: Configuration): List<String> = configuration.resolvedConfiguration
            .resolvedArtifacts
            .map { with(it.moduleVersion.id) { "$group:$name:$version" } }
            .sorted()
            .distinct()

        val outFile = outDir.get().file("dependency-report.txt").asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(
            buildString {
                appendLine("# Generated by the generateDependencyReport task — do not edit.")
                coordinates(runtimeClasspath.get()).forEach { appendLine("runtime\t$it") }
                coordinates(compileClasspath.get()).forEach { appendLine("compile\t$it") }
            },
        )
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

// --- Deployment smoke test against a real application server ---
//
// The smoke application is a separate source set rather than a string baked into the test: it has
// to compile against the published client the way a consumer's code does, and a WAR assembled from
// real class files is the only kind that proves anything about deployment.
val smokeApp: SourceSet by sourceSets.creating

dependencies {
    "smokeAppCompileOnly"(sourceSets.main.get().output)
    "smokeAppCompileOnly"(libs.jakarta.ws.rs.api)
    "smokeAppCompileOnly"(libs.jakarta.annotation.api)
    "smokeAppCompileOnly"(libs.jakarta.enterprise.cdi.api)
    "smokeAppCompileOnly"(libs.jakarta.inject.api)
    "smokeAppCompileOnly"(libs.microprofile.rest.client.api)
}

// Built as part of `check`, not of `classes`: the smoke application is also a check that the
// client's public API is usable from a plain Jakarta EE bean, so it should break the build when it
// is not — but it compiles *against* the main output, so it cannot be part of producing it.
tasks.check {
    dependsOn(smokeApp.classesTaskName)
}

// Opt in with `-PdeploymentTest`: it needs Docker and pulls a WildFly image, so it is not part
// of the default `check`. It deploys a WAR that @Injects a generated @RestClient interface into
// a running server — a jar that resolves is not a jar that deploys.
val deploymentTest by tasks.registering(Test::class) {
    description = "Deploys the client into a real WildFly instance (requires Docker; -PdeploymentTest)"
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("deployment")
    }
    dependsOn(tasks.jar, smokeApp.classesTaskName)
    systemProperty("epistola.client.jar", tasks.jar.flatMap { it.archiveFile }.get().asFile.absolutePath)
    systemProperty(
        "epistola.smokeApp.classes",
        smokeApp.output.classesDirs.singleFile.absolutePath,
    )
    systemProperty(
        "epistola.smokeApp.resources",
        smokeApp.output.resourcesDir!!.absolutePath,
    )
    // providers.gradleProperty, not project.hasProperty: Gradle exposes tasks as project
    // properties, so hasProperty("deploymentTest") is true purely because this task exists.
    val optedIn = providers.gradleProperty("deploymentTest").isPresent
    onlyIf { optedIn }
}

tasks.test {
    useJUnitPlatform {
        excludeTags("deployment")
    }
}

tasks.check {
    if (providers.gradleProperty("deploymentTest").isPresent) {
        dependsOn(deploymentTest)
    }
}

tasks.javadoc {
    (options as StandardJavadocDocletOptions).apply {
        addStringOption("Xdoclint:none", "-quiet")
        encoding = "UTF-8"
    }
}

// The vanniktech plugin's jar tasks need the generated sources to exist first.
tasks.matching { it.name == "javadocJar" || it.name == "sourcesJar" || it.name == "plainJavadocJar" }.configureEach {
    dependsOn(generateProblemSlugs, generateValidation, generateClientIdentityConstants, generateContractVersionResource)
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

    coordinates(project.group.toString(), "client-jakarta", project.version.toString())

    pom {
        name.set("Epistola Jakarta EE Client")
        description.set(
            "Java client library for the Epistola API targeting Jakarta EE application servers, " +
                "using MicroProfile Rest Client and JSON-B",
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
