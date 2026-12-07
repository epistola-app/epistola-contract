// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.validation

import app.epistola.catalog.schema.DataContracts
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_DEFAULT_TYPE_MISMATCH
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_NAME_INVALID
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_NAME_RESERVED
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_REQUIRED_UNKNOWN
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_SCHEMA_INVALID_TYPE
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_TYPE_UNSUPPORTED

/**
 * Portable validator for a stencil's parameter schema (contract ADR 0012): a data contract's schema
 * whose root is an object, whose properties are the parameters.
 *
 * Consumers validating a standalone schema should use this entry point instead
 * of manufacturing a synthetic [app.epistola.template.model.TemplateDocument].
 */
object ParameterSchemaValidator {
    private val parameterNameRegex = Regex("^[a-z][a-zA-Z0-9_]{0,63}$")
    private val reservedNames = setOf("params", "item", "sys", "index")
    private val reservedSuffixes = listOf("_index", "_first", "_last")

    /**
     * Validates what a parameter schema adds to a data contract's rules: its root is an object, each
     * parameter is a schema, the parameter names follow the name rule and use no reserved name,
     * `required` names declared parameters, and a parameter's `default` validates against the
     * parameter's schema, as a contract's example validates against the contract. What a
     * parameter's schema may say is a data contract's concern, checked where the schema is (contract
     * ADR 0012); value rules are not enforced on a parameter's value at render time (contract ADR
     * 0009 part 7).
     *
     * A schema that includes data types is validated on its field view
     * ([app.epistola.catalog.schema.DataContracts.fieldView]), never as written.
     *
     * @param schema schema object to inspect without mutating it.
     * @param path finding-path prefix used by the embedding resource.
     * @param checkFormats whether a default's formats are checked; null leaves it to the schema's
     *   dialect ([app.epistola.catalog.schema.DataContracts.checksFormats]).
     */
    fun validate(
        schema: Map<String, Any?>,
        path: String = "parameterSchema",
        checkFormats: Boolean? = null,
    ): TemplateValidationReport {
        val findings = mutableListOf<TemplateValidationFinding>()
        appendFindings(schema, path, findings, checkFormats)
        return TemplateValidationReport(
            findings.distinct().sortedWith(compareBy({ it.path }, { it.code }, { it.message })),
        )
    }

    internal fun appendFindings(
        schema: Map<String, Any?>,
        path: String,
        findings: MutableList<TemplateValidationFinding>,
        checkFormats: Boolean? = null,
    ) {
        if (schema["type"] != "object") {
            findings.error(PARAMETER_SCHEMA_INVALID_TYPE, "$path.type", "parameter schema type must be 'object'")
            return
        }
        val properties = schema["properties"]
        if (properties != null && properties !is Map<*, *>) {
            findings.error(PARAMETER_SCHEMA_INVALID_TYPE, "$path.properties", "parameter schema properties must be an object")
            return
        }
        val formats = DataContracts.checksFormats(checkFormats, schema)
        val declared = (properties as? Map<*, *>)?.keys?.filterIsInstance<String>().orEmpty().toSet()
        (properties as? Map<*, *>)?.entries?.sortedBy { it.key.toString() }?.forEach { (rawName, definition) ->
            val name = rawName as? String ?: return@forEach
            if (!parameterNameRegex.matches(name)) {
                findings.error(PARAMETER_NAME_INVALID, "$path.properties", "parameter name '$name' is invalid")
            }
            if (name in reservedNames || reservedSuffixes.any(name::endsWith)) {
                findings.error(PARAMETER_NAME_RESERVED, "$path.properties", "parameter name '$name' collides with a reserved scope name")
            }
            if (definition !is Map<*, *> && definition !is Boolean) {
                findings.error(PARAMETER_TYPE_UNSUPPORTED, "$path.properties.$name", "parameter '$name' is not a JSON Schema")
                return@forEach
            }
            if (definition is Map<*, *> && definition.containsKey("default")) {
                defaultProblem(schema, name, definition, formats)?.let { problem ->
                    findings.error(PARAMETER_DEFAULT_TYPE_MISMATCH, "$path.properties.$name.default", "parameter '$name' default does not match its schema: $problem")
                }
            }
        }
        val required = schema["required"]
        if (required != null && required !is List<*>) {
            findings.error(PARAMETER_SCHEMA_INVALID_TYPE, "$path.required", "parameter schema required must be an array")
        } else {
            (required as? List<*>)?.filterIsInstance<String>().orEmpty().sorted().filterNot(declared::contains).forEach { name ->
                findings.error(PARAMETER_REQUIRED_UNKNOWN, "$path.required", "required parameter '$name' is not declared in properties")
            }
        }
    }

    /**
     * Why parameter [name]'s default does not validate against [definition], or null when it does.
     * The parameter is validated as the one property of an object that keeps the schema's `$defs`, so
     * a local pointer still resolves; a schema that cannot be read here (a reference that resolves to
     * nothing) is not judged, as the schema's own check reports it.
     */
    private fun defaultProblem(
        schema: Map<String, Any?>,
        name: String,
        definition: Map<*, *>,
        checkFormats: Boolean,
    ): String? {
        val probe = buildMap {
            put("type", "object")
            put("properties", mapOf(name to definition))
            schema["\$defs"]?.let { put("\$defs", it) }
        }
        return runCatching { PortableJsonSchema.validate(mapOf(name to definition["default"]), probe, checkFormats) }
            .getOrDefault(emptyList())
            .firstOrNull()
    }

    private fun MutableList<TemplateValidationFinding>.error(
        code: String,
        path: String,
        message: String,
    ) {
        add(TemplateValidationFinding(code, ValidationSeverity.ERROR, path, message))
    }
}
