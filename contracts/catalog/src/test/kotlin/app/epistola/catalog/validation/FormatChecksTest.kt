// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.validation

import app.epistola.catalog.archive.ArchiveContentProvider
import app.epistola.catalog.archive.CatalogArchive
import app.epistola.catalog.canonical.CatalogCanonicalizer
import app.epistola.catalog.migration.CatalogMigrationContext
import app.epistola.catalog.migration.CatalogSchemaMigrator
import app.epistola.catalog.migration.CatalogWireSchema.CURRENT_VERSION
import app.epistola.catalog.protocol.CatalogInfo
import app.epistola.catalog.protocol.CatalogManifest
import app.epistola.catalog.protocol.DataExampleEntry
import app.epistola.catalog.protocol.DataTypeResource
import app.epistola.catalog.protocol.PublisherInfo
import app.epistola.catalog.protocol.ReleaseInfo
import app.epistola.catalog.protocol.ResourceEntry
import app.epistola.catalog.protocol.TemplateResource
import app.epistola.catalog.schema.SchemaDialects
import app.epistola.template.model.Node
import app.epistola.template.model.Slot
import app.epistola.template.model.TemplateDocument
import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SpecificationVersion
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A template's `checkFormats` (contract ADR 0009 part 2): whether its contract's formats are checked. */
class FormatChecksTest {
    private val mapper = jsonMapper { addModule(kotlinModule()) }

    @Test
    fun `checkFormats decides whether a contract's formats are checked, in any dialect`() {
        // On: a 2020-12 contract, which would leave formats as notes, has them checked.
        assertEquals(listOf(INVALID to EXAMPLE), validate(template(D2020, checkFormats = true)).codesAndPaths())
        // Off: even draft 7, which checks formats on its own, leaves them as notes.
        assertEquals(emptyList(), validate(template(D7, checkFormats = false)).codesAndPaths())
        assertEquals(emptyList(), validate(template(D2020, checkFormats = false)).codesAndPaths())
        // Any other rule is checked either way.
        val tooLong = template(D7, checkFormats = false, email = mapOf("type" to "string", "format" to "email", "maxLength" to 3))
        assertEquals(listOf(INVALID to EXAMPLE), validate(tooLong).codesAndPaths())
    }

    @Test
    fun `without checkFormats a contract's formats are checked as its dialect has them, as before wire v9`() {
        assertEquals(listOf(INVALID to EXAMPLE), validate(template(D7, checkFormats = null)).codesAndPaths())
        assertEquals(listOf(INVALID to EXAMPLE), validate(template(D4, checkFormats = null)).codesAndPaths())
        assertEquals(emptyList(), validate(template(D2019, checkFormats = null)).codesAndPaths())
        assertEquals(emptyList(), validate(template(D2020, checkFormats = null)).codesAndPaths())
        assertEquals(emptyList(), validate(template(null, checkFormats = null)).codesAndPaths())
    }

    @Test
    fun `a contract that includes a data type has its formats checked whatever checkFormats says`() {
        val address = DataTypeResource("address", "Address", schema = mapOf("type" to "object", "properties" to mapOf("city" to mapOf("type" to "string"))))
        val includes = TemplateResource(
            "invoice",
            "Invoice",
            checkFormats = false,
            dataModel = mapOf(
                "\$schema" to D2020,
                "type" to "object",
                "properties" to mapOf("to" to mapOf("\$ref" to "epistola:dataType/address"), "email" to mapOf("type" to "string", "format" to "email")),
            ),
            dataExamples = listOf(DataExampleEntry("Bad", mapOf("email" to "hello"), key = "bad")),
            templateModel = document(),
            variants = emptyList(),
        )
        assertEquals(listOf(INVALID to EXAMPLE), validate(address, includes).codesAndPaths())
    }

    @Test
    fun `checkFormats is written when set, on or off, and left out when missing`() {
        val missing = mapper.valueToTree<ObjectNode>(template(D7, checkFormats = null))
        assertFalse(missing.has("checkFormats"), missing.toString())
        val off = mapper.valueToTree<ObjectNode>(template(D7, checkFormats = false))
        assertEquals(false, off["checkFormats"]?.asBoolean())
        val on = mapper.valueToTree<ObjectNode>(template(D7, checkFormats = true))
        assertEquals(true, on["checkFormats"]?.asBoolean())

        assertEquals(null, bind(detail(missing)).checkFormats)
        assertEquals(false, bind(detail(off)).checkFormats)
        assertEquals(true, bind(detail(on)).checkFormats)
    }

    @Test
    fun `the published v9 schema refuses a checkFormats that is not a boolean`() {
        val tree = detail(mapper.valueToTree<ObjectNode>(template(D7, checkFormats = true)))
        (tree["resource"] as ObjectNode).put("checkFormats", "yes")
        val result = CatalogSchemaMigrator.migrateResourceDetail("template", ByteArrayInputStream(mapper.writeValueAsBytes(tree)), CONTEXT, PATH)
        assertFalse(result.valid, result.toString())
    }

    @Test
    fun `which dialects check formats on their own is measured, not assumed`() {
        val registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
        val dialects = listOf(null, D4, D6, D7, D7.removeSuffix("#"), D7.replace("http:", "https:"), D2019, D2020)
        for (dialect in dialects) {
            val schema = buildMap {
                if (dialect != null) put("\$schema", dialect)
                put("type", "object")
                put("properties", mapOf("email" to mapOf("type" to "string", "format" to "email")))
            }
            val checked = registry.getSchema(mapper.writeValueAsString(schema)).validate("""{"email":"hello"}""", InputFormat.JSON).isNotEmpty()
            assertEquals(checked, SchemaDialects.formatsCheckedByDefault(schema), "dialect $dialect")
        }
        assertFalse(SchemaDialects.formatsCheckedByDefault(mapOf("\$schema" to "https://example.com/mine")))
    }

    @Test
    fun `a v8 release migrates unchanged, so its fingerprint still matches and its formats are checked as before`() {
        val tree = detail(mapper.valueToTree<ObjectNode>(template(D7, checkFormats = null)), version = 8)
        val result = CatalogSchemaMigrator.migrateResourceDetail("template", ByteArrayInputStream(mapper.writeValueAsBytes(tree)), CatalogMigrationContext(8, manifest()), PATH)
        assertTrue(result.valid, result.findings.toString())
        val migrated = assertNotNull(result.value).resource as TemplateResource
        assertEquals(null, migrated.checkFormats)

        // The release's fingerprint, computed by its publisher at v8, is verified over the migrated content.
        val asPublished = CatalogCanonicalizer.qualifiedFingerprint(archiveOf(template(D7, checkFormats = null)), CatalogCanonicalizer.releaseFingerprintVersion(8)).toString()
        assertTrue(CatalogCanonicalizer.matchesQualifiedFingerprint(archiveOf(migrated), asPublished))
        // Had the migration set checkFormats, it would not.
        assertFalse(CatalogCanonicalizer.matchesQualifiedFingerprint(archiveOf(migrated.copy(checkFormats = true)), asPublished))

        assertEquals(listOf(INVALID to EXAMPLE), validate(migrated).codesAndPaths())
    }

    private fun template(
        dialect: String?,
        checkFormats: Boolean?,
        email: Map<String, Any?> = mapOf("type" to "string", "format" to "email"),
    ) = TemplateResource(
        "invoice",
        "Invoice",
        checkFormats = checkFormats,
        dataModel = buildMap {
            if (dialect != null) put("\$schema", dialect)
            put("type", "object")
            put("properties", mapOf("email" to email))
        },
        dataExamples = listOf(DataExampleEntry("Bad", mapOf("email" to "hello"), key = "bad")),
        templateModel = document(),
        variants = emptyList(),
    )

    private fun archiveOf(resource: TemplateResource): CatalogArchive {
        val manifest = manifest().copy(resources = listOf(ResourceEntry("template", "invoice", "Invoice", detailUrl = "./resources/template/invoice.json")))
        val details = mapOf("template/invoice" to app.epistola.catalog.protocol.ResourceDetail(CURRENT_VERSION, resource))
        return CatalogArchive(manifest, details, setOf("catalog.json", "resources/template/invoice.json"), ArchiveContentProvider { ByteArrayInputStream("{}".toByteArray()) })
    }

    private fun detail(resource: ObjectNode, version: Int = CURRENT_VERSION): ObjectNode = mapper.createObjectNode().apply {
        put("schemaVersion", version)
        set("resource", resource.deepCopy().put("type", "template"))
    }

    private fun bind(detail: ObjectNode): TemplateResource {
        val result = CatalogSchemaMigrator.migrateResourceDetail("template", ByteArrayInputStream(mapper.writeValueAsBytes(detail)), CONTEXT, PATH)
        assertTrue(result.valid, result.findings.toString())
        return assertNotNull(result.value).resource as TemplateResource
    }

    private fun document() = TemplateDocument(
        modelVersion = 1,
        root = "root",
        nodes = mapOf("root" to Node(id = "root", type = "root", slots = listOf("main"))),
        slots = mapOf("main" to Slot(id = "main", nodeId = "root", name = "children", children = emptyList())),
    )

    private fun manifest(version: Int = CURRENT_VERSION) = CatalogManifest(
        version,
        CatalogInfo("letters", "Letters").withNamespace(REGISTRY, NAMESPACE),
        PublisherInfo("Epistola"),
        ReleaseInfo("1.0.0"),
        resources = emptyList(),
    )

    private fun validate(vararg resources: app.epistola.catalog.protocol.CatalogResource): List<CatalogValidationFinding> {
        val manifest = manifest().copy(resources = resources.map { ResourceEntry(it.type, it.key, it.name, detailUrl = "./resources/${it.type}/${it.key}.json") })
        val details = resources.associate { "${it.type}/${it.key}" to app.epistola.catalog.protocol.ResourceDetail(CURRENT_VERSION, it) }
        val paths = details.keys.mapTo(mutableSetOf("catalog.json")) { "resources/$it.json" }
        val content = ArchiveContentProvider { ByteArrayInputStream("{}".toByteArray()) }
        val fingerprint = CatalogCanonicalizer.currentQualifiedFingerprint(CatalogArchive(manifest, details, paths, content)).toString()
        val archive = CatalogArchive(manifest.copy(release = manifest.release.copy(fingerprint = fingerprint)), details, paths, content)
        return CatalogValidator.validate(archive).findings
    }

    private fun List<CatalogValidationFinding>.codesAndPaths() = map { it.code to it.path }

    private companion object {
        const val REGISTRY = "exchange.epistola.app"
        const val NAMESPACE = "epistola"
        const val D4 = "http://json-schema.org/draft-04/schema#"
        const val D6 = "http://json-schema.org/draft-06/schema#"
        const val D7 = "http://json-schema.org/draft-07/schema#"
        const val D2019 = "https://json-schema.org/draft/2019-09/schema"
        const val D2020 = "https://json-schema.org/draft/2020-12/schema"
        const val PATH = "resources/template/invoice.json"
        const val EXAMPLE = "resources/template/invoice.json.resource.dataExamples[0].data"
        val INVALID = CatalogValidationCodes.TEMPLATE_DATA_EXAMPLE_INVALID
        val CONTEXT = CatalogMigrationContext(CURRENT_VERSION, CatalogManifest(CURRENT_VERSION, CatalogInfo("letters", "Letters").withNamespace(REGISTRY, NAMESPACE), PublisherInfo("Epistola"), ReleaseInfo("1.0.0"), resources = emptyList()))
    }
}
