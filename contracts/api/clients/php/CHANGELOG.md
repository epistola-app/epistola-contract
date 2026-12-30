# Changelog — Epistola PHP Client

All notable changes to the `epistola/client` package are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). This package's
version tracks the Epistola contract version (`info.version` in the OpenAPI spec), so it releases in
lockstep with the other clients. The repository-level [CHANGELOG](../../../../CHANGELOG.md) records
contract changes; this file records changes to the library around the generated code.

## [Unreleased]

### Added

- The first part of the client, not released yet: every model, every operation that sends and receives
  JSON, client identity, API keys, problem details as typed exceptions, and `CurlTransport`.
- Uploads (`FileUpload`) and downloads (`Download`), which check that a file arrived whole.
- `ServerTemplateDataValidator`, which asks the server whether data fits a template, and the
  `TemplateDataValidator` interface for a check of your own.
