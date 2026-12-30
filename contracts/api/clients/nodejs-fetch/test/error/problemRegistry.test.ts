// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

/**
 * Guard test: the hand-written problem-type constants must not drift from the build-time generated
 * ones (which come straight from the spec's x-problem-types). The Node.js analogue of the
 * Kotlin / .NET / Python ProblemRegistryTest.
 */

import assert from 'node:assert/strict'
import { test } from 'node:test'
import { GENERATED_PROBLEM_TYPE_BASE, KnownProblemSlugs, KnownValidationCodes, ProblemExtensionMembers, TYPE_BASE, slugFor, typeFor } from '../../src/index.js'

// The canonical slugs and their documented string values (docs/error-types.md / the spec's
// x-problem-types registry). If the registry changes, this test — and the generated
// KnownProblemSlugs — must be updated together.
const EXPECTED_SLUGS: Record<string, string> = {
  VALIDATION_ERROR: 'validation-error',
  BAD_REQUEST: 'bad-request',
  CATALOG_RENDERING_DEFAULTS_TOO_NEW: 'catalog-rendering-defaults-too-new',
  UNAUTHORIZED: 'unauthorized',
  API_KEY_AUTH_DISABLED: 'api-key-auth-disabled',
  FORBIDDEN: 'forbidden',
  NOT_FOUND: 'not-found',
  CONFLICT: 'conflict',
  RELEASE_REGISTRY_NOT_FOUND: 'release-registry-not-found',
  RELEASE_NUMBER_TAKEN: 'release-number-taken',
  NAMESPACE_NOT_GRANTED: 'namespace-not-granted',
  DATA_MODEL_VALIDATION_ERROR: 'data-model-validation-error',
  RATE_LIMITED: 'rate-limited',
  METHOD_NOT_ALLOWED: 'method-not-allowed',
  NOT_ACCEPTABLE: 'not-acceptable',
  CONTENT_TOO_LARGE: 'content-too-large',
  UNSUPPORTED_MEDIA_TYPE: 'unsupported-media-type',
  INTERNAL_ERROR: 'internal-error',
  RELEASE_DEPENDENCIES_MISSING: 'release-dependencies-missing',
  RELEASE_DEPENDENCIES_UNRELEASED: 'release-dependencies-unreleased',
  CATALOG_READ_ONLY: 'catalog-read-only',
  MERGE_CONFLICTS_UNRESOLVED: 'merge-conflicts-unresolved',
  MERGE_REFUSED: 'merge-refused',
  MERGE_PREVIEW_OUTDATED: 'merge-preview-outdated',
  MERGE_BASE_MISSING: 'merge-base-missing',
  MERGE_NOT_APPLICABLE: 'merge-not-applicable',
  ENVIRONMENT_DEPLOYMENT_REFUSED: 'environment-deployment-refused',
  RESOURCE_MODIFIED: 'resource-modified',
  CATALOG_SOURCE_UNAVAILABLE: 'catalog-source-unavailable',
  RELEASE_IN_USE: 'release-in-use',
  CATALOG_DRAFT_IN_USE: 'catalog-draft-in-use',
}

test('the hand-written type base matches the generated one', () => {
  assert.equal(TYPE_BASE, GENERATED_PROBLEM_TYPE_BASE)
})

test('every canonical slug constant has its documented value', () => {
  for (const [constant, slug] of Object.entries(EXPECTED_SLUGS)) {
    assert.equal((KnownProblemSlugs as Record<string, string>)[constant], slug, `missing or wrong slug constant: ${constant}`)
  }
})

test('the validation codes are generated with their documented values', () => {
  assert.equal(KnownValidationCodes.PATTERN, 'pattern')
  assert.equal(KnownValidationCodes.STENCIL_RECURSION, 'stencil-recursion')
  assert.equal(KnownValidationCodes.CATALOG_RESOURCES_NOT_READY, 'catalog-resources-not-ready')
  assert.equal(KnownValidationCodes.URL_NOT_ALLOWED, 'url-not-allowed')
  assert.equal(KnownValidationCodes.CATALOG_DATA_TYPE_MISSING, 'catalog-data-type-missing')
  const all = Object.values(KnownValidationCodes)
  assert.equal(KnownValidationCodes.CONTEXT_TOO_LARGE, 'context-too-large')
  assert.equal(KnownValidationCodes.INTERACTIVE_GENERATION_UNAVAILABLE, 'interactive-generation-unavailable')
  assert.equal(KnownValidationCodes.TEXT_VALUE_MISSING, 'text-value-missing')
  assert.equal(KnownValidationCodes.TEXT_VALUE_UNKNOWN, 'text-value-unknown')
  assert.equal(KnownValidationCodes.TEXT_BLANK_UNFILLED, 'text-blank-unfilled')
  assert.equal(all.length, 76)
  assert.equal(new Set(all).size, all.length)
})

test('the extension members the client reads by name are the ones the registry declares', () => {
  assert.equal(ProblemExtensionMembers.ERRORS, 'errors')
  assert.equal(ProblemExtensionMembers.VALIDATION_ERRORS, 'validationErrors')
  assert.equal(ProblemExtensionMembers.MISSING_FIELDS, 'missingFields')
  assert.equal(ProblemExtensionMembers.INVALID_FIELDS, 'invalidFields')
  assert.equal(ProblemExtensionMembers.MISSING_DEPENDENCIES, 'missingDependencies')
  assert.equal(ProblemExtensionMembers.UNRELEASED_DEPENDENCIES, 'unreleasedDependencies')
  assert.equal(ProblemExtensionMembers.READ_ONLY_REASON, 'readOnlyReason')
  assert.equal(ProblemExtensionMembers.BEHIND, 'behind')
  assert.equal(ProblemExtensionMembers.ENVIRONMENTS, 'environments')
  assert.equal(ProblemExtensionMembers.PINNED_BY, 'pinnedBy')
  assert.equal(ProblemExtensionMembers.DEPENDENTS, 'dependents')
  assert.equal(ProblemExtensionMembers.HELD_RESOURCES, 'heldResources')
  assert.equal(ProblemExtensionMembers.TIED_VARIANTS, 'tiedVariants')
  assert.equal(ProblemExtensionMembers.UNRESOLVED_CONFLICTS, 'unresolvedConflicts')
  assert.equal(ProblemExtensionMembers.VERSION, 'version')
  assert.equal(ProblemExtensionMembers.FINGERPRINT, 'fingerprint')
  assert.equal(ProblemExtensionMembers.RENDERING_DEFAULTS_VERSION, 'renderingDefaultsVersion')
  assert.equal(ProblemExtensionMembers.SUPPORTED_VERSION, 'supportedVersion')
})

test('slugFor and typeFor are inverses on the Epistola namespace only', () => {
  assert.equal(slugFor(typeFor('not-found')), 'not-found')
  assert.equal(slugFor('about:blank'), undefined)
  assert.equal(slugFor('https://example.com/errors/not-found'), undefined)
  assert.equal(slugFor(TYPE_BASE), undefined)
  assert.equal(slugFor(undefined), undefined)
})
