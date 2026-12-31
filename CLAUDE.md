# Claude Code Instructions for Epistola Contract

This is the **contract-first API repository** for the Epistola document generation platform. The OpenAPI specification is the single source of truth, and all client libraries and server stubs are generated from it.

## Project Overview

Epistola is a document template management and generation system. This repository defines the API contract and generates:
- **Kotlin client** using Spring RestClient (for consuming the API)
- **Java client** using MicroProfile Rest Client, for Jakarta EE application servers
- **Java client** using the JDK's `HttpClient` and Jackson 2, for applications without a framework
- **.NET client** using HttpClient, a **Python client** using urllib3, a **Node.js client**
  (TypeScript, on the platform's `fetch`) and a **PHP client** without package dependencies
- **Kotlin server stubs** using Spring Boot 4 (for implementing the API)

It also defines the **portable catalog contract** (`contracts/catalog`), the archive format catalogs
are exchanged in, published as `app.epistola.contract:epistola-catalog` (Maven) and
`@epistola.app/epistola-catalog` (npm). See "The portable catalog contract" below.

## Repository Structure

```
epistola-contract/
├── contracts/api/openapi.yaml              # Root OpenAPI spec (source of truth)
├── contracts/api/                # REST API contract and derived projects
│   ├── paths/                     # Endpoint definitions
│   │   ├── templates.yaml
│   │   ├── variants.yaml
│   │   ├── generation.yaml
│   │   └── ...
│   └── components/
│       ├── schemas/               # Data models (DTOs, requests, responses)
│       └── responses/             # Shared error responses
│   ├── clients/kotlin-spring-restclient/  # Generated Kotlin client (Spring Boot 3 / Jackson 2), deprecated
│   ├── clients/kotlin-spring4-restclient/ # The same client for Spring Boot 4 / Jackson 3
│   ├── clients/jakarta/                   # Generated Jakarta EE client
│   ├── clients/java/                      # Generated Java client without a framework
│   ├── clients/dotnet-httpclient/         # Generated .NET client
│   ├── clients/python-urllib3/            # Generated Python client
│   ├── clients/nodejs-fetch/              # Generated Node.js client
│   ├── clients/php/                       # Generated PHP client (being built, ADR 0016)
│   └── server-stubs/kotlin-springboot4/   # Generated Spring server stubs
├── contracts/catalog/             # Portable catalog contract (Kotlin + npm)
│   ├── schemas/                   # Versioned wire schemas (catalog-manifest-vN, resource-detail-vN)
│   ├── fixtures/v1/               # Published golden fixtures (wire-vN, migrations/, conformance/)
│   ├── src/main/kotlin/           # Model, migration, validation, canonical fingerprints
│   └── ts/                        # npm facade over the generated wire types
├── openapi.yaml                   # Bundled spec (generated, gitignored)
├── Makefile                       # Build commands
└── redocly.yaml                   # Spec validation rules
```

## Key Commands

```bash
make lint          # Validate OpenAPI spec
make bundle        # Bundle spec into openapi.yaml
make build         # Build every client, the server stubs and the catalog
make build-jakarta # Build the Jakarta EE client only
make build-java    # Build the Java client without a framework only
make build-node    # Build the Node.js client only
make build-php     # Build the PHP client only
make mock          # Start mock server on localhost:4010
make conformance   # Check every client behaves identically on the wire
make breaking      # Check for breaking changes vs main
make append-only   # Check members and parameters are only appended within the major
```

## Working with the OpenAPI Spec

### Every contract change updates and tests every client

**A change to the contract is not done until every client is updated for it and tested against
it** — the Kotlin, Jakarta EE, Java, .NET, Python, Node.js and PHP clients, and the server stubs. This
applies to every change: new operations, changed schemas, deprecations, media types, parameters, and
headers. It is not done when the spec lints and the modules compile.

- **Updated** covers the hand-written layer, which does not regenerate. That means each client's
  README examples and operation names, guard tests that enumerate the generated APIs (such as
  Jakarta's `GeneratedApiContractTest`), the problem parsers, build-file comments, and the
  conformance drivers. Search every client for the names you changed. Do not stop at the first
  client that mentions them.
- **Tested** means each client performs the new or changed behaviour on the wire. Compiling does
  not count: a generated method that compiles can still fail every call, which is exactly what the
  Kotlin client's binary downloads did. Add the action to **all six** conformance drivers (the two
  Java clients share one, as do the two Kotlin builds) and a scenario in
  `contracts/api/conformance/scenarios/` (see "Cross-client conformance" below).
  Adding it to one client's own tests does not count either.
- Run `make build` and `make conformance`, and report the results per client.
- **A catalog change is a contract change too.** The server stubs build against the catalog
  source (`includeBuild`) and expose its Kotlin types, and `x-epistola-catalog-contract` in
  `openapi.yaml` declares the catalog wire version. Searching the API for the field you changed
  finds nothing, so it looks catalog-only. Run `make build` and `make conformance` anyway.
- Contract changes go in the root `CHANGELOG.md`. The per-client changelogs (.NET, Python, Node.js, PHP)
  record changes to their hand-written libraries only.

### Adding a New Endpoint

1. **Add path definition** to the appropriate file in `contracts/api/paths/`
2. **Add schemas** to `contracts/api/components/schemas/` (create new file if needed)
3. **Reference in contracts/api/openapi.yaml**:
   - Add path reference under `paths:`
   - Add schema references under `components: schemas:`
4. **Validate**: `make lint`
5. **Test generation**: `make build`
6. **Update every client** for the new operation (see above)
7. **Test it in every client**: add a driver action to all six conformance drivers and a scenario,
   then run `make conformance`

### Schema File Pattern

Each schema file contains related types. Example structure:
```yaml
# contracts/api/components/schemas/example.yaml
ExampleDto:
  type: object
  required:
    - id
    - name
  properties:
    id:
      type: string
    name:
      type: string

CreateExampleRequest:
  type: object
  required:
    - name
  properties:
    name:
      type: string
```

### Path File Pattern

```yaml
# contracts/api/paths/example.yaml
example-collection:
  parameters:
    - name: tenantKey
      in: path
      required: true
      schema:
        $ref: '../components/schemas/identifiers.yaml#/TenantKey'
  get:
    operationId: listExamples
    tags:
      - Examples
    responses:
      '200':
        content:
          application/vnd.epistola.v2+json:
            schema:
              $ref: '../components/schemas/example.yaml#/ExampleListResponse'
```

### Content Type

All endpoints use versioned media type: `application/vnd.epistola.v2+json`

### Common Patterns

- **Tenant scoping**: All resources are scoped under `/tenants/{tenantKey}/` (the server prefixes
  `/api`); a catalog's content under `…/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}/`
- **Keys, not IDs**: a `key` is a resource's public address within its parent; an `id` is a
  generated identifier (`documentId`, `requestId`, …). A release's `releaseId` is the
  exception: server-assigned, yet it addresses the release, like its version once released
- **Release, version, range**: a catalog's *release* is the object (status `draft` or `released`,
  by `releaseId`, keeping its id and name when released); its number is always `version`, and every
  member called `version` is one; a range is always `versionRange`. "Publish" only means making a
  catalog available in a registry, never releasing
- **Key and number rules are named, in `components/schemas/identifiers.yaml`**: `ResourceKey`
  (template, variant, stencil, theme, attribute, code list, font, image, data example; 3–50, a
  leading digit allowed because these keys used to be UUIDs; the same in catalog wire v8),
  `TenantKey` and `Namespace` (letter first, 3–63), `CatalogKey` (3–50), `EnvironmentKey` (3–30),
  `Registry` (a DNS name with a dot) and `RegistryOrDefault` (or `~`), `ReleaseVersion`,
  `CatalogReleaseId`, `CatalogReleaseRef`, `Fingerprint`
- **Never write a key or number pattern inline**: reference `identifiers.yaml#/<Rule>`; a nullable
  use is `oneOf: [{$ref: …}, {type: 'null'}]`. The bundle inlines the rules inside
  `multipart/form-data` bodies only (`normalize-bundle.mjs`), because generators mishandle refs there
- **Error responses**: Reference the problem responses in
  `../components/responses/problem-responses.yaml` (e.g. `#/NotFoundError`, `#/ConflictError`) and
  `../components/responses/auth-errors.yaml`
- **Validation errors**: Reference `../components/responses/problem-responses.yaml#/ValidationFailedError`
- **Enum values** are lowercase, kebab-case when multiword (`in-progress`, `api-key`), except values
  owned by the catalog wire format (such as `PageFormat`)
- **Counts and timestamps**: a count of items is `total`; a last change is `lastModified`
- **Created resources**: a 201 carries `Location`; a 202 that starts a job carries the job's `Location`
- **Append only within a major**: a minor version adds members and parameters after the existing
  ones, and a new one as optional; only a major version reorders them. The generated clients take
  them positionally, so an insertion compiles and shifts every later argument. `make append-only`
  (gating in CI) compares with the latest release of the major
- **Concurrency**: every update returns `ETag` and accepts `If-Match` (412 `resource-modified`); Jakarta
  has a `…WithHttpInfo` sibling for every operation declaring `ETag` or `Location`

## API Domain Model

The Epistola API manages:

1. **Tenants** - Multi-tenant isolation
2. **Templates** - Document templates with JSON Schema for input validation
3. **Themes** - Reusable style collections
4. **Environments** - Deployment contexts (staging, production); each serves the releases it deploys:
   released ones, possibly several per catalog, and at most one draft per catalog, rendered live (never in
   an environment marked `production`). A request naming no `versionRange` gets the deployed draft, else the
   highest release; a range or number matches releases only. Rollback is undeploying the newer release
5. **Variants** - Language/brand variations of templates, edited in a draft release
6. **Releases** - A draft (editable, no version) or released (immutable, with a `version`). Every
   release has a `releaseId` and keeps it and its name when it is released; a released release is
   addressed by either.
   A catalog has any number of drafts, all alike: each named, started from a release (its fixed **base**) or another draft, and released on its
   own, given its version from what it changed against its base (a fix to an older line is `1.4.1` after
   `2.0.0`). Drafts are independent copies: nothing is merged, and a draft is **behind** releases
   whose version is below the one it would get (above its base, or released after it started). In a
   draft, a dependency may name another catalog's draft; releasing takes such drafts along
   (`releaseDependencies`) or is refused (ADR 0002). Importing an archive (`importCatalog`) installs
   the release it carries next to the catalog's other releases, never into a draft. Nothing is
   upgraded: a catalog with a source (`CatalogDto.source`) lists the releases it offers that the
   tenant lacks (`listAvailableCatalogReleases`, older lines included) and installs one fetched from
   it the same way (`installCatalogRelease`), with nothing updated in place or removed; a source
   that cannot be used is 503/502 `catalog-source-unavailable`. There are no catalog types: whether
   a catalog can be changed is the installation's (`CatalogDto.editable`, `readOnlyReason`), and
   every write to one that cannot is 409 `catalog-read-only`
7. **Generation** - Async document generation with batch support, from a release, or from a draft
   deployed to the environment the request names

### Template Hierarchy

```
Tenant
├── Catalog (identified by registry + namespace + key; `~` in a path = the default registry)
│   └── Release (by `releaseId`; once released also by its version): draft or released
│       │   draft (from a release, its base, or another draft)
│       │     ──release (versioned from what changed against the base)──▶ released (immutable)
│       └── Template (with data contract) → Variant, Stencil, Theme, …
│           each new / modified / ready / released against the release's base
└── Environment ─ deploys ─▶ Releases of each Catalog: releases (the highest that matches) and at
                                most one draft (rendered when a request names no `versionRange`; not in production)
```

## Build System

- **Gradle** with Kotlin DSL for client/server modules
- **OpenAPI Generator** for code generation
- **Redocly CLI** for spec validation and bundling
- **Prism** for mock server

### Generated Code Location

- Kotlin client: `contracts/api/clients/kotlin-spring-restclient/build/generated/`
- Jakarta client: `contracts/api/clients/jakarta/build/generated/`
- Java client: `contracts/api/clients/java/build/generated/`
- Server: `contracts/api/server-stubs/kotlin-springboot4/build/generated/`

Generated code is NOT committed - rebuilt from spec each time.

### Shared build logic

`contracts/api/build-logic/` holds the Gradle scripts the JVM builds share
(`apply(from = "$rootDir/../../build-logic/…")`):

- `contract-version.gradle.kts` — group and version, derived from the spec.
- `contract-spec-model.gradle.kts` — reads the bundled spec into the plain-data model the JVM
  clients and the server stubs all generate from: problem types, the client-identity registry,
  constrained schemas, and the contract version. Each build emits its own language from that
  model; only the emitted syntax is per-module. Add a constraint keyword or change a registry's
  shape here, not in the individual build files.

- `java-client.gradle.kts` — emits those constants and `ModelValidation` as Java, for both Java
  clients, each in its own package.

### The two Java clients share source

`clients/java` compiles part of `clients/jakarta`'s source, and the tests that go with it, with the
package renamed: result collection, template-data validation and the problem types. The lists are in
its `build.gradle.kts`, and its build refuses a shared file that uses a `jakarta.*` API. So:

- What differs per HTTP or JSON stack belongs in a class each client has of its own, such as
  `CollectResponse`, not in a shared one.
- A change to a shared file changes both clients: build both.
- The conformance driver is shared the same way. What differs is in `Client` and `Reply`, of which
  each driver directory has its own.

`clients/java` also rewrites part of the generator's output, and its build fails when a rewrite no
longer matches. After a generator upgrade, read what changed before adapting the rewrite.

### Shared protocol logic

`contracts/api/protocol-java/` holds the wire-protocol behaviour that is neither generated nor
language-specific, used by the JVM clients and the server stubs:

- `PartitionRouting` — the partition math and `routingKeyToMe`
- `PollBackoff` — the adaptive result-collection polling policy
- `UserAgent` — the `User-Agent` grammar, **both** formatting (clients) and parsing (server)
- `ProblemTypeUris` — problem `type` URI ↔ slug, used in opposite directions by client and server
- `Murmur3` — the hash the server assigns partitions with
- `ProtocolJwtSigner` — self-signed JWT minting on plain `java.security`, no JOSE library
- `Compression` — result-collection decompression, chosen by sniffing the stream's magic bytes
  rather than trusting `Content-Encoding`

**It is not published.** Each consumer adds `src/main/java` to its own source set
(`epistolaProtocolSources` in their builds) and compiles the classes into its own jar, so it adds
nothing to the published surface and no consumer gains a coordinate to resolve. Its own
Gradle build exists to keep the logic under test in isolation; CI builds it, nothing publishes it.

This rests on an assumption worth stating, because it is what makes source inclusion safe: **an
application takes one of these artifacts, not two.** It is either a Spring application calling
Epistola, or a Jakarta EE application calling Epistola, or a Java application without either, or an
implementation of the API — never a combination, and never two clients.

All these jars therefore carry `app.epistola.protocol.*` at the same FQCN, which would be a split
package if two of them ever met on one classpath. They are released in lockstep so the bytecode
matches and a flat classpath resolves it harmlessly, but JPMS and OSGi reject split packages
outright. If a consumer ever genuinely needs two — implementing the API while calling another
Epistola instance, say — relocate the classes per artifact: a `Copy` with a package-rewriting
filter over five files in each build, no plugin required.

It is **Java, not Kotlin**, so the Java clients do not compile in a dependency on
kotlin-stdlib. It has **no dependencies**; `ProtocolContractTest` asserts that, because whatever it
gains is gained by every consumer.

The package is `@NullMarked` (JSpecify, `compileOnly`). Kotlin consumers **must** set
`-Xjspecify-annotations=strict`, or the annotations are silently ignored and they get platform
types back. Both Kotlin builds set it; the flag carries a comment saying why.

### Contract constants are generated, not copied

Anything both sides of the wire must agree on lives in a machine-readable spec extension and is
generated into every module that needs it. No module depends on another to get them — the clients
are standalone artifacts, and the Jakarta client ships no runtime dependencies at all.

| Extension | Generates | Into |
| --- | --- | --- |
| `x-problem-types` | `KnownProblemSlugs`, the problem-type base URI | Kotlin client, Java clients, server stubs |
| `x-validation-codes` | `KnownValidationCodes` — why a field of a `validation-error` failed: constraint, template and domain codes; the template codes are held to the catalog's `TemplateValidationCodes` | every client, server stubs |
| `x-client-identity` | `ContractIdentity` — the `X-EP-Node-Id` header name and the `User-Agent` product grammar | Kotlin client, Java clients, server stubs |
| the registry's problem schemas | `ProblemExtensionMembers` — the members each problem body adds to the RFC 9457 base (`errors`, `validationErrors`) | Kotlin client, Java clients, server stubs |
| the operations' content types | `ContractMediaTypes` — the versioned vendor media types, which carry the API major version | Kotlin client, Java clients (and the server build's `produces` rewrite) |

The clients write those headers and the server parses them, so a divergence would make every
request from that client unidentifiable with nothing else to catch it. When you change one of
these registries, expect tests in all these modules to fail — they pin the literals on purpose.

### The problem-type registry and code that follows it

The machine-readable problem-type registry is the **`x-problem-types` extension** at the top
of `contracts/api/openapi.yaml`. Automation keeps most consumers aligned with it:

- `KnownProblemSlugs` is **generated** from it in every JVM module — the clients and the
  server stubs (`generateProblemSlugs` task in each build). Do not edit them by hand.
- `contracts/api/scripts/check-error-registry.sh` (run by `make lint` and CI) fails when
  `contracts/api/docs/error-types.md` disagrees with `x-problem-types`.
- Guard tests (`ProblemRegistryTest` in each module's `.../error/` test package) fail when the
  hand-written helpers drift from the registry.

When you add, rename, or change a problem `type`, update in the same change:

- `x-problem-types` in `contracts/api/openapi.yaml` AND the table in `contracts/api/docs/error-types.md` (the check
  script holds them together).
- The response components in `contracts/api/components/responses/problem-responses.yaml` /
  `auth-errors.yaml`, and any new problem-detail schema in `errors.yaml` (register it in
  `contracts/api/openapi.yaml` under `components.schemas`; if it should reuse Spring's native
  `ProblemDetail` on the server, add it to `schemaMappings` in the server `build.gradle.kts` —
  and to `.openapi-generator-ignore` if it is allOf-composed).
- **Server** `ProblemDetails.kt`: a builder + `*_PROPERTY` constant for any new extension member
  (following `validation` / `ERRORS_PROPERTY`), and a delegating entry in the compatibility
  `KnownSlugs` object (`const val X = KnownProblemSlugs.X`) — `ProblemRegistryTest` fails until
  that object covers every generated slug. The slug *values* are generated; only that
  compatibility shim is hand-written.
- **Kotlin client**: only if the problem carries a new extension member — extend
  `ProblemDetailErrorHandler.parseProblem` to surface it on `ProblemDetailException`
  (with an `isXxxProblem` flag, following `errors`/`validationErrors`).
- **Jakarta client**: the same, in `ProblemDetailParser.parse` and `ProblemDetailException`
  (`app.epistola.client.jakarta.error`).
- **Java client**: the same, in the classes of those names in `app.epistola.client.java.error`. Keep
  the getters equal to the Jakarta client's: `ProblemDetailParserTest` is shared.
- **Node.js client**: the same, in `src/error/problemDetailParser.ts` and
  `ProblemDetailException`; the member names come from the generated `ProblemExtensionMembers`.
- **PHP client**: the same, in `ProblemDetailException` (`src/Exception/`).
- The `when (e.typeSlug)` example / helper example in each module `README.md`.
- The unit tests in each module's `.../error/` test package.

## The portable catalog contract

`contracts/catalog` is a separate compatibility boundary from the API. It defines `catalog.json` and
the resource-detail documents inside a catalog archive, plus the migration, validation and
fingerprinting that Suite (which authors and imports catalogs) and Exchange (which publishes them)
both run. Build it with `make build-catalog`. `contracts/catalog/docs/` holds the detail, and
`AGENTS.md` ("Catalog Contract Parity") lists the representations that must stay in sync.

### A released wire version is never tightened

`schemaVersion` is catalog-wide. Once a version ships, archives valid under it must stay valid at
that number, so any change that is not round-trip compatible needs a new version:

- Add `catalog-manifest-vN` and `resource-detail-vN` schemas, keep the previous ones, and point the
  unversioned schemas at the new version.
- A new component type, or a new member of `TemplateDocument`, `Node` or `Slot`, needs a new wire
  version too, although the schemas would accept it at the old one. A catalog library at the old
  version refuses an unknown component node by node (`TEMPLATE_NODE_TYPE_UNSUPPORTED`), and a client
  that reads a template document through the API writes it back without the new member. At a new
  wire version, an older installation refuses the archive as a whole (`CATALOG_SCHEMA_TOO_NEW`), and
  "Compatibility within 2.x" in `openapi.yaml` tells API clients what that means for them.
- Bump `CatalogWireSchema.CURRENT_VERSION` and add an explicit `CatalogV{N-1}ToV{N}Migration`, with
  golden fixtures under `fixtures/v1/migrations/` and a `fixtures/v1/wire-vN/` copy. Bump the
  `conformance/` fixtures to the new version.
- A migration **repairs** what it can with a `CatalogMigrationNotice`, as the v6→v7 keyword
  normalization does. Input that was already invalid under the old version stays a finding. Never
  launder it.
- If the migration rewrites content a fingerprint covers, verify the old fingerprint against the
  source content too (see `CatalogCanonicalizer.matchesSourceV4Fingerprint`), or every migrated
  archive reports a fingerprint mismatch.
- Bump `x-epistola-catalog-contract.wireSchemaVersion` in `openapi.yaml`. The server stubs'
  `CatalogContractVersionTest` fails until you do.

### Rules consumers enforce live here, once

A rule both producers and consumers apply, such as the keyword limits in `CatalogKeywords`, is
defined in the catalog module and exported to Kotlin and TypeScript. Tests hold it to the schema,
so Suite and Exchange stop keeping their own copies. Enforce it in the migrator's wire check and
in `CatalogValidator`, **not in model constructors or Jackson binding**. Exchange rebinds manifests
it stored under older versions with plain Jackson, and those must keep loading.

TypeScript types are generated with json2ts. It renders an array bound (`maxItems`) as a union of
every tuple length, which makes a plain `string[]` unassignable. `generate-schema-types.mjs` turns
that off for the manifest, and `test/wire-types.ts` guards it.

## Validation

The spec is validated with Redocly using these rules:
- `operation-operationId`: Required (error)
- `operation-summary`: Recommended (warn)
- `no-unresolved-refs`: Required (error)
- `operation-4xx-response`: Recommended (warn)
- `security-defined`: Required (error)

## Testing Changes

1. Run `make lint` to validate spec syntax
2. Run `make bundle` to create bundled spec
3. Run `make build` to verify client/server generation compiles (necessary, not sufficient)
4. Run `make mock` to test endpoints with mock server
5. Run `make conformance` to check every client still behaves identically on the wire. New or
   changed operations need a driver action and a scenario first, or this passes without testing
   them

### Cross-client conformance

`contracts/api/conformance/` holds the suite that keeps the clients behaving the same way to
one server. A scripted server plays a scenario's responses back, records every request, and judges
that record against the scenario; each client contributes a driver that asks the server what to do
and **asserts nothing**.

The expectations therefore live in exactly one place, `conformance/scenarios/*.yaml`, and a scenario
written once is enforced against every client. That is the point: separate test suites
cannot hold the clients to one behaviour, because nothing keeps them in step.

When you change anything both sides of the wire agree on — an identity header, a media type, the
collect request shape, the backoff policy, an auth scheme — add or update a scenario. Do **not** add
the assertion to one client's tests and leave the others; that is the failure mode this exists
to prevent.

`conformance/README.md` has the driver contract, the scenario vocabulary, and the two shipped
defects the suite found on its first run.

### The Node.js client

`contracts/api/clients/nodejs-fetch/` is TypeScript on the platform's `fetch`
(openapi-generator `typescript-fetch`), published as `@epistola.app/epistola-client`. Its
`generate.sh` copies the stock output to `src/generated/api/` and `gen/generate-derived.mjs`
emits the contract constants next to it — the same registries the JVM modules generate from,
read the same way as `build-logic/contract-spec-model.gradle.kts`, plus `CONTRACT_OPERATIONS`,
which the client's request middleware uses to set the `Accept` header the generator never does.
Both are gitignored. Tests are `node:test` against the compiled tree (`pnpm test`). Its
conformance driver is `conformance/drivers/node/`.

### The PHP client

`contracts/api/clients/php/` is described in contract ADR 0016. It has no
package dependencies, and none may be added: `require` holds PHP and its extensions only. Its own
generator, `gen/generate.mjs`, writes the models, operations and contract constants to `generated/`
(gitignored), and stops on a schema shape it does not know. It reads the registries through
`contracts/api/scripts/spec-model.mjs`, which the Node.js client's generator shares: a change there
affects both. `php.sh` runs PHP and Composer: the installed PHP when it is 8.5 or later, else the
official image with Podman or Docker. `pack.sh` makes the Composer package, which is only attached to the GitHub
release: it is not on Packagist yet. Composer accepts no other pre-release names than `alpha.N`, `beta.N` and
`rc.N`, so a release with another one fails. `EPISTOLA_TRANSPORT=guzzle|symfony` runs the conformance suite over
that HTTP client (`PsrTransport`). Anything that takes a request, a response or a credential marks it
`#[\SensitiveParameter]`; `ApiKeyTest` checks the trace.

Result collection is by hand (`src/Collect/`), as a stream of lines fits no generated method. An
acknowledgement is sent once, and a batch without its `_meta` line is an error.

## Branching Strategy

This project uses a **trunk-based** development model with releases from `main`:

- **`main`** is the only long-lived branch. All development happens here.
- **Snapshots** are published on every push to `main`; feature snapshots on every push to `feature/*`.
  The Maven artifacts of both go to **GitHub Packages**; Maven Central receives releases only.
- **Releases** are only ever started by hand, by publishing a GitHub Release (`make release`). No push
  releases anything, on any branch.
- **Release branches** (`release/X.Y`) can be created for hotfixing older versions; they release the
  same way as `main`, with `make release` on the branch.
- **Pre-releases** (`make release PRERELEASE=alpha.1` → `v<info.version>-alpha.1`) may also come from
  a `feature/*` branch. The GitHub Release is marked pre-release (the workflow refuses a mismatch), and
  neither the mock-server image nor the docs move `latest`. A pre-release **stays on GitHub** (GitHub
  Packages, ghcr.io, files on the GitHub Release) and **never goes to npm, NuGet, PyPI or Maven
  Central**: nothing can be withdrawn there, and Central counts every release against the
  organization's monthly limit (the `epistola` org: about 7) and refuses releases once it has been over
  it for a month, which is what blocked 2.1.2. Keep it that way.
- **Every package is attached to the GitHub Release with a signature** (`<file>.asc`, our GPG key), by
  `attach-packages`. `packages.epistola.app` fetches them there and publishes only what is signed, so
  the file names and signatures are an interface: change them together with the registry's `fetch.py`
  (epistola-nix-infra).
- **Maven Central is never a dependency of a release**: every release and pre-release goes to GitHub
  Packages, and no job waits for `publish-central`. To finish a release that stopped halfway, or that
  Central refused, run `release.yml` by hand from `main` with its `tag`: it publishes only what is
  missing. Keep every publish step safe to repeat.

### Creating a Release

```bash
# On main or release/X.Y: auto-calculates next patch version, updates spec, commits, pushes, and
# creates GitHub Release
make release

# On main, release/* or feature/*: a pre-release of the spec's version, e.g. v2.0.0-alpha.1
make release PRERELEASE=alpha.1

# Or manually with gh CLI
gh release create v0.2.0 --title "v0.2.0" --generate-notes
```

`make release` performs these steps:
1. Reads the major.minor from `contracts/api/openapi.yaml` and auto-increments the patch from existing git tags (pre-release tags do not count)
2. Updates `info.version` in `contracts/api/openapi.yaml` to the full release version (e.g. `0.3.1`), if it differs
3. Commits the spec update and pushes the branch
4. Creates the GitHub Release with the version tag, for that commit

With `PRERELEASE`, it skips 1–3 and creates a pre-release GitHub Release for the current commit.

For example, if the spec says `0.3.0` and the latest tag is `v0.3.0`, the next release will update the spec to `0.3.1` and create tag `v0.3.1`.

### Bumping the API Version

To release a new major/minor version, update `info.version` in `contracts/api/openapi.yaml` (e.g., from `0.2.0` to `0.3.0`) and then `make release`. The release process will auto-calculate the patch.

### Hotfixing Older Versions

When a fix is needed on an older release:

1. Create a `release/X.Y` branch from the relevant tag (if it doesn't exist yet)
2. Cherry-pick or apply the fix on the release branch
3. Push, then `make release` on the branch when the fixes are ready (version is auto-calculated)
4. The branch spec version must match the branch name (e.g., `release/0.1` requires `info.version: 0.1.x`)

## Commit Guidelines

- Follow conventional commits: `feat(api):`, `fix(spec):`, `docs:`, etc.
- Update CHANGELOG.md for user-facing changes
- **Whenever you open a PR, add a corresponding entry to CHANGELOG.md under the `## [Unreleased]` heading** (create the section if it isn't there). The release process promotes `[Unreleased]` to the new version.
- Never push directly - create commits locally for review

## CI/CD Notes

- Tool setup (Java, Gradle, Node, pnpm) is managed by `.mise.toml` via composite actions in `.github/actions/`
- npm publishing uses **OIDC authentication** (`id-token: write` permission), not an `NPM_TOKEN` secret — do not add `NODE_AUTH_TOKEN` env vars to npm publish steps
- NuGet.org publishing (the .NET client **release**) uses **OIDC trusted publishing** via the `NuGet/login@v1` action (`id-token: write`), not a stored `NUGET_API_KEY`. The `user:` (hardcoded in `release.yml`, public not secret) is the **personal nuget.org profile name** that created the policy (`sdegroot`) — NOT the package owner; the trusted-publisher policy on nuget.org selects the **Epistola** org as the package owner separately. The policy must be configured for the `release.yml` workflow (repo `epistola-app/epistola-contract`, empty environment). NuGet does not require package signing (nuget.org repository-signs on upload); do not add author-signing certs. Snapshots and feature snapshots publish to GitHub Packages with `GITHUB_TOKEN` (NuGet.org has no transient snapshot feed and its prereleases are permanent/public).
- Maven Central publishing uses GPG signing with in-memory keys (secrets: `OSSRH_USERNAME`, `OSSRH_PASSWORD`, `GPG_PRIVATE_KEY`, `GPG_KEY_ID`, `GPG_PASSPHRASE`)

## Important Notes

- `openapi.yaml` is gitignored - always regenerate with `make bundle`
- The API version in `contracts/api/openapi.yaml` drives artifact versioning
- Addresses are keys (see "Common Patterns" for the rules per kind); generated `id`s are not addresses
- Timestamps use ISO 8601 format (`date-time`)
