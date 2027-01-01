# Epistola Python Client

Python client library for the [Epistola](https://github.com/epistola-app/epistola-contract)
document generation API, generated from the Epistola OpenAPI contract with
[OpenAPI Generator](https://openapi-generator.tech) (`python` / urllib3, pydantic v2 models).

It adds, on top of the stock generated client:

- **Client identity** headers (`User-Agent` + `X-EP-Node-Id`) required on every request.
- **RFC 9457 problem-detail** error handling — typed `ProblemDetailException` with a
  `type_slug` discriminator and generated `KnownProblemSlugs` constants.
- **Static API-key** authentication via `Authorization: ApiKey <key>`, the supported method.
- **Self-signed JWT** authentication (`JwtSigner`, **experimental**), minting a fresh short-lived
  token per request.
- **NDJSON result collection** (`ResultCollector`) with adaptive polling, compression, and
  partition-aware routing helpers.
- **Template data validation** (`TemplateSchemaValidator`), asking the server, with a pluggable
  `TemplateDataValidator` for consumers who want the check in-process.

The package version tracks the Epistola contract version (`info.version`) and releases in
lockstep with the Kotlin and .NET clients.

## Install

```bash
pip install epistola-client
```

Prerelease snapshots (published on every push to `main`) are available from TestPyPI:

```bash
pip install -i https://test.pypi.org/simple/ \
  --extra-index-url https://pypi.org/simple/ epistola-client
```

## Quick start

```python
from epistola_client import (
    EpistolaClientBuilder, ClientIdentity, TemplatesApi,
)

identity = ClientIdentity.builder().node_id("my-pod-123").build()

http = (
    EpistolaClientBuilder()
    .base_url("https://epistola.example.com/api")
    .identity(identity)
    .api_key("epk_...")
    .install_problem_detail_handler()
    .build()
)

templates = TemplatesApi(http)
# tenant, catalog registry ("~" = the server's default), namespace, key, release, template
template = templates.get_template("acme", "~", "acme", "invoices", "1.4.0", "invoice")
```

Everything in a catalog is addressed through one of its releases, by its `release_id` or, once
released, by its exact version: a release keeps its id and its name when it is released. A catalog
can have any number of drafts, and a draft gets its version when it is released. `CatalogsApi`
lists and reads those releases (`list_catalog_releases`, `get_catalog_release`), starts drafts
(`create_catalog_release`, from a release or another draft), updates (`update_catalog_release`) and
discards (`delete_catalog_release`) them, and previews and releases any of them
(`preview_catalog_draft_release`, `release_catalog_draft`).

`.api_key(...)` sends `Authorization: ApiKey <key>`. Some Epistola Suite deployments may disable
API-key authentication entirely; with `.install_problem_detail_handler()`, switch on
`e.type_slug == KnownProblemSlugs.API_KEY_AUTH_DISABLED` and guide the caller to JWT auth.

Self-signed JWT authentication is **experimental**: Epistola Suite may not implement it yet, and the
flow may still change. To try it, pass `.jwt_signer(signer)` instead of `.api_key(...)`:

```python
from epistola_client import JwtSigner

signer = (
    JwtSigner.builder()
    .consumer_id("invoice-service")
    .private_key(JwtSigner.load_private_key("private.pem"))
    .build()
)
```

## Newer servers

A minor version of the contract may add response members and enum values ("Compatibility within
2.x" in the API description), so this client keeps working against a later 2.x server: a response
member it does not know is ignored, and an enum value it does not know is kept as received. A named
enum gives an unknown member that equals the received string and no known member:

```python
job = api.get_generation_job_status(tenant_key, request_id)
if job.status == GenerationJobStatus.COMPLETED:
    collect(job)
elif job.status in (GenerationJobStatus.FAILED, GenerationJobStatus.CANCELLED):
    report(job)
elif job.status == GenerationJobStatus.AWAITING_MINUS_INPUT:
    remind(job)  # waiting for its form (alpha): fetch a fresh link when the person comes back
else:
    retry_later(job)  # pending, in-progress, and any status added later, e.g. job.status.value
```

What a client ignores it cannot send back. A request built from a response carries only the members
this client knows. That matters where a write replaces what was read: a template document read with
`get_variant_content` and written back with `update_variant_content` loses every member a newer catalog wire version added.
Edit template documents with a client at least as new as the server, and change a consumer's
permissions by sending only the resources you change, never the object you read.

## What the server supports

A server may ignore a request member it does not support, so check before relying on one: an
authenticated `ping` lists what the server supports in `details.features` (contract ADR 0014). No
list means the server does not report any, so rely on none. It says what the server supports, not
what your tenant may use.

```python
details = SystemApi(http).ping(PingRequest()).details
if details and ServerFeature.INTERACTIVE_MINUS_GENERATION in (details.features or []):
    ...  # offer the form
```

## Error handling

Install the opt-in problem-detail handler on the client
(`.install_problem_detail_handler()`), then switch on `type_slug` against
`KnownProblemSlugs`. The slug list is **open** — the API can introduce new problem types
without a client release — so always keep a fallback branch and fall back to the HTTP
status for unrecognized types.

```python
from epistola_client import (
    TenantsApi, ProblemDetailException, KnownProblemSlugs,
)

try:
    tenants_api.get_tenant("acme")
except ProblemDetailException as e:
    match e.type_slug:
        case KnownProblemSlugs.NOT_FOUND:
            log.warning("tenant not found: %s", e.detail)
        case KnownProblemSlugs.VALIDATION_ERROR:
            for err in e.errors:               # field-level ValidationProblemDetail
                log.warning("%s: %s", err.var_field, err.message)
        case KnownProblemSlugs.DATA_MODEL_VALIDATION_ERROR:
            for example, failures in e.validation_errors.items():  # 422 data-model failures
                for f in failures:
                    log.warning("%s %s: %s", example, f.path, f.message)
        case KnownProblemSlugs.RELEASE_DEPENDENCIES_MISSING:
            for d in e.missing_dependencies:   # 409 from deploy_catalog_release
                log.warning("%s/%s/%s@%s: %s", d.registry, d.namespace,
                            d.catalog_key, d.version, d.reason)
        case KnownProblemSlugs.RELEASE_DEPENDENCIES_UNRELEASED:
            for d in e.unreleased_dependencies:  # 409 from release_catalog_draft
                log.warning("%s/%s/%s uses draft %s (%s)", d.registry, d.namespace,
                            d.catalog_key, d.release_name, d.release_id)
        case KnownProblemSlugs.CATALOG_READ_ONLY:
            # any write to a catalog that cannot be changed here
            log.warning("catalog cannot be changed here: %s", e.read_only_reason)
        case KnownProblemSlugs.MERGE_CONFLICTS_UNRESOLVED:
            for conflict in e.unresolved_conflicts:  # merge_into_catalog_draft (alpha)
                log.warning("needs ours or theirs: %s", conflict)
        case KnownProblemSlugs.MERGE_PREVIEW_OUTDATED:
            # expected_token named a preview, and the draft or the release changed since
            log.warning("preview the merge again")
        case KnownProblemSlugs.MERGE_BASE_MISSING:
            # the merge base is not installed here: install that release first
            log.warning("install %s (%s) first", e.missing_base_version, e.missing_base_fingerprint)
        case KnownProblemSlugs.CATALOG_VERSION_BEHIND:
            # release_catalog_draft: name these in acknowledged_behind to release anyway
            log.warning("the draft is behind %s", ", ".join(e.behind))
        case KnownProblemSlugs.CATALOG_DRAFT_IN_USE:
            # delete_catalog_release: drafts of other catalogs name the draft, or it alone holds
            # resources something outside it uses (resourceType/resourceKey); change those first
            log.warning("named by %s; holds %s", [f"{d.catalog_key}: {d.release_name}" for d in e.dependents], e.held_resources)
        case KnownProblemSlugs.AMBIGUOUS_VARIANT:
            # generate_document, preview_document: name one by variant_key
            log.warning("several variants match: %s", ", ".join(e.tied_variants))
        case KnownProblemSlugs.FORBIDDEN:
            # any refused authorization: a permission in a tenant, access to a tenant, a platform
            # role, or a policy (refusal_reason), each read from this problem only
            log.warning("refused: missing %s in %s", e.required_permission, e.refused_tenant_key)
        case KnownProblemSlugs.CATALOG_RENDERING_DEFAULTS_TOO_NEW:
            # import_catalog / install_catalog_release: the release renders with rendering
            # defaults this installation does not have (renderingDefaultsVersion, supportedVersion)
            log.warning("upgrade Epistola to receive this release")
        case KnownProblemSlugs.RELEASE_NUMBER_TAKEN:
            # publish_release_to_registry (alpha): the registry has this version with other content;
            # import_catalog, install_catalog_release, install_registry_release: the tenant has this
            # version with another fingerprint, or this release id as another release
            log.warning("release the changes under a new version")
        case KnownProblemSlugs.CATALOG_SOURCE_UNAVAILABLE:
            # install_catalog_release / list_available_catalog_releases: 503 when the catalog's
            # source could not be reached (Retry-After may say when), 502 when it answered badly
            log.warning("catalog source unavailable (%s): %s", e.problem_status, e.detail)
        case _:
            raise                              # a type this client does not know: handle it by e.problem_status
```

Each field error's `code` says why the field failed (`min-length`, `stencil-recursion`,
`catalog-resources-not-ready`, ...), or is `None` when the server sent none. Compare it against
`KnownValidationCodes`, generated from the contract's registry, and keep a fallback branch: new
codes may come in a minor version.

`ProblemDetailException` extends the generated `ApiException`, so existing
`except ApiException` sites keep working. It exposes `type`, `type_slug`, `title`,
`problem_status`, `detail`, `help` (the type's page with this request's context, such as
`?operation=getTemplate`, or `None`: switch on the type, not on this, and open it for hints),
`errors`, `validation_errors`, `missing_fields`, `invalid_fields`,
`missing_dependencies`, `unreleased_dependencies`, `read_only_reason`, `unresolved_conflicts`,
`missing_base_version`, `missing_base_fingerprint`, `behind`, `environments`, `pinned_by`,
`dependents`, `held_resources`, `tied_variants`, `required_permission`, `refused_tenant_key`,
`required_platform_role`, `refusal_reason`, `is_validation_problem`,
`is_data_model_validation_problem`, `is_template_data_problem`,
`is_release_dependencies_missing_problem`, `is_release_dependencies_unreleased_problem`,
`is_catalog_read_only_problem`, `is_merge_conflicts_unresolved_problem`,
`is_merge_base_missing_problem`, `is_catalog_version_behind_problem`, `is_release_in_use_problem`,
`is_catalog_draft_in_use_problem`, `is_ambiguous_variant_problem` and `is_forbidden_problem`. Each
`pinned_by` entry is a `CatalogReleaseRef(registry, namespace, catalog_key, version, release_id)`. Each
`missing_dependencies` entry is a `MissingDependency` whose `reason` is the wire string, so a
reason a later contract adds is reported rather than lost. Each `unreleased_dependencies` entry is
an `UnreleasedDependency(registry, namespace, catalog_key, release_id, release_name)`: a draft of
another catalog to release first, or along with the release (`releaseDependencies`). Each
`dependents` entry is a `CatalogDraftRef(registry, namespace, catalog_key, release_id,
release_name)`: a draft of another catalog whose dependency declarations name the draft
`delete_catalog_release` would discard; each `held_resources` entry is a
`resourceType/resourceKey` only that draft holds while something outside it uses it.

## Waiting for one document

With `waitSeconds` (alpha, contract ADR 0017) the server answers when the job has ended, or after that
many seconds, 25 at most. It may answer sooner, and a server that does not know the parameter answers at
once, so pause before asking again. A `_request_timeout` must be longer than the wait; by default there is none.

```python
deadline = time.monotonic() + 120
status = generation.get_generation_job_status("acme", job.request_id, wait_seconds=20)
while (
    status.status in (GenerationJobStatus.PENDING, GenerationJobStatus.IN_MINUS_PROGRESS)
    and time.monotonic() < deadline
):
    time.sleep(0.5)
    status = generation.get_generation_job_status("acme", job.request_id, wait_seconds=20)
```

A job that waits for a form (`awaiting-input`) can take days: do not hold a request for it.
For many documents, collect the results instead.

## Interactive generation (alpha)

A caller with only part of a template's data can ask a person to complete it in a form before the
document renders (contract ADR 0011). Epistola Suite may not implement it yet: a server that does
not answers with no `interactive`, which is how you tell.

```python
from epistola_client import (
    GenerateDocumentRequest, GenerationApi, GenerationJobStatus,
    InteractiveGenerationLink, InteractiveGenerationRequest,
)

generation = GenerationApi(http)
job = generation.generate_document("acme", GenerateDocumentRequest(
    namespace="acme", catalogKey="letters", templateKey="objection-decision",
    data={"caseNumber": "Z-2026-0412"},
    interactive=InteractiveGenerationRequest(
        trigger="incomplete",  # or "always"
        returnUrl="https://cases.example.org/cases/Z-2026-0412",
        title="Objection decision, case Z-2026-0412",
        links=[InteractiveGenerationLink(label="Open case", url="https://cases.example.org/cases/Z-2026-0412")],
    ),
))
if job.interactive is None:
    ...  # the server ignored interactive: an ordinary job
elif job.status == GenerationJobStatus.AWAITING_MINUS_INPUT:
    redirect(job.interactive.url)  # now: the link is short-lived (job.interactive.url_expires_at)

# Never store the link: when the person comes back, fetch a fresh one while the job waits.
url = generation.get_generation_job_status("acme", job.request_id).interactive.url

# What the person entered comes with each item (and each collected result, below), a failed
# render included; data and edited_fields are None until the form is submitted.
item = generation.list_generation_job_items("acme", job.request_id).items[0]
store(item.data, changed=item.edited_fields)  # JSON Pointers into data, e.g. "/motivation"

# Rendering again, to correct something or for a newer release, sends the item's data back as is.
generation.generate_document("acme", GenerateDocumentRequest(
    namespace="acme", catalogKey="letters", templateKey="objection-decision",
    variantKey=item.variant_key, data=item.data,
))
```

A form cancelled or left to expire ends the job `cancelled`, with `cancel_reason` `user`,
`expired` or `caller`.

## Marking a preview (alpha)

`dataHandling` says what a preview does with data (contract ADR 0013). By default, missing or
invalid data is refused with `template-data-invalid`. `missing: mark` renders although required data
is missing, and `invalid: mark` although supplied data is wrong, each marking the places in the PDF
that need it. `used: mark` highlights where data is used, telling a value that is shown from one that
only decides what is shown. Epistola Suite may not implement it yet, and a server that
does not support it ignores it, so check that `ping` lists the feature `preview-data-handling` first
("What the server supports"):

```python
from epistola_client import (
    GenerationApi, PreviewDataHandling, PreviewDocumentRequest, PreviewFaultHandling,
    PreviewUsageHandling,
)

pdf = GenerationApi(http).preview_document(
    "acme-corp",
    PreviewDocumentRequest(
        namespace="acme-corp",
        catalog_key="letters",
        template_key="invoice",
        data={"customerName": "Acme B.V."},  # incomplete on purpose
        data_handling=PreviewDataHandling(
            missing=PreviewFaultHandling.MARK,  # or REFUSE, the default
            invalid=PreviewFaultHandling.MARK,
            used=PreviewUsageHandling.MARK,
        ),
    ),
)
```

## Your context, back with the result

A request can carry a `context` of your own (2.2): references the result gives back unchanged as
`result.context`, on every status, so the handler can act without looking anything up. Use it for
references (ids, keys, codes), not personal data. At most 25 string members, 3072 bytes in all;
a server before 2.2 ignores it and returns none.

```python
generation.generate_document("acme", GenerateDocumentRequest(
    namespace="acme", catalogKey="letters", templateKey="decision",
    data={"caseNumber": "Z-2026-0412"},
    context={"caseId": "Z-2026-0412", "notifyReference": "6f1c2a90"},
))
# later, in the result handler: result.context["caseId"]
```

## Result collection

```python
from epistola_client import ResultCollector

collector = (
    ResultCollector.builder()
    .api_client(http)
    .tenant_key("acme")
    .handler(lambda result: print(
        result.request_id,
        # "completed" or "failed", as sent; "cancelled" for an interactive job whose form was
        # cancelled or expired, with result.cancel_reason saying which.
        result.status,
        # The catalog it was generated from; version is None when rendered from a draft.
        f"{result.registry}/{result.namespace}/{result.catalog_key}@{result.version}",
        # For an interactive job, what the person entered; None otherwise.
        result.data, result.edited_fields,
    ))
    .build()
)
collector.start()   # blocks; adaptive polling until collector.stop()
```

A result's `data` has the type `GenerateDocumentRequest.data` takes, so it goes back into a request
unchanged, as an item's does.

### Waiting for results (alpha)

With `wait_seconds` (contract ADR 0017) the server holds a poll that finds nothing until there is a result, so
results arrive as soon as they are ready and an idle collector sends a few requests per minute:

```python
collector = (
    ResultCollector.builder()
    .api_client(http)
    .tenant_key("acme")
    .handler(process)
    .wait_seconds(20)
    .build()
)
```

- It is off by default, and 25 at most. A timeout set on the client must be longer; by default there is none.
- A server that does not support it answers at once, and the collector then backs off as it does without it.
  An authenticated `ping` lists `collect-wait` when the server does.
- `stop()` tells the server that this node leaves, so the other nodes get its partitions at once. Let
  `start()` return before the process exits.
- **Give every running process a node id of its own.** Two with the same one end each other's waits and are
  given the same results.

## Response headers

Each operation has a `…_with_http_info` variant that returns the response headers next to the
parsed body. Updates that take `if_match` answer with the new `ETag`, and a stale one is refused
with `412` (`KnownProblemSlugs.RESOURCE_MODIFIED`); a create answers with the `Location` of what
it made:

```python
from epistola_client import EnvironmentsApi, UpdateEnvironmentRequest

environments = EnvironmentsApi(http)
current = environments.get_environment_with_http_info("acme", "staging")
updated = environments.update_environment_with_http_info(
    "acme", "staging", UpdateEnvironmentRequest(name="Staging"),
    if_match=current.headers["ETag"],
)
```

## Uploading files

Multipart operations such as `upload_image` and `import_catalog` take the file as a
`(filename, bytes)` pair. The part's content type is guessed from the filename's extension:

```python
from epistola_client import ImagesApi

with open("logo.png", "rb") as f:
    image = ImagesApi(http).upload_image(
        "acme-corp", "~", "acme-corp", "main", "k7m2x9qa",
        ("logo.png", f.read()), name="Logo"
    )
```

A catalog is addressed by its registry, namespace and key — here the server's default registry
`~`, namespace `acme-corp`, key `main` — and an image belongs to one of its releases, here the
draft with that id. A registry other than the default is named in full (`exchange.example.org`,
`acme.com`). In a request body, leave `registry` unset for the default registry; responses always
name it in full.

Bare `bytes` are sent with the field name, `file`, as their filename and with type
`application/octet-stream`. The server then names the image `file`, and rejects it as not an image
unless you also pass `media_type`.

## A template's data contract as one JSON Schema

`getTemplate` returns a template's data contract (`dataModel`) as stored, with its references to
data types (`epistola:dataType/address`) left in, which is what an editor writes back.
`getTemplateDataContract` returns it as one self-contained JSON Schema 2020-12 document instead,
every data type it reaches copied into `$defs`, for a validator or a code generator. It is the one
JSON response that answers `application/schema+json` rather than the vendor media type; the client
asks for it and parses it like any other JSON body, into a plain `dict`.

```python
schema = TemplatesApi(client).get_template_data_contract("acme-corp", "~", "acme-corp", "letters", "1.4.0", "invoice")
data_types = schema.get("$defs", {})   # address, …
```

Data types themselves are managed through `DataTypesApi` (`list_data_types`, `get_data_type`,
`create_data_type`, `update_data_type`, `delete_data_type`, `mark_data_type_ready`,
`list_data_type_usage`). A data type's schema is `var_schema` in the models, as `schema` is
reserved by pydantic.

## A theme that inherits from other themes

A theme can name the themes it inherits from (`inheritsFrom`, contract ADR 0015), in its own catalog or in
those its release depends on, and then holds only what differs. A later theme in the list wins over an
earlier one, and the theme itself over all of them. `get_theme` returns it that way, which is what an
editor writes back; `get_resolved_theme` returns it with everything it inherits, and which theme each value came
from. Epistola Suite may not implement it yet, and a server that does not support it ignores `inheritsFrom`,
so check that `ping` lists the feature `theme-inheritance` first ("What the server supports"):

```python
resolved = ThemesApi(client).get_resolved_theme("acme-corp", "~", "acme-corp", "letters", "1.4.0", "parks")
set_by = resolved.chain[resolved.sources["/documentStyles/fontFamily"]]   # the theme that set the font
```

## Development

The client is generated from the bundled spec. From the repository root:

```bash
make bundle                       # produce openapi.yaml
cd contracts/api/clients/python-urllib3
./generate.sh                     # stock client + derived sources
uv run pytest                     # run the tests
```

`generated/` (stock client) and `src/epistola_client/_generated/` (derived sources) are
gitignored and rebuilt from the spec each time.
