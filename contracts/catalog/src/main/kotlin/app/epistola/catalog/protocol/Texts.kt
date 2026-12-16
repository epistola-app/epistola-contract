// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.protocol

import app.epistola.catalog.schema.SchemaReference
import app.epistola.catalog.schema.SchemaReferences
import com.dashjoin.jsonata.Jsonata.jsonata
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * A standard text (wire v9, suite ADR 0059): wording that a template offers for one of its rich-text
 * fields. A letter's data names it by its key, and the consumer fills it in from that data.
 *
 * A text is written against a data type ([dataType]): a placeholder is an expression over that type, or a blank ([TextFields]). A template offers it for a field when its
 * data contract has a field of that data type. A text without values and expressions needs no data
 * type and fits every field.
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
    /** The data type its values and expressions are read from; null for a text that has neither. */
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

/** A text's wording in one [language] (a BCP 47 tag): [content] is a `text-content-v1` document. */
data class TextAlternative(
    val language: String,
    val content: Map<String, Any?>,
)

/**
 * The rules of standard texts (suite ADR 0059) that a JSON Schema cannot say, in one place: the
 * placeholders of a text's own content (`text-content-v1`), the offer a data contract field makes
 * (`x-epistola-texts`), and what the value of such a field holds (`richtext-block-v2`).
 *
 * **In authored content** every `field` has an id and label. An expression reads the data-type
 * subject with explicit optionality and formatting; without an expression it is a blank.
 *
 * **A field's offer** is a union of sources, each naming a catalog (omitted for its own),
 * explicit text keys and/or tags. Keys and tags are additive within that source; a source with
 * neither selector takes every eligible text. The own catalog is never included implicitly.
 *
 * ```json
 * "explanation": {
 *   "$ref": "https://epistola.app/schemas/richtext-block-v2.json",
 *   "x-epistola-texts": { "sources": [{ "catalog": "shared", "tags": ["explanation"] }] }
 * }
 * ```
 *
 * **In a letter's data** a `standardText` block names a text by its key. Without content it is the
 * text as it is; with content it is a person's version, in which a `field` node marks a placeholder
 * of that text by its `id`. Data never holds a path or an expression.
 */
object TextFields {
    /** The keyword of the texts a field offers. */
    const val TEXTS: String = "x-epistola-texts"

    /** The built-in schema of rich text that may name standard texts: what a field that offers texts is typed with. */
    const val FIELD_SCHEMA: String = "https://epistola.app/schemas/richtext-block-v2.json"

    /** The schema of a text's own content. Not a schema for data: a data contract cannot refer to it. */
    const val CONTENT_SCHEMA: String = "https://epistola.app/schemas/text-content-v1.json"

    /** The node that names a standard text in a letter's data. */
    const val STANDARD_TEXT: String = "standardText"

    /** The node of a placeholder in a text's content, and of a mark for one in a letter's data. */
    const val FIELD: String = "field"

    /** A placeholder's id. */
    val ID_PATTERN: Regex = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    const val ID_MAX_LENGTH: Int = 50

    const val MAX_TAGS: Int = 50
    const val MAX_SOURCES: Int = 20
    const val MAX_TEXTS: Int = 500
    const val TAG_MAX_LENGTH: Int = 50

    /** The scalar JSON types a placeholder can print. */
    private val SIMPLE_TYPES = setOf("string", "number", "integer", "boolean")

    /** One source: [catalog] is a declared alias, `*` for own plus declared catalogs, or null for own only. */
    data class Source(val catalog: String?, val tags: List<String>, val texts: List<String>) {
        fun takes(key: String, textTags: List<String>): Boolean = (tags.isEmpty() && texts.isEmpty()) || key in texts || textTags.any { it in tags }
    }

    /** Union of sources; consumers deduplicate by resolved catalog and text identity. */
    data class Offer(val sources: List<Source>) {
        fun takes(catalog: String?, key: String, tags: List<String>): Boolean = sources.any { (it.catalog == "*" || it.catalog == catalog) && it.takes(key, tags) }

        fun includes(catalog: String?): Boolean = sources.any { it.catalog == "*" || it.catalog == catalog }

        /** Whether this policy accepts every identity the previous policy selected, without catalog reads. */
        fun covers(previous: Offer): Boolean = previous.sources.all { old ->
            val covering = sources.filter { it.catalog == "*" || it.catalog == old.catalog }
            val unrestricted = covering.any { it.texts.isEmpty() && it.tags.isEmpty() }
            if (old.texts.isEmpty() && old.tags.isEmpty()) {
                unrestricted
            } else {
                unrestricted || (old.texts.all { key -> covering.any { key in it.texts } } && old.tags.all { tag -> covering.any { tag in it.tags } })
            }
        }
    }

    /**
     * A field typed [FIELD_SCHEMA], or one that carries [TEXTS]: where it is in the data ([dataPath],
     * names separated by dots, `[]` for a list's items), where it is written in the schema
     * ([schemaPath], a JSON Pointer), what it is typed with, and what it offers; [offer] is null for a
     * field that offers no texts. [problems] says what is malformed; what is malformed is left out of
     * [offer].
     */
    data class Field(
        val dataPath: String,
        val schemaPath: String,
        val fieldRef: String?,
        val offer: Offer?,
        val problems: List<String>,
    ) {
        val isRichText: Boolean get() = fieldRef == FIELD_SCHEMA
    }

    /** What a placeholder of a text is. */
    enum class PlaceholderKind { EXPRESSION, BLANK }

    /**
     * An expression or a labelled blank. Formatting and optionality are explicit author settings;
     * the data type only supplies the expression's subject. Letter data refers to [id] alone.
     */
    data class Placeholder(
        val id: String?,
        val expression: String?,
        val label: String?,
        val format: Map<String, Any?>?,
        val optional: Boolean,
    ) {
        val kind: PlaceholderKind
            get() = when {
                expression != null -> PlaceholderKind.EXPRESSION
                else -> PlaceholderKind.BLANK
            }
    }

    /**
     * A `standardText` block in a letter's data: the [text] it names by key, in the catalog [catalog]
     * names by alias (null for the template's own), read from the field [about] names when the
     * contract has more than one of the text's data type, and the person's version as [content]
     * (null for the text as it is). [index] is its place among the document's blocks.
     */
    data class StandardText(
        val index: Int,
        val text: String?,
        val catalog: String?,
        val about: String?,
        val content: List<Any?>?,
    ) {
        val edited: Boolean get() = content != null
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

        /** Whether the value is a date or a date and time. */
        val isDate: Boolean get() = type == "string" && (format == "date" || format == "date-time")
    }

    /** Every field in [schema], a data contract as written, in document order. */
    fun inSchema(schema: Map<String, Any?>): List<Field> = buildList { walk(schema, emptyList(), "", this) }

    /** The field at [dataPath] in [schema], if it is one ([inSchema]). */
    fun at(schema: Map<String, Any?>, dataPath: String): Field? = inSchema(schema).firstOrNull { it.dataPath == dataPath }

    /** Every placeholder in [content], a text's content, in order. */
    fun placeholdersIn(content: Any?): List<Placeholder> = mutableListOf<Placeholder>().also { collect(content, it) }

    /**
     * What is wrong with the placeholders of [content], a text's content, that its schema cannot say:
     * an id used twice and an expression in a text without a data type. The content schema checks
     * labels, formatting and the absence of the former path representation.
     */
    fun placeholderProblems(content: Any?, hasDataType: Boolean): List<String> {
        val problems = mutableListOf<String>()
        val ids = mutableSetOf<String>()
        placeholdersIn(content).forEach { placeholder ->
            val id = placeholder.id ?: return@forEach
            if (!ids.add(id)) problems += "placeholder id '$id' is used twice"
            if (placeholder.kind == PlaceholderKind.EXPRESSION && !hasDataType) problems += "placeholder '$id' is an expression, but the text has no data type to read"
            placeholder.expression?.let { expression ->
                try {
                    jsonata(expression)
                } catch (e: Exception) {
                    problems += "placeholder '$id' has an unreadable expression: ${e.message}"
                } catch (_: StackOverflowError) {
                    problems += "placeholder '$id' expression is nested too deeply"
                }
            }
        }
        return problems
    }

    /**
     * The `standardText` blocks of [value], a rich-text document, in order. A block is only ever
     * directly in the document.
     */
    fun standardTextsIn(value: Any?): List<StandardText> {
        val blocks = (value as? Map<*, *>)?.takeIf { it["type"] == "doc" }?.get("content") as? List<*> ?: return emptyList()
        return blocks.mapIndexedNotNull { index, block ->
            val node = (block as? Map<*, *>)?.takeIf { it["type"] == STANDARD_TEXT } ?: return@mapIndexedNotNull null
            val attrs = node["attrs"] as? Map<*, *>
            StandardText(index, attrs?.get("text") as? String, attrs?.get("catalog") as? String, attrs?.get("about") as? String, node["content"] as? List<*>)
        }
    }

    /** The ids the marks in [nodes] name, in order: the `field` nodes at any depth. A mark without an id is null. */
    fun marksIn(nodes: Any?): List<String?> = mutableListOf<Placeholder>().also { collect(nodes, it) }.map { it.id }

    /**
     * What is wrong with [value], the value of a rich-text field in a letter's data, that its schema
     * cannot say: a mark outside a standard text, which no text can fill.
     */
    fun dataProblems(value: Any?): List<String> {
        val blocks = (value as? Map<*, *>)?.takeIf { it["type"] == "doc" }?.get("content") as? List<*> ?: return emptyList()
        val loose = blocks.filterNot { (it as? Map<*, *>)?.get("type") == STANDARD_TEXT }.sumOf { marksIn(it).size }
        return if (loose == 0) emptyList() else listOf("a mark for a placeholder is only allowed inside a standard text")
    }

    /**
     * The simple fields of [fieldView], a schema's field view (contract ADR 0009 part 3b), in document
     * order: each property holding one scalar value, at any depth of objects, and through a list's
     * items when [throughLists]. A property may allow null beside its type.
     */
    fun simpleFields(fieldView: Map<String, Any?>, throughLists: Boolean = true): List<SimpleField> = buildList {
        simple(fieldView, "", false, throughLists, this)
    }

    /**
     * Whether a text in the rich-text field at [fieldPath] (`decisions[].note`) can read what is at
     * [path]: something outside any list, or in the same list item as the field, at every list the
     * path passes.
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
        var offer: Offer? = null
        if (node.containsKey(TEXTS)) {
            val raw = node[TEXTS] as? Map<*, *>
            if (raw == null) {
                problems += "$TEXTS is an object with sources"
            } else {
                (raw.keys.map { it.toString() } - setOf("sources")).sorted().forEach { problems += "$TEXTS has no member '$it'" }
                val entries = raw["sources"] as? List<*>
                if (entries == null || entries.isEmpty() || entries.size > MAX_SOURCES) {
                    problems += "$TEXTS.sources lists 1 to $MAX_SOURCES sources"
                } else {
                    if (entries.distinct().size != entries.size) problems += "$TEXTS.sources lists each source once"
                    val sources = entries.mapIndexedNotNull { index, entry ->
                        val source = entry as? Map<*, *>
                        if (source == null) {
                            problems += "$TEXTS.sources[$index] is an object"
                            return@mapIndexedNotNull null
                        }
                        (source.keys.map { it.toString() } - setOf("catalog", "tags", "texts")).sorted().forEach { problems += "source $index has no member '$it'" }
                        val catalog = source["catalog"] as? String
                        if (source.containsKey("catalog") && (catalog == null || (catalog != "*" && !CatalogAliases.isValid(catalog)))) problems += "source $index catalog is a catalog alias or *"
                        val tags = strings(source, "tags", MAX_TAGS, problems) { tag ->
                            if (tag.isBlank() || tag.codePointCount(0, tag.length) > TAG_MAX_LENGTH) "a tag is 1 to $TAG_MAX_LENGTH nonblank characters" else null
                        }
                        val texts = strings(source, "texts", MAX_TEXTS, problems) { key ->
                            if (!CatalogKeys.isValid(key)) "'$key' is not a resource key" else null
                        }
                        Source(catalog, tags, texts)
                    }
                    if (problems.isEmpty()) offer = Offer(sources)
                }
            }
        }
        if (ref != FIELD_SCHEMA && node.containsKey(TEXTS)) {
            problems += "a field that offers texts is typed $FIELD_SCHEMA"
        }
        return Field(dataPath, schemaPath, ref, offer, problems)
    }

    /** A present selector under [member] is nonempty, unique and well formed; omission selects nothing itself. */
    private fun strings(
        source: Map<*, *>,
        member: String,
        max: Int,
        problems: MutableList<String>,
        check: (String) -> String?,
    ): List<String> {
        if (!source.containsKey(member)) return emptyList()
        val raw = source[member]
        if (raw !is List<*>) {
            problems += "$TEXTS.$member is a list of strings"
            return emptyList()
        }
        if (raw.isEmpty() || raw.size > max) problems += "$TEXTS.$member lists 1 to $max entries"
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
                if (node["type"] == FIELD) {
                    val attrs = node["attrs"] as? Map<*, *>
                    into += Placeholder(
                        id = attrs?.get("id") as? String,
                        expression = attrs?.get("expression") as? String,
                        label = attrs?.get("label") as? String,
                        format = (attrs?.get("format") as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value },
                        optional = attrs?.get("optional") == true,
                    )
                }
                collect(node["content"], into)
            }
            is List<*> -> node.forEach { collect(it, into) }
        }
    }

    private fun escape(name: String): String = name.replace("~", "~0").replace("/", "~1")
}
