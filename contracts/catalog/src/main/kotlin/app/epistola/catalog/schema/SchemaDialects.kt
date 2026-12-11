// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

/**
 * What declaring a schema JSON Schema 2020-12 would change (contract ADR 0009 part 2). A schema that
 * comes to include a data type is 2020-12; one written in another dialect may be relabelled only
 * when every keyword it uses means the same in both, so that what it accepts stays what it was.
 * The keywords that do not are listed per dialect, from the specifications; a test measures them
 * against the validator. The TypeScript package mirrors this, and shared cases hold both to it.
 */
object SchemaDialects {
    /** The dialects a schema may declare and this can judge, by how each is named. */
    enum class Dialect { DRAFT_4, DRAFT_6, DRAFT_7, DRAFT_2019_09, DRAFT_2020_12 }

    /** Keywords that describe rather than constrain, which draft 7 and earlier ignore beside a `$ref` as 2020-12 does not need to. */
    private val BESIDE_REF_ALIKE = setOf(
        "title", "description", "default", "examples", "deprecated", "readOnly", "writeOnly", "\$comment",
        "definitions", "\$defs", "\$schema",
    )

    /**
     * How an extension keyword starts (`x-epistola-texts`). No dialect knows one, so none judges data
     * by it: beside a `$ref` it means the same in 2020-12 as where it was ignored.
     */
    private const val EXTENSION_PREFIX = "x-"

    /** Keywords 2019-09 or 2020-12 has, which draft 7 and earlier do not know and so ignore. */
    private val SINCE_2019 = setOf(
        "unevaluatedProperties",
        "unevaluatedItems",
        "dependentRequired",
        "dependentSchemas",
        "minContains",
        "maxContains",
        "\$anchor",
        "\$vocabulary",
    )

    /** Keywords only 2020-12 has. */
    private val SINCE_2020 = setOf("prefixItems", "\$dynamicRef", "\$dynamicAnchor")

    /** Keywords draft 6 brought, which draft 4 ignores. */
    private val SINCE_6 = setOf("const", "contains", "propertyNames", "\$id")

    /** Keywords draft 7 brought, which drafts 4 and 6 ignore. */
    private val SINCE_7 = setOf("if", "then", "else")

    /** Keywords of 2019-09 that 2020-12 replaced and ignores. */
    private val ONLY_2019 = setOf("\$recursiveRef", "\$recursiveAnchor")

    /** [value], a `$schema`, as a dialect; null when it names none of them. */
    fun dialectOf(value: Any?): Dialect? {
        val name = (value as? String)?.removeSuffix("#")?.removePrefix("https://")?.removePrefix("http://") ?: return null
        return when (name) {
            "json-schema.org/draft-04/schema" -> Dialect.DRAFT_4
            "json-schema.org/draft-06/schema" -> Dialect.DRAFT_6
            "json-schema.org/draft-07/schema" -> Dialect.DRAFT_7
            "json-schema.org/draft/2019-09/schema" -> Dialect.DRAFT_2019_09
            "json-schema.org/draft/2020-12/schema" -> Dialect.DRAFT_2020_12
            else -> null
        }
    }

    /** Dialects whose formats a validator checks on its own; later ones leave them as notes. */
    private val FORMAT_ASSERTING = setOf(Dialect.DRAFT_4, Dialect.DRAFT_6, Dialect.DRAFT_7)

    /**
     * Whether [schema]'s own dialect checks its formats: drafts 4, 6 and 7 do, 2019-09 and 2020-12
     * leave them as notes, and so does a schema that declares no dialect (and so is 2020-12) or one
     * this cannot name. What a template without `checkFormats` does, so that content from before it
     * keeps what it checked.
     */
    fun formatsCheckedByDefault(schema: Map<String, Any?>?): Boolean = dialectOf(schema?.get("\$schema")) in FORMAT_ASSERTING

    /**
     * Each place where declaring [schema] 2020-12 would change what it accepts, by JSON Pointer to the
     * keyword, or its `$schema` when it names a dialect this cannot judge. Empty when [schema] is
     * 2020-12 already, declares no dialect (and so is 2020-12), or uses only keywords alike in both.
     * Data types it refers to are not followed: they are 2020-12.
     */
    fun relabelFindings(schema: Map<String, Any?>): List<SchemaFinding> {
        if ("\$schema" !in schema) return emptyList()
        val dialect = dialectOf(schema["\$schema"]) ?: return listOf(
            SchemaFinding(SchemaFindingCodes.DIALECT_UNSUPPORTED, "/\$schema", "'${schema["\$schema"]}' is not a dialect whose keywords can be compared with JSON Schema 2020-12"),
        )
        if (dialect == Dialect.DRAFT_2020_12) return emptyList()
        val findings = mutableListOf<SchemaFinding>()
        SchemaReferences.walkSchema(schema, "") { pointer, node ->
            val besideRef = dialect != Dialect.DRAFT_2019_09 && "\$ref" in node
            for ((keyword, value) in node) {
                val why = reason(dialect, keyword, value) ?: if (besideRef && keyword != "\$ref" && keyword !in BESIDE_REF_ALIKE && !keyword.startsWith(EXTENSION_PREFIX)) {
                    "beside a \$ref, '$keyword' is ignored in this dialect and judged in 2020-12"
                } else {
                    null
                }
                if (why != null) findings += SchemaFinding(SchemaFindingCodes.KEYWORD_CHANGES_MEANING, "$pointer/${SchemaReferences.escape(keyword)}", why)
            }
        }
        return findings
    }

    private fun reason(
        dialect: Dialect,
        keyword: String,
        value: Any?,
    ): String? {
        val older = dialect != Dialect.DRAFT_2019_09
        return when {
            keyword == "items" && value is List<*> -> "'items' as a list of positions is 'prefixItems' in 2020-12"
            keyword == "additionalItems" -> "'additionalItems' is 'items' beside 'prefixItems' in 2020-12"
            keyword in SINCE_2020 -> "'$keyword' is not a keyword in this dialect and is judged in 2020-12"
            dialect == Dialect.DRAFT_2019_09 && keyword in ONLY_2019 -> "'$keyword' is replaced by '\$dynamicRef' and '\$dynamicAnchor' in 2020-12"
            older && keyword == "dependencies" -> "'dependencies' is 'dependentRequired' or 'dependentSchemas' in 2020-12"
            older && keyword in SINCE_2019 -> "'$keyword' is not a keyword in this dialect and is judged in 2020-12"
            dialect == Dialect.DRAFT_4 && keyword in setOf("exclusiveMinimum", "exclusiveMaximum") && value is Boolean ->
                "'$keyword' is a number in 2020-12, not a flag"
            dialect == Dialect.DRAFT_4 && keyword == "id" -> "'id' is '\$id' in 2020-12"
            dialect == Dialect.DRAFT_4 && keyword in SINCE_6 -> "'$keyword' is not a keyword in draft 4 and is judged in 2020-12"
            dialect in setOf(Dialect.DRAFT_4, Dialect.DRAFT_6) && keyword in SINCE_7 -> "'$keyword' is not a keyword in this dialect and is judged in 2020-12"
            else -> null
        }
    }
}
