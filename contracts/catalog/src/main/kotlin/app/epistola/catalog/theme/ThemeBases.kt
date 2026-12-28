// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.theme

import app.epistola.catalog.protocol.ThemeResource
import app.epistola.template.model.BlockStylePreset
import app.epistola.template.model.Margins
import app.epistola.template.model.PageSettings

/** A problem with the themes a theme inherits from: with a reference that [theme] makes. */
data class ThemeBaseFinding(
    val code: String,
    val theme: ThemeIdentity,
    val message: String,
)

/** Stable codes of [ThemeBaseFinding]s (contract ADR 0015 part 5). */
object ThemeBaseFindingCodes {
    /** A base the catalog it names does not hold; the same code as for every other reference. */
    const val BASE_MISSING = "CATALOG_RESOURCE_REFERENCE_MISSING"

    /** A base whose alias no declaration gives; the same code as for every other reference. */
    const val ALIAS_UNDECLARED = "CATALOG_DEPENDENCY_CATALOG_UNDECLARED"

    /** A theme that inherits from itself, directly or through others. */
    const val BASE_CYCLE = "CATALOG_THEME_BASE_CYCLE"

    /** More than [ThemeBases.MAX_THEMES] themes, the theme itself included. */
    const val TOO_MANY_BASES = "CATALOG_THEME_BASES_TOO_MANY"
}

/**
 * A theme resolved with its bases (contract ADR 0015 part 2).
 *
 * @property theme the theme with everything it inherits filled in, and no `inheritsFrom`. Its own key, name,
 *   description, tags and metadata: those are never inherited.
 * @property chain the themes it was resolved from, the strongest first: the theme itself, then its bases.
 *   What a theme sets wins over the themes after it.
 * @property sources for each value of [theme], by its JSON Pointer (`/documentStyles/color`,
 *   `/blockStylePresets/heading/styles/color`, `/pageSettings/margins/top`), the index in [chain] of
 *   the theme that set it. A `fontFamily` reference is read in that theme's scope, not in [theme]'s.
 */
data class ResolvedThemeBases(
    val theme: ThemeResource,
    val chain: List<ScopedTheme>,
    val sources: Map<String, Int>,
) {
    /** The theme that set the value at [pointer], or null when no theme did. */
    fun sourceOf(pointer: String): ScopedTheme? = sources[pointer]?.let(chain::get)
}

/**
 * What resolving gave: [resolved], or null when a base cannot be resolved, with every one of the
 * [findings] that say why, and [unavailable] when the catalog of a base is not at hand.
 */
data class ThemeBaseResolution(
    val resolved: ResolvedThemeBases?,
    val findings: List<ThemeBaseFinding>,
    val unavailable: Boolean,
)

/**
 * Resolving a theme that inherits from other themes (contract ADR 0015). One implementation, so that
 * every producer and consumer resolves a theme alike; the TypeScript package mirrors it, and the
 * fixtures under `fixtures/v1/theme-bases/` hold both to the same results.
 */
object ThemeBases {
    /** The most themes one theme may be resolved from, itself included. */
    const val MAX_THEMES = 10

    private val SIDES = listOf("Top", "Right", "Bottom", "Left")

    /** The shorthands of the style registry, and the per-side keys each one covers. */
    private val SHORTHANDS = listOf("margin", "padding", "border").associateWith { shorthand -> SIDES.map { "$shorthand$it" } }

    /** [theme] with everything it inherits from its bases, or why it cannot be resolved. */
    fun resolve(theme: ScopedTheme): ThemeBaseResolution {
        // Weakest first: a theme comes after all its bases, and those in the order it names them.
        val order = mutableListOf<ScopedTheme>()
        val path = mutableSetOf<ThemeIdentity>()
        val done = mutableSetOf<ThemeIdentity>()
        val findings = mutableListOf<ThemeBaseFinding>()
        var unavailable = false

        /** False when there are too many themes, so that the search stops. */
        fun visit(current: ScopedTheme): Boolean {
            path += current.identity
            current.resource.inheritsFrom.orEmpty().forEach { base ->
                fun refused(
                    code: String,
                    message: String,
                ) {
                    findings += ThemeBaseFinding(code, current.identity, message)
                }
                val label = listOfNotNull(base.catalogKey, base.key).joinToString("/")
                when (val lookup = current.scope.find(base.catalogKey, base.key)) {
                    ThemeLookup.Missing -> refused(ThemeBaseFindingCodes.BASE_MISSING, "base theme '$label' does not exist")
                    ThemeLookup.UndeclaredAlias -> refused(ThemeBaseFindingCodes.ALIAS_UNDECLARED, "catalog alias '${base.catalogKey}' is not declared")
                    ThemeLookup.Unavailable -> unavailable = true
                    is ThemeLookup.Found -> when {
                        lookup.theme.identity in path ->
                            refused(ThemeBaseFindingCodes.BASE_CYCLE, "theme '${current.resource.key}' inherits from itself through '$label'")
                        // A base reached twice counts once, below every theme that inherits from it.
                        lookup.theme.identity in done -> Unit
                        path.size + done.size == MAX_THEMES -> {
                            refused(ThemeBaseFindingCodes.TOO_MANY_BASES, "theme '${theme.resource.key}' and the themes it inherits from are more than $MAX_THEMES themes")
                            return false
                        }
                        else -> if (!visit(lookup.theme)) return false
                    }
                }
            }
            path -= current.identity
            done += current.identity
            order += current
            return true
        }
        visit(theme)
        val resolved = if (findings.isEmpty() && !unavailable) merge(order.reversed()) else null
        return ThemeBaseResolution(resolved, findings, unavailable)
    }

    private fun merge(chain: List<ScopedTheme>): ResolvedThemeBases {
        val sources = sortedMapOf<String, Int>()
        val documentStyles = LinkedHashMap<String, Any>()
        val defaultBlockStyles = LinkedHashMap<String, Any>()
        val presets = LinkedHashMap<String, BlockStylePreset>()
        var pageSettings: PageSettings? = null
        var spacingUnit: Float? = null
        // From the weakest base up, so that what a theme sets replaces what it inherits.
        chain.indices.reversed().forEach { index ->
            val theme = chain[index].resource
            overlay(documentStyles, theme.documentStyles, "/documentStyles", index, sources)
            overlay(defaultBlockStyles, theme.defaultBlockStyles, "/defaultBlockStyles", index, sources)
            theme.blockStylePresets?.forEach { (key, preset) ->
                val pointer = "/blockStylePresets/${escape(key)}"
                val inherited = presets[key]
                val styles = LinkedHashMap(inherited?.styles.orEmpty())
                overlay(styles, preset.styles, "$pointer/styles", index, sources)
                sources["$pointer/label"] = index
                // An empty list says "every type", so only a missing one inherits.
                if (preset.applicableTo != null) sources["$pointer/applicableTo"] = index
                presets[key] = BlockStylePreset(preset.label, styles, preset.applicableTo ?: inherited?.applicableTo)
            }
            theme.pageSettings?.let { pageSettings = overlay(pageSettings, it, index, sources) }
            theme.spacingUnit?.let {
                spacingUnit = it
                sources["/spacingUnit"] = index
            }
        }
        val own = chain.first().resource
        return ResolvedThemeBases(
            own.copy(
                documentStyles = documentStyles.takeIf { it.isNotEmpty() },
                pageSettings = pageSettings,
                blockStylePresets = presets.takeIf { it.isNotEmpty() },
                spacingUnit = spacingUnit,
                defaultBlockStyles = defaultBlockStyles.takeIf { it.isNotEmpty() },
                inheritsFrom = null,
            ),
            chain,
            sources,
        )
    }

    /** Puts [styles] over [into], per key. A null value sets nothing. */
    private fun overlay(
        into: MutableMap<String, Any>,
        styles: Map<String, Any?>?,
        pointer: String,
        index: Int,
        sources: MutableMap<String, Int>,
    ) {
        val own = styles?.filterValues { it != null }.orEmpty()
        // A side beats a shorthand within one map, so an inherited side would beat the shorthand that
        // replaces it: a shorthand takes the sides it covers with it.
        own.keys.forEach { key ->
            SHORTHANDS[key]?.forEach { side ->
                into.remove(side)
                sources.remove("$pointer/$side")
            }
        }
        own.forEach { (key, value) ->
            into[key] = requireNotNull(value)
            sources["$pointer/${escape(key)}"] = index
        }
    }

    /**
     * [own] over [inherited]: a theme that sets page settings decides the paper, because `format` and
     * `orientation` read as A4 portrait when they are left out; what else it leaves out is inherited.
     */
    private fun overlay(
        inherited: PageSettings?,
        own: PageSettings,
        index: Int,
        sources: MutableMap<String, Int>,
    ): PageSettings {
        fun <T : Any> pick(
            value: T?,
            fallback: T?,
            pointer: String,
        ): T? {
            if (value != null) sources["/pageSettings/$pointer"] = index
            return value ?: fallback
        }
        val base = inherited?.margins
        val margins = Margins(
            top = pick(own.margins?.top, base?.top, "margins/top"),
            right = pick(own.margins?.right, base?.right, "margins/right"),
            bottom = pick(own.margins?.bottom, base?.bottom, "margins/bottom"),
            left = pick(own.margins?.left, base?.left, "margins/left"),
        )
        sources["/pageSettings/format"] = index
        sources["/pageSettings/orientation"] = index
        return PageSettings(
            format = own.format,
            orientation = own.orientation,
            margins = margins.takeIf { it != Margins() },
            backgroundColor = pick(own.backgroundColor, inherited?.backgroundColor, "backgroundColor"),
        )
    }

    private fun escape(key: String) = key.replace("~", "~0").replace("/", "~1")
}
