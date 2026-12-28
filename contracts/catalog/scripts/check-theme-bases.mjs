#!/usr/bin/env node
// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Runs the shared theme inheritance cases (fixtures/v1/theme-bases/) against the built package, as the Kotlin
// module's ThemeBasesCasesTest runs them, and holds every theme in them to the published schema.
import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import * as catalog from '../dist/ts/index.js';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const readJson = async (path) => JSON.parse(await readFile(resolve(root, path), 'utf8'));

const { scopes: definitions } = await readJson('fixtures/v1/theme-bases/scopes.json');
const { cases } = await readJson('fixtures/v1/theme-bases/cases.json');

const scopes = {};
for (const [name, definition] of Object.entries(definitions)) {
  scopes[name] = catalog.themeScope(definition.catalog, definition.themes, (alias) => {
    if (!Object.hasOwn(definition.aliases, alias)) return { kind: 'undeclared' };
    const target = definition.aliases[alias];
    return target === null ? { kind: 'unavailable' } : { kind: 'declared', scope: scopes[target] };
  });
}

const { Ajv2020 } = await import('ajv/dist/2020.js');
const ajv = new Ajv2020({ strict: false });
for (const file of (await readdir(resolve(root, 'schemas'))).filter((name) => name.endsWith('.schema.json'))) {
  ajv.addSchema(await readJson(`schemas/${file}`));
}
const validate = ajv.getSchema('https://epistola.app/schemas/resource-detail-v9.schema.json');
const validateV8 = ajv.getSchema('https://epistola.app/schemas/resource-detail-v8.schema.json');
for (const { themes } of Object.values(definitions)) {
  for (const theme of Object.values(themes)) {
    assert.equal(validate({ schemaVersion: 9, resource: theme }), true, `${theme.key}: ${ajv.errorsText(validate.errors)}`);
  }
}
const based = definitions.parks.themes.parks;
assert.equal(validateV8({ schemaVersion: 8, resource: based }), false, 'wire v8 has no inheritsFrom');
for (const inheritsFrom of [null, { key: 'brand' }, ['brand'], [{}], [{ key: 'Brand' }], [{ key: 'brand', catalogKey: 'Shared' }], [{ key: 'brand', namespace: 'acme' }]]) {
  assert.equal(validate({ schemaVersion: 9, resource: { ...based, inheritsFrom } }), false, `v9 accepted inheritsFrom ${JSON.stringify(inheritsFrom)}`);
}

for (const testCase of cases) {
  const before = JSON.stringify(definitions);
  const start = scopes[testCase.scope].find(null, testCase.theme);
  const result = catalog.resolveThemeBases(start.theme);
  const actual = {
    resolved: result.resolved && {
      theme: result.resolved.theme,
      chain: result.resolved.chain.map(({ resource, scope }) => ({ catalog: scope.catalog.key, key: resource.key })),
      sources: result.resolved.sources,
    },
    findings: result.findings.map(({ code, catalog: at, theme }) => ({ code, catalog: at.key, key: theme })),
    unavailable: result.unavailable,
  };
  assert.deepStrictEqual(actual, testCase.expected, testCase.name);
  assert.equal(JSON.stringify(definitions), before, `${testCase.name}: resolving changed its input`);
}
console.log(`theme inheritance cases: ${cases.length} passed`);
