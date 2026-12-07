# Epistola Server Interfaces

Generated Spring Boot 4 server interfaces for the Epistola API, with additional utilities for client identity parsing and consumer identity resolution.

## Installation

```kotlin
// build.gradle.kts
dependencies {
    implementation("app.epistola.contract:server-kotlin-springboot4:2.0.0")
}
```

## Generated Interfaces

The module generates Spring `@RestController` interfaces for all API endpoint groups. Implement these interfaces in your application:

```kotlin
@RestController
class MyGenerationApi(private val mediator: Mediator) : GenerationApi {

    override fun generateDocument(
        tenantKey: String,
        generateDocumentRequest: GenerateDocumentRequest,
    ): ResponseEntity<GenerationJobResponse> {
        val result = mediator.send(GenerateDocument(tenantKey, generateDocumentRequest))
        // A 202 that starts a job carries the job's address in Location.
        val location = URI.create("/api/tenants/$tenantKey/documents/jobs/${result.requestId}")
        return ResponseEntity.accepted().location(location).body(result)
    }

    // ... other methods
}
```

Available interfaces:
- `SystemApi` — ping/pong
- `TenantsApi` — tenant CRUD
- `ConsumersApi` — consumer registration, approval, lifecycle
- `TemplatesApi`, `VariantsApi` — templates, their variants' working copies and mark ready
- `CatalogsApi` — catalogs, their releases and drafts, imports and release registries
- `ThemesApi`, `StencilsApi`, `DataTypesApi`, `FontsApi`, `ImagesApi` — supporting resources
- `EnvironmentsApi` — environments and the releases they deploy
- `GenerationApi` — document generation + result collection
- `AttributesApi`, `CodeListsApi` — variant selection criteria and the code lists they bind
- `QualityProfilesApi` — quality profiles (alpha)
- `SearchApi` — searching a tenant's catalogs and resources by name (alpha)

## Error Responses

Error bodies follow [RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457)
(`Content-Type: application/problem+json`). The contract maps `ProblemDetail` and
`ValidationProblemDetail` onto Spring's native `org.springframework.http.ProblemDetail`, so
no problem DTO is generated — you build and return the framework type directly, and
`ResponseEntityExceptionHandler` serializes it out of the box.

The machine-readable discriminator is the problem **`type`** URI — clients switch on `type`,
not on a separate code. See [docs/error-types.md](../../docs/error-types.md) for the canonical
list of problem `type` slugs. The opt-in `ProblemDetails` helper keeps `type`/`errors`
consistent with the contract:

```kotlin
import app.epistola.api.error.ProblemDetails

ProblemDetails.of(
    status = HttpStatus.NOT_FOUND,
    type = ProblemDetails.typeFor("not-found"),   // https://epistola.app/errors/not-found
    detail = "Theme 'classic' was not found",
)

ProblemDetails.validation(
    status = HttpStatus.BAD_REQUEST,
    type = ProblemDetails.typeFor("validation-error"),
    errors = listOf(ValidationError(field = "name", message = "must not be blank")),
)

ProblemDetails.dataModelValidation(
    status = HttpStatus.UNPROCESSABLE_ENTITY,
    type = ProblemDetails.typeFor("data-model-validation-error"),
    validationErrors = mapOf(
        "standard-invoice" to listOf(DataModelValidationError(path = "/name", message = "required property 'name' not found")),
    ),
)

// 409 release-dependencies-missing: deployCatalogRelease, when a release the deployed release pins cannot be
// had (the tenant does not have it, and it could not be fetched or verified)
ProblemDetails.releaseDependenciesMissing(
    missingDependencies = listOf(
        MissingReleaseDependency(
            registry = "exchange.epistola.app",
            namespace = "epistola",
            catalogKey = "system",
            version = "3.2.0",
            reason = MissingReleaseDependencyReason.UNAVAILABLE,
        ),
    ),
    detail = "letters 1.4.0 renders with releases that cannot be had",
)

// 409 release-dependencies-unreleased: releaseCatalogDraft, when the draft's dependency
// declarations name drafts of other catalogs and the request does not release them along
ProblemDetails.releaseDependenciesUnreleased(
    unreleasedDependencies = listOf(
        UnreleasedCatalogDependency(
            registry = "exchange.epistola.app",
            namespace = "acme-corp",
            catalogKey = "branding",
            releaseId = "r4t8w2nc",
            releaseName = "House style 2027",
        ),
    ),
    detail = "letters uses drafts of other catalogs",
)

// 409 catalog-read-only: every write to a catalog that cannot be changed in this installation
// (CatalogDto.editable is false), with the reason, as CatalogDto.readOnlyReason reports it
ProblemDetails.catalogReadOnly(
    readOnlyReason = CatalogReadOnlyReason.EDITING_DISABLED,
    detail = "this installation only receives and runs releases",
)

// 409 merge-conflicts-unresolved: mergeIntoCatalogDraft (alpha), when conflicts have no resolution;
// 409 merge-refused, 409 merge-preview-outdated and 422 merge-not-applicable are plain problems,
// built with `of`
ProblemDetails.mergeConflictsUnresolved(
    unresolvedConflicts = listOf("template/invoice"),
    detail = "Merging 1.5.0 into Redesign 2027 needs a choice for: template/invoice",
)

// 409 merge-base-missing: mergeIntoCatalogDraft (alpha), when this installation does not have
// the merge base; version and fingerprint name the release to get first
ProblemDetails.mergeBaseMissing(
    version = "1.0.0",
    fingerprint = "v5:9f3a1c2b4d5e6f70819a2b3c4d5e6f70819a2b3c4d5e6f70819a2b3c4d5e6f70",
    detail = "Merging 1.0.1 into Redesign 2027 needs 1.0.0 of letters, which this installation does not have",
)

// 400 catalog-rendering-defaults-too-new: importCatalog and installCatalogRelease, when the
// release's metadata names rendering defaults this installation does not have; refuse before
// writing anything
ProblemDetails.catalogRenderingDefaultsTooNew(
    renderingDefaultsVersion = "9",
    supportedVersion = 6,
    detail = "letters 1.1.0 renders with rendering defaults version 9, which this Epistola does not have (it has up to 6)",
)

// 404 not-found: any missing resource. Say which in `missing` (MissingResource): its kind and the
// context it was looked for in, so a client need not parse `detail`. Written only when given.
ProblemDetails.notFound(
    missing = MissingResource(
        kind = MissingResource.Kind.TEMPLATE,
        catalog = CatalogRefDto(registry = "local", namespace = "demo", catalogKey = "municipality-demo"),
        release = "1.4.0",
        template = "besluit",
    ),
    detail = "Release municipality-demo@1.4.0 does not contain template 'besluit'",
)

// 403 forbidden: any refused authorization. Name what was refused: a permission in a tenant
// (requiredPermission and tenantKey), access to the tenant (tenantKey alone), a platform role
// (requiredPlatformRole), or a policy (reason). Each member is written only when given.
ProblemDetails.forbidden(
    requiredPermission = "TEMPLATE_EDIT",
    tenantKey = "acme-corp",
    detail = "Missing required permission: TEMPLATE_EDIT",
)

// 503 or 502 catalog-source-unavailable: listAvailableCatalogReleases and installCatalogRelease,
// when the catalog's source cannot be used. 503 when it could not be reached or timed
// out (set Retry-After on the response when you can tell), 502 when it answered badly.
ProblemDetails.catalogSourceUnavailable(
    status = HttpStatus.SERVICE_UNAVAILABLE,
    detail = "registry.gemeente-x.nl could not be reached",
)
```

### Reference `@RestControllerAdvice`

The advice that turns exceptions into responses is **application code** — it lives in your
server, not in this library (which ships no auto-registered error handling). Map your domain
exceptions to a problem with a specific `type`. The contract allows registered types only, so
give the problems Spring generates itself (malformed JSON, an unsupported media type, a 405, …,
`about:blank` by default) the generic type of their status, `ProblemDetails.genericSlugFor(status)`:

```kotlin
@RestControllerAdvice
class ApiExceptionHandler : ResponseEntityExceptionHandler() {

    @ExceptionHandler(ThemeNotFoundException::class)
    fun handleThemeNotFound(ex: ThemeNotFoundException): ProblemDetail =
        ProblemDetails.of(
            status = HttpStatus.NOT_FOUND,
            type = ProblemDetails.typeFor("not-found"),
            detail = ex.message,
        )
}
```

> **Serialization note (Jackson 3).** Spring's MVC converter registers
> `ProblemDetailJacksonMixin` so `ProblemDetail` extension members (e.g. `errors`) serialize
> flattened to the top level. If you serialize a `ProblemDetail` yourself with a hand-injected
> `ObjectMapper` (e.g. in a security filter outside MVC), make sure that mapper has the mixin —
> otherwise extensions nest under a `"properties"` object.

## Client Identity Parsing

The `ClientInfo` utility parses client identity from incoming request headers (`User-Agent` and `X-EP-Node-Id`).

```kotlin
@GetMapping("/tenants/{tenantKey}/catalogs")
fun listCatalogs(
    @PathVariable tenantKey: String,
    request: HttpServletRequest,
): ResponseEntity<CatalogListResponse> {
    val client = ClientInfo.from(request)

    log.info("Request from node=${client.nodeId}, contract=${client.contractVersion}")
    log.info("Full stack: ${client.products.joinToString { "${it.name}/${it.version}" }}")

    // Look up a specific product version
    val pluginVersion = client.productVersion("valtimo-epistola-plugin")

    // ...
}

// Or use the extension function
val client = request.clientInfo()
```

### Parsed Fields

```kotlin
data class ClientInfo(
    val products: List<Product>,   // all product/version pairs from User-Agent
    val nodeId: String?,           // X-EP-Node-Id header value
) {
    val contractVersion: String?   // extracted from first "epistola-contract/X.Y.Z" token
    fun productVersion(name: String): String?  // look up specific product version
}
```

### User-Agent Format

The `User-Agent` header follows RFC 9110 product tokens:

```
epistola-contract/x.y.z valtimo-epistola-plugin/1.2.0 gzac/5.0.0
```

The first token is always `epistola-contract/{version}` (set by the client library).

## Consumer Identity Resolution

The `ConsumerResolver` extracts consumer identity from JWT claims. Works for both OAuth and self-signed JWT consumers.

> **Experimental.** Both JWT authentication methods, and the Consumers API they rely on, are
> experimental in the contract (`x-experimental: true`) and may still change. API keys are the
> supported authentication method.

```kotlin
// In a Spring Security filter or controller
val claims: Map<String, Any?> = extractClaimsFromJwt(token)

// Resolve consumer ID (checks client_id → azp → iss in order)
val consumerId = ConsumerResolver.resolveConsumerId(claims)
// → "invoice-service"

// Resolve node ID from header
val nodeId = ConsumerResolver.resolveNodeId(request)
// → "invoice-service-pod-7f8b9c"
```

### Claim Resolution Order

| Priority | Claim | Source |
|---|---|---|
| 1 | `client_id` | OAuth 2.0 Client Credentials |
| 2 | `azp` | Authorized party (Keycloak, OIDC) |
| 3 | `iss` | Issuer (self-signed JWT) |

The first non-blank value is used. Throws `IllegalArgumentException` if none are present.

### Usage in a Security Filter

```kotlin
@Component
class ConsumerAuthFilter : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val token = request.getHeader("Authorization")?.removePrefix("Bearer ") ?: run {
            response.sendError(401)
            return
        }

        val claims = validateAndParseJwt(token)  // your JWT validation logic
        val consumerId = ConsumerResolver.resolveConsumerId(claims)
        val nodeId = ConsumerResolver.resolveNodeId(request)

        // Set on security context for downstream use
        SecurityContext.setConsumer(consumerId, nodeId)

        filterChain.doFilter(request, response)
    }
}
```

## OpenAPI Spec

The bundled OpenAPI spec is included in the JAR at `/openapi/epistola-contract.yaml`. This can be served for API documentation:

```kotlin
@Configuration
class OpenApiConfig {
    @Bean
    fun openApiResource() = ClassPathResource("openapi/epistola-contract.yaml")
}
```
