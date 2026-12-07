// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.validation

import app.epistola.catalog.archive.ArchiveContentProvider
import app.epistola.catalog.archive.CatalogArchive
import app.epistola.catalog.archive.CatalogArchiveReader
import app.epistola.catalog.archive.CatalogArchiveWriter
import app.epistola.catalog.canonical.CatalogCanonicalizer
import app.epistola.catalog.migration.CatalogMigrationCodes
import app.epistola.catalog.migration.CatalogMigrationContext
import app.epistola.catalog.migration.CatalogSchemaMigrator
import app.epistola.catalog.migration.CatalogWireSchema.CURRENT_VERSION
import app.epistola.catalog.protocol.CatalogDependency
import app.epistola.catalog.protocol.CatalogInfo
import app.epistola.catalog.protocol.CatalogManifest
import app.epistola.catalog.protocol.DataExampleEntry
import app.epistola.catalog.protocol.DataTypeExampleEntry
import app.epistola.catalog.protocol.DataTypeResource
import app.epistola.catalog.protocol.DependencyRef
import app.epistola.catalog.protocol.PublisherInfo
import app.epistola.catalog.protocol.ReleaseInfo
import app.epistola.catalog.protocol.ResourceDetail
import app.epistola.catalog.protocol.ResourceEntry
import app.epistola.catalog.protocol.StencilResource
import app.epistola.catalog.protocol.TemplateResource
import app.epistola.catalog.schema.DataTypeCatalog
import app.epistola.catalog.schema.DataTypeDependency
import app.epistola.catalog.schema.DataTypeScope
import app.epistola.catalog.schema.SchemaFindingCodes
import app.epistola.template.model.Node
import app.epistola.template.model.Slot
import app.epistola.template.model.TemplateDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Data types in a catalog (wire v9, contract ADR 0009), as the catalog validator judges them. */
class DataTypeValidationTest {
    private val address = DataTypeResource(
        "address",
        "Address",
        schema = mapOf(
            "type" to "object",
            "properties" to mapOf("street" to mapOf("type" to "string"), "city" to mapOf("type" to "string")),
            "required" to listOf("street", "city"),
        ),
        dataExamples = listOf(DataTypeExampleEntry("utrecht", "Utrecht", mapOf("street" to "Neude 1", "city" to "Utrecht"))),
    )

    @Test
    fun `a v9 archive with a data type, a contract including it and an example taken from it round-trips and is valid`() {
        val invoice = template(
            dataModel = mapOf("type" to "object", "properties" to mapOf("billing" to mapOf("\$ref" to "epistola:dataType/address", "description" to "Where it goes"))),
            examples = listOf(DataExampleEntry("Standard", mapOf("billing" to mapOf("\$epistolaExample" to "epistola:dataType/address#utrecht")), key = "standard")),
        )
        val bytes = archiveBytes(address, invoice)

        val report = CatalogValidator.validate(ByteArrayInputStream(bytes))

        assertEquals(emptyList(), report.findings)
        val read = CatalogArchiveReader.read(ByteArrayInputStream(bytes))
        val archive = assertNotNull(read.archive, read.findings.toString())
        assertEquals(CURRENT_VERSION, archive.manifest.schemaVersion)
        assertEquals(address, archive.resourceDetails.getValue("dataType/address").resource)
        assertEquals(invoice, archive.resourceDetails.getValue("template/invoice").resource, "references, in schemas and in examples, are stored as written")
    }

    @Test
    fun `a data type's detail binds through the published v9 schema, and an unknown member is refused`() {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/META-INF/epistola-catalog/fixtures/v1/data-types/address-detail.json")).use { it.readAllBytes() }
        val context = CatalogMigrationContext(CURRENT_VERSION, CatalogArchiveReader.read(ByteArrayInputStream(archiveBytes(address))).archive!!.manifest)
        val bound = CatalogSchemaMigrator.migrateResourceDetail("dataType", ByteArrayInputStream(bytes), context, "resources/dataType/address.json")
        val resource = assertNotNull(bound.value, bound.findings.toString()).resource as DataTypeResource
        assertEquals("utrecht", resource.dataExamples!!.first().key)

        val misspelled = String(bytes).replace("\"dataExamples\"", "\"examples\"").toByteArray()
        val refused = CatalogSchemaMigrator.migrateResourceDetail("dataType", ByteArrayInputStream(misspelled), context, "resources/dataType/address.json")
        assertEquals(listOf(CatalogMigrationCodes.SCHEMA_UNKNOWN to "resources/dataType/address.json.resource.examples"), refused.findings.map { it.code to it.path })
    }

    @Test
    fun `an example is validated resolved, against the resolved contract`() {
        val invoice = template(
            dataModel = mapOf("type" to "object", "properties" to mapOf("billing" to mapOf("\$ref" to "epistola:dataType/address", "required" to listOf("postalCode")))),
            examples = listOf(DataExampleEntry("Standard", mapOf("billing" to mapOf("\$epistolaExample" to "epistola:dataType/address#utrecht")), key = "standard")),
        )

        val findings = validate(address, invoice)

        assertEquals(listOf(CatalogValidationCodes.TEMPLATE_DATA_EXAMPLE_INVALID to "resources/template/invoice.json.resource.dataExamples[0].data"), findings.codesAndPaths())
        assertTrue("postalCode" in findings.single().message, findings.toString())
    }

    @Test
    fun `references that do not resolve are findings, pointing at the reference`() {
        val invoice = template(
            dataModel = mapOf(
                "type" to "object",
                "properties" to mapOf(
                    "a" to mapOf("\$ref" to "epistola:dataType/nothing"),
                    "b" to mapOf("\$ref" to "epistola:dataType/address#/properties/city"),
                    "c" to mapOf("\$ref" to "https://schemas.example.org/address.json"),
                ),
            ),
            examples = listOf(DataExampleEntry("Standard", mapOf("a" to 1), key = "standard")),
        )

        val path = "resources/template/invoice.json.resource.dataModel#/properties"
        assertEquals(
            listOf(
                SchemaFindingCodes.DATA_TYPE_MISSING to "$path/a/\$ref",
                SchemaFindingCodes.REFERENCE_FRAGMENT to "$path/b/\$ref",
                SchemaFindingCodes.REFERENCE_EXTERNAL to "$path/c/\$ref",
            ),
            validate(address, invoice).codesAndPaths(),
            "and the examples are not judged against a contract that cannot be resolved",
        )
    }

    @Test
    fun `a reference to a schema on the web is an error from wire v9 and a warning in content written before it`() {
        val invoice = template(dataModel = mapOf("type" to "object", "properties" to mapOf("a" to mapOf("\$ref" to "https://schemas.example.org/address.json"))))

        fun severity(sourceVersion: Int): ValidationSeverity {
            val catalog = archive(invoice).also { it.sourceSchemaVersion = sourceVersion }
            return CatalogValidator.validate(catalog).findings.single { it.code == SchemaFindingCodes.REFERENCE_EXTERNAL }.severity
        }

        assertEquals(ValidationSeverity.ERROR, severity(9))
        assertEquals(ValidationSeverity.WARNING, severity(8))
    }

    @Test
    fun `a data type that includes itself, a schema with an id, and a property named example are refused`() {
        val loopA = DataTypeResource("loop-a", "A", schema = mapOf("type" to "object", "properties" to mapOf("b" to mapOf("\$ref" to "epistola:dataType/loop-b"))))
        val loopB = DataTypeResource("loop-b", "B", schema = mapOf("type" to "object", "properties" to mapOf("a" to mapOf("\$ref" to "epistola:dataType/loop-a"))))
        val identified = DataTypeResource("money", "Money", schema = mapOf("\$id" to "https://acme.com/money.json", "type" to "number"))
        val reserved = DataTypeResource("tagged", "Tagged", schema = mapOf("type" to "object", "properties" to mapOf("\$epistolaExample" to mapOf("type" to "string"))))

        assertEquals(
            listOf(
                SchemaFindingCodes.DATA_TYPE_CYCLE to "resources/dataType/loop-a.json.resource.schema#/properties/b/\$ref",
                SchemaFindingCodes.DATA_TYPE_CYCLE to "resources/dataType/loop-b.json.resource.schema#/properties/a/\$ref",
                SchemaFindingCodes.DATA_TYPE_ID_PRESENT to "resources/dataType/money.json.resource.schema#/\$id",
                SchemaFindingCodes.PROPERTY_RESERVED to "resources/dataType/tagged.json.resource.schema#/properties/\$epistolaExample",
            ),
            validate(loopA, loopB, identified, reserved).codesAndPaths(),
        )
    }

    @Test
    fun `where a data type is involved the schema is 2020-12 and its formats are checked, elsewhere neither changes`() {
        val draft7 = "http://json-schema.org/draft-07/schema#"
        val contact = DataTypeResource(
            "contact",
            "Contact",
            schema = mapOf("type" to "object", "properties" to mapOf("email" to mapOf("type" to "string", "format" to "email"))),
            dataExamples = listOf(DataTypeExampleEntry("broken", "Broken", mapOf("email" to "not an address"))),
        )
        val includes = template(
            dataModel = mapOf("type" to "object", "properties" to mapOf("to" to mapOf("\$ref" to "epistola:dataType/contact"), "on" to mapOf("type" to "string", "format" to "date"))),
            examples = listOf(DataExampleEntry("Bad date", mapOf("to" to mapOf("email" to "a@b.nl"), "on" to "31-02-2026"), key = "bad-date")),
        )
        assertEquals(
            listOf(
                CatalogValidationCodes.DATA_TYPE_EXAMPLE_INVALID to "resources/dataType/contact.json.resource.dataExamples[0].data",
                CatalogValidationCodes.TEMPLATE_DATA_EXAMPLE_INVALID to "resources/template/invoice.json.resource.dataExamples[0].data",
            ),
            validate(contact, includes).codesAndPaths(),
        )

        val inDraft7 = template(dataModel = mapOf("\$schema" to draft7, "type" to "object", "properties" to mapOf("to" to mapOf("\$ref" to "epistola:dataType/address"))), examples = emptyList())
        assertEquals(listOf(SchemaFindingCodes.DIALECT_UNSUPPORTED to "resources/template/invoice.json.resource.dataModel#/\$schema"), validate(address, inDraft7).codesAndPaths())

        // A contract without data types is judged as before: its dialect kept, its formats as that dialect has them.
        val plain = template(
            dataModel = mapOf("\$schema" to draft7, "type" to "object", "properties" to mapOf("on" to mapOf("type" to "string", "format" to "date"))),
            examples = listOf(DataExampleEntry("Fine", mapOf("on" to "2026-02-28"), key = "fine")),
        )
        assertEquals(emptyList(), validate(plain).codesAndPaths())
    }

    @Test
    fun `a data type's examples are held to its key rules and to the resolved data type, references resolved`() {
        val party = DataTypeResource(
            "party",
            "Party",
            schema = mapOf("type" to "object", "properties" to mapOf("address" to mapOf("\$ref" to "epistola:dataType/address")), "required" to listOf("address")),
            dataExamples = listOf(
                DataTypeExampleEntry("jansen", "Jansen", mapOf("address" to mapOf("\$epistolaExample" to "epistola:dataType/address#utrecht"))),
                DataTypeExampleEntry("jansen", "Jansen", mapOf("address" to mapOf("\$epistolaExample" to "epistola:dataType/address#amsterdam"))),
                DataTypeExampleEntry("Bad", "Empty", emptyMap<String, Any?>()),
            ),
        )
        val currency = DataTypeResource("currency", "Currency", schema = mapOf("type" to "string", "enum" to listOf("EUR")), dataExamples = listOf(DataTypeExampleEntry("usd", "Dollar", "USD")))

        val path = "resources/dataType"
        assertEquals(
            listOf(
                CatalogValidationCodes.DATA_TYPE_EXAMPLE_INVALID to "$path/currency.json.resource.dataExamples[0].data",
                CatalogValidationCodes.DATA_TYPE_EXAMPLE_NAME_DUPLICATE to "$path/party.json.resource.dataExamples[1].name",
                CatalogValidationCodes.DATA_TYPE_EXAMPLE_KEY_DUPLICATE to "$path/party.json.resource.dataExamples[1].key",
                SchemaFindingCodes.EXAMPLE_MISSING to "$path/party.json.resource.dataExamples[1].data#/address",
                CatalogValidationCodes.DATA_TYPE_EXAMPLE_KEY_INVALID to "$path/party.json.resource.dataExamples[2].key",
                CatalogValidationCodes.DATA_TYPE_EXAMPLE_INVALID to "$path/party.json.resource.dataExamples[2].data",
            ).sortedBy { it.second },
            validate(address, party, currency).codesAndPaths().sortedBy { it.second },
        )
    }

    @Test
    fun `a stencil's parameter schema is checked as a data contract is (ADR 0012)`() {
        val broken = stencil("broken-card", mapOf("type" to "object", "properties" to mapOf("code" to mapOf("\$ref" to "#/\$defs/missing"))))
        // The subset never looked at a value rule, so this passed it (ADR 0012, compatibility).
        val unreadable = stencil("pattern-card", mapOf("type" to "object", "properties" to mapOf("code" to mapOf("type" to "string", "pattern" to "("))))
        val objects = stencil(
            "order-card",
            mapOf(
                "type" to "object",
                "properties" to mapOf(
                    "customer" to mapOf("type" to "object", "properties" to mapOf("Name" to mapOf("type" to "string"))),
                    "lines" to mapOf("type" to "array", "items" to mapOf("type" to "object")),
                ),
            ),
        )

        assertEquals(
            listOf(
                CatalogValidationCodes.STENCIL_PARAMETER_SCHEMA_INVALID to "resources/stencil/broken-card.json.resource.parameterSchema",
                CatalogValidationCodes.STENCIL_PARAMETER_SCHEMA_INVALID to "resources/stencil/pattern-card.json.resource.parameterSchema",
            ),
            validate(broken, unreadable, objects).codesAndPaths(),
        )
    }

    @Test
    fun `a stencil's parameters may come from a data type, judged on the resolved schema within the widened subset`() {
        val contact = DataTypeResource(
            "contact",
            "Contact",
            schema = mapOf(
                "type" to "object",
                "properties" to mapOf(
                    "email" to mapOf("type" to listOf("string", "null"), "format" to "email"),
                    "phone" to mapOf("type" to "string", "pattern" to "^[0-9+ ]+$"),
                ),
            ),
        )
        val nested = DataTypeResource("person", "Person", schema = mapOf("type" to "object", "properties" to mapOf("address" to mapOf("\$ref" to "epistola:dataType/address"))))
        val fromContact = stencil("contact-card", mapOf("\$ref" to "epistola:dataType/contact", "properties" to mapOf("label" to mapOf("type" to "string"))))
        val fromPerson = stencil("person-card", mapOf("\$ref" to "epistola:dataType/person"))

        assertEquals(
            emptyList(),
            validate(address, contact, nested, fromContact, fromPerson).codesAndPaths(),
            "an object data type is a parameter too (ADR 0012), and so are a nullable type, any format and value rules",
        )
    }

    @Test
    fun `a data type in another catalog is named by a declared alias, checked through the consumer's resolver`() {
        val invoice = template(dataModel = mapOf("type" to "object", "properties" to mapOf("a" to mapOf("\$ref" to "epistola:dataType/common/address"), "b" to mapOf("\$ref" to "epistola:dataType/other/address"))))
        val common = CatalogDependency(REGISTRY, NAMESPACE, "common", "1.0.0", "v6:" + "0".repeat(64), alias = "common")
        val catalog = archive(invoice, catalogDependencies = listOf(common), dependencies = listOf(DependencyRef.DataType("common", "address")))

        val resolved = CatalogValidator.validate(catalog, CatalogValidationPolicy(dependencyResolver = { ResourceResolution.PRESENT })).findings
        val missing = CatalogValidator.validate(catalog, CatalogValidationPolicy(dependencyResolver = { ResourceResolution.MISSING })).findings

        val path = "resources/template/invoice.json.resource.dataModel#/properties"
        assertEquals(listOf(CatalogValidationCodes.DEPENDENCY_CATALOG_UNDECLARED to "$path/b/\$ref"), resolved.codesAndPaths())
        assertTrue(CatalogValidationCodes.RESOURCE_REFERENCE_MISSING to "$path/a/\$ref" in missing.codesAndPaths(), missing.toString())
    }

    @Test
    fun `a consumer's own data type scope is followed into another catalog, its examples too`() {
        val invoice = template(
            dataModel = mapOf("type" to "object", "properties" to mapOf("billing" to mapOf("\$ref" to "epistola:dataType/common/address", "required" to listOf("postalCode")))),
            examples = listOf(DataExampleEntry("Standard", mapOf("billing" to mapOf("\$epistolaExample" to "epistola:dataType/common/address#utrecht")), key = "standard")),
        )
        val common = DataTypeScope.of(DataTypeCatalog(REGISTRY, NAMESPACE, "common", "1.0.0"), mapOf("address" to address))
        val own = DataTypeScope.of(DataTypeCatalog(REGISTRY, NAMESPACE, "letters"), emptyMap()) { alias ->
            if (alias == "common") DataTypeDependency.Declared(common) else DataTypeDependency.Undeclared
        }
        val dependencies = listOf(CatalogDependency(REGISTRY, NAMESPACE, "common", "1.0.0", "v6:" + "0".repeat(64), alias = "common"))
        fun findings(scope: DataTypeScope?) = ResourceValidator.validate(
            ResourceDetail(CURRENT_VERSION, invoice),
            ResourceValidationContext("letters", mapOf("template/invoice" to invoice), emptySet(), { ResourceResolution.PRESENT }, catalogDependencies = dependencies, dataTypeScope = scope),
            "resources/template/invoice.json",
        ).findings

        // Followed, the example taken from the other catalog's data type lacks what the contract adds.
        assertEquals(listOf(CatalogValidationCodes.TEMPLATE_DATA_EXAMPLE_INVALID to "resources/template/invoice.json.resource.dataExamples[0].data"), findings(own).codesAndPaths())
        // Not followed (the archive alone), nothing is judged that cannot be.
        assertEquals(emptyList(), findings(null).codesAndPaths())
    }

    private fun template(
        dataModel: Map<String, Any?>? = null,
        examples: List<DataExampleEntry>? = null,
    ) = TemplateResource("invoice", "Invoice", dataModel = dataModel, dataExamples = examples, templateModel = document(), variants = emptyList())

    private fun stencil(
        key: String,
        parameterSchema: Map<String, Any?>,
    ) = StencilResource(key, key, content = document(), parameterSchema = parameterSchema)

    private fun document() = TemplateDocument(
        root = "n-root",
        nodes = mapOf("n-root" to Node("n-root", "root", slots = listOf("s-root"))),
        slots = mapOf("s-root" to Slot("s-root", "n-root", "children")),
    )

    private fun validate(vararg resources: app.epistola.catalog.protocol.CatalogResource): List<CatalogValidationFinding> = CatalogValidator.validate(archive(*resources)).findings

    private fun archive(
        vararg resources: app.epistola.catalog.protocol.CatalogResource,
        catalogDependencies: List<CatalogDependency>? = null,
        dependencies: List<DependencyRef>? = null,
    ): CatalogArchive {
        val manifest = CatalogManifest(
            CURRENT_VERSION,
            CatalogInfo("letters", "Letters").withNamespace(REGISTRY, NAMESPACE),
            PublisherInfo("Epistola"),
            ReleaseInfo("1.0.0"),
            resources = resources.map { ResourceEntry(it.type, it.key, it.name, detailUrl = "./resources/${it.type}/${it.key}.json") },
            dependencies = dependencies,
            catalogDependencies = catalogDependencies,
        )
        val details = resources.associate { "${it.type}/${it.key}" to ResourceDetail(CURRENT_VERSION, it) }
        val paths = details.keys.mapTo(mutableSetOf("catalog.json")) { "resources/$it.json" }
        val content = ArchiveContentProvider { ByteArrayInputStream("{}".toByteArray()) }
        val fingerprint = CatalogCanonicalizer.currentQualifiedFingerprint(CatalogArchive(manifest, details, paths, content)).toString()
        return CatalogArchive(manifest.copy(release = manifest.release.copy(fingerprint = fingerprint)), details, paths, content)
    }

    private fun archiveBytes(vararg resources: app.epistola.catalog.protocol.CatalogResource): ByteArray = ByteArrayOutputStream().also { CatalogArchiveWriter.write(archive(*resources), it) }.toByteArray()

    private fun List<CatalogValidationFinding>.codesAndPaths() = map { it.code to it.path }

    private companion object {
        const val REGISTRY = "exchange.epistola.app"
        const val NAMESPACE = "epistola"
    }
}
