// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

/** The field view, for [DataContracts.fieldView] (contract ADR 0009 part 3b). */
internal object FieldView {
    /** Keywords that describe rather than constrain: on a merge, the use's value wins (part 3b). */
    private val ANNOTATIONS = setOf("title", "description", "default", "examples", "deprecated", "readOnly", "writeOnly", "\$comment")

    /** Keywords that only matter at a document's root, dropped when a data type is followed into a use. */
    private val DOCUMENT_KEYWORDS = setOf("\$schema", "\$id", "\$defs", "definitions")

    /**
     * The document local references resolve in, the scope data type references resolve in, and which
     * document that is: the data type it is, or null for the schema being viewed.
     */
    private data class ViewContext(
        val root: Map<String, Any?>,
        val scope: DataTypeScope,
        val document: DataTypeIdentity?,
    )

    /** A schema being followed: [pointer] (`#…`) into [document], the viewed schema when null. */
    private data class Followed(
        val document: DataTypeIdentity?,
        val pointer: String,
    )

    fun of(
        schema: Map<String, Any?>,
        scope: DataTypeScope,
    ): Map<String, Any?> = view(schema, ViewContext(schema, scope, document = null), emptySet())

    @Suppress("UNCHECKED_CAST")
    private fun view(
        node: Map<String, Any?>,
        context: ViewContext,
        following: Set<Followed>,
    ): Map<String, Any?> {
        val ref = node["\$ref"] as? String
        if (ref != null) {
            val followed = follow(ref, context)
            if (followed != null && followed.second !in following) {
                val (target, key) = followed
                val viewedTarget = view(target.first, target.second, following + key)
                val siblings = node - "\$ref"
                if (siblings.isEmpty()) return viewedTarget
                val viewedSiblings = view(siblings, context, following)
                return merge(viewedSiblings, viewedTarget) ?: withAllOf(viewedTarget, viewedSiblings)
            }
        }
        val out = LinkedHashMap<String, Any?>()
        for ((keyword, value) in node) {
            out[keyword] = when (keyword) {
                "properties" -> (value as? Map<String, Any?>)?.mapValues { (_, sub) -> (sub as? Map<String, Any?>)?.let { view(it, context, following) } ?: sub } ?: value
                "items", "additionalProperties", "contains", "propertyNames", "unevaluatedProperties", "unevaluatedItems" ->
                    (value as? Map<String, Any?>)?.let { view(it, context, following) } ?: value
                "prefixItems" -> (value as? List<*>)?.map { item -> (item as? Map<String, Any?>)?.let { view(it, context, following) } ?: item } ?: value
                "allOf" -> (value as? List<*>)?.map { item -> (item as? Map<String, Any?>)?.let { view(it, context, following) } ?: item } ?: value
                else -> value
            }
        }
        val members = out["allOf"] as? List<*> ?: return out
        if (members.any { it !is Map<*, *> }) return out
        var merged: Map<String, Any?>? = out - "allOf"
        for (member in members) merged = merged?.let { merge(it, member as Map<String, Any?>) }
        return merged ?: out
    }

    /** The schema [ref] refers to, in the context it is read in, and what marks it as followed. */
    private fun follow(
        ref: String,
        context: ViewContext,
    ): Pair<Pair<Map<String, Any?>, ViewContext>, Followed>? = when (val reference = SchemaReferences.parse(ref)) {
        is SchemaReference.Local -> pointer(context.root, reference.raw.removePrefix("#"))?.let { (it to context) to Followed(context.document, reference.raw) }
        is SchemaReference.DataType -> (context.scope.find(reference.alias, reference.key) as? DataTypeLookup.Found)?.let { found ->
            val schema = found.dataType.resource.schema
            val identity = found.dataType.identity
            // Its own `#…` references point into it, so it is their root; what only a document's root
            // carries does not belong in the use.
            ((schema - DOCUMENT_KEYWORDS) to ViewContext(schema, found.dataType.scope, identity)) to Followed(identity, "#")
        }
        else -> null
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

    /**
     * [winner] and [other] as one schema, or null when they do not merge: a keyword both set
     * differently that is not an annotation, `required` or `properties` (where [winner] wins on an
     * annotation, `required` lists unite, and properties naming different fields join), or properties
     * one side adds where the other closes its object (`additionalProperties`, `unevaluatedProperties`).
     */
    @Suppress("UNCHECKED_CAST")
    private fun merge(
        winner: Map<String, Any?>,
        other: Map<String, Any?>,
    ): Map<String, Any?>? {
        if (closes(winner, other) || closes(other, winner)) return null
        val result = LinkedHashMap(other)
        for ((keyword, value) in winner) {
            if (keyword !in other) {
                result[keyword] = value
                continue
            }
            val existing = other[keyword]
            when {
                value == existing -> Unit
                keyword in ANNOTATIONS -> result[keyword] = value
                keyword == "required" && value is List<*> && existing is List<*> -> result[keyword] = (existing + value).distinct()
                keyword == "properties" && value is Map<*, *> && existing is Map<*, *> -> {
                    val joined = LinkedHashMap(existing as Map<String, Any?>)
                    for ((name, schema) in value as Map<String, Any?>) {
                        if (name in joined && joined[name] != schema) return null
                        joined[name] = schema
                    }
                    result[keyword] = joined
                }
                else -> return null
            }
        }
        return result
    }

    /** Whether [closed] closes its object against a property [open] adds. */
    private fun closes(
        closed: Map<String, Any?>,
        open: Map<String, Any?>,
    ): Boolean {
        if ("additionalProperties" !in closed && "unevaluatedProperties" !in closed) return false
        val known = (closed["properties"] as? Map<*, *>)?.keys.orEmpty()
        return (open["properties"] as? Map<*, *>)?.keys.orEmpty().any { it !in known }
    }

    @Suppress("UNCHECKED_CAST")
    private fun withAllOf(
        schema: Map<String, Any?>,
        member: Map<String, Any?>,
    ): Map<String, Any?> {
        val result = LinkedHashMap(schema)
        result["allOf"] = (schema["allOf"] as? List<Any?>).orEmpty() + listOf(member)
        return result
    }
}
