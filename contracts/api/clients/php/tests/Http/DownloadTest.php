<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ProblemDetailException;
use Epistola\Client\Exception\TransportException;
use Epistola\Client\Http\Download;
use Epistola\Client\Http\Response;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Tests\Support\FakeTransport;
use Epistola\Client\Tests\Support\InterruptedStream;
use PHPUnit\Framework\TestCase;

final class DownloadTest extends TestCase
{
    private const string PDF = "%PDF-1.7\n\x00\xff\r\n%%EOF\n";

    private string $directory;

    protected function setUp(): void
    {
        $this->directory = sys_get_temp_dir() . '/epistola-' . bin2hex(random_bytes(6));
        mkdir($this->directory);
    }

    protected function tearDown(): void
    {
        array_map(unlink(...), glob("$this->directory/*") ?: []);
        rmdir($this->directory);
    }

    public function testReadsTheFileInEveryWayMoreThanOnce(): void
    {
        $download = $this->download((string) strlen(self::PDF));
        $download->saveTo("$this->directory/letter.pdf");
        $stream = fopen('php://memory', 'w+b');
        self::assertIsResource($stream);
        $download->writeTo($stream);

        self::assertSame(self::PDF, file_get_contents("$this->directory/letter.pdf"));
        self::assertSame(self::PDF, stream_get_contents($stream, offset: 0));
        self::assertSame(self::PDF, $download->contents());
        self::assertSame('application/pdf', $download->contentType);
        self::assertSame(strlen(self::PDF), $download->size);
    }

    public function testWhatIsMissingAPartIsAnExceptionAndLeavesNoFile(): void
    {
        file_put_contents("$this->directory/letter.pdf", 'the previous one');
        $download = $this->download('100');
        foreach ([$download->contents(...), fn () => $download->saveTo("$this->directory/letter.pdf")] as $read) {
            try {
                $read();
                self::fail('no exception');
            } catch (TransportException $e) {
                self::assertSame('The download is incomplete: ' . strlen(self::PDF) . ' of 100 bytes arrived', $e->getMessage());
            }
        }

        self::assertSame('the previous one', file_get_contents("$this->directory/letter.pdf"));
        self::assertSame(["$this->directory/letter.pdf"], glob("$this->directory/*"));
    }

    public function testDoesNotCompareWithTheLengthOfEncodedBytes(): void
    {
        self::assertSame(self::PDF, new Download(Response::fromString(200, ['Content-Length' => '5', 'Content-Encoding' => 'gzip'], self::PDF))->contents());
        self::assertSame(self::PDF, new Download(Response::fromString(200, [], self::PDF))->contents());
    }

    public function testATransportsOwnStreamIsReadOnce(): void
    {
        $pipe = popen('printf hello', 'r');
        self::assertIsResource($pipe);
        $download = new Download(new Response(200, ['Content-Length' => '5'], $pipe));

        self::assertSame('hello', $download->contents());
        $this->expectException(\LogicException::class);
        $download->contents();
    }

    /** As when two requests save the same document: one is still busy when the other is done. */
    public function testTwoThatSaveToTheSamePathDoNotMix(): void
    {
        $path = "$this->directory/letter.pdf";
        $body = InterruptedStream::open('first, ', function () use ($path): void {
            $this->download((string) strlen(self::PDF))->saveTo($path);
            self::assertSame(self::PDF, file_get_contents($path));
        }, 'complete');
        new Download(new Response(200, ['Content-Length' => '15'], $body))->saveTo($path);

        self::assertSame('first, complete', file_get_contents($path));
        self::assertSame([$path], glob("$this->directory/*"));
    }

    public function testALinkWithTheNameOfAnUnfinishedFileIsNotFollowed(): void
    {
        file_put_contents("$this->directory/other", 'untouched');
        symlink("$this->directory/other", "$this->directory/letter.pdf.part");
        $this->download((string) strlen(self::PDF))->saveTo("$this->directory/letter.pdf");

        self::assertSame('untouched', file_get_contents("$this->directory/other"));
        self::assertSame(self::PDF, file_get_contents("$this->directory/letter.pdf"));
    }

    public function testAPathThatCannotBeWrittenIsAnException(): void
    {
        $this->expectException(\RuntimeException::class);
        $this->download('17')->saveTo("$this->directory/missing/letter.pdf");
    }

    public function testARefusalIsAProblemAndNotAFile(): void
    {
        $client = new EpistolaClient('https://e.example/api', new ClientIdentity('n'), transport: FakeTransport::problem(404, '{"type":"https://epistola.app/errors/not-found"}'));

        $this->expectException(ProblemDetailException::class);
        $client->generation()->downloadDocument('acme', 'd');
    }

    private function download(string $length): Download
    {
        return new EpistolaClient('https://e.example/api', new ClientIdentity('n'), transport: new FakeTransport(200, self::PDF, ['Content-Type' => 'application/pdf', 'Content-Length' => $length]))
            ->generation()->downloadDocument('acme', 'd');
    }
}
