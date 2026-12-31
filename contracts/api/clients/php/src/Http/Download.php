<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

use Epistola\Client\Exception\TransportException;

/**
 * A file from Epistola: a document, a preview or an image.
 *
 *     $epistola->generation()->downloadDocument('acme', $documentId)->saveTo('/tmp/letter.pdf');
 *
 * Every way to read it checks that all of it arrived.
 */
final class Download
{
    /** Such as `application/pdf`; null when the server did not say. */
    public ?string $contentType {
        get => $this->response->header('Content-Type');
    }

    /** In bytes; null when the server did not say. */
    public ?int $size {
        get {
            // With an encoding, the length is that of the encoded bytes, which are not what is read here.
            $length = $this->response->header('Content-Encoding') === null ? $this->response->header('Content-Length') : null;

            return $length !== null && preg_match('/^[0-9]+$/D', $length) === 1 ? (int) $length : null;
        }
    }

    /** @var array<string, string> by lowercase name */
    public array $headers {
        get => $this->response->headers;
    }

    private bool $read = false;

    /** @internal An operation returns this. */
    public function __construct(private readonly Response $response)
    {
    }

    /**
     * The whole file, in memory.
     *
     * @throws TransportException when part of it is missing
     */
    public function contents(): string
    {
        $contents = stream_get_contents($this->start());
        $this->check($contents === false ? 0 : strlen($contents));

        return (string) $contents;
    }

    /**
     * Copies the file to an open stream, without holding it in memory. With `php://output` it goes straight
     * to a browser.
     *
     * @param resource $stream
     *
     * @throws TransportException when part of it is missing. What did arrive has been written by then
     * @throws \RuntimeException when the stream does not take it
     */
    public function writeTo($stream): void
    {
        $source = $this->start();
        $bytes = 0;
        while (!feof($source)) {
            $chunk = fread($source, 65536);
            if ($chunk === false) {
                break;
            }
            // A stream may take a part only, such as a full disk does.
            for ($rest = $chunk; $rest !== ''; $rest = substr($rest, $written)) {
                $written = @fwrite($stream, $rest);
                if ($written === false || $written === 0) {
                    throw new \RuntimeException('Could not write the download');
                }
            }
            $bytes += strlen($chunk);
        }
        $this->check($bytes);
    }

    /**
     * Saves the file, replacing one that is there. The path only ever holds a whole file: until it is
     * complete it is in a file next to it that ends in `.part`, with a name of its own for every call.
     *
     * @throws TransportException when part of it is missing
     * @throws \RuntimeException when it cannot be written
     */
    public function saveTo(string $path): void
    {
        // No other process writes to it, and with `x` it is not a file or link that was put there before.
        $partial = "$path." . bin2hex(random_bytes(8)) . '.part';
        $file = @fopen($partial, 'xb');
        if ($file === false) {
            throw new \RuntimeException("Could not write to $path");
        }
        try {
            $this->writeTo($file);
            if (!fclose($file) || !@rename($partial, $path)) {
                throw new \RuntimeException("Could not write to $path");
            }
        } catch (\Throwable $e) {
            if (is_resource($file)) {
                fclose($file);
            }
            @unlink($partial);

            throw $e;
        }
    }

    /** @return resource */
    private function start()
    {
        $seekable = stream_get_meta_data($this->response->body)['seekable'];
        if ($this->read && !$seekable) {
            throw new \LogicException('This download was read already, and its transport cannot start again');
        }
        if ($seekable) {
            rewind($this->response->body);
        }
        $this->read = true;

        return $this->response->body;
    }

    private function check(int $bytes): void
    {
        if ($this->size !== null && $bytes !== $this->size) {
            throw new TransportException("The download is incomplete: $bytes of $this->size bytes arrived");
        }
    }
}
