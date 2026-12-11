// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

/** A place in a schema's data that is of a data type: [path] (`""` for the root, `[]` for a list's items) and which one. */
data class DataTypeField(
    val path: String,
    val dataType: DataTypeIdentity,
)

/** The fields of a data type in a schema, for [DataContracts.dataTypeFields]. */
internal object DataTypeFields {
    /** Keywords whose members are the same value as the node they are in. */
    private val SAME_PLACE = setOf("allOf", "anyOf", "oneOf")

    fun of(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
    ): List<DataTypeField> = buildList { walk(schema, schema, scope, "", emptySet(), this) }

    @Suppress("UNCHECKED_CAST", "LongParameterList")
    private fun walk(
        node: Map<String, Any?>,
        root: Map<String, Any?>,
        scope: DataTypeScope,
        path: String,
        following: Set<Any>,
        out: MutableList<DataTypeField>,
    ) {
        (node["\$ref"] as? String)?.let { ref ->
            when (val reference = SchemaReferences.parse(ref)) {
                is SchemaReference.DataType -> (scope.find(reference.alias, reference.key) as? DataTypeLookup.Found)?.dataType?.let { found ->
                    out += DataTypeField(path, found.identity)
                    if (found.identity !in following) {
                        val schema = found.resource.schema
                        walk(schema, schema, found.scope, path, following + found.identity, out)
                    }
                }
                is SchemaReference.Local -> {
                    val key = root to reference.raw
                    if (key !in following) pointer(root, reference.raw.removePrefix("#"))?.let { walk(it, root, scope, path, following + key, out) }
                }
                else -> Unit
            }
        }
        (node["properties"] as? Map<String, Any?>)?.forEach { (name, sub) ->
            (sub as? Map<String, Any?>)?.let { walk(it, root, scope, if (path.isEmpty()) name else "$path.$name", following, out) }
        }
        (node["items"] as? Map<String, Any?>)?.let { walk(it, root, scope, "$path[]", following, out) }
        SAME_PLACE.forEach { keyword ->
            (node[keyword] as? List<*>)?.forEach { member -> (member as? Map<String, Any?>)?.let { walk(it, root, scope, path, following, out) } }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun pointer(
        root: Map<String, Any?>,
        pointer: String,
    ): Map<String, Any?>? {
        if (pointer.isEmpty()) return root
        if (!pointer.startsWith("/")) return null
        var current: Any? = root
        for (segment in pointer.substring(1).split('/').map { it.replace("~1", "/").replace("~0", "~") }) {
            current = when (current) {
                is Map<*, *> -> current[segment]
                is List<*> -> segment.toIntOrNull()?.let(current::getOrNull)
                else -> null
            }
        }
        return current as? Map<String, Any?>
    }
}
