// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.protocol

import app.epistola.catalog.schema.ExampleReferences
import app.epistola.catalog.schema.LocatedExampleReference
import app.epistola.catalog.schema.SchemaReference
import app.epistola.catalog.schema.SchemaReferences
import app.epistola.template.model.TemplateDocument
import app.epistola.template.model.ThemeRefOverride

/**
 * Every place a catalog's content names another catalog, by the alias its dependency list declares
 * ([CatalogAliases], contract ADR 0003), listed once for the validator and the migration.
 *
 * | Where | Names |
 * | --- | --- |
 * | a template | `themeCatalogKey` (with `themeKey`) |
 * | a template document's theme reference | `themeRef.catalogKey` (with `themeKey`) |
 * | a theme (wire v9) | `inheritsFrom[].catalogKey` (with `key`) |
 * | a stencil node's props | `catalogKey` (with `stencilKey`) |
 * | an image node's props | `catalogKey` (with `imageKey`) |
 * | a `fontFamily` font reference in theme, preset, document or node styles | `catalogKey` (with `key`) |
 * | an attribute's code-list binding | `catalogKey` (with `key`) |
 * | a variant's attribute key | `<alias>.<key>` (`system.locale`) |
 * | a template's quality binding | `quality.profiles[].catalogKey`, `quality.overrides[].profile.catalogKey` (with `key`) |
 * | a data contract, parameter schema or data type schema (wire v9) | a `$ref` `epistola:dataType/{alias}/{key}` |
 * | a template's or data type's data example (wire v9) | an `$epistolaExample` `epistola:dataType/{alias}/{key}#{exampleKey}` |
 * | a template's data contract field that offers texts (wire v9) | `x-epistola-texts.sources[].catalog` and `texts[]` |
 * | a text's alternative (wire v9) | the attribute key `<alias>.<key>` |
 * | a text's role (wire v9) | `roles.{name}.type` `epistola:dataType/{alias}/{key}` |
 *
 * The manifest's own references (`catalog.defaultTheme`, `catalog.quality`, the `dependencies` index) are checked where
 * the manifest is. A reference to the catalog itself names no alias; one that names the catalog's own
 * key names an alias the catalog does not declare.
 */
internal object CatalogReferences {
    /**
     * One reference into a catalog named by alias.
     *
     * @property type the resource type referred to (`theme`, `stencil`, `image`, `font`, `codeList`,
     *   `attribute`, `qualityProfile`).
     * @property key the resource's key in that catalog, or null when the content names none.
     * @property alias the alias the reference names.
     * @property path where the alias is named.
     */
    data class Reference(
        val type: String,
        val key: String?,
        val alias: String,
        val path: String,
    )

    /** The references [resource] makes by alias, its payload at [path] (`resources/theme/house.json.resource`). */
    fun inResource(
        resource: CatalogResource,
        path: String,
    ): List<Reference> {
        val references = mutableListOf<Reference>()
        when (resource) {
            is TemplateResource -> {
                resource.themeCatalogKey?.let { references += Reference("theme", resource.themeKey, it, "$path.themeCatalogKey") }
                inDocument(resource.templateModel, "$path.templateModel", references)
                resource.variants.forEachIndexed { index, variant ->
                    variant.templateModel?.let { inDocument(it, "$path.variants[$index].templateModel", references) }
                    variant.attributes?.keys?.let { inAttributeKeys(it, "$path.variants[$index].attributes", references) }
                }
                resource.quality?.let { inQualityBinding(it, "$path.quality", references) }
                resource.dataModel?.let { inSchema(it, "$path.dataModel", references) }
                resource.dataExamples.orEmpty().forEachIndexed { index, example -> inExample(example.data, "$path.dataExamples[$index].data", references) }
                resource.dataModel?.let { inTextFields(it, path, references) }
            }
            is StencilResource -> {
                inDocument(resource.content, "$path.content", references)
                resource.parameterSchema?.let { inSchema(it, "$path.parameterSchema", references) }
            }
            is DataTypeResource -> {
                inSchema(resource.schema, "$path.schema", references)
                resource.dataExamples.orEmpty().forEachIndexed { index, example -> inExample(example.data, "$path.dataExamples[$index].data", references) }
            }
            is ThemeResource -> {
                resource.inheritsFrom.orEmpty().forEachIndexed { index, base ->
                    base.catalogKey?.let { references += Reference("theme", base.key, it, "$path.inheritsFrom[$index].catalogKey") }
                }
                inStyles(resource.documentStyles, "$path.documentStyles", references)
                resource.blockStylePresets.orEmpty().toSortedMap().forEach { (name, preset) ->
                    inStyles(preset.styles, "$path.blockStylePresets.$name.styles", references)
                }
            }
            is AttributeResource -> resource.codeListBinding?.let { binding ->
                binding.catalogKey?.let { references += Reference("codeList", binding.key, it, "$path.codeListBinding.catalogKey") }
            }
            is TextResource -> {
                resource.roles.forEach { (name, role) -> inSchema(mapOf("\$ref" to role.type.ref), "$path.roles.$name.type", references) }
                resource.alternatives.forEachIndexed { index, alternative -> inAttributeKeys(alternative.attributes.keys, "$path.alternatives[$index].attributes", references) }
            }
            is CodeListResource, is ImageResource, is FontResource, is QualityProfileResource -> Unit
        }
        return references
    }

    /**
     * The catalogs the fields of [dataModel] take standard texts from, and the texts of other catalogs
     * they list by key (wire v9, suite standard texts). What a rich-text value says it used
     * (`attrs.texts`) is for counting only and names no reference.
     */
    fun inTextFields(
        dataModel: Map<String, Any?>,
        path: String,
        references: MutableList<Reference>,
    ) {
        TextFields.inSchema(dataModel).forEach { field ->
            field.offer?.sources?.forEachIndexed { index, source ->
                source.catalog?.takeUnless { it == "*" }?.let { alias ->
                    val at = "$path.dataModel#${field.schemaPath}/${TextFields.TEXTS}/sources/$index"
                    references += Reference("text", null, alias, "$at/catalog")
                    source.texts.forEachIndexed { keyIndex, key -> references += Reference("text", key, alias, "$at/texts/$keyIndex") }
                }
            }
        }
    }

    /** The attributes of other catalogs [keys] name (`<alias>.<key>`), as a variant's or a text alternative's attributes at [path]. */
    private fun inAttributeKeys(
        keys: Collection<String>,
        path: String,
        references: MutableList<Reference>,
    ) {
        keys.sorted().forEach { attribute ->
            val separator = attribute.indexOf(CatalogKeys.ATTRIBUTE_QUALIFIER_SEPARATOR)
            if (separator > 0) {
                references += Reference("attribute", attribute.substring(separator + 1), attribute.substring(0, separator), "$path.$attribute")
            }
        }
    }

    /** The data types [schema] includes from other catalogs (wire v9, contract ADR 0009). */
    fun inSchema(
        schema: Map<String, Any?>,
        path: String,
        references: MutableList<Reference>,
    ) {
        SchemaReferences.find(schema).forEach { located ->
            val reference = located.reference as? SchemaReference.DataType ?: return@forEach
            reference.alias?.let { references += Reference("dataType", reference.key, it, "$path#${located.pointer}") }
        }
    }

    /** The data types whose examples [data] refers to in other catalogs (wire v9, contract ADR 0009 part 1a). */
    fun inExample(
        data: Any?,
        path: String,
        references: MutableList<Reference>,
    ) {
        ExampleReferences.find(data).forEach { located ->
            val reference = (located as? LocatedExampleReference.Valid)?.reference ?: return@forEach
            reference.alias?.let { references += Reference("dataType", reference.key, it, "$path#${located.pointer}") }
        }
    }

    /** The profiles a quality binding names in other catalogs, the overrides' included. */
    fun inQualityBinding(
        binding: QualityBinding,
        path: String,
        references: MutableList<Reference>,
    ) {
        binding.profiles.forEachIndexed { index, profile ->
            profile.catalogKey?.let { references += Reference("qualityProfile", profile.key, it, "$path.profiles[$index].catalogKey") }
        }
        binding.overrides.forEachIndexed { index, override ->
            override.profile.catalogKey?.let { references += Reference("qualityProfile", override.profile.key, it, "$path.overrides[$index].profile.catalogKey") }
        }
    }

    private fun inDocument(
        document: TemplateDocument,
        path: String,
        references: MutableList<Reference>,
    ) {
        (document.themeRef as? ThemeRefOverride)?.let { theme ->
            theme.catalogKey?.let { references += Reference("theme", theme.themeKey, it, "$path.themeRef.catalogKey") }
        }
        inStyles(document.documentStylesOverride, "$path.documentStylesOverride", references)
        document.nodes.toSortedMap().forEach { (id, node) ->
            inStyles(node.styles, "$path.nodes.$id.styles", references)
            val props = node.props ?: return@forEach
            val alias = props["catalogKey"] as? String ?: return@forEach
            when (node.type) {
                "stencil" -> references += Reference("stencil", props["stencilKey"] as? String, alias, "$path.nodes.$id.props.catalogKey")
                "image" -> references += Reference("image", props["imageKey"] as? String, alias, "$path.nodes.$id.props.catalogKey")
            }
        }
    }

    private fun inStyles(
        styles: Map<String, Any?>?,
        path: String,
        references: MutableList<Reference>,
    ) {
        val font = styles?.get("fontFamily") as? Map<*, *> ?: return
        val alias = font["catalogKey"] as? String ?: return
        references += Reference("font", font["key"] as? String, alias, "$path.fontFamily.catalogKey")
    }
}
