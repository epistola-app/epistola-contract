// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * A bundled schema: self-contained, every data type it reaches copied into `$defs` (contract ADR
 * 0009 part 8). [schema] is null when it cannot be built: [findings] say why, or [unavailable] lists
 * the references whose catalog's content is not at hand.
 */
data class BundleResult(
    val schema: Map<String, Any?>?,
    val findings: List<SchemaFinding>,
    val unavailable: List<String> = emptyList(),
)

/** Bundling, for [DataContracts.bundle]: what it does once the schema's references have been checked. */
internal object SchemaBundle {
    private val mapper = jsonMapper { addModule(kotlinModule()) }

    private val builtIns: Map<String, Map<String, Any?>> by lazy {
        SchemaReferences.BUILT_IN_IDS.associateWith { id ->
            val file = id.substringAfterLast('/')
            val text = requireNotNull(SchemaBundle::class.java.getResource("/META-INF/epistola-catalog/schemas/$file")) {
                "Missing bundled catalog schema $file"
            }.readText()
            mapper.readValue<Map<String, Any?>>(text)
        }
    }

    /** The name a built-in schema takes in a bundle's `$defs`: its id's file name without `.json`. */
    fun builtInName(id: String): String = id.substringAfterLast('/').removeSuffix(".json")

    /** [schema], whose references [DataContracts.check] found no problem with, bundled in [scope]. */
    fun of(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
    ): BundleResult {
        val reached = linkedMapOf<DataTypeIdentity, ScopedDataType>()
        val builtInsUsed = linkedSetOf<String>()
        val unavailable = mutableListOf<String>()
        collect(schema, scope, reached, builtInsUsed, unavailable)
        if (unavailable.isNotEmpty()) return BundleResult(null, emptyList(), unavailable.distinct())

        @Suppress("UNCHECKED_CAST")
        val ownDefs = (schema["\$defs"] as? Map<String, Any?>).orEmpty()
        val builtInNames = builtInsUsed.associateWith(::builtInName)
        val names = names(reached.keys, scope.catalog, ownDefs.keys + builtInNames.values)

        fun target(
            raw: String,
            from: DataTypeScope,
        ): String? = when (val reference = SchemaReferences.parse(raw)) {
            is SchemaReference.DataType -> (from.find(reference.alias, reference.key) as? DataTypeLookup.Found)
                ?.let { "#/\$defs/${SchemaReferences.escape(names.getValue(it.dataType.identity))}" }
            is SchemaReference.BuiltIn -> "#/\$defs/${SchemaReferences.escape(builtInNames.getValue(raw))}"
            else -> null
        }

        val root = rewrite(schema - "\$id") { raw -> target(raw, scope) ?: raw }
        val defs = LinkedHashMap<String, Any?>()
        @Suppress("UNCHECKED_CAST")
        (root["\$defs"] as? Map<String, Any?>)?.let(defs::putAll)
        reached.forEach { (identity, dataType) ->
            val name = names.getValue(identity)
            defs[name] = rewrite(dataType.resource.schema - "\$id") { raw ->
                if (raw.startsWith("#")) "#/\$defs/${SchemaReferences.escape(name)}${raw.removePrefix("#")}" else target(raw, dataType.scope) ?: raw
            }
        }
        builtInNames.forEach { (id, name) ->
            defs[name] = rewrite(builtIns.getValue(id) - "\$id" - "\$schema") { raw ->
                if (raw.startsWith("#")) "#/\$defs/${SchemaReferences.escape(name)}${raw.removePrefix("#")}" else raw
            }
        }
        val bundled = LinkedHashMap(root)
        if (defs.isNotEmpty()) bundled["\$defs"] = defs
        return BundleResult(bundled, emptyList())
    }

    private fun collect(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
        reached: MutableMap<DataTypeIdentity, ScopedDataType>,
        builtInsUsed: MutableSet<String>,
        unavailable: MutableList<String>,
    ) {
        for (located in SchemaReferences.find(schema)) {
            when (val reference = located.reference) {
                is SchemaReference.BuiltIn -> builtInsUsed += reference.raw
                is SchemaReference.DataType -> when (val lookup = scope.find(reference.alias, reference.key)) {
                    is DataTypeLookup.Found -> {
                        val identity = lookup.dataType.identity
                        if (identity !in reached) {
                            reached[identity] = lookup.dataType
                            collect(lookup.dataType.resource.schema, lookup.dataType.scope, reached, builtInsUsed, unavailable)
                        }
                    }
                    DataTypeLookup.Unavailable -> unavailable += reference.raw
                    // Reported by check() for the root; a data type's own problems block its release.
                    DataTypeLookup.Missing, DataTypeLookup.UndeclaredAlias -> unavailable += reference.raw
                }
                else -> Unit
            }
        }
    }

    private fun names(
        identities: Collection<DataTypeIdentity>,
        own: DataTypeCatalog,
        taken: Collection<String>,
    ): Map<DataTypeIdentity, String> {
        val reserved = taken.toSet()
        fun base(identity: DataTypeIdentity) = if (identity.catalog == own) identity.key else "${identity.catalog.key}.${identity.key}"
        fun qualified(identity: DataTypeIdentity) = "${identity.catalog.namespace ?: identity.catalog.key}.${identity.catalog.key}.${identity.key}"
        fun versioned(identity: DataTypeIdentity) = "${qualified(identity)}@${identity.catalog.version ?: "unversioned"}"

        val names = linkedMapOf<DataTypeIdentity, String>()
        identities.groupBy(::base).forEach { (base, group) ->
            if (group.size == 1 && base !in reserved) names[group.single()] = base else group.forEach { names[it] = qualified(it) }
        }
        names.entries.groupBy({ it.value }, { it.key }).forEach { (name, group) ->
            if (group.size > 1 || name in reserved) group.forEach { names[it] = versioned(it) }
        }
        // Identities that still share a name, or still have one the contract holds, differ only in what
        // no name shows (the registry, or a namespace left out); numbered in order, past any name in use.
        val used = (reserved + names.values).toMutableSet()
        names.entries.groupBy({ it.value }, { it.key }).filter { (name, group) -> group.size > 1 || name in reserved }.forEach { (name, group) ->
            var number = 0
            group.forEach { identity ->
                val numbered = generateSequence { "$name~${++number}" }.first { it !in used }
                used += numbered
                names[identity] = numbered
            }
        }
        return names
    }

    /** A copy of [node] read as a schema, with each `$ref` value passed through [map]. */
    @Suppress("UNCHECKED_CAST")
    private fun rewrite(
        node: Map<String, Any?>,
        map: (String) -> String,
    ): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((keyword, value) in node) {
            out[keyword] = when {
                keyword == "\$ref" && value is String -> map(value)
                keyword in SchemaReferences.DATA_KEYWORDS -> value
                keyword in SchemaReferences.NAME_MAPS && value is Map<*, *> ->
                    (value as Map<String, Any?>).mapValues { (_, sub) -> (sub as? Map<String, Any?>)?.let { rewrite(it, map) } ?: sub }
                else -> rewriteValue(value, map)
            }
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun rewriteValue(
        value: Any?,
        map: (String) -> String,
    ): Any? = when (value) {
        is Map<*, *> -> rewrite(value as Map<String, Any?>, map)
        is List<*> -> value.map { rewriteValue(it, map) }
        else -> value
    }
}
