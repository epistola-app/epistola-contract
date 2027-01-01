# Epistola Jakarta EE Client

Java client library for the [Epistola](https://github.com/epistola-app/epistola-contract) document
generation API, for applications running on a **Jakarta EE application server** — WildFly, Open
Liberty, Payara, Quarkus — where Spring is not on the classpath and never will be. For a Java
application without such a server there is the [Java client](../java/README.md).

Generated from the OpenAPI contract with [OpenAPI Generator](https://openapi-generator.tech/)
(`java` / `microprofile`), with hand-written glue for identity, authentication, error handling,
result collection and client-side validation. It is the Jakarta counterpart of the Kotlin Spring
client and carries the same conventions.

## What it puts in your WAR

Nothing.

```
$ ./gradlew dependencies --configuration runtimeClasspath
runtimeClasspath - Runtime classpath of source set 'main'.
No dependencies
```

Every API this client uses — JAX-RS, JSON-B, JSON-P, MicroProfile Rest Client, MicroProfile
Config — is supplied by the application server, and is declared `compileOnly` here. There is **no
bundled REST implementation**, so you do not have to write the exclusion every vendor client
eventually earns:

```kotlin
implementation(libs.some.vendor.client) {
    exclude(group = "org.jboss.resteasy")   // not needed for this one
}
```

`DependencyHygieneTest` asserts this on every build: no runtime dependencies, no Spring, no
`javax.*`, no JAX-RS/JSON/servlet implementation.

The wire-protocol logic this client shares with the Kotlin client and the Epistola server module —
partition routing, poll backoff, the `User-Agent` grammar, problem type URIs — is **compiled in**
from `contracts/api/protocol-java` rather than depended on, so it costs you no coordinate to
resolve and no jar to exclude.

Take one Epistola artifact per deployment: this client, *or* the Spring client, *or* the server
stubs. Each carries its own copy of that shared logic under the same package, so two of them in one
WAR would be a split package — which a flat classpath tolerates but JPMS and OSGi do not. In
practice an application is a client or a server, not both.

## Installation

```kotlin
dependencies {
    implementation("app.epistola.contract:client-jakarta:<version>")

    // Already present in a Jakarta EE project; listed for completeness.
    providedCompile("jakarta.platform:jakarta.jakartaee-api:10.0.0")
    providedCompile("org.eclipse.microprofile.rest.client:microprofile-rest-client-api:3.0.1")
    providedCompile("org.eclipse.microprofile.config:microprofile-config-api:3.1")
}
```

```xml
<dependency>
    <groupId>app.epistola.contract</groupId>
    <artifactId>client-jakarta</artifactId>
    <version>VERSION</version>
</dependency>
```

Built against **Jakarta EE 10 / MicroProfile 6** APIs and compiled to **Java 17** bytecode. Those
are the widest common denominator across the four servers; an EE 11 / MicroProfile 7 container runs
it unchanged.

Packages: `app.epistola.client.jakarta.api` (operations), `app.epistola.client.jakarta.model`
(DTOs), and the hand-written helpers under `app.epistola.client.jakarta.{identity,auth,error,collect,validation}`.

## Quick start — injected (the usual way)

Every generated interface is a `@RegisterRestClient`, so CDI injection is all you need:

```java
@ApplicationScoped
public class InvoiceService {

    @Inject
    @RestClient
    GenerationApi generationApi;

    public UUID submit(String tenantKey, Map<String, Object> data) {
        GenerateDocumentRequest request = new GenerateDocumentRequest()
                .namespace("acme-corp")           // the catalog's namespace and key, in the
                .catalogKey("invoices")           // default registry (set .registry("acme.com")
                                                  // for a catalog in another registry)
                .templateKey("monthly-invoice")
                .variantKey("english")
                .versionRange("^1.4.0")           // optional: a version range for the release
                .correlationId("order-7890")
                // optional (2.2): your own references, back unchanged on the result's getContext()
                .context(Map.of("orderId", "order-7890", "customerRef", "C-17"))
                .data(data);

        return generationApi.generateDocument(tenantKey, request).getRequestId();
    }
}
```

Configuration, in `microprofile-config.properties` or as environment variables:

```properties
# MicroProfile Rest Client's own property, one per interface you inject
app.epistola.client.jakarta.api.GenerationApi/mp-rest/url=https://epistola.example.com/api

# Identity — required on every request; node-id defaults to the hostname
epistola.client.node-id=${HOSTNAME}
epistola.client.user-agent.products=zaakafhandelcomponent/3.4.0

# Authentication — an API key, or a self-signed JWT (experimental); not both
epistola.client.api-key=epk_...
# epistola.client.jwt.consumer-id=invoice-service
# epistola.client.jwt.private-key-path=/run/secrets/epistola-key.pem
# epistola.client.jwt.token-lifetime=PT60S
```

Note the base URL includes the `/api` path segment.

A `RestClientListener` registered through `META-INF/services` applies the identity and
authentication filters to Epistola clients as they are built, so there is nothing to wire up. It
touches only the rest-client interfaces this library ships (`…jakarta.api` and `…jakarta.collect`) —
your application's other rest clients are left alone, credentials included. A client built through
`EpistolaRestClients` is skipped too: the two routes are alternatives, and the explicit one wins.

## Quick start — programmatic

For a batch job, a test, or a `@Startup` singleton that assembles its own collaborators:

```java
EpistolaRestClients clients = EpistolaRestClients.builder()
        .baseUri("https://epistola.example.com/api")
        .identity(ClientIdentity.builder()
                .nodeId("my-pod-123")            // defaults to the hostname
                .product("my-app", "1.0.0")      // appended to User-Agent
                .build())
        .apiKey("epk_...")                       // or, experimental: .jwtSigner(...)
        .build();

TemplatesApi templates = clients.api(TemplatesApi.class);
// tenant, registry ("~" = the server's default), namespace, catalog, release, template
TemplateDto template = templates.getTemplate("my-tenant", "~", "acme-corp", "default", "1.4.0", "monthly-invoice");
```

`clients.restClientBuilder()` returns the configured `RestClientBuilder` for anything this does not
cover — a proxy, an SSL context, a provider of your own.

## Client identity

Every request must carry `User-Agent` and `X-EP-Node-Id`. The first `User-Agent` token is always
`epistola-contract/{contractVersion}`, read from a resource the build writes from the spec:

```
User-Agent: epistola-contract/2.0.0 zaakafhandelcomponent/3.4.0
X-EP-Node-Id: my-pod-123
```

## Authentication

Static tenant API keys are the supported method. They are sent as `Authorization: ApiKey <key>`.

`JwtSigner` (**experimental**) mints short-lived self-signed JWTs (RSA-2048+ → RS256, EC P-256 →
ES256) with `iss`, `iat`, `exp` and a fresh `jti` per request. It signs with the JDK's own
`java.security` primitives rather than a JOSE library, so it adds nothing to your deployment.
Epistola Suite may not implement self-signed JWT authentication yet, and the flow may still change.

For OAuth 2.0 client credentials (also experimental on the server side), or any other scheme,
register a `ClientRequestFilter` of your own and configure neither `epistola.client.api-key` nor
`epistola.client.jwt.consumer-id`.

## Newer servers

A minor version of the contract may add response members and enum values ("Compatibility within
2.x" in the API description), so this client keeps working against a later 2.x server: JSON-B
ignores a response member it does not know, and an enum value it does not know reads as that
enum's `UNKNOWN_DEFAULT_OPEN_API` constant. Keep a `default` branch when switching on an enum.

What a client ignores it cannot send back. A request built from a response carries only the members
this client knows, and an unknown enum value goes out as `unknown_default_open_api`, which the server refuses with
400. That matters where a write replaces what was read: a template document read with
`getVariantContent` (or `getStencilContent`) and written back with `updateVariantContent` (or
`updateStencilContent`) loses every member a newer catalog wire version added. Edit template
documents with a client at least as new as the server, and change a consumer's permissions by
sending only the resources you change, never the object you read.

## What the server supports

A server may ignore a request member it does not support, so check before relying on one: an
authenticated `ping` lists what the server supports in `details.features` (contract ADR 0014). No
list means the server does not report any, so rely on none. It says what the server supports, not
what your tenant may use.

```java
PongDetailsDto details = systemApi.ping(new PingRequest()).getDetails();
if (details != null && details.getFeatures() != null
        && details.getFeatures().contains(ServerFeature.INTERACTIVE_GENERATION)) {
    // offer the form
}
```

## Error handling

`application/problem+json` responses arrive as a typed `ProblemDetailException`, with no
registration on your part — every generated interface declares
`@RegisterProvider(ApiExceptionMapper.class)`. Switch on the stable `typeSlug` and compare against
`KnownProblemSlugs` (generated from the contract's `x-problem-types` registry):

```java
try {
    templates.getTemplate("my-tenant", "~", "acme-corp", "default", "1.4.0", "unknown");
} catch (ProblemDetailException e) {
    String slug = e.getTypeSlug();          // null for about:blank and non-Epistola types
    if (KnownProblemSlugs.NOT_FOUND.equals(slug)) {
        log.warn("not found: {}", e.getDetail());
    } else if (KnownProblemSlugs.VALIDATION_ERROR.equals(slug)) {
        e.getErrors().forEach(err -> log.warn("{}: {}", err.getField(), err.getMessage()));
    } else if (KnownProblemSlugs.API_KEY_AUTH_DISABLED.equals(slug)) {
        log.error("this deployment requires JWT authentication");
    } else if (KnownProblemSlugs.RELEASE_DEPENDENCIES_MISSING.equals(slug)) {
        // from deployCatalogRelease: each release the environment would also have to serve, and why
        e.getMissingDependencies().forEach(dep -> log.warn("{}/{}/{}@{}: {}",
                dep.getRegistry(), dep.getNamespace(), dep.getCatalogKey(),
                dep.getVersion(), dep.getReason()));
    } else if (KnownProblemSlugs.RELEASE_DEPENDENCIES_UNRELEASED.equals(slug)) {
        // from releaseCatalogDraft: drafts of other catalogs the draft uses, which a release
        // cannot pin; release them first, or along with it (releaseDependencies)
        e.getUnreleasedDependencies().forEach(dep -> log.warn("{}/{}/{}: draft {} ({})",
                dep.getRegistry(), dep.getNamespace(), dep.getCatalogKey(),
                dep.getReleaseId(), dep.getReleaseName()));
    } else if (KnownProblemSlugs.CATALOG_READ_ONLY.equals(slug)) {
        // any write to a catalog that cannot be changed here: editing-disabled or supplied-by-epistola
        log.warn("catalog cannot be changed here: {}", e.getReadOnlyReason());
    } else if (KnownProblemSlugs.MERGE_CONFLICTS_UNRESOLVED.equals(slug)) {
        // from mergeIntoCatalogDraft (alpha): resolve each to ours or theirs and merge again
        e.getUnresolvedConflicts().forEach(conflict -> log.warn("needs a resolution: {}", conflict));
    } else if (KnownProblemSlugs.MERGE_PREVIEW_OUTDATED.equals(slug)) {
        // the merge sent expectedToken, and the draft or the release changed since that preview
        log.warn("preview the merge again");
    } else if (KnownProblemSlugs.MERGE_BASE_MISSING.equals(slug)) {
        // the merge base is not installed here: install that release first, then merge again
        log.warn("install {} ({}) first", e.getMissingBaseVersion(), e.getMissingBaseFingerprint());
    } else if (KnownProblemSlugs.CATALOG_VERSION_BEHIND.equals(slug)) {
        // releaseCatalogDraft: name these in acknowledgedBehind to release anyway
        log.warn("the draft is behind {}", e.getBehind());
    } else if (KnownProblemSlugs.CATALOG_DRAFT_IN_USE.equals(slug)) {
        // deleteCatalogRelease: drafts of other catalogs name the draft, or it alone holds resources
        // something outside it uses (resourceType/resourceKey); change those first
        log.warn("named by {}; holds {}", e.getDependents(), e.getHeldResources());
    } else if (KnownProblemSlugs.AMBIGUOUS_VARIANT.equals(slug)) {
        // generateDocument / previewDocument: name one by variantKey
        log.warn("several variants match: {}", e.getTiedVariants());
    } else if (KnownProblemSlugs.FORBIDDEN.equals(slug)) {
        // any refused authorization: a permission in a tenant, access to a tenant, a platform role,
        // or a policy (getRefusalReason), each read from this problem only
        log.warn("refused: missing {} in {}", e.getRequiredPermission(), e.getRefusedTenantKey());
    } else if (KnownProblemSlugs.CATALOG_RENDERING_DEFAULTS_TOO_NEW.equals(slug)) {
        // importCatalog / installCatalogRelease: the release renders with rendering defaults this
        // installation does not have (renderingDefaultsVersion, supportedVersion in the body)
        log.warn("upgrade Epistola to receive this release");
    } else if (KnownProblemSlugs.RELEASE_NUMBER_TAKEN.equals(slug)) {
        // publishReleaseToRegistry (alpha): the registry has this version with other content;
        // importCatalog / installCatalogRelease / installRegistryRelease: the tenant has this
        // version with another fingerprint, or this release id as another release
        log.warn("release the changes under a new version");
    } else if (KnownProblemSlugs.CATALOG_SOURCE_UNAVAILABLE.equals(slug)) {
        // from installCatalogRelease / listAvailableCatalogReleases: 503 when the catalog's source
        // could not be reached (Retry-After may say when to retry), 502 when it answered badly
        log.warn("catalog source unavailable ({}): {}", e.getProblemStatus(), e.getDetail());
    } else {                                // always keep a fallback: the API can add problem types
        log.error("{} {}", e.getProblemStatus(), e.getTitle());   // without a client release; handle them by status
    }
}
```

The slug is a plain `String`, so on Java 21 a `switch` with `case null, default ->` reads better; the
`if`/`else` above is what compiles on the Java 17 this client targets.

`ProblemDetailException` extends the generated `ApiException`, so `catch (ApiException e)` keeps
working. Error responses that are not parseable problem+json stay a plain `ApiException`.

`getHelp()` is the problem type's page with this request's context in its query, such as
`https://epistola.app/errors/not-found?operation=getTemplate`, or `null` when the server sent none.
Switch on the type, not on this; open it, or log it, for hints on what to do.

Each field error's `getCode()` says why the field failed (`min-length`, `stencil-recursion`,
`catalog-resources-not-ready`, ...), or is `null` when the server sent none. Compare it against
`KnownValidationCodes`, generated from the contract's registry, and keep a `default` branch: new
codes may come in a minor version.

Some Epistola Suite deployments disable API-key authentication entirely; that arrives as
`KnownProblemSlugs.API_KEY_AUTH_DISABLED`, which is the signal to guide the caller to JWT auth.

## Optimistic locking

Tenants, environments, consumers, catalog drafts and their dependencies, templates, variants,
themes, stencils, data types, code lists (and their entries' hidden flag) and attributes carry a revision, which
a read (and an update) returns as the `ETag` response header. Send it back as `If-Match` and the update is
refused with 412 `resource-modified` if someone changed the resource since you read it.

A generated method returns the body alone, so each operation that answers with an `ETag` or a
`Location` (every create, and the accepted `generateDocument` / `generateDocumentBatch` jobs) has a
sibling, `…WithHttpInfo`, with the same parameters, that returns the whole `Response`: read the
header from it and the body with `readEntity`, and close it when done. An error still arrives as a
`ProblemDetailException`.

```java
String etag;
VariantContentDto content;
try (Response response = variantsApi.getVariantContentWithHttpInfo(
        "acme-corp", "~", "acme-corp", "letters", releaseId, "invoice", "english")) {
    etag = response.getHeaderString("ETag");            // e.g. "7", quotes included
    content = response.readEntity(VariantContentDto.class);
}

try {
    variantsApi.updateVariantContent("acme-corp", "~", "acme-corp", "letters", releaseId, "invoice", "english",
            new UpdateVariantContentRequest().templateModel(edited(content)), etag);
} catch (ProblemDetailException e) {
    if (KnownProblemSlugs.RESOURCE_MODIFIED.equals(e.getTypeSlug())) {
        // changed since the read: read it again, reapply the edit, retry with the new ETag
    }
}
```

Send the tag exactly as received; without `If-Match` the update is applied unconditionally, and
the last write wins.

## Uploading files

`uploadImage` and `importCatalog` send `multipart/form-data`. Pass a `File` and the part gets its
filename, and the media type that filename implies. An image belongs to a release of a catalog, so the
upload names the tenant, the catalog's registry (`~` for the server's default registry), namespace and
key, and the draft it goes into, by its `releaseId`:

```java
@Inject
@RestClient
ImagesApi imagesApi;

ImageDto image = imagesApi.uploadImage(
        "acme-corp", "~", "acme-corp", "main", releaseId, new File("logo.png"), "Logo", null);
```

For content that is not a file on disk, or a media type the filename does not imply, build the parts
and call the overload that takes them:

```java
ImageDto image = imagesApi.uploadImage("acme-corp", "~", "acme-corp", "main", releaseId, MultipartForm.create()
        .file("file", "logo.png", "image/png", bytes)
        .field("name", "Logo")
        .build());
```

A field left `null` is not sent at all, rather than sent empty.

Building the parts needs an implementation of `jakarta.ws.rs.core.EntityPart`, which comes from the
application server and not from this client — inside a WAR there is nothing to add. Only outside a
server (a plain JAX-RS client in a test, say) do you need a multipart provider of your own, such as
`org.jboss.resteasy:resteasy-multipart-provider`.

## Document generation & result collection

Asynchronous generation is the production path, so result collection is not optional.
`ResultCollector` polls `/generation/collect`: NDJSON streamed one result at a time (constant
memory), compression, adaptive polling, a sequence-based acknowledgement cursor that survives a
restart, and partition-aware routing helpers.

```java
@Inject
@RestClient
GenerationCollectApi collectApi;

@Inject
ManagedExecutorService executor;

ResultCollector collector = ResultCollector.builder()
        .collectApi(collectApi)
        .tenantKey("acme-corp")
        .registerShutdownHook(false)          // the container owns the lifecycle
        .handler(result -> {
            switch (result.getStatus()) {
                // result.getRegistry()/getNamespace()/getCatalogKey()/getVersion() name
                // the release rendered; getVersion() is null for a draft rendered through an environment.
                case COMPLETED -> download(result.getDocumentId(), result.getCorrelationId());
                case FAILED -> logFailure(result.getCorrelationId(), result.getError());
                // An interactive job whose form was cancelled (USER, CALLER) or EXPIRED.
                case CANCELLED -> log.info("form cancelled: {}", result.getCancelReason());
                // A later 2.x may add a status (read as UNKNOWN_DEFAULT_OPEN_API). The result is
                // acknowledged once the handler returns, so log what nobody handles, at least.
                default -> log.warn("result {} has status {}", result.getRequestId(), result.getStatus());
            }
        })
        .errorHandler(e -> log.warn("collect failed, backing off", e))
        .build();

executor.submit(collector::start);            // blocks; stop() ends it
```

Configure it like any other client:

```properties
app.epistola.client.jakarta.collect.GenerationCollectApi/mp-rest/url=https://epistola.example.com/api
```

Inside an application server, run `start()` on a `ManagedExecutorService` or drive `collectOnce()`
from a `@Schedule` timer — never on an unmanaged `new Thread(...)`.

**If the handler throws**, the acknowledgement cursor does not advance and the batch is redelivered
on the next poll. Make the handler idempotent.

**Compression**: gzip is handled by the JDK. Add `net.jpountz.lz4:lz4-java` or
`com.github.luben:zstd-jni` to your own build and they are offered in `Accept-Encoding` and used
automatically. The decompressor is chosen by sniffing the stream's magic bytes rather than trusting
`Content-Encoding`, because an application server may have decoded gzip already.

A result of an interactive job (below) also carries `getData()`, the complete data the document
rendered from as the person amended it, a failed render included, and `getEditedFields()`.

**Routing**: `collector.routingKeyToMe(key)` returns a routing key that lands on one of this node's
partitions, so a submission's result comes back to the node that made it. Pass the returned value as
the request's `routingKey`.

```java
String routingKey = collector.routingKeyToMe("order-7890");
generationApi.generateDocument(tenantKey, request.routingKey(routingKey));
collector.kick();                              // a result is expected shortly
```

### Waiting for results (alpha)

With `waitSeconds` (contract ADR 0017) the server holds a poll that finds nothing until there is a result, so
results arrive as soon as they are ready and an idle collector sends a few requests per minute:

```java
ResultCollector collector = ResultCollector.builder()
        .collectApi(collectApi)
        .tenantKey("acme-corp")
        .registerShutdownHook(false)
        .handler(this::process)
        .waitSeconds(20)
        .build();
```

- It is off by default, and 25 at most. The `readTimeout` must be longer.
- A server that does not support it answers at once, and the collector then backs off as it does without it.
  An authenticated `ping` lists `collect-wait` when the server does.
- `stop()` tells the server that this node leaves, so the other nodes get its partitions at once. Let
  `start()` return before the application stops.
- **Give every running process a node id of its own.** Two with the same one end each other's waits and are
  given the same results.

### Waiting for one document

With `waitSeconds` (alpha, contract ADR 0017) the server answers when the job has ended, or after that
many seconds, 25 at most. It may answer sooner, and a server that does not know the parameter answers at
once, so pause before asking again. The `readTimeout` must be longer than the wait.

```java
Instant deadline = Instant.now().plusSeconds(120);
DocumentGenerationJobDto status = generationApi.getGenerationJobStatus(tenantKey, requestId, 20);
while ((status.getStatus() == GenerationJobStatus.PENDING || status.getStatus() == GenerationJobStatus.IN_PROGRESS)
        && Instant.now().isBefore(deadline)) {
    Thread.sleep(500);
    status = generationApi.getGenerationJobStatus(tenantKey, requestId, 20);
}
```

Without the wait, pass `null`.

A job that waits for a form (`awaiting-input`) can take days: do not hold a request for it.
For many documents, collect the results instead.

### Interactive generation (alpha)

When the caller has only part of the data, a person can complete it in a form Epistola serves
(contract ADR 0011). Send `interactive`; with `INCOMPLETE` the form appears only when the data
misses a required field or holds an invalid value, with `ALWAYS` every time. A server that does not
support it ignores the member and answers an ordinary job without `interactive`.

```java
GenerationJobResponse job = generationApi.generateDocument(tenantKey, new GenerateDocumentRequest()
        .namespace("acme-corp")
        .catalogKey("letters")
        .templateKey("objection-decision")
        .data(Map.of("caseNumber", "Z-2026-0412"))
        .correlationId("Z-2026-0412")
        .interactive(new InteractiveGenerationRequest()
                .trigger(InteractiveGenerationTrigger.INCOMPLETE)
                .returnUrl("https://cases.example.org/cases/Z-2026-0412")   // where the browser returns
                .title("Objection decision, case Z-2026-0412")
                .addLinksItem(new InteractiveGenerationLink()
                        .label("Open case").url("https://cases.example.org/cases/Z-2026-0412"))));

if (job.getInteractive() == null) {
    // This server does not support forms; the job renders as sent.
} else if (job.getInteractive().getUrl() != null) {
    return redirectTo(job.getInteractive().getUrl());   // the job is AWAITING_INPUT
}

// A link is short-lived (getUrlExpiresAt()): never store it. When the person comes back, fetch a
// fresh one; the job hands one out for as long as it waits.
DocumentGenerationJobDto status = generationApi.getGenerationJobStatus(tenantKey, job.getRequestId());
switch (status.getStatus()) {
    case AWAITING_INPUT -> redirectTo(status.getInteractive().getUrl());
    // A cancelled job says why: CALLER, USER (the person cancelled the form) or EXPIRED.
    case CANCELLED -> log.info("cancelled: {}", status.getCancelReason());
    default -> { }
}
```

Items (and collect results, above) carry the complete `data` the document rendered from, as the
person amended it, and `editedFields`, the JSON Pointers of the fields they changed. That `data` is
valid input for a new request, so rendering again, to correct something or for a newer release,
sends it back as is:

```java
DocumentGenerationItemDto item = generationApi
        .listGenerationJobItems(tenantKey, job.getRequestId(), null, null, null).getItems().get(0);
store(item.getData(), item.getEditedFields());   // what the person entered, not only the PDF

generationApi.generateDocument(tenantKey, new GenerateDocumentRequest()
        .namespace("acme-corp")
        .catalogKey("letters")
        .templateKey("objection-decision")
        .variantKey(item.getVariantKey())
        .data(item.getData())                     // no conversion: both are Object
        .interactive(new InteractiveGenerationRequest().trigger(InteractiveGenerationTrigger.ALWAYS)));
```

### Marking a preview (alpha)

`dataHandling` says what a preview does with data (contract ADR 0013). By default, missing or
invalid data is refused with `template-data-invalid`. `missing: mark` renders although required data
is missing, and `invalid: mark` although supplied data is wrong, each marking the places in the PDF
that need it. `used: mark` highlights where data is used, telling a value that is shown from one that
only decides what is shown. Epistola Suite may not implement it yet, and a server that
does not support it ignores it, so check that `ping` lists the feature `preview-data-handling` first
("What the server supports"):

```java
File pdf = generationApi.previewDocument("acme-corp", new PreviewDocumentRequest()
        .namespace("acme-corp")
        .catalogKey("letters")
        .templateKey("invoice")
        .data(Map.of("customerName", "Acme B.V."))          // incomplete on purpose
        .dataHandling(new PreviewDataHandling()
                .missing(PreviewFaultHandling.MARK)          // or REFUSE, the default
                .invalid(PreviewFaultHandling.MARK)
                .used(PreviewUsageHandling.MARK)));
```

## Client-side validation

Two independent layers, both opt-in.

**Contract constraints** — `ModelValidation` is generated from the spec's `minLength`, `maxLength`,
`pattern`, `minimum`, `maximum` and `minItems`, so a malformed request is rejected locally instead
of costing a round trip. Each overload returns its argument:

```java
tenants.createTenant(ModelValidation.validate(new CreateTenantRequest().key("acme-corp").name("Acme")));
```

**Template data** — `TemplateSchemaValidator` checks data against a template's data contract and
throws a `TemplateDataValidationException` carrying JSON Pointer paths. By default it asks the
server (`validateTemplateData`); plug in your own `TemplateDataValidator` to check in-process. A
template is addressed by its catalog's registry (`~` for the server's default registry), namespace
and key:

```java
new TemplateSchemaValidator(
        new ServerTemplateDataValidator(templatesApi, "english", "^1.4.0", "production"))
    .validate("my-tenant", "~", "acme-corp", "invoices", "monthly-invoice", data);
```

`ValidatingGenerationApi` wraps `GenerationApi` and reports a rejected generation request as the
same exception. With an in-process validator it checks first, and a batch is reported in full,
each path prefixed with its item index. A request that sends `interactive` is not checked first:
its data may be incomplete on purpose.

```java
ValidatingGenerationApi generation = new ValidatingGenerationApi(generationApi, templatesApi);
generation.generateDocument("my-tenant", request);   // TemplateDataValidationException on failure
```

## A template's data contract as one JSON Schema

`getTemplate` returns a template's data contract (`dataModel`) as stored, with its references to
data types (`epistola:dataType/address`) left in, which is what an editor writes back.
`getTemplateDataContract` returns it as one self-contained JSON Schema 2020-12 document instead,
every data type it reaches copied into `$defs`, for a validator or a code generator. It is the one
JSON response that answers `application/schema+json` rather than the vendor media type; the client
asks for it and parses it like any other JSON body, into a plain `Map`.

```java
Map<?, ?> schema = (Map<?, ?>) templates.getTemplateDataContract("acme-corp", "~", "acme-corp", "letters", "1.4.0", "invoice");
Map<?, ?> dataTypes = (Map<?, ?>) schema.get("$defs");   // address, …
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

```java
ResolvedThemeDto resolved = themes.getResolvedTheme("acme-corp", "~", "acme-corp", "letters", "1.4.0", "parks");
ThemeChainEntryDto setBy = resolved.getChain().get(resolved.getSources().get("/documentStyles/fontFamily"));   // the theme that set the font
```

## Building

The client is generated from the bundled spec, so bundle it first:

```bash
make bundle                        # from the repository root
make build-jakarta                 # or: cd contracts/api/clients/jakarta && ./gradlew build
```

Generated sources land in `build/generated` (APIs and models), `build/generated-problem-slugs`
(`KnownProblemSlugs`) and `build/generated-validation` (`ModelValidation`); none of it is committed.

### Deployment test

A jar that resolves is not a jar that deploys. `WildFlyDeploymentTest` builds a WAR containing this
client plus the smoke application in `src/smokeApp` — a CDI bean that injects a generated
`@RestClient` interface — deploys it into a real WildFly, and calls it:

```bash
./gradlew deploymentTest -PdeploymentTest      # needs Docker
```

It is excluded from `./gradlew build` and from CI because it pulls a WildFly image.

## Relationship to the other clients

| | Artifact | HTTP | JSON |
| --- | --- | --- | --- |
| Kotlin / Spring Boot 3 (deprecated) | `app.epistola.contract:client-spring3-restclient` | Spring `RestClient` | Jackson 2 |
| Kotlin / Spring Boot 4 | `app.epistola.contract:client-spring4-restclient` | Spring `RestClient` | Jackson 3 |
| **Jakarta EE** | **`app.epistola.contract:client-jakarta`** | **MicroProfile Rest Client** | **JSON-B** |
| Java, no framework | `app.epistola.contract:client-java` | the JDK's `HttpClient` | Jackson 2 |
| .NET 8 | `Epistola.Contract.Client` | `HttpClient` | Newtonsoft.Json |
| Python | `epistola-client` | `urllib3` | Pydantic |
| Node.js | `@epistola.app/epistola-client` | the platform's `fetch` | the platform's `JSON` |

All are generated from the same spec and carry the same conventions: identity headers, the
problem-type registry, the result-collection protocol, contract-constraint validation.

Release history: [CHANGELOG.md](../../../../CHANGELOG.md).
