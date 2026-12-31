// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import app.epistola.catalog.protocol.CatalogAliases
import app.epistola.catalog.protocol.CatalogKeys

/**
 * What one `$ref` in a schema refers to (contract ADR 0009 part 3). Only four forms are allowed: a
 * data type, a built-in schema matched by its exact id, and a pointer into the same schema. Anything
 * else is [Refused]; nothing is ever fetched.
 */
sealed interface SchemaReference {
    /** The `$ref` value as written. */
    val raw: String

    /** `#…`: a location in the same schema. */
    data class Local(
        override val raw: String,
    ) : SchemaReference

    /**
     * `epistola:dataType/{key}` names a data type in the catalog of the document the reference is
     * written in ([alias] null); `epistola:dataType/{alias}/{key}` one in the catalog the declaration
     * of [alias] names.
     */
    data class DataType(
        override val raw: String,
        val alias: String?,
        val key: String,
    ) : SchemaReference

    /** A built-in schema of the contract, by its exact id ([SchemaReferences.BUILT_IN_IDS], part 3a). */
    data class BuiltIn(
        override val raw: String,
    ) : SchemaReference

    /** Not allowed: why is [reason]. */
    data class Refused(
        override val raw: String,
        val reason: Reason,
    ) : SchemaReference {
        enum class Reason {
            /** Neither a data type, a built-in id nor a local pointer: a URL, a relative path, a `file:` URI. */
            EXTERNAL,

            /** A fragment into a data type (`epistola:dataType/party#/properties/address`). */
            FRAGMENT,

            /** An `epistola:` reference that is not `epistola:dataType/[{alias}/]{key}` with valid parts. */
            INVALID,
        }
    }
}

/** A `$ref` found in a schema, at [pointer] (the JSON Pointer of the `$ref` member itself). */
data class LocatedSchemaReference(
    val pointer: String,
    val reference: SchemaReference,
)

/**
 * Reading and writing the references of contract ADR 0009 part 3. Shared by everything that walks a
 * schema, so that a data contract, a parameter schema and a data type agree on what a reference is.
 */
object SchemaReferences {
    /** The scheme and type every data type reference starts with. */
    const val DATA_TYPE_PREFIX: String = "epistola:dataType/"

    /** A property name no schema may declare: it marks an example reference in data (part 1a). */
    const val EXAMPLE_KEYWORD: String = "\$epistolaExample"

    /** The built-in schemas (part 3a): preloaded, never fetched, matched by exact id. */
    val BUILT_IN_IDS: Set<String> = linkedSetOf(
        "https://epistola.app/schemas/richtext-inline-v1.json",
        "https://epistola.app/schemas/richtext-block-v1.json",
        "https://epistola.app/schemas/richtext-block-v2.json",
    )

    /** Keywords whose value is data, not a schema: never walked for references. */
    internal val DATA_KEYWORDS: Set<String> = setOf("const", "enum", "default", "examples")

    /** Keywords whose value maps names to schemas: their keys are names, never keywords. */
    internal val NAME_MAPS: Set<String> = setOf("properties", "patternProperties", "\$defs", "definitions", "dependentSchemas")

    /** Parses one `$ref` value. */
    fun parse(ref: String): SchemaReference {
        if (ref.startsWith("#")) return SchemaReference.Local(ref)
        if (ref in BUILT_IN_IDS) return SchemaReference.BuiltIn(ref)
        if (!ref.startsWith("epistola:")) return SchemaReference.Refused(ref, SchemaReference.Refused.Reason.EXTERNAL)
        if (!ref.startsWith(DATA_TYPE_PREFIX)) return SchemaReference.Refused(ref, SchemaReference.Refused.Reason.INVALID)
        val rest = ref.removePrefix(DATA_TYPE_PREFIX)
        if ('#' in rest) return SchemaReference.Refused(ref, SchemaReference.Refused.Reason.FRAGMENT)
        return parseDataType(rest)?.let { (alias, key) -> SchemaReference.DataType(ref, alias, key) }
            ?: SchemaReference.Refused(ref, SchemaReference.Refused.Reason.INVALID)
    }

    /** The reference to data type [key], in the same catalog when [alias] is null. */
    fun dataType(
        alias: String?,
        key: String,
    ): String = if (alias == null) "$DATA_TYPE_PREFIX$key" else "$DATA_TYPE_PREFIX$alias/$key"

    /**
     * Every `$ref` in [schema], in document order. Values of [DATA_KEYWORDS] are data and are not
     * walked, and the keys of [NAME_MAPS] are names, so a property called `$ref` is not a reference.
     */
    fun find(schema: Map<String, Any?>): List<LocatedSchemaReference> {
        val found = mutableListOf<LocatedSchemaReference>()
        walkSchema(schema, "") { pointer, node ->
            (node["\$ref"] as? String)?.let { found += LocatedSchemaReference("$pointer/\$ref", parse(it)) }
        }
        return found
    }

    /**
     * Every place [schema] uses [EXAMPLE_KEYWORD], which only a data example may (contract ADR 0009
     * part 1a), by JSON Pointer, each with why: a property named so, which an author would then fill
     * in an example as data; and the keyword anywhere in a `const`, `enum`, `default` or `examples`
     * value, which would put a reference-shaped value into data (a default is filled into examples
     * once they are resolved).
     */
    fun reservedKeywordUses(schema: Map<String, Any?>): List<Pair<String, String>> {
        val found = mutableListOf<Pair<String, String>>()
        walkSchema(schema, "") { pointer, node ->
            val properties = node["properties"] as? Map<*, *>
            if (properties != null && EXAMPLE_KEYWORD in properties.keys) {
                found += "$pointer/properties/${escape(EXAMPLE_KEYWORD)}" to "no property may be named $EXAMPLE_KEYWORD: it marks an example reference"
            }
            for (keyword in DATA_KEYWORDS) {
                if (keyword !in node) continue
                keywordIn(node[keyword], "$pointer/${escape(keyword)}") { at ->
                    found += at to "a schema's $keyword may not hold $EXAMPLE_KEYWORD: only a data example takes a value from another"
                }
            }
        }
        return found
    }

    private fun keywordIn(
        value: Any?,
        pointer: String,
        found: (String) -> Unit,
    ) {
        when (value) {
            is Map<*, *> -> {
                if (EXAMPLE_KEYWORD in value.keys) found(pointer)
                value.forEach { (name, child) -> keywordIn(child, "$pointer/${escape(name.toString())}", found) }
            }
            is List<*> -> value.forEachIndexed { index, child -> keywordIn(child, "$pointer/$index", found) }
            else -> Unit
        }
    }

    /** Escapes one JSON Pointer segment (RFC 6901). */
    fun escape(segment: String): String = segment.replace("~", "~0").replace("/", "~1")

    internal fun parseDataType(rest: String): Pair<String?, String>? {
        val parts = rest.split('/')
        return when (parts.size) {
            1 -> parts[0].takeIf(CatalogKeys::isValid)?.let { null to it }
            2 -> if (CatalogAliases.isValid(parts[0]) && CatalogKeys.isValid(parts[1])) parts[0] to parts[1] else null
            else -> null
        }
    }

    /** Calls [visit] for [node] as a schema and for every schema below it. */
    @Suppress("UNCHECKED_CAST")
    internal fun walkSchema(
        node: Map<String, Any?>,
        pointer: String,
        visit: (String, Map<String, Any?>) -> Unit,
    ) {
        visit(pointer, node)
        for ((keyword, value) in node) {
            if (keyword in DATA_KEYWORDS || keyword == "\$ref") continue
            val at = "$pointer/${escape(keyword)}"
            if (keyword in NAME_MAPS && value is Map<*, *>) {
                for ((name, sub) in value) {
                    (sub as? Map<String, Any?>)?.let { walkSchema(it, "$at/${escape(name.toString())}", visit) }
                }
                continue
            }
            walkValue(value, at, visit)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun walkValue(
        value: Any?,
        pointer: String,
        visit: (String, Map<String, Any?>) -> Unit,
    ) {
        when (value) {
            is Map<*, *> -> walkSchema(value as Map<String, Any?>, pointer, visit)
            is List<*> -> value.forEachIndexed { index, item -> walkValue(item, "$pointer/$index", visit) }
            else -> Unit
        }
    }
}

/**
 * An example reference (contract ADR 0009 part 1a): `epistola:dataType/[{alias}/]{key}#{exampleKey}`,
 * the value of an object whose only member is `$epistolaExample`, standing for that example's data.
 */
data class ExampleReference(
    val raw: String,
    val alias: String?,
    val key: String,
    val exampleKey: String,
)

/** What walking an example's data finds at [pointer]. */
sealed interface LocatedExampleReference {
    val pointer: String

    data class Valid(
        override val pointer: String,
        val reference: ExampleReference,
    ) : LocatedExampleReference

    /** An object with `$epistolaExample` that is not a reference: beside other members, not a string, or malformed. */
    data class Invalid(
        override val pointer: String,
        val message: String,
    ) : LocatedExampleReference
}

/** Reading the example references in a data example's data. */
object ExampleReferences {
    /** Parses one `$epistolaExample` value, or null when it is not one. */
    fun parse(value: String): ExampleReference? {
        if (!value.startsWith(SchemaReferences.DATA_TYPE_PREFIX)) return null
        val rest = value.removePrefix(SchemaReferences.DATA_TYPE_PREFIX)
        val hash = rest.indexOf('#')
        if (hash < 0) return null
        val exampleKey = rest.substring(hash + 1).takeIf(CatalogKeys::isValid) ?: return null
        val (alias, key) = SchemaReferences.parseDataType(rest.substring(0, hash)) ?: return null
        return ExampleReference(value, alias, key, exampleKey)
    }

    /** The reference [value] is, when it is an object whose only member is `$epistolaExample`; else null. */
    fun of(value: Any?): ExampleReference? {
        val map = value as? Map<*, *> ?: return null
        if (map.size != 1) return null
        return (map[SchemaReferences.EXAMPLE_KEYWORD] as? String)?.let(::parse)
    }

    /** Every example reference in [data], the invalid ones included, in document order. */
    fun find(data: Any?): List<LocatedExampleReference> {
        val found = mutableListOf<LocatedExampleReference>()
        walk(data, "", found)
        return found
    }

    private fun walk(
        value: Any?,
        pointer: String,
        found: MutableList<LocatedExampleReference>,
    ) {
        when (value) {
            is Map<*, *> -> {
                if (SchemaReferences.EXAMPLE_KEYWORD in value.keys) {
                    found += locate(value, pointer)
                    return
                }
                value.forEach { (name, child) -> walk(child, "$pointer/${SchemaReferences.escape(name.toString())}", found) }
            }
            is List<*> -> value.forEachIndexed { index, child -> walk(child, "$pointer/$index", found) }
            else -> Unit
        }
    }

    private fun locate(
        value: Map<*, *>,
        pointer: String,
    ): LocatedExampleReference {
        val raw = value[SchemaReferences.EXAMPLE_KEYWORD]
        return when {
            value.size != 1 -> LocatedExampleReference.Invalid(pointer, "an example reference is an object whose only member is \$epistolaExample")
            raw !is String -> LocatedExampleReference.Invalid(pointer, "\$epistolaExample must be a string")
            else -> parse(raw)?.let { LocatedExampleReference.Valid(pointer, it) }
                ?: LocatedExampleReference.Invalid(pointer, "'$raw' is not an example reference epistola:dataType/[{alias}/]{key}#{exampleKey}")
        }
    }
}
