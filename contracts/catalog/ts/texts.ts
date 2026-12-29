// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

import type { TextOffer } from '../generated/text-offer.js'
import { CATALOG_ALIAS_PATTERN, MIN_CATALOG_ALIAS_LENGTH, MAX_CATALOG_ALIAS_LENGTH, CATALOG_RESOURCE_KEY_PATTERN, MIN_CATALOG_RESOURCE_KEY_LENGTH, MAX_CATALOG_RESOURCE_KEY_LENGTH } from './index.js'

/** Limits of text-offer-v1.json, held equal to Kotlin and the schema by shared fixtures. */
export const MAX_TEXT_SOURCES = 20
export const MAX_TEXT_SOURCE_TAGS = 50
export const MAX_TEXT_SOURCE_KEYS = 500
export const MAX_TEXT_SOURCE_TAG_LENGTH = 50

/**
 * Which expressions a rich-text field's value may hold, from least to most. The field's mode is the
 * most a request may ask for.
 */
export const TEXT_EXPRESSION_MODES = ['none', 'texts', 'any'] as const
export type TextExpressionMode = (typeof TEXT_EXPRESSION_MODES)[number]

/** [requested] when [ceiling] allows it, else null; undefined keeps the ceiling. */
export function narrowTextExpressions(ceiling: TextExpressionMode, requested?: TextExpressionMode): TextExpressionMode | null {
  if (requested === undefined) return ceiling
  return TEXT_EXPRESSION_MODES.indexOf(requested) <= TEXT_EXPRESSION_MODES.indexOf(ceiling) ? requested : null
}

function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

/** Shape errors in x-epistola-texts. Catalog resolution and text eligibility remain server concerns. */
export function textOfferProblems(raw: unknown): string[] {
  const problems: string[] = []
  if (!object(raw)) return ['an offer is an object with sources']
  if (Object.keys(raw).some((key) => key !== 'sources' && key !== 'expressions')) problems.push('an offer has only sources and expressions')
  if ('expressions' in raw && !(TEXT_EXPRESSION_MODES as readonly unknown[]).includes(raw.expressions)) problems.push('expressions is none, texts or any')
  if (!Array.isArray(raw.sources) || raw.sources.length === 0 || raw.sources.length > MAX_TEXT_SOURCES) {
    return [...problems, `sources lists 1 to ${MAX_TEXT_SOURCES} sources`]
  }
  const seen = new Set<string>()
  for (const source of raw.sources) {
    if (!object(source)) { problems.push('a source is an object'); continue }
    if (Object.keys(source).some((key) => !['catalog', 'tags', 'texts'].includes(key))) problems.push('unknown source member')
    const alias = source.catalog
    if ('catalog' in source && alias !== '*' && (typeof alias !== 'string' || alias.length < MIN_CATALOG_ALIAS_LENGTH || alias.length > MAX_CATALOG_ALIAS_LENGTH || !new RegExp(CATALOG_ALIAS_PATTERN).test(alias))) problems.push('catalog is a declared alias')
    for (const member of ['tags', 'texts'] as const) {
      if (!(member in source)) continue
      const values = source[member]
      const max = member === 'tags' ? MAX_TEXT_SOURCE_TAGS : MAX_TEXT_SOURCE_KEYS
      if (!Array.isArray(values) || values.length === 0 || values.length > max) { problems.push(`${member} lists 1 to ${max} entries`); continue }
      if (new Set(values).size !== values.length) problems.push(`${member} has a duplicate`)
      for (const value of values) {
        if (typeof value !== 'string') { problems.push(`${member} lists strings`); continue }
        if (member === 'tags' ? value.trim().length === 0 || [...value].length > MAX_TEXT_SOURCE_TAG_LENGTH : value.length < MIN_CATALOG_RESOURCE_KEY_LENGTH || value.length > MAX_CATALOG_RESOURCE_KEY_LENGTH || !new RegExp(CATALOG_RESOURCE_KEY_PATTERN).test(value)) problems.push(`invalid ${member} entry`)
      }
    }
    // JSON object member order does not change a source's identity; array order does.
    const identity = JSON.stringify(Object.fromEntries(Object.entries(source).sort(([a], [b]) => a.localeCompare(b))))
    if (seen.has(identity)) problems.push('a source is repeated')
    seen.add(identity)
  }
  return problems
}

/** Match a validated offer against a reachable candidate. The server limits wildcard candidates to own and declared catalogs, and resolves compatibility and wording. */
export function textOfferTakes(offer: TextOffer, catalog: string | null, key: string, tags: readonly string[]): boolean {
  return offer.sources.some((source) => (source.catalog === '*' || (source.catalog ?? null) === catalog) && (
    (!source.tags && !source.texts) || source.texts?.includes(key) || source.tags?.some((tag) => tags.includes(tag))
  ))
}

/** Conservative policy inclusion, independent of the current catalog's contents. */
export function textOfferCovers(next: TextOffer, previous: TextOffer): boolean {
  return previous.sources.every((old) => {
    const covering = next.sources.filter((source) => source.catalog === '*' || (source.catalog ?? null) === (old.catalog ?? null))
    const unrestricted = covering.some((source) => !source.texts && !source.tags)
    if (!old.texts && !old.tags) return unrestricted
    return unrestricted || ((old.texts ?? []).every((key) => covering.some((source) => source.texts?.includes(key))) && (old.tags ?? []).every((tag) => covering.some((source) => source.tags?.includes(tag))))
  })
}
