# Epistola Contract

Contract repository for [Epistola](https://github.com/epistola-app/epistola). It owns two
related but independently consumable specifications:

- `contracts/api`: the REST API contract, plus generated clients, server stubs, and tooling.
- `contracts/catalog`: the stable portable catalog contract, its schemas, and language bindings.

The API may refer directly to catalog schemas. The catalog remains the compatibility boundary:
API evolution must not silently change catalog validation or its published interfaces.

## API Documentation

View the interactive API documentation at: https://epistola-app.github.io/epistola-contract/

### How It Works

The documentation uses [Redoc](https://redocly.com/redoc) to render the OpenAPI specification as interactive API docs. Each API version gets its own documentation page that persists indefinitely.

**Documentation structure:**
```
https://epistola-app.github.io/epistola-contract/
├── index.html          # Landing page with version cards
├── latest/             # Always points to newest version
├── v1.0/               # Version 1.0 docs
│   ├── index.html      # Redoc documentation
│   └── openapi.yaml    # Bundled OpenAPI spec
└── v1.1/               # Version 1.1 docs (after API version bump)
```

### Automatic Deployment

Documentation is automatically deployed with every release and pre-release. The workflow:
1. Is called by the release workflow once the Maven artifacts are on GitHub Packages
2. Bundles the OpenAPI spec into a single file
3. Deploys to the `gh-pages` branch with the release version (e.g., `v1.0.1/`)
4. Updates the version manifest, and the `latest/` copy for the highest release; a pre-release (e.g., `v2.0.0-alpha.1/`) is
   listed with status `prerelease` and never becomes `latest`

### Manual Deployment

To deploy documentation without a release:
1. Go to **Actions** > **Deploy API Documentation**
2. Click **Run workflow**
3. Enter the API version (e.g., `1.0`)

### Version Selector

Each documentation page includes a version selector dropdown, allowing users to switch between different API versions.

## Overview

This repository follows a contract-first approach:

1. Authored specifications live below `contracts/`.
2. API clients and server stubs are generated during the build.
3. Generated code and the bundled OpenAPI document are not committed.

## Repository Structure

```
epistola-contract/
├── contracts/
│   ├── api/
│   │   ├── openapi.yaml               # Authored REST API entry point
│   │   ├── paths/                     # Endpoint definitions
│   │   ├── components/                # API schemas and responses
│   │   ├── clients/                   # Kotlin, Jakarta EE, Java, .NET, Python, Node.js, and PHP clients
│   │   ├── server-stubs/              # Generated server contracts
│   │   ├── docs/                      # API design documentation
│   │   └── tools/                     # Pinned API build tools
│   └── catalog/
│       ├── schemas/                   # Stable catalog JSON Schemas
│       ├── src/                       # Kotlin catalog implementation
│       ├── src-ts/                    # TypeScript catalog implementation
│       └── docs/                      # Catalog contract documentation
├── .github/workflows/
├── gradle/                            # Shared dependency versions
├── Makefile                           # Repository-wide commands
├── CHANGELOG.md
└── README.md
```

## Quick Start

### Prerequisites

Install [mise](https://mise.jdx.dev/) version manager:

```bash
# macOS
brew install mise

# Other platforms: https://mise.jdx.dev/getting-started.html
```

### Setup

1. **Clone the repository**

2. **Initialize the development environment:**
   ```bash
   ./scripts/init.sh
   ```
   This installs development tools via mise, Git hooks, and [oasdiff](https://github.com/Tufin/oasdiff) for breaking change detection.

3. **Restart your shell** to activate mise

## Building

### Validate OpenAPI Spec

```bash
make lint
```

### Build Kotlin Client

```bash
cd contracts/api/clients/kotlin-spring-restclient
./gradlew build
```

This will:
1. Generate Kotlin client code from the OpenAPI spec
2. Compile the generated code
3. Run tests

### Bundle OpenAPI Spec

Before building, you must bundle the modular OpenAPI spec into a single file:

```bash
make bundle
```

The generated bundle is written to `contracts/api/build/openapi.yaml`.

### Build Jakarta EE Client

```bash
cd contracts/api/clients/jakarta
./gradlew build
```

This generates MicroProfile Rest Client interfaces and JSON-B models from the bundled
spec, compiles them together with the hand-written conventions, and runs the tests.

### Build Java Client

```bash
cd contracts/api/clients/java
./gradlew build
```

This generates the operations and models on the JDK's HTTP client, compiles them together with the
hand-written conventions, some of which it takes from the Jakarta EE client's source, and runs the
tests.

### Build Kotlin Server Stubs

```bash
cd contracts/api/server-stubs/kotlin-springboot4
./gradlew build
```

This will:
1. Generate Spring server interfaces from the bundled OpenAPI spec
2. Compile the generated code
3. Run tests

**Note:** The build will fail if the bundled specification does not exist. Run `make bundle` first.

## Generated Artifacts

**Take one per application.** An application either calls Epistola — with the Kotlin, Jakarta EE,
Java, .NET, Python, Node.js or PHP client matching its runtime — or implements the API with the server stubs.
It is not expected to hold two.

The JVM artifacts rely on that: each compiles in its own copy of the shared wire-protocol
logic (partition routing, poll backoff, the `User-Agent` grammar, problem type URIs) under the same
package, which keeps it out of every published POM. Two of them on one classpath would therefore be
a split package — harmless on a flat classpath, since they are released in lockstep and the
bytecode matches, but rejected under JPMS and OSGi.

### Kotlin Client (`app.epistola.contract:client-spring3-restclient`, `client-spring4-restclient`)

A Kotlin client library using:
- **Spring RestClient**
- **Jackson** for JSON serialization
- Java 8 date/time handling

It comes in two builds from the same spec, released together at the same version:

| Artifact | For | JSON |
| --- | --- | --- |
| `client-spring4-restclient` | Spring Boot 4.1+ (Spring Framework 7) | Jackson 3 |
| `client-spring3-restclient` (**deprecated**) | Spring Boot 3.2+ (Spring Framework 6) | Jackson 2 |

Their API is the same: the same packages, classes and builders, generated by the same generator
and sharing every hand-written source that does not touch Jackson. Use the one that matches your
Spring Boot: the Spring 6 build on Spring 7 is overridden by Spring's own Jackson 3 converter, which
writes unset properties as `null`.

**`client-spring3-restclient` is deprecated** and will be removed in the next major release of the
contract (3.0). It is still released with every 2.x version; move to `client-spring4-restclient`
together with Spring Boot 4.

### Jakarta EE Client (`app.epistola.contract:client-jakarta`)

A Java client library for Jakarta EE application servers (WildFly, Open Liberty, Payara,
Quarkus) using:
- **MicroProfile Rest Client** interfaces — `@Inject @RestClient` with configuration alone
- **JSON-B** for binding, supplied by the server
- Identity headers, API-key auth (and experimental self-signed JWT auth), RFC 9457
  problem-detail handling, NDJSON result collection, and client-side schema validation

It ships **no runtime dependencies**: every container-supplied API is `compileOnly`, so
nothing is added to a consumer's WAR and no REST implementation is bundled. See the
[Jakarta client README](contracts/api/clients/jakarta/README.md).

### Java Client (`app.epistola.contract:client-java`)

A Java client library for applications without Spring or a Jakarta EE server, such as a tool, a plugin
or a desktop application, using:
- **The JDK's own `java.net.http.HttpClient`**, on Java 17 or newer
- **Jackson 2** for JSON serialization, its only runtime dependency
- The same conventions as the other clients, and `DocumentGenerator`, which generates one document and
  waits for it

See the [Java client README](contracts/api/clients/java/README.md).

### Kotlin Server Stubs (`app.epistola.contract:server-kotlin-springboot4`)

Spring Boot 4 interfaces to implement, with the portable catalog's Kotlin types in their
signatures, plus helpers for RFC 9457 problem responses and for reading the client identity
headers.

### .NET Client (`Epistola.Contract.Client`)

A .NET 8 client library using:
- **HttpClient** with a composable handler chain
- Newtonsoft.Json serialization
- Identity headers, API-key auth (and experimental self-signed JWT auth), RFC 9457
  problem-detail handling, NDJSON result collection, and client-side schema validation

### Python Client (`epistola-client`)

A Python 3.10+ client library using:
- **urllib3** transport with **pydantic v2** models
- Identity headers, API-key auth (and experimental self-signed JWT auth), RFC 9457
  problem-detail handling, NDJSON result collection, and client-side JSON-Schema validation

### Node.js Client (`@epistola.app/epistola-client`)

A Node.js 22.12+ client library, shipped as an ES module with TypeScript declarations, using:
- The platform's own **`fetch`** (openapi-generator's `typescript-fetch`) and no runtime
  dependencies; Ajv is an optional peer, loaded on first use, for client-side schema validation
- Identity headers, API-key auth (and experimental self-signed JWT auth on `node:crypto`), RFC 9457
  problem-detail handling, NDJSON result collection with gzip/zstd, and client-side JSON-Schema validation
- The `Accept` header each operation is declared with, derived from a generated table of the
  contract's operations — the generator sets none, and Node's `fetch` would send `*/*`

### PHP Client (`epistola/client`)

A PHP 8.5+ client library without package dependencies, so it cannot clash with what the application it runs
in ships. It has:
- `ext-curl` for requests, or the application's own HTTP client (Guzzle, Symfony, any PSR-18 client)
- Identity headers, API-key auth (and experimental self-signed JWT auth), RFC 9457 problem-detail handling,
  and result collection from cron or in a permanent worker

### Portable Catalog (`app.epistola.contract:epistola-catalog` / `@epistola.app/epistola-catalog`)

The catalog is the complete portable aggregate and the boundary for release
versioning, canonical fingerprints, reference resolution, migration, and
validation. It contains templates, stencils, themes, variants, attributes,
code lists, fonts, assets, and their shared component/style vocabulary without
depending on Suite or Exchange implementation code.

The artifact currently provides:

- Kotlin template/theme and catalog protocol types
- JSON schemas and generated TypeScript types
- Component and style registries under `contracts/catalog/registry`
- Canonical model, theme, component, and style types exported from
  `@epistola.app/epistola-catalog`
- Typed TypeScript registry facade exported as
  `@epistola.app/epistola-catalog/registry`
- JVM resources under `META-INF/epistola-catalog`

See [contracts/catalog/docs/catalog-registry.md](contracts/catalog/docs/catalog-registry.md) for registry details.
See [contracts/api/docs/template-model.md](contracts/api/docs/template-model.md) for the template model,
explained end to end with a worked example, for building templates through the API.
See [contracts/catalog/docs/catalog-compatibility.md](contracts/catalog/docs/catalog-compatibility.md) for the
explicit breaking changes and required producer/consumer migrations.

## Versioning

This repository uses a versioning scheme tied to the OpenAPI spec version:

**Format**: `{API_MAJOR}.{API_MINOR}.{PATCH}`

- **API_MAJOR.API_MINOR**: Read automatically from `contracts/api/openapi.yaml`
- **PATCH**: Calculated from git tags (highest existing + 1)

### How it works
- The API version is the single source of truth in the OpenAPI spec
- Gradle reads the version at build time
- CI calculates the patch version from existing release tags
- Local builds default to patch `0` (not for release)

### Version Examples
- `1.0.0` - First release of API version 1.0
- `1.0.1` - Second release (bug fix, dependency update)
- `1.1.0` - First release after API minor version bump (spec changed to 1.1.x)

## Development Workflow

### Day-to-day Development

1. **Create a feature branch** from `main`:
   ```bash
   git checkout main
   git pull
   git checkout -b feat/add-new-endpoint
   ```

2. **Make changes** (spec, build config, etc.)

3. **Create a Pull Request** to `main`
   - CI runs: spec validation → build client → build server
   - Add backport labels if the fix should go to release branches (e.g., `backport:release/1.0`)

4. **Merge to main**
   - Backport PRs are automatically created for labeled branches
   - No release happens yet (main requires manual release)

5. **Release from main** (when ready)
   - `make release` publishes a GitHub release for the next version
   - The release workflow publishes all artifacts and verifies the catalog artifacts

### Workflow Diagram

```
feature/xyz ──► PR ──► main (build only)
                         │
                         ├──► published GitHub release ──► publish all artifacts
                         │
                         └──► backport:release/1.0 label
                                      │
                                      ▼
                              backport PR created
                                      │
                                      ▼
                              merge to release/1.0 (build only)
                                      │
                                      ▼
                              make release (when ready) ──► publish all artifacts
```

### When to Release

Nothing is released on a push. A release is always started by hand with `make release`, when the
branch is ready:

- **From main**: when you have new features or changes ready for users
- **From release branches**: when the backported fixes are ready to ship
- **A pre-release** (`make release PRERELEASE=alpha.1`): to let consumers try a version before it is
  released, also from a `feature/*` branch

### Branch Rules

| Branch | Who commits | How | Releases |
|--------|-------------|-----|----------|
| `main` | Everyone via PR | Feature branches + PRs | Manual |
| `release/*` | Maintainers only | Backport PRs or cherry-picks | Manual |
| `feature/*` | Anyone | Direct commits | Pre-releases only, manual |

## Release Workflow

GitHub Actions publishes the Maven, npm, NuGet, PyPI, and container artifacts.
A release comes from `main` or a `release/*` branch; a pre-release may also come from a `feature/*`
branch. A push never releases anything.

### Release Process

1. Merge the release changes into the branch you release from (`main` or `release/X.Y`), and push.
2. Prepare the changelog.
3. Run `make release` on that branch. It takes the next patch of the spec's `major.minor` from the
   existing tags, commits and pushes that `info.version` when it differs, and publishes the GitHub
   release `vX.Y.Z` for that commit.
4. The published GitHub release triggers `.github/workflows/release.yml`.

**Pre-releases:** `make release PRERELEASE=alpha.1` publishes `v<info.version>-alpha.1` (for example
`v2.0.0-alpha.1`) for the current commit, marked as a pre-release, without changing the spec. It
works from `main`, `release/*` and `feature/*`, and is refused once `v<info.version>` itself is
released. A pre-release stays on GitHub, and is never the latest version: its Maven artifacts go to
GitHub Packages (`https://maven.pkg.github.com/epistola-app/epistola-contract`, read with a GitHub
token, as for the snapshots of `main` and `feature/*`), the mock-server image gets no `latest` tag,
and the docs do not move `latest/`. Its npm, NuGet and Python packages are files on the GitHub
release. Versions published to Maven Central, npm, NuGet and PyPI cannot be withdrawn, and Maven
Central limits how many releases an organization publishes a month, so those are for releases only.

**Signed packages:** every package of a release and a pre-release is attached to the GitHub release,
with its signature (`<file>.asc`, by the key that signs the Maven artifacts) next to it. Our own
registry, `packages.epistola.app`, takes them from there. [Checking a package](#checking-a-package)
says how to check one.

The workflow will:
1. **Validate** - The tag's `major.minor` matches the spec, the commit is on an allowed branch, and
   the GitHub release is marked pre-release exactly when the tag has a suffix
2. **Version** - Every artifact gets the tag's version
3. **Build and test** - Run the full build with that version
4. **Preflight artifacts** - Generate Kotlin API documentation and build, pack,
   and inspect the exact npm tarball before publishing anything
5. **Publish** - Sign and publish the Maven artifacts to GitHub Packages, and attach every package,
   signed, to the GitHub release. A release (not a pre-release) also goes to npm, NuGet, and PyPI,
   and to Maven Central in a job nothing else waits for. Publication errors fail the workflow
6. **Verify** - Resolve the catalog from Maven Central and npm (of a pre-release: from the GitHub
   release) using clean consumers and inspect the published registries and API documentation
7. **Finalize** - Attach the bundled `openapi.yaml` (single-file spec with all refs resolved) and
   the .NET SBOM to the GitHub release

**Finishing a release that stopped halfway:** run the **Release** workflow by hand from `main`
(**Actions** > **Release** > **Run workflow**, or
`gh workflow run release.yml --ref main -f tag=v2.1.2`) with the tag of the GitHub release. It
builds that tag again and publishes only what is missing, so it can be repeated, at any time. This is
also how to get a release onto Maven Central after Central refused it. "Re-run failed jobs" only works
for a day, as long as the run keeps its bundled spec. It works for v2.1.2 and later.

### Branch Strategy

| Branch | Spec Version | Releases | Purpose |
|--------|--------------|----------|---------|
| `main` | Any (e.g., `2.1.0`) | `make release` | Latest development |
| `release/2.0` | Must be `2.0.x` | `make release` | Maintenance for 2.0 |
| `release/1.0` | Must be `1.0.x` | `make release` | Maintenance for 1.0 |
| `feature/*` | Any | `make release PRERELEASE=…` | Pre-releases of upcoming work |

### Creating a Release Branch

When bumping the API major/minor version:

```bash
# 1. Before bumping, create release branch for current version
git checkout main
git checkout -b release/1.0
git push -u origin release/1.0

# 2. Back on main, bump the spec version
git checkout main
# Edit contracts/api/openapi.yaml: version: 1.0.0 -> 2.0.0
git commit -am "feat(spec): bump API version to 2.0.0"
```

### Backporting Fixes

There are two ways to backport fixes to release branches:

#### Option 1: Automated Backport (Recommended)

1. Create a PR to `main` with your fix
2. Add labels `backport:release/2.0` and/or `backport:release/1.0`
3. Merge the PR
4. The backport bot automatically creates PRs to the release branches
5. Review and merge the backport PRs, then `make release` on each release branch when ready

#### Option 2: Manual Cherry-pick

```bash
# 1. Fix on main (spec: 2.1.0)
git checkout main
# ... make fix, commit ...
git push

# 2. Backport to 2.0
git checkout release/2.0
git cherry-pick <commit-sha>
git push
make release  # → releases 2.0.x

# 3. Backport to 1.0
git checkout release/1.0
git cherry-pick <commit-sha>
git push
make release  # → releases 1.0.x
```

### Version Calculation

`make release` calculates the patch version from existing git tags (pre-release tags such as
`v2.0.0-alpha.1` do not count):

```
Tags: v1.4.0, v1.4.1
Next release: v1.4.2
```

When the API version changes (e.g., `1.0` → `2.0`), patch resets to `0`:

```
Tags: v1.4.5, v2.0.0-beta.3
Spec: 2.0.0
Next release: v2.0.0
```

### Required Repository Secrets

Configure these secrets in your GitHub repository settings:

| Secret | Description |
|--------|-------------|
| `OSSRH_USERNAME` | Sonatype OSSRH username |
| `OSSRH_PASSWORD` | Sonatype OSSRH password/token |
| `GPG_PRIVATE_KEY` | GPG private key for signing (armor format) |
| `GPG_PASSPHRASE` | GPG key passphrase |
| `GPG_KEY_ID` | GPG key ID (last 8 characters) |

### npm Trusted Publishing

`@epistola.app/epistola-catalog` and `@epistola.app/epistola-client` publish through npm trusted
publishing rather than a long-lived token. Configure each npm package's settings with:

- Provider: GitHub Actions
- Organization: `epistola-app`
- Repository: `epistola-contract`
- Workflow: `release.yml`
- Allowed action: `npm publish`

Trusted-publisher configuration is package-specific. The configuration for
the former `@epistola.app/epistola-model` package does not authorize the
renamed package, and the catalog's does not authorize the client. Because npm
exposes trusted-publisher settings only after the package exists, bootstrap a
new name once with a narrowly scoped token and a prerelease such as
`0.14.1-rc.1` under the `next` tag. Configure and verify trusted publishing
immediately afterwards, then revoke the bootstrap token. Normal releases
require no npm token. `@epistola.app/epistola-client` still needs this
bootstrap before its first release.

### Python Trusted Publishing

The Python client publishes to PyPI/TestPyPI via OIDC trusted publishing. While the
Epistola PyPI organization is pending approval, configure the `epistola-client` project
under Sander de Groot's personal PyPI/TestPyPI account. The trusted-publisher records
still use GitHub owner `epistola-app`, repository `epistola-contract`, and the workflow
files `release.yml` (PyPI) and `snapshot.yml` (TestPyPI).

### Local Testing

Use the Makefile to simulate CI locally:

```bash
make              # Run lint + build (same as CI)
make lint         # Validate OpenAPI spec only
make build        # Build both modules
make bundle       # Create bundled openapi.yaml
make publish-local  # Publish to ~/.m2 for local testing
```

### API Development Tools

Additional commands for API development and testing:

```bash
# Check for breaking changes against main branch
make breaking

# Start mock server on http://localhost:4010
make mock
# Test with: curl http://localhost:4010/api/tenants

# Validate your implementation against the spec
TARGET_URL=http://localhost:8080 make validate-impl
```

The mock server uses [Prism](https://stoplight.io/open-source/prism) to simulate API responses based on the OpenAPI spec, including example data and validation.

### Mock Server Docker Image

A Docker image of the mock server is published to GitHub Container Registry:

```bash
docker run -p 4010:4010 ghcr.io/epistola-app/epistola-contract/mock-server:latest

# Or use a specific version
docker run -p 4010:4010 ghcr.io/epistola-app/epistola-contract/mock-server:2.0.0
```

Test with: `curl http://localhost:4010/api/tenants`

From 2.2.0 on (and its pre-releases after rc.2), the image is signed with [cosign](https://docs.sigstore.dev/). Check one before using it:

```bash
VERSION=2.2.0
cosign verify ghcr.io/epistola-app/epistola-contract/mock-server:${VERSION} \
  --certificate-identity="https://github.com/epistola-app/epistola-contract/.github/workflows/mock-server.yml@refs/tags/v${VERSION}" \
  --certificate-oidc-issuer="https://token.actions.githubusercontent.com"
```

## Checking a Package

A signature shows that a package comes from us and that nobody changed it. Every package has one from
2.2.0-rc.3 on: `<file>.asc`, next to the file on the [GitHub release](https://github.com/epistola-app/epistola-contract/releases).
Maven artifacts have had one for longer, and carry it on Maven Central and `packages.epistola.app` too.
All are made with this key, [`signing-key.asc`](signing-key.asc):

```
9ADB 8729 8F6C A9AD E75F  C335 2B9D 7373 4210 2D96   Epistola <admin@epistola.app>
```

It is on `keyserver.ubuntu.com` too, but anyone can put a key with our name on a key server, so
compare the fingerprint. The mock-server image is
signed in [another way](#mock-server-docker-image).

### One file

```bash
curl -s https://raw.githubusercontent.com/epistola-app/epistola-contract/main/signing-key.asc | gpg --import
gpg --verify epistola.app-epistola-catalog-2.2.0.tgz.asc epistola.app-epistola-catalog-2.2.0.tgz
```

It must say `Good signature` and show the fingerprint above. The warning that the key is not certified
only means that you have not marked it as trusted yourself.

npm, NuGet, pip and Composer do not look at these signatures. A lock file with checksums does notice when a
package changes after you first installed it.

### Gradle

Gradle checks the signatures at every build with
[dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html). Put
`signing-key.asc` in your project as `gradle/verification-keyring.keys`, and this in
`gradle/verification-metadata.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<verification-metadata xmlns="https://schema.gradle.org/dependency-verification">
   <configuration>
      <verify-metadata>true</verify-metadata>
      <verify-signatures>true</verify-signatures>
      <trusted-keys>
         <trusted-key id="9ADB87298F6CA9ADE75FC3352B9D737342102D96" group="app.epistola.contract"/>
      </trusted-keys>
   </configuration>
</verification-metadata>
```

This turns the check on for all your dependencies. `./gradlew --write-verification-metadata pgp,sha256 build`
adds the others as they are now. Keys that are not in the keyring file come from public key servers;
`--export-keys` adds them to the file.

## Using in Your Project

### Kotlin Client (Gradle)

```kotlin
dependencies {
    implementation("app.epistola.contract:client-spring4-restclient:2.1.2")
    // or, on Spring Boot 3 / Jackson 2 (deprecated, removed in 3.0):
    // implementation("app.epistola.contract:client-spring3-restclient:2.1.2")
}
```

#### Client-side validation

Template data can be checked before a generation request is sent. The client ships no JSON Schema
library: validation goes through a pluggable `TemplateDataValidator`, and the shipped
implementation asks the server's `validateTemplateData`, so the verdict is the server's. Every
client reports a failure the same way: a JSON Pointer `path` into the data and a JSON Schema
`keyword`. See [the Kotlin client's README](contracts/api/clients/kotlin-spring-restclient/README.md#client-side-validation)
and the other clients' READMEs.

### .NET Client (NuGet)

```bash
dotnet add package Epistola.Contract.Client
```

See the [.NET client README](contracts/api/clients/dotnet-httpclient/README.md) for identity,
authentication, problem-detail error handling, result collection, and schema validation.

### Python Client (pip)

```bash
pip install epistola-client
```

```python
from epistola_client import EpistolaClientBuilder, ClientIdentity, TemplatesApi

http = (
    EpistolaClientBuilder()
    .base_url("https://api.epistola.app")
    .identity(ClientIdentity.builder().node_id("my-pod").build())
    .install_problem_detail_handler()
    .build()
)
templates = TemplatesApi(http)
```

See the [Python client README](contracts/api/clients/python-urllib3/README.md) for authentication,
problem-detail error handling (`type_slug` / `KnownProblemSlugs`), NDJSON result collection,
and client-side schema validation.

### Node.js Client (npm)

```bash
npm install @epistola.app/epistola-client
```

```ts
import { ClientIdentity, EpistolaClient, TemplatesApi } from '@epistola.app/epistola-client'

const client = EpistolaClient.builder('https://api.epistola.app/api', 'epk_...')
  .identity(ClientIdentity.builder().nodeId('my-pod').build())
  .build()
const templates = new TemplatesApi(client)
```

See the [Node.js client README](contracts/api/clients/nodejs-fetch/README.md) for authentication,
problem-detail error handling (`typeSlug` / `KnownProblemSlugs`), NDJSON result collection,
and client-side schema validation.

### PHP Client (Composer)

Put `epistola-client-php-<version>.zip` from the [GitHub release](https://github.com/epistola-app/epistola-contract/releases)
in a folder `packages` of your project:

```bash
composer config repositories.epistola artifact packages
composer config repositories.packagist.org \
  '{"type": "composer", "url": "https://repo.packagist.org", "exclude": ["epistola/*"]}'
composer require epistola/client
```

The second command keeps Composer from looking for it on Packagist, where the name is not ours yet.

```php
use Epistola\Client\Auth\ApiKey;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Identity\ClientIdentity;

$epistola = new EpistolaClient('https://api.epistola.app/api', new ClientIdentity('my-server'), new ApiKey('epk_...'));
$templates = $epistola->templates();
```

See the [PHP client README](contracts/api/clients/php/README.md) for collecting results, using your own HTTP
client, and error handling.

### Kotlin Server (Gradle)

```kotlin
dependencies {
    implementation("app.epistola.contract:server-kotlin-springboot4:2.0.0")
}
```

Then implement the generated interfaces in your Spring application.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for guidelines.

### Commit Conventions

This project uses [Conventional Commits](https://www.conventionalcommits.org/). Commits are validated by a Git hook.

```bash
feat(spec): add new endpoint
fix(client): resolve serialization issue
docs: update documentation
chore: maintenance task
```

## CI/CD

All artifacts are built and tested in parallel via GitHub Actions:

1. **Spec Validation**: Validates OpenAPI spec with Redocly CLI
2. **Kotlin Client**: Generates and builds the Spring RestClient-based client
3. **Jakarta EE Client**: Generates and builds the MicroProfile Rest Client-based client
4. **Java Client**: Generates and builds the client on the JDK's HttpClient
5. **Kotlin Server**: Generates and builds the Spring server stubs
6. **.NET Client**: Generates, builds, and tests the HttpClient-based client
7. **Python Client**: Generates, builds, and tests the urllib3-based client
8. **Node.js Client**: Generates, builds, and tests the fetch-based client
9. **PHP Client**: Generates, analyses, and tests the client, also over Guzzle and Symfony's HTTP client

## License

This project is licensed under the [European Union Public License 1.2](LICENSE) (EUPL-1.2).
