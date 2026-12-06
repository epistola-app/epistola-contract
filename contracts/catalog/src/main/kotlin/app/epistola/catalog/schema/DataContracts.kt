// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import app.epistola.catalog.protocol.DataTypeResource
import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue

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

/**
 * Reading a schema that may include data types: checking its references, bundling it into one
 * self-contained document, reading its fields, and resolving examples. One implementation, so that
 * every producer and consumer resolves a contract alike; the TypeScript package mirrors it, and the
 * fixtures under `fixtures/v1/data-types/` hold both to the same results.
 */
object DataContracts {
    private val mapper = jsonMapper { addModule(kotlinModule()) }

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

    /** Keywords that describe rather than constrain: on a merge, the use's value wins (part 3b). */
    private val ANNOTATIONS = setOf("title", "description", "default", "examples", "deprecated", "readOnly", "writeOnly", "\$comment")

    /** Keywords that only matter at a document's root, dropped when a data type is followed into a use. */
    private val DOCUMENT_KEYWORDS = setOf("\$schema", "\$id", "\$defs", "definitions")

    private val builtIns: Map<String, Map<String, Any?>> by lazy {
        SchemaReferences.BUILT_IN_IDS.associateWith { id ->
            val file = id.substringAfterLast('/')
            val text = requireNotNull(DataContracts::class.java.getResource("/META-INF/epistola-catalog/schemas/$file")) {
                "Missing bundled catalog schema $file"
            }.readText()
            mapper.readValue<Map<String, Any?>>(text)
        }
    }

    /** The name a built-in schema takes in a bundle's `$defs`: its id's file name without `.json`. */
    fun builtInName(id: String): String = id.substringAfterLast('/').removeSuffix(".json")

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
                    DataTypeLookup.Missing -> findings += missing(located.pointer, reference.raw)
                    DataTypeLookup.UndeclaredAlias -> findings += undeclared(located.pointer, reference.alias)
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
    ): Map<String, Any?> = view(schema, ViewContext(schema, scope, document = null), emptySet())

    /**
     * [data] with each example reference replaced by the resolved data of the example it names
     * (contract ADR 0009 part 1a), resolving in [scope]. [self] is the example [data] belongs to, as
     * `{dataTypeKey}#{exampleKey}` of [scope]'s catalog, so that a reference back to it is a cycle.
     */
    fun resolveExample(
        data: Any?,
        scope: DataTypeScope,
        self: String? = null,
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

    // -- checking ----------------------------------------------------------------------------------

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

    private fun missing(
        pointer: String,
        raw: String,
    ) = SchemaFinding(SchemaFindingCodes.DATA_TYPE_MISSING, pointer, "data type '$raw' does not exist")

    private fun undeclared(
        pointer: String,
        alias: String?,
    ) = SchemaFinding(SchemaFindingCodes.ALIAS_UNDECLARED, pointer, "catalog alias '$alias' is not declared")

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

    // -- bundling ----------------------------------------------------------------------------------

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
        // Two identities that still share a name differ only in what no name shows; numbered in order.
        names.entries.groupBy({ it.value }, { it.key }).filterValues { it.size > 1 }.forEach { (name, group) ->
            group.forEachIndexed { index, identity -> names[identity] = "$name~${index + 1}" }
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

    // -- the field view ----------------------------------------------------------------------------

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

    /** One example of one data type, the step an example reference takes. */
    private data class ExampleIdentity(
        val dataType: DataTypeIdentity,
        val exampleKey: String,
    )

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

    // -- examples ----------------------------------------------------------------------------------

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
                findings += missing(at, SchemaReferences.dataType(reference.alias, reference.key))
                return value
            }
            DataTypeLookup.UndeclaredAlias -> {
                findings += undeclared(at, reference.alias)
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

    /** The data types of [resources] by key, for [DataTypeScope.of]. */
    fun dataTypesOf(resources: Collection<Any>): Map<String, DataTypeResource> = resources.filterIsInstance<DataTypeResource>().associateBy { it.key }
}
