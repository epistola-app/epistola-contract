# Epistola PHP Client

PHP client for the [Epistola](https://github.com/epistola-app/epistola-contract) document generation
API, generated from the Epistola OpenAPI contract.

> **Being built, not released yet.** Collecting results, self-signed JWT and an adapter for PSR-18 clients
> are still to come. The design and what is left are in
> [ADR 0016](../../../../docs/adr/0016-php-client.md).

- **No packages.** It needs PHP 8.5 and the `json` and `zlib` extensions, so it cannot clash with what the
  application it runs in ships.
- **Your HTTP client or PHP's own.** It sends requests with the `curl` extension, or through a small
  interface you implement.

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

There is one method per group of operations (`templates()`, `catalogs()`, `environments()`, …), and one
method in it per operation, named as in the contract. Use **named arguments** for models and for optional
parameters.

`nodeId` names this installation of your application. Keep it the same from one run to the next.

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

## Updating without overwriting

An operation that returns an `ETag` or a `Location` has a `…WithHttpInfo` method that returns the headers
too:

```php
$read = $epistola->consumers()->getConsumerWithHttpInfo('acme', 'billing');
$epistola->consumers()->updateConsumer('acme', 'billing', $changes, ifMatch: $read->etag());
```

If someone changed it in between, that is a problem with the type `resource-modified`.

## Your own HTTP client

Implement `Epistola\Client\Http\Transport`, whose one method takes a `Request` and returns a `Response`, and
pass it as `transport:`. Its documentation lists what an implementation must do.

## Development

```bash
make build-php         # from the repository root: generate, analyse and test
make conformance-php
```

`php.sh` runs the installed PHP when it is 8.5 or later, and otherwise the official Composer image with
Podman or Docker.
