// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// The findings of every job on data types, as the Kotlin `SchemaFindings.kt` has them.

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

export const missingFinding = (pointer: string, raw: string): SchemaFinding => ({ code: SCHEMA_FINDING_CODES.DATA_TYPE_MISSING, pointer, message: `data type '${raw}' does not exist` })
export const undeclaredFinding = (pointer: string, alias: string | null): SchemaFinding => ({ code: SCHEMA_FINDING_CODES.ALIAS_UNDECLARED, pointer, message: `catalog alias '${alias}' is not declared` })
