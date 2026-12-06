// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Resolving the example references in data (contract ADR 0009 part 1a), as the Kotlin
// `ExampleResolver` does.

import { SCHEMA_FINDING_CODES as C, missingFinding, undeclaredFinding, type SchemaFinding } from './findings.js'
import { EXAMPLE_KEYWORD, dataTypeReference, escapePointerSegment, isObject, parseExampleReference, type SchemaObject } from './references.js'
import { catalogId, type DataTypeScope } from './scope.js'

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
