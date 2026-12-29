# ADR 0014: A server says which features it supports

- **Status:** Proposed
- **Date:** 2026-12-24
- **Scope:** API contract (`contracts/api`), contract 2.x (additive)
- **Related:** ADR 0011 (completing generation data in a form)

## Context

The contract is released ahead of Epistola Suite, which may not implement every part of it. An
operation a server lacks answers 501 `operation-not-implemented`. A request *member* it lacks is
ignored, and the answer looks like any other, so the caller cannot tell.

Echoing the member in the response, as `interactive` is, tells the caller afterwards. That is too
late for a user interface deciding whether to show a button, and a response that is a file has
nowhere to echo it.

`ping` already reports `serverVersion` and `apiVersion`. Neither answers it: the first makes every
caller keep a table of Suite versions, and a server may support a contract version without its
experimental parts.

## Options

1. **A response header per feature.** Only after the request, and read differently in each client.
2. **A new operation**, `getServerFeatures`. One more call, for what belongs with the versions `ping`
   returns, which clients already call at startup.
3. **A list in `ping`**, next to the versions.

## Decision

Option 3. `PongDetailsDto` gains an optional `features`, a list of `ServerFeature`.

- **What gets a name**: a feature a server may lack *without refusing the request*. An operation needs
  none, its 501 says so. The first is `interactive-generation`.
- **A closed enum in the contract**, so every client has a constant for each name. Clients already read
  an enum value they do not know without failing, so a later name does not break an older client.
- **Absent and empty mean the same**: do not rely on any. A server from before the list and one that
  supports nothing need no different handling, and not every client can tell them apart.
- **Only when authenticated**, as all of `details`: what a server runs is not for an anonymous probe.
- **The server's support, not the tenant's permission.** `ping` names no tenant. A feature that is off
  for one is refused where it is used, as `interactive-generation-unavailable` is.
- **A name stays** within a major version, also when its feature stops being experimental, so a caller's
  check keeps working.

## Consequences

- A new request member whose effect a caller must rely on gets a name here in the same change.
  Echoing it in the response stays useful where one request can differ from the next.
- `context` on a generation request came before this list and has no name. A result without `context`
  shows that the server ignored it.
- Until Suite reports `features`, a caller sees none, including for a feature Suite does have.
- Two conformance scenarios hold every client to it: a list with a name it does not know, and a server
  without the list.
