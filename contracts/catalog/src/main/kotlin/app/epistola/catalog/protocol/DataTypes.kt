// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.protocol

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * A reusable JSON Schema 2020-12 (wire v9, contract ADR 0009): `address`, `party`, `money`,
 * `currency`. A data contract, a stencil's parameter schema or another data type includes it with
 * `{ "$ref": "epistola:dataType/{key}" }`, or `epistola:dataType/{alias}/{key}` for one in another
 * catalog ([app.epistola.catalog.schema.SchemaReferences]).
 *
 * [schema] has no `$id`: the identity comes from where the data type sits. Its root may be any
 * type. A data type is content like any other resource: fingerprinted, released with its catalog,
 * without a version of its own. It is not a data contract and promises nothing to a template's
 * callers until a contract includes it.
 *
 * [dataExamples] are validated against the resolved data type. Each may refer to another data
 * type's example ([app.epistola.catalog.schema.ExampleReferences]).
 */
data class DataTypeResource(
    override val key: String,
    override val name: String,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val description: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    override val tags: List<String> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    override val metadata: Map<String, Map<String, Any?>>? = null,
    val schema: Map<String, Any?>,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val dataExamples: List<DataTypeExampleEntry>? = null,
) : CatalogResource {
    override val type: String get() = "dataType"
}

/**
 * A named example of a [DataTypeResource]. [data] is any JSON value, because a data type's root need
 * not be an object. [key] follows the one resource key rule ([CatalogKeys.RESOURCE]) and is unique
 * within its data type, as [name] is: it is the fragment of an `$epistolaExample` reference to it.
 */
@JsonPropertyOrder("key", "name", "data")
data class DataTypeExampleEntry(
    val key: String,
    val name: String,
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    val data: Any?,
)
