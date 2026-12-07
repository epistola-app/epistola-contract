// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

/** A problem with a schema's or an example's references, at [pointer] in the document checked. */
data class SchemaFinding(
    val code: String,
    val pointer: String,
    val message: String,
)

/** Stable codes of [SchemaFinding]s (contract ADR 0009 parts 1a, 3 and 6). */
object SchemaFindingCodes {
    /** A `$ref` that is not a data type, a built-in id or a local pointer: a URL, a path, a `file:` URI. */
    const val REFERENCE_EXTERNAL = "CATALOG_SCHEMA_REFERENCE_EXTERNAL"

    /** A `$ref` into a data type with a fragment. */
    const val REFERENCE_FRAGMENT = "CATALOG_SCHEMA_REFERENCE_FRAGMENT"

    /** An `epistola:` `$ref` that is not `epistola:dataType/[{alias}/]{key}`. */
    const val REFERENCE_INVALID = "CATALOG_SCHEMA_REFERENCE_INVALID"

    /** A reference to a data type the catalog it names does not hold. */
    const val DATA_TYPE_MISSING = "CATALOG_DATA_TYPE_MISSING"

    /** A reference whose alias no declaration gives; the same code as for every other reference. */
    const val ALIAS_UNDECLARED = "CATALOG_DEPENDENCY_CATALOG_UNDECLARED"

    /** A data type that includes itself, directly or through others. */
    const val DATA_TYPE_CYCLE = "CATALOG_DATA_TYPE_CYCLE"

    /** A schema using `$epistolaExample`: as a property name, or in a `const`, `enum`, `default` or `examples` value. */
    const val PROPERTY_RESERVED = "CATALOG_SCHEMA_PROPERTY_RESERVED"

    /**
     * A data type, or a schema including one, whose `$schema` names a dialect other than JSON
     * Schema 2020-12 (part 2): its `$ref` siblings would be ignored, and its formats not checked alike.
     */
    const val DIALECT_UNSUPPORTED = "CATALOG_SCHEMA_DIALECT_UNSUPPORTED"

    /**
     * A keyword that would mean something else were its schema declared JSON Schema 2020-12
     * ([SchemaDialects.relabelFindings]): the schema cannot simply be relabelled.
     */
    const val KEYWORD_CHANGES_MEANING = "CATALOG_SCHEMA_KEYWORD_CHANGES_MEANING"

    /** A data type's schema with an `$id`: its identity is where it sits. */
    const val DATA_TYPE_ID_PRESENT = "CATALOG_DATA_TYPE_ID_PRESENT"

    /** An object with `$epistolaExample` that is not an example reference. */
    const val EXAMPLE_REFERENCE_INVALID = "CATALOG_DATA_EXAMPLE_REFERENCE_INVALID"

    /** An example reference to an example the data type does not have. */
    const val EXAMPLE_MISSING = "CATALOG_DATA_EXAMPLE_MISSING"

    /** An example that refers to itself, directly or through others. */
    const val EXAMPLE_CYCLE = "CATALOG_DATA_EXAMPLE_CYCLE"
}

/** A reference, at [pointer], to data type [raw] that its catalog does not hold: a schema's or an example's alike. */
internal fun missingDataType(
    pointer: String,
    raw: String,
) = SchemaFinding(SchemaFindingCodes.DATA_TYPE_MISSING, pointer, "data type '$raw' does not exist")

/** A reference, at [pointer], through [alias], which no catalog dependency declares. */
internal fun undeclaredAlias(
    pointer: String,
    alias: String?,
) = SchemaFinding(SchemaFindingCodes.ALIAS_UNDECLARED, pointer, "catalog alias '$alias' is not declared")
