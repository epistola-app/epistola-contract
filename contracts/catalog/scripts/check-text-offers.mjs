// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import Ajv2020 from 'ajv/dist/2020.js';
import * as catalog from '../dist/ts/index.js';
const read = async (path) => JSON.parse(await readFile(new URL(path, import.meta.url), 'utf8'));
const schema = await read('../schemas/text-offer-v1.json');
const validate = new Ajv2020({ allErrors: true, strict: true }).compile(schema);
const { cases } = await read('../fixtures/v1/text-offers.json');
assert.equal(schema.properties.sources.maxItems, catalog.MAX_TEXT_SOURCES);
assert.equal(schema.$defs.TextSource.properties.tags.maxItems, catalog.MAX_TEXT_SOURCE_TAGS);
assert.equal(schema.$defs.TextSource.properties.texts.maxItems, catalog.MAX_TEXT_SOURCE_KEYS);
const source = schema.$defs.TextSource.properties;
assert.equal(source.tags.items.maxLength, catalog.MAX_TEXT_SOURCE_TAG_LENGTH);
assert.equal(source.texts.items.pattern, catalog.CATALOG_RESOURCE_KEY_PATTERN);
assert.equal(source.texts.items.minLength, catalog.MIN_CATALOG_RESOURCE_KEY_LENGTH);
assert.equal(source.texts.items.maxLength, catalog.MAX_CATALOG_RESOURCE_KEY_LENGTH);
assert.equal(source.catalog.anyOf[1].pattern, catalog.CATALOG_ALIAS_PATTERN);
assert.equal(source.catalog.anyOf[1].minLength, catalog.MIN_CATALOG_ALIAS_LENGTH);
assert.equal(source.catalog.anyOf[1].maxLength, catalog.MAX_CATALOG_ALIAS_LENGTH);
const roles = schema.properties.roles;
assert.equal(roles.maxProperties, catalog.MAX_TEXT_ROLE_BINDINGS);
assert.equal(roles.additionalProperties.maxLength, catalog.MAX_TEXT_ROLE_BINDING_LENGTH);
assert.equal(roles.propertyNames.pattern, catalog.TEXT_ROLE_NAME_PATTERN);
assert.equal(roles.propertyNames.maxLength, catalog.MAX_TEXT_ROLE_NAME_LENGTH);
for (const c of cases) {
  assert.equal(validate(c.offer), c.valid, `schema: ${c.name}: ${JSON.stringify(validate.errors)}`);
  assert.equal(catalog.textOfferProblems(c.offer).length === 0, c.valid, `npm: ${c.name}`);
  for (const p of c.probes ?? []) assert.equal(catalog.textOfferTakes(c.offer, p.catalog, p.key, p.tags), p.takes, c.name);
}
console.log(`text offer cases: ${cases.length} passed (schema and npm)`);

for (const c of (await read('../fixtures/v1/text-offers.json')).comparisons) assert.equal(catalog.textOfferCovers(c.after, c.before), c.covers, c.name);
const contentSchema = await read('../schemas/text-content-v1.json');
const validateContent = new Ajv2020({ allErrors: true, strict: true, strictTuples: false }).compile(contentSchema);
const placeholderFixtures = await read('../fixtures/v1/text-placeholders.json');
for (const c of placeholderFixtures.cases) assert.equal(validateContent(c.content), c.valid, c.name);
// A text's placeholders are defined once, on the text: TextPlaceholder of the v9 resource detail.
const placeholderSchema = (await read('../schemas/resource-detail-v9.schema.json')).$defs.TextPlaceholder;
const validatePlaceholder = new Ajv2020({ allErrors: true, strict: true }).compile(placeholderSchema);
for (const c of placeholderFixtures.placeholders) assert.equal(validatePlaceholder(c.placeholder), c.valid, c.name);
