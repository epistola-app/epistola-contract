# ADR 0016: A PHP client without package dependencies

- **Status:** Proposed
- **Date:** 2026-12-30
- **Scope:** API contract (`contracts/api/clients/php`), contract 2.x (additive)
- **Related:** #163, epistola-app/epistola-nextcloud-app#2 and that app's ADR 0006

## Context

There is no PHP client. The Nextcloud app carries its own, for ten operations, which can drift from
the contract and helps nobody else.

PHP loads one version of a class per process. A client inside a Nextcloud app or a WordPress plugin
shares that process with whatever the host ships. So the main requirement is as few dependencies as
possible.

## What was tested

With contract 2.2.0 (121 operations, 234 schemas), on 2026-12-30:

| | openapi-generator `php` | Own generator (prototype) |
| --- | --- | --- |
| Model code | 118,885 lines, 15 MB with the API classes | 8,453 lines, 0.3 MB |
| Packages it needs | Guzzle, also in the serializer the models use | none |
| An enum value it does not know | throws, and the whole response is lost | kept as received |

- `php-nextgen` also requires Guzzle and also throws on an unknown enum value. The `psr-18` variant of
  `php` replaces Guzzle with nine PSR, HTTPlug and Guzzle PSR-7 requirements.
- The conformance scenarios `newer-server-unknown-enum-values` and `…-in-a-list` do not allow that throw.
- The schemas are simple enough for a small generator: no discriminators, no inline objects, and every
  `oneOf` is only "this or null". The prototype is under 60 lines, for models only. All 42 schema examples
  it was tried on come back unchanged (dates compared as moments, an absent value equal to null).
- One small interface carried the same requests over `ext-curl` and over Guzzle 8.9.1, with our
  headers intact, a 404 returned rather than thrown, and a 64 MiB download in under 6 MB of memory.

## Decision

### 1. No required packages; Guzzle works, but is not required

`composer.json` requires PHP, `ext-json` and `ext-zlib`. Nothing else.

Requiring Guzzle was considered and rejected. Composer installs Guzzle 8 today, Nextcloud 35.0.4 ships
Guzzle 7.17.0, and openapi-generator's output wants Guzzle 7. Whichever we require is wrong for some
host. Using it saves little: the request code is a small part of this client.

The client sends through one interface of ours:

```php
interface Transport
{
    /** @throws TransportException when no response was received */
    public function send(Request $request): Response;   // body is a stream resource
}
```

| Transport | For | Needs |
| --- | --- | --- |
| `CurlTransport`, the default | a script or application with no HTTP client of its own | `ext-curl` (`suggest`) |
| `PsrTransport` | Guzzle 7 or 8, Symfony, any PSR-18 client | `psr/*`, which that client brings (`suggest`) |
| the host's own | Nextcloud's `IClientService`, WordPress' `wp_remote_request` | a small class in that app |

### 2. PHP 8.5 or later

One recent minimum. It is the newest version Nextcloud 35 runs on: 35.0.4 exits on PHP 8.6. The
Nextcloud app allows 8.3 today, so it must raise its own minimum before it can use this client. CI
tests 8.5 and the newest release.

### 3. Our own generator, for models and operations

`gen/generate.mjs`, in Node like the rest of the spec tooling. The reading of the spec
in the Node.js client's `generate-derived.mjs` moves to a module both use, rather than being copied again.

- **Models** are `final readonly` classes with named constructor arguments, required members first.
- **Null means not sent.** The contract gives an omitted and a null member the same meaning, and no
  request schema has a member that is both required and nullable. So `new UpdateConsumerRequest(name: 'Billing')`
  sends one member, and no "was it set" bookkeeping is needed.
- **Enums** are PHP enums, in properties typed `GenerationJobStatus|string`: a known value is the enum
  case, an unknown one stays the string the server sent. `match` works, with a `default`.
- **JSON objects stay objects.** Responses are decoded to `stdClass`, not to arrays. With arrays, reading
  a template document and writing it back turns every `{}` into `[]`; the prototype showed exactly that.
  Free-form members (`data`, `schema`, `props`) accept an array or `stdClass`; an empty array at the
  top of one is sent as `{}`. Deeper inside, the caller writes `new \stdClass()` for an empty object.
- **Operations** are one class per tag, named as in the contract. An operation that declares `ETag` or
  `Location` has a `…WithHttpInfo` sibling, as in the Jakarta client.

```php
$client = new EpistolaClient(
    baseUrl: 'https://epistola.example.com/api',
    credentials: new ApiKey($key),
    identity: new ClientIdentity(nodeId: 'my-app', products: ['my-app/1.4.0']),
);

$job = $client->generation()->generateDocument('acme', new GenerateDocumentRequest(
    namespace: 'acme-corp',
    catalogKey: 'letters',
    templateKey: 'welcome',
    data: ['name' => 'Alex'],
));
```

### 4. Collecting results fits short-lived processes

`ResultCollector` has three entry points:

- `collectOnce()`: one poll.
- `drain(maxSeconds:)`: polls until nothing is waiting or the time is up. For cron.
- `run()`: polls with the shared backoff policy until `stop()`. For a permanent worker.

Rules:

- `drain()` **ends by acknowledging** what was handled. The other clients acknowledge on the next poll,
  and in a cron job there is none: every run would receive the last batch again. When the time is up,
  the closing poll asks for one result (`limit: 1`, the minimum) and does not handle it, so it comes
  again next time.
- An acknowledgement is sent **once**. It is repeated only when the poll carrying it failed
  (epistola-suite#1610).
- A batch is read whole before the first result is handled. One **without its meta line** was cut off:
  that is an error, and nothing of it is handled or acknowledged.
- The node id must be **given**, not made up per process. A new id on every run makes the server move
  partitions each time.

Partition routing uses PHP's own `hash('murmur3a', …)`, which gave the same values as the Node.js
client's implementation. Compression is gzip, with zstd and lz4 only where their extensions are
installed. The codec is recognised from the first bytes, because some transports decompress and some
do not (curl did not, Guzzle did).

### 5. Secrets stay out of traces

Hosts such as Nextcloud log the arguments of every call in a trace. Keys, tokens and request data are
marked `#[\SensitiveParameter]`, the key is private and hidden from `var_dump`, and an exception never
chains the HTTP client's own, which holds the request.

### 6. The rest follows the other clients

Identity headers, `ProblemDetailException` with the known slugs, validation of template data by the
server with an interface for a local validator, and the experimental self-signed JWT with
`ext-openssl` (`suggest`), which returns ES256 signatures as DER, so they are converted to the form
a JWT needs. A download shorter than its `Content-Length` is an error.

Checking model constraints before sending, which the other clients can do, is left out: the server checks them.

### 7. Published as `epistola/client`, from a repository of its own

Packagist reads `composer.json` from the root of a repository, and installs what is in git. Our
generated code is not in git. So a plain split of the subfolder would publish a client without its
models. Instead the release job builds and tests the client, then commits **the built package** to
`epistola-app/epistola-client-php` and tags it. Nobody edits that repository by hand.

- The job uses a deploy key that can write to that one repository and nothing else.
- Pre-releases are not pushed there, because Packagist publishes every tag. They are a zip on the
  GitHub release, as for npm, NuGet and PyPI.
- The PHP namespace is `Epistola\Client`.

## Consequences

- The generator is ours to maintain. A schema shape it does not know must stop the build, not become `mixed`.
- There is one more client: every contract change also updates it, its conformance driver
  (`conformance/drivers/php`) and its README.
- The Nextcloud app keeps a small transport and drops the rest of its client.
- The other clients still repeat their acknowledgement on every poll. Whether to change them is a
  separate question for epistola-suite#1610.

## Steps

1. The generator, the models, `CurlTransport`, identity, API key and problem details, with a
   conformance driver for `ping` and the identity, media-type and problem scenarios.
2. All operations, uploads and downloads, and every remaining scenario except collection.
3. `ResultCollector`, partition routing, compression and JWT. From here every scenario passes.
4. `PsrTransport`, tested with Guzzle 7 and 8; README; build, snapshot and release workflows.
5. The Nextcloud app moves to it.

## Open

- **Create `epistola-app/epistola-client-php`** and register `epistola/client` on Packagist. Needed for step 4 only.
- **How PHP is installed** for developers and CI. mise has a PHP plugin; whether it is fast enough
  has to be tried in step 1.
