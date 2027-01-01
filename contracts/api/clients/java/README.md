# Epistola Java Client

Java client library for the [Epistola](https://github.com/epistola-app/epistola-contract) document
generation API, for applications that have **no framework** for it: a command-line tool, a plugin, a
desktop application, a server without Spring or Jakarta EE.

It sends with the JDK's own `java.net.http.HttpClient` and reads and writes JSON with Jackson 2.
Generated from the OpenAPI contract with [OpenAPI Generator](https://openapi-generator.tech/)
(`java` / `native`), with hand-written glue for identity, authentication, error handling, uploads,
result collection and client-side validation, the same as in the other clients.

On Spring Boot, take the [Kotlin client](../kotlin-spring4-restclient/README.md); on a Jakarta EE
server, the [Jakarta EE client](../jakarta/README.md). They use the HTTP and JSON stack that is
already there.

## Installation

```kotlin
implementation("app.epistola.contract:client-java:<version>")
```

```xml
<dependency>
    <groupId>app.epistola.contract</groupId>
    <artifactId>client-java</artifactId>
    <version>VERSION</version>
</dependency>
```

Needs **Java 17** or newer. It brings four jars and nothing else, which `DependencyHygieneTest`
checks on every build:

```
com.fasterxml.jackson.core:jackson-annotations
com.fasterxml.jackson.core:jackson-core
com.fasterxml.jackson.core:jackson-databind
com.fasterxml.jackson.datatype:jackson-datatype-jsr310
```

In a plugin that shares its host's classpath, the host may decide which Jackson that is. This client
works with **Jackson 2.15** and later 2.x versions. It keeps an `ObjectMapper` of its own, so it does
not change the host's, nor the other way round.

Take one Epistola artifact per application. Each carries its own copy of the shared protocol logic
(`app.epistola.protocol`), so two of them on one classpath would be a split package.

## Quick start

```java
EpistolaClient epistola = EpistolaClient.builder()
        .baseUri("https://epistola.example.com/api")
        .identity(ClientIdentity.builder().product("my-app", "1.0.0").build())
        .apiKey(System.getenv("EPISTOLA_API_KEY"))
        .build();

DocumentGenerator generator = new DocumentGenerator(epistola.api(GenerationApi::new));
GeneratedDocument document = generator.generate("acme-corp", new GenerateDocumentRequest()
        .namespace("acme-corp")
        .catalogKey("letters")
        .templateKey("invoice")
        .data(Map.of("invoiceNumber", "2026-001", "total", new BigDecimal("121.00"))));

Files.write(Path.of("invoice.pdf"), document.content());
```

`epistola.api(…)` makes any of the generated APIs: `epistola.api(TemplatesApi::new)`,
`epistola.api(CatalogsApi::new)`, and so on. **Make one `EpistolaClient` and keep it.** It is
thread-safe, and all its APIs use its one HTTP client.

Packages: `app.epistola.client.java.api` (operations), `app.epistola.client.java.model` (DTOs), and
the hand-written helpers under
`app.epistola.client.java.{identity,auth,error,multipart,generate,collect,validation}`.

## Connection settings

| Builder method | Default | |
| --- | --- | --- |
| `baseUri` | required | Includes the `/api` path segment |
| `identity` | the hostname as node ID | See below |
| `apiKey` or `jwtSigner` | none | One of the two; see below |
| `connectTimeout` | 10 seconds | |
| `readTimeout` | 60 seconds | Until the server starts to answer, and then for each next part of the answer; `null` waits forever |
| `requestInterceptor` | none | Changes each request just before it is sent |
| `httpClient` | one of its own | Your own `HttpClient`, for a proxy, a certificate or an executor |

```java
EpistolaClient epistola = EpistolaClient.builder()
        .baseUri("https://epistola.example.com/api")
        .httpClient(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .proxy(ProxySelector.of(new InetSocketAddress("proxy.example.com", 3128)))
                .build())
        .requestInterceptor(request -> request.setHeader("traceparent", currentTraceParent()))
        .build();
```

A large document may take longer than `readTimeout`, as long as it keeps arriving. That is different on
**Java 26 and newer**, where the JDK's `HttpClient` counts the whole answer: set a `readTimeout` there that
your largest document fits in, and the batch that `ResultCollector` handles.

Over plain `http` the client's own `HttpClient` speaks HTTP/1.1, because the JDK otherwise asks for an
upgrade to HTTP/2 on the first request, which some servers and proxies refuse.

## Threads

A call blocks the thread that makes it until the answer is there. Share one `EpistolaClient` between as
many threads as you like. It starts one thread that serves all connections, and a pool of workers that
grows with the number of calls at the same moment and is empty again after a minute of rest. A pool of
your own limits that, or replaces it with virtual threads on Java 21 and newer:

```java
HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .executor(Executors.newVirtualThreadPerTaskExecutor())   // or Executors.newFixedThreadPool(4)
        .build();
```

The calls themselves may be made from virtual threads too, which then hold no thread while they wait.

## Client identity

The contract requires `User-Agent` and `X-EP-Node-Id` on every request; the client always sends them.
Add your application as a product, so that the server's logs name it:

```java
ClientIdentity identity = ClientIdentity.builder()
        .nodeId("pod-7")                   // defaults to the hostname
        .product("my-app", "3.4.0")
        .build();
// User-Agent: epistola-contract/2.2.0 my-app/3.4.0
```

## Authentication

An API key goes out as `Authorization: ApiKey <key>`. Self-signed JWT authentication is experimental,
and Epistola Suite may not support it yet:

```java
JwtSigner signer = JwtSigner.builder()
        .consumerId("invoice-service")
        .privateKey(JwtSigner.loadPrivateKey(Path.of("private.pem")))
        .build();
EpistolaClient epistola = EpistolaClient.builder().baseUri(baseUri).jwtSigner(signer).build();
```

For anything else, such as a token from an identity provider, set the header in a
`requestInterceptor`.

## Error handling

Every exception is unchecked. A refusal by Epistola is a `ProblemDetailException`, with the
[RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem parsed; anything else, such as a proxy's
error page or no connection, is the `ApiException` it extends. `getCode()` is the HTTP status, or 0
when there was no response.

```java
try {
    generation.generateDocument("acme-corp", request);
} catch (ProblemDetailException e) {
    switch (e.getTypeSlug() == null ? "" : e.getTypeSlug()) {
        case KnownProblemSlugs.TEMPLATE_DATA_INVALID -> {
            e.getMissingFields().forEach(field -> log(field.getPath() + " is missing"));
            e.getInvalidFields().forEach(field -> log(field.getPath() + ": " + field.getMessage()));
        }
        case KnownProblemSlugs.FORBIDDEN -> log("needs permission " + e.getRequiredPermission());
        default -> throw e;
    }
} catch (ApiException e) {
    log("no usable answer, status " + e.getCode());
}
```

The members some problems add to the base each have a getter on the exception (`getErrors()`,
`getTiedVariants()`, `getMissingDependencies()`, …). It is empty or `null` for every other problem.
`getResponseBody()` has the body as it was sent.

## Generating documents

Generation is asynchronous: a request is accepted, and the document follows. There are two ways to get
it.

### One document, now

`DocumentGenerator` submits the request, waits, and returns the PDF. For a plugin, a script or a
button:

```java
DocumentGenerator generator = new DocumentGenerator(generation, Duration.ofSeconds(30));
try {
    byte[] pdf = generator.generate("acme-corp", request).content();
} catch (DocumentGenerationException e) {
    // Accepted, but no document: it failed (e.getStatus() says how), or it was not ready in time
    // (e.getStatus() is null, and the document may still come). Look it up by its request ID.
    log(e.getRequestId() + ": " + e.getMessage());
}
```

It asks for the status every half second. The server can also hold its answer until the job has ended:
`generation.getGenerationJobStatus(tenantKey, requestId, 20)` waits up to 20 seconds, 25 at most (alpha,
contract ADR 0017). It may answer sooner, and a server that does not know the parameter answers at once, so
pause before asking again. The `readTimeout` must be longer than the wait; its default of 60 seconds is.
Without the wait, pass `null`.

Epistola keeps the document. Delete it with `generation.deleteDocument(tenant, document.documentId())`
if you store it yourself.

### Many documents

An application that generates many submits them and lets `ResultCollector` bring the results. One
request then answers for all of them, and an acknowledgement cursor on the server means nothing is
lost when the application restarts:

```java
ResultCollector collector = ResultCollector.builder()
        .collectApi(epistola.api(GenerationCollectApi::new))
        .tenantKey("acme-corp")
        .handler(result -> {
            switch (result.getStatus()) {
                case COMPLETED -> store(result.getCorrelationId(),
                        generation.downloadDocument("acme-corp", result.getDocumentId()));
                case FAILED -> log(result.getCorrelationId() + ": " + result.getError());
                case CANCELLED -> log("form cancelled: " + result.getCancelReason());
                // A later 2.x may add a status. The result is acknowledged once the handler returns.
                default -> log(result.getRequestId() + " has status " + result.getStatus());
            }
        })
        .errorHandler(e -> log("collecting failed, trying again: " + e))
        .build();

new Thread(collector::start, "epistola-results").start();      // blocks; collector.stop() ends it
```

**If the handler throws**, the cursor does not advance and the batch is delivered again, so make the
handler idempotent. `collectOnce()` collects one batch, for an application with a scheduler of its
own. Results come compressed with gzip; put `net.jpountz.lz4:lz4-java` or
`com.github.luben:zstd-jni` on the classpath and those are used as well.

### Waiting for results (alpha)

With `waitSeconds` (contract ADR 0017) the server holds a poll that finds nothing until there is a result, so
results arrive as soon as they are ready and an idle collector sends a few requests per minute:

```java
ResultCollector collector = ResultCollector.builder()
        .collectApi(epistola.api(GenerationCollectApi::new))
        .tenantKey("acme-corp")
        .handler(this::process)
        .waitSeconds(20)
        .build();
```

- It is off by default, and 25 at most. The `readTimeout` must be longer; its default of 60 seconds is.
- A server that does not support it answers at once, and the collector then backs off as it does without it.
  An authenticated `ping` lists `collect-wait` when the server does.
- `stop()` tells the server that this node leaves, so the other nodes get its partitions at once. Let
  `start()` return before the process exits.
- **Give every running process a node id of its own.** Two with the same one end each other's waits and are
  given the same results.

### Several nodes

With several nodes, `collector.routingKeyToMe(key)` gives a routing key whose results come back to the
node that asked.

## Uploads and downloads

```java
ImageDto image = images.uploadImage("acme-corp", "~", "acme-corp", "main", releaseId,
        FileUpload.of(Path.of("logo.png")), "Logo", null);

ImageDto drawn = images.uploadImage("acme-corp", "~", "acme-corp", "main", releaseId,
        FileUpload.of("mark.svg", "image/svg+xml", bytes), "Mark", null);

byte[] content = images.downloadImageContent("acme-corp", "~", "acme-corp", "main", releaseId, image.getKey());
```

`~` stands for the server's default registry. The media type follows from the file's name unless you
give one, and a field left `null` is not sent. A download is a `byte[]`: nothing is written to disk.

## Optimistic locking

A read returns the resource's revision as the `ETag` header. Send it back as `If-Match`, and the
update is refused with 412 `resource-modified` if someone changed the resource since. Every operation
has a sibling, `…WithHttpInfo`, that returns the headers with the body:

```java
ApiResponse<VariantContentDto> read = variants.getVariantContentWithHttpInfo(
        "acme-corp", "~", "acme-corp", "letters", releaseId, "invoice", "english");
String etag = read.getHeaders().get("ETag").get(0);            // e.g. "7", quotes included

variants.updateVariantContent("acme-corp", "~", "acme-corp", "letters", releaseId, "invoice", "english",
        new UpdateVariantContentRequest().templateModel(edited(read.getData())), etag);
```

Header names are found whatever their case. Without `If-Match` the last write wins.

## Template data as JSON

`data` takes whatever Jackson can write: a `Map`, a class of your own, or a `JsonNode`. A property you
leave unset on a request is not sent; a `null` inside `data` is. A decimal read from free-form JSON is
a `BigDecimal`, so data that comes back from Epistola can be sent again without changing.

To read or write the DTOs outside a call, use `EpistolaJson.objectMapper()`.

## Client-side validation

Two independent layers, both opt-in.

`ModelValidation` is generated from the contract's constraints (`minLength`, `pattern`, `minItems`,
…), so a malformed request is refused before it is sent:

```java
tenants.createTenant(ModelValidation.validate(new CreateTenantRequest().key("acme-corp").name("Acme")));
```

`TemplateSchemaValidator` checks data against a template's data contract without generating anything,
and throws a `TemplateDataValidationException` with a JSON Pointer to each field:

```java
new TemplateSchemaValidator(epistola.api(TemplatesApi::new))
        .validate("acme-corp", "~", "acme-corp", "letters", "invoice", data);
```

It asks the server by default; implement `TemplateDataValidator` to check in-process.
`ValidatingGenerationApi` wraps `GenerationApi` and reports refused data as that same exception.

## Newer servers

A minor version of the contract may add response members and enum values, so this client keeps working
against a later 2.x server: a member it does not know is ignored, and an enum value it does not know
reads as `UNKNOWN_DEFAULT_OPEN_API`. Keep a `default` branch when switching on an enum.

What a client ignores it cannot send back. Edit template documents with a client at least as new as
the server.

## What the server supports

A server may be older than this client, and may ignore a request member it does not support, so check
before relying on one: an authenticated `ping` lists what the server supports (contract ADR 0014). No
list means the server does not report any, so rely on none. It says what the server supports, not what
your tenant may use.

```java
PongDetailsDto details = epistola.api(SystemApi::new).ping(new PingRequest()).getDetails();
if (details != null && details.getFeatures() != null
        && details.getFeatures().contains(ServerFeature.INTERACTIVE_GENERATION)) {
    // offer the form
}
```

## A template's data contract as one JSON Schema

`getTemplate` returns a template's data contract (`getDataModel()`) as stored, with its references to
data types (`epistola:dataType/address`) left in, which is what an editor writes back.
`getTemplateDataContract` returns it as one self-contained JSON Schema 2020-12 document, with every data
type it reaches copied into `$defs`, for a validator or a code generator:

```java
Map<?, ?> schema = (Map<?, ?>) epistola.api(TemplatesApi::new)
        .getTemplateDataContract("acme-corp", "~", "acme-corp", "letters", "1.4.0", "invoice");
Map<?, ?> dataTypes = (Map<?, ?>) schema.get("$defs");   // address, …
```

Data types themselves are managed through `DataTypesApi`.

## A theme that inherits from other themes

A theme can name the themes it inherits from (`getInheritsFrom()`, contract ADR 0015), in its own catalog
or in those its release depends on, and then holds only what differs. A later theme in the list wins over
an earlier one, and the theme itself over all of them. `getTheme` returns it that way, which is what an
editor writes back. `getResolvedTheme` returns it with everything it inherits, and says which theme each
value came from:

```java
ResolvedThemeDto resolved = epistola.api(ThemesApi::new)
        .getResolvedTheme("acme-corp", "~", "acme-corp", "letters", "1.4.0", "parks");
ThemeChainEntryDto setBy = resolved.getChain().get(resolved.getSources().get("/documentStyles/fontFamily"));   // the theme that set the font
```

Epistola Suite may not support it yet, and a server without it ignores `inheritsFrom`, so first check
that `ping` lists `ServerFeature.THEME_INHERITANCE`.

## Building

```bash
make bundle                        # from the repository root
make build-java                    # or: cd contracts/api/clients/java && ./gradlew build
```

Nothing generated is committed. Two things about this build are worth knowing before changing it:

- **It rewrites part of what the generator produces**: downloads and the NDJSON result list, uploads
  (the generator's need Apache HttpClient), character encoding, and the default `ObjectMapper`. Each
  rewrite fails the build when it no longer matches, so a newer generator cannot undo one unnoticed.
- **Part of its source is `client-jakarta`'s**, compiled here under this package: result collection,
  template-data validation and the problem types. The list is in `build.gradle.kts`. Those classes stay
  free of both clients' HTTP and JSON stacks, and their tests run in both builds.

## Relationship to the other clients

| | Artifact | HTTP | JSON |
| --- | --- | --- | --- |
| Kotlin / Spring Boot 3 (deprecated) | `app.epistola.contract:client-spring3-restclient` | Spring `RestClient` | Jackson 2 |
| Kotlin / Spring Boot 4 | `app.epistola.contract:client-spring4-restclient` | Spring `RestClient` | Jackson 3 |
| Jakarta EE | `app.epistola.contract:client-jakarta` | MicroProfile Rest Client | JSON-B |
| **Java, no framework** | **`app.epistola.contract:client-java`** | **the JDK's `HttpClient`** | **Jackson 2** |
| .NET 8 | `Epistola.Contract.Client` | `HttpClient` | Newtonsoft.Json |
| Python | `epistola-client` | `urllib3` | Pydantic |
| Node.js | `@epistola.app/epistola-client` | the platform's `fetch` | the platform's `JSON` |

All are generated from the same spec and held to the same behaviour by the
[conformance suite](../../conformance/README.md).

Release history: [CHANGELOG.md](../../../../CHANGELOG.md).
