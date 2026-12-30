// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.validation

import app.epistola.catalog.migration.CatalogWireSchema
import app.epistola.catalog.protocol.CatalogDependency
import app.epistola.catalog.protocol.CatalogReferences
import app.epistola.catalog.protocol.ResourceDetail
import app.epistola.catalog.protocol.TemplateResource
import app.epistola.catalog.protocol.TextAlternative
import app.epistola.catalog.protocol.TextDataType
import app.epistola.catalog.protocol.TextFields
import app.epistola.catalog.protocol.TextPlaceholder
import app.epistola.catalog.protocol.TextResource
import app.epistola.catalog.protocol.TextRole
import app.epistola.template.model.Node
import app.epistola.template.model.Slot
import app.epistola.template.model.TemplateDocument
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.jsonMapper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Same source selection cases as npm and the published configuration schema. */
class TextOffersTest {
    private val mapper = jsonMapper()
    private val kotlinMapper = jacksonObjectMapper()
    private fun read(path: String) = requireNotNull(javaClass.getResourceAsStream("/META-INF/epistola-catalog/$path")).use(mapper::readTree)

    @Test
    fun `shared offers match the published schema and Kotlin rules`() {
        @Suppress("UNCHECKED_CAST")
        val schema = mapper.convertValue(read("schemas/text-offer-v1.json"), Map::class.java) as Map<String, Any?>
        val sources = read("schemas/text-offer-v1.json")["properties"]["sources"]
        assertEquals(TextFields.MAX_SOURCES, sources["maxItems"].asInt())
        read("fixtures/v1/text-offers.json")["cases"].forEach { case ->
            val name = case["name"].asString()
            val raw = mapper.convertValue(case["offer"], Any::class.java)
            val valid = case["valid"].asBoolean()
            assertEquals(valid, PortableJsonSchema.validate(raw, schema).isEmpty(), "schema: $name")
            val field = TextFields.at(mapOf("\$ref" to TextFields.FIELD_SCHEMA, TextFields.TEXTS to raw), "")!!
            assertEquals(valid, field.problems.isEmpty(), "Kotlin: $name: ${field.problems}")
            if (!valid) assertNull(field.offer, "malformed offers never broaden selection: $name")
            case["probes"]?.forEach { probe ->
                val catalog = probe["catalog"].takeUnless { it.isNull }?.asString()
                val tags = probe["tags"].toList().map { it.asString() }
                assertEquals(probe["takes"].asBoolean(), field.offer!!.takes(catalog, probe["key"].asString(), tags), name)
            }
        }
    }

    @Test
    fun `external explicitly listed keys are references without any examples`() {
        val model = mapOf(
            "properties" to mapOf(
                "note" to mapOf(
                    "\$ref" to TextFields.FIELD_SCHEMA,
                    TextFields.TEXTS to mapOf("sources" to listOf(mapOf("catalog" to "legal", "texts" to listOf("chosen-text")))),
                ),
            ),
        )
        val references = mutableListOf<CatalogReferences.Reference>()
        CatalogReferences.inTextFields(model, "template", references)
        assertTrue(references.any { it.alias == "legal" && it.key == "chosen-text" && it.path.endsWith("/sources/0/texts/0") })
    }

    @Test
    fun `wildcard keys resolve through declared dependencies only and preserve unknown results`() {
        val document = TemplateDocument(
            root = "n-root",
            nodes = mapOf("n-root" to Node("n-root", "root", slots = listOf("s-root"))),
            slots = mapOf("s-root" to Slot("s-root", "n-root", "children")),
        )
        val schema = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "note" to mapOf(
                    "\$ref" to TextFields.FIELD_SCHEMA,
                    TextFields.TEXTS to mapOf("sources" to listOf(mapOf("catalog" to "*", "texts" to listOf("chosen-text")))),
                ),
            ),
        )
        val template = TemplateResource("letter", "Letter", dataModel = schema, templateModel = document, variants = emptyList())
        val visited = mutableListOf<CatalogResourceReference>()
        fun report(resolution: ResourceResolution, declared: Boolean = true): List<CatalogValidationFinding> {
            visited.clear()
            val context = ResourceValidationContext(
                catalogKey = "letters",
                resources = emptyMap(),
                paths = emptySet(),
                catalogDependencies = if (declared) listOf(CatalogDependency("exchange.example", "legal-team", "legal-content", alias = "legal")) else emptyList(),
                dependencyResolver = CatalogDependencyResolver { reference ->
                    visited += reference
                    resolution
                },
            )
            return ResourceValidator.validate(ResourceDetail(CatalogWireSchema.CURRENT_VERSION, template), context, "template").findings
                .filter { it.path.contains("/sources/") }
        }
        assertTrue(report(ResourceResolution.PRESENT).isEmpty())
        assertTrue(visited.all { it.catalogKey == "legal-content" && it.namespace == "legal-team" && it.key == "chosen-text" })
        assertEquals(1, visited.size)
        assertEquals(listOf(CatalogValidationCodes.RESOURCE_REFERENCE_MISSING), report(ResourceResolution.MISSING).map { it.code })
        assertTrue(report(ResourceResolution.UNKNOWN).isEmpty(), "an unavailable dependency does not prove a key is missing")
        assertEquals(listOf(CatalogValidationCodes.RESOURCE_REFERENCE_MISSING), report(ResourceResolution.PRESENT, declared = false).map { it.code })
        assertTrue(visited.isEmpty(), "an unrelated catalog is never queried")
    }

    @Test
    fun `policy inclusion and expression shapes match shared npm fixtures`() {
        fun offer(node: tools.jackson.databind.JsonNode): TextFields.Offer {
            val raw = mapper.convertValue(node, Any::class.java)
            return TextFields.at(mapOf("\$ref" to TextFields.FIELD_SCHEMA, TextFields.TEXTS to raw), "")!!.offer!!
        }
        read("fixtures/v1/text-offers.json")["comparisons"].forEach { case ->
            assertEquals(case["covers"].asBoolean(), offer(case["after"]).covers(offer(case["before"])), case["name"].asString())
        }
        @Suppress("UNCHECKED_CAST")
        val schema = mapper.convertValue(read("schemas/text-content-v1.json"), Map::class.java) as Map<String, Any?>
        val placeholders = read("fixtures/v1/text-placeholders.json")
        placeholders["cases"].forEach { case ->
            assertEquals(case["valid"].asBoolean(), PortableJsonSchema.validate(mapper.convertValue(case["content"], Any::class.java), schema).isEmpty(), case["name"].asString())
        }
        @Suppress("UNCHECKED_CAST")
        val placeholderSchema = mapper.convertValue(read("schemas/resource-detail-v9.schema.json")["\$defs"]["TextPlaceholder"], Map::class.java) as Map<String, Any?>
        placeholders["placeholders"].forEach { case ->
            assertEquals(case["valid"].asBoolean(), PortableJsonSchema.validate(mapper.convertValue(case["placeholder"], Any::class.java), placeholderSchema).isEmpty(), case["name"].asString())
        }
    }

    @Test
    fun `saving checks a placeholder as the wire schema does, for every placeholder that parses`() {
        var checked = 0
        read("fixtures/v1/text-placeholders.json")["placeholders"].forEach { case ->
            val placeholder = runCatching { kotlinMapper.convertValue(case["placeholder"], TextPlaceholder::class.java) }.onFailure { if (case["valid"].asBoolean()) throw it }.getOrNull() ?: return@forEach
            checked++
            val text = TextResource(
                key = "t",
                name = "T",
                roles = mapOf("case" to TextRole("Case", TextDataType("epistola:dataType/case"))),
                placeholders = listOf(placeholder),
                alternatives = listOf(TextAlternative(mapOf(TextFields.LOCALE to "en"), mapOf("type" to "doc", "content" to emptyList<Any>()))),
            )
            val problems = TextFields.placeholderProblems(text).filterNot { "which the text does not name" in it }
            assertEquals(case["valid"].asBoolean(), problems.isEmpty(), "${case["name"].asString()}: $problems")
        }
        assertTrue(checked >= 10, "the fixture's placeholders parse: $checked did")
    }

    @Test
    fun `rich text v2 and a text's content keep v1's definitions, apart from what they add`() {
        @Suppress("UNCHECKED_CAST")
        fun defs(schema: String) = mapper.convertValue(read("schemas/$schema")["\$defs"], Map::class.java) as Map<String, Any?>

        @Suppress("UNCHECKED_CAST")
        fun inline(defs: Map<String, Any?>) = ((defs["inlineNode"] as Map<String, Any?>)["oneOf"] as List<Map<String, Any?>>).map { it["\$ref"] }
        val v1 = defs("richtext-block-v1.json")
        // Each schema's own definitions, and those of them that are inline nodes.
        mapOf(
            "richtext-block-v2.json" to (listOf("value", "blank", "usedText") to listOf("value", "blank")),
            "text-content-v1.json" to (listOf("field") to listOf("field")),
        ).forEach { (schema, own) ->
            val (added, inlineAdded) = own
            val defs = defs(schema)
            assertEquals(v1 - "inlineNode", defs - "inlineNode" - added.toSet(), "$schema: the definitions it shares with v1")
            assertEquals(inline(v1) + inlineAdded.map { "#/\$defs/$it" }, inline(defs), "$schema: inline nodes")
        }
    }
}
