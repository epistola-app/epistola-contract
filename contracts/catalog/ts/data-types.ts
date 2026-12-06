// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Reading a schema that may include data types (wire v9, contract ADR 0009): checking its references,
// bundling it, reading its fields, and resolving examples. It mirrors the Kotlin module's
// `app.epistola.catalog.schema` package, a module per job as the Kotlin has a file per job; the cases
// in `fixtures/v1/data-types/` hold both to the same results (`scripts/check-data-types.mjs`). What
// the package exports is listed here, so a helper one module shares with another stays inside.

export {
  BUILT_IN_SCHEMA_IDS,
  DATA_TYPE_REFERENCE_PREFIX,
  EXAMPLE_KEYWORD,
  dataTypeReference,
  escapePointerSegment,
  exampleReferenceOf,
  findSchemaReferences,
  parseExampleReference,
  parseSchemaReference,
  type ExampleReference,
  type LocatedSchemaReference,
  type SchemaObject,
  type SchemaReference,
} from './data-types/references.js'
export {
  dataTypeScope,
  type DataTypeCatalog,
  type DataTypeDependency,
  type DataTypeLike,
  type DataTypeLookup,
  type DataTypeScope,
  type ScopedDataType,
} from './data-types/scope.js'
export { SCHEMA_FINDING_CODES, type SchemaFinding } from './data-types/findings.js'
export { checkSchemaReferences, checksFormats, includesDataType } from './data-types/check.js'
export { builtInSchemaName, bundleSchema, type BundleResult } from './data-types/bundle.js'
export { fieldView } from './data-types/field-view.js'
export { resolveExample, type ExampleResolution } from './data-types/examples.js'
export { formatsCheckedByDefault, relabelFindings, schemaDialectOf, type SchemaDialect } from './data-types/dialects.js'
