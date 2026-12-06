// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Reading a schema that may include data types (wire v9, contract ADR 0009): checking its references,
// bundling it, reading its fields, and resolving examples. It mirrors the Kotlin module's
// `app.epistola.catalog.schema` package; the cases in `fixtures/v1/data-types/` hold both to the same
// results (`scripts/check-data-types.mjs`).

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
] as const

const KEY_PATTERN = /^[a-z0-9]+(-[a-z0-9]+)*$/
const ALIAS_PATTERN = /^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/
const DATA_KEYWORDS = new Set(['const', 'enum', 'default', 'examples'])
const NAME_MAPS = new Set(['properties', 'patternProperties', '$defs', 'definitions', 'dependentSchemas'])
const ANNOTATIONS = new Set(['title', 'description', 'default', 'examples', 'deprecated', 'readOnly', 'writeOnly', '$comment'])
const DOCUMENT_KEYWORDS = ['$schema', '$id', '$defs', 'definitions']

const isKey = (value: string) => value.length >= 3 && value.length <= 50 && KEY_PATTERN.test(value)
const isAlias = (value: string) => value.length >= 3 && value.length <= 50 && ALIAS_PATTERN.test(value)
const isObject = (value: unknown): value is SchemaObject => typeof value === 'object' && value !== null && !Array.isArray(value)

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

function walkSchema(node: SchemaObject, pointer: string, visit: (pointer: string, node: SchemaObject) => void): void {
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
function reservedKeywordUses(schema: SchemaObject): Array<[string, string]> {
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

/** The catalog version that holds a data type (part 8 names a bundled data type by it). */
export interface DataTypeCatalog {
  registry: string | null
  namespace: string | null
  key: string
  version?: string | null
}

/** A data type, as far as resolving reads it. */
export interface DataTypeLike {
  key: string
  schema: SchemaObject
  dataExamples?: { key: string; name: string; data: unknown }[] | null
}

/** A data type with the scope its own references resolve in: its own catalog's (part 4). */
export interface ScopedDataType {
  resource: DataTypeLike
  scope: DataTypeScope
}

export type DataTypeLookup =
  | { kind: 'found'; dataType: ScopedDataType }
  | { kind: 'missing' }
  | { kind: 'undeclaredAlias' }
  | { kind: 'unavailable' }

/** Where the references of one document resolve: the version of the catalog that holds it (part 4). */
export interface DataTypeScope {
  catalog: DataTypeCatalog
  find(alias: string | null, key: string): DataTypeLookup
}

export type DataTypeDependency = { kind: 'declared'; scope: DataTypeScope } | { kind: 'undeclared' } | { kind: 'unavailable' }

/**
 * The scope of `catalog`, holding `dataTypes` by key, each alias resolved by `dependency`. An alias
 * naming the catalog's own key is not the catalog itself: content names its own catalog by naming no
 * alias (contract ADR 0003).
 */
export function dataTypeScope(
  catalog: DataTypeCatalog,
  dataTypes: Record<string, DataTypeLike>,
  dependency: (alias: string) => DataTypeDependency = () => ({ kind: 'undeclared' }),
): DataTypeScope {
  const scope: DataTypeScope = {
    catalog,
    find(alias, key) {
      if (alias === null) {
        const resource = Object.hasOwn(dataTypes, key) ? dataTypes[key] : undefined
        return resource ? { kind: 'found', dataType: { resource, scope } } : { kind: 'missing' }
      }
      const declared = dependency(alias)
      if (declared.kind === 'declared') return declared.scope.find(null, key)
      return declared.kind === 'undeclared' ? { kind: 'undeclaredAlias' } : { kind: 'unavailable' }
    },
  }
  return scope
}

const catalogId = (catalog: DataTypeCatalog) => `${catalog.registry}|${catalog.namespace}|${catalog.key}|${catalog.version ?? null}`
const identityOf = (dataType: ScopedDataType) => `${catalogId(dataType.scope.catalog)}|${dataType.resource.key}`

/** A problem with a schema's or an example's references, at `pointer` in the document checked. */
export interface SchemaFinding {
  code: string
  pointer: string
  message: string
}

/** Stable codes of schema findings (contract ADR 0009 parts 1a, 3 and 6). */
export const SCHEMA_FINDING_CODES = {
  REFERENCE_EXTERNAL: 'CATALOG_SCHEMA_REFERENCE_EXTERNAL',
  REFERENCE_FRAGMENT: 'CATALOG_SCHEMA_REFERENCE_FRAGMENT',
  REFERENCE_INVALID: 'CATALOG_SCHEMA_REFERENCE_INVALID',
  DATA_TYPE_MISSING: 'CATALOG_DATA_TYPE_MISSING',
  ALIAS_UNDECLARED: 'CATALOG_DEPENDENCY_CATALOG_UNDECLARED',
  DATA_TYPE_CYCLE: 'CATALOG_DATA_TYPE_CYCLE',
  PROPERTY_RESERVED: 'CATALOG_SCHEMA_PROPERTY_RESERVED',
  DATA_TYPE_ID_PRESENT: 'CATALOG_DATA_TYPE_ID_PRESENT',
  DIALECT_UNSUPPORTED: 'CATALOG_SCHEMA_DIALECT_UNSUPPORTED',
  KEYWORD_CHANGES_MEANING: 'CATALOG_SCHEMA_KEYWORD_CHANGES_MEANING',
  EXAMPLE_REFERENCE_INVALID: 'CATALOG_DATA_EXAMPLE_REFERENCE_INVALID',
  EXAMPLE_MISSING: 'CATALOG_DATA_EXAMPLE_MISSING',
  EXAMPLE_CYCLE: 'CATALOG_DATA_EXAMPLE_CYCLE',
} as const

const C = SCHEMA_FINDING_CODES

/** How JSON Schema 2020-12 is named, with or without its empty fragment: the one dialect a schema with data types may declare (part 2). */
export const SCHEMA_DIALECTS: readonly string[] = ['https://json-schema.org/draft/2020-12/schema', 'https://json-schema.org/draft/2020-12/schema#']

/**
 * Whether [schema] includes a data type: such a schema, like a data type itself, is judged in JSON
 * Schema 2020-12 with its formats checked (part 2), where a schema without one keeps its dialect's
 * own behaviour.
 */
export function includesDataType(schema: SchemaObject): boolean {
  return findSchemaReferences(schema).some((located) => located.reference.kind === 'dataType')
}

/**
 * Whether a contract's formats are checked: always when `schema` includes a data type, so a data type
 * means the same wherever it is used; otherwise as its template's `checkFormats` says, and when that
 * is missing as the schema's dialect has it (`formatsCheckedByDefault`; contract ADR 0009 part 2).
 */
export function checksFormats(checkFormats: boolean | null | undefined, schema: SchemaObject): boolean {
  return includesDataType(schema) || (checkFormats ?? formatsCheckedByDefault(schema))
}

function refusedFinding(pointer: string, reference: Extract<SchemaReference, { kind: 'refused' }>): SchemaFinding {
  switch (reference.reason) {
    case 'external':
      return {
        code: C.REFERENCE_EXTERNAL,
        pointer,
        message: `'${reference.raw}' is not allowed: a reference names a data type (epistola:dataType/…), a built-in schema or a location in the same schema, and nothing is fetched`,
      }
    case 'fragment':
      return { code: C.REFERENCE_FRAGMENT, pointer, message: `'${reference.raw}' refers into a data type: a reference names a whole data type` }
    case 'invalid':
      return { code: C.REFERENCE_INVALID, pointer, message: `'${reference.raw}' is not a data type reference epistola:dataType/[{alias}/]{key}` }
  }
}

const missingFinding = (pointer: string, raw: string): SchemaFinding => ({ code: C.DATA_TYPE_MISSING, pointer, message: `data type '${raw}' does not exist` })
const undeclaredFinding = (pointer: string, alias: string | null): SchemaFinding => ({ code: C.ALIAS_UNDECLARED, pointer, message: `catalog alias '${alias}' is not declared` })

function hasCycle(dataType: ScopedDataType, path: string[], acyclic: Set<string>): boolean {
  const identity = identityOf(dataType)
  if (path.includes(identity)) return true
  if (acyclic.has(identity)) return false
  const next = [...path, identity]
  for (const located of findSchemaReferences(dataType.resource.schema)) {
    const reference = located.reference
    if (reference.kind !== 'dataType') continue
    const lookup = dataType.scope.find(reference.alias, reference.key)
    if (lookup.kind === 'found' && hasCycle(lookup.dataType, next, acyclic)) return true
  }
  acyclic.add(identity)
  return false
}

/**
 * The problems with `schema`'s references, resolved in `scope`. `self` is the key of the data type
 * `schema` belongs to, when it is one, so that a reference back to it is a cycle. A reference whose
 * catalog's content is not at hand is not a problem.
 */
export function checkSchemaReferences(schema: SchemaObject, scope: DataTypeScope, self: string | null = null): SchemaFinding[] {
  const findings: SchemaFinding[] = []
  if (self !== null && '$id' in schema) {
    findings.push({ code: C.DATA_TYPE_ID_PRESENT, pointer: '/$id', message: "a data type's schema has no $id: its identity is where it sits" })
  }
  const references = findSchemaReferences(schema)
  if (self !== null || references.some((located) => located.reference.kind === 'dataType')) {
    const dialect = schema.$schema
    if (dialect !== undefined && dialect !== null && !SCHEMA_DIALECTS.includes(dialect as string)) {
      findings.push({ code: C.DIALECT_UNSUPPORTED, pointer: '/$schema', message: `a data type, and a schema including one, is JSON Schema 2020-12, not '${String(dialect)}'` })
    }
  }
  const acyclic = new Set<string>()
  const start = self === null ? [] : [`${catalogId(scope.catalog)}|${self}`]
  for (const located of references) {
    const reference = located.reference
    if (reference.kind === 'refused') findings.push(refusedFinding(located.pointer, reference))
    else if (reference.kind === 'dataType') {
      const lookup = scope.find(reference.alias, reference.key)
      if (lookup.kind === 'found') {
        if (hasCycle(lookup.dataType, start, acyclic)) findings.push({ code: C.DATA_TYPE_CYCLE, pointer: located.pointer, message: `data type '${reference.raw}' includes itself` })
      } else if (lookup.kind === 'missing') findings.push(missingFinding(located.pointer, reference.raw))
      else if (lookup.kind === 'undeclaredAlias') findings.push(undeclaredFinding(located.pointer, reference.alias))
    }
  }
  for (const [pointer, message] of reservedKeywordUses(schema)) {
    findings.push({ code: C.PROPERTY_RESERVED, pointer, message })
  }
  return findings
}

/** A bundled schema, or why it could not be built (part 8). */
export interface BundleResult {
  schema: SchemaObject | null
  findings: SchemaFinding[]
  unavailable: string[]
}

/** The name a built-in schema takes in a bundle's `$defs`: its id's file name without `.json`. */
export function builtInSchemaName(id: string): string {
  return id.slice(id.lastIndexOf('/') + 1).replace(/\.json$/, '')
}

function without(node: SchemaObject, ...keys: string[]): SchemaObject {
  const out: SchemaObject = {}
  for (const [key, value] of Object.entries(node)) if (!keys.includes(key)) out[key] = value
  return out
}

function rewrite(node: SchemaObject, map: (ref: string) => string): SchemaObject {
  const out: SchemaObject = {}
  for (const [keyword, value] of Object.entries(node)) {
    if (keyword === '$ref' && typeof value === 'string') out[keyword] = map(value)
    else if (DATA_KEYWORDS.has(keyword)) out[keyword] = value
    else if (NAME_MAPS.has(keyword) && isObject(value)) {
      const names: SchemaObject = {}
      for (const [name, sub] of Object.entries(value)) names[name] = isObject(sub) ? rewrite(sub, map) : sub
      out[keyword] = names
    } else out[keyword] = rewriteValue(value, map)
  }
  return out
}

function rewriteValue(value: unknown, map: (ref: string) => string): unknown {
  if (isObject(value)) return rewrite(value, map)
  if (Array.isArray(value)) return value.map((item) => rewriteValue(item, map))
  return value
}

function collect(
  schema: SchemaObject,
  scope: DataTypeScope,
  reached: Map<string, ScopedDataType>,
  builtInsUsed: Set<string>,
  unavailable: string[],
): void {
  for (const located of findSchemaReferences(schema)) {
    const reference = located.reference
    if (reference.kind === 'builtIn') builtInsUsed.add(reference.raw)
    else if (reference.kind === 'dataType') {
      const lookup = scope.find(reference.alias, reference.key)
      if (lookup.kind === 'found') {
        const identity = identityOf(lookup.dataType)
        if (!reached.has(identity)) {
          reached.set(identity, lookup.dataType)
          collect(lookup.dataType.resource.schema, lookup.dataType.scope, reached, builtInsUsed, unavailable)
        }
      } else unavailable.push(reference.raw)
    }
  }
}

function bundleNames(reached: Map<string, ScopedDataType>, own: DataTypeCatalog, taken: string[]): Map<string, string> {
  const reserved = new Set(taken)
  const base = (d: ScopedDataType) => (catalogId(d.scope.catalog) === catalogId(own) ? d.resource.key : `${d.scope.catalog.key}.${d.resource.key}`)
  const qualified = (d: ScopedDataType) => `${d.scope.catalog.namespace ?? d.scope.catalog.key}.${d.scope.catalog.key}.${d.resource.key}`
  const versioned = (d: ScopedDataType) => `${qualified(d)}@${d.scope.catalog.version ?? 'unversioned'}`
  const groupBy = (entries: [string, string][]) => {
    const groups = new Map<string, string[]>()
    for (const [identity, name] of entries) groups.set(name, [...(groups.get(name) ?? []), identity])
    return groups
  }

  const names = new Map<string, string>()
  for (const [name, group] of groupBy([...reached].map(([identity, d]) => [identity, base(d)]))) {
    if (group.length === 1 && !reserved.has(name)) names.set(group[0], name)
    else group.forEach((identity) => names.set(identity, qualified(reached.get(identity)!)))
  }
  for (const [name, group] of groupBy([...names])) {
    if (group.length > 1 || reserved.has(name)) group.forEach((identity) => names.set(identity, versioned(reached.get(identity)!)))
  }
  for (const [name, group] of groupBy([...names])) {
    if (group.length > 1) group.forEach((identity, index) => names.set(identity, `${name}~${index + 1}`))
  }
  return names
}

/**
 * `schema` bundled into one self-contained document (part 8): each data type and built-in schema it
 * reaches copied once into `$defs`, every reference rewritten to it, no `$id`. `builtIns` holds the
 * built-in schemas by id (the package's `schemas/richtext-*-v1.json`), needed only when the schema
 * uses one.
 */
export function bundleSchema(schema: SchemaObject, scope: DataTypeScope, builtIns: Record<string, SchemaObject> = {}): BundleResult {
  const findings = checkSchemaReferences(schema, scope)
  if (findings.length > 0) return { schema: null, findings, unavailable: [] }
  const reached = new Map<string, ScopedDataType>()
  const builtInsUsed = new Set<string>()
  const unavailable: string[] = []
  collect(schema, scope, reached, builtInsUsed, unavailable)
  if (unavailable.length > 0) return { schema: null, findings: [], unavailable: [...new Set(unavailable)] }

  const ownDefs = isObject(schema.$defs) ? schema.$defs : {}
  const builtInNames = new Map([...builtInsUsed].map((id) => [id, builtInSchemaName(id)]))
  const names = bundleNames(reached, scope.catalog, [...Object.keys(ownDefs), ...builtInNames.values()])

  const target = (raw: string, from: DataTypeScope): string | null => {
    const reference = parseSchemaReference(raw)
    if (reference.kind === 'dataType') {
      const lookup = from.find(reference.alias, reference.key)
      return lookup.kind === 'found' ? `#/$defs/${escapePointerSegment(names.get(identityOf(lookup.dataType))!)}` : null
    }
    if (reference.kind === 'builtIn') return `#/$defs/${escapePointerSegment(builtInNames.get(raw)!)}`
    return null
  }
  const inside = (name: string, raw: string) => `#/$defs/${escapePointerSegment(name)}${raw.slice(1)}`

  const root = rewrite(without(schema, '$id'), (raw) => target(raw, scope) ?? raw)
  const defs: SchemaObject = isObject(root.$defs) ? { ...root.$defs } : {}
  for (const [identity, dataType] of reached) {
    const name = names.get(identity)!
    defs[name] = rewrite(without(dataType.resource.schema, '$id'), (raw) => (raw.startsWith('#') ? inside(name, raw) : (target(raw, dataType.scope) ?? raw)))
  }
  for (const [id, name] of builtInNames) {
    const builtIn = builtIns[id]
    if (!builtIn) throw new Error(`built-in schema ${id} was not given`)
    defs[name] = rewrite(without(builtIn, '$id', '$schema'), (raw) => (raw.startsWith('#') ? inside(name, raw) : raw))
  }
  const bundled: SchemaObject = { ...root }
  if (Object.keys(defs).length > 0) bundled.$defs = defs
  return { schema: bundled, findings: [], unavailable: [] }
}

function deepEqual(a: unknown, b: unknown): boolean {
  if (a === b) return true
  if (Array.isArray(a) && Array.isArray(b)) return a.length === b.length && a.every((item, index) => deepEqual(item, b[index]))
  if (isObject(a) && isObject(b)) {
    const keys = Object.keys(a)
    return keys.length === Object.keys(b).length && keys.every((key) => Object.hasOwn(b, key) && deepEqual(a[key], b[key]))
  }
  return false
}

interface ViewContext {
  root: SchemaObject
  scope: DataTypeScope
  id: string
}

function pointerInto(root: SchemaObject, pointer: string): SchemaObject | null {
  if (pointer === '') return root
  if (!pointer.startsWith('/')) return null
  let current: unknown = root
  for (const raw of pointer.slice(1).split('/')) {
    const segment = raw.replaceAll('~1', '/').replaceAll('~0', '~')
    if (isObject(current)) current = Object.hasOwn(current, segment) ? current[segment] : undefined
    else if (Array.isArray(current)) current = /^\d+$/.test(segment) ? current[Number(segment)] : undefined
    else current = undefined
  }
  return isObject(current) ? current : null
}

function follow(ref: string, context: ViewContext): { target: SchemaObject; context: ViewContext; key: string } | null {
  const reference = parseSchemaReference(ref)
  if (reference.kind === 'local') {
    const target = pointerInto(context.root, reference.raw.slice(1))
    return target ? { target, context, key: `${context.id}${reference.raw}` } : null
  }
  if (reference.kind === 'dataType') {
    const lookup = context.scope.find(reference.alias, reference.key)
    if (lookup.kind !== 'found') return null
    const schema = lookup.dataType.resource.schema
    const id = identityOf(lookup.dataType)
    return { target: without(schema, ...DOCUMENT_KEYWORDS), context: { root: schema, scope: lookup.dataType.scope, id }, key: `${id}#` }
  }
  return null
}

function closes(closed: SchemaObject, open: SchemaObject): boolean {
  if (!('additionalProperties' in closed) && !('unevaluatedProperties' in closed)) return false
  const known = isObject(closed.properties) ? Object.keys(closed.properties) : []
  return (isObject(open.properties) ? Object.keys(open.properties) : []).some((name) => !known.includes(name))
}

function merge(winner: SchemaObject, other: SchemaObject): SchemaObject | null {
  if (closes(winner, other) || closes(other, winner)) return null
  const result: SchemaObject = { ...other }
  for (const [keyword, value] of Object.entries(winner)) {
    if (!(keyword in other)) {
      result[keyword] = value
      continue
    }
    const existing = other[keyword]
    if (deepEqual(value, existing)) continue
    if (ANNOTATIONS.has(keyword)) result[keyword] = value
    else if (keyword === 'required' && Array.isArray(value) && Array.isArray(existing)) result[keyword] = [...new Set([...existing, ...value])]
    else if (keyword === 'properties' && isObject(value) && isObject(existing)) {
      const joined: SchemaObject = { ...existing }
      for (const [name, schema] of Object.entries(value)) {
        if (name in joined && !deepEqual(joined[name], schema)) return null
        joined[name] = schema
      }
      result[keyword] = joined
    } else return null
  }
  return result
}

function view(node: SchemaObject, context: ViewContext, following: Set<string>): SchemaObject {
  if (typeof node.$ref === 'string') {
    const followed = follow(node.$ref, context)
    if (followed && !following.has(followed.key)) {
      const viewedTarget = view(followed.target, followed.context, new Set([...following, followed.key]))
      const siblings = without(node, '$ref')
      if (Object.keys(siblings).length === 0) return viewedTarget
      const viewedSiblings = view(siblings, context, following)
      return merge(viewedSiblings, viewedTarget) ?? { ...viewedTarget, allOf: [...(Array.isArray(viewedTarget.allOf) ? viewedTarget.allOf : []), viewedSiblings] }
    }
  }
  const sub = (value: unknown) => (isObject(value) ? view(value, context, following) : value)
  const out: SchemaObject = {}
  for (const [keyword, value] of Object.entries(node)) {
    switch (keyword) {
      case 'properties':
        if (isObject(value)) {
          const properties: SchemaObject = {}
          for (const [name, schema] of Object.entries(value)) properties[name] = sub(schema)
          out[keyword] = properties
        } else out[keyword] = value
        break
      case 'items':
      case 'additionalProperties':
      case 'contains':
      case 'propertyNames':
      case 'unevaluatedProperties':
      case 'unevaluatedItems':
        out[keyword] = sub(value)
        break
      case 'prefixItems':
      case 'allOf':
        out[keyword] = Array.isArray(value) ? value.map(sub) : value
        break
      default:
        out[keyword] = value
    }
  }
  const members = out.allOf
  if (!Array.isArray(members) || members.some((member) => !isObject(member))) return out
  let merged: SchemaObject | null = without(out, 'allOf')
  for (const member of members as SchemaObject[]) merged = merged && merge(merged, member)
  return merged ?? out
}

/**
 * The field view of `schema` (part 3b): each `#…` or `epistola:` reference followed and merged with
 * its siblings, the siblings winning on an annotation; an `allOf` whose members merge, merged in. Two
 * that do not merge stay apart: the referenced schema, with the siblings as an `allOf` member it does
 * not read. A built-in reference, one that cannot be followed, and one already being followed on the
 * way down stay references.
 */
export function fieldView(schema: SchemaObject, scope: DataTypeScope): SchemaObject {
  return view(schema, { root: schema, scope, id: 'root' }, new Set())
}

/** An example with its references resolved (part 1a). */
export interface ExampleResolution {
  data: unknown
  findings: SchemaFinding[]
  unavailable: string[]
}

/**
 * `data` with each example reference replaced by the resolved data of the example it names, resolving
 * in `scope`. `self` is the example `data` belongs to, as `{dataTypeKey}#{exampleKey}` of `scope`'s
 * catalog, so that a reference back to it is a cycle.
 */
export function resolveExample(data: unknown, scope: DataTypeScope, self: string | null = null): ExampleResolution {
  const findings: SchemaFinding[] = []
  const unavailable: string[] = []
  const start = new Set(self === null ? [] : [`${catalogId(scope.catalog)}|${self}`])

  const resolveReference = (value: SchemaObject, current: DataTypeScope, path: Set<string>, at: string): unknown => {
    const raw = value[EXAMPLE_KEYWORD]
    let message: string | null = null
    if (Object.keys(value).length !== 1) message = 'an example reference is an object whose only member is $epistolaExample'
    else if (typeof raw !== 'string') message = '$epistolaExample must be a string'
    const reference = message === null ? parseExampleReference(raw as string) : null
    if (message === null && reference === null) message = `'${raw}' is not an example reference epistola:dataType/[{alias}/]{key}#{exampleKey}`
    if (message !== null || reference === null) {
      findings.push({ code: C.EXAMPLE_REFERENCE_INVALID, pointer: at, message: message! })
      return value
    }
    const lookup = current.find(reference.alias, reference.key)
    if (lookup.kind === 'missing') {
      findings.push(missingFinding(at, dataTypeReference(reference.alias, reference.key)))
      return value
    }
    if (lookup.kind === 'undeclaredAlias') {
      findings.push(undeclaredFinding(at, reference.alias))
      return value
    }
    if (lookup.kind === 'unavailable') {
      unavailable.push(reference.raw)
      return value
    }
    const dataType = lookup.dataType
    const example = (dataType.resource.dataExamples ?? []).find((candidate) => candidate.key === reference.exampleKey)
    if (!example) {
      findings.push({ code: C.EXAMPLE_MISSING, pointer: at, message: `data type '${dataType.resource.key}' has no example '${reference.exampleKey}'` })
      return value
    }
    const id = `${catalogId(dataType.scope.catalog)}|${dataType.resource.key}#${example.key}`
    if (path.has(id)) {
      findings.push({ code: C.EXAMPLE_CYCLE, pointer: at, message: `example '${reference.raw}' refers to itself` })
      return value
    }
    return resolveValue(example.data, dataType.scope, new Set([...path, id]), at, at)
  }

  const resolveValue = (value: unknown, current: DataTypeScope, path: Set<string>, pointer: string, reportAt: string | null): unknown => {
    if (isObject(value)) {
      if (EXAMPLE_KEYWORD in value) return resolveReference(value, current, path, reportAt ?? pointer)
      const out: SchemaObject = {}
      for (const [name, child] of Object.entries(value)) out[name] = resolveValue(child, current, path, `${pointer}/${escapePointerSegment(name)}`, reportAt)
      return out
    }
    if (Array.isArray(value)) return value.map((child, index) => resolveValue(child, current, path, `${pointer}/${index}`, reportAt))
    return value
  }

  const resolved = resolveValue(data, scope, start, '', null)
  return { data: resolved, findings, unavailable: [...new Set(unavailable)] }
}

/** The dialects a schema may declare whose keywords can be compared with JSON Schema 2020-12. */
export type SchemaDialect = 'draft-04' | 'draft-06' | 'draft-07' | '2019-09' | '2020-12'

/** Keywords that describe rather than constrain, which draft 7 and earlier ignore beside a `$ref` as 2020-12 does not need to. */
const BESIDE_REF_ALIKE = new Set(['title', 'description', 'default', 'examples', 'deprecated', 'readOnly', 'writeOnly', '$comment', 'definitions', '$defs', '$schema'])
/** Keywords 2019-09 or 2020-12 has, which draft 7 and earlier do not know and so ignore. */
const SINCE_2019 = new Set(['unevaluatedProperties', 'unevaluatedItems', 'dependentRequired', 'dependentSchemas', 'minContains', 'maxContains', '$anchor', '$vocabulary'])
/** Keywords only 2020-12 has. */
const SINCE_2020 = new Set(['prefixItems', '$dynamicRef', '$dynamicAnchor'])
/** Keywords draft 6 brought, which draft 4 ignores. */
const SINCE_6 = new Set(['const', 'contains', 'propertyNames', '$id'])
/** Keywords draft 7 brought, which drafts 4 and 6 ignore. */
const SINCE_7 = new Set(['if', 'then', 'else'])
/** Keywords of 2019-09 that 2020-12 replaced and ignores. */
const ONLY_2019 = new Set(['$recursiveRef', '$recursiveAnchor'])

/** `value`, a `$schema`, as a dialect; null when it names none of them. */
/**
 * Whether `schema`'s own dialect checks its formats: drafts 4, 6 and 7 do, 2019-09 and 2020-12 leave
 * them as notes, and so does a schema that declares no dialect or one this cannot name. What a
 * template without `checkFormats` does, so content from before it keeps what it checked.
 */
export function formatsCheckedByDefault(schema: SchemaObject | null | undefined): boolean {
  const dialect = schemaDialectOf(schema?.$schema)
  return dialect === 'draft-04' || dialect === 'draft-06' || dialect === 'draft-07'
}

export function schemaDialectOf(value: unknown): SchemaDialect | null {
  if (typeof value !== 'string') return null
  const name = value.replace(/#$/, '').replace(/^https?:\/\//, '')
  switch (name) {
    case 'json-schema.org/draft-04/schema':
      return 'draft-04'
    case 'json-schema.org/draft-06/schema':
      return 'draft-06'
    case 'json-schema.org/draft-07/schema':
      return 'draft-07'
    case 'json-schema.org/draft/2019-09/schema':
      return '2019-09'
    case 'json-schema.org/draft/2020-12/schema':
      return '2020-12'
    default:
      return null
  }
}

function relabelReason(dialect: SchemaDialect, keyword: string, value: unknown): string | null {
  const older = dialect !== '2019-09'
  if (keyword === 'items' && Array.isArray(value)) return "'items' as a list of positions is 'prefixItems' in 2020-12"
  if (keyword === 'additionalItems') return "'additionalItems' is 'items' beside 'prefixItems' in 2020-12"
  if (SINCE_2020.has(keyword)) return `'${keyword}' is not a keyword in this dialect and is judged in 2020-12`
  if (dialect === '2019-09' && ONLY_2019.has(keyword)) return `'${keyword}' is replaced by '$dynamicRef' and '$dynamicAnchor' in 2020-12`
  if (older && keyword === 'dependencies') return "'dependencies' is 'dependentRequired' or 'dependentSchemas' in 2020-12"
  if (older && SINCE_2019.has(keyword)) return `'${keyword}' is not a keyword in this dialect and is judged in 2020-12`
  if (dialect === 'draft-04' && (keyword === 'exclusiveMinimum' || keyword === 'exclusiveMaximum') && typeof value === 'boolean') {
    return `'${keyword}' is a number in 2020-12, not a flag`
  }
  if (dialect === 'draft-04' && keyword === 'id') return "'id' is '$id' in 2020-12"
  if (dialect === 'draft-04' && SINCE_6.has(keyword)) return `'${keyword}' is not a keyword in draft 4 and is judged in 2020-12`
  if ((dialect === 'draft-04' || dialect === 'draft-06') && SINCE_7.has(keyword)) return `'${keyword}' is not a keyword in this dialect and is judged in 2020-12`
  return null
}

/**
 * Each place where declaring `schema` JSON Schema 2020-12 would change what it accepts (contract
 * ADR 0009 part 2), by JSON Pointer to the keyword, or its `$schema` when it names a dialect that
 * cannot be judged. Empty when `schema` is 2020-12 already, declares no dialect, or uses only
 * keywords alike in both: then it may be relabelled. Data types it refers to are 2020-12 and are
 * not followed. Mirrors the Kotlin `SchemaDialects.relabelFindings`.
 */
export function relabelFindings(schema: SchemaObject): SchemaFinding[] {
  if (!('$schema' in schema)) return []
  const dialect = schemaDialectOf(schema.$schema)
  if (dialect === null) {
    return [{ code: C.DIALECT_UNSUPPORTED, pointer: '/$schema', message: `'${String(schema.$schema)}' is not a dialect whose keywords can be compared with JSON Schema 2020-12` }]
  }
  if (dialect === '2020-12') return []
  const findings: SchemaFinding[] = []
  walkSchema(schema, '', (pointer, node) => {
    const besideRef = dialect !== '2019-09' && '$ref' in node
    for (const [keyword, value] of Object.entries(node)) {
      let why = relabelReason(dialect, keyword, value)
      if (why === null && besideRef && keyword !== '$ref' && !BESIDE_REF_ALIKE.has(keyword)) {
        why = `beside a $ref, '${keyword}' is ignored in this dialect and judged in 2020-12`
      }
      if (why !== null) findings.push({ code: C.KEYWORD_CHANGES_MEANING, pointer: `${pointer}/${escapePointerSegment(keyword)}`, message: why })
    }
  })
  return findings
}
