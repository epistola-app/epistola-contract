# Changelog — Epistola PHP Client

All notable changes to the `epistola/client` package are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). This package's
version tracks the Epistola contract version (`info.version` in the OpenAPI spec), so it releases in
lockstep with the other clients. The repository-level [CHANGELOG](../../../../CHANGELOG.md) records
contract changes; this file records changes to the library around the generated code.

## [Unreleased]

### Added

- The first version: every model, every operation, client identity, API keys, problem details as typed exceptions, and `CurlTransport`.
- Uploads (`FileUpload`) and downloads (`Download`), which check that a file arrived whole.
- `ResultCollector`, for cron (`drain()`) and for a permanent worker (`run()`). It acknowledges what was
  handled once, also when it ends, and handles nothing of a batch that was cut off. `run(waitSeconds: 20)`
  lets the server hold a poll until there is a result (alpha, contract ADR 0017).
- `PsrTransport`, for Guzzle 7 and 8, Symfony's client and any other PSR-18 client.
- `SelfSignedJwt` (experimental).
- `ServerTemplateDataValidator`, which asks the server whether data fits a template, and the
  `TemplateDataValidator` interface for a check of your own.
