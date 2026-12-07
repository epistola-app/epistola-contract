// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// The field view of a schema (contract ADR 0009 part 3b), as the Kotlin `FieldView` builds it.

import { isObject, parseSchemaReference, without, type SchemaObject } from './references.js'
import { identityOf, type DataTypeScope } from './scope.js'

const ANNOTATIONS = new Set(['title', 'description', 'default', 'examples', 'deprecated', 'readOnly', 'writeOnly', '$comment'])
const DOCUMENT_KEYWORDS = ['$schema', '$id', '$defs', 'definitions']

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
