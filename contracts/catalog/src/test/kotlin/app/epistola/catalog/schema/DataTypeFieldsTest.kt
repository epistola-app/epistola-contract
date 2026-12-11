// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import app.epistola.catalog.protocol.DataTypeResource
import app.epistola.catalog.protocol.TextFields
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DataTypeFieldsTest {
    private val person = DataTypeResource("person", "Person", schema = mapOf("type" to "object", "properties" to mapOf("name" to mapOf("type" to "string"))))
    private val case = DataTypeResource(
        "case",
        "Case",
        schema = mapOf("type" to "object", "properties" to mapOf("applicant" to mapOf("\$ref" to "epistola:dataType/person"), "reference" to mapOf("type" to "string"))),
    )
    private val shared = DataTypeScope.of(DataTypeCatalog(null, null, "shared"), mapOf("person" to person))
    private val scope = DataTypeScope.of(DataTypeCatalog(null, null, "letters"), mapOf("person" to person, "case" to case)) { alias ->
        if (alias == "common") DataTypeDependency.Declared(shared) else DataTypeDependency.Undeclared
    }

    private fun fields(schema: Map<String, Any?>) = DataContracts.dataTypeFields(schema, scope).map { it.path to "${it.dataType.catalog.key}/${it.dataType.key}" }

    @Test
    fun `finds every place of a data type, at the root, in properties, list items and inside data types`() {
        val schema = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "case" to mapOf("\$ref" to "epistola:dataType/case"),
                "decisions" to mapOf("type" to "array", "items" to mapOf("type" to "object", "properties" to mapOf("party" to mapOf("\$ref" to "epistola:dataType/person")))),
                "sender" to mapOf("\$ref" to "epistola:dataType/common/person", "title" to "Sender"),
                "local" to mapOf("\$ref" to "#/\$defs/wrapper"),
                "missing" to mapOf("\$ref" to "epistola:dataType/nowhere"),
            ),
            "\$defs" to mapOf("wrapper" to mapOf("type" to "object", "properties" to mapOf("who" to mapOf("\$ref" to "epistola:dataType/person")))),
        )

        assertEquals(
            listOf(
                "case" to "letters/case",
                "case.applicant" to "letters/person",
                "decisions[].party" to "letters/person",
                "sender" to "shared/person",
                "local.who" to "letters/person",
            ),
            fields(schema),
        )
        assertEquals(listOf("" to "letters/case", "applicant" to "letters/person"), fields(mapOf("\$ref" to "epistola:dataType/case")), "a contract based on a data type")
        assertEquals(
            listOf("" to "letters/case", "applicant" to "letters/person"),
            fields(mapOf("allOf" to listOf(mapOf("\$ref" to "epistola:dataType/case"), mapOf("type" to "object", "properties" to mapOf("extra" to mapOf("type" to "string")))))),
            "one beside fields of its own",
        )
    }

    @Test
    fun `simple fields carry title, type, format and whether they are required, and a field reaches its own list item`() {
        val view = DataContracts.fieldView(
            mapOf(
                "type" to "object",
                "required" to listOf("case"),
                "properties" to mapOf(
                    "case" to mapOf("\$ref" to "epistola:dataType/case"),
                    "date" to mapOf("type" to listOf("string", "null"), "format" to "date", "title" to "Date"),
                    "decisions" to mapOf("type" to "array", "items" to mapOf("type" to "object", "properties" to mapOf("term" to mapOf("type" to "integer")))),
                ),
            ),
            scope,
        )
        val simple = TextFields.simpleFields(view)

        assertEquals(
            listOf(
                TextFields.SimpleField("case.applicant.name", null, "string", null, false),
                TextFields.SimpleField("case.reference", null, "string", null, false),
                TextFields.SimpleField("date", "Date", "string", "date", false),
                TextFields.SimpleField("decisions[].term", null, "integer", null, false),
            ),
            simple,
        )
        assertEquals(listOf("case.applicant.name", "case.reference", "date"), TextFields.simpleFields(view, throughLists = false).map { it.path })
        assertEquals("name", simple.first().label)
        assertTrue(TextFields.reaches("decisions[].note", "decisions[].term"))
        assertTrue(TextFields.reaches("decisions[].note", "date"))
        assertFalse(TextFields.reaches("note", "decisions[].term"))
        assertFalse(TextFields.reaches("decisions[].items[].note", "decisionsX[].term"))
    }
}
