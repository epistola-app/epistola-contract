// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.validation

import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_DEFAULT_TYPE_MISMATCH
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_NAME_RESERVED
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_REQUIRED_UNKNOWN
import app.epistola.catalog.validation.TemplateValidationCodes.PARAMETER_TYPE_UNSUPPORTED
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ParameterSchemaValidatorTest {
    @Test
    fun `validates a standalone schema without a synthetic template document`() {
        val report = ParameterSchemaValidator.validate(
            mapOf(
                "type" to "object",
                "properties" to mapOf(
                    "sys" to mapOf("type" to "string"),
                    "count" to mapOf("type" to "integer", "default" to "one"),
                ),
                "required" to listOf("missing"),
            ),
        )

        assertEquals(
            listOf(
                PARAMETER_NAME_RESERVED,
                PARAMETER_DEFAULT_TYPE_MISMATCH,
                PARAMETER_REQUIRED_UNKNOWN,
            ),
            report.findings.map(TemplateValidationFinding::code),
        )
        assertTrue(report.findings.all { it.path.startsWith("parameterSchema.") })
    }

    private fun findings(vararg parameters: Pair<String, Any?>) = ParameterSchemaValidator.validate(mapOf("type" to "object", "properties" to mapOf(*parameters)))
        .findings.map { it.code to it.path }

    private val address = mapOf(
        "type" to "object",
        // Its properties are data, not parameters: the parameter name rule is not theirs.
        "properties" to mapOf("Street" to mapOf("type" to "string", "minLength" to 2), "index" to mapOf("type" to "integer")),
        "required" to listOf("Street"),
    )

    @Test
    fun `a parameter is any schema a data contract's field may be (ADR 0012)`() {
        assertEquals(
            emptyList(),
            findings(
                "address" to address,
                "previous" to address + ("type" to listOf("object", "null")),
                "lines" to mapOf("type" to "array", "items" to address),
                "matrix" to mapOf("type" to "array", "items" to mapOf("type" to "array", "items" to mapOf("type" to "number"))),
                "either" to mapOf("type" to listOf("string", "number")),
                "anything" to emptyMap<String, Any?>(),
                "always" to true,
            ),
        )
    }

    @Test
    fun `a parameter that is not a schema is refused`() {
        assertEquals(
            listOf(PARAMETER_TYPE_UNSUPPORTED to "parameterSchema.properties.word"),
            findings("word" to "string"),
        )
    }

    @Test
    fun `a default validates against its parameter's schema, as an example against a contract`() {
        assertEquals(
            listOf(
                PARAMETER_DEFAULT_TYPE_MISMATCH to "parameterSchema.properties.badAddress.default",
                PARAMETER_DEFAULT_TYPE_MISMATCH to "parameterSchema.properties.badLines.default",
                PARAMETER_DEFAULT_TYPE_MISMATCH to "parameterSchema.properties.tooShort.default",
            ),
            findings(
                "address" to address + ("default" to mapOf("Street" to "Neude 1")),
                "lines" to mapOf("type" to "array", "items" to address, "default" to listOf(mapOf("Street" to "Neude 1"))),
                "maybe" to mapOf("type" to listOf("string", "null"), "default" to null),
                "badAddress" to address + ("default" to "Neude 1"),
                "badLines" to mapOf("type" to "array", "items" to address, "default" to listOf(mapOf("index" to 1))),
                "tooShort" to address + ("default" to mapOf("Street" to "N")),
            ),
        )
    }

    @Test
    fun `a default reaches the schema's own definitions`() {
        val report = ParameterSchemaValidator.validate(
            mapOf(
                "type" to "object",
                "\$defs" to mapOf("code" to mapOf("type" to "string", "enum" to listOf("A", "B"))),
                "properties" to mapOf(
                    "good" to mapOf("\$ref" to "#/\$defs/code", "default" to "A"),
                    "bad" to mapOf("\$ref" to "#/\$defs/code", "default" to "C"),
                ),
            ),
        )
        assertEquals(listOf(PARAMETER_DEFAULT_TYPE_MISMATCH to "parameterSchema.properties.bad.default"), report.findings.map { it.code to it.path })
    }
}
