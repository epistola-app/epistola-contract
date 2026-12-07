// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import app.epistola.catalog.protocol.DataTypeResource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.treeToValue

/**
 * The shared data type cases (`fixtures/v1/data-types/`): the catalog versions they resolve in, and
 * what each operation gives for each case. The TypeScript package runs the same cases
 * (`scripts/check-data-types.mjs`), so the two implementations agree.
 */
internal object DataTypeFixtures {
    val mapper = jsonMapper { addModule(kotlinModule()) }

    fun read(path: String): JsonNode = requireNotNull(javaClass.getResourceAsStream("/META-INF/epistola-catalog/fixtures/v1/data-types/$path")) {
        "no fixture data-types/$path"
    }.use(mapper::readTree)

    /** Every scope of `scopes.json`, by name, each alias resolved to another of them. */
    val scopes: Map<String, DataTypeScope> by lazy {
        val definitions = read("scopes.json")["scopes"] as ObjectNode
        val scopes = mutableMapOf<String, DataTypeScope>()
        definitions.properties().forEach { (name, definition) ->
            val catalog = definition["catalog"]
            val dataTypes = (definition["dataTypes"] as ObjectNode).properties().associate { (key, resource) ->
                key to mapper.treeToValue<DataTypeResource>(resource)
            }
            val aliases = definition["aliases"] as ObjectNode
            scopes[name] = DataTypeScope.of(
                DataTypeCatalog(catalog["registry"].asString(), catalog["namespace"].asString(), catalog["key"].asString(), catalog["version"].asString()),
                dataTypes,
            ) { alias ->
                val target = aliases[alias]
                when {
                    target == null -> DataTypeDependency.Undeclared
                    target.isNull -> DataTypeDependency.Unavailable
                    else -> DataTypeDependency.Declared(scopes.getValue(target.asString()))
                }
            }
        }
        scopes
    }

    /** What [case]'s operation gives, in the form the fixture records. */
    fun run(case: JsonNode): JsonNode {
        val scope = scopes.getValue(case["scope"].asString())
        val self = case["self"]?.takeUnless { it.isNull }?.asString()
        val input: Any? = mapper.treeToValue(case["input"], Any::class.java)

        @Suppress("UNCHECKED_CAST")
        fun schema() = input as Map<String, Any?>
        val result: Any? = when (val operation = case["operation"].asString()) {
            "check" -> findings(DataContracts.check(schema(), scope, self))
            "bundle" -> DataContracts.bundle(schema(), scope).let {
                mapOf("schema" to it.schema, "findings" to findings(it.findings), "unavailable" to it.unavailable)
            }
            "fieldView" -> DataContracts.fieldView(schema(), scope)
            "resolveExample" -> DataContracts.resolveExample(input, scope, self).let {
                mapOf("data" to it.data, "findings" to findings(it.findings), "unavailable" to it.unavailable)
            }
            "relabel" -> findings(SchemaDialects.relabelFindings(schema()))
            "formatsCheckedByDefault" -> SchemaDialects.formatsCheckedByDefault(schema())
            "checksFormats" -> (input as Map<String, Any?>).let { DataContracts.checksFormats(it["checkFormats"] as Boolean?, it["schema"] as Map<String, Any?>) }
            else -> error("unknown operation $operation")
        }
        return mapper.valueToTree(result)
    }

    /** Findings by code and pointer: their messages are each implementation's own. */
    private fun findings(findings: List<SchemaFinding>) = findings.map { mapOf("code" to it.code, "pointer" to it.pointer) }
}
