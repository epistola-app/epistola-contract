// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.protocol

import app.epistola.catalog.schema.SchemaReference
import app.epistola.catalog.schema.SchemaReferences
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * A standard text (wire v9, suite standard texts): rich text that a template offers for one of its
 * rich-text fields, which a client retrieves, lets a person edit, and sends back as that field's data.
 *
 * A text is written against a data type ([dataType]): its placeholders are paths into that type
 * ([TextFields]). A template offers it for a field when its data contract has a field of that data
 * type, and picking it puts that field's path before each placeholder's. A text without placeholders
 * needs no data type and fits every field.
 *
 * [alternatives] hold its wording per language; the letter's language picks one. A text is content
 * like any other resource: fingerprinted and released with its catalog, without a version of its own.
 */
data class TextResource(
    override val key: String,
    override val name: String,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val description: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    override val tags: List<String> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    override val metadata: Map<String, Map<String, Any?>>? = null,
    /** The data type the placeholders' paths are into; null for a text without placeholders. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val dataType: TextDataType? = null,
    /** The wording per language, each language once. */
    val alternatives: List<TextAlternative>,
) : CatalogResource {
    override val type: String get() = "text"

    companion object {
        /** A language tag: a primary language subtag, then subtags of letters and digits. */
        val LANGUAGE_PATTERN: Regex = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8})*$")
        const val LANGUAGE_MAX_LENGTH: Int = 35
        const val MAX_ALTERNATIVES: Int = 50
    }
}

/**
 * The data type a text is written against, as a schema names one: `{ "$ref": "epistola:dataType/case" }`,
 * or `epistola:dataType/{alias}/{key}` for a data type of a catalog the text's catalog declares.
 */
data class TextDataType(
    @param:JsonProperty("\$ref")
    @get:JsonProperty("\$ref")
    val ref: String,
) {
    /** The reference parsed; anything but a [SchemaReference.DataType] is not a text's data type. */
    @get:JsonIgnore
    val reference: SchemaReference get() = SchemaReferences.parse(ref)
}

/** A text's wording in one [language] (a BCP 47 tag): [content] is a `richtext-block-v2` document. */
data class TextAlternative(
    val language: String,
    val content: Map<String, Any?>,
)

/**
 * The rules of placeholders in rich text with fields (`richtext-block-v2`, suite standard texts), and
 * of the offer a data contract field makes (`x-epistola-texts`).
 *
 * A placeholder is a `field` node. With a `path` it names a value of the data; without one it is a
 * blank, which a person replaces with words, and has a `label`. An optional `format` is a pattern.
 *
 * ```json
 * "explanation": {
 *   "$ref": "https://epistola.app/schemas/richtext-block-v2.json",
 *   "x-epistola-texts": { "tags": ["explanation"], "texts": ["closing-remark"] }
 * }
 * ```
 *
 * A field offers a text named in `texts`, or carrying one of `tags`, of the template's own catalog.
 */
object TextFields {
    /** The keyword of the texts a field offers. */
    const val TEXTS: String = "x-epistola-texts"

    /** The built-in schema of rich text with fields. */
    const val FIELD_SCHEMA: String = "https://epistola.app/schemas/richtext-block-v2.json"

    /** A placeholder's path, as the `field` node of [FIELD_SCHEMA] spells it: names, dots, and `[]`. */
    val PATH_PATTERN: Regex = Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*|\\[])*$")
    const val MAX_TAGS: Int = 50
    const val MAX_TEXTS: Int = 100
    const val TAG_MAX_LENGTH: Int = 50

    /** The scalar JSON types a placeholder can print. */
    private val SIMPLE_TYPES = setOf("string", "number", "integer", "boolean")

    /** What a field offers: texts carrying one of [tags], and the texts named in [texts]. */
    data class Offer(val tags: List<String>, val texts: List<String>)

    /**
     * A field typed [FIELD_SCHEMA], or one that carries [TEXTS]: where it is in the data ([dataPath],
     * names separated by dots, `[]` for a list's items), where it is written in the schema
     * ([schemaPath], a JSON Pointer), what it is typed with, and what it offers. [problems] says what
     * is malformed; what is malformed is left out of [offer].
     */
    data class Field(
        val dataPath: String,
        val schemaPath: String,
        val fieldRef: String?,
        val offer: Offer,
        val problems: List<String>,
    ) {
        val isRichTextWithFields: Boolean get() = fieldRef == FIELD_SCHEMA
    }

    /** One placeholder of rich text with fields: a [path], or a blank with a [label]. */
    data class Placeholder(val path: String?, val label: String?, val format: String?) {
        val isBlank: Boolean get() = path == null
    }

    /**
     * A field of a data contract or data type that holds one scalar value: where it is ([path], `[]`
     * for a list's items), its `title`, its JSON type and `format`, and whether its object requires it.
     */
    data class SimpleField(
        val path: String,
        val title: String?,
        val type: String?,
        val format: String?,
        val required: Boolean,
    ) {
        /** What a person sees: the title, else the property's name. */
        val label: String get() = title ?: path.substringAfterLast('.').substringBefore('[')
    }

    /** Every field in [schema], a data contract as written, in document order. */
    fun inSchema(schema: Map<String, Any?>): List<Field> = buildList { walk(schema, emptyList(), "", this) }

    /** The field at [dataPath] in [schema], if it is one ([inSchema]). */
    fun at(schema: Map<String, Any?>, dataPath: String): Field? = inSchema(schema).firstOrNull { it.dataPath == dataPath }

    /** Every placeholder in [content], a rich-text document, in order. */
    fun placeholdersIn(content: Any?): List<Placeholder> = mutableListOf<Placeholder>().also { collect(content, it) }

    /** The paths the placeholders of [content] use, each once, in order. */
    fun pathsIn(content: Any?): List<String> = placeholdersIn(content).mapNotNull { it.path }.distinct()

    /**
     * The simple fields of [fieldView], a schema's field view (contract ADR 0009 part 3b), in document
     * order: each property holding one scalar value, at any depth of objects, and through a list's
     * items when [throughLists]. A property may allow null beside its type.
     */
    fun simpleFields(fieldView: Map<String, Any?>, throughLists: Boolean = true): List<SimpleField> = buildList {
        simple(fieldView, "", false, throughLists, this)
    }

    /**
     * Whether a placeholder in the rich-text field at [fieldPath] (`decisions[].note`) can use the
     * value at [path]: one outside any list, or one in the same list item as the field, at every list
     * the path passes.
     */
    fun reaches(fieldPath: String, path: String): Boolean {
        var index = path.indexOf("[]")
        while (index >= 0) {
            if (!fieldPath.startsWith(path.substring(0, index + 2))) return false
            index = path.indexOf("[]", index + 2)
        }
        return true
    }

    /**
     * The values at [dataPath] in [data], one per list item where the path passes a list (`[]`), each
     * with the concrete path it was found at (`decisions[1].explanation`). A value the data leaves out
     * is not listed.
     */
    fun valuesAt(data: Any?, dataPath: String): List<Pair<String, Any?>> {
        val steps = parse(dataPath)
        val found = mutableListOf<Pair<String, Any?>>()

        fun visit(node: Any?, index: Int, at: String) {
            if (index == steps.size) {
                found += at to node
                return
            }
            when (val step = steps[index]) {
                "[]" -> (node as? List<*>)?.forEachIndexed { i, item -> visit(item, index + 1, "$at[$i]") }
                else -> (node as? Map<*, *>)?.takeIf { it.containsKey(step) }?.let {
                    visit(it[step], index + 1, if (at.isEmpty()) step else "$at.$step")
                }
            }
        }
        visit(data, 0, "")
        return found
    }

    /** [dataPath] in steps: a name, or `[]` for a list's items. */
    fun parse(dataPath: String): List<String> = buildList {
        dataPath.split('.').forEach { part ->
            val name = part.substringBefore('[')
            if (name.isNotEmpty()) add(name)
            repeat(part.count { it == '[' }) { add("[]") }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun walk(
        node: Map<String, Any?>,
        path: List<String>,
        schemaPath: String,
        out: MutableList<Field>,
    ) {
        val ref = node["\$ref"] as? String
        if (ref == FIELD_SCHEMA || node.containsKey(TEXTS)) {
            out += field(node, render(path), schemaPath, ref)
        }
        (node["properties"] as? Map<String, Any?>)?.forEach { (name, sub) ->
            (sub as? Map<String, Any?>)?.let { walk(it, path + name, "$schemaPath/properties/${escape(name)}", out) }
        }
        (node["items"] as? Map<String, Any?>)?.let { walk(it, path + "[]", "$schemaPath/items", out) }
    }

    private fun render(path: List<String>): String = buildString {
        path.forEach { step -> if (step == "[]" || isEmpty()) append(step) else append('.').append(step) }
    }

    private fun field(
        node: Map<String, Any?>,
        dataPath: String,
        schemaPath: String,
        ref: String?,
    ): Field {
        val problems = mutableListOf<String>()
        var tags = emptyList<String>()
        var texts = emptyList<String>()
        when (val raw = node[TEXTS]) {
            null -> Unit
            is Map<*, *> -> {
                (raw.keys.map { it.toString() } - setOf("tags", "texts")).sorted().forEach { problems += "$TEXTS has no member '$it'" }
                tags = strings(raw["tags"], "tags", MAX_TAGS, problems) { tag ->
                    if (tag.isBlank() || tag.length > TAG_MAX_LENGTH) "a tag is 1 to $TAG_MAX_LENGTH characters" else null
                }
                texts = strings(raw["texts"], "texts", MAX_TEXTS, problems) { key -> if (!CatalogKeys.isValid(key)) "'$key' is not a text key" else null }
            }
            else -> problems += "$TEXTS is an object with tags and texts"
        }
        if (ref != FIELD_SCHEMA && node.containsKey(TEXTS)) {
            problems += "a field that offers texts is typed $FIELD_SCHEMA"
        }
        return Field(dataPath, schemaPath, ref, Offer(tags, texts), problems)
    }

    /** [raw], a list of strings under [member], each once and each passing [check]; the rest is a problem. */
    private fun strings(
        raw: Any?,
        member: String,
        max: Int,
        problems: MutableList<String>,
        check: (String) -> String?,
    ): List<String> {
        if (raw == null) return emptyList()
        if (raw !is List<*>) {
            problems += "$TEXTS.$member is a list of strings"
            return emptyList()
        }
        if (raw.size > max) problems += "$TEXTS.$member lists at most $max"
        val out = mutableListOf<String>()
        raw.forEach { entry ->
            val problem = if (entry is String) check(entry) else "$TEXTS.$member lists strings"
            when {
                problem != null -> problems += problem
                entry in out -> problems += "'$entry' is listed twice in $TEXTS.$member"
                else -> out += entry as String
            }
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun simple(
        node: Map<String, Any?>,
        path: String,
        required: Boolean,
        throughLists: Boolean,
        out: MutableList<SimpleField>,
    ) {
        val types = when (val type = node["type"]) {
            is String -> listOf(type)
            is List<*> -> type.filterIsInstance<String>()
            else -> emptyList()
        }
        val own = types - "null"
        if (path.isNotEmpty() && own.size == 1 && own.single() in SIMPLE_TYPES && node["\$ref"] == null) {
            out += SimpleField(path, node["title"] as? String, own.single(), node["format"] as? String, required)
            return
        }
        val requiredNames = (node["required"] as? List<*>).orEmpty().filterIsInstance<String>().toSet()
        (node["properties"] as? Map<String, Any?>)?.forEach { (name, sub) ->
            (sub as? Map<String, Any?>)?.let { simple(it, if (path.isEmpty()) name else "$path.$name", name in requiredNames, throughLists, out) }
        }
        if (throughLists) (node["items"] as? Map<String, Any?>)?.let { simple(it, "$path[]", false, throughLists, out) }
    }

    private fun collect(node: Any?, into: MutableList<Placeholder>) {
        when (node) {
            is Map<*, *> -> {
                if (node["type"] == "field") {
                    val attrs = node["attrs"] as? Map<*, *>
                    into += Placeholder(attrs?.get("path") as? String, attrs?.get("label") as? String, attrs?.get("format") as? String)
                }
                collect(node["content"], into)
            }
            is List<*> -> node.forEach { collect(it, into) }
        }
    }

    private fun escape(name: String): String = name.replace("~", "~0").replace("/", "~1")
}
