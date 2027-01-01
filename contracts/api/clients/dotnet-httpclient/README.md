# Epistola .NET Client

.NET client library for the [Epistola](https://github.com/epistola-app/epistola-contract) document
generation API, generated from the OpenAPI contract with
[OpenAPI Generator](https://openapi-generator.tech/) (`csharp` / `HttpClient`) and hand-written glue
for identity, authentication, error handling, result collection, and client-side validation.

It is the .NET counterpart of the Kotlin client and targets **.NET 8** — consumable by any modern
.NET project (ASP.NET Core, worker services, console apps, …).

Release history: [CHANGELOG.md](CHANGELOG.md).

## Installation

```bash
dotnet add package Epistola.Contract.Client
```

The generated API namespaces are `Epistola.Client.Api` (operations) and `Epistola.Client.Model`
(DTOs). The hand-written helpers live under `Epistola.Client.{Identity,Auth,Error,Http,Collect,Validation}`.

## Quick start

```csharp
using Epistola.Client.Api;
using Epistola.Client.Http;
using Epistola.Client.Identity;
using Epistola.Client.Model;

var identity = ClientIdentity.Builder()
    .NodeId("my-pod-123")                       // defaults to hostname
    .Product("my-app", "1.0.0")                 // appended to User-Agent
    .Build();

var http = new EpistolaHttpClientBuilder()
    .BaseUrl("https://epistola.example.com/api")
    .Identity(identity)                         // User-Agent + X-EP-Node-Id
    .ApiKey("epk_...")                          // Authorization: ApiKey <key>
    .InstallProblemDetailHandler()              // typed ProblemDetailException
    .Build();

var templates = new TemplatesApi(http, "https://epistola.example.com/api");
// Catalog content is addressed by registry, namespace, catalog key and release (its version, or its releaseId).
// The registry `~` is the server's default registry; another is named in full ("acme.com").
var template = templates.GetTemplate("my-tenant", "~", "acme-corp", "default", "1.4.0", "monthly-invoice");
```

The builder always installs two corrections the C# generator gives no way to configure on the model:
a handler that rewrites the request `Content-Type` to the versioned Epistola media type
`application/vnd.epistola.v2+json`, and one that **drops top-level properties you never set** from
request bodies instead of sending them as `null`.

The second is not cosmetic. The generated models are plain nullable properties with no way to
distinguish "not set" from "explicitly null", so whatever the serializer does with an unset property
becomes the request's meaning. On the API's `PATCH` operations an omitted or null member keeps its
value, but contracts before 2.0 documented null as "clear" on some of them (`description`,
`contact` and `expiresAt` of a consumer, among others), so against a server built to one of those a
default serializer turned renaming a consumer into renaming it *and* erasing the rest. Nulls inside
caller-supplied free-form data (a generation request's `data`) are left alone; they are yours.

Removing a value never relies on null. An empty string removes an optional text member
(`Description = ""`), an empty array or object replaces a list or a map with nothing, and a member
that has neither has an explicit flag (`ClearExpiresAt = true`, `ClearDefaultTheme = true`,
`ClearCodeListBinding = true`).

## Client identity

Every request must carry `User-Agent` and `X-EP-Node-Id`. `ClientIdentity` builds them; the first
`User-Agent` token is always `epistola-contract/{contractVersion}`:

```
User-Agent: epistola-contract/2.0.0 my-app/1.0.0
X-EP-Node-Id: my-pod-123
```

## Authentication

Static tenant API keys are the supported method. `.ApiKey("epk_...")` sets
`Authorization: ApiKey <key>`. Some Epistola Suite deployments may disable API-key authentication
entirely; with `InstallProblemDetailHandler()`, switch on `ProblemDetailException.TypeSlug ==
KnownProblemSlugs.API_KEY_AUTH_DISABLED` and guide the caller to JWT auth.

`JwtSigner` (**experimental**) mints short-lived self-signed JWTs (RSA-2048+ or EC P-256) with `iss`,
`iat`, `exp`, and a unique `jti` per request; pass it with `.JwtSigner(signer)` instead of
`.ApiKey(...)`. Epistola Suite may not implement self-signed JWT authentication yet, and the flow
may still change. For OAuth 2.0 client-credentials (also experimental on the server side), supply
your own bearer handler via `EpistolaHttpClientBuilder.PrimaryHandler(...)` or add a
`DelegatingHandler` around the chain.

## Newer servers

A minor version of the contract may add response members and enum values ("Compatibility within
2.x" in the API description), so this client keeps working against a later 2.x server: a response
member it does not know is ignored, and an enum value it does not know reads as that enum's
`UnknownDefaultOpenApi` member (`Epistola.Client.Json.TolerantStringEnumConverter`). Keep a
`default` arm when switching on an enum.

What a client ignores it cannot send back. A request built from a response carries only the members
this client knows, and an unknown enum value goes out as `unknown_default_open_api`, which the server refuses with
400. That matters where a write replaces what was read: a template document read with
`GetVariantContent` (or `GetStencilContent`) and written back with `UpdateVariantContent` (or
`UpdateStencilContent`) loses every member a newer catalog wire version added. Edit template
documents with a client at least as new as the server, and change a consumer's permissions by
sending only the resources you change, never the object you read.

## What the server supports

A server may ignore a request member it does not support, so check before relying on one: an
authenticated `ping` lists what the server supports in `details.features` (contract ADR 0014). No
list means the server does not report any, so rely on none. It says what the server supports, not
what your tenant may use.

```csharp
var details = new SystemApi(http, apiBase).Ping(new PingRequest()).Details;
if (details?.Features?.Contains(ServerFeature.InteractiveGeneration) ?? false)
{
    // offer the form
}
```

## Error handling

With `InstallProblemDetailHandler()`, `application/problem+json` error responses raise a typed
`ProblemDetailException`. Switch on the stable `TypeSlug` and compare against `KnownProblemSlugs`
(generated from the contract's `x-problem-types` registry):

```csharp
using Epistola.Client.Error;

try
{
    templates.GetTemplate("my-tenant", "~", "acme-corp", "default", "1.4.0", "unknown");
}
catch (ProblemDetailException e)
{
    switch (e.TypeSlug)
    {
        case KnownProblemSlugs.NOT_FOUND:
            Console.WriteLine($"not found: {e.Detail}");
            break;
        case KnownProblemSlugs.VALIDATION_ERROR:
            foreach (var err in e.Errors) Console.WriteLine($"{err.Field}: {err.Message}");
            break;
        case KnownProblemSlugs.CATALOG_VERSION_BEHIND:   // ReleaseCatalogDraft: name these in AcknowledgedBehind
            Console.WriteLine($"the draft is behind {string.Join(", ", e.Behind)}");
            break;
        case KnownProblemSlugs.CATALOG_DRAFT_IN_USE:     // DeleteCatalogRelease: the draft cannot be discarded yet
            Console.WriteLine($"named by {string.Join(", ", e.Dependents)}; holds {string.Join(", ", e.HeldResources)}");
            break;
        case KnownProblemSlugs.AMBIGUOUS_VARIANT:        // GenerateDocument, PreviewDocument: name one by VariantKey
            Console.WriteLine($"several variants match: {string.Join(", ", e.TiedVariants)}");
            break;
        case KnownProblemSlugs.FORBIDDEN:                // any refused authorization
            Console.WriteLine(e.RequiredPermission != null
                ? $"grant a role with {e.RequiredPermission} in {e.RefusedTenantKey}"
                : e.RefusalReason ?? e.Detail);
            break;
        default:                                 // always keep a default branch: a type this client
            Console.WriteLine($"{e.ProblemStatus} {e.Title}");  // does not know is handled by its status
            break;
    }
}
```

A deployment refused because releases of other catalogs it renders with (the releases it pins)
cannot be had is a `release-dependencies-missing` problem. `MissingDependencies` lists each missing release and why,
with `Reason` kept as the string the server sent (compare against `MissingDependency.Reasons`):

```csharp
try
{
    environments.DeployCatalogRelease("my-tenant", "production", "~", "acme-corp", "letters", "1.4.0",
        includeDependencies: false);
}
catch (ProblemDetailException e) when (e.TypeSlug == KnownProblemSlugs.RELEASE_DEPENDENCIES_MISSING)
{
    foreach (var d in e.MissingDependencies)
        Console.WriteLine($"{d.Registry}/{d.Namespace}/{d.CatalogKey}@{d.Version}: {d.Reason}");
    // "unavailable": the release could not be fetched from its registry or a mirror, or not verified
}
```

Releasing a draft whose dependency declarations name drafts of other catalogs, without
`releaseDependencies`, is a `release-dependencies-unreleased` problem. `UnreleasedDependencies` lists
each such draft:

```csharp
catch (ProblemDetailException e) when (e.TypeSlug == KnownProblemSlugs.RELEASE_DEPENDENCIES_UNRELEASED)
{
    foreach (var d in e.UnreleasedDependencies)
        Console.WriteLine($"{d.Registry}/{d.Namespace}/{d.CatalogKey}: draft {d.ReleaseName} ({d.ReleaseId})");
}
```

Discarding a draft (`DeleteCatalogRelease`) while something outside it relies on it is a
`catalog-draft-in-use` problem. `Dependents` lists the drafts of other catalogs whose dependency
declarations name it, and `HeldResources` the resources only it holds that something outside it
still uses, as `resourceType/resourceKey`:

```csharp
catch (ProblemDetailException e) when (e.IsCatalogDraftInUseProblem)
{
    foreach (var d in e.Dependents)
        Console.WriteLine($"named by {d.Registry}/{d.Namespace}/{d.CatalogKey}: draft {d.ReleaseName} ({d.ReleaseId})");
    foreach (var resource in e.HeldResources)
        Console.WriteLine($"still used elsewhere: {resource}");   // theme/house-style
}
```

Any write to a catalog that cannot be changed in this installation (`CatalogDto.Editable` is false)
is a `catalog-read-only` problem. `ReadOnlyReason` says why, as the string the server sent:
`editing-disabled` (the installation only receives and runs releases) or `supplied-by-epistola`
(the server supplies the catalog):

```csharp
catch (ProblemDetailException e) when (e.TypeSlug == KnownProblemSlugs.CATALOG_READ_ONLY)
{
    Console.WriteLine($"catalog cannot be changed here: {e.ReadOnlyReason}");
}
```

Merging a release into a draft (`MergeIntoCatalogDraft`, alpha) with conflicts that have no
resolution is a `merge-conflicts-unresolved` problem. `UnresolvedConflicts` lists each as
`resourceType/resourceKey`:

```csharp
catch (ProblemDetailException e) when (e.TypeSlug == KnownProblemSlugs.MERGE_CONFLICTS_UNRESOLVED)
{
    foreach (var conflict in e.UnresolvedConflicts)
        Console.WriteLine($"needs ours or theirs: {conflict}");
}
```

A merge that sent the preview's `Token` as `ExpectedToken` is refused with
`merge-preview-outdated` when the draft or the release changed since that preview: preview again.
A merge whose merge base this installation does not have is refused with `merge-base-missing`;
`MissingBaseVersion` and `MissingBaseFingerprint` name the release to install first:

```csharp
catch (ProblemDetailException e) when (e.IsMergeBaseMissingProblem)
{
    Console.WriteLine($"install {e.MissingBaseVersion} ({e.MissingBaseFingerprint}) first");
}
```

Importing an archive or installing a release (`ImportCatalog`, `InstallCatalogRelease`) whose
release renders with rendering defaults this installation does not have is refused with
`catalog-rendering-defaults-too-new` (400; the body's `renderingDefaultsVersion` and
`supportedVersion` say which): upgrade Epistola to receive it.

Publishing a release to a release registry (`PublishReleaseToRegistry`, alpha) is refused with
`release-number-taken` when the registry holds that version with other content, with
`namespace-not-granted` when the registry (the Exchange) does not grant the catalog's namespace,
and a registry the installation does not have is `release-registry-not-found`. Receiving a release
(`ImportCatalog`, `InstallCatalogRelease`, `InstallRegistryRelease`) is refused with
`release-number-taken` too when the tenant has that version, or one the release pins, with another
fingerprint, or its release id names another release or a draft of the catalog: one number and one
id name one release.

Listing or installing the releases a catalog's source offers fails with
`catalog-source-unavailable` when that source cannot be used: 503 when it could not be reached or
timed out (a `Retry-After` header may say when to try again), 502 when it answered badly. Nothing
is installed:

```csharp
try
{
    catalogs.InstallCatalogRelease("my-tenant", "~", "acme-corp", "letters", "1.5.0");
}
catch (ProblemDetailException e) when (e.TypeSlug == KnownProblemSlugs.CATALOG_SOURCE_UNAVAILABLE)
{
    Console.WriteLine($"catalog source unavailable ({e.ProblemStatus}): {e.Detail}");
}
```

`ProblemDetailException` extends the generated `ApiException`, so existing `catch (ApiException)`
sites keep working. Non-problem errors fall through to the generated `ApiException`.

`Help` is the problem type's page with this request's context in its query, such as
`https://epistola.app/errors/not-found?operation=getTemplate`, or `null` when the server sent none.
Switch on the type, not on this; open it, or log it, for hints on what to do.

Each field error's `Code` says why the field failed (`min-length`, `stencil-recursion`,
`catalog-resources-not-ready`, ...), or is `null` when the server sent none. Compare it against
`KnownValidationCodes`, generated from the contract's registry, and keep a `default` branch: new
codes may come in a minor version.

## Document generation & result collection

Poll finished generation results with `ResultCollector` — NDJSON streaming (constant memory),
compression (gzip built-in; lz4/zstd auto-detected when `K4os.Compression.LZ4` / `ZstdSharp` are
present), adaptive polling, and partition-aware routing helpers:

```csharp
using Epistola.Client.Collect;

var collector = ResultCollector.Builder()
    .HttpClient(http)
    .TenantKey("acme-corp")
    .Handler(result =>
    {
        switch (result.Status)
        {
            // Registry, Namespace and CatalogKey name the catalog rendered; Version is null for a draft.
            case "completed": Download(result.DocumentId, result.CorrelationId); break;
            case "failed":    LogFailure(result.CorrelationId, result.Error);    break;
            // Only for a job created with `interactive` (alpha): the form was cancelled or expired.
            case "cancelled": LogCancelled(result.CorrelationId, result.CancelReason); break;
            // A later 2.x may add a status. The result is acknowledged once the handler returns,
            // so log what nobody handles, at least.
            default: logger.LogWarning("Result {RequestId} has status {Status}", result.RequestId, result.Status); break;
        }
    })
    .Build();

collector.Start();          // blocks, running the adaptive poll loop; Stop() to end
```

A request can carry a `context` of your own (2.2): references the result gives back unchanged as
`result.Context`, on every status, so the handler can act without looking anything up. Use it for
references (ids, keys, codes), not personal data. At most 25 string members, 3072 bytes in all;
a server before 2.2 ignores it and returns none.

```csharp
generation.GenerateDocument("acme-corp", new GenerateDocumentRequest(
    @namespace: "acme-corp", catalogKey: "letters", templateKey: "decision",
    data: JObject.Parse("""{"caseNumber": "Z-2026-0412"}"""),
    context: new Dictionary<string, string> { ["caseId"] = "Z-2026-0412", ["notifyReference"] = "6f1c2a90" }));
// later, in the handler: result.Context?["caseId"]
```

`CollectOnce()` / `CollectOnceAsync()` perform a single poll for custom scheduling; `Kick()` shortens
the backoff when a result is expected soon. Partition helpers: `PartitionFor`, `IsMyPartition`,
`RoutingKeyToMe`.

### Waiting for results (alpha)

With `waitSeconds` (contract ADR 0017) the server holds a poll that finds nothing until there is a result, so
results arrive as soon as they are ready and an idle collector sends a few requests per minute:

```csharp
var collector = ResultCollector.Builder()
    .HttpClient(http)
    .TenantKey("acme-corp")
    .Handler(Process)
    .WaitSeconds(20)
    .Build();
```

- It is off by default, and 25 at most. `HttpClient.Timeout` must be longer; its default of 100 seconds is.
- A server that does not support it answers at once, and the collector then backs off as it does without it.
  An authenticated `ping` lists `collect-wait` when the server does.
- `Stop()` tells the server that this node leaves, so the other nodes get its partitions at once. Let
  `Start()` return before the process exits.
- **Give every running process a node id of its own.** Two with the same one end each other's waits and are
  given the same results.

### Waiting for one document

With `waitSeconds` (alpha, contract ADR 0017) the server answers when the job has ended, or after that
many seconds, 25 at most. It may answer sooner, and a server that does not know the parameter answers at
once, so pause before asking again. `HttpClient.Timeout` must be longer than the wait; its default of 100 seconds is.

```csharp
var deadline = DateTimeOffset.UtcNow.AddSeconds(120);
var status = generation.GetGenerationJobStatus("acme-corp", job.RequestId, waitSeconds: 20);
while ((status.Status == GenerationJobStatus.Pending || status.Status == GenerationJobStatus.InProgress)
    && DateTimeOffset.UtcNow < deadline)
{
    Thread.Sleep(500);
    status = generation.GetGenerationJobStatus("acme-corp", job.RequestId, waitSeconds: 20);
}
```

A job that waits for a form (`awaiting-input`) can take days: do not hold a request for it.
For many documents, collect the results instead.

### Interactive generation

**Alpha** (`x-experimental`, contract ADR 0011). A caller that has only part of a template's data can
have a person complete it in a form Epistola serves, by sending `Interactive` with the request.
Epistola Suite may not implement it yet; a server that does not ignores it, and its response then
carries no `Interactive`:

```csharp
var generation = new GenerationApi(http, "https://epistola.example.com/api");

var job = generation.GenerateDocument("acme-corp", new GenerateDocumentRequest(
    @namespace: "acme-corp",
    catalogKey: "letters",
    templateKey: "objection-decision",
    data: JObject.Parse("""{"caseNumber": "Z-2026-0412"}"""),
    interactive: new InteractiveGenerationRequest(
        trigger: InteractiveGenerationTrigger.Incomplete,   // or Always, to review pre-filled data
        returnUrl: "https://cases.example.org/cases/Z-2026-0412",
        title: "Objection decision, case Z-2026-0412",
        links: new List<InteractiveGenerationLink> { new(label: "Open case", url: "https://cases.example.org/cases/Z-2026-0412") })));

if (job.Interactive == null)
{
    // The server did not honour `interactive`: an ordinary job, no form.
}
else if (job.Interactive.Url != null)
{
    // The job is AwaitingInput: send the person's browser to the form. The link is a bearer
    // capability over this one job; hand it only to the person you authenticated.
    Redirect(job.Interactive.Url);
}

// A link is short-lived (Interactive.UrlExpiresAt): never store it. When the person comes back,
// fetch a fresh one; the job hands one out for as long as it waits.
var status = generation.GetGenerationJobStatus("acme-corp", job.RequestId);
if (status.Status == GenerationJobStatus.AwaitingInput) Redirect(status.Interactive.Url);
```

Once the form is submitted, items carry the complete `Data` the document renders from, the person's
input included, and `EditedFields`, the JSON Pointers where it differs from what you sent; a collect
result carries the same (`result.Data`, `result.EditedFields`), on a failed render too. A cancelled
job says why in `CancelReason` (`Caller`, `User` or `Expired`). `Data` is typed as the request's
`Data` is, so rendering again, with or without a form, sends an item's data back as it is:

```csharp
var item = generation.ListGenerationJobItems("acme-corp", job.RequestId).Items[0];
Store(item.Data, item.EditedFields);

generation.GenerateDocument("acme-corp", new GenerateDocumentRequest(
    @namespace: "acme-corp",
    catalogKey: "letters",
    templateKey: "objection-decision",
    variantKey: item.VariantKey,
    data: item.Data));
```

Free-form JSON is read and written as it arrived: a date-like string in `Data` stays the string it
was, so an item's data goes back unchanged. Numbers are read as `double`, so a number beyond a
double's precision comes back rounded.

### Marking a preview

**Alpha** (`x-experimental`).
`dataHandling` says what a preview does with data (contract ADR 0013). By default, missing or
invalid data is refused with `template-data-invalid`. `missing: mark` renders although required data
is missing, and `invalid: mark` although supplied data is wrong, each marking the places in the PDF
that need it. `used: mark` highlights where data is used, telling a value that is shown from one that
only decides what is shown. Epistola Suite may not implement it yet, and a server that
does not support it ignores it, so check that `ping` lists the feature `preview-data-handling` first
("What the server supports"):

```csharp
var preview = generation.PreviewDocument("acme-corp", new PreviewDocumentRequest(
    @namespace: "acme-corp",
    catalogKey: "letters",
    templateKey: "invoice",
    data: JObject.Parse("""{"customerName": "Acme B.V."}"""),   // incomplete on purpose
    dataHandling: new PreviewDataHandling(
        missing: PreviewFaultHandling.Mark,      // or Refuse, the default
        invalid: PreviewFaultHandling.Mark,
        used: PreviewUsageHandling.Mark)));

preview.Content.CopyTo(output);
```

## Releases

A catalog consists of releases, each a `draft` or `released`. A catalog has any number of drafts,
each named, on a fixed base (the release it started from), and each released on its own. A draft
has no version until it is released and is addressed by its `ReleaseId`; releasing it keeps its id
and its name, and it is then addressed by that id or by its version. Every catalog-content
operation (templates, variants, stencils, themes, images, dependencies, …) takes the release after
the catalog key; template data validation (`ValidateTemplateData`) does not. The releases
themselves are managed through `CatalogsApi`:

```csharp
var catalogs = new CatalogsApi(http, "https://epistola.example.com/api");

// Start a draft, named, as a copy of a release (`from`, which becomes its base), of another draft
// (`from` its `ReleaseId`), or, without `from`, of the highest release. A fix to an older line is a draft
// from a release of that line.
var draft = catalogs.CreateCatalogRelease("my-tenant", "~", "acme-corp", "default",
    new CreateCatalogReleaseRequest(name: "Fixes 1.4", from: "1.4.0"));
var id = draft.ReleaseId;

// The version releasing it would give it, from its changes against its base: `Needed`, or the next
// free version of the same kind when another release already has it (`Suggested`).
var preview = catalogs.PreviewCatalogDraftRelease("my-tenant", "~", "acme-corp", "default", id);
Console.WriteLine($"{preview.Suggested} (needs {preview.Needed}): {string.Join("; ", preview.Reasons)}");

// A draft is an independent copy: releases it does not contain are listed in `Behind`, and
// releasing it must acknowledge each of them. Leave `version` out to release it as suggested.
// `releaseDependencies` releases the drafts of other catalogs its dependency declarations name
// along with it, in one transaction.
var current = catalogs.GetCatalogRelease("my-tenant", "~", "acme-corp", "default", id);
var released = catalogs.ReleaseCatalogDraft("my-tenant", "~", "acme-corp", "default", id,
    new ReleaseCatalogDraftRequest(
        notes: "Spring update",
        acknowledgedBehind: current.Behind.Select(b => b.Version).ToList(),
        releaseDependencies: true));

// Releasing never changes other drafts; the answer names those now behind it, and the releases
// made along with it.
foreach (var behind in released.DraftsBehind)
    Console.WriteLine($"{behind.ReleaseName} ({behind.ReleaseId}) does not contain {released.Release.Version}");
foreach (var dependency in released.ReleasedDependencies)
    Console.WriteLine($"also released {dependency.CatalogKey} {dependency.Version}");
```

A draft's `Version` is null, and a preview's `ChangeKind` is null when the draft has no base to
compare with.

Generated members take the plain PascalCase of their JSON name: `version` is `Version`, `base` is
`Base`, `namespace` is `Namespace`. Parameters take the camelCase name; `base` and `namespace` are
C# keywords, so those parameters are `@base` and `@namespace`, which matters only when you pass them
by name:

```csharp
var requirement = new CatalogDependencyRequirement(@namespace: "epistola", catalogKey: "system", version: "1.3.0");
templates.ListTemplates(tenantKey: "my-tenant", registry: "~", @namespace: "acme-corp", catalogKey: "default", release: "1.4.0");
```

## Response headers and conditional updates

Each operation also has a `…WithHttpInfo` variant whose `ApiResponse<T>.Headers` carries the
response headers: the `Location` of what a create made (and of the job `GenerateDocument` and
`GenerateDocumentBatch` accepted), and the `ETag` of a resource. Pass that `ETag` back unchanged as
`ifMatch` on its update; when someone changed the resource in between, the update is refused with a
412 `resource-modified` problem:

```csharp
var read = catalogs.GetCatalogReleaseWithHttpInfo("my-tenant", "~", "acme-corp", "default", id);
var etag = read.Headers["ETag"][0];
catalogs.UpdateCatalogRelease("my-tenant", "~", "acme-corp", "default", id,
    new UpdateCatalogReleaseRequest(name: "Fixes 1.4 (spring)"), ifMatch: etag);
```

## Uploading files

Multipart operations such as `UploadImage` and `ImportCatalog` take a `FileParameter`. Give it the
filename and content type:

```csharp
using Epistola.Client.Client;

using var content = File.OpenRead("logo.png");
var image = new ImagesApi(http, "https://epistola.example.com/api").UploadImage(
    "acme-corp", "~", "acme-corp", "main", "next", new FileParameter("logo.png", "image/png", content), name: "Logo");
```

A `FileParameter` built from a bare stream is sent as `no_name_provided`, with type
`application/octet-stream`. The server then names the image after that placeholder, and rejects it
as not an image unless you also pass `mediaType`.

## Template data validation

Template data is checked by **Epistola**, through `validateTemplateData`. Nothing is compiled
locally, so the package references no JSON Schema library, and the verdict cannot disagree with what
generation will do — the server validates the same data when a job is submitted, and it also knows
which optional fields the release being rendered actually reads.

```csharp
using Epistola.Client.Validation.Schema;

var validator = new TemplateSchemaValidator(new TemplatesApi(http));
// A catalog is addressed by registry, namespace and key. The registry is `~` for the server's
// default registry (ITemplateDataValidator.DefaultRegistry), or named in full ("acme.com").
validator.Validate("my-tenant", "~", "acme-corp", "default", "invoice", data);   // throws TemplateDataValidationException

// Or around generation, which turns the server's `template-data-invalid` problem into the same exception:
var validating = new ValidatingGenerationApi(new GenerationApi(http), new TemplatesApi(http));
validating.GenerateDocument("my-tenant", request);
```

Each error carries a **JSON Pointer** into the data (`/customer/email`), the JSON Schema `Keyword`
that failed, and a human-readable `Message` — so a form can mark the field that is wrong.

### Validating in-process instead

To avoid a request per check — pre-flighting a large batch, say — implement
`ITemplateDataValidator` over the library of your choice and pass it instead of the API:

```csharp
// A template is read from a release of its catalog, so a local validator is told which one.
var validator = new TemplateSchemaValidator(new MyNJsonSchemaValidator(templatesApi, "1.4.0"));
```

An implementation that answers in-process leaves `PreflightsGeneration` at its default `true`, so
`ValidatingGenerationApi` checks before submitting and reports every item of a batch at once, each
path prefixed `items[<index>]`.

Two things an implementation owes its callers, both described on `ITemplateDataValidator`: an empty
list means the data is acceptable, and `Path` is a JSON Pointer while `Keyword` is a JSON Schema
keyword. Neither is what a library hands you — NJsonSchema reports `#/customer.name` and a `Kind`
enum like `StringExpected`, and it raises nested failures against the container rather than the
field. A worked adapter that deals with all three is in
`test/Epistola.Client.Tests/Validation/Schema/Local/`; copy it.

Be aware that a local verdict is its own: draft coverage, `format` handling and error vocabulary are
the library's choices, so it can accept data Epistola will refuse, or refuse data Epistola would
render.

The generated request/response models also carry fail-fast constraint checks via `Validate()`
extension methods (from `Epistola.Client.Validation`):

```csharp
using Epistola.Client.Validation;

var request = new CreateTenantRequest(key: "acme-corp", name: "Acme").Validate();
```

## A template's data contract as one JSON Schema

`getTemplate` returns a template's data contract (`dataModel`) as stored, with its references to
data types (`epistola:dataType/address`) left in, which is what an editor writes back.
`getTemplateDataContract` returns it as one self-contained JSON Schema 2020-12 document instead,
every data type it reaches copied into `$defs`, for a validator or a code generator. It is the one
JSON response that answers `application/schema+json` rather than the vendor media type; the client
asks for it and parses it like any other JSON body, into a `JObject`.

```csharp
var schema = (JObject)new TemplatesApi(http, apiBase)
    .GetTemplateDataContract("acme-corp", "~", "acme-corp", "letters", "1.4.0", "invoice");
var dataTypes = (JObject?)schema["$defs"];   // address, …
```

Data types themselves are managed through `DataTypesApi` (`ListDataTypes`, `GetDataType`,
`CreateDataType`, `UpdateDataType`, `DeleteDataType`, `MarkDataTypeReady`, `ListDataTypeUsage`).

## A theme that inherits from other themes

A theme can name the themes it inherits from (`inheritsFrom`, contract ADR 0015), in its own catalog or in
those its release depends on, and then holds only what differs. A later theme in the list wins over an
earlier one, and the theme itself over all of them. `GetTheme` returns it that way, which is what an
editor writes back; `GetResolvedTheme` returns it with everything it inherits, and which theme each value came
from. Epistola Suite may not implement it yet, and a server that does not support it ignores `inheritsFrom`,
so check that `ping` lists the feature `theme-inheritance` first ("What the server supports"):

```csharp
var resolved = new ThemesApi(http, apiBase)
    .GetResolvedTheme("acme-corp", "~", "acme-corp", "letters", "1.4.0", "parks");
var setBy = resolved.Chain[resolved.Sources["/documentStyles/fontFamily"]];   // the theme that set the font
```

## Building from source

This module is generated from the bundled OpenAPI spec. From the repository root:

```bash
make bundle          # produce openapi.yaml
make build-dotnet    # generate.sh (client + derived sources) then dotnet build
```

`generate.sh` runs the OpenAPI Generator and a small derived-source generator
(`KnownProblemSlugs`, `Validate()` methods, and the contract version) — the .NET analogue of the
Kotlin build's generation tasks. Generated sources are not committed.
