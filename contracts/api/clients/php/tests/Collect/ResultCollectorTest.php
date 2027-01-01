<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Collect;

use Epistola\Client\Collect\ResultCollector;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ApiException;
use Epistola\Client\Exception\EpistolaException;
use Epistola\Client\Exception\TransportException;
use Epistola\Client\Exception\UnexpectedResponseException;
use Epistola\Client\Http\Response;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Model\GenerationResult;
use Epistola\Client\Tests\Support\ScriptedTransport;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestWith;
use PHPUnit\Framework\TestCase;

final class ResultCollectorTest extends TestCase
{
    private const string META = '{"_meta":true,"hasMore":false,"lastSequence":null,"resultCount":0,"partitions":{"total":8,"mine":[0,3],"hash":"murmur3"}}';

    /** @var list<int> */
    private array $handled = [];

    public function testDrainEndsWhenNothingIsWaitingAndAllOfItIsAcknowledged(): void
    {
        $transport = new ScriptedTransport(self::batch(1, 2), self::batch(3), self::batch());

        self::assertSame(3, $this->collector($transport)->drain(maxSeconds: 60));
        self::assertSame([1, 2, 3], $this->handled);
        self::assertSame(['{"limit":100}', '{"acknowledgeUpTo":2,"limit":100}', '{"acknowledgeUpTo":3,"limit":100}'], $transport->bodies);
    }

    public function testDrainAcknowledgesWhenTheTimeIsUpWithoutHandlingMore(): void
    {
        $transport = new ScriptedTransport(self::batch(1, 2), self::batch(3));

        self::assertSame(2, $this->collector($transport)->drain(maxSeconds: 0));
        self::assertSame([1, 2], $this->handled);
        self::assertSame(['{"limit":100}', '{"acknowledgeUpTo":2,"limit":1}'], $transport->bodies);
    }

    public function testAcknowledgesOnceAndTheHighest(): void
    {
        $transport = new ScriptedTransport(self::batch(9, 4), self::batch(), self::batch());
        $collector = $this->collector($transport);
        $collector->collectOnce();
        $collector->collectOnce();
        $collector->collectOnce();
        $collector->acknowledge();

        self::assertSame(['{"limit":100}', '{"acknowledgeUpTo":9,"limit":100}', '{"limit":100}'], $transport->bodies);
    }

    #[DataProvider('failures')]
    public function testAFailedPollHandlesNothingAndTheNextAcknowledgesAgain(Response|TransportException $failure): void
    {
        $transport = new ScriptedTransport(self::batch(1), $failure, self::batch());
        $collector = $this->collector($transport);
        $collector->collectOnce();
        try {
            $collector->collectOnce();
            self::fail('no exception');
        } catch (EpistolaException) {
            self::assertSame([1], $this->handled);
        }
        $collector->collectOnce();

        self::assertSame($transport->bodies[1], $transport->bodies[2]);
        self::assertSame('{"acknowledgeUpTo":1,"limit":100}', $transport->bodies[2]);
    }

    /** @return iterable<string, array{Response|TransportException}> */
    public static function failures(): iterable
    {
        yield 'no response' => [new TransportException('gone')];
        yield 'an error' => [Response::fromString(503, [], '')];
        yield 'cut off between lines' => [Response::fromString(200, [], self::line(5) . "\n")];
        yield 'cut off in a line' => [Response::fromString(200, [], self::line(5) . "\n" . substr(self::META, 0, 40))];
        yield 'nothing at all' => [Response::fromString(200, [], '')];
        yield 'gzip that was cut off' => [Response::fromString(200, [], substr((string) gzencode(self::line(5) . "\n" . self::META), 0, -30))];
        yield 'a result that lacks a member' => [Response::fromString(200, [], self::line(5) . "\n{\"sequence\":6}\n" . self::META)];
        yield 'a line that is no object' => [Response::fromString(200, [], "[]\n" . self::META)];
    }

    public function testAHandlerThatThrowsGetsTheWholeBatchAgain(): void
    {
        $transport = new ScriptedTransport(self::batch(1, 2, 3), self::batch(1, 2, 3), self::batch());
        $fail = true;
        $collector = $this->client($transport)->resultCollector('acme', function (GenerationResult $result) use (&$fail): void {
            $this->handled[] = $result->sequence;
            // @phpstan-ignore booleanAnd.leftAlwaysTrue (it is changed below)
            if ($fail && $result->sequence === 2) {
                throw new \RuntimeException('full disk');
            }
        });
        try {
            $collector->collectOnce();
            self::fail('no exception');
        } catch (\RuntimeException $e) {
            self::assertSame('full disk', $e->getMessage());
        }
        $collector->acknowledge();
        $fail = false;
        $collector->drain(60);

        self::assertSame([1, 2, 1, 2, 3], $this->handled);
        self::assertSame(['{"limit":100}', '{"limit":100}', '{"acknowledgeUpTo":3,"limit":100}'], $transport->bodies);
    }

    #[TestWith([true])]
    #[TestWith([false])]
    public function testReadsABatchCompressedOrNotWhateverTheHeaderSays(bool $compressed): void
    {
        $body = self::line(1) . "\r\n\n" . self::META . "\n";
        $transport = new ScriptedTransport(Response::fromString(200, ['Content-Encoding' => 'gzip'], $compressed ? (string) gzencode($body) : $body));

        self::assertSame(1, $this->collector($transport)->collectOnce()->count);
    }

    public function testRunCarriesOnAfterAnErrorAndAcknowledgesWhenItIsStopped(): void
    {
        $transport = new ScriptedTransport(new TransportException('gone'), self::batch(1), self::batch(2), self::batch(3));
        $collector = $this->collector($transport, stopAt: 2);
        $errors = [];
        $collector->run(function (\Throwable $e) use (&$errors): void {
            $errors[] = $e->getMessage();
        }, minIntervalMs: 1, maxIntervalMs: 2);

        self::assertSame(['gone'], $errors);
        self::assertSame([1, 2], $this->handled);
        self::assertSame('{"acknowledgeUpTo":2,"limit":1}', $transport->bodies[3]);
    }

    /** A signal can come between installing its handler and `run()`. */
    public function testAStopThatComesBeforeRunCounts(): void
    {
        $transport = new ScriptedTransport(self::batch(1), self::batch());
        $collector = $this->collector($transport, stopAt: 1);
        $collector->stop();
        $collector->run(fn (\Throwable $e) => throw $e);
        self::assertSame([], $transport->bodies);

        // It was for that run only.
        $collector->run(fn (\Throwable $e) => throw $e);
        self::assertSame([1], $this->handled);
    }

    public function testRunReportsAnAcknowledgementThatFails(): void
    {
        $errors = [];
        $this->collector(new ScriptedTransport(self::batch(1), Response::fromString(503, [], '')), stopAt: 1)->run(function (\Throwable $e) use (&$errors): void {
            $errors[] = $e::class;
        });

        self::assertSame([ApiException::class], $errors);
    }

    public function testRunEndsWhenItsTimeIsUpAlsoWhileItWaits(): void
    {
        $start = hrtime(true);
        $this->collector(new ScriptedTransport(self::batch()))->run(fn (\Throwable $e) => throw $e, maxSeconds: 0.2, minIntervalMs: 30_000);

        self::assertEqualsWithDelta(0.2, (hrtime(true) - $start) / 1e9, 0.5);
    }

    public function testAWaitingRunAsksForNoMoreThanTheTimeLeftAndSaysThatItLeaves(): void
    {
        $transport = new ScriptedTransport(self::batch(1), self::batch());
        $this->collector($transport, stopAt: 1)->run(static fn (\Throwable $e) => throw $e, maxSeconds: 10.9, waitSeconds: 25);

        self::assertSame(['{"limit":100,"waitSeconds":10}', '{"acknowledgeUpTo":1,"limit":1,"leaving":true}'], $transport->bodies);
    }

    #[TestWith([-1])]
    #[TestWith([26])]
    public function testRefusesAWaitTheContractDoesNotAllow(int $seconds): void
    {
        $this->expectException(\InvalidArgumentException::class);
        $this->collector(new ScriptedTransport())->run(static fn () => null, waitSeconds: $seconds);
    }

    public function testAHandlerCannotPoll(): void
    {
        $collector = null;
        $collector = $this->client(new ScriptedTransport(self::batch(1)))->resultCollector('acme', function () use (&$collector): void {
            self::assertInstanceOf(ResultCollector::class, $collector);
            $collector->collectOnce();
        });

        $this->expectException(\LogicException::class);
        $collector->collectOnce();
    }

    #[TestWith([0])]
    #[TestWith([10_001])]
    public function testRefusesABatchTheContractDoesNotAllow(int $size): void
    {
        $this->expectException(\InvalidArgumentException::class);
        $this->client(new ScriptedTransport())->resultCollector('acme', fn () => null, $size);
    }

    /** What the server would send twice is in no message and no trace. */
    public function testABatchThatCannotBeReadIsNotInTheException(): void
    {
        ini_set('zend.exception_ignore_args', '0');
        try {
            foreach (['{"personal-data', '{"sequence":1,"requestId":["personal-data"]}'] as $line) {
                try {
                    $this->collector(new ScriptedTransport(Response::fromString(200, [], $line)))->collectOnce();
                    self::fail('no exception');
                } catch (UnexpectedResponseException $e) {
                    self::assertNull($e->getPrevious());
                    self::assertStringNotContainsString('personal-data', $e->getMessage());
                    foreach ($e->getTrace() as $frame) {
                        $class = $frame['class'] ?? '';
                        if (str_starts_with($class, 'Epistola\\Client\\') && !str_contains($class, '\\Tests\\')) {
                            self::assertStringNotContainsString('personal-data', print_r($frame['args'] ?? self::fail('no arguments'), true));
                        }
                    }
                }
            }
        } finally {
            ini_set('zend.exception_ignore_args', '1');
        }
    }

    public function testRoutingIsUnknownUntilTheServerTellsAndForAHashItDoesNotKnow(): void
    {
        $collector = $this->collector(new ScriptedTransport(self::batch(), Response::fromString(200, [], str_replace('murmur3', 'xxhash32', self::META))));
        self::assertNull($collector->partitionFor('order-42'));
        self::assertFalse($collector->isMyPartition('order-42'));

        $collector->collectOnce();
        self::assertSame(6, $collector->partitionFor('order-42'));
        self::assertSame('0:order-42', $collector->routingKeyToMe('order-42'));
        self::assertTrue($collector->isMyPartition('0:order-42'));

        $collector->collectOnce();
        self::assertNull($collector->routingKeyToMe('order-42'));
        self::assertSame(8, $collector->partitionAssignment?->total);
    }

    private function collector(ScriptedTransport $transport, ?int $stopAt = null): ResultCollector
    {
        $collector = null;

        return $collector = $this->client($transport)->resultCollector('acme', function (GenerationResult $result) use (&$collector, $stopAt): void {
            $this->handled[] = $result->sequence;
            if ($result->sequence === $stopAt) {
                self::assertInstanceOf(ResultCollector::class, $collector);
                $collector->stop();
            }
        });
    }

    private function client(ScriptedTransport $transport): EpistolaClient
    {
        return new EpistolaClient('https://e.example/api', new ClientIdentity('n'), transport: $transport);
    }

    private static function batch(int ...$sequences): Response
    {
        return Response::fromString(200, [], implode("\n", [...array_map(self::line(...), $sequences), self::META]));
    }

    private static function line(int $sequence): string
    {
        return '{"sequence":' . $sequence . ',"requestId":"r","status":"completed","registry":"e.example","namespace":"ns","catalogKey":"cat","templateKey":"tpl","completedAt":"2026-04-21T10:30:00Z"}';
    }
}
