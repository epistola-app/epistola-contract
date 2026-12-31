// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.SpecificationVersion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * What declaring a schema JSON Schema 2020-12 changes, measured: each case is judged by the
 * validator in the dialect it declares and again declared 2020-12, formats asserted as they are
 * where a data type is involved (contract ADR 0009 part 2), and either both judge the data alike
 * or they do not. [SchemaDialects.relabelFindings] flags every case the validator measures as
 * changing, and also those the specifications change where this validator happens not to: a
 * client validates a bundle with its own (ajv ignores `minContains` in draft 7, which this one
 * enforces). Formats in 2019-09 are the one change it does not flag: checking them where a data
 * type is involved is what part 2 asks.
 */
class SchemaDialectsMeasurementTest {
    private val mapper = jsonMapper { addModule(kotlinModule()) }

    private val asDeclared = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
    private val in2020 = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12) { builder ->
        builder.schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build())
    }

    data class Case(
        val dialect: String,
        val name: String,
        val schema: String,
        val data: String,
        /** Whether this validator judges the data otherwise once the schema is declared 2020-12. */
        val changes: Boolean,
        /** Whether [SchemaDialects.relabelFindings] flags the case. */
        val flagged: Boolean = changes,
    )

    private fun outcome(
        registry: SchemaRegistry,
        schema: String,
        data: String,
    ): String = runCatching {
        val errors = registry.getSchema(schema).validate(data, InputFormat.JSON)
        if (errors.isEmpty()) "valid" else "invalid"
    }.getOrElse { "refused: ${it::class.simpleName}" }

    private fun declared(
        dialect: String,
        schema: String,
    ): String {
        val node = mapper.readValue<Map<String, Any?>>(schema)
        return mapper.writeValueAsString(mapOf("\$schema" to dialect) + node)
    }

    /** Each case, and what each dialect makes of its data. */
    fun measured(): List<Triple<Case, String, String>> = CASES.map { case ->
        Triple(case, outcome(asDeclared, declared(case.dialect, case.schema), case.data), outcome(in2020, declared(SchemaDialectsCases.D2020, case.schema), case.data))
    }

    @Test
    fun `each case changes, or does not, when declared 2020-12`() {
        val wrong = measured().filter { (case, before, after) -> (before != after) != case.changes }
        assertEquals(emptyList<String>(), wrong.map { (case, before, after) -> "${case.dialect} ${case.name}: $before -> $after (expected changes=${case.changes})" })
    }

    companion object {
        val CASES: List<Case> = SchemaDialectsCases.ALL
    }
}

/** The measured cases, shared with the test of the keyword list. */
object SchemaDialectsCases {
    const val D4 = "http://json-schema.org/draft-04/schema#"
    const val D6 = "http://json-schema.org/draft-06/schema#"
    const val D7 = "http://json-schema.org/draft-07/schema#"
    const val D2019 = "https://json-schema.org/draft/2019-09/schema"
    const val D2020 = "https://json-schema.org/draft/2020-12/schema"

    private val dynamic = """{"${'$'}dynamicAnchor":"m","type":"object","properties":{"c":{"${'$'}dynamicRef":"#m"}},"required":["n"]}"""
    private val recursive = """{"${'$'}recursiveAnchor":true,"type":"object","properties":{"c":{"${'$'}recursiveRef":"#"}},"required":["n"]}"""
    private val common = """{"type":"object","properties":{"a":{"type":"string","minLength":2,"maxLength":4,"pattern":"^[a-z]+${'$'}","enum":["ab","abc","xyz"]},"n":{"type":"integer","minimum":1,"maximum":9,"multipleOf":1},"l":{"type":"array","items":{"type":"string"},"minItems":1,"maxItems":3,"uniqueItems":true}},"required":["a"],"patternProperties":{"^x-":{"type":"string"}},"additionalProperties":{"type":["string","integer","array"]},"allOf":[{"minProperties":1}],"anyOf":[{"required":["a"]}],"oneOf":[{"required":["a"]}],"not":{"required":["forbidden"]},"maxProperties":9,"title":"T","description":"D","default":{}}"""
    private val commonBad = """{"a":"q","n":0,"l":["a","a"],"x-1":3}"""
    private val since6 = """{"type":"object","properties":{"k":{"const":1},"c":{"type":"array","contains":{"type":"string"}}},"propertyNames":{"maxLength":3},"examples":[{}]}"""
    private val since6Bad = """{"k":2,"c":[1],"long":1}"""
    private val since7 = """{"if":{"type":"integer"},"then":{"minimum":10},"else":{"type":"string"},"${'$'}comment":"c","readOnly":false}"""
    private val refSibling = """{"definitions":{"s":{"type":"string"}},"properties":{"a":{"${'$'}ref":"#/definitions/s","maxLength":1}}}"""
    private val refExtension = """{"definitions":{"s":{"type":"string","maxLength":1}},"properties":{"a":{"${'$'}ref":"#/definitions/s","x-epistola-texts":{"sources":[{"tags":["decision"]}]}}}}"""
    private val refAnnotated = """{"definitions":{"s":{"type":"string","maxLength":1}},"properties":{"a":{"${'$'}ref":"#/definitions/s","description":"d","title":"t"}}}"""
    private val rootRef = """{"${'$'}ref":"#/definitions/o","definitions":{"o":{"type":"object","required":["a"]}}}"""
    private val email = """{"type":"object","properties":{"e":{"type":"string","format":"email"},"d":{"type":"string","format":"date"}}}"""
    private val emailBad = """{"e":"nope","d":"31-02-2026"}"""

    val ALL: List<SchemaDialectsMeasurementTest.Case> = listOf(
        // Draft 4
        SchemaDialectsMeasurementTest.Case(D4, "common keywords", common, commonBad, changes = false),
        SchemaDialectsMeasurementTest.Case(D4, "exclusiveMinimum as a flag", """{"minimum":5,"exclusiveMinimum":true}""", "5", changes = true),
        SchemaDialectsMeasurementTest.Case(D4, "id naming a subschema", """{"id":"http://example.com/r.json","definitions":{"a":{"id":"#foo","type":"string"}},"properties":{"x":{"${'$'}ref":"#foo"}}}""", """{"x":1}""", changes = true),
        SchemaDialectsMeasurementTest.Case(D4, "const", """{"const":1}""", "2", changes = true),
        SchemaDialectsMeasurementTest.Case(D4, "contains", """{"contains":{"type":"string"}}""", "[1]", changes = true),
        SchemaDialectsMeasurementTest.Case(D4, "propertyNames", """{"propertyNames":{"maxLength":1}}""", """{"ab":1}""", changes = true),
        SchemaDialectsMeasurementTest.Case(D4, "if and then", """{"if":{"type":"integer"},"then":{"minimum":10}}""", "1", changes = true),
        SchemaDialectsMeasurementTest.Case(D4, "dependencies", """{"dependencies":{"x":["y"]}}""", """{"x":1}""", changes = false, flagged = true),
        SchemaDialectsMeasurementTest.Case(D4, "formats", email, emailBad, changes = false),
        // Draft 6
        SchemaDialectsMeasurementTest.Case(D6, "common keywords", common, commonBad, changes = false),
        SchemaDialectsMeasurementTest.Case(D6, "const, contains, propertyNames, examples", since6, since6Bad, changes = false),
        SchemaDialectsMeasurementTest.Case(D6, "if and then", """{"if":{"type":"integer"},"then":{"minimum":10}}""", "1", changes = true),
        SchemaDialectsMeasurementTest.Case(D6, "dependencies", """{"dependencies":{"x":["y"]}}""", """{"x":1}""", changes = false, flagged = true),
        SchemaDialectsMeasurementTest.Case(D6, "formats", email, emailBad, changes = false),
        // Draft 7
        SchemaDialectsMeasurementTest.Case(D7, "common keywords", common, commonBad, changes = false),
        SchemaDialectsMeasurementTest.Case(D7, "const, contains, propertyNames, examples", since6, since6Bad, changes = false),
        SchemaDialectsMeasurementTest.Case(D7, "if, then, else, comment, readOnly", since7, "1", changes = false),
        SchemaDialectsMeasurementTest.Case(D7, "a reference with annotations beside it", refAnnotated, """{"a":"abc"}""", changes = false),
        SchemaDialectsMeasurementTest.Case(D7, "a reference with an extension keyword beside it", refExtension, """{"a":"abc"}""", changes = false),
        SchemaDialectsMeasurementTest.Case(D7, "a root reference beside its definitions", rootRef, "{}", changes = false),
        SchemaDialectsMeasurementTest.Case(D7, "formats", email, emailBad, changes = false),
        SchemaDialectsMeasurementTest.Case(D7, "a reference with a constraint beside it", refSibling, """{"a":"abc"}""", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "dependencies", """{"dependencies":{"x":["y"]}}""", """{"x":1}""", changes = false, flagged = true),
        SchemaDialectsMeasurementTest.Case(D7, "items as a list", """{"items":[{"type":"string"}]}""", "[1]", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "additionalItems", """{"items":[{"type":"string"}],"additionalItems":false}""", """["a",1]""", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "unevaluatedProperties", """{"properties":{"a":{}},"unevaluatedProperties":false}""", """{"b":1}""", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "unevaluatedItems", """{"unevaluatedItems":false}""", "[1]", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "dependentRequired", """{"dependentRequired":{"x":["y"]}}""", """{"x":1}""", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "dependentSchemas", """{"dependentSchemas":{"x":{"required":["y"]}}}""", """{"x":1}""", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "prefixItems", """{"prefixItems":[{"type":"string"}]}""", "[1]", changes = true),
        SchemaDialectsMeasurementTest.Case(D7, "minContains", """{"contains":{"type":"string"},"minContains":2}""", """["a"]""", changes = false, flagged = true),
        SchemaDialectsMeasurementTest.Case(D7, "maxContains", """{"contains":{"type":"string"},"maxContains":1}""", """["a","b"]""", changes = false, flagged = true),
        SchemaDialectsMeasurementTest.Case(D7, "dynamic reference", dynamic, """{"n":1,"c":{}}""", changes = true),
        // 2019-09
        SchemaDialectsMeasurementTest.Case(D2019, "common keywords", common, commonBad, changes = false),
        SchemaDialectsMeasurementTest.Case(D2019, "a reference with a constraint beside it", refSibling, """{"a":"abc"}""", changes = false),
        SchemaDialectsMeasurementTest.Case(D2019, "unevaluatedProperties", """{"properties":{"a":{}},"unevaluatedProperties":false}""", """{"b":1}""", changes = false),
        SchemaDialectsMeasurementTest.Case(D2019, "dependentRequired", """{"dependentRequired":{"x":["y"]}}""", """{"x":1}""", changes = false),
        SchemaDialectsMeasurementTest.Case(D2019, "minContains", """{"contains":{"type":"string"},"minContains":2}""", """["a"]""", changes = false),
        SchemaDialectsMeasurementTest.Case(D2019, "dependencies", """{"dependencies":{"x":["y"]}}""", """{"x":1}""", changes = false),
        SchemaDialectsMeasurementTest.Case(D2019, "formats", email, emailBad, changes = true, flagged = false),
        SchemaDialectsMeasurementTest.Case(D2019, "items as a list", """{"items":[{"type":"string"}]}""", "[1]", changes = true),
        SchemaDialectsMeasurementTest.Case(D2019, "additionalItems", """{"items":[{"type":"string"}],"additionalItems":false}""", """["a",1]""", changes = true),
        SchemaDialectsMeasurementTest.Case(D2019, "prefixItems", """{"prefixItems":[{"type":"string"}]}""", "[1]", changes = true),
        SchemaDialectsMeasurementTest.Case(D2019, "recursive reference", recursive, """{"n":1,"c":{}}""", changes = true),
        SchemaDialectsMeasurementTest.Case(D2019, "dynamic reference", dynamic, """{"n":1,"c":{}}""", changes = true),
    )
}

/** The keyword list against the measured cases: it flags what changes, and nothing that does not. */
class SchemaDialectsListTest {
    private val mapper = jsonMapper { addModule(kotlinModule()) }

    @Test
    fun `the list flags exactly the cases it should`() {
        val wrong = SchemaDialectsCases.ALL.filter { case ->
            val schema = mapOf("\$schema" to case.dialect) + mapper.readValue<Map<String, Any?>>(case.schema)
            SchemaDialects.relabelFindings(schema).isNotEmpty() != case.flagged
        }
        assertEquals(emptyList<String>(), wrong.map { "${it.dialect} ${it.name}: expected flagged=${it.flagged}" })
    }
}
