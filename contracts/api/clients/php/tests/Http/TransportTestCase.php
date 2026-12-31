<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ApiException;
use Epistola\Client\Exception\TransportException;
use Epistola\Client\Http\FileUpload;
use Epistola\Client\Http\Request;
use Epistola\Client\Http\Response;
use Epistola\Client\Http\Transport;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Tests\Support\EchoTransport;
use PHPUnit\Framework\Attributes\TestWith;
use PHPUnit\Framework\TestCase;

/**
 * What every transport must do. Against a real server, because what an HTTP client adds by itself is the
 * part that goes wrong.
 */
abstract class TransportTestCase extends TestCase
{
    private const string ADDRESS = '127.0.0.1:18437';

    protected const string CONTENT_TYPE_WITHOUT_BODY = '';

    /** @var resource */
    private static $server;

    /** One that gives up on a silent server after this many seconds. */
    abstract protected function transport(int $timeoutSeconds = 30): Transport;

    public static function setUpBeforeClass(): void
    {
        $server = proc_open([PHP_BINARY, '-S', self::ADDRESS, __DIR__ . '/server.php'], [['file', '/dev/null', 'r'], ['file', '/dev/null', 'w'], ['file', '/dev/null', 'w']], $pipes);
        self::assertIsResource($server);
        self::$server = $server;
        for ($i = 0; $i < 100; $i++) {
            $socket = @stream_socket_client('tcp://' . self::ADDRESS, timeout: 1);
            if ($socket !== false) {
                fclose($socket);

                return;
            }
            usleep(50_000);
        }
        self::fail('The test server did not start');
    }

    public static function tearDownAfterClass(): void
    {
        proc_terminate(self::$server);
        proc_close(self::$server);
    }

    public function testSendsTheRequestAsGiven(): void
    {
        $headers = ['User-Agent' => 'epistola-contract/2.2.0', 'Accept' => 'application/problem+json', 'Content-Type' => 'application/vnd.epistola.v2+json'];
        // Large enough for curl to ask for `100 Continue` first, if it were left to itself.
        $body = str_repeat('é', 1024 * 1024);
        $received = $this->received('PATCH', '/a%2Fb/~?q=%20', $headers, $body);

        self::assertSame('PATCH', $received->method);
        self::assertSame('/a%2Fb/~?q=%20', $received->uri);
        self::assertSame($body, $received->body);
        self::assertSame('epistola-contract/2.2.0', $received->headers->{'user-agent'});
        self::assertSame('application/vnd.epistola.v2+json', $received->headers->{'content-type'});
    }

    public function testAPostWithoutABodyClaimsNoContentType(): void
    {
        $received = $this->received('POST', '/', []);

        self::assertSame('POST', $received->method);
        self::assertSame('', $received->body);
        self::assertSame(static::CONTENT_TYPE_WITHOUT_BODY, $received->headers->{'content-type'} ?? '');
    }

    /** A server refuses the type of a form, which Symfony's client sends when there is none. */
    public function testAnOptionalBodyThatIsLeftOutKeepsItsContentType(): void
    {
        $transport = new EchoTransport($this->transport(), $this->url('/'));
        try {
            new EpistolaClient('https://e.example/api', new ClientIdentity('n'), transport: $transport)->system()->ping();
            self::fail('no exception');
        } catch (ApiException) {
        }

        self::assertNotNull($transport->received);
        self::assertSame('', $transport->received->body);
        self::assertSame('application/vnd.epistola.v2+json', $transport->received->headers->{'content-type'});
    }

    public function testReturnsAnErrorAndARedirectAsResponses(): void
    {
        $missing = $this->transport()->send(new Request('GET', $this->url('/missing'), []));
        self::assertSame(404, $missing->status);
        self::assertSame('a, b', $missing->header('X-TWICE'));

        $redirect = $this->transport()->send(new Request('GET', $this->url('/redirect'), []));
        self::assertSame(302, $redirect->status);
    }

    public function testALargeResponseDoesNotStayInMemory(): void
    {
        memory_reset_peak_usage();
        $before = memory_get_usage();
        $response = $this->transport()->send(new Request('GET', $this->url('/large'), []));

        self::assertSame(32 * 1024 * 1024, fstat($response->body)['size'] ?? 0);
        self::assertLessThan(8 * 1024 * 1024, memory_get_peak_usage() - $before);
    }

    #[TestWith(['/cut-off'])]
    #[TestWith(['/cut-off-chunk'])]
    public function testAResponseThatWasCutOffIsAnException(string $path): void
    {
        $this->expectException(TransportException::class);
        $this->transport()->send(new Request('GET', $this->url($path), []));
    }

    /** The HTTP client's own exception holds the request, so neither it nor its trace may come along. */
    public function testAnUnreachableServerIsAnExceptionWithoutTheCredentials(): void
    {
        ini_set('zend.exception_ignore_args', '0');
        try {
            $this->transport()->send(new Request('GET', 'http://127.0.0.1:1/', ['Authorization' => 'Bearer secret-token'], 'secret-body'));
            self::fail('no exception');
        } catch (TransportException $e) {
            self::assertNull($e->getPrevious());
            self::assertStringNotContainsString('secret', $e->getMessage() . print_r(array_column($e->getTrace(), 'args'), true));
        } finally {
            ini_set('zend.exception_ignore_args', '1');
        }
    }

    public function testGivesUpOnASilentServer(): void
    {
        $this->expectException(TransportException::class);
        $this->transport(1)->send(new Request('GET', $this->url('/silent'), []));
    }

    public function testAServerReadsAnUploadAsTheFileThatWasSent(): void
    {
        $bytes = "\x89PNG\r\n\x1a\n--" . implode('', array_map(chr(...), range(0, 255))) . "\r\n";
        $transport = new EchoTransport($this->transport(), $this->url('/form'));
        try {
            new EpistolaClient('https://e.example/api', new ClientIdentity('n'), transport: $transport)->images()
                ->uploadImage('acme', '~', 'ns', 'cat', 'draft', new FileUpload($bytes, 'gemeente "Één".png', 'image/png'), name: "Één\r\nregel");
        } catch (ApiException) {
        }

        self::assertNotNull($transport->received);
        self::assertEquals((object) ['name' => "Één\r\nregel"], $transport->received->fields);
        self::assertEquals((object) ['file' => (object) ['name' => 'gemeente %22Één%22.png', 'type' => 'image/png', 'sha256' => hash('sha256', $bytes)]], $transport->received->files);
    }

    /**
     * @param non-empty-string $method
     * @param array<string, string> $headers
     */
    protected function received(string $method, string $path, array $headers, ?string $body = null): \stdClass
    {
        $received = json_decode($this->transport()->send(new Request($method, $this->url($path), $headers, $body))->contents());
        self::assertInstanceOf(\stdClass::class, $received);

        return $received;
    }

    /** @return non-empty-string */
    protected function url(string $path): string
    {
        return 'http://' . self::ADDRESS . $path;
    }
}
