# ADR 0017: A caller can let the server wait for a result

- **Status:** Proposed
- **Date:** 2027-01-01
- **Scope:** API contract (`contracts/api`), contract 2.2 (additive, experimental)
- **Related:** ADR 0011 (completing generation data in a form), ADR 0014 (server features); #168, #170,
  epistola-suite#1610, epistola-suite#1717

## Context

Generation is asynchronous. A caller learns that a document is ready in one of two ways:

- **The collect feed**, `collectGenerationResults`: a queue with every result of an application, divided
  over its nodes, with cursors that move when a node acknowledges.
- **Job status**, `getGenerationJobStatus`: one job, for someone waiting for one document.

Both are asked again and again. That costs requests that find nothing, and a result lies ready until the
next one: up to 30 seconds in the feed, after a quiet period. With long polling the server holds the
request until there is something to say, and then answers it with that.

Reading a job's status changes nothing: two callers waiting for the same job both get the answer, and one
that goes away loses nothing. The feed hands out work, to several nodes of the application, from several
pods of the server, while both come and go. That is where this can go wrong.

**What can go wrong in the feed.** `acknowledgeUpTo` is one number, while the server keeps a cursor per
partition. It has to work out which results the number covers from what it last handed to that node, and
cannot when a node has more than one request open:

- Two processes with the same `X-EP-Node-Id`, each acknowledging what the other was given. Most clients
  use the host name by default, so two processes on one machine share it.
- A connection that broke without the server noticing. The node asks again while the server still holds
  the first request. Without waiting such a request lasts milliseconds; with it, seconds.

## Decision

Three optional members for the feed and one parameter for job status, all `x-experimental`. Without them
nothing changes.

### 1. `waitSeconds` on the feed

From 0 to 25. The server applies the acknowledgement, and answers at once when there are results for the
node. Otherwise it holds the request until there is one, and answers with it, or with the meta line only
when the time is up.

- **The answer is the data, not a signal to collect.** A signal would cost a round trip per result and
  solve nothing: the request that follows can lose its answer as well.
- **One waiting request per node.** A newer request ends the older one, which is answered with the meta
  line only. This is how a client ends a wait, without having to break off a request, which not every HTTP
  client can.
- **Partitions are those of the moment of the answer.** They can move while a request waits.
- **Waiting is not a sign of life.** The idle timeout counts from the arrival of the request. A pod that is
  killed while it waits would otherwise keep its partitions for 25 seconds more.

### 2. `batchToken`

The meta line names the batch with an opaque token, and the client sends it back with `acknowledgeUpTo`. The
acknowledgement covers results of that batch and nothing else, whichever request or pod it arrives at, and
in whatever order. The server need not remember what it handed out.

Clients keep sending `acknowledgeUpTo`, so a pod of an older version can serve the same client during an
upgrade. A token the server cannot read makes it ignore the acknowledgement: results come again, which a
handler must be able to take already.

### 3. `leaving`

A node that stops says so, with its last acknowledgement. Its partitions go to the other nodes at once.
Without it they wait for the idle timeout of 60 seconds, so every deployment of an application, where all
nodes are replaced, holds up part of its results for that long. After a crash it still takes 60 seconds.

### 4. `waitSeconds` on job status

The same range. The server answers as soon as the job is `completed`, `failed` or `cancelled`, and otherwise
after that time, with the same 200 and the status at that moment. `awaiting-input` does not end the wait, as
the job has not ended; a caller should not wait for it, as a person may take days.

### For both

- **The server may always answer sooner.** That covers a busy server, one that is stopping, and one that
  does not know the member. A client never counts on the wait: after an empty answer that came soon it backs
  off as it does without waiting.
- **The checks come first**: a missing job, permission or valid value is answered at once.
- `ping` lists `collect-wait` (`waitSeconds`, `batchToken` and `leaving` together) and `job-status-wait`
  (ADR 0014).

**Why 25 and not 30.** The Kotlin client waits 30 seconds for a response by default, and so do some
proxies. At 30, the answer and the timeout come at the same moment. Every allowed value works with the
default settings of every client here. The maximum can be raised later; lowering it would break callers.

## Scaling

**The server.** Nothing a request needs lives in a pod: cursors and nodes are in the database, and the token
carries the rest. Any pod can take any request, so no session affinity is needed. A new pod gets its share of
the waiting requests within 25 seconds, as none lasts longer.

**The application.** A node that joins takes over partitions while the node that had them may still be
handling their results. They are then delivered twice. That is so without waiting too, and is why delivery
is *at least once*: what was handled has to be recorded where every node can see it, not in memory. The
feed has a fixed number of partitions, 64 in Epistola Suite. More nodes than that get nothing to do.

We modelled the protocol with every step of a request committing on its own, so that requests on several pods
interleave, and with nodes that join, stop, crash and time out at any moment. These are the runs in which a
result was never handled by any node, out of 60,000:

| | Before epistola-suite#1717 | With it | Mixed server versions | Batch token |
| --- | --- | --- | --- | --- |
| Every process its own node id | 6,738 | 0 | 0 | 0 |
| Two processes share a node id | 3,102 | 15 | 12 | 0 |

The model provokes failures on purpose, so the numbers compare designs and do not predict how often a result
is lost in practice. It is not a test of the server itself. Without the token, **every running process needs a
node id of its own**; with it, sharing one costs duplicates and shorter waits, and no results.

## In the clients

Every `ResultCollector` takes `waitSeconds`, off by default while this is experimental. It returns the token
whenever the server gives one, also when it does not wait.

- An empty answer that took at least half the time asked for was a wait, and the next poll follows at once.
  After one that came sooner it backs off, by half the interval to all of it at random: a server that stops
  answers all its waiting requests together, and they must not all return together.
- After results it pauses as before. Results that arrive meanwhile come as one batch.
- `stop()` sends `leaving` at once when the server may be holding a request, and drops what that request still
  brings. When a batch is being handled, it is finished first and acknowledged in the same message.
- PHP has one thread, and acts when its request is answered. Its `stop()` takes up to `waitSeconds`.

`DocumentGenerator` in the Java client does not wait while this is experimental. It keeps asking every half
second, which works with every server.

## What a server has to do

The contract leaves the means free. These are the properties to test, with two pods:

- **No missed result.** One that arrives between the server's reading and its starting to wait is noticed:
  register first, then read, then wait.
- **The signal is a hint.** When the wait is over, for whatever reason, the server determines the node's
  partitions, reads, and answers what it then reads.
- **A waiting request holds no database connection**, and the number of them has a limit, in total and per
  caller. Above it the server answers at once instead of refusing.
- **A waiting request does not bring a node back** that has left in the meantime.
- **Stopping a pod** answers its waiting requests first, so that none is cut off.
- **Measurements keep the wait apart** from the time the server worked, or every waiting request looks like
  a slow one.

## Alternatives

- **A stream**: keep the connection open and add lines as documents finish. When the queue is empty it is no
  faster, and it saves one round trip per batch when it is not. In return, acknowledgements need a request of
  their own, the server has to limit what is unacknowledged and to stop midway when partitions move, and
  proxies and compression can hold lines back. It needs the batch token just the same, so this is a step
  towards it if measurements ask for one.
- **`Prefer: wait=20`** (RFC 7240). The standard header for this. The generated clients would take it as free
  text, so each caller would have to compose it, and some proxies remove headers they do not know.
- **A webhook, or events from the server.** They reach further than results and are discussed in
  [event-system.md](../../contracts/api/docs/event-system.md). A webhook needs an address the server can call.
- **Only one member, `waitSeconds`.** Waiting makes overlapping requests of one node common, which is what the
  token is for.

## Consequences

- A result reaches an idle application as soon as the server notices it, instead of after up to 30 seconds,
  with about three requests per node per minute.
- In Java, which has no optional parameters, existing calls of `getGenerationJobStatus` must pass `null` to
  compile.
- The conformance suite can hold an answer, and ends a held one when the next request arrives. Six scenarios
  hold every client to the rules above.
