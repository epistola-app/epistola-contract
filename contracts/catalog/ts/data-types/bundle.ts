// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Bundling a schema into one self-contained document (contract ADR 0009 part 8), as the Kotlin
// `SchemaBundle` does.

import { checkSchemaReferences } from './check.js'
import type { SchemaFinding } from './findings.js'
import { DATA_KEYWORDS, NAME_MAPS, escapePointerSegment, findSchemaReferences, isObject, parseSchemaReference, without, type SchemaObject } from './references.js'
import { catalogId, identityOf, type DataTypeCatalog, type DataTypeScope, type ScopedDataType } from './scope.js'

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
  // Identities that still share a name, or still have one the contract holds, differ only in what no
  // name shows (the registry, or a namespace left out); numbered in order, past any name in use.
  const used = new Set([...reserved, ...names.values()])
  for (const [name, group] of groupBy([...names])) {
    if (group.length === 1 && !reserved.has(name)) continue
    let number = 0
    for (const identity of group) {
      let numbered: string
      do numbered = `${name}~${++number}`
      while (used.has(numbered))
      used.add(numbered)
      names.set(identity, numbered)
    }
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
