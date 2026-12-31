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
in the Node.js client's `generate-derived.mjs` moved to a module both use (`contracts/api/scripts/spec-model.mjs`),
rather than being copied again.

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
    identity: new ClientIdentity(nodeId: 'my-app', products: ['my-app' => '1.4.0']),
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
- `run(onError:)`: polls with the shared backoff policy until `stop()`, or until `maxSeconds:`. For a
  permanent worker. `onError` is required, so that a worker cannot fail in silence.

The server keeps the results and the acknowledged position, so a collector does not have to stay
alive. The Nextcloud app already works this way, from a background job.

| Setup | |
| --- | --- |
| One scheduled collector, `drain()` | the default, and the first example in the README |
| One permanent worker, `run()` | for results within seconds |
| Several permanent workers | supported by the protocol, documented as advanced |
| Several collectors on cron | advised against |

A node that has not polled for a while (60 seconds by default, set on the server) loses its partitions to
the others. For one collector that does not matter: it gets them all back on its next poll. Several on
cron would keep taking over each other's share, which exposes them to epistola-suite#1610. A permanent
worker that handles a batch for longer than that loses its share too, because PHP does not poll
meanwhile: use smaller batches, or hand slow work to a queue.

What the README asks of the caller:

1. Use one fixed node id.
2. Do not let runs overlap. The lock is the host's, because the right one depends on the host.
3. Expect that a result can arrive twice, as with every client.

Someone waiting on screen is not served by the collector: the request checks that one job with
`getGenerationJobStatus` and downloads the document when it is done.

Rules:

- `drain()` **ends by acknowledging** what was handled. The other clients acknowledge on the next poll,
  and in a cron job there is none: every run would receive the last batch again. When the time is up,
  the closing poll asks for one result (`limit: 1`, the minimum) and does not handle it, so it comes
  again next time.
- `run()` ends by acknowledging too, so a worker that is restarted does not get its last batch again.
- An acknowledgement is sent **once**. It is repeated only when the poll carrying it failed
  (epistola-suite#1610).
- A batch is read whole before the first result is handled. One **without its meta line** was cut off:
  that is an error, and nothing of it is handled or acknowledged.
- The node id must be **given**, not made up per process: a new id on every run is a new node each time.

Partition routing uses PHP's own `hash('murmur3a', …)`, which gave the same values as the Node.js
client's implementation. Compression is gzip only, which every server offers: zstd and lz4 need extensions
that few installations have. The codec is recognised from the first bytes, because some transports decompress and some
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

An upload is held in memory while it is sent, so that a transport only has to send a string. A catalog
archive of tens of megabytes needs a memory limit that allows it.

Checking model constraints before sending, which the other clients can do, is left out: the server checks them.

### 7. Published in two stages, as `epistola/client`

The source, tests and pull requests are in this repository, as for every client. The PHP namespace is
`Epistola\Client`.

1. **With the first release:** the built package is a signed zip on the GitHub release, like the packages
   of the other clients. Composer installs it from a folder (`artifact` repository).
2. **When outside PHP developers are to use it:** Packagist. Packagist has no upload. It reads
   `composer.json` from the root of a git repository and installs what is in git, and our generated code
   is not in git. So the release job commits the built package to a second repository, such as
   `epistola-app/epistola-client-php`, and tags it. Nobody works in that repository. The job uses a
   deploy key that can write there and nowhere else. Pre-releases are not pushed to it, because
   Packagist publishes every tag.

## Consequences

- The generator is ours to maintain. A schema shape it does not know must stop the build, not become `mixed`.
- There is one more client: every contract change also updates it, its conformance driver
  (`conformance/drivers/php`) and its README.
- The Nextcloud app keeps a small transport and drops the rest of its client.
- The other clients still repeat their acknowledgement on every poll. Whether to change them is a
  separate question for epistola-suite#1610.

## To decide

- [x] **The package name** is `epistola/client`.
- [ ] **When to go to Packagist**, and with it the second repository (decision 7). Until the name `epistola` is
  ours there, the install steps tell Composer not to look for it on Packagist.
- [ ] **PHP 8.5 as the minimum** (decision 2). The Nextcloud app allows 8.3 today and would have to raise its own.
- [ ] **No checking of model constraints before sending** (decision 6), which other clients offer.
- [ ] **Acknowledging once** (decision 4) is what the PHP client does. Should the other clients, which
  repeat it on every poll, change too?

## To find out

- [x] Whether `packages.epistola.app` can serve Composer packages. Not today: it would have to be built there.
- [x] How PHP is installed for developers and CI. mise's PHP plugin compiles PHP and needs a compiler and
  libraries that are often missing. Instead `php.sh` uses the installed PHP when it is 8.5 or later, and
  otherwise the official Composer image, with Podman or Docker.
- [x] Whether `PsrTransport` works with Guzzle 7 as it does with Guzzle 8. It does, and with Symfony's client,
  which hands over a response before all of it has arrived. So `PsrTransport` reads the whole body first. Only
  Guzzle 7 with its `stream` option on cannot tell that a response without a length was cut off.

## Still to do

1. [x] The generator, the models, `CurlTransport`, identity, API key and problem details, with a
   conformance driver for `ping` and the identity, media-type and problem scenarios.
2. [x] The other operations (uploads and downloads), and every remaining scenario except collection.
3. [x] `ResultCollector`, partition routing, compression and JWT. From here every scenario passes.
4. [x] `PsrTransport`, tested with Guzzle 7 and 8; the rest of the README; snapshot and
   release workflows; PHP wherever the docs list the clients.
5. [ ] The Nextcloud app moves to it (epistola-app/epistola-nextcloud-app#2).
