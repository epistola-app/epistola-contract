// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

/**
 * Checks a scenario's scripted responses against the contract before anything runs.
 *
 * The scripted backend answers from fixtures somebody typed, and a wrong fixture does not fail
 * honestly: it surfaces as four different clients failing to deserialize, in four different
 * dialects, several minutes into a run. That happened three times while these scenarios were being
 * written — a `requestId` that was not a UUID, a `GenerationJobResponse` with an invented status, a
 * `ConsumerDto` missing required members and carrying an array where the schema says object.
 *
 * So the fixtures are held to the same schemas the clients generate from, at load time, with one
 * message naming the scenario and the offending member.
 */

import { readFileSync } from 'node:fs'

import Ajv2020 from 'ajv/dist/2020.js'
import addFormats from 'ajv-formats'
import { parse as parseYaml } from 'yaml'

const SPEC_ID = 'https://epistola.local/openapi'

/**
 * Which operation each driver action performs. The harness needs this only to find the response
 * schema a scenario's fixtures have to satisfy; the drivers know it from their generated clients.
 */
const ACTION_OPERATIONS = {
  ping: { method: 'post', path: '/ping' },
  'list-templates': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates' },
  problem: { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates' },
  'validate-template-data': {
    method: 'post',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/templates/{templateKey}/validate',
  },
  'generate-document': { method: 'post', path: '/tenants/{tenantKey}/documents/generate' },
  'update-consumer': { method: 'patch', path: '/tenants/{tenantKey}/consumers/{consumerId}' },
  'update-attribute': {
    method: 'patch',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/attributes/{attributeKey}',
  },
  'download-document': { method: 'get', path: '/tenants/{tenantKey}/documents/{documentId}/content' },
  'preview-document': { method: 'post', path: '/tenants/{tenantKey}/documents/preview' },
  'get-text-options': { method: 'post', path: '/tenants/{tenantKey}/documents/text-options' },
  'list-documents': { method: 'get', path: '/tenants/{tenantKey}/documents' },
  'get-generation-job-status': { method: 'get', path: '/tenants/{tenantKey}/documents/jobs/{requestId}' },
  'list-generation-job-items': { method: 'get', path: '/tenants/{tenantKey}/documents/jobs/{requestId}/items' },
  'search-tenant': { method: 'get', path: '/tenants/{tenantKey}/search' },
  'list-images': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/images' },
  'upload-image': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/images' },
  'download-image': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/images/{imageKey}/content' },
  'import-catalog': { method: 'post', path: '/tenants/{tenantKey}/catalogs/import' },
  'delete-image': { method: 'delete', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/images/{imageKey}' },
  'list-catalog-dependencies': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/dependencies' },
  'update-catalog-dependencies': { method: 'put', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/dependencies' },
  'deploy-catalog-release': {
    method: 'put',
    path: '/tenants/{tenantKey}/environments/{environmentKey}/deployments/{registry}/{namespace}/{catalogKey}/{release}',
  },
  'undeploy-catalog-release': {
    method: 'delete',
    path: '/tenants/{tenantKey}/environments/{environmentKey}/deployments/{registry}/{namespace}/{catalogKey}/{release}',
  },
  'create-environment': { method: 'post', path: '/tenants/{tenantKey}/environments' },
  'update-environment': { method: 'patch', path: '/tenants/{tenantKey}/environments/{environmentKey}' },
  'create-template': {
    method: 'post',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates',
  },
  'update-variant-content': {
    method: 'put',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates/{templateKey}/variants/{variantKey}/content',
  },
  'get-variant-content': {
    method: 'get',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates/{templateKey}/variants/{variantKey}/content',
  },
  'mark-variant-ready': {
    method: 'post',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates/{templateKey}/variants/{variantKey}/mark-ready',
  },
  'mark-template-ready': {
    method: 'post',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates/{templateKey}/mark-ready',
  },
  'get-stencil-content': {
    method: 'get',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/stencils/{stencilKey}/content',
  },
  'update-stencil-content': {
    method: 'put',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/stencils/{stencilKey}/content',
  },
  'mark-stencil-ready': {
    method: 'post',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/stencils/{stencilKey}/mark-ready',
  },
  'list-stencil-usage': {
    method: 'get',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/stencils/{stencilKey}/usage',
  },
  'list-data-types': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/data-types' },
  'create-data-type': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/data-types' },
  'get-data-type': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/data-types/{dataTypeKey}' },
  'update-data-type': { method: 'patch', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/data-types/{dataTypeKey}' },
  'delete-data-type': { method: 'delete', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/data-types/{dataTypeKey}' },
  'mark-data-type-ready': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/data-types/{dataTypeKey}/mark-ready' },
  'list-data-type-usage': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/data-types/{dataTypeKey}/usage' },
  'get-template-data-contract': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates/{templateKey}/data-contract' },
  'get-catalog-changes': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/changes' },
  'mark-catalog-ready': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/mark-ready' },
  'list-environment-deployments': { method: 'get', path: '/tenants/{tenantKey}/environments/{environmentKey}/deployments' },
  'list-deployment-history': { method: 'get', path: '/tenants/{tenantKey}/environments/{environmentKey}/deployment-history' },
  'create-catalog-release': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases' },
  'list-catalog-releases': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases' },
  'get-catalog-release': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}' },
  'get-template': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates/{templateKey}' },
  'update-catalog-release': { method: 'patch', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}' },
  'set-catalog-release-theme-settings': { method: 'patch', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}' },
  'create-theme': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/themes' },
  'update-theme-inheritance': { method: 'patch', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/themes/{themeKey}' },
  'get-resolved-theme': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/themes/{themeKey}/resolved' },
  'preview-catalog-draft-release': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/release-preview' },
  'delete-catalog-release': { method: 'delete', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}' },
  'release-catalog-draft': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/release' },
  'preview-catalog-draft-merge': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/merge-preview' },
  'get-catalog-draft-merge-sides': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/merge-sides' },
  'merge-into-catalog-draft': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/merge' },
  'list-release-registries': { method: 'get', path: '/tenants/{tenantKey}/release-registries' },
  'list-registry-releases': { method: 'get', path: '/tenants/{tenantKey}/release-registries/{name}/catalogs/{registry}/{namespace}/{catalogKey}/releases' },
  'install-registry-release': {
    method: 'post',
    path: '/tenants/{tenantKey}/release-registries/{name}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{version}/install',
  },
  'publish-release-to-registry': { method: 'post', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/publish' },
  'install-catalog-release': {
    method: 'post',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/available-releases/{version}/install',
  },
  'list-available-catalog-releases': { method: 'get', path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/available-releases' },
  'update-tenant': { method: 'patch', path: '/tenants/{tenantKey}' },
  'update-template': {
    method: 'patch',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/templates/{templateKey}',
  },
  'update-code-list-entry-hidden': {
    method: 'patch',
    path: '/tenants/{tenantKey}/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/code-lists/{codeListKey}/entries/{code}/hidden',
  },
  collect: { method: 'post', path: '/tenants/{tenantKey}/generation/collect' },
  routing: { method: 'post', path: '/tenants/{tenantKey}/generation/collect' },
  // Two calls: the items it reads the earlier data from, then the generation it sends it back with.
  'regenerate-from-item': [
    { method: 'get', path: '/tenants/{tenantKey}/documents/jobs/{requestId}/items' },
    { method: 'post', path: '/tenants/{tenantKey}/documents/generate' },
  ],
}

let cached = null

function spec(specPath) {
  if (!cached) {
    const document = parseYaml(readFileSync(specPath, 'utf8'))
    const ajv = new Ajv2020({ strict: false, allErrors: true, validateFormats: true })
    addFormats(ajv)
    ajv.addSchema(document, SPEC_ID)
    cached = { document, ajv, validators: new Map() }
  }
  return cached
}

/**
 * Compiles a response schema. Internal `$ref`s are rewritten to absolute ones so they resolve
 * against the registered document rather than against the fragment being compiled.
 */
function validatorFor(schema, key) {
  const { ajv, validators } = cached
  if (!validators.has(key)) {
    validators.set(key, ajv.compile(absolutise(schema)))
  }
  return validators.get(key)
}

function absolutise(node) {
  if (Array.isArray(node)) {
    return node.map(absolutise)
  }
  if (node === null || typeof node !== 'object') {
    return node
  }
  const result = {}
  for (const [key, value] of Object.entries(node)) {
    result[key] = key === '$ref' && typeof value === 'string' && value.startsWith('#/')
      ? `${SPEC_ID}${value}`
      : absolutise(value)
  }
  return result
}

/**
 * @returns an array of human-readable problems; empty means every fixture matches the contract
 */
export function checkFixtures(scenario, specPath) {
  const { document } = spec(specPath)
  const problems = []
  const mapped = ACTION_OPERATIONS[scenario.action?.name]

  if (!mapped) {
    // A new action without an entry above is not an error in the scenario; it means this check
    // silently stops covering it, which is worth saying out loud.
    return [`${scenario.id}: action "${scenario.action?.name}" has no operation mapping, fixtures unchecked`]
  }

  // An action that makes several calls maps to a list, one operation per script entry in order; the
  // last applies to every entry after it, as the last script entry repeats.
  const operations = Array.isArray(mapped) ? mapped : [mapped]
  for (const operation of operations) {
    if (!document.paths?.[operation.path]?.[operation.method]?.responses) {
      return [`${scenario.id}: ${operation.method.toUpperCase()} ${operation.path} is not in the spec`]
    }
  }

  for (const [index, entry] of (scenario.script ?? []).entries()) {
    const where = `${scenario.id}: script entry #${index + 1}`
    const operation = operations[Math.min(index, operations.length - 1)]
    const responses = document.paths[operation.path][operation.method].responses
    const status = String(entry.status ?? 200)
    const declared = responses[status] ?? anyOperationResponse(document, status)

    if (!declared) {
      problems.push(`${where} answers ${status}, which ${operation.path} does not declare`)
      continue
    }
    if (entry.contentType && declared.content && !declared.content[entry.contentType.split(';')[0]]) {
      problems.push(
        `${where} answers ${entry.contentType} — ${operation.path} declares ` +
          `${Object.keys(declared.content).join(', ')} for ${status}`,
      )
      continue
    }

    const schema = declared.content?.[entry.contentType?.split(';')[0]]?.schema
    if (!schema || schema.format === 'binary') {
      continue
    }

    if (entry.body !== undefined) {
      report(problems, where, validatorFor(schema, `${operation.path}|${operation.method}|${status}`), entry.body, scenario)
    }
    for (const [line, value] of (entry.ndjson ?? []).entries()) {
      // The collect stream is one schema per line rather than one for the body: result lines, then
      // a trailing meta line. Getting a result line wrong is exactly the mistake this catches.
      const name = value._meta ? 'CollectMeta' : 'GenerationResult'
      const lineSchema = document.components.schemas[name]
      report(problems, `${where} ndjson line ${line + 1} (${name})`, validatorFor(lineSchema, name), value, scenario)
    }
  }

  return problems
}

/**
 * The response any operation may give with [status] although it does not list it: the registry's
 * `anyOperation` types (405, 406, 413, 415, 500, 501), each a plain `ProblemDetail`.
 */
function anyOperationResponse(document, status) {
  const types = document['x-problem-types']?.types ?? []
  if (!types.some((type) => type.anyOperation && String(type.status) === status)) return undefined
  return { content: { 'application/problem+json': { schema: { $ref: '#/components/schemas/ProblemDetail' } } } }
}

/**
 * A scenario with `newerServer` (a reason) plays a 2.x server newer than the clients: a minor
 * version may add an enum value, so its fixtures may carry one the spec does not list yet. Only
 * that is let through; every other error in the same fixture is still reported. (A member the spec
 * does not declare needs no exception: response schemas leave `additionalProperties` open.)
 */
function report(problems, where, validate, value, scenario) {
  if (!validate(value)) {
    for (const error of validate.errors ?? []) {
      if (scenario?.newerServer && error.keyword === 'enum') continue
      problems.push(`${where}${error.instancePath || ''} ${error.message}`)
    }
  }
}
