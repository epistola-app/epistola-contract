// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Where a document's data type references resolve (contract ADR 0009 part 4), as the Kotlin
// `DataTypeScope` has it.

import type { SchemaObject } from './references.js'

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

export const catalogId = (catalog: DataTypeCatalog) => `${catalog.registry}|${catalog.namespace}|${catalog.key}|${catalog.version ?? null}`
export const identityOf = (dataType: ScopedDataType) => `${catalogId(dataType.scope.catalog)}|${dataType.resource.key}`
