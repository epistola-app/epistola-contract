// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.validation

import app.epistola.catalog.archive.ArchiveContentProvider
import app.epistola.catalog.archive.ArchiveValidationCodes
import app.epistola.catalog.archive.CatalogArchive
import app.epistola.catalog.archive.CatalogArchiveDependencies
import app.epistola.catalog.archive.CatalogArchivePolicy
import app.epistola.catalog.archive.CatalogArchiveReader
import app.epistola.catalog.canonical.CatalogCanonicalizer
import app.epistola.catalog.canonical.QualifiedCatalogFingerprint
import app.epistola.catalog.migration.CatalogMigrationOptions
import app.epistola.catalog.migration.CatalogWireSchema
import app.epistola.catalog.protocol.AttributeResource
import app.epistola.catalog.protocol.BinaryRef
import app.epistola.catalog.protocol.CatalogAliases
import app.epistola.catalog.protocol.CatalogArchivePaths
import app.epistola.catalog.protocol.CatalogDependency
import app.epistola.catalog.protocol.CatalogDependencyArchivePaths
import app.epistola.catalog.protocol.CatalogInfo
import app.epistola.catalog.protocol.CatalogKeys
import app.epistola.catalog.protocol.CatalogKeywords
import app.epistola.catalog.protocol.CatalogManifest
import app.epistola.catalog.protocol.CatalogMetadata
import app.epistola.catalog.protocol.CatalogNamespaces
import app.epistola.catalog.protocol.CatalogPresets
import app.epistola.catalog.protocol.CatalogReferences
import app.epistola.catalog.protocol.CatalogReleaseIds
import app.epistola.catalog.protocol.CatalogReleaseVersions
import app.epistola.catalog.protocol.CatalogResource
import app.epistola.catalog.protocol.CatalogThemeRef
import app.epistola.catalog.protocol.CodeListResource
import app.epistola.catalog.protocol.DataExampleEntry
import app.epistola.catalog.protocol.DataTypeResource
import app.epistola.catalog.protocol.DependencyRef
import app.epistola.catalog.protocol.FontResource
import app.epistola.catalog.protocol.ImageResource
import app.epistola.catalog.protocol.KeywordRule
import app.epistola.catalog.protocol.PresetRule
import app.epistola.catalog.protocol.QualityBinding
import app.epistola.catalog.protocol.QualityProfileRef
import app.epistola.catalog.protocol.QualityProfileResource
import app.epistola.catalog.protocol.QualityProfiles
import app.epistola.catalog.protocol.ReleaseBase
import app.epistola.catalog.protocol.ResourceDetail
import app.epistola.catalog.protocol.ResourceEntry
import app.epistola.catalog.protocol.StencilResource
import app.epistola.catalog.protocol.TemplateResource
import app.epistola.catalog.protocol.TextFields
import app.epistola.catalog.protocol.TextResource
import app.epistola.catalog.protocol.ThemeResource
import app.epistola.catalog.schema.DataContracts
import app.epistola.catalog.schema.DataTypeCatalog
import app.epistola.catalog.schema.DataTypeDependency
import app.epistola.catalog.schema.DataTypeScope
import app.epistola.catalog.schema.SchemaFinding
import app.epistola.catalog.schema.SchemaFindingCodes
import app.epistola.catalog.schema.SchemaReference
import app.epistola.catalog.schema.SchemaReferences
import app.epistola.catalog.theme.ScopedTheme
import app.epistola.catalog.theme.ThemeBaseFindingCodes
import app.epistola.catalog.theme.ThemeBases
import app.epistola.catalog.theme.ThemeCatalog
import app.epistola.catalog.theme.ThemeDependency
import app.epistola.catalog.theme.ThemeScope
import app.epistola.template.model.Node
import app.epistola.template.model.TemplateDocument
import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.SpecificationVersion
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import java.io.InputStream
import java.net.URI
import java.time.OffsetDateTime

/**
 * Stable diagnostic returned by resource or whole-catalog validation.
 *
 * Paths are rooted at `catalog.json`, `resources/...`, or `archive` and remain
 * deterministic across runs.
 */
data class CatalogValidationFinding(
    /** Machine-readable contract code. */
    val code: String,
    /** Whether the finding prevents portable acceptance. */
    val severity: ValidationSeverity,
    /** Deterministic path to the invalid value or document. */
    val path: String,
    /** Human-readable explanation for logs and user interfaces. */
    val message: String,
)

/** Deterministically ordered aggregate of catalog validation findings. */
data class CatalogValidationReport(
    val findings: List<CatalogValidationFinding>,
) {
    /** True when [findings] contains no errors. */
    val valid: Boolean get() = findings.none { it.severity == ValidationSeverity.ERROR }
}

/**
 * Consumer boundary for references whose target lives outside the catalog.
 *
 * Content names another catalog by alias (contract ADR 0003). The validator resolves the alias through the
 * catalog's dependency list first, so a resolver receives the declared catalog's name -- its key,
 * namespace and registry -- and never an alias; a reference whose alias the list does not declare is
 * reported as such and never reaches it.
 *
 * Implementations must not perform persistence or authorization changes.
 * Returning [ResourceResolution.UNKNOWN] leaves the reference unchecked;
 * returning [ResourceResolution.MISSING] produces a stable finding.
 */
fun interface CatalogDependencyResolver {
    /** Resolves one external resource identity: a resource of the declared catalog [reference] names. */
    fun resolve(reference: CatalogResourceReference): ResourceResolution

    companion object {
        /** Resolver used when no external catalog graph is available. */
        val UNKNOWN = CatalogDependencyResolver { ResourceResolution.UNKNOWN }
    }
}

/**
 * Portable whole-catalog validation configuration.
 *
 * @property archive limits used when validating a ZIP stream.
 * @property dependencyResolver lookup boundary for external resource closure.
 * @property verifyFingerprint whether a declared release fingerprint must
 *   equal a supported canonical fingerprint.
 * @property migration what the caller knows that an archive from before the current wire version
 *   does not say, notably the registry and namespace of a catalog-v7 archive. Used when validating a ZIP stream.
 */
data class CatalogValidationPolicy(
    val archive: CatalogArchivePolicy = CatalogArchivePolicy(),
    val dependencyResolver: CatalogDependencyResolver = CatalogDependencyResolver.UNKNOWN,
    val verifyFingerprint: Boolean = true,
    val migration: CatalogMigrationOptions = CatalogMigrationOptions.DEFAULT,
)

/**
 * Stable finding codes owned by whole-catalog and resource validation.
 *
 * Template-specific findings retain their [TemplateValidationCodes] values
 * when aggregated into a catalog report.
 */
object CatalogValidationCodes {
    const val MANIFEST_SCHEMA_UNSUPPORTED = "CATALOG_MANIFEST_SCHEMA_UNSUPPORTED"
    const val MANIFEST_RESOURCE_DUPLICATE = "CATALOG_MANIFEST_RESOURCE_DUPLICATE"
    const val MANIFEST_DETAIL_PATH_INVALID = "CATALOG_MANIFEST_DETAIL_PATH_INVALID"
    const val MANIFEST_DETAIL_MISSING = "CATALOG_MANIFEST_DETAIL_MISSING"
    const val MANIFEST_DETAIL_UNDECLARED = "CATALOG_MANIFEST_DETAIL_UNDECLARED"
    const val RESOURCE_SCHEMA_MISMATCH = "CATALOG_RESOURCE_SCHEMA_MISMATCH"
    const val RESOURCE_TYPE_MISMATCH = "CATALOG_RESOURCE_TYPE_MISMATCH"
    const val RESOURCE_KEY_MISMATCH = "CATALOG_RESOURCE_KEY_MISMATCH"
    const val RESOURCE_NAME_MISMATCH = "CATALOG_RESOURCE_NAME_MISMATCH"

    /**
     * A key outside the one resource key rule ([CatalogKeys.RESOURCE]): a resource's or a variant's
     * key, a variant's attribute key, a resource dependency's key, or the key a reference in a
     * resource names (a template's theme, a font, a code-list binding).
     */
    const val RESOURCE_KEY_INVALID = "CATALOG_RESOURCE_KEY_INVALID"
    const val RESOURCE_REFERENCE_MISSING = "CATALOG_RESOURCE_REFERENCE_MISSING"
    const val DEPENDENCY_REFERENCE_MISSING = "CATALOG_DEPENDENCY_REFERENCE_MISSING"
    const val DEPENDENCY_DUPLICATE = "CATALOG_DEPENDENCY_DUPLICATE"

    /**
     * A namespace is missing or malformed: the catalog's own or a catalog dependency's is missing or
     * not a slug.
     */
    const val NAMESPACE_INVALID = "CATALOG_NAMESPACE_INVALID"

    /**
     * A registry is missing or malformed: the catalog's own or a catalog dependency's is missing or
     * not a DNS name written in full.
     */
    const val REGISTRY_INVALID = "CATALOG_REGISTRY_INVALID"

    /**
     * A reference names a catalog by an alias that `catalogDependencies` does not declare (contract ADR 0003):
     * a resource dependency, the default theme, or a reference inside content (a theme, stencil,
     * image or font, a code-list binding, a variant's qualified attribute key). Reported at the
     * reference.
     */
    const val DEPENDENCY_CATALOG_UNDECLARED = "CATALOG_DEPENDENCY_CATALOG_UNDECLARED"

    /**
     * A catalog dependency's `alias` is missing, breaks the alias rule
     * ([app.epistola.catalog.protocol.CatalogAliases]: the catalog key rule), or is the catalog's own
     * key, which content uses for the catalog itself (wire v8, contract ADR 0003).
     */
    const val DEPENDENCY_ALIAS_INVALID = "CATALOG_DEPENDENCY_ALIAS_INVALID"

    /** Two catalog dependencies declare the same `alias` (wire v8, contract ADR 0003). */
    const val DEPENDENCY_ALIAS_DUPLICATE = "CATALOG_DEPENDENCY_ALIAS_DUPLICATE"

    /** `catalogDependencies` declares the same catalog (registry, namespace and key) more than once. */
    const val DEPENDENCY_CATALOG_DUPLICATE = "CATALOG_DEPENDENCY_CATALOG_DUPLICATE"

    /** A catalog dependency, or a resource dependency, names the catalog itself. */
    const val DEPENDENCY_CATALOG_SELF = "CATALOG_DEPENDENCY_CATALOG_SELF"

    /**
     * A catalog dependency's pinned release (`releaseVersion`) is not a release number
     * ([CatalogReleaseVersions]: `MAJOR.MINOR.PATCH`, or `MAJOR.MINOR.PATCH-<namespace>.<N>` for a patch release).
     */
    const val DEPENDENCY_CATALOG_VERSION_INVALID = "CATALOG_DEPENDENCY_CATALOG_VERSION_INVALID"

    /**
     * A catalog dependency's `releaseFingerprint` does not pair with its `releaseVersion`: missing
     * although a release is recorded, set although none is, or not in the form that names a known
     * algorithm (`v6:<lowercase SHA-256 hex>`).
     */
    const val DEPENDENCY_CATALOG_FINGERPRINT_INVALID = "CATALOG_DEPENDENCY_CATALOG_FINGERPRINT_INVALID"

    /** `release.version` is not a release number ([CatalogReleaseVersions]: `MAJOR.MINOR.PATCH`, or `MAJOR.MINOR.PATCH-<namespace>.<N>` for a patch release). */
    const val RELEASE_VERSION_INVALID = "CATALOG_RELEASE_VERSION_INVALID"

    /** `release.releaseId` is not a release id ([CatalogReleaseIds]). */
    const val RELEASE_ID_INVALID = "CATALOG_RELEASE_ID_INVALID"

    /**
     * `release.metadata` is empty, names more than [CatalogMetadata.MAX_NAMESPACES]
     * namespaces, or names one that is not a reverse-DNS namespace ([CatalogMetadata]).
     */
    const val RELEASE_METADATA_INVALID = "CATALOG_RELEASE_METADATA_INVALID"

    /** `release.metadata` exceeds [CatalogMetadata.MAX_SERIALIZED_BYTES] serialized. */
    const val RELEASE_METADATA_TOO_LARGE = "CATALOG_RELEASE_METADATA_TOO_LARGE"

    /**
     * `release.base` names its version by other than a release number ([CatalogReleaseVersions]),
     * or its fingerprint by other than a known qualified algorithm (`v6:<hex>`,
     * [ReleaseBase.isValidFingerprint]).
     */
    const val RELEASE_BASE_INVALID = "CATALOG_RELEASE_BASE_INVALID"
    const val RELEASE_TIMESTAMP_INVALID = "CATALOG_RELEASE_TIMESTAMP_INVALID"
    const val RELEASE_FINGERPRINT_INVALID = "CATALOG_RELEASE_FINGERPRINT_INVALID"
    const val RELEASE_FINGERPRINT_MISMATCH = "CATALOG_RELEASE_FINGERPRINT_MISMATCH"
    const val CATALOG_ATTRIBUTE_IDENTITY_INVALID = "CATALOG_ATTRIBUTE_IDENTITY_INVALID"
    const val CATALOG_ATTRIBUTE_DUPLICATE = "CATALOG_ATTRIBUTE_DUPLICATE"
    const val CATALOG_LICENSE_INVALID = "CATALOG_LICENSE_INVALID"
    const val KEYWORD_INVALID = "CATALOG_KEYWORD_INVALID"
    const val KEYWORD_DUPLICATE = "CATALOG_KEYWORD_DUPLICATE"
    const val KEYWORD_TOO_LONG = "CATALOG_KEYWORD_TOO_LONG"
    const val KEYWORD_LIMIT_EXCEEDED = "CATALOG_KEYWORD_LIMIT_EXCEEDED"

    /** A quality profile's rule id is not a key, or is used twice in the profile (contract ADR 0010). */
    const val QUALITY_RULE_ID_INVALID = "CATALOG_QUALITY_RULE_ID_INVALID"
    const val QUALITY_RULE_ID_DUPLICATE = "CATALOG_QUALITY_RULE_ID_DUPLICATE"

    /** A severity is not one of [app.epistola.catalog.protocol.QualityProfiles.SEVERITIES]. */
    const val QUALITY_SEVERITY_INVALID = "CATALOG_QUALITY_SEVERITY_INVALID"

    /** A rule's scope names a field role [app.epistola.catalog.protocol.QualityProfiles.FIELD_ROLES] does not know. */
    const val QUALITY_RULE_SCOPE_INVALID = "CATALOG_QUALITY_RULE_SCOPE_INVALID"

    /** A rule's `builtin` extra has an unknown type or a parameter that type does not take or needs. */
    const val QUALITY_RULE_EXTRA_INVALID = "CATALOG_QUALITY_RULE_EXTRA_INVALID"

    /** An override names a rule the profile, held in this catalog, does not have. */
    const val QUALITY_OVERRIDE_RULE_UNKNOWN = "CATALOG_QUALITY_OVERRIDE_RULE_UNKNOWN"

    /**
     * A binding names the same profile twice, or overrides the same rule of a profile twice. Neither
     * list is ordered (contract ADR 0010), so a second entry could only repeat or contradict the first.
     */
    const val QUALITY_BINDING_DUPLICATE = "CATALOG_QUALITY_BINDING_DUPLICATE"
    const val PRESENTATION_ASSET_MISSING = "CATALOG_PRESENTATION_ASSET_MISSING"
    const val PRESENTATION_RESOURCE_NOT_ASSET = "CATALOG_PRESENTATION_RESOURCE_NOT_ASSET"
    const val PRESENTATION_ASSET_MEDIA_TYPE_INVALID = "CATALOG_PRESENTATION_ASSET_MEDIA_TYPE_INVALID"
    const val PRESENTATION_IMAGE_DUPLICATE = "CATALOG_PRESENTATION_IMAGE_DUPLICATE"
    const val ASSET_PATH_INVALID = "CATALOG_ASSET_PATH_INVALID"
    const val ASSET_FILE_MISSING = "CATALOG_ASSET_FILE_MISSING"
    const val ASSET_MEDIA_TYPE_INVALID = "CATALOG_ASSET_MEDIA_TYPE_INVALID"
    const val ASSET_DIMENSIONS_INVALID = "CATALOG_ASSET_DIMENSIONS_INVALID"

    /** A binary's declared contentHash is not a lowercase hex sha-256. */
    const val ASSET_CONTENT_HASH_INVALID = "CATALOG_ASSET_CONTENT_HASH_INVALID"

    /** A binary's declared contentHash is not what its bytes hash to. */
    const val ASSET_CONTENT_HASH_MISMATCH = "CATALOG_ASSET_CONTENT_HASH_MISMATCH"
    const val FONT_KIND_INVALID = "CATALOG_FONT_KIND_INVALID"
    const val FONT_VARIANT_INVALID = "CATALOG_FONT_VARIANT_INVALID"
    const val FONT_VARIANT_DUPLICATE = "CATALOG_FONT_VARIANT_DUPLICATE"
    const val CODE_LIST_CODE_DUPLICATE = "CATALOG_CODE_LIST_CODE_DUPLICATE"
    const val ATTRIBUTE_VALUES_CONFLICT = "CATALOG_ATTRIBUTE_VALUES_CONFLICT"
    const val TEMPLATE_EXAMPLE_NAME_DUPLICATE = "CATALOG_TEMPLATE_EXAMPLE_NAME_DUPLICATE"

    /** Two data examples of one template have the same key (wire v8). */
    const val TEMPLATE_EXAMPLE_KEY_DUPLICATE = "CATALOG_TEMPLATE_EXAMPLE_KEY_DUPLICATE"

    /**
     * A data example has no key, or one outside [CatalogKeys.RESOURCE] (wire v8). A catalog
     * migrated from wire v7 has one for every example, derived from its name.
     */
    const val TEMPLATE_EXAMPLE_KEY_INVALID = "CATALOG_TEMPLATE_EXAMPLE_KEY_INVALID"

    /** A template's description is longer than [TemplateResource.MAX_DESCRIPTION_LENGTH] (wire v8). */
    const val TEMPLATE_DESCRIPTION_INVALID = "CATALOG_TEMPLATE_DESCRIPTION_INVALID"

    /**
     * A template's description and its manifest resource entry's description are both present and
     * differ. The template's own is the source the entry copies (wire v8).
     */
    const val RESOURCE_DESCRIPTION_MISMATCH = "CATALOG_RESOURCE_DESCRIPTION_MISMATCH"

    /**
     * A resource's metadata is empty, names more than [CatalogMetadata.MAX_NAMESPACES]
     * namespaces, or names one that is not a reverse-DNS namespace ([CatalogMetadata]).
     */
    const val RESOURCE_METADATA_INVALID = "CATALOG_RESOURCE_METADATA_INVALID"

    /** A resource's serialized metadata exceeds [CatalogMetadata.MAX_SERIALIZED_BYTES]. */
    const val RESOURCE_METADATA_TOO_LARGE = "CATALOG_RESOURCE_METADATA_TOO_LARGE"

    /**
     * A manifest resource entry's `detailUrl` is not a relative path below the manifest's directory
     * ([app.epistola.catalog.protocol.CatalogArchivePaths]); checked for a catalog read at wire v8.
     * [MANIFEST_DETAIL_PATH_INVALID] covers a well-formed path to the wrong place.
     */
    const val MANIFEST_DETAIL_URL_INVALID = "CATALOG_MANIFEST_DETAIL_URL_INVALID"
    const val TEMPLATE_DATA_SCHEMA_INVALID = "CATALOG_TEMPLATE_DATA_SCHEMA_INVALID"

    /**
     * A theme's `spacingUnit` is out of its rule: from wire v8, points from 0.5 to 16 with at most two
     * decimals, as the API takes it; before, any positive finite number.
     */
    const val THEME_SPACING_UNIT_INVALID = "CATALOG_THEME_SPACING_UNIT_INVALID"
    const val TEMPLATE_DATA_EXAMPLE_INVALID = "CATALOG_TEMPLATE_DATA_EXAMPLE_INVALID"

    /** A stencil's parameter schema, resolved, is not a valid JSON Schema (contract ADR 0012). */
    const val STENCIL_PARAMETER_SCHEMA_INVALID = "CATALOG_STENCIL_PARAMETER_SCHEMA_INVALID"

    /** A data type's schema, resolved, is not a valid JSON Schema (wire v9, contract ADR 0009). */
    const val DATA_TYPE_SCHEMA_INVALID = "CATALOG_DATA_TYPE_SCHEMA_INVALID"

    /** A data type's example does not validate against the resolved data type (wire v9). */
    const val DATA_TYPE_EXAMPLE_INVALID = "CATALOG_DATA_TYPE_EXAMPLE_INVALID"

    /** A data type's example key breaks [CatalogKeys.RESOURCE] (wire v9). */
    const val DATA_TYPE_EXAMPLE_KEY_INVALID = "CATALOG_DATA_TYPE_EXAMPLE_KEY_INVALID"

    /** A data type has two examples with the same key (wire v9). */
    const val DATA_TYPE_EXAMPLE_KEY_DUPLICATE = "CATALOG_DATA_TYPE_EXAMPLE_KEY_DUPLICATE"

    /** A data type has two examples with the same name (wire v9). */
    const val DATA_TYPE_EXAMPLE_NAME_DUPLICATE = "CATALOG_DATA_TYPE_EXAMPLE_NAME_DUPLICATE"

    /** An alternative's content is not a `text-content-v1` document (wire v9, suite standard texts). */
    const val TEXT_CONTENT_INVALID = "CATALOG_TEXT_CONTENT_INVALID"

    /** An alternative's language is not a BCP 47 tag (wire v9). */
    const val TEXT_LANGUAGE_INVALID = "CATALOG_TEXT_LANGUAGE_INVALID"

    /** Two alternatives of a text have the same language (wire v9). */
    const val TEXT_LANGUAGE_DUPLICATE = "CATALOG_TEXT_LANGUAGE_DUPLICATE"

    /** A text's data type is not a data type reference, `epistola:dataType/[{alias}/]{key}` (wire v9). */
    const val TEXT_DATA_TYPE_INVALID = "CATALOG_TEXT_DATA_TYPE_INVALID"

    /**
     * A placeholder of a text is not one its data type allows: an id used twice, a path that is not a
     * single value of the data type, a format that does not fit the value, or a value or expression in
     * a text without a data type (wire v9).
     */
    const val TEXT_PLACEHOLDER_INVALID = "CATALOG_TEXT_PLACEHOLDER_INVALID"

    /**
     * A data contract field's offer of texts ([TextFields.TEXTS]) is malformed, or sits on a field not
     * typed `richtext-block-v2` (wire v9).
     */
    const val TEMPLATE_TEXT_FIELD_INVALID = "CATALOG_TEMPLATE_TEXT_FIELD_INVALID"

    /**
     * An offer of texts ([TextFields.TEXTS]) is written where none is allowed: in a data type or in a
     * stencil's parameters. Only a field of a template's own data contract offers texts (wire v9).
     */
    const val TEXT_OFFER_MISPLACED = "CATALOG_TEXT_OFFER_MISPLACED"

    /**
     * A data example names a standard text in a field that offers none, or holds a mark for a
     * placeholder outside a standard text (wire v9).
     */
    const val TEMPLATE_TEXT_VALUE_INVALID = "CATALOG_TEMPLATE_TEXT_VALUE_INVALID"

    /** The reference findings of contract ADR 0009, which [SchemaFindingCodes] owns, listed here as well. */
    const val SCHEMA_REFERENCE_EXTERNAL = SchemaFindingCodes.REFERENCE_EXTERNAL
    const val SCHEMA_REFERENCE_FRAGMENT = SchemaFindingCodes.REFERENCE_FRAGMENT
    const val SCHEMA_REFERENCE_INVALID = SchemaFindingCodes.REFERENCE_INVALID

    /** A theme that inherits from itself, directly or through others (wire v9, contract ADR 0015). */
    const val THEME_BASE_CYCLE = ThemeBaseFindingCodes.BASE_CYCLE

    /** A theme resolved from more than [ThemeBases.MAX_THEMES] themes, itself included (wire v9, contract ADR 0015). */
    const val THEME_BASES_TOO_MANY = ThemeBaseFindingCodes.TOO_MANY_BASES
    const val DATA_TYPE_MISSING = SchemaFindingCodes.DATA_TYPE_MISSING
    const val DATA_TYPE_CYCLE = SchemaFindingCodes.DATA_TYPE_CYCLE
    const val DATA_TYPE_ID_PRESENT = SchemaFindingCodes.DATA_TYPE_ID_PRESENT
    const val SCHEMA_PROPERTY_RESERVED = SchemaFindingCodes.PROPERTY_RESERVED
    const val DATA_EXAMPLE_REFERENCE_INVALID = SchemaFindingCodes.EXAMPLE_REFERENCE_INVALID
    const val DATA_EXAMPLE_MISSING = SchemaFindingCodes.EXAMPLE_MISSING
    const val DATA_EXAMPLE_CYCLE = SchemaFindingCodes.EXAMPLE_CYCLE
    const val TEMPLATE_VARIANT_KEY_DUPLICATE = "CATALOG_TEMPLATE_VARIANT_KEY_DUPLICATE"
    const val TEMPLATE_VARIANT_DEFAULT_INVALID = "CATALOG_TEMPLATE_VARIANT_DEFAULT_INVALID"

    /** A declared preset's key breaks [app.epistola.catalog.protocol.CatalogPresets.KEY_PATTERN] (wire v8, ADR 0007). */
    const val PRESET_KEY_INVALID = "CATALOG_PRESET_KEY_INVALID"

    /** The catalog declares the same preset key more than once (wire v8, ADR 0007). */
    const val PRESET_DUPLICATE = "CATALOG_PRESET_DUPLICATE"

    /** A declared preset's name is blank or too long (wire v8, ADR 0007). */
    const val PRESET_NAME_INVALID = "CATALOG_PRESET_NAME_INVALID"

    /** A declared preset's description is too long (wire v8, ADR 0007). */
    const val PRESET_DESCRIPTION_INVALID = "CATALOG_PRESET_DESCRIPTION_INVALID"
}

/**
 * In-memory catalog graph supplied to [ResourceValidator].
 *
 * @property catalogKey identity used for same-catalog references: a reference naming no alias, or
 *   this key, is to the catalog itself.
 * @property resources resources keyed by `type/key`.
 * @property paths normalized archive paths available through the catalog.
 * @property dependencyResolver lookup boundary for other catalogs.
 * @property catalogDependencies the catalog's dependency list, which every alias content names must
 *   be declared in (contract ADR 0003), and through which an alias is resolved to the catalog a resolver
 *   receives. Null when the list is not known, as when a resource is validated outside its catalog:
 *   aliases are then not checked, and a reference reaches the resolver with its alias as the catalog
 *   key.
 */
data class ResourceValidationContext(
    val catalogKey: String,
    val resources: Map<String, CatalogResource>,
    val paths: Set<String>,
    val dependencyResolver: CatalogDependencyResolver = CatalogDependencyResolver.UNKNOWN,
    /**
     * The archive's files, when the caller has them.
     *
     * Needed to check that a binary's declared `contentHash` is what its bytes actually hash to.
     * Null when a resource is validated outside an archive, and the check is then skipped rather
     * than failed -- an absent archive is not a wrong hash.
     */
    val content: ArchiveContentProvider? = null,
    val catalogDependencies: List<CatalogDependency>? = null,
    /**
     * The wire version the catalog was read at, before migration. Rules a later version introduced
     * apply only from that version, so that an archive written earlier stays acceptable: from wire v8
     * a binary's `contentUrl` must be a relative path below the manifest's directory
     * ([CatalogArchivePaths]), where earlier versions required a `./` path without `..` segments.
     */
    val sourceSchemaVersion: Int = CatalogWireSchema.CURRENT_VERSION,
    /**
     * Where data type references resolve, when the caller can follow them further than the archive:
     * a consumer that stores catalogs gives the version's own data types and the releases its
     * declarations pin (contract ADR 0009 part 4). Null: the archive's own data types, and a
     * reference into another catalog unavailable, so it is not followed.
     */
    val dataTypeScope: DataTypeScope? = null,
    /**
     * Where the bases of themes resolve, when the caller can follow them further than the archive, as
     * [dataTypeScope] is for data types (contract ADR 0015 part 3). Null: the archive's own themes, and
     * a base in another catalog unavailable, so it is not followed.
     */
    val themeScope: ThemeScope? = null,
)

/**
 * Validates the portable semantics of one bound resource detail.
 *
 * This validator assumes archive decoding and manifest/detail binding are
 * handled by [CatalogValidator]. It validates resource-specific schemas,
 * references, templates, stencils, themes, variants, attributes, code lists,
 * fonts, assets, and examples without Suite persistence concerns.
 */
object ResourceValidator {
    /**
     * Validates [detail] at a deterministic archive [path].
     *
     * Ordinary semantic failures are returned as findings rather than thrown.
     */
    fun validate(
        detail: ResourceDetail,
        context: ResourceValidationContext,
        path: String,
    ): CatalogValidationReport {
        val findings = mutableListOf<CatalogValidationFinding>()
        val resource = detail.resource
        // One rule for every type (wire v8): the bounds fit the columns every consumer stores a
        // key in, so a key that passes here is one every consumer can actually hold.
        validateKey(resource.key, "$path.resource.key", findings)
        when (resource) {
            is TemplateResource -> validateTemplate(resource, context, "$path.resource", findings)
            is StencilResource -> {
                validateDocument(resource.content, context, "$path.resource.content", resource, findings)
                resource.parameterSchema?.let { schema ->
                    validateParameterSchema(schema, context, "$path.resource.parameterSchema", findings)
                    refuseTextOffers(schema, "$path.resource.parameterSchema", findings)
                }
            }
            is ThemeResource -> validateTheme(resource, context, "$path.resource", findings)
            is AttributeResource -> validateAttribute(resource, context, "$path.resource", findings)
            is CodeListResource -> validateCodeList(resource, "$path.resource", findings)
            is ImageResource -> validateImage(resource, context, "$path.resource", findings)
            is FontResource -> validateFont(resource, context, "$path.resource", findings)
            is QualityProfileResource -> validateQualityProfile(resource, "$path.resource", findings)
            is DataTypeResource -> validateDataType(resource, context, "$path.resource", findings)
            is TextResource -> validateText(resource, context, "$path.resource", findings)
        }
        resource.metadata?.let {
            validateMetadata(
                it,
                "$path.resource.metadata",
                CatalogValidationCodes.RESOURCE_METADATA_INVALID,
                CatalogValidationCodes.RESOURCE_METADATA_TOO_LARGE,
                findings,
            )
        }
        validateAliases(resource, context, "$path.resource", findings)
        return CatalogValidationReport(findings.sorted())
    }

    /**
     * Every alias the resource's content names is declared in the catalog's dependency list (contract ADR
     * 0003). The catalog's own key is never one: content names the catalog itself by naming no alias,
     * so that the release does not depend on the name its fingerprint leaves out. Skipped when the
     * list is not known.
     */
    private fun validateAliases(
        resource: CatalogResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val declared = context.catalogDependencies?.mapTo(mutableSetOf()) { it.alias } ?: return
        CatalogReferences.inResource(resource, path)
            .filter { it.alias !in declared }
            .forEach { reference ->
                findings.error(
                    CatalogValidationCodes.DEPENDENCY_CATALOG_UNDECLARED,
                    reference.path,
                    if (reference.alias == context.catalogKey) {
                        "${reference.type} reference names the catalog's own key '${reference.alias}'; a reference to the catalog itself names no catalog"
                    } else {
                        "${reference.type} reference names the catalog alias '${reference.alias}', which catalogDependencies does not declare"
                    },
                )
            }
    }

    private fun validateTemplate(
        resource: TemplateResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        resource.themeKey?.let { themeKey ->
            validateReference(
                CatalogResourceReference("theme", themeKey, resource.themeCatalogKey),
                context,
                "$path.themeKey",
                findings,
            )
        }
        validateDocument(resource.templateModel, context, "$path.templateModel", null, findings)
        resource.quality?.let { validateQualityBinding(it, context, "$path.quality", findings) }
        val variantKeys = mutableSetOf<String>()
        resource.variants.forEachIndexed { index, variant ->
            validateKey(variant.key, "$path.variants[$index].key", findings)
            variant.attributes?.keys?.sorted()?.forEach { attribute ->
                if (!CatalogKeys.isValidAttributeKey(attribute)) {
                    findings.error(
                        CatalogValidationCodes.RESOURCE_KEY_INVALID,
                        "$path.variants[$index].attributes.$attribute",
                        "variant attribute key must be an attribute key, or <alias>.<key> for another catalog's attribute, " +
                            "each part ${CatalogKeys.MIN_LENGTH} to ${CatalogKeys.MAX_LENGTH} characters",
                    )
                }
            }
            if (!variantKeys.add(variant.key)) {
                findings.error(CatalogValidationCodes.TEMPLATE_VARIANT_KEY_DUPLICATE, "$path.variants[$index].key", "variant key '${variant.key}' is duplicated")
            }
            variant.templateModel?.let { validateDocument(it, context, "$path.variants[$index].templateModel", null, findings) }
        }
        val defaults = resource.variants.count { it.isDefault }
        if (defaults > 1) {
            findings.error(CatalogValidationCodes.TEMPLATE_VARIANT_DEFAULT_INVALID, "$path.variants", "at most one variant may be the default")
        }
        resource.description?.let { description ->
            if (description.codePointCount(0, description.length) > TemplateResource.MAX_DESCRIPTION_LENGTH) {
                findings.error(
                    CatalogValidationCodes.TEMPLATE_DESCRIPTION_INVALID,
                    "$path.description",
                    "description must be at most ${TemplateResource.MAX_DESCRIPTION_LENGTH} characters",
                )
            }
        }
        val exampleNames = mutableSetOf<String>()
        val exampleKeys = mutableSetOf<String>()
        resource.dataExamples.orEmpty().forEachIndexed { index, example ->
            if (!exampleNames.add(example.name)) {
                findings.error(
                    CatalogValidationCodes.TEMPLATE_EXAMPLE_NAME_DUPLICATE,
                    "$path.dataExamples[$index].name",
                    "data example name '${example.name}' is duplicated",
                )
            }
            val key = example.key
            val rule = CatalogKeys.RESOURCE
            if (key == null || !CatalogKeys.matches(rule, key)) {
                findings.error(
                    CatalogValidationCodes.TEMPLATE_EXAMPLE_KEY_INVALID,
                    "$path.dataExamples[$index].key",
                    if (key == null) {
                        "data example '${example.name}' has no key"
                    } else {
                        "data example key must be ${rule.minLength} to ${rule.maxLength} characters matching ${rule.pattern}"
                    },
                )
            } else if (!exampleKeys.add(key)) {
                findings.error(
                    CatalogValidationCodes.TEMPLATE_EXAMPLE_KEY_DUPLICATE,
                    "$path.dataExamples[$index].key",
                    "data example key '$key' is duplicated",
                )
            }
        }
        resource.dataModel?.let { schema -> validateTextFields(schema, resource.dataExamples.orEmpty(), context, path, findings) }
        resource.dataModel?.let { schema ->
            val scope = context.dataTypeScope()
            val bundled = bundle(schema, scope, context, "$path.dataModel", findings) ?: return
            val schemaErrors = PortableJsonSchema.checkSchema(bundled)
            schemaErrors.forEach { message ->
                findings.error(CatalogValidationCodes.TEMPLATE_DATA_SCHEMA_INVALID, "$path.dataModel", message)
            }
            if (schemaErrors.isEmpty()) {
                val fields = DataContracts.fieldView(schema, scope)
                // Formats are checked when the template says so, and always where a data type is involved (part 2).
                val checkFormats = DataContracts.checksFormats(resource.checkFormats, schema)
                resource.dataExamples.orEmpty().forEachIndexed { index, example ->
                    val data = resolveExample(example.data, scope, null, context, "$path.dataExamples[$index].data", findings) ?: return@forEachIndexed

                    @Suppress("UNCHECKED_CAST")
                    val withDefaults = (data as? Map<String, Any?>)?.let { PortableJsonSchema.withDefaults(it, fields) } ?: data
                    // Rendering fills an absent property from its schema default before it validates the
                    // data, so an example is held to what rendering would accept.
                    PortableJsonSchema.validate(withDefaults, bundled, checkFormats = checkFormats).forEach { message ->
                        findings.error(CatalogValidationCodes.TEMPLATE_DATA_EXAMPLE_INVALID, "$path.dataExamples[$index].data", message)
                    }
                }
            } else {
                resource.dataExamples.orEmpty().forEachIndexed { index, example ->
                    resolveExample(example.data, scope, null, context, "$path.dataExamples[$index].data", findings)
                }
            }
        }
    }

    /**
     * A stencil's parameter schema, checked as a data contract is (contract ADR 0012): its references,
     * then whether it is a valid JSON Schema, then what parameters add on its field view, so that a
     * data type it includes is judged by what it resolves to (contract ADR 0009 part 7). Skipped past
     * the references when one cannot be followed.
     */
    private fun validateParameterSchema(
        schema: Map<String, Any?>,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val scope = context.dataTypeScope()
        val bundled = bundle(schema, scope, context, path, findings) ?: return
        val schemaErrors = PortableJsonSchema.checkSchema(bundled)
        schemaErrors.forEach { message -> findings.error(CatalogValidationCodes.STENCIL_PARAMETER_SCHEMA_INVALID, path, message) }
        if (schemaErrors.isNotEmpty()) return
        // Formats are checked where a data type is involved, as in a contract (part 2).
        val checkFormats = DataContracts.checksFormats(null, schema)
        appendTemplateFindings(ParameterSchemaValidator.validate(DataContracts.fieldView(schema, scope), path, checkFormats), findings)
    }

    /**
     * A text (wire v9, suite standard texts): each alternative's content a `text-content-v1` document
     * and its language a BCP 47 tag no other alternative has; its data type one the catalog can reach,
     * and every placeholder one that data type allows ([TextFields.placeholderProblems]).
     */
    private fun validateText(
        resource: TextResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val languages = mutableSetOf<String>()
        resource.alternatives.forEachIndexed { index, alternative ->
            val at = "$path.alternatives[$index]"
            PortableJsonSchema.validate(alternative.content, mapOf("\$ref" to TextFields.CONTENT_SCHEMA)).forEach { message ->
                findings.error(CatalogValidationCodes.TEXT_CONTENT_INVALID, "$at.content", message)
            }
            val language = alternative.language
            if (language.length > TextResource.LANGUAGE_MAX_LENGTH || !TextResource.LANGUAGE_PATTERN.matches(language)) {
                findings.error(CatalogValidationCodes.TEXT_LANGUAGE_INVALID, "$at.language", "language must be a BCP 47 tag such as 'nl' or 'nl-NL'")
            } else if (!languages.add(language.lowercase())) {
                findings.error(CatalogValidationCodes.TEXT_LANGUAGE_DUPLICATE, "$at.language", "the text has another alternative in '$language'")
            }
        }
        if (resource.alternatives.isEmpty() || resource.alternatives.size > TextResource.MAX_ALTERNATIVES) {
            findings.error(CatalogValidationCodes.TEXT_CONTENT_INVALID, "$path.alternatives", "a text has 1 to ${TextResource.MAX_ALTERNATIVES} alternatives")
        }
        validateTextDataType(resource, context, path, findings)
        resource.alternatives.forEachIndexed { index, alternative ->
            TextFields.placeholderProblems(alternative.content, resource.dataType != null).forEach { problem ->
                findings.error(CatalogValidationCodes.TEXT_PLACEHOLDER_INVALID, "$path.alternatives[$index].content", problem)
            }
        }
    }

    private fun validateTextDataType(
        resource: TextResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val dataType = resource.dataType ?: return
        val reference = dataType.reference as? SchemaReference.DataType ?: run {
            findings.error(CatalogValidationCodes.TEXT_DATA_TYPE_INVALID, "$path.dataType", "'${dataType.ref}' is not a data type reference epistola:dataType/[{alias}/]{key}")
            return
        }
        validateReference(CatalogResourceReference("dataType", reference.key, reference.alias), context, "$path.dataType", findings)
    }

    /**
     * The fields of a template's data contract that are rich text which may name standard texts
     * ([TextFields]): each offer well formed and on a field typed `richtext-block-v2`, and in each data
     * example no standard text in a field that offers none, each text named in the template's own
     * catalog one it has, and no mark outside a standard text.
     */
    private fun validateTextFields(
        dataModel: Map<String, Any?>,
        examples: List<DataExampleEntry>,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        TextFields.inSchema(dataModel).forEach { field ->
            val at = "$path.dataModel#${field.schemaPath}"
            field.problems.forEach { findings.error(CatalogValidationCodes.TEMPLATE_TEXT_FIELD_INVALID, at, it) }
            field.offer?.sources?.forEachIndexed { sourceIndex, source ->
                source.texts.forEachIndexed { keyIndex, key ->
                    val where = "$at/${TextFields.TEXTS}/sources/$sourceIndex/texts/$keyIndex"
                    if (source.catalog != "*") {
                        validateReference(CatalogResourceReference("text", key, source.catalog), context, where, findings)
                    } else {
                        // A wildcard key must exist in at least one reachable catalog. An unavailable
                        // dependency graph stays unknown, as it does for other external references.
                        val candidates = listOf(CatalogResourceReference("text", key)) + context.catalogDependencies.orEmpty().map { CatalogResourceReference("text", key, it.alias) }
                        if (context.catalogDependencies != null && candidates.all { resolveReference(it, context) == ResourceResolution.MISSING }) {
                            findings.error(CatalogValidationCodes.RESOURCE_REFERENCE_MISSING, where, "text resource '$key' cannot be resolved in the own catalog or its declared dependencies")
                        }
                    }
                }
            }
            if (!field.isRichText) return@forEach
            examples.forEachIndexed { index, example ->
                TextFields.valuesAt(example.data, field.dataPath).forEach { (dataPath, value) ->
                    val where = "$path.dataExamples[$index].data.$dataPath"
                    TextFields.dataProblems(value).forEach { findings.error(CatalogValidationCodes.TEMPLATE_TEXT_VALUE_INVALID, where, it) }
                    TextFields.standardTextsIn(value).forEach { block ->
                        val key = block.text ?: return@forEach
                        when {
                            field.offer == null -> findings.error(
                                CatalogValidationCodes.TEMPLATE_TEXT_VALUE_INVALID,
                                where,
                                "names the standard text '$key', but field '${field.dataPath}' offers no texts (${TextFields.TEXTS})",
                            )
                            !field.offer.includes(block.catalog) -> findings.error(
                                CatalogValidationCodes.TEMPLATE_TEXT_VALUE_INVALID,
                                where,
                                "names the standard text '$key' of catalog '${block.catalog}', which field '${field.dataPath}' takes no texts from",
                            )
                            else -> {
                                validateReference(CatalogResourceReference("text", key, block.catalog), context, where, findings)
                                val local = block.catalog == null
                                val text = if (local) context.resources["text/$key"] as? TextResource else null
                                if (text != null && !field.offer.takes(block.catalog, key, text.tags)) {
                                    findings.error(CatalogValidationCodes.TEMPLATE_TEXT_VALUE_INVALID, where, "standard text '$key' matches none of field '${field.dataPath}' sources")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** [schema], which is not a template's data contract, offers no texts ([TextFields.TEXTS]). */
    private fun refuseTextOffers(
        schema: Map<String, Any?>,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        TextFields.inSchema(schema).filter { it.offer != null || it.problems.isNotEmpty() }.forEach { field ->
            findings.error(
                CatalogValidationCodes.TEXT_OFFER_MISPLACED,
                "$path#${field.schemaPath}",
                "${TextFields.TEXTS} is only allowed on a field of a template's own data contract",
            )
        }
    }

    /**
     * A data type (wire v9, contract ADR 0009): its examples' keys and names, its references, its
     * resolved schema, and each example, resolved, against it.
     */
    private fun validateDataType(
        resource: DataTypeResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val names = mutableSetOf<String>()
        val keys = mutableSetOf<String>()
        resource.dataExamples.orEmpty().forEachIndexed { index, example ->
            if (!names.add(example.name)) {
                findings.error(CatalogValidationCodes.DATA_TYPE_EXAMPLE_NAME_DUPLICATE, "$path.dataExamples[$index].name", "data example name '${example.name}' is duplicated")
            }
            if (!CatalogKeys.isValid(example.key)) {
                findings.error(
                    CatalogValidationCodes.DATA_TYPE_EXAMPLE_KEY_INVALID,
                    "$path.dataExamples[$index].key",
                    "data example key must be ${CatalogKeys.MIN_LENGTH} to ${CatalogKeys.MAX_LENGTH} characters matching ${CatalogKeys.PATTERN}",
                )
            } else if (!keys.add(example.key)) {
                findings.error(CatalogValidationCodes.DATA_TYPE_EXAMPLE_KEY_DUPLICATE, "$path.dataExamples[$index].key", "data example key '${example.key}' is duplicated")
            }
        }
        refuseTextOffers(resource.schema, "$path.schema", findings)
        val scope = context.dataTypeScope()
        val bundled = bundle(resource.schema, scope, context, "$path.schema", findings, self = resource.key) ?: return
        val schemaErrors = PortableJsonSchema.checkSchema(bundled)
        schemaErrors.forEach { message -> findings.error(CatalogValidationCodes.DATA_TYPE_SCHEMA_INVALID, "$path.schema", message) }
        resource.dataExamples.orEmpty().forEachIndexed { index, example ->
            val examplePath = "$path.dataExamples[$index].data"
            val data = resolveExample(example.data, scope, "${resource.key}#${example.key}", context, examplePath, findings) ?: return@forEachIndexed
            if (schemaErrors.isEmpty()) {
                PortableJsonSchema.validate(data, bundled, checkFormats = true).forEach { message -> findings.error(CatalogValidationCodes.DATA_TYPE_EXAMPLE_INVALID, examplePath, message) }
            }
        }
    }

    /**
     * [schema] bundled in [scope], or null when it cannot be: its reference findings reported at
     * [path], an aliased data type checked for presence through the consumer's resolver. A reference
     * to a schema on the web is an error from wire v9 and a warning in content written before it
     * (part 9), so that what is installed keeps installing.
     */
    @Suppress("LongParameterList")
    private fun bundle(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
        self: String? = null,
    ): Map<String, Any?>? {
        SchemaReferences.find(schema).forEach { located ->
            val reference = located.reference as? SchemaReference.DataType ?: return@forEach
            if (reference.alias != null) validateReference(CatalogResourceReference("dataType", reference.key, reference.alias), context, "$path#${located.pointer}", findings)
        }
        val reported = DataContracts.check(schema, scope, self)
        reported.filterNot { it.code == SchemaFindingCodes.ALIAS_UNDECLARED }.forEach { finding -> findings += finding.at(path, context) }
        if (reported.isNotEmpty()) return null
        val result = DataContracts.bundle(schema, scope)
        result.findings.forEach { finding -> findings += finding.at(path, context) }
        return result.schema
    }

    /** [data] with its example references resolved, or null when it cannot be: the findings reported at [path]. */
    @Suppress("LongParameterList")
    private fun resolveExample(
        data: Any?,
        scope: DataTypeScope,
        self: String?,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ): Any? {
        val resolution = DataContracts.resolveExample(data, scope, self)
        resolution.findings.filterNot { it.code == SchemaFindingCodes.ALIAS_UNDECLARED }.forEach { finding -> findings += finding.at(path, context) }
        return if (resolution.complete) resolution.data else null
    }

    private fun SchemaFinding.at(
        path: String,
        context: ResourceValidationContext,
    ): CatalogValidationFinding {
        val severity = if (code == SchemaFindingCodes.REFERENCE_EXTERNAL && context.sourceSchemaVersion < DATA_TYPES_SINCE_WIRE_VERSION) {
            ValidationSeverity.WARNING
        } else {
            ValidationSeverity.ERROR
        }
        return CatalogValidationFinding(code, severity, if (pointer.isEmpty()) path else "$path#$pointer", message)
    }

    /**
     * Where references resolve for content of this catalog: its own data types, and no other
     * catalog's content, which the validator does not have; an aliased data type is checked for
     * presence through the consumer's resolver instead, and is not followed.
     */
    private fun ResourceValidationContext.dataTypeScope(): DataTypeScope = dataTypeScope ?: DataTypeScope.of(
        DataTypeCatalog(registry = null, namespace = null, key = catalogKey),
        resources.values.filterIsInstance<DataTypeResource>().associateBy { it.key },
    ) { alias -> if (catalogDependencies?.any { it.alias == alias } == false) DataTypeDependency.Undeclared else DataTypeDependency.Unavailable }

    /**
     * Holds a release's or a resource's metadata to [CatalogMetadata]: one to sixteen
     * reverse-DNS namespaces, at most 8 KiB serialized, reported as [invalid] and [tooLarge]. What a
     * namespace holds is its producer's business, not checked here.
     */
    internal fun validateMetadata(
        metadata: Map<String, Map<String, Any?>>,
        path: String,
        invalid: String,
        tooLarge: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        if (metadata.size !in CatalogMetadata.MIN_NAMESPACES..CatalogMetadata.MAX_NAMESPACES) {
            findings.error(
                invalid,
                path,
                "metadata must name ${CatalogMetadata.MIN_NAMESPACES} to ${CatalogMetadata.MAX_NAMESPACES} namespaces; omit it when empty",
            )
        }
        metadata.keys.sorted().forEach { namespace ->
            if (!CatalogMetadata.isValidNamespace(namespace)) {
                findings.error(
                    invalid,
                    "$path.$namespace",
                    "metadata namespace '$namespace' must be a lowercase reverse-DNS name of at most ${CatalogMetadata.NAMESPACE_MAX_LENGTH} characters",
                )
            }
        }
        val size = metadataMapper.writeValueAsBytes(metadata).size
        if (size > CatalogMetadata.MAX_SERIALIZED_BYTES) {
            findings.error(
                tooLarge,
                path,
                "metadata is $size bytes serialized; at most ${CatalogMetadata.MAX_SERIALIZED_BYTES} are allowed",
            )
        }
    }

    private val metadataMapper = jsonMapper { addModule(kotlinModule()) }

    private fun validateDocument(
        document: TemplateDocument,
        context: ResourceValidationContext,
        path: String,
        containingStencil: StencilResource?,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val report = TemplateValidator.validate(
            document,
            object : TemplateValidationContext {
                override val documentKind =
                    if (containingStencil == null) TemplateDocumentKind.TEMPLATE else TemplateDocumentKind.STENCIL
                override val currentCatalogKey: String = context.catalogKey
                override val containingStencil: CatalogResourceReference? = containingStencil?.let {
                    CatalogResourceReference("stencil", it.key, context.catalogKey)
                }

                override fun resolveResource(reference: CatalogResourceReference): ResourceResolution = resolveReference(reference, context)
            },
        )
        appendTemplateFindings(report, findings, path)
    }

    private fun appendTemplateFindings(
        report: TemplateValidationReport,
        findings: MutableList<CatalogValidationFinding>,
        path: String? = null,
    ) {
        findings += report.findings.map {
            val relativePath = it.path.removePrefix("$").removePrefix(".")
            CatalogValidationFinding(
                it.code,
                it.severity,
                when {
                    path == null -> relativePath
                    relativePath.isEmpty() -> path
                    else -> "$path.$relativePath"
                },
                it.message,
            )
        }
    }

    private fun validateTheme(
        resource: ThemeResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val bases = resource.inheritsFrom.orEmpty()
        bases.forEachIndexed { index, base -> validateThemeReference(base, context, "$path.inheritsFrom[$index]", findings) }
        if (bases.isNotEmpty()) {
            // A base that is missing is reported where it is named, once; here only what following them shows.
            ThemeBases.resolve(ScopedTheme(resource, context.themeScope())).findings
                .filter { it.code == ThemeBaseFindingCodes.BASE_CYCLE || it.code == ThemeBaseFindingCodes.TOO_MANY_BASES }
                .forEach { findings.error(it.code, "$path.inheritsFrom", it.message) }
        }
        validateFontRefs(resource.documentStyles, context, "$path.documentStyles", findings)
        resource.blockStylePresets.orEmpty().forEach { (name, value) ->
            validateFontRefs(value.styles, context, "$path.blockStylePresets.$name.styles", findings)
        }
        appendTemplateFindings(TemplateValidator.validateThemeStyles(resource.documentStyles, resource.blockStylePresets, resource.defaultBlockStyles), findings, path)
        resource.spacingUnit?.let { unit ->
            // From wire v8 the rule the API and rendering use; an archive written before keeps the
            // looser one it was made under.
            val message = if (context.sourceSchemaVersion >= SPACING_UNIT_BOUNDED_SINCE_WIRE_VERSION) {
                "spacingUnit must be a number of points from 0.5 to 16 with at most two decimals"
                    .takeUnless { unit.isFinite() && unit in 0.5f..16f && java.math.BigDecimal(unit.toString()).stripTrailingZeros().scale() <= 2 }
            } else {
                "spacingUnit must be a positive finite number".takeUnless { unit.isFinite() && unit > 0 }
            }
            message?.let { findings.error(CatalogValidationCodes.THEME_SPACING_UNIT_INVALID, "$path.spacingUnit", it) }
        }
    }

    private fun validateFontRefs(
        styles: Map<String, Any?>?,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val font = styles?.get("fontFamily") as? Map<*, *> ?: return
        val key = font["key"] as? String ?: return
        val catalogKey = font["catalogKey"] as? String
        validateReference(CatalogResourceReference("font", key, catalogKey), context, "$path.fontFamily", findings)
    }

    private fun validateAttribute(
        resource: AttributeResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        if (resource.allowedValues.isNotEmpty() && resource.codeListBinding != null) {
            findings.error(
                CatalogValidationCodes.ATTRIBUTE_VALUES_CONFLICT,
                path,
                "allowedValues and codeListBinding are mutually exclusive",
            )
        }
        resource.codeListBinding?.let {
            validateReference(
                CatalogResourceReference("codeList", it.key, it.catalogKey),
                context,
                "$path.codeListBinding",
                findings,
            )
        }
    }

    /** Rule ids are keys and unique, severities and scope roles known, `builtin` extras well formed (contract ADR 0010). */
    private fun validateQualityProfile(
        resource: QualityProfileResource,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val ids = mutableSetOf<String>()
        resource.rules.forEachIndexed { index, rule ->
            val rulePath = "$path.rules[$index]"
            when {
                !QualityProfiles.isValidRuleId(rule.id) -> findings.error(
                    CatalogValidationCodes.QUALITY_RULE_ID_INVALID,
                    "$rulePath.id",
                    "rule id must be ${CatalogKeys.MIN_LENGTH} to ${CatalogKeys.MAX_LENGTH} characters matching ${CatalogKeys.PATTERN}",
                )
                !ids.add(rule.id) -> findings.error(CatalogValidationCodes.QUALITY_RULE_ID_DUPLICATE, "$rulePath.id", "rule id '${rule.id}' is duplicated")
            }
            validateSeverity(rule.severity, "$rulePath.severity", findings)
            rule.scope?.roles?.forEach { role ->
                if (role !in QualityProfiles.FIELD_ROLES) {
                    findings.error(
                        CatalogValidationCodes.QUALITY_RULE_SCOPE_INVALID,
                        "$rulePath.scope.roles",
                        "unknown field role '$role'; one of ${QualityProfiles.FIELD_ROLES.joinToString()}",
                    )
                }
            }
            rule.extras?.get(QualityProfiles.BUILTIN_KIND)?.let { builtin ->
                QualityProfiles.builtinViolation(builtin)?.let {
                    findings.error(CatalogValidationCodes.QUALITY_RULE_EXTRA_INVALID, "$rulePath.extras.${QualityProfiles.BUILTIN_KIND}", it)
                }
            }
        }
    }

    private fun validateSeverity(
        severity: String,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        if (severity !in QualityProfiles.SEVERITIES) {
            findings.error(CatalogValidationCodes.QUALITY_SEVERITY_INVALID, path, "severity must be one of ${QualityProfiles.SEVERITIES.joinToString()}")
        }
    }

    /**
     * A quality binding's profiles resolve, its overrides' severities are known, and an override of a
     * profile held in this catalog names a rule that profile has (contract ADR 0010). A profile in
     * another catalog is not read here, so its rule ids are the consumer's to check. Neither list is
     * ordered, so a profile named twice, or a rule overridden twice, is reported rather than settled
     * by position.
     */
    internal fun validateQualityBinding(
        binding: QualityBinding,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        fun validateProfile(profile: QualityProfileRef, profilePath: String) {
            profile.catalogKey?.let { alias ->
                if (!CatalogAliases.isValid(alias)) {
                    findings.error(
                        CatalogValidationCodes.RESOURCE_KEY_INVALID,
                        "$profilePath.catalogKey",
                        "catalogKey must be an alias, ${CatalogAliases.MIN_LENGTH} to ${CatalogAliases.MAX_LENGTH} characters matching ${CatalogAliases.PATTERN}",
                    )
                }
            }
            validateReference(CatalogResourceReference("qualityProfile", profile.key, profile.catalogKey), context, "$profilePath.key", findings)
        }
        val profiles = mutableSetOf<QualityProfileRef>()
        binding.profiles.forEachIndexed { index, profile ->
            validateProfile(profile, "$path.profiles[$index]")
            if (!profiles.add(profile)) {
                findings.error(CatalogValidationCodes.QUALITY_BINDING_DUPLICATE, "$path.profiles[$index]", "quality profile '${profile.key}' is bound more than once")
            }
        }
        val overridden = mutableSetOf<Pair<QualityProfileRef, String>>()
        binding.overrides.forEachIndexed { index, override ->
            val overridePath = "$path.overrides[$index]"
            if (!overridden.add(override.profile to override.ruleId)) {
                findings.error(
                    CatalogValidationCodes.QUALITY_BINDING_DUPLICATE,
                    overridePath,
                    "rule '${override.ruleId}' of quality profile '${override.profile.key}' is overridden more than once",
                )
            }
            validateProfile(override.profile, "$overridePath.profile")
            override.severity?.let { validateSeverity(it, "$overridePath.severity", findings) }
            val local = override.profile.catalogKey == null || override.profile.catalogKey == context.catalogKey
            val profile = if (local) context.resources["qualityProfile/${override.profile.key}"] as? QualityProfileResource else null
            if (profile != null && profile.rules.none { it.id == override.ruleId }) {
                findings.error(
                    CatalogValidationCodes.QUALITY_OVERRIDE_RULE_UNKNOWN,
                    "$overridePath.ruleId",
                    "quality profile '${profile.key}' has no rule '${override.ruleId}'",
                )
            }
        }
    }

    private fun validateCodeList(
        resource: CodeListResource,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val codes = mutableSetOf<String>()
        resource.entries.forEachIndexed { index, entry ->
            if (!codes.add(entry.code)) {
                findings.error(CatalogValidationCodes.CODE_LIST_CODE_DUPLICATE, "$path.entries[$index].code", "code '${entry.code}' is duplicated")
            }
        }
    }

    private fun validateImage(
        resource: ImageResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        validateBinary(resource, context, path, findings)
        if (!MEDIA_TYPE.matches(resource.mediaType)) {
            findings.error(CatalogValidationCodes.ASSET_MEDIA_TYPE_INVALID, "$path.mediaType", "mediaType is not a valid type/subtype")
        }
        if ((resource.width != null && resource.width <= 0) || (resource.height != null && resource.height <= 0)) {
            findings.error(CatalogValidationCodes.ASSET_DIMENSIONS_INVALID, path, "image dimensions must be positive")
        }
    }

    /**
     * Checks one binary: that its path is safe and present, and that its declared hash is what the
     * bytes actually hash to.
     *
     * The hash is the binary's identity from wire v7, so a declared one that does not match its
     * content is a catalog claiming to carry something it does not. Checked here rather than
     * trusted, and skipped when the caller has no archive to read.
     */
    private val CONTENT_HASH = Regex("^[0-9a-f]{64}$")

    private fun sha256Hex(input: java.io.InputStream): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun validateBinary(
        binary: BinaryRef,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val contentHash = binary.contentHash
        val contentPath = binary.contentPath()

        // Read directly because a *declared* path is what needs checking for traversal; one the
        // hash implies cannot escape the archive.
        @Suppress("DEPRECATION")
        val contentUrl = binary.contentUrl
        val safe = when {
            contentUrl == null -> true
            // Wire v8 states the rule every path into the catalog follows.
            context.sourceSchemaVersion >= ARCHIVE_PATHS_SINCE_WIRE_VERSION -> CatalogArchivePaths.isValid(contentUrl)
            // Earlier versions are held to what they were always held to.
            else -> contentUrl.startsWith("./") && '\\' !in contentUrl && ".." !in contentUrl.split('/')
        }
        if (!safe) {
            findings.error(CatalogValidationCodes.ASSET_PATH_INVALID, "$path.contentUrl", "contentUrl must be a relative path below the manifest's directory")
            return
        }
        if (contentPath !in context.paths) {
            findings.error(CatalogValidationCodes.ASSET_FILE_MISSING, "$path.contentUrl", "content file '$contentPath' is missing")
            return
        }
        if (!CONTENT_HASH.matches(contentHash)) {
            findings.error(CatalogValidationCodes.ASSET_CONTENT_HASH_INVALID, "$path.contentHash", "contentHash must be a lowercase hex sha-256")
            return
        }
        val provider = context.content ?: return
        val actual = provider.open(contentPath).use(::sha256Hex)
        if (actual != contentHash) {
            findings.error(
                CatalogValidationCodes.ASSET_CONTENT_HASH_MISMATCH,
                "$path.contentHash",
                "content file '$contentPath' hashes to '$actual', not the declared '$contentHash'",
            )
        }
    }

    private fun validateFont(
        resource: FontResource,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        if (resource.kind !in setOf("sans", "serif", "mono", "condensed", "display")) {
            findings.error(CatalogValidationCodes.FONT_KIND_INVALID, "$path.kind", "font kind '${resource.kind}' is unsupported")
        }
        val faces = mutableSetOf<Pair<Int, Boolean>>()
        resource.variants.forEachIndexed { index, face ->
            if (face.weight !in 1..1000) {
                findings.error(CatalogValidationCodes.FONT_VARIANT_INVALID, "$path.variants[$index].weight", "font weight must be between 1 and 1000")
            }
            if (!faces.add(face.weight to face.italic)) {
                findings.error(CatalogValidationCodes.FONT_VARIANT_DUPLICATE, "$path.variants[$index]", "font face weight/italic combination is duplicated")
            }
            validateBinary(face, context, "$path.variants[$index]", findings)
        }
    }

    /** Where a theme's bases resolve, as [dataTypeScope] is for data types. */
    private fun ResourceValidationContext.themeScope(): ThemeScope = themeScope ?: ThemeScope.of(
        ThemeCatalog(registry = null, namespace = null, key = catalogKey),
        resources.values.filterIsInstance<ThemeResource>().associateBy { it.key },
    ) { alias -> if (catalogDependencies?.any { it.alias == alias } == false) ThemeDependency.Undeclared else ThemeDependency.Unavailable }

    /**
     * The catalog's default theme (wire v8, ADR 0007) or a theme's base (wire v9, ADR 0015): a theme
     * reference like a template's, resolved in the catalog itself or, when it names another catalog's
     * alias, through the resolver.
     */
    internal fun validateThemeReference(
        theme: CatalogThemeRef,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        theme.catalogKey?.let { catalogKey ->
            if (!CatalogAliases.isValid(catalogKey)) {
                findings.error(
                    CatalogValidationCodes.RESOURCE_KEY_INVALID,
                    "$path.catalogKey",
                    "catalogKey must be an alias, ${CatalogAliases.MIN_LENGTH} to ${CatalogAliases.MAX_LENGTH} characters matching ${CatalogAliases.PATTERN}",
                )
            }
        }
        validateReference(CatalogResourceReference("theme", theme.key, theme.catalogKey), context, "$path.key", findings)
    }

    private fun validateReference(
        reference: CatalogResourceReference,
        context: ResourceValidationContext,
        path: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        if (!CatalogKeys.isValid(reference.key)) {
            findings.error(
                CatalogValidationCodes.RESOURCE_KEY_INVALID,
                path,
                "${reference.type} reference key must be ${CatalogKeys.MIN_LENGTH} to ${CatalogKeys.MAX_LENGTH} characters matching ${CatalogKeys.PATTERN}",
            )
            return
        }
        val resolution = resolveReference(reference, context)
        if (resolution == ResourceResolution.MISSING) {
            findings.error(CatalogValidationCodes.RESOURCE_REFERENCE_MISSING, path, "${reference.type} resource '${reference.key}' cannot be resolved")
        }
    }

    /**
     * Resolves within the catalog when the reference names no alias, or the catalog's own key, and
     * otherwise through the consumer's resolver, with the alias resolved to the catalog the
     * dependency list declares for it (contract ADR 0003). An alias the list does not declare resolves to
     * [ResourceResolution.UNKNOWN]: it is reported once, as undeclared ([validateAliases]).
     */
    internal fun resolveReference(
        reference: CatalogResourceReference,
        context: ResourceValidationContext,
    ): ResourceResolution {
        val alias = reference.catalogKey
        if (alias == null || alias == context.catalogKey) {
            context.resources["${reference.type}/${reference.key}"] ?: return ResourceResolution.MISSING
            return ResourceResolution.PRESENT
        }
        val declared = context.catalogDependencies ?: return context.dependencyResolver.resolve(reference)
        val dependency = declared.firstOrNull { it.alias == alias } ?: return ResourceResolution.UNKNOWN
        return context.dependencyResolver.resolve(
            reference.copy(catalogKey = dependency.catalogKey, namespace = dependency.namespace, registry = dependency.registry),
        )
    }

    private val MEDIA_TYPE = Regex("^[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+$")
}

/** The wire version from which a schema refers only to data types, built-in schemas and itself (contract ADR 0009). */
private const val DATA_TYPES_SINCE_WIRE_VERSION = 9

/** The wire version from which every path into the catalog is held to [CatalogArchivePaths]. */
private const val ARCHIVE_PATHS_SINCE_WIRE_VERSION = 8

/** The wire version from which a theme's `spacingUnit` is held to 0.5 to 16 points, two decimals. */
private const val SPACING_UNIT_BOUNDED_SINCE_WIRE_VERSION = 8

/**
 * Entry point for complete portable catalog validation.
 *
 * The stream overload first invokes
 * [app.epistola.catalog.archive.CatalogArchiveReader], while the in-memory
 * overload validates manifest/detail consistency, release metadata,
 * dependency closure, every resource, nested template documents, stencil
 * composition, and canonical fingerprints.
 *
 * Suite-specific authorization, persistence, conflict handling, installed
 * dependency policy, rendering, and publication state intentionally remain
 * outside this validator.
 */
object CatalogValidator {
    /**
     * Safely decodes and validates a catalog ZIP stream.
     *
     * Archive and semantic findings are combined in deterministic order. The
     * input is consumed and closed by the archive reader.
     *
     * @throws java.io.IOException for unrecoverable stream or temporary-storage
     *   failures.
     */
    fun validate(
        input: InputStream,
        policy: CatalogValidationPolicy = CatalogValidationPolicy(),
    ): CatalogValidationReport {
        val read = CatalogArchiveReader.read(input, policy.archive, policy.migration)
        val archiveFindings = read.findings.map {
            CatalogValidationFinding(it.code, ValidationSeverity.ERROR, it.path, it.message)
        }
        val archive = read.archive ?: return CatalogValidationReport(archiveFindings.sorted())
        return archive.use {
            CatalogValidationReport((archiveFindings + validate(it, policy).findings).distinct().sorted())
        }
    }

    /**
     * Validates an already decoded [catalog].
     *
     * The caller retains ownership and must close [catalog] when appropriate.
     */
    fun validate(
        catalog: CatalogArchive,
        policy: CatalogValidationPolicy = CatalogValidationPolicy(),
    ): CatalogValidationReport {
        val findings = mutableListOf<CatalogValidationFinding>()
        val manifest = catalog.manifest
        if (manifest.schemaVersion != CatalogWireSchema.CURRENT_VERSION) {
            findings.error(
                CatalogValidationCodes.MANIFEST_SCHEMA_UNSUPPORTED,
                "catalog.json.schemaVersion",
                "schemaVersion ${manifest.schemaVersion} is not current version ${CatalogWireSchema.CURRENT_VERSION}",
            )
        }
        validateRelease(catalog, policy, findings)
        validateCatalogDependencies(manifest, catalog.sourceSchemaVersion >= RELEASE_COMPLETE_SINCE_WIRE_VERSION, findings)
        validateDependencies(manifest, policy, findings)

        val manifestKeys = mutableSetOf<String>()
        val entriesByKey = linkedMapOf<String, ResourceEntry>()
        manifest.resources.forEachIndexed { index, entry ->
            val key = "${entry.type}/${entry.key}"
            if (!manifestKeys.add(key)) {
                findings.error(CatalogValidationCodes.MANIFEST_RESOURCE_DUPLICATE, "catalog.json.resources[$index]", "resource '$key' is duplicated")
            }
            entriesByKey[key] = entry
            val expectedPath = "resources/$key.json"
            // An image migrated from catalog v6 keeps its file under `resources/asset/`: the
            // migration renames the type and cannot move the file. Accepted so such an archive
            // stays installable; anything written at v7 uses the type's own directory.
            val legacyPath = if (entry.type == "image") "resources/asset/${entry.key}.json" else null
            val declaredPath = entry.detailUrl.removePrefix("./")
            // Likewise a key the v7-to-v8 migration padded or cut (CatalogKeys.migrate): the file
            // keeps the name the source key gave it.
            val migratedPath = declaredPath.takeIf { catalog.sourceSchemaVersion < ARCHIVE_PATHS_SINCE_WIRE_VERSION && isMigratedDetailPath(it, entry) }
            if (catalog.sourceSchemaVersion >= ARCHIVE_PATHS_SINCE_WIRE_VERSION && !CatalogArchivePaths.isValid(entry.detailUrl)) {
                findings.error(
                    CatalogValidationCodes.MANIFEST_DETAIL_URL_INVALID,
                    "catalog.json.resources[$index].detailUrl",
                    "detailUrl must be a relative path below the manifest's directory",
                )
            } else if (declaredPath != expectedPath && declaredPath != legacyPath && declaredPath != migratedPath) {
                findings.error(
                    CatalogValidationCodes.MANIFEST_DETAIL_PATH_INVALID,
                    "catalog.json.resources[$index].detailUrl",
                    "detailUrl must be './$expectedPath' or '$expectedPath'",
                )
            }
            if ((expectedPath !in catalog.paths && legacyPath !in catalog.paths && migratedPath !in catalog.paths) || key !in catalog.resourceDetails) {
                findings.error(CatalogValidationCodes.MANIFEST_DETAIL_MISSING, expectedPath, "manifest resource '$key' has no detail document")
            }
        }
        catalog.resourceDetails.forEach { (key, detail) ->
            val entry = entriesByKey[key]
            val path = "resources/$key.json"
            if (entry == null) {
                findings.error(CatalogValidationCodes.MANIFEST_DETAIL_UNDECLARED, path, "resource detail '$key' is not declared in the manifest")
            } else {
                if (detail.schemaVersion != manifest.schemaVersion) {
                    findings.error(CatalogValidationCodes.RESOURCE_SCHEMA_MISMATCH, "$path.schemaVersion", "resource and manifest schemaVersion differ")
                }
                if (detail.resource.type != entry.type) {
                    findings.error(CatalogValidationCodes.RESOURCE_TYPE_MISMATCH, "$path.resource.type", "resource type differs from manifest")
                }
                if (detail.resource.key != entry.key) {
                    findings.error(CatalogValidationCodes.RESOURCE_KEY_MISMATCH, "$path.resource.key", "resource key differs from manifest")
                }
                if (detail.resource.name != entry.name) {
                    findings.error(CatalogValidationCodes.RESOURCE_NAME_MISMATCH, "$path.resource.name", "resource name differs from manifest")
                }
                // A template's description is the source the manifest entry copies (wire v8).
                val description = (detail.resource as? TemplateResource)?.description
                if (description != null && entry.description != null && description != entry.description) {
                    findings.error(CatalogValidationCodes.RESOURCE_DESCRIPTION_MISMATCH, "$path.resource.description", "template description differs from manifest")
                }
            }
        }
        val resources = catalog.resourceDetails.mapValues { it.value.resource }
        validateCatalogInfo(manifest.catalog, resources, findings)
        val context = ResourceValidationContext(
            catalogKey = manifest.catalog.key,
            resources = resources,
            paths = catalog.paths,
            dependencyResolver = policy.dependencyResolver,
            catalogDependencies = manifest.catalogDependencies.orEmpty(),
            sourceSchemaVersion = catalog.sourceSchemaVersion,
            // The archive's bytes, so a binary's declared contentHash is checked against them (#91).
            content = catalog.content,
        )
        manifest.catalog.defaultTheme?.let { validateDefaultTheme(manifest, it, context, findings) }
        manifest.catalog.quality?.let { validateCatalogQuality(manifest, it, context, findings) }
        catalog.resourceDetails.toSortedMap().forEach { (key, detail) ->
            findings += ResourceValidator.validate(detail, context, "resources/$key.json").findings
        }
        validateStencilComposition(resources, manifest.catalog.key, findings)
        validateCarriedReleases(catalog, policy, findings)
        return CatalogValidationReport(findings.distinct().sorted())
    }

    /**
     * The releases [catalog] carries (wire v8): the same rules the reader applies
     * ([CatalogArchiveDependencies]), and each release validated as a catalog of its own, its
     * findings reported under its path (`dependencies/…/1.0.0.zip!/catalog.json`).
     */
    private fun validateCarriedReleases(
        catalog: CatalogArchive,
        policy: CatalogValidationPolicy,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        if (catalog.dependencies.isEmpty()) return
        val carried = catalog.dependencies.associate {
            CatalogDependencyArchivePaths.Coordinates(it.registry, it.namespace, it.catalogKey, it.releaseVersion) to it.archive
        }
        CatalogArchiveDependencies.check(catalog.manifest, carried).findings.forEach {
            findings.error(it.code, it.path, it.message)
        }
        catalog.dependencies.forEach { release ->
            if (release.archive.dependencies.isNotEmpty()) {
                findings.error(
                    ArchiveValidationCodes.ARCHIVE_DEPENDENCY_NESTED,
                    release.path,
                    "a carried release may not carry releases itself: every release lives in the outer archive's dependencies/",
                )
            }
            validate(release.archive, policy).findings.forEach {
                findings += it.copy(path = CatalogArchiveDependencies.nested(release.path, it.path))
            }
        }
    }

    /**
     * Whether [declaredPath] is where a catalog written before wire v8 filed [entry] under the key
     * the v7-to-v8 migration rewrote ([CatalogKeys.migrate]): the type's directory (or `asset/` for an
     * image from catalog v6), named by the source key.
     */
    private fun isMigratedDetailPath(
        declaredPath: String,
        entry: ResourceEntry,
    ): Boolean {
        if (!declaredPath.endsWith(".json")) return false
        val directory = declaredPath.substringBeforeLast('/', "")
        val sourceKey = declaredPath.substringAfterLast('/').removeSuffix(".json")
        val directories = setOfNotNull("resources/${entry.type}", "resources/asset".takeIf { entry.type == "image" })
        return directory in directories && sourceKey != entry.key && CatalogKeys.migrate(sourceKey) == entry.key
    }

    private fun validateStencilComposition(
        resources: Map<String, CatalogResource>,
        catalogKey: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val stencils = resources.values
            .filterIsInstance<StencilResource>()
            .associateBy { StencilResourceIdentity(it.key) }
        val edges = stencils.mapValues { (_, stencil) ->
            val parentByNode = stencil.content.slots.values
                .flatMap { slot -> slot.children.map { child -> child to slot.nodeId } }
                .toMap()

            fun hasStencilAncestor(node: Node): Boolean {
                val visited = mutableSetOf<String>()
                var parentId = parentByNode[node.id]
                while (parentId != null && visited.add(parentId)) {
                    val parent = stencil.content.nodes[parentId] ?: return false
                    if (parent.type == "stencil") return true
                    parentId = parentByNode[parent.id]
                }
                return false
            }

            stencil.content.nodes.values
                .filter { it.type == "stencil" && !hasStencilAncestor(it) }
                .sortedBy(Node::id)
                .mapNotNull { node ->
                    val stencilKey = node.props?.get("stencilKey") as? String ?: return@mapNotNull null
                    // A stencil of another catalog, by its alias, is outside this catalog's graph.
                    val referenceCatalog = node.props["catalogKey"] as? String ?: catalogKey
                    if (referenceCatalog != catalogKey) return@mapNotNull null
                    StencilCompositionEdge(
                        target = StencilResourceIdentity(stencilKey),
                        path = "resources/stencil/${stencil.key}.json.resource.content.nodes.${node.id}.props.stencilKey",
                    )
                }
        }
        val greatestDepth = mutableMapOf<StencilResourceIdentity, Int>()

        fun visit(
            current: StencilResourceIdentity,
            ancestors: Set<StencilResourceIdentity>,
            depth: Int,
        ) {
            edges[current].orEmpty().forEach { edge ->
                val target = edge.target
                if (target in ancestors) {
                    findings.error(
                        TemplateValidationCodes.STENCIL_RECURSION,
                        edge.path,
                        "stencil '${target.key}' would contain itself transitively",
                    )
                    return@forEach
                }
                val nextDepth = depth + 1
                if (nextDepth > TemplateValidationLimits.MAX_STENCIL_NESTING_DEPTH) {
                    findings.error(
                        TemplateValidationCodes.STENCIL_NESTING_DEPTH_EXCEEDED,
                        edge.path,
                        "stencil nesting depth $nextDepth exceeds maximum ${TemplateValidationLimits.MAX_STENCIL_NESTING_DEPTH}",
                    )
                    return@forEach
                }
                if (target in stencils) {
                    val previousDepth = greatestDepth[target] ?: 0
                    if (nextDepth > previousDepth) {
                        greatestDepth[target] = nextDepth
                        visit(target, ancestors + target, nextDepth)
                    }
                }
            }
        }

        stencils.keys.sortedBy { it.key }.forEach { stencil ->
            if ((greatestDepth[stencil] ?: 0) < 1) {
                greatestDepth[stencil] = 1
                visit(stencil, setOf(stencil), 1)
            }
        }
    }

    private fun validateRelease(
        catalog: CatalogArchive,
        policy: CatalogValidationPolicy,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val release = catalog.manifest.release
        if (!CatalogReleaseVersions.isValid(release.version)) {
            findings.error(
                CatalogValidationCodes.RELEASE_VERSION_INVALID,
                "catalog.json.release.version",
                "release version must be MAJOR.MINOR.PATCH, or MAJOR.MINOR.PATCH-<namespace>.<N> for a patch release, and nothing else",
            )
        }
        release.releaseId?.let {
            if (!CatalogReleaseIds.isValid(it)) {
                findings.error(
                    CatalogValidationCodes.RELEASE_ID_INVALID,
                    "catalog.json.release.releaseId",
                    "releaseId must be lowercase letters, digits and single hyphens, " +
                        "${CatalogReleaseIds.MIN_LENGTH} to ${CatalogReleaseIds.MAX_LENGTH} characters",
                )
            }
        }
        release.metadata?.let {
            ResourceValidator.validateMetadata(
                it,
                "catalog.json.release.metadata",
                CatalogValidationCodes.RELEASE_METADATA_INVALID,
                CatalogValidationCodes.RELEASE_METADATA_TOO_LARGE,
                findings,
            )
        }
        release.base?.let { validateReleaseBase(it, findings) }
        release.releasedAt?.let {
            if (runCatching { OffsetDateTime.parse(it) }.isFailure) {
                findings.error(CatalogValidationCodes.RELEASE_TIMESTAMP_INVALID, "catalog.json.release.releasedAt", "releasedAt must be an ISO-8601 offset timestamp")
            }
        }
        if (release.fingerprint == null && catalog.sourceSchemaVersion >= RELEASE_COMPLETE_SINCE_WIRE_VERSION) {
            // The fingerprint is the release's identity, which a pin and a base name. A catalog
            // migrated from wire v7, where it was optional, keeps going without one.
            findings.error(
                CatalogValidationCodes.RELEASE_FINGERPRINT_INVALID,
                "catalog.json.release.fingerprint",
                "a release carries its fingerprint, the identity a pin and a base name: " +
                    "${CatalogCanonicalizer.releaseFingerprintVersion(catalog.sourceSchemaVersion).label}:<lowercase SHA-256 hex>",
            )
        }
        release.fingerprint?.let {
            // From wire v8 the fingerprint names its algorithm, and a release is fingerprinted with
            // the one its wire version fixes: an older algorithm covers less, so accepting it would
            // verify less, and a newer one, from a later wire version, is not this version's.
            // Before wire v8 it is bare hex and the wire version implies the algorithm.
            val qualified = catalog.sourceSchemaVersion >= QUALIFIED_FINGERPRINT_SINCE_WIRE_VERSION
            val required = if (qualified) CatalogCanonicalizer.releaseFingerprintVersion(catalog.sourceSchemaVersion) else null
            val invalid = if (required != null) {
                QualifiedCatalogFingerprint.parse(it)?.version != required
            } else {
                !SHA256.matches(it)
            }
            if (invalid) {
                val message = if (qualified) {
                    "fingerprint must name the algorithm of wire v${catalog.sourceSchemaVersion}: ${required?.label}:<lowercase SHA-256 hex>"
                } else {
                    "fingerprint must be a lowercase SHA-256 hex string"
                }
                findings.error(CatalogValidationCodes.RELEASE_FINGERPRINT_INVALID, "catalog.json.release.fingerprint", message)
            } else if (policy.verifyFingerprint) {
                val matches = when {
                    qualified -> CatalogCanonicalizer.matchesQualifiedFingerprint(catalog, it)
                    // Migration may have rewritten keywords, or removed stencil versions, that the
                    // fingerprint was computed over.
                    catalog.sourceSchemaVersion >= V4_FINGERPRINT_SINCE_WIRE_VERSION ->
                        CatalogCanonicalizer.matchesSourceV4Fingerprint(catalog, it)
                    else -> CatalogCanonicalizer.matchesFingerprint(catalog, it)
                }
                if (!matches) {
                    findings.error(
                        CatalogValidationCodes.RELEASE_FINGERPRINT_MISMATCH,
                        "catalog.json.release.fingerprint",
                        "fingerprint does not match current or legacy canonical catalog content",
                    )
                }
            }
        }
        catalog.manifest.includes.orEmpty().forEachIndexed { index, include ->
            if (runCatching { URI(include.url) }.getOrNull()?.isAbsolute != true) {
                findings.error(CatalogValidationCodes.MANIFEST_DETAIL_PATH_INVALID, "catalog.json.includes[$index].url", "include URL must be absolute")
            }
        }
    }

    /**
     * Holds `release.base` to a release number and a known qualified fingerprint. Whether the base
     * is a release the receiver has, and whether it is below this release, is the receiver's to
     * judge; the base is kept as given.
     */
    private fun validateReleaseBase(
        base: ReleaseBase,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val path = "catalog.json.release.base"
        if (!CatalogReleaseVersions.isValid(base.version)) {
            findings.error(CatalogValidationCodes.RELEASE_BASE_INVALID, "$path.version", "base version must be MAJOR.MINOR.PATCH, or MAJOR.MINOR.PATCH-<namespace>.<N> for a patch release, and nothing else")
        }
        if (!ReleaseBase.isValidFingerprint(base.fingerprint)) {
            findings.error(CatalogValidationCodes.RELEASE_BASE_INVALID, "$path.fingerprint", "base fingerprint must name a known algorithm: v6:<lowercase SHA-256 hex>")
        }
    }

    /**
     * A default theme in another catalog lives in a catalog this one depends on (ADR 0007), so its
     * alias must be declared in catalogDependencies, which pins the release it renders with (contract ADR
     * 0003).
     */
    private fun validateDefaultTheme(
        manifest: CatalogManifest,
        theme: CatalogThemeRef,
        context: ResourceValidationContext,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val path = "catalog.json.catalog.defaultTheme"
        ResourceValidator.validateThemeReference(theme, context, path, findings)
        val alias = theme.catalogKey ?: return
        if (manifest.catalogDependencies.orEmpty().none { it.alias == alias }) {
            findings.error(
                CatalogValidationCodes.DEPENDENCY_CATALOG_UNDECLARED,
                path,
                if (alias == manifest.catalog.key) {
                    "defaultTheme names the catalog's own key '$alias'; a theme of the catalog itself names no catalog"
                } else {
                    "defaultTheme names the catalog alias '$alias', which catalogDependencies does not declare"
                },
            )
        }
    }

    /** The catalog's quality binding, as a template's is, and every alias it names declared (contract ADR 0010). */
    private fun validateCatalogQuality(
        manifest: CatalogManifest,
        binding: QualityBinding,
        context: ResourceValidationContext,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val path = "catalog.json.catalog.quality"
        ResourceValidator.validateQualityBinding(binding, context, path, findings)
        val references = mutableListOf<CatalogReferences.Reference>()
        CatalogReferences.inQualityBinding(binding, path, references)
        val declared = manifest.catalogDependencies.orEmpty().mapTo(mutableSetOf()) { it.alias }
        references.filter { it.alias !in declared }.forEach { reference ->
            findings.error(
                CatalogValidationCodes.DEPENDENCY_CATALOG_UNDECLARED,
                reference.path,
                if (reference.alias == manifest.catalog.key) {
                    "quality names the catalog's own key '${reference.alias}'; a profile of the catalog itself names no catalog"
                } else {
                    "quality names the catalog alias '${reference.alias}', which catalogDependencies does not declare"
                },
            )
        }
    }

    private fun validateCatalogInfo(
        catalog: CatalogInfo,
        resources: Map<String, CatalogResource>,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        CatalogPresets.violations(catalog.presets).forEach { violation ->
            findings.error(
                when (violation.rule) {
                    PresetRule.KEY_INVALID -> CatalogValidationCodes.PRESET_KEY_INVALID
                    PresetRule.NAME_INVALID -> CatalogValidationCodes.PRESET_NAME_INVALID
                    PresetRule.DESCRIPTION_TOO_LONG -> CatalogValidationCodes.PRESET_DESCRIPTION_INVALID
                    PresetRule.DUPLICATE -> CatalogValidationCodes.PRESET_DUPLICATE
                },
                "catalog.json.catalog.presets[${violation.index}].${violation.member}",
                violation.message,
            )
        }
        val seenAttributes = mutableSetOf<Pair<String, String>>()
        catalog.attributes.forEachIndexed { index, attribute ->
            val path = "catalog.json.catalog.attributes[$index]"
            if (!ATTRIBUTE_IDENTITY.matches(attribute.catalogKey)) {
                findings.error(
                    CatalogValidationCodes.CATALOG_ATTRIBUTE_IDENTITY_INVALID,
                    "$path.catalogKey",
                    "attribute catalogKey must contain lowercase letters, digits, and hyphens",
                )
            }
            if (!CatalogKeys.isValid(attribute.key)) {
                findings.error(
                    CatalogValidationCodes.CATALOG_ATTRIBUTE_IDENTITY_INVALID,
                    "$path.key",
                    "attribute key must be ${CatalogKeys.MIN_LENGTH} to ${CatalogKeys.MAX_LENGTH} characters matching ${CatalogKeys.PATTERN}",
                )
            }
            if (!seenAttributes.add(attribute.catalogKey to attribute.key)) {
                findings.error(
                    CatalogValidationCodes.CATALOG_ATTRIBUTE_DUPLICATE,
                    path,
                    "attribute '${attribute.catalogKey}.${attribute.key}' is duplicated",
                )
            }
        }
        CatalogKeywords.violations(catalog.keywords.toList()).forEach { violation ->
            findings.error(
                when (violation.rule) {
                    KeywordRule.INVALID -> CatalogValidationCodes.KEYWORD_INVALID
                    KeywordRule.TOO_LONG -> CatalogValidationCodes.KEYWORD_TOO_LONG
                    KeywordRule.DUPLICATE -> CatalogValidationCodes.KEYWORD_DUPLICATE
                    KeywordRule.LIMIT_EXCEEDED -> CatalogValidationCodes.KEYWORD_LIMIT_EXCEEDED
                },
                violation.index?.let { "catalog.json.catalog.keywords[$it]" } ?: "catalog.json.catalog.keywords",
                violation.message,
            )
        }
        catalog.license?.let { license ->
            if (license.name.isBlank() || license.name != license.name.trim()) {
                findings.error(
                    CatalogValidationCodes.CATALOG_LICENSE_INVALID,
                    "catalog.json.catalog.license.name",
                    "license name must be nonblank and must not contain leading or trailing whitespace",
                )
            }
            license.spdxExpression?.let { expression ->
                if (expression.isBlank() || expression != expression.trim()) {
                    findings.error(
                        CatalogValidationCodes.CATALOG_LICENSE_INVALID,
                        "catalog.json.catalog.license.spdxExpression",
                        "SPDX expression must be nonblank and must not contain leading or trailing whitespace",
                    )
                }
            }
            license.url?.let { url ->
                val uri = runCatching { URI(url) }.getOrNull()
                if (
                    url != url.trim() ||
                    uri?.isAbsolute != true ||
                    uri.scheme?.lowercase() !in setOf("http", "https") ||
                    uri.host.isNullOrBlank()
                ) {
                    findings.error(
                        CatalogValidationCodes.CATALOG_LICENSE_INVALID,
                        "catalog.json.catalog.license.url",
                        "license URL must be an absolute HTTP or HTTPS URL without surrounding whitespace",
                    )
                }
            }
            license.copyrightText?.let { copyright ->
                if (copyright.isBlank() || copyright != copyright.trim()) {
                    findings.error(
                        CatalogValidationCodes.CATALOG_LICENSE_INVALID,
                        "catalog.json.catalog.license.copyrightText",
                        "copyright text must be nonblank and must not contain leading or trailing whitespace",
                    )
                }
            }
        }
        val presentation = catalog.presentation ?: return
        presentation.iconImageKey?.let { key ->
            validatePresentationAsset(key, "catalog.json.catalog.presentation.iconImageKey", resources, findings)
        }
        val seen = mutableSetOf<String>()
        presentation.imageKeys.forEachIndexed { index, slug ->
            val path = "catalog.json.catalog.presentation.imageKeys[$index]"
            if (!seen.add(slug)) {
                findings.error(
                    CatalogValidationCodes.PRESENTATION_IMAGE_DUPLICATE,
                    path,
                    "gallery asset '$slug' is duplicated",
                )
            }
            validatePresentationAsset(slug, path, resources, findings)
        }
    }

    private fun validatePresentationAsset(
        slug: String,
        path: String,
        resources: Map<String, CatalogResource>,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val asset = resources["image/$slug"] as? ImageResource
        if (asset == null) {
            val code = if (resources.values.any { it.key == slug }) {
                CatalogValidationCodes.PRESENTATION_RESOURCE_NOT_ASSET
            } else {
                CatalogValidationCodes.PRESENTATION_ASSET_MISSING
            }
            val message = if (code == CatalogValidationCodes.PRESENTATION_RESOURCE_NOT_ASSET) {
                "presentation reference '$slug' does not resolve to an asset resource"
            } else {
                "presentation asset '$slug' cannot be resolved"
            }
            findings.error(code, path, message)
        } else if (!asset.mediaType.substringBefore('/').equals("image", ignoreCase = true)) {
            findings.error(
                CatalogValidationCodes.PRESENTATION_ASSET_MEDIA_TYPE_INVALID,
                path,
                "presentation asset '$slug' must declare an image media type",
            )
        }
    }

    /**
     * Wire v8: the catalog names its registry in full and its namespace, and declares each catalog it
     * depends on once, never itself, under an alias of its own (contract ADR 0003), with, unless migrated, the
     * release it pins: its fingerprint, and the number it had.
     */
    /**
     * Holds `catalogDependencies` to its rules. When [pinned] (an archive written at wire v8 or
     * later, not one migrated from wire v7, which had no pins), every declaration pins a release: a
     * release renders with particular releases of its dependencies, and its fingerprint covers them.
     */
    private fun validateCatalogDependencies(
        manifest: CatalogManifest,
        pinned: Boolean,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val own = CatalogIdentity(manifest.catalog.registry, manifest.catalog.namespace, manifest.catalog.key)
        validateTopLevelIdentity(manifest.catalog.registry, manifest.catalog.namespace, "catalog.json.catalog", "catalog", findings)
        val seen = mutableSetOf<CatalogIdentity>()
        val aliases = mutableSetOf<String>()
        manifest.catalogDependencies.orEmpty().forEachIndexed { index, dependency ->
            val path = "catalog.json.catalogDependencies[$index]"
            val identity = CatalogIdentity(dependency.registry, dependency.namespace, dependency.catalogKey)
            when {
                !CatalogAliases.isValid(dependency.alias) -> findings.error(
                    CatalogValidationCodes.DEPENDENCY_ALIAS_INVALID,
                    "$path.alias",
                    "alias must be ${CatalogAliases.MIN_LENGTH} to ${CatalogAliases.MAX_LENGTH} characters matching ${CatalogAliases.PATTERN}",
                )
                dependency.alias == manifest.catalog.key -> findings.error(
                    CatalogValidationCodes.DEPENDENCY_ALIAS_INVALID,
                    "$path.alias",
                    "alias '${dependency.alias}' is the catalog's own key, which content uses for the catalog itself",
                )
                !aliases.add(dependency.alias) -> findings.error(
                    CatalogValidationCodes.DEPENDENCY_ALIAS_DUPLICATE,
                    "$path.alias",
                    "alias '${dependency.alias}' is declared more than once",
                )
            }
            validateTopLevelIdentity(dependency.registry, dependency.namespace, path, "catalog dependency", findings)
            if (!CatalogKeys.matches(CatalogKeys.CATALOG, dependency.catalogKey)) {
                findings.error(
                    CatalogValidationCodes.RESOURCE_KEY_INVALID,
                    "$path.catalogKey",
                    "catalogKey must be ${CatalogKeys.CATALOG.minLength} to ${CatalogKeys.CATALOG.maxLength} characters matching ${CatalogKeys.CATALOG.pattern}",
                )
            }
            if (identity == own) {
                findings.error(CatalogValidationCodes.DEPENDENCY_CATALOG_SELF, path, "a catalog cannot depend on itself")
            }
            if (!seen.add(identity)) {
                findings.error(
                    CatalogValidationCodes.DEPENDENCY_CATALOG_DUPLICATE,
                    path,
                    "catalog $identity is declared more than once",
                )
            }
            if (pinned && dependency.releaseVersion == null) {
                findings.error(
                    CatalogValidationCodes.DEPENDENCY_CATALOG_VERSION_INVALID,
                    "$path.releaseVersion",
                    "a release pins every catalog it declares: releaseVersion and releaseFingerprint are required",
                )
            }
            dependency.releaseVersion?.let { release ->
                if (!CatalogReleaseVersions.isValid(release)) {
                    findings.error(
                        CatalogValidationCodes.DEPENDENCY_CATALOG_VERSION_INVALID,
                        "$path.releaseVersion",
                        "releaseVersion must be MAJOR.MINOR.PATCH, or MAJOR.MINOR.PATCH-<namespace>.<N> for a patch release, and nothing else",
                    )
                }
            }
            val fingerprintFinding = when {
                dependency.releaseVersion == null && dependency.releaseFingerprint != null ->
                    "releaseFingerprint must be null when no releaseVersion is recorded"
                dependency.releaseVersion != null && dependency.releaseFingerprint == null ->
                    "releaseFingerprint is required when a releaseVersion is recorded"
                dependency.releaseFingerprint != null && !CatalogDependency.isValidReleaseFingerprint(dependency.releaseFingerprint) ->
                    "releaseFingerprint must name a known algorithm: v6:<lowercase SHA-256 hex>"
                else -> null
            }
            fingerprintFinding?.let { findings.error(CatalogValidationCodes.DEPENDENCY_CATALOG_FINGERPRINT_INVALID, "$path.releaseFingerprint", it) }
        }
    }

    /** Where an archive names a catalog at its top level, both registry and namespace are required. */
    private fun validateTopLevelIdentity(
        registry: String?,
        namespace: String?,
        path: String,
        what: String,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        when {
            registry == null -> findings.error(CatalogValidationCodes.REGISTRY_INVALID, "$path.registry", "$what names no registry")
            !CatalogNamespaces.isValidRegistry(registry) -> findings.error(
                CatalogValidationCodes.REGISTRY_INVALID,
                "$path.registry",
                "$what registry '$registry' must be a DNS name written in full",
            )
        }
        when {
            namespace == null -> findings.error(CatalogValidationCodes.NAMESPACE_INVALID, "$path.namespace", "$what names no namespace")
            !CatalogNamespaces.isValid(namespace) -> findings.error(
                CatalogValidationCodes.NAMESPACE_INVALID,
                "$path.namespace",
                "$what namespace '$namespace' must be a lowercase slug",
            )
        }
    }

    /** A catalog's identity: registry, namespace and key. Parts are null only in a malformed manifest. */
    private data class CatalogIdentity(
        val registry: String?,
        val namespace: String?,
        val catalogKey: String,
    ) {
        override fun toString(): String = "'$catalogKey' in namespace '$namespace' of registry '$registry'"
    }

    /**
     * The manifest's index of what the content uses in other catalogs (`dependencies`): each entry
     * names a declared alias (contract ADR 0003), never the catalog itself, at most once, and resolves through
     * the consumer's resolver against the catalog the alias is declared for.
     */
    private fun validateDependencies(
        manifest: CatalogManifest,
        policy: CatalogValidationPolicy,
        findings: MutableList<CatalogValidationFinding>,
    ) {
        val declared = manifest.catalogDependencies.orEmpty().associateBy { it.alias }
        val seen = mutableSetOf<String>()
        manifest.dependencies.orEmpty().forEachIndexed { index, dependency ->
            val path = "catalog.json.dependencies[$index]"
            val type = when (dependency) {
                is DependencyRef.Theme -> "theme"
                is DependencyRef.Stencil -> "stencil"
                is DependencyRef.CodeList -> "codeList"
                is DependencyRef.Font -> "font"
                is DependencyRef.Image -> "image"
                is DependencyRef.QualityProfile -> "qualityProfile"
                is DependencyRef.DataType -> "dataType"
            }
            val alias = dependency.catalogKey
            val key = "$type|$alias|${dependency.key}"
            if (!seen.add(key)) {
                findings.error(CatalogValidationCodes.DEPENDENCY_DUPLICATE, path, "dependency '$key' is duplicated")
            }
            if (!CatalogKeys.isValid(dependency.key)) {
                findings.error(
                    CatalogValidationCodes.RESOURCE_KEY_INVALID,
                    "$path.key",
                    "dependency key must be ${CatalogKeys.MIN_LENGTH} to ${CatalogKeys.MAX_LENGTH} characters matching ${CatalogKeys.PATTERN}",
                )
            }
            val catalog = declared[alias]
            when {
                alias == manifest.catalog.key -> findings.error(
                    CatalogValidationCodes.DEPENDENCY_CATALOG_SELF,
                    path,
                    "dependency '$key' names the catalog itself",
                )
                catalog == null -> findings.error(
                    CatalogValidationCodes.DEPENDENCY_CATALOG_UNDECLARED,
                    path,
                    "dependency '$key' names the catalog alias '$alias', which catalogDependencies does not declare",
                )
            }
            val reference = CatalogResourceReference(type, dependency.key, catalog?.catalogKey ?: alias, catalog?.namespace, catalog?.registry)
            if (catalog != null && policy.dependencyResolver.resolve(reference) == ResourceResolution.MISSING) {
                findings.error(
                    CatalogValidationCodes.DEPENDENCY_REFERENCE_MISSING,
                    path,
                    "dependency '$key' cannot be resolved",
                )
            }
        }
    }

    private val SHA256 = Regex("^[0-9a-f]{64}$")

    /** Wire version from which a catalog must carry a V4 fingerprint. */
    private const val V4_FINGERPRINT_SINCE_WIRE_VERSION = 6

    /** Wire version from which a catalog must carry a V5 fingerprint. */
    private const val QUALIFIED_FINGERPRINT_SINCE_WIRE_VERSION = 8

    /** The wire version from which a release carries its fingerprint and pins every dependency. */
    private const val RELEASE_COMPLETE_SINCE_WIRE_VERSION = 8
    private val ATTRIBUTE_IDENTITY = Regex("^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$")

    private data class StencilResourceIdentity(
        val key: String,
    )

    private data class StencilCompositionEdge(
        val target: StencilResourceIdentity,
        val path: String,
    )
}

internal object PortableJsonSchema {
    private val mapper = jsonMapper { addModule(kotlinModule()) }
    private val schemaRegistry = registry(formatAssertions = null)

    /** The same, its formats checked: as a template's `checkFormats` asks, and for data types (contract ADR 0009 part 2). */
    private val formatCheckingRegistry = registry(formatAssertions = true)

    /** The same, its formats notes in every dialect, draft 7 included: as a template's `checkFormats` off asks. */
    private val formatIgnoringRegistry = registry(formatAssertions = false)

    /** [formatAssertions] null leaves formats as each dialect has them: an annotation in 2020-12. */
    private fun registry(formatAssertions: Boolean?) = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12) { builder ->
        builder.schemas(
            (SchemaReferences.BUILT_IN_IDS + TextFields.CONTENT_SCHEMA).associateWith { id ->
                val filename = id.substringAfterLast("/")
                requireNotNull(
                    PortableJsonSchema::class.java.getResource(
                        "/META-INF/epistola-catalog/schemas/$filename",
                    ),
                ) { "Missing bundled catalog schema $filename" }.readText()
            },
        )
        if (formatAssertions != null) builder.schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(formatAssertions).build())
    }

    /**
     * Problems with [schema] itself, references included. The validator resolves a `$ref` only when
     * data reaches it, so the schema's validators are initialized here: a reference that resolves to
     * nothing is reported now, not missed for a model without examples or thrown out of [validate].
     * Nothing is fetched, so only a local pointer or a bundled schema resolves.
     */
    fun checkSchema(schema: Map<String, Any?>): List<String> = runCatching {
        schemaRegistry.getSchema(mapper.writeValueAsString(schema)).initializeValidators()
    }.fold(
        onSuccess = { emptyList() },
        onFailure = { listOf("invalid JSON Schema: ${it.message}") },
    )

    /**
     * [data] with each absent property's `default` filled in, recursing into nested objects. A present
     * value, an explicit `null` included, is kept: a `default` stands in only for an absent key.
     * Composition keywords (`allOf`, `oneOf`, `anyOf`) are not expanded.
     */
    @Suppress("UNCHECKED_CAST")
    fun withDefaults(
        data: Map<String, Any?>,
        schema: Map<String, Any?>,
    ): Map<String, Any?> {
        val properties = schema["properties"] as? Map<String, Any?> ?: return data
        val result = LinkedHashMap(data)
        for ((name, property) in properties) {
            val propertySchema = property as? Map<String, Any?> ?: continue
            if (name !in result && "default" in propertySchema) result[name] = propertySchema["default"]
            (result[name] as? Map<String, Any?>)?.let { nested -> result[name] = withDefaults(nested, propertySchema) }
        }
        return result
    }

    /** [value]'s problems against [schema], its formats checked when [checkFormats] says so and notes otherwise. */
    fun validate(
        value: Any?,
        schema: Map<String, Any?>,
        checkFormats: Boolean = false,
    ): List<String> {
        val schemaNode = mapper.valueToTree<ObjectNode>(schema)
        relaxDateTimeInPlace(schemaNode)
        val jsonSchema = (if (checkFormats) formatCheckingRegistry else formatIgnoringRegistry).getSchema(mapper.writeValueAsString(schemaNode))
        return jsonSchema.validate(mapper.writeValueAsString(value), InputFormat.JSON)
            .map { "${it.instanceLocation}: ${it.message}" }
            .sorted()
    }

    private fun relaxDateTimeInPlace(node: JsonNode) {
        when (node) {
            is ObjectNode -> {
                val format = node.get("format")
                if (format?.isString == true && format.asString() == "date-time") {
                    node.remove("format")
                    if (!node.has("pattern")) node.put("pattern", LENIENT_DATE_TIME_PATTERN)
                }
                node.properties().forEach { (_, child) -> relaxDateTimeInPlace(child) }
            }
            is ArrayNode -> node.forEach(::relaxDateTimeInPlace)
            else -> Unit
        }
    }

    private const val LENIENT_DATE_TIME_PATTERN =
        "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?(Z|[+-]\\d{2}:\\d{2})?$"
}

/** Reports [key] at [path] unless it satisfies the one resource key rule ([CatalogKeys.RESOURCE]). */
private fun validateKey(
    key: String,
    path: String,
    findings: MutableList<CatalogValidationFinding>,
    what: String = "key",
) {
    if (!CatalogKeys.isValid(key)) {
        findings.error(
            CatalogValidationCodes.RESOURCE_KEY_INVALID,
            path,
            "$what must be ${CatalogKeys.MIN_LENGTH} to ${CatalogKeys.MAX_LENGTH} characters matching ${CatalogKeys.PATTERN}",
        )
    }
}

private fun MutableList<CatalogValidationFinding>.error(
    code: String,
    path: String,
    message: String,
) {
    add(CatalogValidationFinding(code, ValidationSeverity.ERROR, path, message))
}

private fun List<CatalogValidationFinding>.sorted(): List<CatalogValidationFinding> = sortedWith(
    compareBy({ it.path }, { it.code }, { it.severity }, { it.message }),
)
