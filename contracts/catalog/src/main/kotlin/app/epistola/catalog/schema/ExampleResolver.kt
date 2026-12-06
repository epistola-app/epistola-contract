// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

/**
 * An example with its references resolved (contract ADR 0009 part 1a). [data] is the resolved data
 * when [findings] and [unavailable] are empty, and otherwise the data as far as it resolved.
 */
data class ExampleResolution(
    val data: Any?,
    val findings: List<SchemaFinding>,
    val unavailable: List<String> = emptyList(),
) {
    val complete: Boolean get() = findings.isEmpty() && unavailable.isEmpty()
}

/** Resolving examples, for [DataContracts.resolveExample] (contract ADR 0009 part 1a). */
internal object ExampleResolver {
    /** One example of one data type, the step an example reference takes. */
    private data class ExampleIdentity(
        val dataType: DataTypeIdentity,
        val exampleKey: String,
    )

    fun resolve(
        data: Any?,
        scope: DataTypeScope,
        self: String?,
    ): ExampleResolution {
        val findings = mutableListOf<SchemaFinding>()
        val unavailable = mutableListOf<String>()
        val start = setOfNotNull(
            self?.let {
                val (dataTypeKey, exampleKey) = it.split('#', limit = 2).let { parts -> parts[0] to parts.getOrElse(1) { "" } }
                ExampleIdentity(DataTypeIdentity(scope.catalog, dataTypeKey), exampleKey)
            },
        )
        val resolved = resolveValue(data, scope, start, "", null, findings, unavailable)
        return ExampleResolution(resolved, findings, unavailable.distinct())
    }

    @Suppress("LongParameterList")
    private fun resolveValue(
        value: Any?,
        scope: DataTypeScope,
        path: Set<ExampleIdentity>,
        pointer: String,
        reportAt: String?,
        findings: MutableList<SchemaFinding>,
        unavailable: MutableList<String>,
    ): Any? = when (value) {
        is Map<*, *> -> if (SchemaReferences.EXAMPLE_KEYWORD in value.keys) {
            resolveReference(value, scope, path, reportAt ?: pointer, findings, unavailable)
        } else {
            value.entries.associate { (name, child) ->
                name.toString() to resolveValue(child, scope, path, "$pointer/${SchemaReferences.escape(name.toString())}", reportAt, findings, unavailable)
            }
        }
        is List<*> -> value.mapIndexed { index, child -> resolveValue(child, scope, path, "$pointer/$index", reportAt, findings, unavailable) }
        else -> value
    }

    private fun resolveReference(
        value: Map<*, *>,
        scope: DataTypeScope,
        path: Set<ExampleIdentity>,
        at: String,
        findings: MutableList<SchemaFinding>,
        unavailable: MutableList<String>,
    ): Any? {
        val located = ExampleReferences.find(value).single()
        val reference = when (located) {
            is LocatedExampleReference.Invalid -> {
                findings += SchemaFinding(SchemaFindingCodes.EXAMPLE_REFERENCE_INVALID, at, located.message)
                return value
            }
            is LocatedExampleReference.Valid -> located.reference
        }
        val dataType: ScopedDataType = when (val lookup = scope.find(reference.alias, reference.key)) {
            is DataTypeLookup.Found -> lookup.dataType
            DataTypeLookup.Missing -> {
                findings += missingDataType(at, SchemaReferences.dataType(reference.alias, reference.key))
                return value
            }
            DataTypeLookup.UndeclaredAlias -> {
                findings += undeclaredAlias(at, reference.alias)
                return value
            }
            DataTypeLookup.Unavailable -> {
                unavailable += reference.raw
                return value
            }
        }
        val example = dataType.resource.dataExamples.orEmpty().firstOrNull { it.key == reference.exampleKey }
        if (example == null) {
            findings += SchemaFinding(SchemaFindingCodes.EXAMPLE_MISSING, at, "data type '${dataType.resource.key}' has no example '${reference.exampleKey}'")
            return value
        }
        val id = ExampleIdentity(dataType.identity, example.key)
        if (id in path) {
            findings += SchemaFinding(SchemaFindingCodes.EXAMPLE_CYCLE, at, "example '${reference.raw}' refers to itself")
            return value
        }
        return resolveValue(example.data, dataType.scope, path + id, at, at, findings, unavailable)
    }
}
