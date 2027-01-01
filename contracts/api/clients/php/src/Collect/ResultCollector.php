<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Collect;

use Epistola\Client\Contract\ContractMediaTypes;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\EpistolaException;
use Epistola\Client\Exception\UnexpectedResponseException;
use Epistola\Client\Http\Response;
use Epistola\Client\Internal\ApiClient;
use Epistola\Client\Internal\Json;
use Epistola\Client\Internal\PollBackoff;
use Epistola\Client\Model\CollectMeta;
use Epistola\Client\Model\CollectRequest;
use Epistola\Client\Model\GenerationResult;
use Epistola\Client\Model\PartitionAssignment;

/**
 * Collects the results of generation requests and gives them to a handler, one by one.
 *
 *     // From cron, every minute:
 *     $epistola->resultCollector('acme', $handler)->drain(maxSeconds: 50);
 *
 *     // As a permanent worker:
 *     $epistola->resultCollector('acme', $handler)->run(onError: $log);
 *
 * The server remembers what was acknowledged, so a collector need not stay alive between polls. A batch
 * is acknowledged when the handler has taken all of it, with the next poll. When the handler throws, the
 * whole batch comes again. **A result can therefore arrive twice**: recognise one by its `requestId`.
 *
 * Let one collector run at a time. Two at once under the same node id are given the same results.
 */
final class ResultCollector
{
    /** The partitions this node has, from the last poll; null before the first. */
    public private(set) ?PartitionAssignment $partitionAssignment = null;

    /** What was handled and the server does not know yet. */
    private ?int $unacknowledged = null;

    /** The token of the batch `$unacknowledged` is from, when the server gave one. */
    private ?string $batchToken = null;

    private bool $collecting = false;

    private bool $running = false;

    private bool $stopRequested = false;

    /**
     * @internal Get this from {@see EpistolaClient::resultCollector()}.
     *
     * @param \Closure(GenerationResult): mixed $handler
     */
    public function __construct(
        private readonly ApiClient $client,
        private readonly string $tenantKey,
        private readonly \Closure $handler,
        private readonly int $batchSize,
    ) {
        if ($batchSize < 1 || $batchSize > 10_000) {
            throw new \InvalidArgumentException('The batch size is between 1 and 10000');
        }
    }

    /**
     * Polls once, and hands over what came. Acknowledges what the poll before it gave. After your last
     * poll, call {@see acknowledge()}: otherwise the next collector is given the last batch again.
     *
     * @throws EpistolaException when the poll failed. Nothing of it was handled
     */
    public function collectOnce(): CollectResult
    {
        return $this->collect(0);
    }

    private function collect(int $waitSeconds): CollectResult
    {
        if ($this->collecting) {
            throw new \LogicException('The handler must not poll itself');
        }
        $this->collecting = true;
        try {
            // Read whole, and only then handled: a batch that was cut off is not one.
            [$results, $meta] = $this->read($this->poll($this->batchSize, $waitSeconds));
            // Not before this point. When the poll failed, the server may not have the acknowledgement.
            $this->unacknowledged = $this->batchToken = null;
            $this->partitionAssignment = $meta->partitions;
            foreach ($results as $result) {
                ($this->handler)($result);
            }
            if ($results !== []) {
                $this->unacknowledged = max(array_map(static fn (GenerationResult $result): int => $result->sequence, $results));
                $this->batchToken = $meta->batchToken;
            }

            return new CollectResult(count($results), $meta->hasMore);
        } finally {
            $this->collecting = false;
        }
    }

    /**
     * Tells the server what was handled, if it does not know yet. It has to ask for a result to do so. That
     * one is not handled, and comes with the next poll.
     *
     * @throws EpistolaException when the server could not be told
     */
    public function acknowledge(): void
    {
        if ($this->unacknowledged !== null) {
            $this->poll(1);
            $this->unacknowledged = $this->batchToken = null;
        }
    }

    /**
     * Tells the server that this node stops collecting, and what was handled. A server that does not know
     * `leaving` may answer with a result. It is not handled, and comes again.
     */
    private function leave(): void
    {
        $this->poll(1, leaving: true);
        $this->unacknowledged = $this->batchToken = null;
    }

    /**
     * Collects until nothing is waiting or the time is up, and acknowledges all of it. For a scheduled job.
     *
     * The time is checked between batches, so a batch that is under way is finished. When the handler is
     * slow, use a smaller batch.
     *
     * @return int how many results were handled
     *
     * @throws EpistolaException when a poll failed
     */
    public function drain(float $maxSeconds): int
    {
        $end = self::now() + $maxSeconds;
        $total = 0;
        do {
            $count = $this->collectOnce()->count;
            $total += $count;
            // An empty poll has acknowledged the one before it, so then there is nothing left to do.
        } while ($count > 0 && self::now() < $end);
        $this->acknowledge();

        return $total;
    }

    /**
     * Collects until {@see stop()} is called or the time is up, waiting longer while there is nothing. For
     * a permanent worker.
     *
     * A poll or a handler that fails is passed to `$onError`, and tried again after a while. To give up
     * instead, call {@see stop()} there, or throw.
     *
     * @param callable(\Throwable): mixed $onError
     * @param float|null $maxSeconds ends by itself after this long, for a worker that is restarted regularly
     * @param int $minIntervalMs the wait while results are coming in, and the shortest while they are not
     * @param int $maxIntervalMs the longest wait. Keep it well under 60 seconds: a node that does not poll
     *     for that long loses its partitions to the others
     * @param float $backoffMultiplier how much longer each wait is than the one before it
     * @param int $waitSeconds lets the server hold a poll that finds nothing until there is a result, for at
     *     most this many seconds, 25 at most (alpha, contract ADR 0017). A result then arrives as soon as it
     *     is ready, with far fewer polls. With a server that does not wait, the intervals above apply. When
     *     the worker stops, the other nodes get its partitions at once. {@see stop()} takes effect when the
     *     wait is over, so give the worker longer than this to stop. Every worker needs a node id of its
     *     own: two with the same one end each other's waits
     */
    public function run(callable $onError, ?float $maxSeconds = null, int $minIntervalMs = 1_000, int $maxIntervalMs = 30_000, float $backoffMultiplier = 3.0, int $waitSeconds = 0): void
    {
        if ($waitSeconds < 0 || $waitSeconds > 25) {
            throw new \InvalidArgumentException('The wait is between 0 and 25 seconds');
        }
        if ($this->running) {
            throw new \LogicException('This collector is running already');
        }
        $backoff = new PollBackoff($minIntervalMs, $maxIntervalMs, $backoffMultiplier);
        $end = $maxSeconds === null ? INF : self::now() + $maxSeconds;
        $interval = $minIntervalMs;
        $this->running = true;
        try {
            while (!$this->stopRequested) {
                $jitter = 0;
                try {
                    $asked = self::now();
                    $wait = (int) min($waitSeconds, max(0, floor($end - $asked)));
                    $result = $this->collect($wait);
                    if ($wait > 0 && $result->count === 0 && !$result->hasMore) {
                        // Half the time asked for counts as a wait: a server may wait shorter.
                        if ((self::now() - $asked) * 2 >= $wait) {
                            $interval = $minIntervalMs;
                            continue;
                        }
                        $interval = $backoff->afterNothing($interval);
                        // A server that stops answers all its waiting requests at once, so they must not
                        // all come back at once.
                        $jitter = -random_int(0, intdiv($interval, 2));
                    } else {
                        $interval = $backoff->after($result, $interval);
                    }
                } catch (\Throwable $e) {
                    $onError($e);
                    // So that many workers do not return together when a server is back.
                    $jitter = random_int(0, intdiv($interval, 2) + 1);
                    $interval = $backoff->afterNothing($interval);
                }
                $this->wait(($interval + $jitter) / 1000, $end);
                if (self::now() >= $end) {
                    break;
                }
            }
            try {
                $waitSeconds > 0 ? $this->leave() : $this->acknowledge();
            } catch (EpistolaException $e) {
                $onError($e);
            }
        } finally {
            $this->running = false;
            $this->stopRequested = false;
        }
    }

    /**
     * Ends {@see run()} after the batch it is handling. Call it from the handler, or from a signal handler.
     * When nothing runs yet, the next `run()` ends before it polls, so a signal that comes early counts too.
     */
    public function stop(): void
    {
        $this->stopRequested = true;
    }

    /**
     * The partition the server puts a routing key in; null before the first poll, or when the server
     * assigns partitions in a way this client does not know.
     */
    public function partitionFor(string $routingKey): ?int
    {
        return $this->routing()?->partitionFor($routingKey);
    }

    /** Whether the result of a request with this routing key comes to this node. */
    public function isMyPartition(string $routingKey): bool
    {
        return $this->routing()?->isMine($routingKey) ?? false;
    }

    /**
     * A routing key whose result comes to this node: the key itself when it does already, and otherwise
     * the key with a number before it. Null when that cannot be told, as for {@see partitionFor()}.
     */
    public function routingKeyToMe(string $key): ?string
    {
        return $this->routing()?->routingKeyToMe($key);
    }

    private function routing(): ?PartitionRouting
    {
        return $this->partitionAssignment === null ? null : PartitionRouting::of($this->partitionAssignment);
    }

    private function poll(int $limit, int $waitSeconds = 0, bool $leaving = false): Response
    {
        return $this->client->send(
            'collectGenerationResults',
            'POST',
            '/tenants/{tenantKey}/generation/collect',
            ContractMediaTypes::VENDOR_NDJSON . ', application/problem+json',
            path: ['tenantKey' => $this->tenantKey],
            headers: ['Accept-Encoding' => 'gzip'],
            // Without `acknowledgeUpTo` the server goes on from what it knows. It is sent once: a repeated
            // one can reach partitions that have come from another node since (epistola-suite#1610).
            body: new CollectRequest(
                acknowledgeUpTo: $this->unacknowledged,
                limit: $limit,
                waitSeconds: $waitSeconds > 0 ? $waitSeconds : null,
                batchToken: $this->batchToken,
                leaving: $leaving ? true : null,
            ),
            contentType: ContractMediaTypes::VENDOR_JSON,
        );
    }

    /** @return array{list<GenerationResult>, CollectMeta} */
    private function read(Response $response): array
    {
        $content = $response->contents();
        // By its first bytes, because some HTTP clients decompress by themselves and leave the header.
        if (str_starts_with($content, "\x1f\x8b")) {
            $content = @gzdecode($content);
            if ($content === false) {
                throw new UnexpectedResponseException('The results were cut off, or are not gzip');
            }
        }

        $results = [];
        foreach (explode("\n", $content) as $line) {
            if (trim($line) === '') {
                continue;
            }
            try {
                $json = Json::decode($line);
                if (!$json instanceof \stdClass) {
                    throw new \UnexpectedValueException('a line is not a JSON object');
                }
                if (($json->_meta ?? null) === true) {
                    return [$results, CollectMeta::fromJson($json)];
                }
                $results[] = GenerationResult::fromJson($json);
            } catch (\JsonException | \TypeError | \UnexpectedValueException $e) {
                throw UnexpectedResponseException::because('collectGenerationResults', $e);
            }
        }

        throw new UnexpectedResponseException('The results were cut off: the line that ends them is missing');
    }

    private function wait(float $seconds, float $end): void
    {
        $until = min(self::now() + $seconds, $end);
        // In short turns, so that stop() from a signal handler takes effect soon.
        while (!$this->stopRequested && ($left = $until - self::now()) > 0) {
            usleep((int) ceil(min($left, 0.1) * 1_000_000));
        }
    }

    /** In seconds. Not the time of day, which can be set back. */
    private static function now(): float
    {
        return hrtime(true) / 1e9;
    }
}
