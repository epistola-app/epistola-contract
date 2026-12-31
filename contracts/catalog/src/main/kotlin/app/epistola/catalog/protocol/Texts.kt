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
 * fields. A person picks it and Epistola hands it out as rich text, its values as `value` nodes that
 * name the text's placeholders; from then on it is the letter's own text.
 *
 * A text names the [roles] it is about, each an object of a data type, and defines its
 * [placeholders] once: an expression over one role, or a blank for the person to fill. The template
 * that offers the text binds each role to a place in its data (`x-epistola-texts` `roles`). The
 * wording of each alternative refers to the placeholders by id, as often as it needs. A text without
 * roles has only fixed words and blanks, and fits every field.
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
    /** What the text is about, by role name; empty for a text without roles. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val roles: Map<String, TextRole> = emptyMap(),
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
        const val MAX_ROLES: Int = 20
        const val MAX_ATTRIBUTES: Int = 20
        const val ATTRIBUTE_VALUE_MAX_LENGTH: Int = 100
    }
}

/**
 * One role of a text: what a person calls it ([label]) and the data type of the object its
 * placeholders read ([type]). The type describes what the text expects, for writing it and for
 * suggesting a binding; it does not decide whether a template offers the text.
 */
data class TextRole(
    val label: String,
    val type: TextDataType,
)

/**
 * The data type of a text's role, as a schema names one: `{ "$ref": "epistola:dataType/case" }`,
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
 * One placeholder of a text: [expression], JSONata over the object of [role], printed with [format];
 * or, without a role and an expression, a blank that the person who writes the letter fills in.
 * [label] is what a person sees. [optional] says that an empty result is no missing value.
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
    /** The role whose object [expression] reads; null for a blank. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val role: String? = null,
) {
    @get:JsonIgnore
    val isBlank: Boolean get() = expression == null && role == null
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
 * offer also binds the roles of its texts: a role name to a JSONata expression read from the object
 * that holds the field, so a field in a list item reads its own item.
 *
 * ```json
 * "explanation": {
 *   "$ref": "https://epistola.app/schemas/richtext-block-v2.json",
 *   "x-epistola-texts": {
 *     "sources": [{ "catalog": "shared", "tags": ["explanation"] }],
 *     "roles": { "case": "case", "applicant": "case.applicant" }
 *   }
 * }
 * ```
 *
 * **In a letter's data** the field's value is `richtext-block-v2`: rich text whose `value` nodes name
 * a placeholder of a text and whose `blank` nodes are left for a person. No expression travels in
 * the data: Epistola fills a value in from the text, the binding and the data when it generates.
 */
object TextFields {
    /** The keyword of the texts a field offers. */
    const val TEXTS: String = "x-epistola-texts"

    /** Rich text with the values and blanks of standard texts: the type of a field that offers texts. */
    const val FIELD_SCHEMA: String = "https://epistola.app/schemas/richtext-block-v2.json"

    /** The schema of a text's own content. Not a schema for data: a data contract cannot refer to it. */
    const val CONTENT_SCHEMA: String = "https://epistola.app/schemas/text-content-v1.json"

    /** The node of a placeholder in a text's content. */
    const val FIELD: String = "field"

    /** The node of a text's value in rich text: a placeholder of a text, filled in at generation. */
    const val VALUE: String = "value"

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
    const val MAX_BINDINGS: Int = 50
    const val BINDING_MAX_LENGTH: Int = 1000
    const val LABEL_MAX_LENGTH: Int = 200
    const val EXPRESSION_MAX_LENGTH: Int = 2000
    const val PATTERN_MAX_LENGTH: Int = 50

    /** How a placeholder's value may be printed (`format.type`). */
    val FORMAT_TYPES: Set<String> = setOf("date", "date-time", "number", "boolean", "uppercase", "lowercase", "capitalized")

    /** The formats that take a `pattern`. */
    val PATTERNED_FORMATS: Set<String> = setOf("date", "date-time", "number")

    /** The keywords whose value maps names to schemas. */
    private val NAME_MAPS = setOf("properties", "patternProperties", "\$defs", "definitions", "dependentSchemas")

    /** The scalar JSON types a placeholder can print. */
    private val SIMPLE_TYPES = setOf("string", "number", "integer", "boolean")

    /** One source: [catalog] is a declared alias, `*` for own plus declared catalogs, or null for own only. */
    data class Source(val catalog: String?, val tags: List<String>, val texts: List<String>) {
        fun takes(key: String, textTags: List<String>): Boolean = (tags.isEmpty() && texts.isEmpty()) || key in texts || textTags.any { it in tags }
    }

    /**
     * Union of sources; consumers deduplicate by resolved catalog and text identity. [roles] binds a
     * role name to a JSONata expression read from the object that holds the field; a role it does not
     * bind makes a text's placeholders of that role blanks.
     */
    data class Offer(val sources: List<Source>, val roles: Map<String, String> = emptyMap()) {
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
        /** Typed `richtext-block-v2`, which holds the values and blanks of texts. */
        val isRichText: Boolean get() = fieldRef == FIELD_SCHEMA

        /** The object that holds this field, as a path ([dataPath] without its last name). */
        val parentPath: String get() = dataPath.substringBeforeLast('.', "")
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

    /**
     * A `value` node in a rich-text value: placeholder [id] of text [text] in the catalog of alias
     * [catalog] (null for the template's own), with the [label] a screen shows. Null members are
     * those the node leaves out.
     */
    data class ValueNode(val text: String?, val catalog: String?, val id: String?, val label: String?)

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

    /** The `value` nodes in [value], a rich-text value, in order. */
    fun valuesIn(value: Any?): List<ValueNode> = mutableListOf<ValueNode>().also { into ->
        nodes(value, VALUE) { attrs ->
            into += ValueNode(attrs?.get("text") as? String, attrs?.get("catalog") as? String, attrs?.get("id") as? String, attrs?.get("label") as? String)
        }
    }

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
     * What is wrong with [text]'s roles and placeholders: what its wire schema says too, so a text
     * saved is one that can be exported (a role name or placeholder id that is no id, a blank label,
     * a format the schema does not allow, a blank with a format or optionality, too many of either),
     * and what the schema cannot say: a placeholder id defined twice, one its wording names but does
     * not define, a role a placeholder reads that the text does not name, an expression without a
     * role or a role without an expression, and an expression that cannot be read.
     */
    fun placeholderProblems(text: TextResource): List<String> {
        val problems = mutableListOf<String>()
        if (text.roles.size > TextResource.MAX_ROLES) problems += "a text names at most ${TextResource.MAX_ROLES} roles"
        text.roles.forEach { (name, role) ->
            if (!isId(name)) problems += "role '$name' is not a name of lowercase letters, digits and dashes"
            if (role.label.isBlank()) problems += "role '$name' has a label"
        }
        if (text.placeholders.size > TextResource.MAX_PLACEHOLDERS) problems += "a text has at most ${TextResource.MAX_PLACEHOLDERS} placeholders"
        val ids = mutableSetOf<String>()
        text.placeholders.forEach { placeholder ->
            val id = placeholder.id
            if (!ids.add(id)) problems += "placeholder id '$id' is defined twice"
            if (!isId(id)) problems += "placeholder id '$id' is not a name of lowercase letters, digits and dashes"
            if (placeholder.label.isBlank() || placeholder.label.length > LABEL_MAX_LENGTH) problems += "placeholder '$id' has a label of 1 to $LABEL_MAX_LENGTH characters"
            val role = placeholder.role
            val expression = placeholder.expression
            if (role != null && !isId(role)) problems += "placeholder '$id' reads role '$role', which is not a name of lowercase letters, digits and dashes"
            if (expression != null && (expression.isEmpty() || expression.length > EXPRESSION_MAX_LENGTH)) problems += "placeholder '$id' has an expression of 1 to $EXPRESSION_MAX_LENGTH characters"
            formatProblem(placeholder.format)?.let { problems += "placeholder '$id' $it" }
            when {
                role == null && expression == null -> {
                    if (placeholder.format != null) problems += "placeholder '$id' is a blank, which has no format"
                    if (placeholder.optional != null) problems += "placeholder '$id' is a blank, which the person always fills in"
                    return@forEach
                }
                role == null -> problems += "placeholder '$id' is an expression, but names no role to read"
                expression == null -> problems += "placeholder '$id' names role '$role', but has no expression"
                role !in text.roles -> problems += "placeholder '$id' reads role '$role', which the text does not name"
            }
            expression?.let { readProblem(it) }?.let { problems += "placeholder '$id' has an unreadable expression: $it" }
        }
        text.alternatives.forEachIndexed { index, alternative ->
            placeholdersIn(alternative.content).filterNotNull().distinct().filterNot { it in ids }.forEach { id ->
                problems += "alternatives[$index] names placeholder '$id', which the text does not define"
            }
        }
        return problems
    }

    /**
     * What is wrong with [format], a placeholder's format, as the wire schema says it: a `type` of
     * [FORMAT_TYPES], and a `pattern` of 1 to [PATTERN_MAX_LENGTH] characters only for dates and
     * numbers. Null when nothing is.
     */
    private fun formatProblem(format: Map<String, Any?>?): String? {
        format ?: return null
        val type = format["type"]
        val pattern = format["pattern"]
        return when {
            type !in FORMAT_TYPES -> "has a format whose type is one of ${FORMAT_TYPES.joinToString()}"
            (format.keys - setOf("type", "pattern")).isNotEmpty() -> "has a format with only a type and a pattern"
            pattern == null -> null
            type !in PATTERNED_FORMATS -> "has a $type format, which takes no pattern"
            pattern !is String || pattern.isEmpty() || pattern.length > PATTERN_MAX_LENGTH -> "has a format pattern of 1 to $PATTERN_MAX_LENGTH characters"
            else -> null
        }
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
                (raw.keys.map { it.toString() } - setOf("sources", "roles")).sorted().forEach { problems += "$TEXTS has no member '$it'" }
                val roles = bindings(raw, problems)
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
                    if (problems.isEmpty()) offer = Offer(sources, roles)
                }
            }
        }
        if (ref != FIELD_SCHEMA && node.containsKey(TEXTS)) {
            problems += "a field that offers texts is typed $FIELD_SCHEMA"
        }
        return Field(dataPath, schemaPath, ref, offer, problems)
    }

    /** The offer's `roles`: each a role name bound to a JSONata expression that can be read. */
    private fun bindings(raw: Map<*, *>, problems: MutableList<String>): Map<String, String> {
        if (!raw.containsKey("roles")) return emptyMap()
        val roles = raw["roles"] as? Map<*, *> ?: run {
            problems += "$TEXTS.roles maps role names to expressions"
            return emptyMap()
        }
        if (roles.size > MAX_BINDINGS) problems += "$TEXTS.roles binds at most $MAX_BINDINGS roles"
        val out = linkedMapOf<String, String>()
        roles.forEach { (name, binding) ->
            val role = name.toString()
            if (!isId(role)) problems += "$TEXTS.roles: '$role' is not a role name of lowercase letters, digits and dashes"
            when {
                binding !is String || binding.isBlank() || binding.length > BINDING_MAX_LENGTH ->
                    problems += "$TEXTS.roles.$role is an expression of 1 to $BINDING_MAX_LENGTH characters"
                else -> readProblem(binding)?.let { problems += "$TEXTS.roles.$role cannot be read: $it" } ?: run { out[role] = binding }
            }
        }
        return out
    }

    private fun isId(name: String): Boolean = name.length <= ID_MAX_LENGTH && ID_PATTERN.matches(name)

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
        nodes(node, type) { attrs -> into += attrs?.get(attribute) as? String }
    }

    /** Calls [found] with the `attrs` of every node of [type] in [node], at any depth, in order. */
    private fun nodes(node: Any?, type: String, found: (Map<*, *>?) -> Unit) {
        when (node) {
            is Map<*, *> -> {
                if (node["type"] == type) found(node["attrs"] as? Map<*, *>)
                nodes(node["content"], type, found)
            }
            is List<*> -> node.forEach { nodes(it, type, found) }
        }
    }

    private fun escape(name: String): String = name.replace("~", "~0").replace("/", "~1")
}
