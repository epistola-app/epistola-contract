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
export const MAX_TEXT_ROLE_BINDINGS = 50
export const MAX_TEXT_ROLE_BINDING_LENGTH = 1000
export const TEXT_ROLE_NAME_PATTERN = '^[a-z0-9]+(-[a-z0-9]+)*$'
export const MAX_TEXT_ROLE_NAME_LENGTH = 50

function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

/**
 * Shape errors in x-epistola-texts. Catalog resolution, text eligibility and whether a role binding
 * can be read as JSONata remain server concerns.
 */
export function textOfferProblems(raw: unknown): string[] {
  const problems: string[] = []
  if (!object(raw)) return ['an offer is an object with sources']
  if (Object.keys(raw).some((key) => key !== 'sources' && key !== 'roles')) problems.push('an offer has only sources and roles')
  if ('roles' in raw) problems.push(...roleBindingProblems(raw.roles))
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

/** Shape errors in an offer's roles: role names bound to expressions of 1 to 1000 characters. */
function roleBindingProblems(roles: unknown): string[] {
  if (!object(roles)) return ['roles maps role names to expressions']
  const problems: string[] = []
  const names = Object.keys(roles)
  if (names.length > MAX_TEXT_ROLE_BINDINGS) problems.push(`roles binds at most ${MAX_TEXT_ROLE_BINDINGS} roles`)
  for (const name of names) {
    if (name.length > MAX_TEXT_ROLE_NAME_LENGTH || !new RegExp(TEXT_ROLE_NAME_PATTERN).test(name)) problems.push(`'${name}' is not a role name`)
    const binding = roles[name]
    if (typeof binding !== 'string' || binding.length === 0 || binding.length > MAX_TEXT_ROLE_BINDING_LENGTH) problems.push(`roles.${name} is an expression of 1 to ${MAX_TEXT_ROLE_BINDING_LENGTH} characters`)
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
