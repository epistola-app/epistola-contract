# ADR 0017: A caller can let the server wait for a result

- **Status:** Proposed
- **Date:** 2027-01-01
- **Scope:** API contract (`contracts/api`), contract 2.2 (additive, experimental)
- **Related:** ADR 0011 (completing generation data in a form), ADR 0014 (server features); #168,
  epistola-suite#1610

## Context

Generation is asynchronous. A caller learns that a document is ready in one of two ways:

- **Job status**, `getGenerationJobStatus`: one job, for someone waiting for one document.
- **The collect feed**, `collectGenerationResults`: every result of an application, divided over its
  nodes, with a cursor the caller moves by acknowledging.

Both are asked again and again. That costs requests that say "not yet", and the document is ready some
time before the caller hears of it. With long polling the server holds the answer until there is
something to say.

The two differ in what can go wrong. Reading a job's status changes nothing: two callers waiting for the
same job both get the answer, and a caller that goes away loses nothing. The feed hands out work. Which
node gets a result, and when the cursor moves, depends on what the server believes each node has seen.

## Decision

### 1. Job status takes `waitSeconds`

An optional query parameter, from 0 to 25, marked `x-experimental`.

- The server answers as soon as the job is `completed`, `failed` or `cancelled`, and otherwise after
  `waitSeconds`, with the same 200 and the status at that moment. A wait that ran out is not an error.
- `awaiting-input` does not end the wait, as the job has not ended. A caller should not wait for it: a
  person may take days.
- The checks come first: a missing job, permission or valid value is answered at once.
- **The server may always answer sooner.** That covers a busy server, one that is stopping, and one
  that does not know the parameter. A caller that pauses before asking again, as it does today, is
  correct with all three, and needs no check of its own.
- `ping` lists `job-status-wait` (ADR 0014), for a caller that wants to ask less often only where the
  server waits.

**Why 25 and not 30.** The Kotlin client waits 30 seconds for a response by default, and so do many
proxies. At 30, the answer and the timeout come at the same moment. Every allowed value works with the
default settings of every client here. The maximum can be raised later; lowering it would break callers.

**Why not `Prefer: wait=20`** (RFC 7240). It is the standard header for this. The generated clients would
take it as free text, so each caller would have to compose it, and the contract could state the range only
as a text pattern.

**Why not events from the server or a webhook.** Both reach further than waiting for one job, and are
discussed in [event-system.md](../../contracts/api/docs/event-system.md). This one needs no new operation,
no address the server can call, and no connection that outlives one answer.

### 2. The collect feed does not take it yet

Holding a collect request open makes an existing weakness more likely to be hit. `acknowledgeUpTo` is one
number, while the cursors are kept per partition. The server must work out which results the number
covers, from what it last handed to that node. It can be wrong when a node has more than one request open:

- **Two processes with the same `X-EP-Node-Id`.** Each acknowledges what the other was given. The
  clients use the host name by default, so two processes on one machine share it.
- **A connection that broke without the server noticing.** The node asks again while the server still
  holds the first request and answers that one. Today such a request lasts milliseconds.

We modelled the protocol: several nodes, requests and answers lost, nodes that stop, and partitions that
move. These are the runs, out of 100,000, in which a result was never handled by any node:

| | The server before epistola-suite#1717 | With epistola-suite#1717 | With a batch token |
| --- | --- | --- | --- |
| Short requests, two nodes | 9,736 | 0 | 0 |
| Short requests, one node id shared | 7,231 | 4 | 0 |
| Held requests, two nodes | 7,910 | 3 | 0 |
| Held requests, one node id shared | 5,378 | 10 | 0 |

The model provokes failures on purpose, so the numbers compare designs and do not predict how often a
result is lost in practice. It is not a test of the server itself.

So the feed follows in this order:

1. The server moves only the cursors of partitions whose results it handed out (epistola-suite#1717),
   and the contract says that a caller acknowledges the last result it handled.
2. **A batch token**: an opaque, optional value in the `_meta` line that the caller returns with its
   acknowledgement. It names the batch, so the server need not work out which one is meant.
3. `waitSeconds` on the feed, only for a request that takes part in the token.

Each step is a change of its own. Until then **every running process needs a node id of its own**.

## What a server has to do

The contract leaves the means free. These are the properties to test:

- **No missed ending.** A job that ends between the server's reading it and its starting to wait is
  noticed: register first, then read, then wait.
- **The signal is a hint.** When the wait is over, for whatever reason, the server reads the job again
  and answers what it then reads.
- **A waiting request holds no database connection**, and the number of waiting requests has a limit, in
  total and per caller. Above it the server answers at once instead of refusing.
- **Stopping the server** answers the waiting requests first, so that none is cut off.
- **Measurements keep the wait apart** from the time the server worked, or every waiting request looks
  like a slow one.

## Consequences

- Someone waiting for one document asks once per 20 seconds or so instead of twice per second, and has
  the answer as soon as the server notices.
- Clients take one more parameter on `getGenerationJobStatus`. In Java, which has no optional
  parameters, existing calls must pass `null` to compile.
- `DocumentGenerator` in the Java client does not wait this way while it is experimental. It keeps asking
  every half second, which works with every server.
- The conformance suite can hold an answer (`delayMs`), and one scenario checks that every client sends
  the parameter and waits for the answer.
- An application with many results keeps using the feed, and gains nothing yet.
