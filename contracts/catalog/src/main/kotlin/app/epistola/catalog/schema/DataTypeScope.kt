// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import app.epistola.catalog.protocol.DataTypeResource

/**
 * The catalog version that holds a data type: what tells two data types with the same key apart, and
 * what a bundle names one by (contract ADR 0009 part 8). [registry], [namespace] and [version] may be
 * null where the caller does not know them, such as a catalog validated on its own.
 */
data class DataTypeCatalog(
    val registry: String?,
    val namespace: String?,
    val key: String,
    val version: String? = null,
)

/** One data type, by the catalog version that holds it. */
data class DataTypeIdentity(
    val catalog: DataTypeCatalog,
    val key: String,
)

/**
 * Where the references of one document resolve (contract ADR 0009 part 4): the version of the catalog
 * that holds it, a draft or a release. A reference without an alias names a data type of [catalog];
 * one with an alias, a data type of the release the alias's declaration pins.
 */
interface DataTypeScope {
    val catalog: DataTypeCatalog

    fun find(
        alias: String?,
        key: String,
    ): DataTypeLookup

    companion object {
        /**
         * The scope of [catalog], holding [dataTypes] by key, with each alias resolved by
         * [dependency]. An alias naming the catalog's own key is not the catalog itself: content
         * names its own catalog by naming no alias (contract ADR 0003).
         */
        fun of(
            catalog: DataTypeCatalog,
            dataTypes: Map<String, DataTypeResource>,
            dependency: (alias: String) -> DataTypeDependency = { DataTypeDependency.Undeclared },
        ): DataTypeScope = object : DataTypeScope {
            override val catalog: DataTypeCatalog = catalog

            override fun find(
                alias: String?,
                key: String,
            ): DataTypeLookup {
                if (alias == null) {
                    return dataTypes[key]?.let { DataTypeLookup.Found(ScopedDataType(it, this)) } ?: DataTypeLookup.Missing
                }
                return when (val declared = dependency(alias)) {
                    is DataTypeDependency.Declared -> declared.scope.find(null, key)
                    DataTypeDependency.Undeclared -> DataTypeLookup.UndeclaredAlias
                    DataTypeDependency.Unavailable -> DataTypeLookup.Unavailable
                }
            }
        }
    }
}

/** What an alias resolves to, for [DataTypeScope.of]. */
sealed interface DataTypeDependency {
    /** The alias is declared, and [scope] is the release its declaration pins. */
    data class Declared(
        val scope: DataTypeScope,
    ) : DataTypeDependency

    /** No declaration gives the alias. */
    data object Undeclared : DataTypeDependency

    /** The alias is declared, but the pinned release's content is not at hand. */
    data object Unavailable : DataTypeDependency
}

/** What looking up one reference found. */
sealed interface DataTypeLookup {
    data class Found(
        val dataType: ScopedDataType,
    ) : DataTypeLookup

    /** The catalog the reference names holds no data type with that key. */
    data object Missing : DataTypeLookup

    /** No declaration gives the reference's alias. */
    data object UndeclaredAlias : DataTypeLookup

    /** The catalog is declared, but its content is not at hand, so the reference cannot be followed. */
    data object Unavailable : DataTypeLookup
}

/** A data type with the scope its own references resolve in: its own catalog's (part 4). */
data class ScopedDataType(
    val resource: DataTypeResource,
    val scope: DataTypeScope,
) {
    val identity: DataTypeIdentity get() = DataTypeIdentity(scope.catalog, resource.key)
}
