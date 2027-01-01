# Epistola Kotlin Client

> **Deprecated:** this build, `client-spring3-restclient` (Spring Boot 3, Jackson 2), will be removed
> in the next major release of the contract (3.0). Use
> [`client-spring4-restclient`](../kotlin-spring4-restclient/README.md), the same client for Spring
> Boot 4 and Jackson 3: same packages, classes and builders. This README documents both.

Generated Kotlin client for the Epistola API using Spring RestClient, with additional utilities for authentication, identity management, and generation result collection.

## Installation

```kotlin
// build.gradle.kts
dependencies {
    implementation("app.epistola.contract:client-spring3-restclient:2.0.0")

    // Optional: for lz4 compression support
    implementation("net.jpountz.lz4:lz4-java:1.8.0")
    // Optional: for zstd compression support
    implementation("com.github.luben:zstd-jni:1.5.6-4")
}
```

## Quick Start

```kotlin
val restClient = EpistolaClient.builder("https://epistola.example.com/api", "epk_...")
    .identity(ClientIdentity.builder().nodeId("my-pod-123").product("my-app", "1.0.0").build())
    .build()

val generationApi = GenerationApi(restClient)
val templatesApi = TemplatesApi(restClient)
val systemApi = SystemApi(restClient)
```

`EpistolaClient.builder` is the recommended entry point: identity headers, the JSON configuration
that omits properties you never set, RFC 9457 problem parsing, and API-key auth (or the experimental
self-signed JWT auth), all in one call. See "EpistolaClient — the blessed setup" below for the two
timeout profiles and what it assembles under the hood.

### Building the `RestClient` by hand

`EpistolaClient` is an assembly of independently usable pieces — reach for this instead when you
need a `RestClient` feature it doesn't expose (a custom `ClientHttpRequestFactory`, extra
interceptors in a specific order, `only` the JSON configuration without the problem handler):

```kotlin
val identity = ClientIdentity.builder()
    .nodeId("my-pod-123")                              // Kubernetes pod name or hostname
    .product("my-app", "1.0.0")                        // your application name + version
    .build()

val apiKeyAuth = ApiKeyAuth.of("epk_...")              // Authorization: ApiKey <key>
// or, experimental: a JwtSigner (self-signed JWT), or your IdP's token (OAuth) in an interceptor

val restClient = RestClient.builder()
    .baseUrl("https://epistola.example.com/api")
    .epistolaMessageConverters()                        // omits unset properties (see below)
    .installProblemDetailHandler()                      // typed ProblemDetailException (see below)
    .requestInterceptor(identity.interceptor())         // User-Agent + X-EP-Node-Id
    .requestInterceptor(apiKeyAuth.interceptor())       // Authorization: ApiKey <key>
    .build()
```

## EpistolaClient — the blessed setup

`EpistolaClient.builder(...)` assembles identity, JSON configuration, problem parsing, and
authentication into one `RestClient`. It exists because assembling them by hand is exactly where a
piece goes missing without anything failing loudly: wiring `epistolaMessageConverters()` without
also calling `installProblemDetailHandler()` compiles, runs, and every error response silently comes
back as a bare `RestClientResponseException` instead of a `ProblemDetailException` — no exception of
its own, no log line, just a `catch (e: ProblemDetailException)` block that quietly stops matching.
`EpistolaClient` installs both, every time, because there is no configuration in which a consumer of
this entry point wants only one.

```kotlin
val restClient = EpistolaClient.builder("https://epistola.example.com/api")
    .apiKey("epk_...")                                 // or, experimental: .jwtSigner(signer)
    .identity(ClientIdentity.builder().nodeId("my-pod-123").build())
    .build()
```

`apiKey(...)` and `jwtSigner(...)` are mutually exclusive — whichever is called last on the builder
wins. `EpistolaClient.builder(baseUrl, apiKey)` is a shorthand that sets both in one call, for the
common case of a static key and nothing else to configure.

### Two timeout profiles from one builder

A `Builder` holds the shared configuration — base URL, auth, identity, connect timeout — and `build()`
can be called more than once, with a different `readTimeout(...)` set in between, for the two
profiles a long-running consumer typically needs against the same backend:

```kotlin
val builder = EpistolaClient.builder(baseUrl, apiKey).identity(identity)

// Result-collector polling, preview rendering, catalog import: no read timeout at all, because a
// slow render or a large transfer is not a failure and should not be cut off mid-flight.
val longRunning = builder.readTimeout(null).build()

// Everything else: bounded, so a wedged connection surfaces as an error instead of hanging forever.
val shortCalls = builder.readTimeout(Duration.ofSeconds(30)).build()
```

`readTimeout` defaults to 30 seconds; `connectTimeout` defaults to 10 seconds and applies to both
profiles. The request factory underneath is `java.net.http.HttpClient`, not
`SimpleClientHttpRequestFactory` — the latter wraps `java.net.HttpURLConnection`, which rejects
`PATCH` outright (`ProtocolException: Invalid HTTP method: PATCH`), and the contract has twelve
`PATCH` operations.

## JSON configuration

Call `epistolaMessageConverters()` when building the `RestClient`. It installs a Jackson converter
that **omits properties you never set** instead of writing them as `null`, and reads
`application/problem+json` with the same mapper.

This is not cosmetic. The generated request models are plain nullable properties with no way to
distinguish "not set" from "explicitly null", so whatever the serializer does with an unset property
becomes the request's meaning:

- On the API's `PATCH` operations an omitted or null member keeps its value, and contracts before
  2.0 documented null as "clear" on some of them (`description`, `contact`, `expiresAt` of
  `UpdateConsumerRequest`, among others). Against a server built to one of those, a default mapper
  turns `UpdateConsumerRequest(name = "…")` into a rename *and* an erase of everything you left
  alone.
- Some fields do not accept null at all. `GenerateDocumentRequest.attributes` is typed `array` with
  no null in the union, so a default mapper produces a body that a server validating against the
  contract rejects outright.

Removing a value never relies on null. An empty string removes an optional text member (such as
`description = ""`), an empty array or object replaces a list or a map with nothing, and a member
that has neither has an explicit flag (`clearExpiresAt = true`, `clearDefaultTheme = true`,
`clearCodeListBinding = true`).

A `null` inside free-form JSON, such as a member of a generation request's `data`, is your value,
not an unset property, and goes out as is: an item's `data` sent back to render again arrives
exactly as it was read.

`EpistolaJson.objectMapper` is the same mapper, exposed for anywhere you serialize these models
yourself.

### Binary operations return `Resource`, not `File`

Every operation the contract declares as `format: binary` — downloading a document, rendering a
preview, fetching or uploading an image's content, importing a catalog archive — is generated as
`org.springframework.core.io.Resource`, both for responses and for multipart request parts. Spring
converts `Resource` out of the box, on the response side and the multipart side alike, so these
calls work with a completely default `RestClient` — no converter to install, nothing to opt into.

This used to be `java.io.File`, which Spring has no converter for at all: every one of these calls
failed outright, always, with `UnknownContentTypeException`, whatever you configured. `Resource` is
also the more useful type for a caller who already has the bytes — `ByteArrayResource(bytes)` needs
no temporary file, where `File` forced you to write one just to hand it back.

One thing to know about the upload side: a multipart file part's `Content-Disposition` only gets a
`filename` attribute if the `Resource` reports one. `ByteArrayResource` returns `null` from
`getFilename()` unless you override it, and a part with no filename is indistinguishable from a
plain form field to a multipart parser expecting a file — override it:

```kotlin
val archive = object : ByteArrayResource(bytes) {
    override fun getFilename() = "catalog.zip"
}
// Installs the release the archive carries, beside the catalog's others, creating the catalog
// when the tenant does not have it.
catalogsApi.importCatalog(tenantKey, archive)
```

`FileSystemResource(file)` needs no such override — a real file always has a name.

## Client Identity

Every request must include `User-Agent` and `X-EP-Node-Id` headers. The `ClientIdentity` class manages these automatically.

```kotlin
val identity = ClientIdentity.builder()
    .nodeId("invoice-service-pod-7f8b9c")              // required: identifies this instance
    .product("valtimo-epistola-plugin", "1.2.0")       // optional: additional software stack info
    .product("gzac", "5.0.0")                          // optional: more products
    .build()

// Produces headers:
// User-Agent: epistola-contract/x.y.z valtimo-epistola-plugin/1.2.0 gzac/5.0.0
// X-EP-Node-Id: invoice-service-pod-7f8b9c

// Access values
identity.userAgent       // "epistola-contract/x.y.z ..."
identity.nodeId          // "invoice-service-pod-7f8b9c"
ClientIdentity.contractVersion  // "2.0.0" (from build)
```

If `nodeId` is not set, it defaults to the local hostname.

## Authentication

### API Key

The supported authentication method. Static tenant API keys are sent through the standard
`Authorization` header:

```kotlin
val restClient = RestClient.builder()
    .baseUrl("https://epistola.example.com/api")
    .requestInterceptor(identity.interceptor())
    .requestInterceptor(ApiKeyAuth.of("epk_...").interceptor()) // Authorization: ApiKey <key>
    .build()
```

Some Epistola Suite deployments may disable API-key authentication entirely. When that happens,
the API returns a Problem Details response with `type` slug `api-key-auth-disabled`; switch on the
slug in `ProblemDetailException` and guide the caller to JWT auth.

### Self-Signed JWT (experimental)

> **Experimental.** Epistola Suite may not implement self-signed JWT authentication or the
> Consumers API it registers through yet, and the flow may still change. Use an API key for
> production integrations.

The key-pair counterpart of an API key: your application signs short-lived JWTs with a private key
registered with Epistola, and never shares a secret.

**Setup (one-time):**

```bash
# Generate a key pair
openssl genrsa -out private.pem 2048
openssl rsa -in private.pem -pubout -out public.pem

# Register with Epistola (the consumer starts in 'pending' status)
curl -X POST https://epistola.example.com/api/tenants/acme-corp/consumers/register \
  -H "Content-Type: application/vnd.epistola.v2+json" \
  -d '{
    "id": "invoice-service",
    "name": "Invoice Service",
    "publicKey": '"$(jq -Rs . < public.pem)"',
    "requestedPermissions": { "generation": "write", "catalogs": "read" }
  }'

# Wait for tenant manager to approve your registration
```

**Usage:**

```kotlin
val signer = JwtSigner.builder()
    .consumerId("invoice-service")                     // must match registered ID
    .privateKey(JwtSigner.loadPrivateKey(Path.of("private.pem")))
    .tokenLifetime(Duration.ofSeconds(60))             // default: 60s
    .build()

// As interceptor (recommended — auto-creates fresh JWT per request)
val restClient = RestClient.builder()
    .baseUrl("https://epistola.example.com/api")
    .requestInterceptor(signer.interceptor())
    .build()

// Or create tokens manually
val jwt: String = signer.createToken()
```

Supports RSA (2048+) and EC (P-256) keys. Each token includes `iss`, `iat`, `exp`, and a unique `jti` for replay protection.

### OAuth (experimental)

> **Experimental.** Epistola Suite may not implement OAuth consumers yet, and the flow may still
> change.

For environments with an IdP (Keycloak, Azure AD, etc.). Use your IdP's token directly.

```kotlin
// Example with a custom interceptor that fetches tokens from your IdP
val restClient = RestClient.builder()
    .baseUrl("https://epistola.example.com/api")
    .requestInterceptor(identity.interceptor())
    .requestInterceptor { request, body, execution ->
        request.headers.setBearerAuth(myOAuthTokenProvider.getToken())
        execution.execute(request, body)
    }
    .build()
```

## Newer servers

A minor version of the contract may add response members and enum values ("Compatibility within
2.x" in the API description), so this client keeps working against a later 2.x server:

- a response member it does not know is ignored;
- an enum value it does not know reads as that enum's `unknown_default_open_api` constant.

Both depend on the mapper: `EpistolaJson.objectMapper` (what `epistolaMessageConverters()`
installs) disables `FAIL_ON_UNKNOWN_PROPERTIES` and enables
`READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE`. A plain `jacksonObjectMapper()` fails on an unknown
member, and Spring Boot's mapper on an unknown value of an enum declared inline on a model.

```kotlin
when (job.status) {
    GenerationJobStatus.completed -> collect(job)
    GenerationJobStatus.failed, GenerationJobStatus.cancelled -> report(job)
    else -> retryLater(job) // pending, in-progress, awaiting-input, and any status added later
}
```

What a client ignores it cannot send back. A request built from a response carries only the members
this client knows, and an unknown enum value goes out as `unknown_default_open_api`, which the server refuses with
400. That matters where a write replaces what was read: a template document read with
`getVariantContent` (or `getStencilContent`) and written back with `updateVariantContent` (or
`updateStencilContent`) loses every member a newer catalog wire version added. Edit template
documents with a client at least as new as the server, and change a consumer's permissions by
sending only the resources you change, never the object you read.

## Error Handling

The API reports errors as [RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457)
(`Content-Type: application/problem+json`). The machine-readable discriminator is the problem
**`type`** URI — clients switch on `type`, not on a status code or a separate error code.

By default Spring RestClient throws a raw `RestClientResponseException` whose body you would have
to parse yourself. The opt-in `installProblemDetailHandler()` builder extension parses the
problem body and throws a typed **`ProblemDetailException`** instead:

```kotlin
import app.epistola.client.error.installProblemDetailHandler

val restClient = RestClient.builder()
    .baseUrl("https://epistola.example.com/api")
    .requestInterceptor(identity.interceptor())
    .requestInterceptor(signer.interceptor())
    .installProblemDetailHandler()                     // <-- opt-in
    .build()
```

`ProblemDetailException` extends `RestClientResponseException`, so existing
`catch (e: RestClientResponseException)` sites keep working. Switch on the `type` slug:

```kotlin
import app.epistola.client.error.ProblemDetailException
import app.epistola.client.error.KnownProblemSlugs

try {
    tenantsApi.getTenant("acme")
} catch (e: ProblemDetailException) {
    when (e.typeSlug) {
        KnownProblemSlugs.NOT_FOUND                   -> log.warn("Tenant missing: ${e.detail}")
        KnownProblemSlugs.VALIDATION_ERROR            -> e.errors.forEach { println("${it.field}: ${it.message}") }
        KnownProblemSlugs.DATA_MODEL_VALIDATION_ERROR ->
            e.validationErrors.forEach { (example, failures) ->
                failures.forEach { println("$example ${it.path}: ${it.message}") }
            }
        KnownProblemSlugs.RELEASE_DEPENDENCIES_MISSING ->   // from deployCatalogRelease
            e.missingDependencies.forEach {
                println("${it.registry}/${it.namespace}/${it.catalogKey}@${it.version}: ${it.reason}")
            }
        KnownProblemSlugs.RELEASE_DEPENDENCIES_UNRELEASED -> // from releaseCatalogDraft
            e.unreleasedDependencies.forEach {
                println("${it.registry}/${it.namespace}/${it.catalogKey}: draft ${it.releaseName} (${it.releaseId})")
            }
        KnownProblemSlugs.CATALOG_READ_ONLY ->           // any write to a catalog that cannot be changed
            log.warn("catalog cannot be changed here: ${e.readOnlyReason}")
        KnownProblemSlugs.MERGE_CONFLICTS_UNRESOLVED ->  // mergeIntoCatalogDraft (alpha)
            e.unresolvedConflicts.forEach { println("needs ours or theirs: $it") }
        KnownProblemSlugs.MERGE_PREVIEW_OUTDATED ->      // the draft or the release changed since the preview
            println("preview the merge again")
        KnownProblemSlugs.MERGE_BASE_MISSING ->          // the merge base is not installed here
            println("install ${e.missingBaseVersion} (${e.missingBaseFingerprint}) first")
        KnownProblemSlugs.CATALOG_VERSION_BEHIND ->      // releaseCatalogDraft: name these in acknowledgedBehind
            println("the draft is behind ${e.behind}")
        KnownProblemSlugs.CATALOG_DRAFT_IN_USE ->        // deleteCatalogRelease: the draft cannot be discarded yet
            println("named by ${e.dependents.map { "${it.catalogKey}: ${it.releaseName}" }}; holds ${e.heldResources}")
        KnownProblemSlugs.AMBIGUOUS_VARIANT ->           // generateDocument, previewDocument: name one by variantKey
            println("several variants match: ${e.tiedVariants}")
        KnownProblemSlugs.FORBIDDEN ->                   // any refused authorization
            println(e.requiredPermission?.let { "grant a role with $it in ${e.refusedTenantKey}" } ?: e.refusalReason ?: e.detail)
        KnownProblemSlugs.CATALOG_RENDERING_DEFAULTS_TOO_NEW -> // importCatalog, installCatalogRelease
            println("upgrade Epistola: the release renders with defaults ${e.extensions["renderingDefaultsVersion"]}, this has up to ${e.extensions["supportedVersion"]}")
        KnownProblemSlugs.RELEASE_NUMBER_TAKEN ->        // publishReleaseToRegistry (alpha), importCatalog, install…Release
            println("this version or release id names another release: release under a new version")
        KnownProblemSlugs.CATALOG_SOURCE_UNAVAILABLE ->  // installCatalogRelease, listAvailableCatalogReleases
            // 503: the source could not be reached (Retry-After may say when to try again);
            // 502: it answered badly. Nothing was installed.
            log.warn("catalog source unavailable (${e.problemStatus}): ${e.detail}")
        else                                          -> throw e   // a type this client does not know: handle it by e.problemStatus
    }
}
```

Each field error's `code` says why the field failed (`min-length`, `stencil-recursion`,
`catalog-resources-not-ready`, ...), or is `null` when the server sent none. Compare it against
`KnownValidationCodes`, generated from the contract's registry, and keep an `else` branch: new
codes may come in a minor version.

`ProblemDetailException` exposes `type`, `typeSlug`, `title`, `problemStatus`, `detail`,
`help` (the type's page with this request's context, such as `?operation=getTemplate`, or `null`;
switch on the type, not on this, and open it for hints), `errors` (field-level validation errors, empty unless it's a validation problem),
`validationErrors` (per-example data-model failures, empty unless it's a
`data-model-validation-error` problem), `missingDependencies` (the dependency releases a
`release-dependencies-missing` problem lists, each with its `reason` kept as the string the server
sent so a future reason is not lost; compare it against `MissingReleaseDependency.Reasons`),
`unreleasedDependencies` (the drafts of other catalogs a `release-dependencies-unreleased` problem
lists, which must be released first or along with the draft, `releaseDependencies`),
`readOnlyReason` (why a `catalog-read-only` problem refused a write, `editing-disabled` or
`supplied-by-epistola`, kept as the string the server sent), `unresolvedConflicts` (the
conflicts of a merge a `merge-conflicts-unresolved` problem lists, as `resourceType/resourceKey`),
`isMergeConflictsUnresolvedProblem`, `missingBaseVersion` and `missingBaseFingerprint` (the
release a `merge-base-missing` problem asks to install first, read from that problem only),
`isMergeBaseMissingProblem`, `behind` and `isCatalogVersionBehindProblem` (the versions a
`catalog-version-behind` problem asks to name in `acknowledgedBehind`), `environments`, `pinnedBy`
and `isReleaseInUseProblem` (what a `release-in-use` problem says still uses the release),
`dependents`, `heldResources` and `isCatalogDraftInUseProblem` (what a `catalog-draft-in-use`
problem says still relies on a draft `deleteCatalogRelease` would discard: the drafts of other
catalogs that name it, as `CatalogDraftRef`, and the resources only it holds, as
`resourceType/resourceKey`),
`tiedVariants` and `isAmbiguousVariantProblem` (the variants an `ambiguous-variant` problem says
match equally well), `requiredPermission`, `requiredPlatformRole`, `refusedTenantKey`,
`refusalReason` and `isForbiddenProblem` (what a `forbidden` problem says was refused: a permission
in a tenant, access to a tenant, a platform role, or a policy's reason, read from that problem
only), `isValidationProblem`,
`isDataModelValidationProblem`, `isReleaseDependenciesMissingProblem`,
`isReleaseDependenciesUnreleasedProblem`, `isCatalogReadOnlyProblem`, and `extensions`. See [error-types.md](../../docs/error-types.md) for the full list of problem `type`
slugs.

Error responses that are **not** `application/problem+json` (e.g. an HTML page from a proxy or
gateway, or an empty body) still surface as a plain `RestClientResponseException` /
`HttpClientErrorException` / `HttpServerErrorException` — the handler is additive and never
hides information.

### Extension members outside `errors` and `validationErrors`

A problem body can carry members this contract doesn't give a dedicated name — the API may add
one to any existing or future problem type without that being a breaking change. `extensions` is a
`Map<String, Any?>` of everything the base fields (RFC 9457's five and `help`) don't already cover:

```kotlin
} catch (e: ProblemDetailException) {
    if (e.typeSlug == "catalog-schema-too-old") {
        val version = e.extensions["version"] as? Int
        val baselineVersion = e.extensions["baselineVersion"] as? Int
        log.error("Bundled catalog schema is version $version; server requires $baselineVersion+")
    }
}
```

`typeSlug` needs no registry entry to work for a problem type either — it strips
[error-types.md](../../docs/error-types.md)'s registered base URI generically, so both `typeSlug`
and `extensions` are available for a problem type the moment the server starts sending it, ahead of
any client release that adds a named constant for it.

## Generating Documents

```kotlin
val api = GenerationApi(restClient)

// Single document
val job = api.generateDocument("acme-corp", GenerateDocumentRequest(
    // the catalog: registry, namespace and key. Leave `registry` out for the server's default
    // registry; name it in full (`registry = "acme.com"`) for a catalog from another one.
    namespace = "acme-corp",           // the namespace within the registry…
    catalogKey = "default",            // …and the catalog's key within that namespace
    templateKey = "invoice",
    data = mapOf("customer" to "Jane Smith", "amount" to 99.99),
    versionRange = "^1.4.0",           // optional: the highest release satisfying this range
    correlationId = "order-123",
    routingKey = "order-123",          // controls which node collects the result
    // optional (2.2): your own references, returned unchanged on the result as `result.context`
    context = mapOf("orderId" to "order-123", "customerRef" to "C-17"),
))
println("Job submitted: ${job.requestId}")

// Batch generation
val batch = api.generateDocumentBatch("acme-corp", GenerateBatchRequest(
    routingKey = "order-456",          // all items route to same node
    items = listOf(
        BatchGenerationItem(namespace = "acme-corp", catalogKey = "default", templateKey = "invoice", data = invoiceData),
        BatchGenerationItem(registry = "acme.com", namespace = "acme", catalogKey = "shipping", templateKey = "packing-slip", data = packingData),
    ),
))
```

### Waiting for one document

With `waitSeconds` (alpha, contract ADR 0017) the server answers when the job has ended, or after that
many seconds, 25 at most. It may answer sooner, and a server that does not know the parameter answers at
once, so pause before asking again. The client's `readTimeout` must be longer than the wait; its default of 30 seconds is.

```kotlin
val deadline = Instant.now().plusSeconds(120)
var status = api.getGenerationJobStatus("acme-corp", job.requestId, waitSeconds = 20)
while (status.status in setOf(GenerationJobStatus.pending, GenerationJobStatus.inMinusProgress) &&
    Instant.now() < deadline
) {
    Thread.sleep(500)
    status = api.getGenerationJobStatus("acme-corp", job.requestId, waitSeconds = 20)
}
```

A job that waits for a form (`awaiting-input`) can take days: do not hold a request for it.
For many documents, collect the results instead.

### Interactive generation (alpha)

When the caller has only part of the data, a person can complete it in a form Epistola serves
(contract ADR 0011). Send `interactive`; with `trigger = incomplete` the form appears only when the
data misses a required field or holds an invalid value, with `always` every time. A server that does
not support it ignores the member and answers an ordinary job without `interactive`.

```kotlin
val job = api.generateDocument("acme-corp", GenerateDocumentRequest(
    namespace = "acme-corp",
    catalogKey = "letters",
    templateKey = "objection-decision",
    data = mapOf("caseNumber" to "Z-2026-0412"),
    correlationId = "Z-2026-0412",
    interactive = InteractiveGenerationRequest(
        trigger = InteractiveGenerationTrigger.incomplete,
        returnUrl = "https://cases.example.org/cases/Z-2026-0412", // where the browser returns
        title = "Objection decision, case Z-2026-0412",
        links = listOf(InteractiveGenerationLink(label = "Open case", url = "https://cases.example.org/cases/Z-2026-0412")),
    ),
))
val formUrl = job.interactive?.url
when {
    job.interactive == null -> logger.info("This server does not support forms; the job renders as sent")
    formUrl != null -> redirectTo(formUrl) // the job is awaiting-input
    else -> logger.info("The data was complete; no form needed")
}

// A link is short-lived (job.interactive?.urlExpiresAt): never store it. When the person comes
// back, fetch a fresh one; the job hands one out for as long as it waits.
val status = api.getGenerationJobStatus("acme-corp", job.requestId)
when (status.status) {
    GenerationJobStatus.awaitingMinusInput -> status.interactive?.url?.let(::redirectTo)
    // A cancelled job says why: caller, user (the person cancelled the form) or expired.
    GenerationJobStatus.cancelled -> logger.info("Cancelled: ${status.cancelReason}")
    else -> {}
}
```

Items (and collect results, see below) carry the complete `data` the document rendered from, as the
person amended it, and `editedFields`, the JSON Pointers of the fields they changed. That `data` is
valid input for a new request, so rendering again, to correct something or for a newer release,
sends it back as is:

```kotlin
val item = api.listGenerationJobItems("acme-corp", job.requestId).items.first()
store(item.data, item.editedFields)    // what the person entered, not only the PDF

val again = api.generateDocument("acme-corp", GenerateDocumentRequest(
    namespace = "acme-corp",
    catalogKey = "letters",
    templateKey = "objection-decision",
    variantKey = item.variantKey,
    data = requireNotNull(item.data),  // no conversion: the response's type is the request's
    interactive = InteractiveGenerationRequest(trigger = InteractiveGenerationTrigger.always),
))
```

### Downloading the result

`downloadDocument`, `previewDocument`, and an image's `downloadImageContent` all return
`org.springframework.core.io.Resource` — stream it, don't buffer it, unless the document is known to
be small:

```kotlin
val document = api.downloadDocument("acme-corp", documentId)
document.inputStream.use { input -> input.copyTo(outputStream) }
```

### Marking a preview (alpha)

`dataHandling` says what a preview does with data (contract ADR 0013). By default, missing or
invalid data is refused with `template-data-invalid`. `missing: mark` renders although required data
is missing, and `invalid: mark` although supplied data is wrong, each marking the places in the PDF
that need it. `used: mark` highlights where data is used, telling a value that is shown from one that
only decides what is shown. Epistola Suite may not implement it yet, and a server that
does not support it ignores it, so check that `ping` lists the feature `preview-data-handling` first
("What the server supports"):

```kotlin
val preview = api.previewDocument("acme-corp", PreviewDocumentRequest(
    namespace = "acme-corp",
    catalogKey = "letters",
    templateKey = "invoice",
    data = mapOf("customerName" to "Acme B.V."),  // incomplete on purpose
    dataHandling = PreviewDataHandling(
        missing = PreviewFaultHandling.mark,      // or refuse, the default
        invalid = PreviewFaultHandling.mark,
        used = PreviewUsageHandling.mark,
    ),
))
preview.inputStream.use { input -> input.copyTo(outputStream) }
```

### Routing Keys

The `routingKey` determines which consumer node receives the result via the collect endpoint. Results with the same routing key always go to the same node (consistent hashing).

```kotlin
// Use a business key for locality
routingKey = "customer-456"     // all results for this customer → same node

// Use the collector to ensure results come back to THIS node
val myKey = collector.routingKeyToMe("order-123")
routingKey = myKey              // guaranteed to route to this node's partitions
```

## Collecting Generation Results

The `ResultCollector` polls the `/generation/collect` endpoint for finished generation results: completed or failed, or cancelled for an interactive job whose form was cancelled or expired. It uses NDJSON streaming (constant memory), compressed responses, and adaptive polling.

```kotlin
val collector = ResultCollector.builder()
    .restClient(restClient)
    .tenantKey("acme-corp")
    .batchSize(100)                                    // max results per poll
    .minInterval(Duration.ofSeconds(1))                // poll interval when results are flowing
    .maxInterval(Duration.ofSeconds(30))               // max backoff when idle
    .handler { result ->
        when (result.status) {
            "completed" -> {
                println("Document ready: ${result.documentId}")
                println("Correlation: ${result.correlationId}")
                downloadDocument(result.documentId!!)
            }
            "failed" -> {
                println("Generation failed: ${result.error}")
                // An interactive job keeps the person's input, so a failed render does not lose it.
                result.data?.let { store(it, result.editedFields) }
            }
            "cancelled" -> {
                // An interactive job whose form was cancelled (`user`, `caller`) or `expired`.
                println("Form cancelled: ${result.cancelReason}")
            }
            // A later 2.x may add a status. The result is acknowledged once the handler returns,
            // so a status nobody handles is a result lost: log it, at least.
            else -> logger.warn("Result ${result.requestId} has status ${result.status}")
        }
    }
    .errorHandler { e ->
        logger.error("Collection failed", e)
    }
    .build()

// Start the adaptive poll loop (blocks current thread)
collector.start()

// Or poll manually for custom scheduling
val result = collector.collectOnce()
println("Got ${result.count} results, hasMore=${result.hasMore}")
```

### Adaptive Polling

The collector automatically adjusts its polling frequency:

- **hasMore = true** → poll immediately (catching up)
- **Got results** → reset to `minInterval` (1s default)
- **Empty response** → exponential backoff: 1s → 2s → 4s → ... → 30s max
- **Error** → backoff with jitter

### Waiting for results (alpha)

With `waitSeconds` (contract ADR 0017) the server holds a poll that finds nothing until there is a result, so
results arrive as soon as they are ready and an idle collector sends a few requests per minute:

```kotlin
val collector = ResultCollector.builder()
    .restClient(restClient)
    .tenantKey("acme-corp")
    .handler { result -> process(result) }
    .waitSeconds(20)
    .build()
```

- It is off by default, and 25 at most. The client's `readTimeout` must be longer; its default of 30 seconds is.
- A server that does not support it answers at once, and the collector then backs off as it does without it.
  An authenticated `ping` lists `collect-wait` when the server does.
- `stop()` tells the server that this node leaves, so the other nodes get its partitions at once. Let
  `start()` return before the process exits.
- **Give every running process a node id of its own.** Two with the same one end each other's waits and are
  given the same results.

### Partition Routing Helpers

After the first poll, the collector knows which partitions are assigned to this node. Use this to compute routing keys that target your own node:

```kotlin
// After first poll, partition assignment is available
collector.collectOnce()

// Which partition would this key land on?
collector.partitionFor("order-123")       // → 7

// Would this key come to me?
collector.isMyPartition("order-123")      // → true/false

// Get a routing key that guarantees delivery to this node
collector.routingKeyToMe("order-123")     // → "3:order-123" (prefixed to target my partition)
```

### Metrics

Implement `ResultCollector.MetricsListener` for observability:

```kotlin
val collector = ResultCollector.builder()
    .restClient(restClient)
    .tenantKey("acme-corp")
    .handler { result -> process(result) }
    .metricsListener(object : ResultCollector.MetricsListener {
        override fun onPoll(count: Int, hasMore: Boolean, durationMs: Long, error: Exception?) {
            meterRegistry.counter("epistola.collect.polls").increment()
            meterRegistry.counter("epistola.collect.results").increment(count.toDouble())
            meterRegistry.timer("epistola.collect.duration").record(durationMs, TimeUnit.MILLISECONDS)
        }
        override fun onPartitionChange(
            oldAssignment: ResultCollector.PartitionAssignment?,
            newAssignment: ResultCollector.PartitionAssignment,
        ) {
            logger.info("Partition assignment changed: ${newAssignment.mine}")
        }
    })
    .build()
```

### Compression

The collector negotiates compression with the server:

- **gzip** — always available (built-in)
- **lz4** — add `net.jpountz.lz4:lz4-java` to your classpath (fastest decompression)
- **zstd** — add `com.github.luben:zstd-jni` to your classpath (best compression ratio)

The collector auto-detects available decompressors and advertises them to the server via `Accept-Encoding`.

### Shutdown

The collector registers a JVM shutdown hook by default for graceful stop:

```kotlin
// Disable if managing lifecycle yourself
val collector = ResultCollector.builder()
    .registerShutdownHook(false)
    .build()

// Manual stop
collector.stop()  // signals loop to exit after current poll
```

## A template's data contract as one JSON Schema

`getTemplate` returns a template's data contract (`dataModel`) as stored, with its references to
data types (`epistola:dataType/address`) left in, which is what an editor writes back.
`getTemplateDataContract` returns it as one self-contained JSON Schema 2020-12 document instead,
every data type it reaches copied into `$defs`, for a validator or a code generator. It is the one
JSON response that answers `application/schema+json` rather than the vendor media type; the client
asks for it and parses it like any other JSON body, into a plain map.

```kotlin
@Suppress("UNCHECKED_CAST")
val schema = TemplatesApi(restClient)
    .getTemplateDataContract("acme-corp", "~", "acme-corp", "letters", "1.4.0", "invoice") as Map<String, Any?>
val dataTypes = (schema["\$defs"] as? Map<*, *>)?.keys   // address, …
```

Data types themselves are managed through `DataTypesApi` (`listDataTypes`, `getDataType`,
`createDataType`, `updateDataType`, `deleteDataType`, `markDataTypeReady`, `listDataTypeUsage`).

## A theme that inherits from other themes

A theme can name the themes it inherits from (`inheritsFrom`, contract ADR 0015), in its own catalog or in
those its release depends on, and then holds only what differs. A later theme in the list wins over an
earlier one, and the theme itself over all of them. `getTheme` returns it that way, which is what an
editor writes back; `getResolvedTheme` returns it with everything it inherits, and which theme each value came
from. Epistola Suite may not implement it yet, and a server that does not support it ignores `inheritsFrom`,
so check that `ping` lists the feature `theme-inheritance` first ("What the server supports"):

```kotlin
val resolved = ThemesApi(restClient).getResolvedTheme("acme-corp", "~", "acme-corp", "letters", "1.4.0", "parks")
val setBy = resolved.sources["/documentStyles/fontFamily"]?.let(resolved.chain::get)   // the theme that set the font
```

## Ping / Health Check

```kotlin
val systemApi = SystemApi(restClient)

// Basic health check (works without auth)
val pong = systemApi.ping(PingRequest(
    name = "Invoice Service",
    contact = "billing-team@acme-corp.com",
))
println("Server status: ${pong.status}")  // up or degraded

// Authenticated ping includes server details + partition assignment
println("Server version: ${pong.details?.serverVersion}")
println("My partitions: ${pong.details?.partitions?.mine}")
```

### What the server supports

A server may ignore a request member it does not support, so check before relying on one: an
authenticated `ping` lists what the server supports in `details.features` (contract ADR 0014). No
list means the server does not report any, so rely on none. It says what the server supports, not
what your tenant may use.

```kotlin
val features = systemApi.ping(PingRequest()).details?.features.orEmpty()
if (ServerFeature.interactiveMinusGeneration in features) {
    // offer the form
}
```

## Client-Side Validation

The client includes generated `.validate()` extension functions for request DTOs:

```kotlin
import app.epistola.client.validation.validate

val request = CreateTenantRequest(key = "acme-corp", name = "Acme Corporation")
request.validate()  // throws IllegalArgumentException if constraints are violated
```

## Full Example

```kotlin
fun main() {
    val signer = JwtSigner.builder()
        .consumerId("invoice-service")
        .privateKey(JwtSigner.loadPrivateKey(Path.of("/secrets/private.pem")))
        .build()

    val builder = EpistolaClient.builder(System.getenv("EPISTOLA_URL") ?: "http://localhost:8080/api")
        .jwtSigner(signer)
        .identity(
            ClientIdentity.builder()
                .nodeId(System.getenv("HOSTNAME") ?: "local")
                .product("invoice-service", "2.1.0")
                .build(),
        )

    // The two timeout profiles this one builder produces: unbounded for the poll loop, bounded for
    // the request that submits work to it.
    val pollingClient = builder.readTimeout(null).build()
    val apiClient = builder.readTimeout(Duration.ofSeconds(30)).build()

    // Start collecting results in a background thread
    val collector = ResultCollector.builder()
        .restClient(pollingClient)
        .tenantKey("acme-corp")
        .handler { result ->
            if (result.status == "completed") {
                println("Document ${result.documentId} ready for ${result.correlationId}")
            }
        }
        .build()

    Thread({ collector.start() }, "result-collector").apply { isDaemon = true }.start()

    // Submit generation requests
    val api = GenerationApi(apiClient)
    val job = api.generateDocument("acme-corp", GenerateDocumentRequest(
        namespace = "acme-corp",
        catalogKey = "default",
        templateKey = "invoice",
        data = mapOf("customer" to "Jane Smith"),
        routingKey = collector.routingKeyToMe("order-001") ?: "order-001",
    ))
    println("Submitted: ${job.requestId}")

    // Keep running...
    Thread.sleep(Long.MAX_VALUE)
}
```
