// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// The `$ref`s and example references of a schema (contract ADR 0009 parts 1a and 3), as the Kotlin
// `SchemaReferences` reads them.

/** A JSON object read as a schema. */
export type SchemaObject = { [keyword: string]: unknown }

/** The scheme and type every data type reference starts with. */
export const DATA_TYPE_REFERENCE_PREFIX = 'epistola:dataType/'

/** A property name no schema may declare: it marks an example reference in data (part 1a). */
export const EXAMPLE_KEYWORD = '$epistolaExample'

/** The built-in schemas (part 3a): preloaded, never fetched, matched by exact id. */
export const BUILT_IN_SCHEMA_IDS = [
  'https://epistola.app/schemas/richtext-inline-v1.json',
  'https://epistola.app/schemas/richtext-block-v1.json',
  'https://epistola.app/schemas/richtext-block-v2.json',
] as const

const KEY_PATTERN = /^[a-z0-9]+(-[a-z0-9]+)*$/
const ALIAS_PATTERN = /^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/
export const DATA_KEYWORDS = new Set(['const', 'enum', 'default', 'examples'])
export const NAME_MAPS = new Set(['properties', 'patternProperties', '$defs', 'definitions', 'dependentSchemas'])

const isKey = (value: string) => value.length >= 3 && value.length <= 50 && KEY_PATTERN.test(value)
const isAlias = (value: string) => value.length >= 3 && value.length <= 50 && ALIAS_PATTERN.test(value)
export const isObject = (value: unknown): value is SchemaObject => typeof value === 'object' && value !== null && !Array.isArray(value)

/** What one `$ref` refers to (part 3). */
export type SchemaReference =
  | { kind: 'local'; raw: string }
  | { kind: 'dataType'; raw: string; alias: string | null; key: string }
  | { kind: 'builtIn'; raw: string }
  | { kind: 'refused'; raw: string; reason: 'external' | 'fragment' | 'invalid' }

/** A `$ref` found in a schema, at `pointer` (the JSON Pointer of the `$ref` member itself). */
export interface LocatedSchemaReference {
  pointer: string
  reference: SchemaReference
}

/** Escapes one JSON Pointer segment (RFC 6901). */
export function escapePointerSegment(segment: string): string {
  return segment.replaceAll('~', '~0').replaceAll('/', '~1')
}

function parseDataTypePath(rest: string): [string | null, string] | null {
  const parts = rest.split('/')
  if (parts.length === 1) return isKey(parts[0]) ? [null, parts[0]] : null
  if (parts.length === 2) return isAlias(parts[0]) && isKey(parts[1]) ? [parts[0], parts[1]] : null
  return null
}

/** Parses one `$ref` value. */
export function parseSchemaReference(ref: string): SchemaReference {
  if (ref.startsWith('#')) return { kind: 'local', raw: ref }
  if ((BUILT_IN_SCHEMA_IDS as readonly string[]).includes(ref)) return { kind: 'builtIn', raw: ref }
  if (!ref.startsWith('epistola:')) return { kind: 'refused', raw: ref, reason: 'external' }
  if (!ref.startsWith(DATA_TYPE_REFERENCE_PREFIX)) return { kind: 'refused', raw: ref, reason: 'invalid' }
  const rest = ref.slice(DATA_TYPE_REFERENCE_PREFIX.length)
  if (rest.includes('#')) return { kind: 'refused', raw: ref, reason: 'fragment' }
  const parsed = parseDataTypePath(rest)
  return parsed ? { kind: 'dataType', raw: ref, alias: parsed[0], key: parsed[1] } : { kind: 'refused', raw: ref, reason: 'invalid' }
}

/** The reference to data type `key`, in the same catalog when `alias` is null. */
export function dataTypeReference(alias: string | null, key: string): string {
  return alias === null ? `${DATA_TYPE_REFERENCE_PREFIX}${key}` : `${DATA_TYPE_REFERENCE_PREFIX}${alias}/${key}`
}

export function walkSchema(node: SchemaObject, pointer: string, visit: (pointer: string, node: SchemaObject) => void): void {
  visit(pointer, node)
  for (const [keyword, value] of Object.entries(node)) {
    if (DATA_KEYWORDS.has(keyword) || keyword === '$ref') continue
    const at = `${pointer}/${escapePointerSegment(keyword)}`
    if (NAME_MAPS.has(keyword) && isObject(value)) {
      for (const [name, sub] of Object.entries(value)) {
        if (isObject(sub)) walkSchema(sub, `${at}/${escapePointerSegment(name)}`, visit)
      }
      continue
    }
    walkValue(value, at, visit)
  }
}

function walkValue(value: unknown, pointer: string, visit: (pointer: string, node: SchemaObject) => void): void {
  if (isObject(value)) walkSchema(value, pointer, visit)
  else if (Array.isArray(value)) value.forEach((item, index) => walkValue(item, `${pointer}/${index}`, visit))
}

/**
 * Every `$ref` in `schema`, in document order. Values of `const`, `enum`, `default` and `examples` are
 * data, and the keys of `properties`, `$defs` and the like are names, so neither is a reference.
 */
export function findSchemaReferences(schema: SchemaObject): LocatedSchemaReference[] {
  const found: LocatedSchemaReference[] = []
  walkSchema(schema, '', (pointer, node) => {
    if (typeof node.$ref === 'string') found.push({ pointer: `${pointer}/$ref`, reference: parseSchemaReference(node.$ref) })
  })
  return found
}

/**
 * Every place `schema` uses the example keyword, which only a data example may (part 1a), each with
 * why: a property named so, and the keyword anywhere in a const, enum, default or examples value.
 */
export function reservedKeywordUses(schema: SchemaObject): Array<[string, string]> {
  const found: Array<[string, string]> = []
  walkSchema(schema, '', (pointer, node) => {
    if (isObject(node.properties) && EXAMPLE_KEYWORD in node.properties) {
      found.push([`${pointer}/properties/${escapePointerSegment(EXAMPLE_KEYWORD)}`, `no property may be named ${EXAMPLE_KEYWORD}: it marks an example reference`])
    }
    for (const keyword of DATA_KEYWORDS) {
      if (!(keyword in node)) continue
      keywordIn(node[keyword], `${pointer}/${escapePointerSegment(keyword)}`, (at) => {
        found.push([at, `a schema's ${keyword} may not hold ${EXAMPLE_KEYWORD}: only a data example takes a value from another`])
      })
    }
  })
  return found
}

function keywordIn(value: unknown, pointer: string, found: (pointer: string) => void): void {
  if (Array.isArray(value)) {
    value.forEach((child, index) => keywordIn(child, `${pointer}/${index}`, found))
  } else if (isObject(value)) {
    if (EXAMPLE_KEYWORD in value) found(pointer)
    for (const [name, child] of Object.entries(value)) keywordIn(child, `${pointer}/${escapePointerSegment(name)}`, found)
  }
}

/** An example reference (part 1a): `epistola:dataType/[{alias}/]{key}#{exampleKey}`. */
export interface ExampleReference {
  raw: string
  alias: string | null
  key: string
  exampleKey: string
}

/** Parses one `$epistolaExample` value, or null when it is not one. */
export function parseExampleReference(value: string): ExampleReference | null {
  if (!value.startsWith(DATA_TYPE_REFERENCE_PREFIX)) return null
  const rest = value.slice(DATA_TYPE_REFERENCE_PREFIX.length)
  const hash = rest.indexOf('#')
  if (hash < 0) return null
  const exampleKey = rest.slice(hash + 1)
  if (!isKey(exampleKey)) return null
  const parsed = parseDataTypePath(rest.slice(0, hash))
  return parsed ? { raw: value, alias: parsed[0], key: parsed[1], exampleKey } : null
}

/** The reference `value` is, when it is an object whose only member is `$epistolaExample`; else null. */
export function exampleReferenceOf(value: unknown): ExampleReference | null {
  if (!isObject(value) || Object.keys(value).length !== 1) return null
  const raw = value[EXAMPLE_KEYWORD]
  return typeof raw === 'string' ? parseExampleReference(raw) : null
}

/** A copy of `node` without `keys`. */
export function without(node: SchemaObject, ...keys: string[]): SchemaObject {
  const out: SchemaObject = {}
  for (const [key, value] of Object.entries(node)) if (!keys.includes(key)) out[key] = value
  return out
}
