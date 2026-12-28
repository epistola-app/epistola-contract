// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.theme

import app.epistola.catalog.protocol.ThemeResource

/**
 * The catalog version that holds a theme: what tells two themes with the same key apart. [registry],
 * [namespace] and [version] may be null where the caller does not know them, such as a catalog
 * validated on its own.
 */
data class ThemeCatalog(
    val registry: String?,
    val namespace: String?,
    val key: String,
    val version: String? = null,
)

/** One theme, by the catalog version that holds it. */
data class ThemeIdentity(
    val catalog: ThemeCatalog,
    val key: String,
)

/**
 * Where the references a theme makes resolve (contract ADR 0015 part 3): the version of the catalog
 * that holds it, a draft or a release. A reference without an alias names a theme of [catalog]; one
 * with an alias, a theme of the release the alias's declaration pins.
 */
interface ThemeScope {
    val catalog: ThemeCatalog

    fun find(
        alias: String?,
        key: String,
    ): ThemeLookup

    companion object {
        /**
         * The scope of [catalog], holding [themes] by key, with each alias resolved by [dependency].
         * An alias naming the catalog's own key is not the catalog itself: content names its own
         * catalog by naming no alias (contract ADR 0003).
         */
        fun of(
            catalog: ThemeCatalog,
            themes: Map<String, ThemeResource>,
            dependency: (alias: String) -> ThemeDependency = { ThemeDependency.Undeclared },
        ): ThemeScope = object : ThemeScope {
            override val catalog: ThemeCatalog = catalog

            override fun find(
                alias: String?,
                key: String,
            ): ThemeLookup {
                if (alias == null) {
                    return themes[key]?.let { ThemeLookup.Found(ScopedTheme(it, this)) } ?: ThemeLookup.Missing
                }
                return when (val declared = dependency(alias)) {
                    is ThemeDependency.Declared -> declared.scope.find(null, key)
                    ThemeDependency.Undeclared -> ThemeLookup.UndeclaredAlias
                    ThemeDependency.Unavailable -> ThemeLookup.Unavailable
                }
            }
        }
    }
}

/** What an alias resolves to, for [ThemeScope.of]. */
sealed interface ThemeDependency {
    /** The alias is declared, and [scope] is the release its declaration pins. */
    data class Declared(
        val scope: ThemeScope,
    ) : ThemeDependency

    /** No declaration gives the alias. */
    data object Undeclared : ThemeDependency

    /** The alias is declared, but the pinned release's content is not at hand. */
    data object Unavailable : ThemeDependency
}

/** What looking up one theme found. */
sealed interface ThemeLookup {
    data class Found(
        val theme: ScopedTheme,
    ) : ThemeLookup

    /** The catalog the reference names holds no theme with that key. */
    data object Missing : ThemeLookup

    /** No declaration gives the reference's alias. */
    data object UndeclaredAlias : ThemeLookup

    /** The catalog is declared, but its content is not at hand, so the reference cannot be followed. */
    data object Unavailable : ThemeLookup
}

/** A theme with the scope its own references resolve in, its bases and its fonts alike: its own catalog's. */
data class ScopedTheme(
    val resource: ThemeResource,
    val scope: ThemeScope,
) {
    val identity: ThemeIdentity get() = ThemeIdentity(scope.catalog, resource.key)
}
