# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).
The .NET, Python, Node.js and PHP clients keep their own changelogs for changes to their hand-written
libraries.

## [Unreleased]

### Changed

- **Pre-releases are no longer published to npm, NuGet and PyPI.** The npm, .NET and Python packages of
  a pre-release (`-alpha`, `-beta`, `-rc`) are files on its GitHub release. Versions on those
  registries cannot be withdrawn. Releases still go there.
- **Every package of a release is attached to its GitHub release, signed** (`<file>.asc`) with the key
  that signs the Maven artifacts, for our own registry `packages.epistola.app`.
- **Pre-releases are no longer published to Maven Central.** The Maven artifacts of a pre-release
  (`-alpha`, `-beta`, `-rc`) go to GitHub Packages, `https://maven.pkg.github.com/epistola-app/epistola-contract`,
  which is read with a GitHub token, as feature snapshots are. Maven Central limits how many releases
  an organization publishes a month, and pre-releases were most of ours. Releases still go there.
- **The Maven artifacts of every release go to GitHub Packages as well**, and a release no longer
  depends on Maven Central: when Central refuses it, the npm catalog, the mock server, the
  documentation and the files on the GitHub release are published all the same.
- The release workflow can be run by hand with the tag of an existing release, to publish what is
  still missing. It replaces the workflow *Publish a release to GitHub Packages*.
- A release of an older line, such as 2.1.3 after 2.2.0, no longer becomes `latest` on npm, in the
  documentation or for the mock-server image. On npm it gets the tag `release-2.1`.
- **Snapshots of `main` are no longer published to Maven Central either.** Their Maven artifacts
  (`2.2-SNAPSHOT`) go to GitHub Packages too, unsigned, as feature snapshots do, so Maven Central
  receives releases only. A build that reads them from
  `https://central.sonatype.com/repository/maven-snapshots/` must switch to the GitHub Packages
  repository above.

- **`acknowledgeUpTo` is the `sequence` of the last result you handled, not the highest you ever
  handled.** The collect endpoint's description said the latter, its schema the former. They differ
  after a node takes over partitions of another: the next batch can hold lower sequences. The clients
  in this repository already send the last one. A collector of your own that keeps the highest must be
  changed: it can be given the same results again, and get stuck on them
  (epistola-suite#1610).

### Added

- **A Java client without a framework**, `app.epistola.contract:client-java` (#166), for tools, plugins
  and applications without Spring or a Jakarta EE server. It uses the JDK's own HTTP client, needs
  Java 17, and brings Jackson 2 and nothing else. It has the conventions of the other clients and passes
  the same conformance scenarios, and adds `DocumentGenerator`, which generates one document and waits
  for it. The jar holds the text of the EUPL, for applications that pass it on. See its
  [README](contracts/api/clients/java/README.md).
- **A PHP client, `epistola/client`** (contract ADR 0016, #163), for PHP 8.5 and later. It has no package
  dependencies, and sends its requests with PHP's `curl` extension or with the application's own HTTP client,
  such as Guzzle 7 or 8. It collects results from cron or in a permanent worker. The package is a zip on the
  GitHub release; it is not on Packagist yet.
- **Collecting results can wait for them** (long polling; alpha, contract ADR 0017, #168). With `waitSeconds`,
  25 at most, `collectGenerationResults` holds a request that finds nothing and answers it as soon as there is a
  result for the node. The `_meta` line can carry a `batchToken`, which a client sends back with
  `acknowledgeUpTo`, so an acknowledgement always covers the batch it is about, whichever server it reaches. A node
  that stops sends `leaving: true`, and the other nodes get its partitions at once instead of after a minute. Every
  `ResultCollector` supports it, off by default: set `waitSeconds` on the collector. An authenticated `ping` lists
  `collect-wait` when the server supports it; Epistola Suite may not yet.
- **A caller can let the server wait for a job to end** (alpha, contract ADR 0017, #168).
  `getGenerationJobStatus` takes `waitSeconds`, 25 at most: the server answers when the job has ended, or
  after that time. It may answer sooner, so a caller still pauses before asking again. An authenticated
  `ping` lists `job-status-wait` when the server supports it; Epistola Suite may not yet. Without the
  parameter nothing changes. The method has one more parameter in every client: in the Java and Jakarta EE
  clients, existing calls must pass `null` for it to compile.
- The README says how to check that a package comes from us, with the fingerprint of our signing key.
- **A theme can inherit from other themes** (contract ADR 0015, epistola-suite#1550). `inheritsFrom` lists
  themes of the same catalog, or of a declared dependency by its alias; the theme then holds only what
  differs. A later theme in the list wins over an earlier one, and the theme over all of them, with at
  most ten themes in all. It is optional: themes without it are written, fingerprinted and rendered as
  before. Catalog wire v9 gains `ThemeResource.inheritsFrom`, the findings `CATALOG_THEME_BASE_CYCLE` and
  `CATALOG_THEME_BASES_TOO_MANY`, and one resolver for Kotlin (`ThemeBases`) and npm
  (`resolveThemeBases`) that also says which theme each value came from. The API gains `inheritsFrom` on
  the theme DTO and requests, `clearPageSettings` and `clearSpacingUnit` on `updateTheme`,
  `getResolvedTheme`, and the server feature `theme-inheritance`. The release candidates of 2.2 refuse an
  archive with such a theme. Epistola Suite may not support it yet.
- **The mock server image is signed**, with cosign and without a key, as the images of Epistola Suite
  are. See the README for the command that checks it. Images released before this one are not signed.
- **`dataHandling` in a preview** (alpha, `x-experimental`, contract ADR 0013): `previewDocument`
  takes an optional `dataHandling`, saying what to do with data that is `missing`, `invalid` or
  `used`. `missing: mark` renders a preview although required data is missing, and `invalid: mark`
  although supplied data breaks the data contract, each marking the places in the PDF that need it;
  both are `refuse` by default, which is the refusal of today. A list with fewer items than its
  `minItems` shows a placeholder item, a condition that cannot be decided shows its content, and an
  invalid value shows as it was supplied. `used: mark` (`plain` by default) highlights where data is
  used, telling data that is **presented** (shown, formatted or not) from data that is only
  **evaluated** (a condition, the list a table repeats over). A server that supports it
  lists `preview-data-handling` in the `features` of `ping`; Epistola Suite may not implement it yet.
  Without `dataHandling` nothing changes. Two conformance scenarios (152 and 153) hold every client
  to sending it.
- **A server says which features it supports** (contract ADR 0014): an authenticated `ping` has an
  optional `details.features`, a list of the new enum `ServerFeature`. It names the features a server
  may lack without refusing a request that uses them, since it ignores a request member it does not
  know; `interactive-generation` is the first. Absent or empty means: rely on none. Epistola Suite may
  not report it yet. Two conformance scenarios (202 and 203) hold every client to reading it, next
  to a name it does not know and when the list is absent.
- **`context` on a generation request** (epistola-suite#1590): data of the caller's own that
  Epistola stores with the job and returns unchanged on the result line from
  `collectGenerationResults`, on every status, and on the job's items, so a caller that keeps no
  state can act on a result without fetching its context again. On `GenerateDocumentRequest` and
  each `BatchGenerationItem`; out on `GenerationResult` and `DocumentGenerationItemDto`. A flat
  object of at most 25 string members, keys of 1 to 64 letters, digits, `_`, `.` or `-`, values of
  at most 255 characters, and at most 3072 bytes of UTF-8 for keys and values together; a larger one
  is refused with `validation-error`, new code `context-too-large`, and nothing is cut off. Meant
  for references, not personal data: Epistola does not read it, log it, trace it or index it, and
  removes it with the job. A server before 2.2 ignores it and returns none. Not yet on a batch as a
  whole, or on the generated document. The Kotlin, .NET and Python result collectors read it
  (`context`, `Context`), as the Jakarta and Node.js ones do through the generated model; three
  conformance scenarios hold all five clients to sending it as given and reading it back.
- **Built-in schema `richtext-block-v2`**: v1 plus the values and blanks of standard texts (suite
  ADR 0059). An inline `value` node (`text`, optional `catalog`, `id`, `label`) names a placeholder
  of a standard text; the server fills it in when the document is generated, from the text at the
  version the template's release pins, the role binding of the field's offer and the document's
  data. It holds no expression: no code travels in the data. An inline `blank` node, with a `label`,
  is a place a person still has to fill in; a value that holds one is refused when the document is
  generated, and in a data example. Text is printed as written: `{{…}}` in a text node is never
  evaluated in v2. An optional `attrs.texts` on the document lists the standard texts the value was
  based on (`text`, and `catalog` for another catalog's), for counting only: it is never refused and
  names no reference. Every v1 value is a v2 value; v1 is unchanged.
- **Schema `text-content-v1`**: the wording of a standard text. Rich text whose inline `field` node
  names a placeholder of the text by its `id`, as often as the wording needs. It is not a schema for
  data: a data contract cannot refer to it. A test holds the definitions it shares with
  `richtext-block-v1`, as it does for `richtext-block-v2`, equal to v1's.
- **Standard texts** (wire v9, additive). A `text` resource names the `roles` it is about, each a
  `label` and the data type of its object (`type: { "$ref": "epistola:dataType/…" }`); a text of
  words and blanks only names none. It defines its `placeholders` once: each an `id` and `label`, and
  either an `expression` over one `role`'s object, with explicit `optional` and `format` (an object
  with a `type`: date, date-time, number, boolean, uppercase, lowercase or capitalized, and an
  optional date/number `pattern`), or neither, a blank for the person who writes the letter. Its
  `alternatives` hold the wording per set of `attributes`, keyed as a variant's are, `system.locale`
  always among them, and `content`, a `text-content-v1` document. A document gets the alternative
  whose attributes it all has, its language the document's or a prefix of it (`nl` fits `nl-NL`);
  of several, the one with the most attributes, then the longer language. Two alternatives one
  document could both get as well are refused (`CATALOG_TEXT_ALTERNATIVE_AMBIGUOUS`). A field of a
  template's data contract typed `richtext-block-v2` offers texts with
  `x-epistola-texts: { "sources": [...], "roles": { … } }`. Each source names a declared `catalog`
  alias (omitted for the own catalog, `*` for own plus all declared dependencies), explicit `texts`
  keys and/or `tags`. A wildcard never searches unrelated tenant catalogs. Keys and tags are
  additive; neither selector means every eligible text in that source. Sources are unioned without
  implicitly including the own catalog. Empty selectors and malformed sources are refused, and
  listed keys must exist even without examples. The offer is a suggestion: a value may hold a text
  the field does not offer. `roles` binds a role name to a JSONata expression read from the object
  that holds the field (`$$` is the document's data), once for every text the field offers; a role
  it does not bind makes that role's placeholders blanks. The policy is shared across variants.
  `text-offer-v1.json`, generated TypeScript types and shared Kotlin/npm fixtures define its shape
  and matching rules. The validator checks text alternatives, roles and placeholders, that a
  binding can be read, and that a data example holds no blank and names texts the catalog reaches.
  Offers remain forbidden in data types and stencil parameters, and in a template's data contract
  anywhere but on a property it names through `properties` and `items` (not in `allOf`, `oneOf` or
  `$defs`), at any depth. `TextFields` exports the Kotlin rules (`pick`, `valuesIn`, `blanksIn`);
  npm exports `textOfferProblems`, `textOfferTakes` and `textOfferCovers`.
  `DataContracts.dataTypeFields` locates the fields of a data type by identity, independent of
  aliases, for suggesting a binding.
- **`getTextOptions`** (`POST /tenants/{tenantKey}/documents/text-options`): resolves the source
  policy and the letter's language and attributes on the server, and decides per placeholder what
  the template's data can fill in before anyone picks a text. Each option is ready
  `richtext-block-v2` content for the field: a placeholder the template can give is a `value` node,
  one it can never give (its role not bound, or the bound object without such a field) and a blank
  of the text are `blank` nodes. `placeholders` lists each with its `status` (`found`, `missing`,
  `unmapped`, `blank`) and, where the data sent has one, the `value` for display; `summary` counts
  them; `reference` is what to list in the value's `attrs.texts`. The response names the release
  and variant to use for generation; `tags`, `query` and `limit` narrow the answer. Conformance
  scenarios 420 to 422 hold every client to sending only the members it sets and to reading every
  placeholder status and the `value` and `blank` nodes nested in `content`.
- **Standard-text codes on generation**: a rich-text value that holds a `blank` node is refused with
  `validation-error`, new code `text-blank-unfilled`; one whose `value` node must have a value and
  gets none from the data, with new code `text-value-missing`; one whose `value` node the release
  cannot fill in (its text or placeholder not there, or its role not bound), with new code
  `text-value-unknown`.
- **Catalog wire v9: data types** (contract ADR 0009). A `dataType` resource holds one reusable JSON
  Schema that data contracts, stencil parameter schemas and other data types include with
  `$ref: epistola:dataType/{key}`, or `epistola:dataType/{alias}/{key}` for another catalog. An
  example can take a value from a data type's example with `{ "$epistolaExample": "…#{exampleKey}" }`;
  no schema may use that keyword, as a property name or in a `const`, `enum`, `default` or
  `examples` value. The
  catalog module (Kotlin and npm) checks references, bundles a contract into one self-contained
  schema, reads its fields (the field view) and resolves examples, held to shared fixtures. The
  v8 to v9 migration only moves the version; an older consumer refuses a v9 archive as a whole.
- `ResourceValidationContext.dataTypeScope`: a consumer that stores catalogs gives the validator the
  scope data type references resolve in, so references into another catalog, and the examples taken
  from its data types, are followed and judged instead of left unavailable.
- A stencil's parameter schema follows the data contract rules (contract ADR 0012): it is checked as
  a template's contract is (`CATALOG_STENCIL_PARAMETER_SCHEMA_INVALID` when it is not a valid JSON
  Schema), and a parameter may be anything a contract's field may be, such as an object, a list of
  objects, a type that allows null, any format or a value rule. On top stay the root object, the
  parameter name rules (for the parameters, not an object parameter's properties) and `required`
  naming declared parameters; a default now validates against its parameter's schema, and
  `PARAMETER_TYPE_UNSUPPORTED` reports a parameter that is not a schema. The REST API's
  `parameterSchema` descriptions say so.
- Where a data type is involved, a schema is JSON Schema 2020-12 and its formats are checked
  (contract ADR 0009 part 2): a data type, or a contract or parameter schema including one, whose
  `$schema` names another dialect is refused (`CATALOG_SCHEMA_DIALECT_UNSUPPORTED`, Kotlin and npm),
  and their examples must match each `format` (`email`, `date`, `uuid`, …).
- A template's `checkFormats` (wire v9): whether its contract's formats are checked, in any dialect;
  a contract that includes a data type is checked either way (`DataContracts.checksFormats`,
  `checksFormats` in npm). Missing, the contract's dialect decides as before: drafts 4, 6 and 7
  check formats, 2019-09 and 2020-12 do not (`SchemaDialects.formatsCheckedByDefault`,
  `formatsCheckedByDefault` in npm), so nothing a contract accepted changes and nothing is migrated.
- `SchemaDialects.relabelFindings` (Kotlin) and `relabelFindings` (npm): where declaring a schema
  JSON Schema 2020-12 would change what it accepts, keyword by keyword
  (`CATALOG_SCHEMA_KEYWORD_CHANGES_MEANING`), for drafts 4, 6, 7 and 2019-09, so an editor or a
  consumer relabels a schema that comes to include a data type only when nothing changes meaning.
- **API: data types** (contract ADR 0009). A `DataTypes` group manages a release's data types as
  `Stencils` manages its stencils: `listDataTypes`, `createDataType`, `getDataType`,
  `updateDataType` (conditional with `If-Match`), `deleteDataType`, `markDataTypeReady` and
  `listDataTypeUsage`, under `…/releases/{release}/data-types`, guarded by `REFERENCE_VIEW` and
  `REFERENCE_EDIT`. A schema and its examples come back as stored, references included. The usage
  listing names each use by `resourceType`, `resourceKey` and `resourceName`, and says which
  narrow the data type with keywords beside the reference (`narrowed`). Consumers get a
  `dataTypes` permission. Every code a schema or an example is refused with is registered in
  `x-validation-codes` (`catalog-data-type-missing`, `catalog-data-type-cycle`,
  `catalog-schema-reference-external`, …), so the clients' `KnownValidationCodes` list them.
- **API: `getTemplateDataContract`**, `…/releases/{release}/templates/{templateKey}/data-contract`:
  a template's data contract as one self-contained JSON Schema document, every data type it
  reaches copied into `$defs`, for validators and code generators. It answers
  `application/schema+json`, the one JSON response that is not the vendor media type. A name in
  `$defs` changes only when a clash appears; a client follows a `$ref` to its definition.
- **API: a template's `checkFormats`** on `TemplateDto`, `CreateTemplateRequest` and
  `UpdateTemplateRequest`: whether data must match the formats its contract names. Null or
  omitted, the contract's dialect decides, as before.

- **Validation code `interactive-generation-unavailable`** (#136): a server that knows
  `interactive` but cannot serve a form for the tenant now (no public address for forms, or
  interactive generation off for the tenant) refuses a request that needs one, `trigger: always` or
  `incomplete` with incomplete data, with 400 `validation-error` on `interactive.trigger` and this
  code, rather than render without the person the caller asked for. A caller can drop
  `interactive` or route the case to a person another way. ADR 0011 amended. The `generate-document`
  conformance action now reports a problem's field codes, and a scenario holds all five clients to
  surfacing this one.
- **A template's own default theme** (`TemplateDto.theme`, a `CatalogThemeReference`): the theme its
  Default theme setting names, from the catalog itself or, by the dependency's alias, from another
  catalog. A render uses it after the variant's own theme and before the release's default theme.
  It was part of the template's catalog content (`themeKey` and `themeCatalogKey` in the archive)
  but the API did not expose it, which the release's `defaultTheme` description said. Absent when
  the template names none; a server that does not expose it yet leaves it out, which a client reads
  as no theme. Conformance scenarios 396 and 397 read it in every client (a new driver action,
  `get-template`).

- **`client-spring4-restclient`: the Kotlin client for Spring Boot 4 / Jackson 3** (also in
  2.1.2). The same
  client as `client-spring3-restclient`, generated from the same spec with the generator's
  `useSpringBoot4` and `useJackson3` options, compiled against Spring Framework 7.0 and Jackson 3.1
  (the lines Spring Boot 4.1 ships), and sharing every hand-written source that does not touch
  Jackson. Same packages, classes and builders: switching is a change of artifact. It runs the
  Spring 6 client's unit tests and all conformance scenarios (`--client kotlin-spring4`).

  On Spring 7 the Spring 6 build does not behave as built: Spring's Jackson 3 converter comes
  before the client's and writes unset properties as `null` (a `"registry": null` reads as a blank
  name), and its generated serializer registers every Jackson module on the classpath (with
  Operaton 2's Scala module, problem extension members arrive as Scala collections). The new build
  makes its own converter the only JSON converter, on a builder a host brings as well (Spring 7
  puts converters given as a list ahead of the JSON converter), and registers only the Kotlin
  module.

  Where Jackson 3 differs, it reads as the Spring 6 build does: a `null` member of a free-form
  object is kept (jackson-module-kotlin 3 enables `StrictNullChecks`, which refuses the whole
  response), and the result collector reads a member of an unexpected shape as `""` rather than
  failing the poll. One difference remains, deliberately: `EpistolaJson` writes a `date-time` as
  ISO-8601 text, the contract's format, where the Spring 6 build's mapper writes a number.

  `client-spring3-restclient` is unchanged by it. Every change to a Kotlin client's hand-written
  Jackson code (`EpistolaJson`, `ResultCollector`, `ProblemDetailErrorHandler`) is made in both.

### Deprecated

- **`client-spring3-restclient`** (Spring Boot 3, Jackson 2) is deprecated and will be removed in
  the next major release (3.0). It keeps being released, unchanged, with every 2.x version. Move
  to `client-spring4-restclient` together with Spring Boot 4: only the artifact and the Jackson
  types (`EpistolaJson.objectMapper`, `ResultCollector.Builder.objectMapper`) change.

### Changed

- A `$ref` that is not a data type, a built-in schema id or a local pointer is refused from wire v9
  (`CATALOG_SCHEMA_REFERENCE_EXTERNAL`), and reported as a warning in content written before it.
  Such a reference never worked: it was not fetched, and validating against it threw.

- **`CollectMeta.lastSequence` is `null` for an empty batch** (#146). The contract required an
  integer, "the cursor position", but a consumer has one cursor per partition, and Epistola Suite
  has always sent `null`. The generated Kotlin model (`Long`, now `Long?`) failed to read every
  empty batch; the official result collectors never read the field and are unaffected. Clients
  should accept a number from an older server too. The empty-batch conformance fixtures now send
  `null`, and a new scenario checks that it is read and never acknowledged.
- **Receiving a release into a catalog the tenant already has needs `CATALOG_RELEASE`** as well as
  `CATALOG_MANAGE` (#140), as Epistola Suite enforces since 2.2.0 (EPIS-2026-011): a 403
  `forbidden` with `requiredPermission` `CATALOG_RELEASE` otherwise. `importCatalog` and
  `installRegistryRelease` say so; `installCatalogRelease`, which always installs into a catalog the
  tenant has, now lists both in `x-required-permissions`. A first install, which creates the
  catalog, needs `CATALOG_MANAGE` only. A conformance scenario checks every client surfaces the
  missing permission on `installCatalogRelease`.

- Dependencies are updated within their minor versions (also in 2.1.2): Jackson 2.21.10 in
  `client-spring3-restclient`, Spring Boot 4.1.4 in the server stubs, JSONata 0.9.11 in the
  catalog. The .NET client raises its package minimums (see its changelog). The Python and Node.js
  clients are unchanged: the first declares only minimums, the second has no runtime dependencies.
  Test libraries move within their majors (JUnit, MockK, RESTEasy, Nimbus JOSE, NJsonSchema, the
  .NET test SDK). The code generator and the rest of the build tooling stay where they are, so
  generated code is unchanged. json-schema-validator stays at 3.0.7 here: 3.0.9 stops enforcing
  `minContains` and `maxContains` in a draft-07 schema, correctly, which changes what the catalog
  accepts and what `SchemaDialectsMeasurementTest` measures, so it comes in a change of its own.

### Docs

- ADR 0009 accepted. Revised before acceptance: shared schemas are now **data types** (`dataType`,
  `epistola:dataType/{key}`), arriving in wire v9 with a contract minor; external URLs are refused
  except the built-in rich-text ids, now when a schema is saved too; a data type's examples hold
  any JSON value; any keyword may stand beside a reference, read through one field view the
  catalog module provides; a stencil's parameters may come from a data type at the root of
  `parameterSchema`; compatibility judges a data type itself as well as the contracts that
  include it, and a change reaches another catalog's contracts when it moves its pin; examples can
  refer to a data type's examples inline (`$epistolaExample`), and stencil parameters may come from a
  data type, following the data contract rules since contract ADR 0012. At acceptance, `$schema`
  names 2020-12 over `http` as well as `https` wherever the catalog module reads it.

### Fixed

- **An extension keyword beside a `$ref` no longer keeps a schema out of 2020-12**: `relabelFindings`
  named every keyword beside a `$ref` that it does not list, `x-epistola-texts` included, so a draft 7
  data contract whose rich-text field offers standard texts could not get a field of a data type. No
  dialect judges data by a keyword it does not know, so an `x-` keyword is let through.
- **The descriptions of `dataHandling` and `ServerFeature` said things the API does not do.** Only texts
  change. Generation accepts data that breaks the data contract and the item fails when it renders; it
  does not refuse the request. An empty value the contract refuses is missing to `dataHandling` but in
  `invalidFields` of `validateTemplateData`. That operation cannot check a draft by its `releaseId`.
  `context` on a generation request has no name in `ServerFeature`.

## [2.1.1] - 2026-11-20

### Changed

- **Interactive generation links are short-lived** (alpha, ADR 0011 amended, #134). A link to the
  form can now be opened for minutes, until the new `interactive.urlExpiresAt`; opening it starts
  the person's session on the form, which lasts until the form is submitted, the job is cancelled or
  `interactive.expiresAt` passes. Every `getGenerationJobStatus` hands out a fresh link while the
  job waits, and `listGenerationJobs` hands out none. `interactive.expiresAt` and
  `expiresInMinutes` now describe only the job's wait. **Callers that stored the 202's `url` must
  instead fetch a link right before sending the person to the form**: a stored one is dead within
  minutes. A behaviour change in an alpha feature, so it ships in a patch. Conformance scenarios
  400, 401 and 403 check `urlExpiresAt` in every client.

### Fixed

- `InteractiveGenerationRequest.returnUrl`, `InteractiveGenerationLink.url` and the code lists'
  `sourceUrl` declared a prefix pattern (`^https?://`, `^https://`). JSON Schema reads that as
  "starts with", but the generated Bean Validation `@Pattern` must match the whole value, so a
  server built on the Kotlin stubs (and the Jakarta client) refused every real URL. The patterns
  are now anchored at both ends (`^https?://.*$`), which both read the same, and a test holds every
  pattern in the spec to that.

## [2.1.0] - 2026-11-19

### Generation

- **Interactive generation** (alpha, `x-experimental`, ADR 0011): `generateDocument` takes an
  optional `interactive` member. When the data is incomplete (`trigger: incomplete`), or always
  (`trigger: always`), the job is accepted in the new status `awaiting-input` and
  `interactive.url` is a link to a form Epistola serves, where a person completes the data. The
  link works until the form is submitted, the job is cancelled or `interactive.expiresAt` passes;
  `getGenerationJobStatus` returns it again while the job waits. The request may set the expiry
  (up to the server's maximum, and never more than 30 days, which the contract caps), a `returnUrl`, a `title`, `instructions`, `links` and a `locale`.
  Job responses echo `interactive`, so a caller can tell a server that does not support it.
  After submitting or cancelling, the browser returns to `returnUrl` with `epistolaRequestId` and
  `epistolaRequestStatus` added; the document itself arrives as any job's result does.
- Generation items and collect results carry, for an interactive job, the complete `data` the
  document renders from and `editedFields`, the JSON Pointers the person changed. That `data` is
  valid input to `generateDocument`, so rendering again sends it back.
- A cancelled job says why (`cancelReason`: `caller`, `user` or `expired`), and the collect stream
  delivers a `cancelled` result for an interactive job. `cancelGenerationJob` also cancels a job
  awaiting input.
- New validation code `url-not-allowed`, for a `returnUrl` or link on an origin the server does not
  allow.
- `GenerateDocumentRequest` now documents that with neither `variantKey` nor `attributes` the
  template's default variant is used, chosen when the request is accepted.
- "Compatibility within 2.x" now says that a server may ignore a request member it does not know,
  and that a member whose effect the caller must rely on is echoed in the response.

### Clients

- Every client's result collector surfaces `cancelReason`, `data` and `editedFields`, and the
  READMEs show interactive generation. The Kotlin, .NET and Python collectors parse them by hand;
  the Jakarta and Node.js collectors get them from the regenerated model.
- **Fixed (Kotlin):** the client no longer drops `null` values inside free-form JSON. Its mapper
  applied "omit nulls" to map contents as well as to unset properties, so a `null` member of a
  generation request's `data`, or of a data model or data example, never reached the server.
  Unset properties are still omitted.
- **Fixed (.NET):** date-like strings in free-form JSON stay as sent; see the .NET client's
  changelog.
- The Kotlin and Jakarta `ValidatingGenerationApi` skip their in-process pre-flight for a request
  with `interactive`, whose incomplete data is the point.
- The conformance suite gains seven scenarios for interactive generation, among them a round trip
  of an item's `data` back into `generateDocument` with every JSON type, a nested null and a
  date-like string.

## [2.0.0] - 2026-11-12

Contract 2.0 replaces per-template versions with **catalog releases**: a catalog's content is
edited in drafts, released as a whole under a version, and deployed to environments, which can
serve several releases side by side. Almost every body changes, and the media type is now
`application/vnd.epistola.v2+json`, so a 1.x client fails on its first request rather than being
served something it did not ask for. **[`docs/migrating-to-2.0.md`](docs/migrating-to-2.0.md)
maps every 1.x operation and member to its 2.0 counterpart.**

Parts marked alpha (`x-experimental`) may still change in a minor 2.x release. Epistola Suite may
not implement every part of 2.0 yet.

Entries marked **Breaking** need a client change; the rest are additive. Within a topic, the
breaking entries come first.

### Catalog releases

- **Breaking:** **Catalog releases replace template versions** (ADR 0002). A release is a `draft`
  (editable, no version) or `released` (immutable, with a `version`), addressed by `releaseId` or
  version under `…/catalogs/{registry}/{namespace}/{catalogKey}/releases/{release}`. A catalog may
  have any number of drafts. Each starts from a base and is versioned by what changed against it, so
  a fix to an older line is an ordinary release (`1.4.1` after `2.0.0`). Drafts are independent; one
  that is **behind** later releases needs `acknowledgedBehind` to be released. Resources are edited
  as working copies in a draft and marked ready before releasing (`getCatalogChanges`,
  `markCatalogReady`, `mark…Ready`). The template version, activation, variant draft, stencil
  version and contract draft operations are removed.
- **Breaking:** **Environments deploy releases.** `deployCatalogRelease` (with `replace` and
  `includeDependencies`), `undeployCatalogRelease`, `listEnvironmentDeployments` (with `lastUsedAt`
  and `documentsRequested`) and `listDeploymentHistory`. An environment can serve several releases
  of a catalog and at most one draft, never in an environment marked `production`. Rollback is
  undeploying the newer release.
- **Breaking:** **Catalog dependencies pin an exact release** (`listCatalogDependencies`,
  `updateCatalogDependencies`). A draft may depend on another catalog's draft, and releasing takes
  it along (`releaseDependencies`) or is refused with `release-dependencies-unreleased`.
- **Breaking:** **Catalogs have no type.** `CatalogType` is gone. `CatalogDto` says whether a
  catalog can be changed (`editable`, `readOnlyReason`) and where its releases come from (`source`).
  A write to one that cannot be changed is 409 `catalog-read-only`.
- **Breaking:** **Nothing is upgraded in place.** `importCatalog` installs the archive's release
  beside the others, never into a draft. `upgradeCatalog` and `previewCatalogUpgrade` become
  `installCatalogRelease` and `listAvailableCatalogReleases`. A source that cannot be used is
  503/502 `catalog-source-unavailable`.
- **Breaking:** **`listAvailableCatalogReleases` is paged** (`page`, `size`, and a required `page`
  in the response), like every other list. The list only grows, and paging added later, with a
  default page size, would silently cut it short for older clients. Conformance scenario
  `list-available-catalog-releases-page`.
- **Breaking:** **Portable catalog wire v8**, which reads and migrates every earlier archive:
  - Catalog identity: registry and namespace.
  - Pinned, aliased `catalogDependencies`.
  - A required release version and a V6 fingerprint over content only.
  - One key rule. The migration pads or truncates keys and rewrites their references.
  - No stencil versions.
  - Relative archive paths.
  - Archives may carry the releases they pin.
  - A theme owns the default block spacing (`defaultBlockStyles`). The registry no longer adds
    `marginBottom: 1.5sp`.
- **A release's content hash** (`contentHash`) and finding releases by it.
- **`listCatalogTemplates`** (`GET …/catalogs/{registry}/{namespace}/{catalogKey}/templates`): a
  catalog's templates across its releases, each once with the releases that contain it
  (`CatalogTemplateListResponse`), optionally only those deployed to an `environmentKey`, so a
  client can offer a template before choosing a release. Epistola Suite may answer 501 until it
  implements it.

### Generation

- **Breaking:** **Generation selects a release by `versionRange` and `environmentKey`** instead of
  `versionId`. Jobs, documents and collected results name the release they rendered (`version`,
  `releaseId`, `releaseName`). `getGenerationJobStatus` returns counts, and the new
  `listGenerationJobItems` pages the items. A batch holds at most 10000 items. `previewDocument`
  renders any release by its `releaseId`, which is how a draft is previewed. A document's PDF is
  downloaded from `…/documents/{documentId}/content` (`downloadDocument`), leaving the document's
  own path free for its metadata in a later 2.x. `collectGenerationResults` delivers each caller the
  results of the requests it submitted, never another application's.

### Catalog identity and names

- **Breaking:** **Catalogs are identified by `registry`, `namespace` and `catalogKey`** (ADR 0003),
  in paths (`~` is the default registry) and in every body that named a catalog. A registry is
  `local` or a DNS name. References into another catalog use the alias its dependency declaration
  gives it.
- **Breaking:** **Keys, not ids or slugs.** `key` is a resource's address, with one rule for every
  catalog resource (3–50 characters, a leading digit allowed). `*Id` references become `*Key`, and
  the deprecated `id` and `slug` members are removed. Key and number rules are named once, in
  `components/schemas/identifiers.yaml`.
- **Breaking:** **Consistent names.** A resource's own name is `name` (was `displayName` or
  `title`), a count is `total`, and a last change is `lastModified`. Document and job ids become
  `documentId`, `requestId` and `itemId`. Every enum value is lowercase kebab-case. Fingerprints
  name their algorithm (`v6:<hex>`). Release numbers may carry a patch label (`1.3.1-gemeente-x.1`).

### Errors

- **Breaking:** **Every problem has a registered type**, with 31 new ones, such as
  `catalog-version-behind`, `catalog-draft-in-use`, `resource-modified`, `ambiguous-variant` and
  `operation-not-implemented`. A server answers only with registered types; anything else gets its
  status's generic type. `forbidden` says what was refused (`requiredPermission`,
  `requiredPlatformRole`, `tenantKey`, `reason`).
- **A `not-found` problem says what is missing** (`NotFoundProblemDetail`). Its optional `missing`
  member (`MissingResource`) names the `kind` of resource (`tenant`, `catalog`, `environment`,
  `release`, `template`, `variant`; may gain values) and the context it was looked for in:
  `catalog` (in full, `CatalogRefDto`), `environment`, `versionRange`, `release`, `template`,
  `variant`. So a client can tell "no release satisfies `^2.0.0` in `production`" from "release
  1.4.0 does not contain template `besluit`" without parsing `detail`, which RFC 9457 §3.1.4 advises
  against. `NotFoundError`, `VariantSelectionNotFoundError` (generation and preview) and
  `ReleaseRegistryNotFoundError` use it. Server stubs: `ProblemDetails.notFound(missing, …)`. The
  clients expose it through their generic extension members for now.
- **Problem `help`.** An optional link to the problem type's page, carrying the request's context.
- **`help` may name the missing kind**: a `not-found` problem's `help` may add `missing=<kind>`
  (`…/not-found?operation=generateDocument&missing=template`), a contract term, never a value, so
  the error page can give hints per kind.
- **Validation codes.** Each field error may carry a `code`, from the `x-validation-codes`
  registry, generated as `KnownValidationCodes` in every client.

### Updates, concurrency and limits

- **Breaking:** **Null never removes a value on update.** Omitted or null keeps the current value.
  An empty string, array or object removes it, and an explicit flag covers the rest
  (`clearDefaultTheme`, `clearCodeListBinding`, `clearExpiresAt`).
- **Breaking:** **Bounds and paging.** Code lists, attributes, variants and themes have length
  limits, a code list's `sourceUrl` is HTTPS only, and `listCodeListEntries` is paged. Every request
  input outside the alpha parts and the catalog's own documents is now bounded: a variant has at
  most 50 attributes and a request at most 50 attribute criteria, each value at most 255 characters,
  as are attribute `allowedValues` and a data example's `name`; a template at most 100 data
  examples; a draft at most 50 dependencies (as many as an archive may carry) and 100 declared
  presets; a theme at most 100 block style presets; `acknowledgedBehind` at most 1000 versions; and
  an image's `mediaType` at most 255 characters. A map over its limit fails as `max-items`.
  `listTemplates` sorts by an enum, and the other lists lose a `sort` that sorted by nothing.
  `listDocuments` filters by catalog.
- **Optimistic locking.** Every update returns `ETag` and accepts `If-Match` (412
  `resource-modified`), and every create returns `Location`. In the Jakarta client, use the
  `…WithHttpInfo` siblings to read them.

### Authorization

- **Breaking:** **The authorization vocabulary.** `CATALOG_RELEASE` and `ENVIRONMENT_DEPLOY` replace
  `TEMPLATE_PUBLISH` and `STENCIL_PUBLISH`, and `TENANT_USERS` is now `CREDENTIALS_MANAGE`.
  `CONTENT_VIEWER` no longer grants `DOCUMENT_VIEW`. New roles are `DOCUMENT_READER` and
  `INSTALLATION_ADMINISTRATOR`. Consumer permissions lose `versions` and the templates `publish`
  level, and gain `catalogs: release` and `environments: deploy`.
- **Breaking:** **A consumer's permissions change one resource at a time.** On `updateConsumer`, a
  resource `grantedPermissions` leaves out keeps its current level, and `none` revokes it; on
  registering and approving it is still `none`. `ConsumerPermissions` loses its `default: none`, so
  the generated clients send only the resources a caller sets. Before, a client built before a
  resource was added would have revoked it on every update. Conformance scenario
  `update-consumer-granted-permissions`.
- **Breaking:** **Feedback is support requests.** The permissions `FEEDBACK_SUBMIT` and
  `FEEDBACK_MANAGE` are now `SUPPORT_REQUEST_SUBMIT` and `SUPPORT_REQUEST_HANDLE`, granted by the
  same roles. Neither is used by an API operation; an identity provider or provisioning flow that
  names them uses the new names.
- **The `SUPPORT_DESK` platform role** (identity-provider name `support-desk`): works the
  installation's support desk, the support requests of every tenant, their replies and internal
  notes, their status and priority, and passing them on to a support connection. It grants nothing
  in any tenant.
- **`x-authorization`.** The roles and permissions, machine-readable, held to every operation's
  requirements.

### Template content

- **Content:**
  - a template `description`;
  - a template's data contract on `createTemplate`;
  - a catalog's `defaultTheme` and declared `presets` (ADR 0007);
  - `tags` and producer `metadata` on every catalog resource;
  - an optional `else` branch on a conditional;
  - `keepWithNext` on images;
  - table cell and column styles, `minHeight` and `verticalAlign`.

  Unknown or inapplicable style keys are now warnings, not errors.
- **Stencils by reference, with lexical scope** (ADR 0006): `readsTemplateData` and
  `passParameters`.
- **A QR code carries its own text alternative** (`alt`, `decorative`), as an image does: `alt` says
  what scanning it does for a screen reader ("Pay this invoice online"), and `decorative` marks a
  code whose information is printed next to it. Both are optional; without them a renderer falls
  back to a text of its own. The `data-bound-link` example shows `alt`. A catalog that sets either is
  refused with `TEMPLATE_NODE_PROPERTY_INVALID` by a catalog validator older than 2.0.0.

### Clients

- **Breaking:** **The clients read what a newer 2.x server sends.** The API description gains
  "Compatibility within 2.x": a minor version may add response members and response enum values, and
  a client must ignore the one and treat the other as unknown. Four clients failed the whole
  response on an unknown enum value and the Kotlin client on an unknown member, which would have
  frozen every response for the life of 2.x. The Kotlin, Jakarta and .NET enums gain
  `unknown_default_open_api` (an exhaustive `when` or `switch` needs a branch for it), the Python
  client keeps an unknown value as received, and the Node.js client already did.
  `EpistolaJson.objectMapper` ignores unknown members. Conformance scenarios
  `newer-server-unknown-members`, `newer-server-unknown-enum-values` and
  `newer-server-unknown-values-in-a-list` hold all five to it.
- **Breaking:** **Compatibility within 2.x is spelled out further.** A minor version may add roles,
  permissions and consumer permission levels, an operation keeping what it required, and may raise
  the catalog wire version. Every new component type and every new member of a template document
  raises it, so an older installation refuses such an archive whole (`CATALOG_SCHEMA_TOO_NEW`)
  instead of reading part of it. A minor version adds members and parameters only after the existing
  ones, and a major version may reorder them; the new `make append-only` check, gating in CI, holds
  it to that against the latest release of the major. Upgrading a client means rebuilding against
  it, and a client that writes back a template document it read must be at least as new as the
  server's wire version: every client README says what is lost otherwise.
- **Breaking:** **The clients do not route with a partition hash they do not implement.** A minor
  version may add a `hash` to the partition assignment. Every client routed with murmur3 whatever it
  said, and would have sent its results to other nodes; now `partitionFor`, `isMyPartition` and
  `routingKeyToMe` answer as before the assignment is known. Conformance scenario
  `partition-routing-unknown-hash`.
- **Breaking:** **.NET: `UnknownDefaultOpenApi` is 0 in every generated enum**, and so `default(T)`.
  It was the last number, which a value added in a minor version would have taken.
- **Breaking:** **The clients validate template data through the server** (`validateTemplateData`)
  behind a pluggable `TemplateDataValidator`, rather than each bundling its own JSON Schema library.
  That library was never published for the JVM clients, which threw `NoClassDefFoundError`. A
  failure's `path` is a JSON Pointer in every client.
- **Breaking:** **The Python client needs Python 3.10 or later** and at least `urllib3` 2.8.0,
  `pyjwt[crypto]` 2.15.0 and `pydantic` 2.4.0. The old minimums allowed versions with known
  vulnerabilities, PyJWT's HMAC-forgery bypasses among them, and the first `urllib3` without its
  advisories no longer supports Python 3.9, which reached end of life in October 2025.
- Dependencies with known vulnerabilities are updated: Spring Boot 4.1.2 in the server stubs
  (Tomcat 11.0.27, which fixes DIGEST and FORM authentication bypasses), Jackson 3.2.4 in the server
  stubs and the catalog, and Jackson 2.21.8 in the Kotlin client. The mock server runs Prism 5.16.0,
  as `make mock` does.

### Alpha

- **Alpha:**
  - tenant search (`searchTenant`);
  - quality profiles (ADR 0010; wire v8 and the `QualityProfiles` operations);
  - release registries for moving releases between installations through an Exchange or a
    container registry (ADR 0008);
  - merging a release into a draft (ADR 0005).

### Docs

- **Docs:**
  - [`contracts/api/docs/template-model.md`](contracts/api/docs/template-model.md), on building
    templates through the API;
  - an API description rewritten for newcomers;
  - ADR 0009, on shared schemas in data contracts (proposed).

### Removed

- `TemplateDto.schema`, which Suite never stored; `dataModel` is the data contract and is always
  present.
- `UpdateTemplateRequest.forceUpdate`.
- `uploadImage`'s `sensitive` field.
- The `X-API-Key` header; use `Authorization: ApiKey <key>`.
- The unused bulk template import schemas.

### Fixed

- `ping` sends credentials, so its authenticated `details` are reachable.
- `rotatePublicKey` declares its self-signed JWT authentication.
- Responses that the operations' descriptions implied are now declared.
- `missingFields` and `invalidFields` (added in 1.4.0) are surfaced by every client's problem
  parser.
- **Kotlin client:**
  - A failed collect call raises its problem instead of a `NullPointerException`; so does the
    Python client.
  - A JSON `null` in a result line is read as null, not `"null"`.
- **Jakarta client:** a JSON `null` enum member no longer fails the whole response.
- **Server stubs:** the text fields of a multipart request (`uploadImage`'s `name` and `mediaType`,
  `importCatalog`'s `registry` and `namespace`) are validated like every other input. The
  generator wrote no constraints on them.
- **Catalog validation:**
  - Binary bytes are checked against their `contentHash`.
  - A data model `$ref` that resolves to nothing is reported as a finding.
  - Data examples are validated with schema defaults filled in.

## [1.4.0] - 2026-09-30

### Added

- Template data that breaks a template's data contract is now described field by field
  (epistola-suite#978). Preview answers it with a new `template-data-invalid` problem type (status
  400, schema `TemplateDataValidationProblemDetail`) whose `errors[]` points into the request body
  and whose new `missingFields` and `invalidFields` members give each field's JSON Pointer into
  `data` and its JSON Schema. `validateTemplateData` returns the same two fields, documents its 400
  response, and accepts optional `variantId`, `versionId` and `environmentId` to validate against
  the version that would be rendered. All new fields are optional.

### Changed

- Page headers and footers may appear any number of times, anywhere in a template's flow,
  including inside stencils, conditionals and loops (epistola-suite#1020). The validator no longer
  reports `PAGEHEADER_TOO_MANY`, `PAGEHEADER_ROOT_MISSING` or `PAGEHEADER_NOT_AT_ROOT` (the
  constants remain, deprecated) and adds `PAGEBAND_NESTED` for a header or footer nested in
  another. The component registry drops `maxInstancesPerDocument` from `pageheader` and
  `pagefooter`. The wire format is unchanged and every previously valid catalog stays valid, but a
  catalog with several footers should only be imported by a Suite that renders them: older Suites
  render the first footer on every page.
- Dependencies are updated within their major versions. The Kotlin client builds on Spring
  Framework 6.2.19 (Spring Boot 3.5.16), Jackson 2.21.4 and Kotlin 2.4.20; the server stubs on
  Spring Boot 4.1.1 and Jackson 3.1.5; the catalog on json-schema-validator 3.0.7. The .NET client
  raises its package minimums (see its changelog).
- The clients and server stubs are generated with OpenAPI Generator 7.25.0 instead of 7.19.0.
  Wire behaviour is unchanged: every client passes the full conformance suite. Visible in source:
  - Kotlin client: enums serialize through `@get:JsonValue`, and constructor parameters carry
    `@param:JsonProperty`.
  - Server stubs: required properties are declared `@param:JsonProperty(required = true)`.
  - Jakarta client: model fields are `protected` instead of `private`.
  - .NET client: deprecated properties are marked `[Obsolete]`, which newly includes
    `UpgradeCatalogRequest.IncludeNewSlugs`.
  - Node.js client: a date that is `null` on the wire is read as `null` rather than `undefined`,
    as its type already declared.

### Fixed

- The release workflow skipped its last two jobs on every release created on GitHub, so the
  published catalog was never verified against Maven Central and npm, and no release since v0.16.0
  has attached `openapi.yaml` and the .NET SBOM.

## [1.3.1] - 2026-09-21

### Changed

- API keys are the supported authentication method. `bearerAuth` and every Consumers API
  operation are now marked `x-experimental: true`, since Epistola Suite may not implement the
  consumer model JWT authentication relies on yet. `apiKeyAuth` no longer says "use JWT instead";
  its `x-deprecated: true` now deprecates only the `X-API-Key` header in favour of
  `Authorization: ApiKey <key>`. Nothing changes on the wire; the docs and every client's quick
  start now use an API key.

### Fixed

- 1.3.0 clients refused every response from a pre-1.3.0 server (#84): `slug` was added to eleven
  read models as required, and the Kotlin, .NET and Python clients rejected responses without it.
  `slug` is now optional on `AttributeDto`, `CatalogDto`, `EnvironmentDto`, `StencilDto`,
  `StencilSummaryDto`, `TemplateDto`, `TemplateSummaryDto`, `TenantDto`, `ThemeDto`, `VariantDto`
  and `VariantSummaryDto`; fall back to the deprecated `id` (`key` on `AttributeDto`) when it is
  absent. It becomes required again in 2.0.0, which removes `id` and `key`.
  - Source-breaking against the 1.3.0 models: Kotlin reads `slug` as `String?` and its constructor
    parameter moves last with a `null` default, so positional Java callers must reorder arguments.
    The Python and .NET properties become optional too.
  - A new conformance scenario, `older-server-response`, guards against this in every client.

## [1.3.0] - 2026-09-21

### Added

- The Node.js client, `@epistola.app/epistola-client`: TypeScript on the platform's `fetch`, at
  feature parity with the other clients.
- `slug` on every REST response that addresses a resource, deprecating the `id` it duplicates
  (`key` on `AttributeDto`) (#84). A **slug** is an address someone chooses; an **id** is one the
  system assigns, so `documentId`, `requestId`, version numbers and the like keep their names. Both
  properties carry the same value. `id`/`key`, request bodies and path parameter names change in
  2.0.0.
- `/images`, which addresses a catalog image by its slug and lists images only (#80).

### Changed

- **Catalog wire v7** (#86). Older archives migrate automatically; catalog fingerprints change
  once, while V1–V3 fingerprint verification is unchanged.
  - Binaries are identified by content: `AssetResource` becomes `ImageResource` with a
    `contentHash`, binaries are filed at `bin/<contentHash>`, and `contentUrl` is deprecated and
    optional. A font face carries its own binary and states `FontVariantEntry.mediaType`
    (`font/ttf` or `font/otf`). A v6 asset becomes an image that keeps its slug, so template
    references keep resolving.
  - Content hashes are verified (`CATALOG_ASSET_CONTENT_HASH_MISMATCH`); a v6 binary that cannot be
    resolved reports `CATALOG_ASSET_CONTENT_UNRESOLVED`.
  - An image dependency names its catalog, like every other dependency kind. A v6 image dependency
    without one reports `CATALOG_DEPENDENCY_UNQUALIFIED` rather than being guessed.
  - A template variant is addressed by `slug` instead of `id`.
  - The unused per-resource `compatibility` is removed; the catalog-level one remains.
  - Every resource slug is validated against its type's bounds, defined in `CatalogSlugs` and
    reported as `CATALOG_RESOURCE_SLUG_INVALID`: template, stencil, attribute, theme and catalog
    3–50 characters, code list 3–64, font 2–64, image 1–50 (leading digit allowed), variant 3–50.
    Exchange's publication gate now catches a slug a Suite would reject on install.
- `ImageDto.key` is `ImageDto.slug` and `{imageKey}` is `{imageSlug}`, matching the rest of the API.
  The images API had not shipped before this release.
- The TypeScript catalog surface renames `AssetResource` to `ImageResource`.

### Removed

- **Breaking, shipped in a minor by decision:** the asset operations `listAssets`, `uploadAsset`,
  `downloadAssetContent` and `deleteAsset`, with `AssetDto` and `AssetListResponse` (#86). Use
  `/images`. These addressed assets by UUID, so they could not name readable image slugs and mixed
  font-face binaries into the listing. We know of no caller, the Suite UI never used them, and a
  deprecation window would have served nobody.

### Fixed

- The Python client's binary downloads asked only for `application/problem+json`, never the PDF or
  image they return; it now accepts every media type an operation declares.

## [1.2.0] - 2026-09-03

### Added

- `app.epistola.contract:client-jakarta`, a Java client for Jakarta EE application servers
  (WildFly, Open Liberty, Payara, Quarkus) built on MicroProfile Rest Client. It has the same
  features as the Spring client and no runtime dependencies: every container-supplied API is
  `compileOnly`.
- `EpistolaClient` in the Kotlin client: one builder that assembles identity, JSON configuration,
  problem parsing and API-key or JWT authentication into a `RestClient`. It always installs the
  problem handler, can build several clients with different read timeouts, and uses
  `java.net.http.HttpClient`, which supports `PATCH`.
- `ProblemDetail.extensions` and `ProblemDetailException.extensions` in the Kotlin client, exposing
  problem-body members beyond the RFC 9457 base that were previously discarded.
- `x-client-identity` in the spec: a machine-readable form of the `X-EP-Node-Id` header and the
  `User-Agent` grammar.
- The contract constants both sides of the wire share — problem-type slugs, client identity,
  problem extension members and the versioned media types — are generated into every JVM module.
  Both clients expose `ContractMediaTypes`.
- A cross-client conformance suite (`make conformance`). A scripted server plays each scenario in
  `contracts/api/conformance/scenarios` against every client and judges the recorded requests. It
  covers identity headers, media types, both auth schemes, result collection and backoff,
  compression, query and body serialization, murmur3 routing and RFC 9457 parsing, can validate
  requests against the spec through Prism (`backend: prism`), and checks fixtures against the
  response schemas.

### Changed

- **Source-breaking (Kotlin):** enum constants keep the contract's spelling
  (`VersionDto.Status.DRAFT` becomes `.draft`), so enum query parameters are sent as declared.
- **Source-breaking:** `SchemaCache.getOrLoad` and `TtlSchemaCache.evict` (and their .NET and
  Python equivalents) take the catalog id.
- The Kotlin client depends on `spring-web` instead of `spring-boot-starter-web` (15 artifacts
  instead of 33) and exposes Spring and Jackson in `compile` scope. Applications that relied on it
  for the web starter must declare it themselves.
- The Kotlin client signs JWTs with plain `java.security` (RS256, ES256) instead of
  `nimbus-jose-jwt`.
- Wire-protocol logic shared by the JVM modules (partition routing, backoff, decompression,
  `User-Agent`, problem URIs, JWT signing, murmur3) lives in `contracts/api/protocol-java` and is
  compiled into each artifact rather than published. An application should use one Epistola
  artifact, not two.
- An incomplete `JwtSigner.builder()` throws `IllegalArgumentException` in both JVM clients.
- The Kotlin client detects result-stream compression from its leading bytes instead of
  `Content-Encoding`.
- The JVM conformance drivers build separately from the published clients, and the Kotlin client
  is a single-project Gradle build.

### Fixed

- Every client's `ResultCollector` could busy-loop after a burst of results or a server outage;
  the backoff is now floored at `minInterval`. **Anyone running a collector should upgrade.**
- `routingKeyToMe` returned keys that routed to other nodes.
- The template schema cache ignored the catalog, so two catalogs holding the same template id
  shared one schema.
- `partitionFor` divided by zero when the server reported no partitions.
- Kotlin client:
  - Binary operations (`downloadDocument`, `previewDocument`, `importCatalog`, asset content) always
    failed with `UnknownContentTypeException`. They now use Spring's `Resource`; a multipart
    `Resource` built from bytes needs a `filename`.
  - Enum query parameters were sent as the constant name (`direction=DESC`).
  - Generation requests sent `attributes: null`, which a spec-validating server rejects.
- Kotlin and .NET clients: partial updates sent `null` for every unset field, so a `PATCH` erased
  fields the caller never touched. Unset fields are now omitted.
- .NET client: result collection dropped the base path of a base URL without a trailing slash.
- Python client:
  - Only the first line of an uncompressed result batch was read, so batches were never
    acknowledged and redelivered forever. **Anyone running a Python collector should upgrade.**
  - Requests did not accept `application/problem+json`.

## [1.1.0] - 2026-08-20

### Added

- Catalog wire v6: optional qualified catalog attributes, exact-case keywords, and same-catalog
  icon and gallery images. v4 and v5 archives migrate to empty attributes and keywords.
- The V4 catalog fingerprint, covering v6 discovery metadata. Legacy V1–V3 verification is kept
  for v4 and v5 archives.
- Optional catalog-wide license metadata: a display name plus optional SPDX expression, URL and
  copyright text.
- Optional `TemplateResource.pdfaEnabled`, defaulting to `true` when absent.
- Inheritable `listItemSpacing` for text, rich-text block and data-list components (`sp`/`pt`,
  default `0.5sp`).
- Complete versioned JSON Schemas for the catalog manifest and resource details, generated
  TypeScript wire types, and shared Kotlin/TypeScript fixture checks that keep them in parity.
- Documented the planned 2.0 requirement that every data contract has at least one valid named
  example, with its migration policy. 1.x behaviour is unchanged.

### Changed

- `CatalogInfo` no longer offers JVM destructuring or legacy `copy` shims; consumers recompile.

## [1.0.1] - 2026-08-04

### Fixed

- Catalog fingerprinting of JSON Schemas with a property named `type` whose value is an object.

## [1.0.0] - 2026-07-30

- Declared the Epistola contract stable with its first major release.

## [0.16.1] - 2026-07-30

### Fixed

- Catalog v4→v5 migration of JSON Schemas with a property named `type` whose value is an object.

## [0.16.0] - 2026-07-29

### Added

- REUSE-compliant EUPL-1.2 licensing, with a CI check for unlicensed files.

### Changed

- **Breaking (catalog):** wire v5 replaces stencil `isDraft` flags with exact `draftVersion`
  provenance. v4 archives migrate with notices, and V3 fingerprints keep older releases verifiable.

### Fixed

- Component style validation expands style families like the editor does, so values such as
  `paddingTop` are accepted.

## [0.15.0] - 2026-07-28

### Added

- Portable template validation (`TemplateValidator`) with stable finding codes, and
  `TemplateValidationContext` for resolving resources.
- Safe, deterministic catalog archive reading and writing with size, entry-count and
  expansion-ratio limits.
- `CatalogSchemaMigrator` for wire-version gating and `CatalogCanonicalizer` for content-based
  fingerprints.
- Whole-catalog validation (`CatalogValidator`, `ResourceValidator`).
- Version-pinned stencil composition: stencils can reference other published stencil versions,
  with cycle detection and a five-level nesting limit (`STENCIL_NESTING_DEPTH_EXCEEDED`).
- V2 catalog fingerprints covering publisher, compatibility and manifest metadata, via
  `currentFingerprint(catalog)`. `fingerprint(catalog)` still returns V1, and V1 hashes still
  validate.
- A language-neutral catalog conformance suite, published in both the Maven and npm artifacts.
- Standalone parameter-schema validation.
- A non-empty Dokka documentation JAR and expanded KDoc.

### Changed

- **Breaking:** the catalog artifact is `app.epistola.contract:epistola-catalog` (npm
  `@epistola.app/epistola-catalog`), and registry resources live under `META-INF/epistola-catalog`.
  No compatibility artifact is published.
- **Breaking (REST API):** template-model schemas reference the catalog contract directly, so the
  generated models are `TemplateDocument`, `Node`, `Slot`, `ThemeRef`, `PageSettings`, `Margins`,
  `DocumentStyles` and `BlockStylePreset` instead of their `*Dto` variants.
- The server stubs reuse the catalog's Kotlin classes and expose `epistola-catalog` transitively.
- **Validation tightening:** whole-catalog validation rejects invalid stencil parameter schemas, a
  `modelVersion` other than `1`, and missing template themes. Installed data is untouched, but
  re-importing an invalid catalog fails.
- An older `schemaVersion` is rejected unless an explicit migration exists.
- Text-node content must be a ProseMirror document object.
- The npm package no longer exposes `/generated/*`; theme, component and style types are exported
  from the package root.
- Rich-text reference schemas moved into the catalog artifact, and example data is validated with
  a full JSON Schema 2020-12 engine.
- `CatalogArchive.paths` lists regular files only.
- The repository is organised as two self-contained domains, `contracts/api` and
  `contracts/catalog`. Published coordinates are unchanged.
- Catalog publishing verifies release tags, fails on publication errors, and checks the published
  artifacts from clean consumers.

### Fixed

- Omitted stencil `isDraft` is treated as non-draft, as the editor does.
- Optional static component slots, nested template finding paths, and non-recursive nested
  stencils.
- Template property validation with Jackson 3, several missing style declarations, and table style
  applicability.
- The optional cross-catalog theme key is consistent across Kotlin, JSON Schema and TypeScript.
- Generated Kotlin models keep `modelVersion` integer-typed, and inherited theme references no
  longer require override-only fields.
- The npm package includes its source maps.

## [0.14.0] - 2026-07-23

### Added

- API-key authentication through `Authorization: ApiKey <key>`. `X-API-Key` still works but is
  deprecated. New problem type `api-key-auth-disabled`.
- Endpoints that already existed in Epistola Suite: data-contract draft, update, publish and list;
  variant draft create, publish and discard; code-list entry hide and show; catalog release,
  subscribed catalog upgrade and stencil upgrade.
- Catalog-scoped asset list, upload, download and delete endpoints.

### Changed

- Operations declare `x-required-permissions`, `x-required-platform-roles` or
  `x-required-authentication`, matching Suite's permission model, instead of the old role labels.

### Fixed

- The server stubs JAR sets `Implementation-Version`, so Suite reports the contract version in
  `/api/ping`.

## [0.13.0] - 2026-07-22

### Added

- The Python client `epistola-client` (PyPI).
- The editor component and style registries ship in `epistola-model` as a typed TypeScript facade,
  raw JSON exports and Maven classpath resources, with validation of examples, child rules and style
  keys.

### Changed

- **Breaking:** editor component `parameters` are explicit: `{ "kind": "dynamic" }` or
  `{ "kind": "static", "schema": … }` instead of `null`; a missing `parameters` means none.

### Fixed

- Python client generation, packaging checks and snapshot versioning in CI.

## [0.12.0] - 2026-07-17

### Added

- The .NET client `Epistola.Contract.Client` (NuGet), with a CycloneDX SBOM attached to each
  release.
- `NodeDto.props` documents the stencil node's identity props (`stencilId`, `catalogKey`,
  `version`, `isDraft`).
- The `pagefooter` convention is documented next to `pageheader`.

### Changed

- **Breaking:** `CreateVariantRequest.title` and `UpdateVariantRequest.title` are required and
  non-blank, as the server already enforced.
- `VariantDto.title` and `VariantSummaryDto.title` are required and non-nullable.

### Fixed

- Template-model examples match what the renderer accepts: rich-text documents for text content,
  `assetId` for images, and `columnSizes` for columns (#18).

## [0.11.0] - 2026-07-10

### Added

- `sort` and `direction` (`asc`/`desc`, default `desc`) on the paginated list endpoints. The server
  decides which `sort` fields it accepts and rejects others with 400.

## [0.10.0] - 2026-07-03

### Added

- Pagination on every list endpoint, through shared `page`/`size` parameters and a `PageMeta`
  object.
- The machine-readable problem-type registry `x-problem-types`, with a check that keeps
  `docs/error-types.md` in line. The Kotlin `KnownProblemSlugs` is generated from it.
- A reusable `BadRequestError` response.
- `x-deprecated: true` on `apiKeyAuth`.
- A lint check that restricts the spec to its allowed media types.

### Changed

- **Breaking:** pagination fields move into a nested `page` object, and `page` becomes
  `page.number`, on the tenant, consumer, generation-job and document lists.
- `DataModelValidationProblemDetail` maps to Spring's `ProblemDetail` in the server stubs.
- `make breaking` flattens `allOf` and shared parameters before diffing.
- Spec tooling (Redocly, Prism, oasdiff, Node) is pinned, and Gradle builds share one version
  catalog.

## [0.9.0] - 2026-07-03

### Added

- Optional `parameterSchema` on stencil versions and their create and update requests.
- The `data-model-validation-error` problem type (422), with typed handling in the Kotlin client
  (`isDataModelValidationProblem`, `validationErrors`) and a builder in the server stubs.
- `updateTemplate` documents its 409 and 422 responses.

### Fixed

- `UpdateTemplateRequest.forceUpdate` is described correctly: it confirms a breaking data-model
  change and does not bypass example validation.

## [0.8.0] - 2026-06-24

### Added

- Optional `StencilResource.parameterSchema`, so a stencil's parameters survive a catalog
  round-trip.

## [0.7.0] - 2026-06-05

### Added

- Opt-in typed error handling in the Kotlin client: `installProblemDetailHandler()` throws a
  `ProblemDetailException` with the problem type, slug and field errors.
- The error-type registry (`docs/error-types.md`) and the `bad-request` problem type.

### Changed

- Errors are RFC 9457 Problem Details (`application/problem+json`), discriminated by their `type`
  URI. Each error response references a shared component per problem type, and 429 responses
  advertise `Retry-After`.
- The server stubs use Spring's `ProblemDetail`, with an opt-in `ProblemDetails` helper.
- Problem `instance` is a URI reference.

### Removed

- The pre-Problem-Details schemas `ErrorResponse`, `ValidationErrorResponse` and `FieldError`.

### Fixed

- Server stubs keep the success media type on responses without a body.

## [0.6.0] - 2026-05-21

### Changed

- **Breaking (catalog):** `StencilResource.version` is required. Archives from older exporters must
  be re-exported.

## [0.5.3] - 2026-05-19

### Added

- `importCatalog` takes an optional `authoredMode` (`MERGE`, the default, or `REPLACE`, which also
  deletes resources missing from the archive) for authored catalogs.
- `ImportCatalogResponse.aborted`, telling a retryable aborted upgrade apart from a finished import.

## [0.5.2] - 2026-05-19

### Added

- `previewCatalogUpgrade`, a read-only preview of upgrading a subscribed catalog.

## [0.5.1] - 2026-05-18

### Added

- Optional `ReleaseInfo.fingerprint`, a SHA-256 of a catalog's canonical content.
- `CatalogDto.releasedVersion` and `CatalogDto.fingerprint`.

## [0.5.0] - 2026-05-17

### Added

- Read-only font endpoints (list and get).
- Catalogs can distribute font families: `FontResource`, `FontVariantEntry`, `DependencyRef.Font`
  and `FontRef`.

## [0.4.0] - 2026-05-12

### Added

- Code-list endpoints (CRUD, refresh from source, list entries), and catalogs can distribute code
  lists (`CodeListResource`, `DependencyRef.CodeList`).
- Attributes can be bound to a code list in the same or another catalog, and `AttributeDto` gains
  `catalog`, `displayName`, `allowedValues`, `codeListBinding`, `catalogType` and `readOnly`.
- Optional `catalog` on `VariantSelectionAttribute`.

## [0.3.0] - 2026-05-05

### Added

- Consumer onboarding: self-registration or OAuth auto-registration, then admin approval of tenants,
  roles and expiry, all managed in Epistola rather than in JWT claims.
- Self-signed JWT authentication, with `JwtSigner` in the client and `ConsumerResolver` in the
  server stubs.
- `POST /ping` for health and metadata exchange.
- Required client identity headers, `User-Agent` and `X-EP-Node-Id`, with `ClientIdentity` in the
  client and `ClientInfo` in the server stubs.
- Result collection: `POST /tenants/{tenantId}/generation/collect` streams results as compressed
  NDJSON with node affinity and failover. The client's `ResultCollector` adds `kick()` and a
  configurable backoff.

### Changed

- `ConsumerDto.authMethod` is `oauth`, `self-signed-jwt` or `api-key`.
- `make release` writes the full release version into `info.version`.

## [0.2.7] - 2026-05-05

### Changed

- `Margins` fields and `PageSettings.margins` are optional in `epistola-model`.
- Multi-arch mock server images build on native runners.

## [0.2.6] - 2026-05-01

### Changed

- `MarginsDto` sides are optional.

### Fixed

- The docs are published under the full release version.

## [0.2.5] - 2026-04-21

### Added

- Optional `TemplateResource.themeCatalogKey` for cross-catalog theme references.

## [0.2.4] - 2026-04-21

### Added

- `TemplateResource.themeId`.

### Fixed

- The docs deploy after releases.

## [0.2.0] - 2026-04-16

This entry also covers the 0.1.x releases, which were not recorded separately.

### Added

- Catalogs: list, and import from a self-contained ZIP. The shared `epistola-model` module
  (Maven and npm) defines the catalog manifest and resource types.
- Stencils: CRUD, versions with publish and archive, usage lookup, and upgrade preview. Templates
  embed them through a dedicated `stencil` node type.
- `POST /tenants/{tenantId}/documents/preview`: a rate-limited synchronous PDF preview.
- Generate and preview requests fall back to the latest published version when neither
  `versionId` nor `environmentId` is given.
- Client-side JSON Schema validation of generation requests (`ValidatingGenerationApi`, pluggable
  `SchemaCache`) and generated `.validate()` extensions for constrained models.
- Theme `spacingUnit`, and `PageSettingsDto.backgroundColor`.
- Typed template-model schemas (`TemplateDocumentDto`, `NodeDto`, `SlotDto`, `ThemeRefDto`,
  `BlockStylePresetDto`).
- Authentication (OAuth 2.0 client credentials, or an API key), role-based access control and
  tenant authorization, with 401 and 403 responses.
- Template data validation (`POST …/templates/{templateId}/validate`).
- Development tooling: `make breaking`, `make mock`, a published Prism mock server image with
  deterministic example responses, and versioned API docs on GitHub Pages.
- Design documents for consumer registration and the event system.

### Changed

- **Breaking:** catalog-scoped endpoints are nested under `/tenants/{tenantId}/catalogs/{catalogId}`,
  and generate and preview requests require `catalogId`.
- **Breaking:** `templateModel` is a typed `TemplateDocumentDto`, `DocumentStylesDto` is an open
  object, and `blockStylePresets` values are `BlockStylePresetDto`.
- **Breaking:** paths have no `/v1` prefix; the version is in the media type.
- **Breaking:** the server module is `server-kotlin-springboot4`, on Spring Boot 4 and Jackson 3.
- **Breaking:** publishing moved to the Sonatype Central Portal.
- The repository became contract-first: the OpenAPI spec is the source of truth and code is
  generated at build time. The Kotlin client uses Spring RestClient instead of Ktor.
- Releases are created as GitHub Releases, with one `vX.Y.Z` tag for all artifacts, and publish only
  after every module builds.

### Removed

- The bulk template import endpoint, superseded by catalog import.

### Fixed

- `MarginsDto` is documented in millimetres, not pixels.
- The mock server image receives the release version and pulls on older Docker clients.
