// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// The dialect a schema declares, and what relabelling it JSON Schema 2020-12 would change (contract
// ADR 0009 part 2), as the Kotlin `SchemaDialects` reads it.

import { SCHEMA_FINDING_CODES as C, type SchemaFinding } from './findings.js'
import { escapePointerSegment, walkSchema, type SchemaObject } from './references.js'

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

/**
 * Whether `schema`'s own dialect checks its formats: drafts 4, 6 and 7 do, 2019-09 and 2020-12 leave
 * them as notes, and so does a schema that declares no dialect or one this cannot name. What a
 * template without `checkFormats` does, so content from before it keeps what it checked.
 */
export function formatsCheckedByDefault(schema: SchemaObject | null | undefined): boolean {
  const dialect = schemaDialectOf(schema?.$schema)
  return dialect === 'draft-04' || dialect === 'draft-06' || dialect === 'draft-07'
}

/** `value`, a `$schema`, as a dialect; null when it names none of them. */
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
      // An extension keyword (`x-epistola-texts`) is known to no dialect, so none judges data by it.
      if (why === null && besideRef && keyword !== '$ref' && !BESIDE_REF_ALIKE.has(keyword) && !keyword.startsWith('x-')) {
        why = `beside a $ref, '${keyword}' is ignored in this dialect and judged in 2020-12`
      }
      if (why !== null) findings.push({ code: C.KEYWORD_CHANGES_MEANING, pointer: `${pointer}/${escapePointerSegment(keyword)}`, message: why })
    }
  })
  return findings
}
