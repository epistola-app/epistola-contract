// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Resolving a theme that inherits from other themes (contract ADR 0015), as the Kotlin `ThemeBases` and
// `ThemeScope` have it. The fixtures under `fixtures/v1/theme-bases/` hold both to the same results.

import type { ThemeResource } from '../generated/resource-detail.js'
import type { BlockStylePreset } from '../generated/theme.js'

/** The most themes one theme may be resolved from, itself included. */
export const MAX_THEMES = 10

/** The catalog version that holds a theme: what tells two themes with the same key apart. */
export interface ThemeCatalog {
  registry: string | null
  namespace: string | null
  key: string
  version?: string | null
}

/** A theme with the scope its own references resolve in, its bases and its fonts alike: its own catalog's. */
export interface ScopedTheme {
  resource: ThemeResource
  scope: ThemeScope
}

export type ThemeLookup =
  | { kind: 'found'; theme: ScopedTheme }
  | { kind: 'missing' }
  | { kind: 'undeclaredAlias' }
  | { kind: 'unavailable' }

/** Where the references a theme makes resolve: the version of the catalog that holds it (part 3). */
export interface ThemeScope {
  catalog: ThemeCatalog
  find(alias: string | null, key: string): ThemeLookup
}

export type ThemeDependency = { kind: 'declared'; scope: ThemeScope } | { kind: 'undeclared' } | { kind: 'unavailable' }

/**
 * The scope of `catalog`, holding `themes` by key, each alias resolved by `dependency`. An alias naming
 * the catalog's own key is not the catalog itself: content names its own catalog by naming no alias
 * (contract ADR 0003).
 */
export function themeScope(
  catalog: ThemeCatalog,
  themes: Record<string, ThemeResource>,
  dependency: (alias: string) => ThemeDependency = () => ({ kind: 'undeclared' }),
): ThemeScope {
  const scope: ThemeScope = {
    catalog,
    find(alias, key) {
      if (alias === null) {
        const resource = Object.hasOwn(themes, key) ? themes[key] : undefined
        return resource ? { kind: 'found', theme: { resource, scope } } : { kind: 'missing' }
      }
      const declared = dependency(alias)
      if (declared.kind === 'declared') return declared.scope.find(null, key)
      return declared.kind === 'undeclared' ? { kind: 'undeclaredAlias' } : { kind: 'unavailable' }
    },
  }
  return scope
}

/** Stable codes of theme base findings (part 5). A missing base and an undeclared alias have the codes every reference has. */
export const THEME_BASE_FINDING_CODES = {
  BASE_MISSING: 'CATALOG_RESOURCE_REFERENCE_MISSING',
  ALIAS_UNDECLARED: 'CATALOG_DEPENDENCY_CATALOG_UNDECLARED',
  BASE_CYCLE: 'CATALOG_THEME_BASE_CYCLE',
  TOO_MANY_BASES: 'CATALOG_THEME_BASES_TOO_MANY',
} as const

/** A problem with the themes a theme inherits from: with a reference that `theme` of `catalog` makes. */
export interface ThemeBaseFinding {
  code: string
  catalog: ThemeCatalog
  theme: string
  message: string
}

/** A theme resolved with its bases (part 2). */
export interface ResolvedThemeBases {
  /** The theme with everything it inherits filled in, and no `inheritsFrom`. */
  theme: ThemeResource
  /** The themes it was resolved from, the strongest first: the theme itself, then its bases. */
  chain: ScopedTheme[]
  /**
   * For each value of `theme`, by its JSON Pointer (`/documentStyles/color`,
   * `/blockStylePresets/heading/styles/color`), the index in `chain` of the theme that set it. A
   * `fontFamily` reference is read in that theme's scope.
   */
  sources: Record<string, number>
}

/** `resolved`, or null with every finding that says why, and `unavailable` when the catalog of a base is not at hand. */
export interface ThemeBaseResolution {
  resolved: ResolvedThemeBases | null
  findings: ThemeBaseFinding[]
  unavailable: boolean
}

type Styles = Record<string, unknown>
type Presets = Record<string, BlockStylePreset>
type PageSettings = NonNullable<ThemeResource['pageSettings']>
type Margins = NonNullable<PageSettings['margins']>

const catalogId = (catalog: ThemeCatalog) => JSON.stringify([catalog.registry, catalog.namespace, catalog.key, catalog.version ?? null])
const identityOf = (theme: ScopedTheme) => `${catalogId(theme.scope.catalog)}|${theme.resource.key}`
const escape = (key: string) => key.replaceAll('~', '~0').replaceAll('/', '~1')
const orUndefined = <T extends object>(value: T): T | undefined => (Object.keys(value).length > 0 ? value : undefined)

/** Sets an own member whatever its name, `__proto__` included. */
const put = (into: object, key: string, value: unknown) =>
  Object.defineProperty(into, key, { value, enumerable: true, configurable: true, writable: true })

/** The shorthands of the style registry, and the per-side keys each one covers. */
const SHORTHANDS = new Map(['margin', 'padding', 'border'].map((name) => [name, ['Top', 'Right', 'Bottom', 'Left'].map((side) => `${name}${side}`)]))

/** `theme` with everything it inherits from its bases, or why it cannot be resolved. */
export function resolveThemeBases(theme: ScopedTheme): ThemeBaseResolution {
  // Weakest first: a theme comes after all its bases, and those in the order it names them.
  const order: ScopedTheme[] = []
  const path = new Set<string>()
  const done = new Set<string>()
  const findings: ThemeBaseFinding[] = []
  let unavailable = false

  /** False when there are too many themes, so that the search stops. */
  const visit = (current: ScopedTheme): boolean => {
    const own = identityOf(current)
    path.add(own)
    for (const base of current.resource.inheritsFrom ?? []) {
      const refused = (code: string, message: string) =>
        findings.push({ code, catalog: current.scope.catalog, theme: current.resource.key, message })
      const alias = base.catalogKey ?? null
      const label = alias === null ? base.key : `${alias}/${base.key}`
      const lookup = current.scope.find(alias, base.key)
      if (lookup.kind === 'missing') refused(THEME_BASE_FINDING_CODES.BASE_MISSING, `base theme '${label}' does not exist`)
      else if (lookup.kind === 'undeclaredAlias') refused(THEME_BASE_FINDING_CODES.ALIAS_UNDECLARED, `catalog alias '${alias}' is not declared`)
      else if (lookup.kind === 'unavailable') unavailable = true
      else {
        const identity = identityOf(lookup.theme)
        if (path.has(identity)) {
          refused(THEME_BASE_FINDING_CODES.BASE_CYCLE, `theme '${current.resource.key}' inherits from itself through '${label}'`)
          continue
        }
        // A base reached twice counts once, below every theme that inherits from it.
        if (done.has(identity)) continue
        if (path.size + done.size === MAX_THEMES) {
          refused(
            THEME_BASE_FINDING_CODES.TOO_MANY_BASES,
            `theme '${theme.resource.key}' and the themes it inherits from are more than ${MAX_THEMES} themes`,
          )
          return false
        }
        if (!visit(lookup.theme)) return false
      }
    }
    path.delete(own)
    done.add(own)
    order.push(current)
    return true
  }
  visit(theme)
  const resolved = findings.length === 0 && !unavailable ? merge(order.reverse()) : null
  return { resolved, findings, unavailable }
}

function merge(chain: ScopedTheme[]): ResolvedThemeBases {
  const sources: Record<string, number> = {}
  const documentStyles: Styles = {}
  const defaultBlockStyles: Styles = {}
  const presets: Presets = {}
  let pageSettings: PageSettings | undefined
  let spacingUnit: number | undefined
  // From the weakest base up, so that what a theme sets replaces what it inherits.
  for (let index = chain.length - 1; index >= 0; index--) {
    const theme = chain[index]!.resource
    overlayStyles(documentStyles, theme.documentStyles, '/documentStyles', index, sources)
    overlayStyles(defaultBlockStyles, theme.defaultBlockStyles, '/defaultBlockStyles', index, sources)
    for (const [key, preset] of Object.entries(theme.blockStylePresets ?? {})) {
      const pointer = `/blockStylePresets/${escape(key)}`
      const inherited = Object.hasOwn(presets, key) ? presets[key] : undefined
      const styles: Styles = { ...inherited?.styles }
      overlayStyles(styles, preset.styles, `${pointer}/styles`, index, sources)
      sources[`${pointer}/label`] = index
      // An empty list says "every type", so only a missing one inherits.
      const applicableTo = preset.applicableTo ?? inherited?.applicableTo
      if (preset.applicableTo != null) sources[`${pointer}/applicableTo`] = index
      put(presets, key, { label: preset.label, styles, ...(applicableTo != null && { applicableTo }) })
    }
    if (theme.pageSettings) pageSettings = overlayPageSettings(pageSettings, theme.pageSettings, index, sources)
    if (theme.spacingUnit != null) {
      spacingUnit = theme.spacingUnit
      sources['/spacingUnit'] = index
    }
  }
  const { inheritsFrom: _, documentStyles: _d, defaultBlockStyles: _b, blockStylePresets: _p, pageSettings: _s, spacingUnit: _u, ...own } = chain[0]!.resource
  const inheritable = {
    documentStyles: orUndefined(documentStyles),
    pageSettings,
    blockStylePresets: orUndefined(presets),
    spacingUnit,
    defaultBlockStyles: orUndefined(defaultBlockStyles),
  }
  const theme = { ...own, ...Object.fromEntries(Object.entries(inheritable).filter(([, value]) => value !== undefined)) } as ThemeResource
  return { theme, chain, sources }
}

/** Puts `styles` over `into`, per key. A null value sets nothing. */
function overlayStyles(into: Styles, styles: object | null | undefined, pointer: string, index: number, sources: Record<string, number>) {
  const own = Object.entries(styles ?? {}).filter(([, value]) => value != null)
  // A side beats a shorthand within one map, so an inherited side would beat the shorthand that
  // replaces it: a shorthand takes the sides it covers with it.
  for (const [key] of own) {
    for (const side of SHORTHANDS.get(key) ?? []) {
      delete into[side]
      delete sources[`${pointer}/${side}`]
    }
  }
  for (const [key, value] of own) {
    put(into, key, value)
    sources[`${pointer}/${escape(key)}`] = index
  }
}

/**
 * `own` over `inherited`: a theme that sets page settings decides the paper, because `format` and
 * `orientation` read as A4 portrait when they are left out; what else it leaves out is inherited.
 */
function overlayPageSettings(inherited: PageSettings | undefined, own: PageSettings, index: number, sources: Record<string, number>): PageSettings {
  const margins: Margins = {}
  for (const side of ['top', 'right', 'bottom', 'left'] as const) {
    const value = own.margins?.[side]
    if (value != null) sources[`/pageSettings/margins/${side}`] = index
    const effective = value ?? inherited?.margins?.[side]
    if (effective != null) margins[side] = effective
  }
  if (own.backgroundColor != null) sources['/pageSettings/backgroundColor'] = index
  const backgroundColor = own.backgroundColor ?? inherited?.backgroundColor
  sources['/pageSettings/format'] = index
  sources['/pageSettings/orientation'] = index
  return {
    format: own.format ?? 'A4',
    orientation: own.orientation ?? 'portrait',
    ...(Object.keys(margins).length > 0 && { margins }),
    ...(backgroundColor != null && { backgroundColor }),
  }
}
