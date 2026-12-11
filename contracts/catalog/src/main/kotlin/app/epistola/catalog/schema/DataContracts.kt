// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import app.epistola.catalog.protocol.DataTypeResource

/**
 * Reading a schema that may include data types: checking its references, bundling it into one
 * self-contained document, reading its fields, and resolving examples. One implementation, so that
 * every producer and consumer resolves a contract alike; the TypeScript package mirrors it, and the
 * fixtures under `fixtures/v1/data-types/` hold both to the same results.
 *
 * Checking lives here; bundling, the field view and examples each have a file of their own
 * ([SchemaBundle], [FieldView], [ExampleResolver]), with the findings they share in `SchemaFindings.kt`.
 */
object DataContracts {
    /**
     * Whether [schema] includes a data type, or is one ([self]): such a schema is judged in JSON
     * Schema 2020-12 with its formats checked (part 2), where a schema without one keeps its dialect's
     * own behaviour.
     */
    fun includesDataType(schema: Map<String, Any?>): Boolean = SchemaReferences.find(schema).any { it.reference is SchemaReference.DataType }

    /**
     * Whether a contract's formats are checked: always when [schema] includes a data type, so that a
     * data type means the same wherever it is used; otherwise as its template's [checkFormats] says,
     * and when that is missing as [schema]'s dialect has it ([SchemaDialects.formatsCheckedByDefault]).
     */
    fun checksFormats(
        checkFormats: Boolean?,
        schema: Map<String, Any?>,
    ): Boolean = includesDataType(schema) || (checkFormats ?: SchemaDialects.formatsCheckedByDefault(schema))

    /** The name a built-in schema takes in a bundle's `$defs`: its id's file name without `.json`. */
    fun builtInName(id: String): String = SchemaBundle.builtInName(id)

    /**
     * The problems with [schema]'s references, resolved in [scope]: a refused reference, a data type
     * that is not there, an undeclared alias, a cycle through a data type, a property named
     * `$epistolaExample`, and a dialect other than 2020-12 where data types are involved. [self] is the key of the data type [schema] belongs to, when it is one, so that a
     * reference back to it is a cycle. A reference whose catalog is not at hand is not a problem.
     */
    fun check(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
        self: String? = null,
    ): List<SchemaFinding> {
        val findings = mutableListOf<SchemaFinding>()
        if (self != null && "\$id" in schema) {
            findings += SchemaFinding(SchemaFindingCodes.DATA_TYPE_ID_PRESENT, "/\$id", "a data type's schema has no \$id: its identity is where it sits")
        }
        val references = SchemaReferences.find(schema)
        if (self != null || references.any { it.reference is SchemaReference.DataType }) {
            // JSON Schema 2020-12 is the one dialect a schema with data types may declare (part 2),
            // named as [SchemaDialects.dialectOf] reads it.
            val dialect = schema["\$schema"]
            if (dialect != null && SchemaDialects.dialectOf(dialect) != SchemaDialects.Dialect.DRAFT_2020_12) {
                findings += SchemaFinding(SchemaFindingCodes.DIALECT_UNSUPPORTED, "/\$schema", "a data type, and a schema including one, is JSON Schema 2020-12, not '$dialect'")
            }
        }
        val acyclic = mutableSetOf<DataTypeIdentity>()
        val start = listOfNotNull(self?.let { DataTypeIdentity(scope.catalog, it) })
        for (located in references) {
            when (val reference = located.reference) {
                is SchemaReference.Refused -> findings += refused(located.pointer, reference)
                is SchemaReference.DataType -> when (val lookup = scope.find(reference.alias, reference.key)) {
                    is DataTypeLookup.Found -> if (cycle(lookup.dataType, start, acyclic)) {
                        findings += SchemaFinding(SchemaFindingCodes.DATA_TYPE_CYCLE, located.pointer, "data type '${reference.raw}' includes itself")
                    }
                    DataTypeLookup.Missing -> findings += missingDataType(located.pointer, reference.raw)
                    DataTypeLookup.UndeclaredAlias -> findings += undeclaredAlias(located.pointer, reference.alias)
                    DataTypeLookup.Unavailable -> Unit
                }
                is SchemaReference.Local, is SchemaReference.BuiltIn -> Unit
            }
        }
        SchemaReferences.reservedKeywordUses(schema).forEach { (pointer, why) ->
            findings += SchemaFinding(SchemaFindingCodes.PROPERTY_RESERVED, pointer, why)
        }
        return findings
    }

    /**
     * [schema] bundled into one self-contained document (contract ADR 0009 part 8): each data type
     * and built-in schema it reaches copied once into `$defs`, every reference rewritten to it, no
     * `$id`. A data type of [scope]'s catalog is named by its key, one of another catalog
     * `{catalogKey}.{key}` by that catalog's real key; only a clash qualifies a name further, with the
     * namespace and then the version. The schema's own `$defs` keep their names.
     */
    fun bundle(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
    ): BundleResult {
        val findings = check(schema, scope)
        if (findings.isNotEmpty()) return BundleResult(null, findings)
        return SchemaBundle.of(schema, scope)
    }

    /**
     * The field view of [schema] (contract ADR 0009 part 3b): each `#…` or `epistola:` reference
     * followed and merged with its siblings, the siblings winning on an annotation; an `allOf` whose
     * members merge, merged in. Two that do not merge stay apart: the referenced schema, with the
     * siblings as an `allOf` member it does not read. A built-in reference, one that cannot be
     * followed, and one already being followed on the way down stay references. The result validates
     * what [schema] validates, read the way every tool that lists fields reads it.
     */
    fun fieldView(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
    ): Map<String, Any?> = FieldView.of(schema, scope)

    /**
     * Every place in [schema]'s data that is of a data type, resolving in [scope]: the root when the
     * schema is one (`{ "$ref": "epistola:dataType/case" }`, also inside an `allOf`), each property and
     * list item whose schema refers to one, and the same inside each data type reached. Two places are
     * of the same data type when their [DataTypeIdentity] is equal: the same catalog and key, whatever
     * alias each side uses (suite ADR 0062). A reference that cannot be followed names no place.
     */
    fun dataTypeFields(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
    ): List<DataTypeField> = DataTypeFields.of(schema, scope)

    /**
     * [data] with each example reference replaced by the resolved data of the example it names
     * (contract ADR 0009 part 1a), resolving in [scope]. [self] is the example [data] belongs to, as
     * `{dataTypeKey}#{exampleKey}` of [scope]'s catalog, so that a reference back to it is a cycle.
     */
    fun resolveExample(
        data: Any?,
        scope: DataTypeScope,
        self: String? = null,
    ): ExampleResolution = ExampleResolver.resolve(data, scope, self)

    /** The data types of [resources] by key, for [DataTypeScope.of]. */
    fun dataTypesOf(resources: Collection<Any>): Map<String, DataTypeResource> = resources.filterIsInstance<DataTypeResource>().associateBy { it.key }

    private fun refused(
        pointer: String,
        reference: SchemaReference.Refused,
    ): SchemaFinding = when (reference.reason) {
        SchemaReference.Refused.Reason.EXTERNAL -> SchemaFinding(
            SchemaFindingCodes.REFERENCE_EXTERNAL,
            pointer,
            "'${reference.raw}' is not allowed: a reference names a data type (epistola:dataType/…), a built-in schema or a location in the same schema, and nothing is fetched",
        )
        SchemaReference.Refused.Reason.FRAGMENT -> SchemaFinding(
            SchemaFindingCodes.REFERENCE_FRAGMENT,
            pointer,
            "'${reference.raw}' refers into a data type: a reference names a whole data type",
        )
        SchemaReference.Refused.Reason.INVALID -> SchemaFinding(
            SchemaFindingCodes.REFERENCE_INVALID,
            pointer,
            "'${reference.raw}' is not a data type reference epistola:dataType/[{alias}/]{key}",
        )
    }

    /** Whether following [dataType] reaches a data type on [path], or itself again. */
    private fun cycle(
        dataType: ScopedDataType,
        path: List<DataTypeIdentity>,
        acyclic: MutableSet<DataTypeIdentity>,
    ): Boolean {
        val identity = dataType.identity
        if (identity in path) return true
        if (identity in acyclic) return false
        val next = path + identity
        for (located in SchemaReferences.find(dataType.resource.schema)) {
            val reference = located.reference as? SchemaReference.DataType ?: continue
            val found = dataType.scope.find(reference.alias, reference.key) as? DataTypeLookup.Found ?: continue
            if (cycle(found.dataType, next, acyclic)) return true
        }
        acyclic += identity
        return false
    }
}
