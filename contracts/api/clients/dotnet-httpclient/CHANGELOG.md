# Changelog — Epistola .NET Client

All notable changes to the `Epistola.Contract.Client` package are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). This package's
version tracks the Epistola contract version (`info.version` in the OpenAPI spec), so it releases in
lockstep with the other generated artifacts. The repository-level [CHANGELOG](../../../../CHANGELOG.md)
records contract changes; this file records changes to the hand-written library only.

## [Unreleased]

### Added

- `ResultCollector` can let the server hold a poll until there is a result: `WaitSeconds(20)`, off by default (alpha,
  contract ADR 0017). It then also tells the server when it stops. It sends the `batchToken` of a batch back
  with its acknowledgement whenever the server gives one.

### Changed

- Raised package minimums within their majors: System.IdentityModel.Tokens.Jwt 8.26.0, Polly 8.9.1
  and JsonSubTypes 2.2.0. None of them needs more of Newtonsoft.Json than 13.0.4, which stays.

### Security

- The client no longer brings in a `Microsoft.Bcl.Cryptography` with a known denial-of-service
  vulnerability (CVE-2026-128145, GHSA-jhxf-6qff-p2jg): System.IdentityModel.Tokens.Jwt 8.26.0 needs
  10.0.16, where 8.25.0 accepted 10.0.2. NuGet's audit reported it (NU1903) in projects that
  use the client.

## [2.1.1] - 2026-11-20

## [2.1.0] - 2026-11-19

### Added

- `ResultCollector.GenerationResult` gains `CancelReason`, `Data` and `EditedFields` (alpha,
  contract ADR 0011), appended after `CompletedAt` as optional parameters, and `Status` may be
  `cancelled` for a job created with `interactive`. `Data` is typed and held as the generated
  `GenerateDocumentRequest.Data` (`object`, a Newtonsoft `JObject`), so a result's data goes
  straight back into a request; absent or null members read as null.

### Fixed

- Free-form JSON keeps date-like strings as they arrived. Newtonsoft read them as local
  `DateTime`s and wrote them back in the local time zone, so a string such as
  `"2026-11-19T09:12:00+02:00"` in a request's `data` went out at another offset
  (`EpistolaUnsetPropertyHandler`), and in a response's free-form members (an item's `data`, a
  data contract) came back changed (`generate.sh` now sets `DateParseHandling.None` on the
  generated `ApiClient`'s serializer settings; typed date-time members still parse).
- `ResultCollector.GenerationResult.CompletedAt` is the instant exactly as the server sent it
  (`2026-11-19T08:40:07Z`), instead of the culture's spelling of a parsed date
  (`11/19/2026 08:40:07`).

## [2.0.0] - 2026-11-12

### Fixed

- `ResultCollector.PartitionFor`, `IsMyPartition` and `RoutingKeyToMe` answer as before the
  assignment is known when it names a `Hash` other than `murmur3`, instead of routing with murmur3
  regardless and sending results to other nodes.
- Every generated enum numbers `UnknownDefaultOpenApi` 0 (`generate.sh`), so a value added in a
  later 2.x cannot take its number.

### Added

- `ProblemDetailException.Dependents`, `HeldResources` and `IsCatalogDraftInUseProblem` surface a
  `catalog-draft-in-use` problem (409 from `DeleteCatalogRelease`, which refuses to discard a draft
  something outside it relies on): the drafts of other catalogs whose dependency declarations name
  it, each a hand-written `Epistola.Client.Error.CatalogDraftRef` (`Registry`, `Namespace`,
  `CatalogKey`, `ReleaseId`, `ReleaseName`; a malformed entry is skipped on its own), and the
  resources only it holds that something outside it still uses, as `resourceType/resourceKey`. The
  constructor's `dependents` and `heldResources` parameters are optional. `Environments`,
  `PinnedBy` and `IsReleaseInUseProblem` stay, for `release-in-use`, which no operation answers yet.
- An enum value this client does not know, from a newer 2.x server, reads as the enum's
  `UnknownDefaultOpenApi` member instead of failing the response:
  `Epistola.Client.Json.TolerantStringEnumConverter`, which every generated enum now uses. Every
  generated enum gains that member, so an exhaustive `switch` over one needs an arm for it.
- `KnownValidationCodes`, generated from the contract's `x-validation-codes` registry: one
  constant per code that says why a field of a `validation-error` failed, and `All`. Compare a field
  error's `Code` (`null` when the server sent none) against them, keeping a `default` branch.
- `ProblemDetailException.Help`: the problem type's page with this request's context in its query
  (`?operation=getTemplate`), the contract's new optional base member `help`, or `null` when the
  server sent none. Switch on the type, not on this; open it for hints.
- `ProblemDetailException.RequiredPermission`, `RefusedTenantKey`, `RequiredPlatformRole`,
  `RefusalReason` and `IsForbiddenProblem`: what a `forbidden` problem says was refused (a
  permission in a tenant, access to a tenant, a platform role, or a policy's reason), read from that
  problem only.
- `ProblemDetailException.Behind` and `IsCatalogVersionBehindProblem` (a `catalog-version-behind`
  problem's versions to acknowledge), `Environments`, `PinnedBy` (each a `CatalogReleaseRef`) and
  `IsReleaseInUseProblem` (what a `release-in-use` problem says uses the release), and
  `TiedVariants` and `IsAmbiguousVariantProblem` (an `ambiguous-variant` problem's variants).
- **BREAKING:** `GenerationResult` carries `ReleaseId` and `ReleaseName`, after `Version`. The
  collector parsed result lines by hand and dropped both, so a consumer could not tell which
  draft rendered a document. The record is positional: code constructing one passes the two new
  arguments.
- `ProblemDetailException.MissingBaseVersion`, `MissingBaseFingerprint` and
  `IsMergeBaseMissingProblem` surface the `version` and `fingerprint` members of a
  `merge-base-missing` problem (409, from `MergeIntoCatalogDraft`, alpha): the release to install
  first. They are read from that problem only, since other problems use `version` for other things;
  the constructor takes them as new optional parameters.
- `ProblemDetailException.UnresolvedConflicts` and `IsMergeConflictsUnresolvedProblem` surface the
  `unresolvedConflicts` member of a `merge-conflicts-unresolved` problem (409, from
  `MergeIntoCatalogDraft`, alpha): each conflict without a resolution, as
  `resourceType/resourceKey`. Entries that are not strings are skipped; the constructor takes it as
  a new optional `unresolvedConflicts` parameter.
- `ProblemDetailException.ReadOnlyReason` and `IsCatalogReadOnlyProblem` surface the
  `readOnlyReason` member of a `catalog-read-only` problem (409, from any write to a catalog that
  cannot be changed): `editing-disabled` or `supplied-by-epistola`, kept as the string the server
  sent. A member that is not a string reads as `null`. The constructor takes it as a new optional
  `readOnlyReason` parameter.
- `ProblemDetailException.MissingDependencies` and `IsReleaseDependenciesMissingProblem` surface the
  `missingDependencies` member of a `release-dependencies-missing` problem (409 from
  `DeployCatalogRelease`): each dependency release that cannot be had, as a hand-written
  `Epistola.Client.Error.MissingDependency` (`Registry`, `Namespace`, `CatalogKey`,
  `Version`, `Reason`). `Reason` is the string the server sent, so a reason a later contract
  adds is not lost; `MissingDependency.Reasons` holds the one named today, `Unavailable`. A malformed entry is
  skipped on its own; an absent member is an empty list. The exception's constructor takes it as a
  new optional `missingDependencies` parameter, so existing call sites compile unchanged.
- `ProblemDetailException.UnreleasedDependencies` and `IsReleaseDependenciesUnreleasedProblem`
  surface the `unreleasedDependencies` member of a `release-dependencies-unreleased` problem (409
  from `ReleaseCatalogDraft`): each draft of another catalog the released draft's dependency
  declarations name, as a hand-written `Epistola.Client.Error.UnreleasedDependency` (`Registry`,
  `Namespace`, `CatalogKey`, `ReleaseId`, `ReleaseName`). A malformed entry is skipped on its own; an
  absent member is an empty list. The constructor takes it as a new optional
  `unreleasedDependencies` parameter.
- The generated `Validate()` extensions check a member that references a plain string schema, such
  as `CatalogDependencyRequirement.Version` (`ReleaseVersion`), as if its constraints were
  written inline. Before, every referenced member was skipped.

### Changed

- **BREAKING:** generated members and parameters carry their plain name, never a `Var`/`var`
  prefix. A `version` member is `Version`, renamed from 1.4's `VarVersion` (constructor argument
  `version`, from `varVersion`); 1.4 had it on `ReleaseCatalogResponse`, `ImportTemplateDto` and
  `ImportTemplateResultDto`. The `base` and `namespace` members, new in 2.0, are `Base` and
  `Namespace`; their parameters, in model constructors and API operations alike, are `@base` and
  `@namespace`, since both are C# keywords. Only code that passes them as named arguments sees the
  `@`. JSON names are unchanged. `generate.sh` maps the parameters (`--parameter-name-mappings`),
  renames the `Var`-prefixed properties the generator's reserved-word escaping leaves, and fails
  when any `Var`-prefixed identifier remains.
- **BREAKING:** the result collector's `GenerationResult.Registry`, `Namespace` and `CatalogKey`
  are non-nullable `string`s: every result line names its catalog. A line without one of them is
  malformed and `CollectOnce()` throws a `FormatException`. `Version` stays nullable (null
  for a document rendered from a draft). `Status` carries the lowercase wire value, `completed` or
  `failed`; compare against those, not `COMPLETED` / `FAILED`.
- **BREAKING:** `MissingDependency.Reasons.Unavailable` is `"unavailable"`, the lowercase wire
  value, in place of `"UNAVAILABLE"`.
- The README no longer mentions the `X-API-Key` header, which the contract no longer defines; the
  client never sent it. API keys go out as `Authorization: ApiKey <key>`, as before.
- The README documents the `…WithHttpInfo` variants for reading the `Location` and `ETag` response
  headers, and conditional updates with `ifMatch`, using `UpdateCatalogRelease`.
- **BREAKING:** `EpistolaMediaTypeHandler.VendorJson` and the result collector send
  `application/vnd.epistola.v2+json` and `application/vnd.epistola.v2+ndjson`, the contract 2.x media
  types. A 2.x server refuses the 1.x ones.
- **BREAKING:** contract 2.0 addresses a resource by its `key` (epistola-app/epistola-contract#84),
  a catalog by registry, namespace and key, and renders a release rather than a template version.
  Against 1.4, the hand-written library changes as follows, with no deprecated aliases kept:
  - The `Validate` methods of `ITemplateDataValidator`, `TemplateSchemaValidator` and
    `ServerTemplateDataValidator` take `(tenantKey, registry, namespace, catalogKey, templateKey,
    data)` in place of `(tenantId, catalogId, templateId, data)`. The registry is the path segment:
    `~` (`ITemplateDataValidator.DefaultRegistry`) for the server's default registry, or a name in
    full (`acme.com`). `ValidatingGenerationApi` hands a validator `~` for a request whose
    `registry` is unset, passes a named registry on as given, and takes `tenantKey`.
  - `ServerTemplateDataValidator` no longer takes a version id. `versionRange` (sent as the
    request's `versionRange`) and `environmentKey` select the release; with neither, the catalog's
    highest release is checked. Its `variantId` and `environmentId` parameters are `variantKey` and
    `environmentKey`.
  - `ResultCollector.Builder().TenantId(…)` is `TenantKey(…)`.
  - The result collector's `GenerationResult.TemplateId` / `VariantId` are `TemplateKey` /
    `VariantKey`, and `VersionId` is `Version`, the release's version (null for a draft). It gains
    `Registry`, `Namespace` and `CatalogKey`, then `ReleaseId` and `ReleaseName`. It is a
    positional record, so code constructing it positionally must follow the new parameter list.
- The reference in-process validator to copy, `NJsonSchemaTemplateDataValidator` under
  `test/Epistola.Client.Tests/Validation/Schema/Local/`, takes the release whose template
  schema it holds data to, because a template is now read from a release of its catalog. The shipped
  validators are unchanged: `validateTemplateData` is not addressed by release.
- **Template data is validated by the server, not by a bundled library.** `TemplateSchemaValidator`
  and `ValidatingGenerationApi` now call `validateTemplateData` through a pluggable
  `ITemplateDataValidator`, whose only shipped implementation is `ServerTemplateDataValidator`.
  **The `NJsonSchema` package reference is gone**, so installing this client no longer pulls in a
  schema library. The verdict is the server's, which is the one that decides what renders.
- **`ValidationError.Path` is now a JSON Pointer** (`/customer/email`) rather than NJsonSchema's
  `#/customer.name`, and **`Keyword` is a JSON Schema keyword** (`type`, `required`, `minLength`)
  rather than NJsonSchema's `ValidationErrorKind` name (`StringExpected`, `PropertyRequired`). A
  batch item's errors are prefixed `items[0]/customer/email`. Code that matched on either value
  must be updated; both formats are now pinned on `ITemplateDataValidator`, so every implementation
  reports them the same way.
- `ValidatingGenerationApi` no longer pre-validates when the validator asks the server
  (`PreflightsGeneration` is `false`), since the server checks the same data on submit; it
  translates the resulting `template-data-invalid` problem into `TemplateDataValidationException`
  instead. One request instead of two, or instead of one per batch item. A validator that answers
  in-process still pre-flights, batch aggregation included.
- `ProblemDetailException` gained `MissingFields`, `InvalidFields` and `IsTemplateDataProblem`, and
  `ProblemDetailHandler.ParseProblem` reads the two arrays contract 1.4.0 added; it had been
  discarding them. The new constructor parameters are optional, so existing call sites compile
  unchanged.
- `TemplateSchemaValidator` and `ValidatingGenerationApi` take either an `ITemplatesApi` or an
  `ITemplateDataValidator`. The `ISchemaCache?` parameter is gone.

### Removed

- `ISchemaCache` and `TtlSchemaCache`. They were typed on NJsonSchema's `JsonSchema`, so they could
  not survive dropping the library. Caching a fetched schema is an in-process validator's concern;
  the reference adapter under `test/Epistola.Client.Tests/Validation/Schema/Local/` shows one.

## [1.4.0] - 2026-09-30

### Changed

- Raised the package minimums, which NuGet installs by default: System.IdentityModel.Tokens.Jwt
  8.23.0, Polly 8.8.0, NJsonSchema 11.6.1, Newtonsoft.Json 13.0.4 and JsonSubTypes 2.1.0.
- Deprecated model properties are marked `[Obsolete]`, which newly includes
  `UpgradeCatalogRequest.IncludeNewSlugs`. Projects that treat warnings as errors and set it will
  see CS0612.

## [1.3.1] - 2026-09-21

### Changed

- `JwtSigner` is documented as **experimental**: Epistola Suite may not implement self-signed JWT
  authentication yet. The README's quick start authenticates with an API key.

## [1.2.0] - 2026-09-03

### Changed

- **Source-breaking:** `SchemaCache.GetOrLoad` and `TtlSchemaCache.Evict` take the catalog id, so custom cache implementations must be
  updated.

### Fixed

- `ResultCollector` could busy-loop after a burst of results or a server outage; the backoff is now
  floored at the minimum interval. **Anyone running a collector should upgrade.**
- The routing-key helper returned keys that routed to other nodes.
- The template schema cache ignored the catalog, so two catalogs holding the same template id
  shared one schema.
- Partition lookup divided by zero when the server reported no partitions.
- Partial updates sent `null` for every unset field, so a `PATCH` erased fields the caller never
  touched. The builder now installs a handler that omits unset top-level properties.
- Result collection dropped the base path of a base URL without a trailing slash, so polling went
  to `/tenants/…` instead of `/api/tenants/…`.

## [0.15.0] - 2026-07-28

### Changed

- **Breaking:** generated portable template models use the catalog contract's canonical names,
  without the `Dto` suffix.

## [0.14.0] - 2026-07-23

### Added

- `ApiKeyAuth` and `EpistolaHttpClientBuilder.ApiKey(...)` authenticate with
  `Authorization: ApiKey <key>`. The server still accepts the deprecated `X-API-Key`.

## [0.12.0] - 2026-07-17

### Added

- **Initial release:** a .NET 8 client generated with OpenAPI Generator (`csharp` / `HttpClient`),
  at feature parity with the Kotlin client.
  - `ClientIdentity`: the required `User-Agent` and `X-EP-Node-Id` headers.
  - `JwtSigner`: self-signed RSA and EC P-256 JWT bearer authentication.
  - `ProblemDetailException` and the opt-in `ProblemDetailHandler` for RFC 9457 errors, with
    `KnownProblemSlugs` generated from `x-problem-types`.
  - `EpistolaMediaTypeHandler`, which sends the versioned `application/vnd.epistola.v1+json` media
    type instead of the generator's `application/json`.
  - `EpistolaHttpClientBuilder`, which chains these handlers into an `HttpClient`.
  - `ResultCollector`: constant-memory NDJSON result streaming with gzip (optionally lz4 and zstd),
    adaptive polling and murmur3 partition routing.
  - Client-side JSON Schema validation (`TemplateSchemaValidator`, `ValidatingGenerationApi`) and
    generated `Validate()` extension methods.
