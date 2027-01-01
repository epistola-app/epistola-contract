# Epistola PHP Client

PHP client for the [Epistola](https://github.com/epistola-app/epistola-contract) document generation
API, generated from the Epistola OpenAPI contract.

- **No packages.** It needs PHP 8.5 and the `json` and `zlib` extensions, so it cannot clash with what the
  application it runs in ships.
- **Your HTTP client or PHP's own.** It sends requests with the `curl` extension, or with
  [the client you have](#your-own-http-client), such as Guzzle.

Why it is built this way is in [ADR 0016](https://github.com/epistola-app/epistola-contract/blob/main/docs/adr/0016-php-client.md).

## Installation

It is not on Packagist yet. Take `epistola-client-php-<version>.zip` from the
[GitHub release](https://github.com/epistola-app/epistola-contract/releases), put it in a folder
`packages` in your project as it is, and tell Composer to look there:

```bash
composer config repositories.epistola artifact packages
composer config repositories.packagist.org \
  '{"type": "composer", "url": "https://repo.packagist.org", "exclude": ["epistola/*"]}'
composer require epistola/client
```

The second command keeps Composer from looking for `epistola/client` on Packagist when the zip is not in the
folder. The name is not ours there yet, so what it finds could be anyone's.

Composer needs the `zip` extension for this. For a pre-release, name its version:
`composer require epistola/client:2.2.0-rc.4`. The zip is signed; see
[Checking a package](https://github.com/epistola-app/epistola-contract#checking-a-package).

## Quick start

```php
use Epistola\Client\Auth\ApiKey;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Model\GenerateDocumentRequest;

$epistola = new EpistolaClient(
    baseUrl: 'https://epistola.example.com/api',
    identity: new ClientIdentity(nodeId: 'intranet-1', products: ['my-app' => '1.4.0']),
    credentials: new ApiKey($key),
);

$job = $epistola->generation()->generateDocument('acme', new GenerateDocumentRequest(
    namespace: 'acme-corp',
    catalogKey: 'letters',
    templateKey: 'welcome',
    data: ['name' => 'Alex'],
));

$status = $epistola->generation()->getGenerationJobStatus('acme', $job->requestId)->status;
```

When someone is waiting for the document, check that one job as above until it is done. To take in the
results of many, [collect them](#collecting-results).

There is one method per group of operations (`templates()`, `catalogs()`, `environments()`, …), and one
method in it per operation, named as in the contract. Use **named arguments** for models and for optional
parameters.

`nodeId` names this installation of your application. Keep it the same from one run to the next.

## Waiting for one document

With `waitSeconds` (alpha, contract ADR 0017) the server answers when the job has ended, or after that
many seconds, 25 at most. It may answer sooner, and a server that does not know the parameter answers at
once, so pause before asking again. A web request that waits occupies a PHP worker all that time.

```php
$deadline = time() + 120;
$status = $epistola->generation()->getGenerationJobStatus('acme', $job->requestId, waitSeconds: 20)->status;
while (in_array($status, ['pending', 'in-progress'], true) && time() < $deadline) {
    usleep(500_000);
    $status = $epistola->generation()->getGenerationJobStatus('acme', $job->requestId, waitSeconds: 20)->status;
}
```

A job that waits for a form (`awaiting-input`) can take days: do not hold a request for it.
For many documents, collect the results instead.

## Collecting results

Epistola keeps the result of every request until you have taken it. A collector asks for what is waiting
and gives it to your handler, one result at a time. With **cron**, every minute or less often:

```php
$handler = function (#[\SensitiveParameter] GenerationResult $result) use ($epistola): void {
    match ($result->status) {
        'completed' => $epistola->generation()->downloadDocument('acme', $result->documentId)->saveTo("/var/letters/$result->requestId.pdf"),
        default => error_log("$result->requestId: $result->status $result->error"),
    };
};

$epistola->resultCollector('acme', $handler)->drain(maxSeconds: 50);
```

`drain()` returns when nothing is waiting or the time is up, and tells Epistola what you handled.

1. **A result can arrive twice**, for instance when the handler throws: the whole batch then comes again.
   Recognise one by its `requestId`. Above, the same file is simply written again.
2. **Do not let two runs overlap**, or both get the same results. Use the lock your platform has, such as
   `flock` in a crontab.
3. **Keep the `nodeId` the same** from one run to the next.
4. When the handler is slow, ask for less at a time (`batchSize:`, 100 by default). `drain()` finishes a
   batch it has begun, also when that takes longer than `maxSeconds`.

As a **permanent worker**, for results within seconds:

```php
$collector = $epistola->resultCollector('acme', $handler);
pcntl_async_signals(true);
pcntl_signal(SIGTERM, fn () => $collector->stop()); // finishes its batch first
$collector->run(onError: fn (\Throwable $e) => error_log($e->getMessage()), maxSeconds: 3600);
```

`run()` waits longer while there is nothing, up to 30 seconds. What fails is passed to `onError` and tried
again. Several workers can share the work when each has a `nodeId` of its own. Epistola divides the
results among them, and gives the share of one that has not polled for 60 seconds to the others. A worker
that takes longer than that over one batch is such a one, so give it smaller batches. Do not do this with
cron: runs that come and go would keep taking over each other's share.

### Waiting for results (alpha)

With `waitSeconds` (contract ADR 0017) the server holds a poll that finds nothing until there is a result, so
results arrive as soon as they are ready and an idle collector sends a few requests per minute:

```php
$collector->run(onError: $log, maxSeconds: 3600, waitSeconds: 20);
```

- It is off by default, and 25 at most. An HTTP client of your own must wait longer for a response.
- A server that does not support it answers at once, and the collector then backs off as it does without it.
  An authenticated `ping` lists `collect-wait` when the server does.
- `stop()` takes effect when the wait is over, so give the worker longer than `waitSeconds` to stop. It then
  tells the server that it leaves, and the other workers get its share at once.
- **Give every running process a node id of its own.** Two with the same one end each other's waits and are
  given the same results.

### Results that come back to this worker

With several workers, `$collector->routingKeyToMe($key)` gives a `routingKey` for a request whose result
is to come back to this worker. It is known after the first poll.

## Models

- A member you leave out, or set to null, is not sent. On an update it keeps its value:
  `new UpdateConsumerRequest(name: 'Billing')` changes the name only. To remove a value, send an empty
  string or the member's `clear…` flag.
- An enum is a PHP enum. A newer server may send a value this version does not know. It then stays a
  string, so give every `match` a `default`:

  ```php
  $text = match ($status) {
      GenerationJobStatus::Completed => 'Ready',
      GenerationJobStatus::Failed => 'Failed',
      default => 'In progress',
  };
  ```
- Free-form JSON, such as `data`, may be an array or a `\stdClass`. In a response it is always a
  `\stdClass`. Inside your own data, write an empty JSON object as `new \stdClass()`: PHP sends `[]` as an
  empty list.

## Downloads and uploads

A download can be saved, copied to a stream, or read into memory. Each of these throws a
`TransportException` when part of the file is missing, and `saveTo()` never leaves half a file at the path.

```php
$document = $epistola->generation()->downloadDocument('acme', $documentId);
$document->saveTo('/var/letters/welcome.pdf');

header("Content-Type: $document->contentType");
$document->writeTo(fopen('php://output', 'wb')); // straight to the browser
```

An upload is held in memory while it is sent:

```php
$epistola->images()->uploadImage('acme', '~', 'acme-corp', 'letters', $draft, FileUpload::fromPath('logo.png', 'image/png'));
```

## Checking data before asking for a document

```php
$validator = new ServerTemplateDataValidator($epistola, environmentKey: 'production');
foreach ($validator->validate('acme', '~', 'acme-corp', 'letters', 'welcome', $data) as $failure) {
    echo "$failure->path $failure->message\n"; // /customer/email must be a valid email address
}
```

You need not do this first: a generation request checks the data too, and
`ValidationFailure::fromProblem($e)` gives the same list from its refusal. To check without a request,
implement `TemplateDataValidator` with a JSON Schema library of your choice.

## Errors

Everything thrown about a request implements `Epistola\Client\Exception\EpistolaException`:

| Exception | When |
| --- | --- |
| `ProblemDetailException` | Epistola refused the request and says why |
| `ApiException` | an error answer of another form, such as a proxy's; the one above is one too |
| `TransportException` | no complete response; the request may or may not have been carried out |
| `UnexpectedResponseException` | a success that is not what the contract describes |

```php
use Epistola\Client\Contract\KnownProblemSlugs;

try {
    $epistola->generation()->generateDocument('acme', $request);
} catch (ProblemDetailException $e) {
    $message = match ($e->typeSlug) {
        KnownProblemSlugs::TEMPLATE_DATA_INVALID => 'Missing: ' . implode(', ', array_column($e->missingFields, 'path')),
        KnownProblemSlugs::FORBIDDEN => "The key lacks $e->requiredPermission",
        default => $e->getMessage(),
    };
}
```

`$e->isTransient()` tells whether trying again later can help. API keys and request data are kept out of
stack traces, also when your application logs the arguments of every call. `rawBody` is the answer as
received, so mind where you log it.

## Signing in without an API key

**Experimental**, and not for production: Epistola Suite may not accept it yet. `new SelfSignedJwt($consumerId,
$privateKeyPem)` as `credentials:` signs a token for every request. It needs the `openssl` extension.

## Updating without overwriting

An operation that returns an `ETag` or a `Location` has a `…WithHttpInfo` method that returns the headers
too:

```php
$read = $epistola->consumers()->getConsumerWithHttpInfo('acme', 'billing');
$epistola->consumers()->updateConsumer('acme', 'billing', $changes, ifMatch: $read->etag());
```

If someone changed it in between, that is a problem with the type `resource-modified`.

## Your own HTTP client

`PsrTransport` sends requests with Guzzle 7 or 8, Symfony's client, or any other that implements PSR-18:

```php
$http = new \GuzzleHttp\Client(['connect_timeout' => 10, 'timeout' => 300]);
$factory = new \GuzzleHttp\Psr7\HttpFactory();

$epistola = new EpistolaClient($baseUrl, $identity, $credentials, new PsrTransport($http, $factory, $factory));
```

Timeouts are that client's to set, and **Guzzle 7 has none by default**. Give Symfony's `max_redirects: 0`: it
follows redirects otherwise, also of a request that changes something. Leave Guzzle 7's `stream` option off, or a
document that was cut off may go unnoticed.

For another client, such as WordPress' `wp_remote_request`, implement `Epistola\Client\Http\Transport`. Its one
method takes a `Request` and returns a `Response`, and its documentation lists what it must do.

## Development

```bash
make build-php         # from the repository root: generate, analyse and test
make conformance-php   # with EPISTOLA_TRANSPORT=guzzle or symfony: over that HTTP client
```

`php.sh` runs the installed PHP when it is 8.5 or later, and otherwise the official Composer image with
Podman or Docker. `pack.sh <version>` makes the package that a release publishes, and installs it as a test.
