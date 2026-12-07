#!/usr/bin/env node
// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Runs the shared data type cases (fixtures/v1/data-types/) against the built package, as the Kotlin
// module's DataTypeCasesTest runs them, so the two implementations resolve a contract alike.
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import * as catalog from '../dist/ts/index.js';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const readJson = async (path) => JSON.parse(await readFile(resolve(root, path), 'utf8'));

const { scopes: definitions } = await readJson('fixtures/v1/data-types/scopes.json');
const { cases } = await readJson('fixtures/v1/data-types/cases.json');
const builtIns = Object.fromEntries(
  await Promise.all(
    catalog.BUILT_IN_SCHEMA_IDS.map(async (id) => [id, await readJson(`schemas/${id.slice(id.lastIndexOf('/') + 1)}`)]),
  ),
);

const scopes = {};
for (const [name, definition] of Object.entries(definitions)) {
  scopes[name] = catalog.dataTypeScope(definition.catalog, definition.dataTypes, (alias) => {
    if (!Object.hasOwn(definition.aliases, alias)) return { kind: 'undeclared' };
    const target = definition.aliases[alias];
    return target === null ? { kind: 'unavailable' } : { kind: 'declared', scope: scopes[target] };
  });
}

const findings = (list) => list.map(({ code, pointer }) => ({ code, pointer }));

function run(testCase) {
  const scope = scopes[testCase.scope];
  const self = testCase.self ?? null;
  switch (testCase.operation) {
    case 'check':
      return findings(catalog.checkSchemaReferences(testCase.input, scope, self));
    case 'bundle': {
      const result = catalog.bundleSchema(testCase.input, scope, builtIns);
      return { schema: result.schema, findings: findings(result.findings), unavailable: result.unavailable };
    }
    case 'fieldView':
      return catalog.fieldView(testCase.input, scope);
    case 'resolveExample': {
      const result = catalog.resolveExample(testCase.input, scope, self);
      return { data: result.data, findings: findings(result.findings), unavailable: result.unavailable };
    }
    case 'relabel':
      return findings(catalog.relabelFindings(testCase.input));
    case 'formatsCheckedByDefault':
      return catalog.formatsCheckedByDefault(testCase.input);
    case 'checksFormats':
      return catalog.checksFormats(testCase.input.checkFormats, testCase.input.schema);
    default:
      throw new Error(`unknown operation ${testCase.operation}`);
  }
}

for (const testCase of cases) {
  // Key order is not significant, array order is: deepStrictEqual compares objects by their keys.
  assert.deepStrictEqual(run(testCase), testCase.expected, `${testCase.operation}: ${testCase.name}`);
}
console.log(`data type cases: ${cases.length} passed`);
