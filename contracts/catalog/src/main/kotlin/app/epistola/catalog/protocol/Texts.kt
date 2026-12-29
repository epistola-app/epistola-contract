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
 * fields. A person picks it, Epistola hands it out filled in as rich text, and from then on it is the
 * letter's own text.
 *
 * A text is written against a data type ([dataType]). Its [placeholders] are defined once: an
 * expression over that type, or a blank for the person to fill. The wording of each alternative
 * refers to them by id, as often as it needs. A text without expressions needs no data type and fits
 * every field.
 *
 * [alternatives] hold its wording per set of attributes, the language (`system.locale`) always
 * among them ([TextFields.pick]). A text is content like any other resource: fingerprinted and
 * released with its catalog, without a version of its own.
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
    /** The data type its expressions read; null for a text without expressions. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val dataType: TextDataType? = null,
    /** Its placeholders, each id once; every alternative refers to them. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val placeholders: List<TextPlaceholder> = emptyList(),
    /** The wording per set of attributes. */
    val alternatives: List<TextAlternative>,
) : CatalogResource {
    override val type: String get() = "text"

    companion object {
        /** A language tag: a primary language subtag, then subtags of letters and digits. */
        val LANGUAGE_PATTERN: Regex = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8})*$")
        const val LANGUAGE_MAX_LENGTH: Int = 35
        const val MAX_ALTERNATIVES: Int = 50
        const val MAX_PLACEHOLDERS: Int = 100
        const val MAX_ATTRIBUTES: Int = 20
        const val ATTRIBUTE_VALUE_MAX_LENGTH: Int = 100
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

/**
 * One placeholder of a text: [expression], JSONata over the text's data type, printed with [format];
 * or, without an expression, a blank that the person who writes the letter fills in. [label] is what
 * a person sees. [optional] says that an empty result is no missing value.
 */
data class TextPlaceholder(
    val id: String,
    val label: String,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val expression: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val format: Map<String, Any?>? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val optional: Boolean? = null,
) {
    @get:JsonIgnore
    val isBlank: Boolean get() = expression == null
}

/**
 * A text's wording for a set of [attributes], keyed as a variant's are (`system.locale`, or
 * `<alias>.<key>` for another catalog's attribute): [content] is a `text-content-v1` document.
 */
data class TextAlternative(
    val attributes: Map<String, String>,
    val content: Map<String, Any?>,
) {
    /** Its language, the value of `system.locale`. */
    @get:JsonIgnore
    val language: String? get() = attributes[TextFields.LOCALE]
}

/**
 * The rules of standard texts (suite ADR 0059) that a JSON Schema cannot say, in one place: a text's
 * placeholders and alternatives, the offer a data contract field makes (`x-epistola-texts`), and the
 * expressions the value of such a field may hold (`richtext-block-v2`).
 *
 * **A text's wording** is rich text whose `field` nodes name a placeholder of the text by id.
 *
 * **A field's offer** is a union of sources, each naming a catalog (omitted for its own),
 * explicit text keys and/or tags. Keys and tags are additive within that source; a source with
 * neither selector takes every eligible text. The own catalog is never included implicitly. The
 * offer also sets the most the field's value may hold of expressions ([ExpressionMode]).
 *
 * ```json
 * "explanation": {
 *   "$ref": "https://epistola.app/schemas/richtext-block-v2.json",
 *   "x-epistola-texts": { "sources": [{ "catalog": "shared", "tags": ["explanation"] }], "expressions": "texts" }
 * }
 * ```
 *
 * **In a letter's data** the field's value is rich text. In `richtext-block-v2` it may hold
 * `expression` nodes, evaluated when the document is generated, as far as the field's mode allows.
 */
object TextFields {
    /** The keyword of the texts a field offers. */
    const val TEXTS: String = "x-epistola-texts"

    /** Rich text with expressions: the type of a field whose texts keep their values current. */
    const val FIELD_SCHEMA: String = "https://epistola.app/schemas/richtext-block-v2.json"

    /** Plain rich text: a field of this type may offer texts, which arrive with their values as words. */
    const val PLAIN_FIELD_SCHEMA: String = "https://epistola.app/schemas/richtext-block-v1.json"

    /** The schema of a text's own content. Not a schema for data: a data contract cannot refer to it. */
    const val CONTENT_SCHEMA: String = "https://epistola.app/schemas/text-content-v1.json"

    /** The node of a placeholder in a text's content. */
    const val FIELD: String = "field"

    /** The node of an expression in rich text. */
    const val EXPRESSION: String = "expression"

    /** The node of a blank in rich text: a place a person still has to fill in, refused at generation. */
    const val BLANK: String = "blank"

    /** The attribute that holds an alternative's language. */
    const val LOCALE: String = "system.locale"

    /** A placeholder's id. */
    val ID_PATTERN: Regex = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    const val ID_MAX_LENGTH: Int = 50

    const val MAX_TAGS: Int = 50
    const val MAX_SOURCES: Int = 20
    const val MAX_TEXTS: Int = 500
    const val TAG_MAX_LENGTH: Int = 50

    /** The keywords whose value maps names to schemas. */
    private val NAME_MAPS = setOf("properties", "patternProperties", "\$defs", "definitions", "dependentSchemas")

    /** The scalar JSON types a placeholder can print. */
    private val SIMPLE_TYPES = setOf("string", "number", "integer", "boolean")

    /**
     * Which expressions a rich-text field's value may hold, from least to most: none, only those of
     * the texts the field offers, or any that can be read. The field's mode is the most a request
     * may ask for ([narrow]).
     */
    enum class ExpressionMode(val wire: String) {
        NONE("none"),
        TEXTS("texts"),
        ANY("any"),
        ;

        /** [requested], if this mode allows it; null when it asks for more. Null [requested] keeps this mode. */
        fun narrow(requested: ExpressionMode?): ExpressionMode? = when {
            requested == null -> this
            requested <= this -> requested
            else -> null
        }

        companion object {
            fun of(wire: String?): ExpressionMode? = entries.firstOrNull { it.wire == wire }
        }
    }

    /** One source: [catalog] is a declared alias, `*` for own plus declared catalogs, or null for own only. */
    data class Source(val catalog: String?, val tags: List<String>, val texts: List<String>) {
        fun takes(key: String, textTags: List<String>): Boolean = (tags.isEmpty() && texts.isEmpty()) || key in texts || textTags.any { it in tags }
    }

    /**
     * Union of sources; consumers deduplicate by resolved catalog and text identity. [expressions] is
     * the mode the offer names, null when it names none.
     */
    data class Offer(val sources: List<Source>, val expressions: ExpressionMode? = null) {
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
        /** Typed rich text that may hold expressions. */
        val isRichText: Boolean get() = fieldRef == FIELD_SCHEMA

        /** Typed rich text, with or without expressions: the types a field that offers texts may have. */
        val takesTexts: Boolean get() = fieldRef == FIELD_SCHEMA || fieldRef == PLAIN_FIELD_SCHEMA

        /**
         * The most this field's value may hold of expressions: none without an offer or in plain rich
         * text, else what the offer names, [ExpressionMode.TEXTS] when it names none.
         */
        val expressions: ExpressionMode get() = when {
            offer == null || !isRichText -> ExpressionMode.NONE
            else -> offer.expressions ?: ExpressionMode.TEXTS
        }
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

    /** What is wrong with alternative [index]; [ambiguous] when it is that another fits just as well. */
    data class AlternativeProblem(val index: Int, val message: String, val ambiguous: Boolean = false)

    /** A standard text a rich-text value says it used (`attrs.texts`): its key, and its catalog's alias when not the own. */
    data class UsedText(val text: String, val catalog: String?)

    /** Every field in [schema], a data contract as written, in document order. */
    fun inSchema(schema: Map<String, Any?>): List<Field> = buildList { walk(schema, emptyList(), "", this) }

    /** Every place in [schema] that carries [TEXTS], as JSON Pointers, at any depth and under any keyword. */
    fun offersIn(schema: Map<String, Any?>): List<String> {
        val found = mutableListOf<String>()

        // A map of names to schemas holds no keywords: a property named x-epistola-texts is no offer.
        fun visit(node: Any?, at: String, names: Boolean = false) {
            when (node) {
                is Map<*, *> -> {
                    if (!names && node.containsKey(TEXTS)) found += at
                    node.forEach { (key, value) ->
                        if (names || key != TEXTS) visit(value, "$at/${escape(key.toString())}", !names && key in NAME_MAPS)
                    }
                }
                is List<*> -> node.forEachIndexed { index, value -> visit(value, "$at/$index") }
            }
        }
        visit(schema, "")
        return found
    }

    /**
     * Where [schema] carries [TEXTS] at a place [inSchema] does not reach ([offersIn]): inside `allOf`,
     * `oneOf`, `$defs` or any keyword but `properties` and `items`. A consumer that reads the field
     * view would see such an offer, so it is refused rather than left unchecked.
     */
    fun offersOutsideFields(schema: Map<String, Any?>): List<String> {
        val reached = inSchema(schema).map { it.schemaPath }.toSet()
        return offersIn(schema).filterNot { it in reached }
    }

    /** The field at [dataPath] in [schema], if it is one ([inSchema]). */
    fun at(schema: Map<String, Any?>, dataPath: String): Field? = inSchema(schema).firstOrNull { it.dataPath == dataPath }

    /** The placeholder ids the `field` nodes of [content], a text's content, name, in order; null for a node without one. */
    fun placeholdersIn(content: Any?): List<String?> = mutableListOf<String?>().also { collect(content, FIELD, "id", it) }

    /** The expressions of the `expression` nodes in [value], a rich-text value, in order. */
    fun expressionsIn(value: Any?): List<String?> = mutableListOf<String?>().also { collect(value, EXPRESSION, "expression", it) }

    /** The labels of the `blank` nodes in [value], a rich-text value, in order: what a person has not filled in yet. */
    fun blanksIn(value: Any?): List<String?> = mutableListOf<String?>().also { collect(value, BLANK, "label", it) }

    /** The texts [value], a rich-text value, says it used (`attrs.texts`). */
    fun usedTextsIn(value: Any?): List<UsedText> {
        val texts = ((value as? Map<*, *>)?.get("attrs") as? Map<*, *>)?.get("texts") as? List<*> ?: return emptyList()
        return texts.mapNotNull { entry ->
            val used = entry as? Map<*, *> ?: return@mapNotNull null
            (used["text"] as? String)?.let { UsedText(it, used["catalog"] as? String) }
        }
    }

    /**
     * What is wrong with [text]'s placeholders that its schema cannot say: an id defined twice, one its
     * wording names but does not define, an expression that cannot be read, and an expression in a
     * text without a data type.
     */
    fun placeholderProblems(text: TextResource): List<String> {
        val problems = mutableListOf<String>()
        val ids = mutableSetOf<String>()
        text.placeholders.forEach { placeholder ->
            val id = placeholder.id
            if (!ids.add(id)) problems += "placeholder id '$id' is defined twice"
            val expression = placeholder.expression ?: return@forEach
            if (text.dataType == null) problems += "placeholder '$id' is an expression, but the text has no data type to read"
            readProblem(expression)?.let { problems += "placeholder '$id' has an unreadable expression: $it" }
        }
        text.alternatives.forEachIndexed { index, alternative ->
            placeholdersIn(alternative.content).filterNotNull().distinct().filterNot { it in ids }.forEach { id ->
                problems += "alternatives[$index] names placeholder '$id', which the text does not define"
            }
        }
        return problems
    }

    /** Why [expression] cannot be read as JSONata, or null when it can. */
    fun readProblem(expression: String): String? = try {
        jsonata(expression)
        null
    } catch (e: Exception) {
        e.message ?: "it is not JSONata"
    } catch (_: StackOverflowError) {
        "it is nested too deeply"
    }

    /**
     * Whether [alternative] fits a document with [attributes] and language [locale]: every attribute
     * it names has that value in the document, its language the document's language or a prefix of
     * it (`nl` fits `nl-NL`). Case does not count in a language.
     */
    fun fits(alternative: TextAlternative, locale: String, attributes: Map<String, String>): Boolean = alternative.attributes.all { (key, value) ->
        if (key == LOCALE) languageFits(value, locale) else attributes[key] == value
    }

    /**
     * The alternative of [alternatives] for a document with [attributes] and language [locale]: of
     * those that fit ([fits]), the one that names the most attributes, then the one with the longer
     * language. None when none fits: there is no fallback to another language. Two that could tie
     * are refused when the text is saved ([alternativeProblems]).
     */
    fun pick(alternatives: List<TextAlternative>, locale: String, attributes: Map<String, String>): TextAlternative? = alternatives
        .filter { fits(it, locale, attributes) }
        .maxWithOrNull(compareBy<TextAlternative> { it.attributes.size }.thenBy { it.language.orEmpty().length })

    /**
     * What is wrong with [alternatives]: one without a language or with a malformed one, an attribute
     * key that is no attribute key, and two that one document could get both of with nothing to
     * choose between them: the same language, as many attributes, and no attribute they name with
     * different values.
     */
    fun alternativeProblems(alternatives: List<TextAlternative>): List<AlternativeProblem> {
        val problems = mutableListOf<AlternativeProblem>()
        alternatives.forEachIndexed { index, alternative ->
            val language = alternative.language
            if (language == null) {
                problems += AlternativeProblem(index, "an alternative names its language as $LOCALE")
            } else if (language.length > TextResource.LANGUAGE_MAX_LENGTH || !TextResource.LANGUAGE_PATTERN.matches(language)) {
                problems += AlternativeProblem(index, "$LOCALE must be a BCP 47 tag such as 'nl' or 'nl-NL'")
            }
            if (alternative.attributes.size > TextResource.MAX_ATTRIBUTES) problems += AlternativeProblem(index, "an alternative names at most ${TextResource.MAX_ATTRIBUTES} attributes")
            alternative.attributes.forEach { (key, value) ->
                if (!CatalogKeys.isValidAttributeKey(key)) problems += AlternativeProblem(index, "'$key' is not an attribute key, or <alias>.<key> for another catalog's attribute")
                if (value.isBlank() || value.length > TextResource.ATTRIBUTE_VALUE_MAX_LENGTH) problems += AlternativeProblem(index, "attribute '$key' has a value of 1 to ${TextResource.ATTRIBUTE_VALUE_MAX_LENGTH} characters")
            }
            alternatives.subList(0, index).forEachIndexed { earlier, other ->
                if (couldTie(other, alternative)) problems += AlternativeProblem(index, "alternatives[$earlier] fits the same documents as well as this one", ambiguous = true)
            }
        }
        return problems
    }

    private fun couldTie(a: TextAlternative, b: TextAlternative): Boolean {
        val la = a.language ?: return false
        val lb = b.language ?: return false
        if (!la.equals(lb, ignoreCase = true) || a.attributes.size != b.attributes.size) return false
        return a.attributes.none { (key, value) -> key != LOCALE && b.attributes[key]?.let { it != value } == true }
    }

    private fun languageFits(language: String, locale: String): Boolean = locale.equals(language, ignoreCase = true) || locale.lowercase().startsWith(language.lowercase() + "-")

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
                (raw.keys.map { it.toString() } - setOf("sources", "expressions")).sorted().forEach { problems += "$TEXTS has no member '$it'" }
                val mode = if (raw.containsKey("expressions")) ExpressionMode.of(raw["expressions"] as? String) else null
                if (raw.containsKey("expressions") && mode == null) problems += "$TEXTS.expressions is none, texts or any"
                if (mode != null && mode != ExpressionMode.NONE && ref == PLAIN_FIELD_SCHEMA) {
                    problems += "a $PLAIN_FIELD_SCHEMA field holds no expressions; type it $FIELD_SCHEMA for '${mode.wire}'"
                }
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
                    if (problems.isEmpty()) offer = Offer(sources, mode)
                }
            }
        }
        if (ref != FIELD_SCHEMA && ref != PLAIN_FIELD_SCHEMA && node.containsKey(TEXTS)) {
            problems += "a field that offers texts is typed $FIELD_SCHEMA or $PLAIN_FIELD_SCHEMA"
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

    /** The [attribute] of every node of [type] in [node], at any depth, in order. */
    private fun collect(node: Any?, type: String, attribute: String, into: MutableList<String?>) {
        when (node) {
            is Map<*, *> -> {
                if (node["type"] == type) into += (node["attrs"] as? Map<*, *>)?.get(attribute) as? String
                collect(node["content"], type, attribute, into)
            }
            is List<*> -> node.forEach { collect(it, type, attribute, into) }
        }
    }

    private fun escape(name: String): String = name.replace("~", "~0").replace("/", "~1")
}
