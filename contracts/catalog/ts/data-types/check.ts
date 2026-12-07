// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Checking a schema's references (contract ADR 0009 parts 2, 3 and 6), as the Kotlin
// `DataContracts.check` does.

import { formatsCheckedByDefault, schemaDialectOf } from './dialects.js'
import { SCHEMA_FINDING_CODES as C, missingFinding, undeclaredFinding, type SchemaFinding } from './findings.js'
import { findSchemaReferences, reservedKeywordUses, type SchemaObject, type SchemaReference } from './references.js'
import { catalogId, identityOf, type DataTypeScope, type ScopedDataType } from './scope.js'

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
    // JSON Schema 2020-12 is the one dialect a schema with data types may declare (part 2), named as
    // `schemaDialectOf` reads it.
    if (dialect !== undefined && dialect !== null && schemaDialectOf(dialect) !== '2020-12') {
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
