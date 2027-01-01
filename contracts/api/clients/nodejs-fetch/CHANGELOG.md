# Changelog — Epistola Node.js Client

All notable changes to the `@epistola.app/epistola-client` package are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). This package's
version tracks the Epistola contract version (`info.version` in the OpenAPI spec), so it releases in
lockstep with the other generated artifacts. The repository-level [CHANGELOG](../../../../CHANGELOG.md)
records contract changes; this file records changes to the hand-written library only.

## [Unreleased]

### Added

- `ResultCollector` can let the server hold a poll until there is a result: `waitSeconds(20)`, off by default (alpha,
  contract ADR 0017). It then also tells the server when it stops. It sends the `batchToken` of a batch back
  with its acknowledgement whenever the server gives one.

## [2.1.1] - 2026-11-20

## [2.1.0] - 2026-11-19

## [2.0.0] - 2026-11-12

### Fixed

- `ResultCollector.partitionFor`, `isMyPartition` and `routingKeyToMe` answer as before the
  assignment is known when it names a `hash` other than `murmur3`, instead of routing with murmur3
  regardless and sending results to other nodes.

### Added

- `ProblemDetailException.dependents`, `heldResources` and `isCatalogDraftInUseProblem` surface a
  `catalog-draft-in-use` problem (409 from `deleteCatalogRelease`, which refuses to discard a draft
  something outside it relies on): the drafts of other catalogs whose dependency declarations name
  it, each a `CatalogDraftRef` (the generated `CatalogDraftRefDto`; an entry missing a member is
  dropped), and the resources only it holds that something outside it still uses, as
  `resourceType/resourceKey`. `environments`, `pinnedBy` and `isReleaseInUseProblem` stay, for
  `release-in-use`, which no operation answers yet.
- `KnownValidationCodes` (and the `KnownValidationCode` type), generated from the contract's
  `x-validation-codes` registry: one constant per code that says why a field of a
  `validation-error` failed. Compare a field error's `code` (`undefined` when the server sent none)
  against them, keeping a `default` branch.
- `ProblemDetailException.help`: the problem type's page with this request's context in its query
  (`?operation=getTemplate`), the contract's new optional base member `help`, or `undefined` when
  the server sent none. Switch on the type, not on this; open it for hints. It is a base member, so
  `extensions` no longer reports it.
- `ProblemDetailException.requiredPermission`, `refusedTenantKey`, `requiredPlatformRole`,
  `refusalReason` and `isForbiddenProblem`: what a `forbidden` problem says was refused (a
  permission in a tenant, access to a tenant, a platform role, or a policy's reason), read from that
  problem only.
- `ProblemDetailException.behind` and `isCatalogVersionBehindProblem` (a `catalog-version-behind`
  problem's versions to acknowledge), `environments`, `pinnedBy` (each a `CatalogReleaseRef`) and
  `isReleaseInUseProblem` (what a `release-in-use` problem says uses the release), and
  `tiedVariants` and `isAmbiguousVariantProblem` (an `ambiguous-variant` problem's variants).
- `ProblemDetailException.missingBaseVersion`, `missingBaseFingerprint` and
  `isMergeBaseMissingProblem` surface the `version` and `fingerprint` members of a
  `merge-base-missing` problem (409, from `mergeIntoCatalogDraft`, alpha): the release to install
  first, read from that problem only, since other problems use `version` for other things.
- `ProblemDetailException.unresolvedConflicts` lists the conflicts a `merge-conflicts-unresolved`
  problem (409, from `mergeIntoCatalogDraft`, alpha) reports have no resolution, each as
  `resourceType/resourceKey`, dropping entries that are not strings; `isMergeConflictsUnresolvedProblem`
  is true when it is not empty.
- `ProblemDetailException.readOnlyReason` says why a `catalog-read-only` problem (409, from any
  write to a catalog that cannot be changed) refused the write: `editing-disabled` or
  `supplied-by-epistola`, kept as the string the server sent; `undefined` when absent or not a
  string. `isCatalogReadOnlyProblem` is true when it is set.
- `ProblemDetailException.missingDependencies` lists the releases a `release-dependencies-missing`
  problem (409, from `deployCatalogRelease`) reports cannot be had, each a `MissingDependency`
  (`registry`, `namespace`, `catalogKey`, `version`, `reason`). `reason` is kept as the
  string the server sent, so a reason added later is not lost; entries missing a member are
  dropped, and the list is empty for any other problem. `isReleaseDependenciesMissingProblem` is
  true when it is not empty.
- `ProblemDetailException.unreleasedDependencies` lists the drafts of other catalogs a
  `release-dependencies-unreleased` problem (409, from `releaseCatalogDraft`) reports the released
  draft's dependency declarations name, each an `UnreleasedDependency` (`registry`, `namespace`,
  `catalogKey`, `releaseId`, `releaseName`); entries missing a member are dropped, and the list is
  empty for any other problem. `isReleaseDependenciesUnreleasedProblem` is true when it is not
  empty.
- The generated model validators check a member that references a plain string schema, such as
  `CatalogDependencyRequirement.version` (`ReleaseVersion`), as if its constraints were
  written inline. Before, every referenced member was skipped.

### Changed

- `findOperation` breaks a tie between two path templates with as many literal segments by the
  first segment where they differ, a literal winning over a parameter, rather than by comparing the
  templates as strings. `GET /documents/jobs/content` matched both `getGenerationJobStatus` and the
  moved `downloadDocument` (`/documents/{documentId}/content`), and resolved to the latter, so the
  request asked for a PDF. Neither id can be `jobs` or `content` in practice, both being UUIDs.
- **BREAKING:** contract 2.0 addresses a resource by its `key` (#84), a catalog by registry,
  namespace and key, and renders a release rather than a template version. Against 1.4, the
  hand-written API changes as follows:
  - `TemplateDataValidator.validate`, `TemplateSchemaValidator.validate` and
    `ServerTemplateDataValidator.validate` take `(tenantKey, registry, namespace, catalogKey,
    templateKey, data)` in place of `(tenantId, catalogId, templateId, data)`, the registry in its
    path-segment form (`~` for the server's default registry, or named in full, such as
    `acme.com`). `SchemaCache.getOrLoad` / `evict` are keyed the same way. `ValidatingGenerationApi`
    hands a pre-flighting validator the request's `registry`, or `~` when the request leaves it out
    or null.
  - `ServerValidationTarget` takes `variantKey` and `environmentKey` in place of `variantId` and
    `environmentId`, and a `versionRange` (`1.4.0`, `^1.4.0`, sent as the request's
    `versionRange`) in place of `versionId`. Without a range or an environment, the catalog's
    highest release is checked.
  - `ResultCollector.builder().tenantId(…)` is now `.tenantKey(…)`.
  - The generated request parameters and models carry the same renames (`tenantKey`,
    `templateKey`, …, and `key` in place of `slug` and of a create request's `id`).
- Results handed to a `ResultCollector` handler carry the template's catalog as `registry`,
  `namespace` and `catalogKey`, always set, next to `version`, which is null for a result
  rendered from a draft.
- The README no longer mentions the `X-API-Key` header: the contract dropped it, and the client
  only ever sent `Authorization: ApiKey <key>`.
- **Template data is validated by the server, not by a bundled schema compiler.**
  `TemplateSchemaValidator` and `ValidatingGenerationApi` now call `validateTemplateData` through a
  pluggable `TemplateDataValidator`, whose only shipped implementation is
  `ServerTemplateDataValidator`. `ajv` and `ajv-formats` are no longer peer dependencies, optional
  or otherwise, so the package has no optional dependencies at all. The verdict is the server's,
  which is the one that decides what renders.
- **`ValidationFailure.path` is now a JSON Pointer** (`/customer/email`) rather than a dotted key
  (`customer.name`), and a batch item's failures are prefixed `items[0]/customer/email` rather than
  `items[0].customer.name`. Code that split a path on `.` must read pointer segments instead. The
  format is pinned on `TemplateDataValidator`, so every implementation reports it the same way —
  previously each of the five clients reported a different one.
- `ValidatingGenerationApi` no longer pre-validates when the validator asks the server
  (`preflightsGeneration === false`), since the server checks the same data on submit; it translates
  the resulting `template-data-invalid` problem into `TemplateDataValidationException` instead. One
  request instead of two, or instead of one per batch item. A validator that answers in-process
  still pre-flights, batch aggregation included.
- `ProblemDetailException` gained `missingFields`, `invalidFields` and `isTemplateDataProblem`,
  typed views over the members contract 1.4.0 added. They were already reachable through
  `extensions`; this only saves the cast.

### Removed

- `AJV_INSTALL_HINT`, and the Ajv loader behind it. Nothing loads Ajv any more. The worked adapter
  in `test/validation/local/` shows how to validate in-process if you want to.

## [1.4.0] - 2026-09-30

### Changed

- A date property that is `null` in a response is read as `null` instead of `undefined`, matching
  its declared `Date | null` type. Code that checks such a field with `=== undefined` must also
  handle `null`.

## [1.3.1] - 2026-09-21

### Changed

- `JwtSigner` is documented as **experimental**: Epistola Suite may not implement self-signed JWT
  authentication yet. The README's quick start authenticates with an API key.

## [1.3.0] - 2026-09-21

### Added

- **Initial release:** a TypeScript client on the platform's `fetch`, generated with OpenAPI
  Generator (`typescript-fetch`), at feature parity with the Kotlin, Jakarta EE, .NET and Python
  clients. It has no runtime dependencies.
  - `EpistolaClient`: one entry point that assembles identity, API-key or JWT authentication, the
    `Accept` header and RFC 9457 problem parsing. Problem parsing is always installed.
  - `ClientIdentity`: the required `User-Agent` and `X-EP-Node-Id` headers, generated from
    `x-client-identity`.
  - `JwtSigner`: self-signed RS256 and ES256 JWT bearer authentication on `node:crypto`.
  - `ProblemDetailException`: extends the generated `ResponseError` with `typeSlug`, `errors`,
    `validationErrors` and a catch-all `extensions` map. `KnownProblemSlugs` is generated from
    `x-problem-types`.
  - `ResultCollector`: constant-memory NDJSON result streaming with gzip and, where Node supports
    it, zstd, detected from the stream. It polls adaptively, leaves a batch unacknowledged when the
    handler throws, and provides murmur3 partition routing.
  - Client-side JSON Schema validation (`TemplateSchemaValidator`, `ValidatingGenerationApi`) on
    Ajv, an optional peer dependency loaded on first use, and generated `validate<Model>` helpers.
  - `CONTRACT_OPERATIONS`, generated from the spec, so each request asks for exactly the media
    types its operation declares.
