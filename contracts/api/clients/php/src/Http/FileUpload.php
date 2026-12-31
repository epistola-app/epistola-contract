<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

/** A file to send with an upload, such as an image or a catalog archive. It is held in memory while it is sent. */
final readonly class FileUpload
{
    /**
     * @param string $contents the file's bytes
     * @param string $filename what the server is told the file is called; it may name the result after it
     * @param string $contentType such as `image/png` or `application/zip`
     *
     * @throws \InvalidArgumentException when the filename is empty, or the content type is not one
     */
    public function __construct(
        #[\SensitiveParameter] public string $contents,
        public string $filename,
        public string $contentType,
    ) {
        if ($filename === '') {
            throw new \InvalidArgumentException('An upload needs a filename: without one a server does not see a file');
        }
        if (preg_match('~^[\w.+-]+/[\w.+-]+([ \t]*;[\x20-\x7e]*)?$~D', $contentType) !== 1) {
            throw new \InvalidArgumentException("'$contentType' is not a content type");
        }
    }

    /**
     * Reads a file from disk, and sends it under its own name unless given another.
     *
     * @throws \InvalidArgumentException when the file cannot be read
     */
    public static function fromPath(string $path, string $contentType, ?string $filename = null): self
    {
        $contents = is_file($path) ? @file_get_contents($path) : false;
        if ($contents === false) {
            throw new \InvalidArgumentException("Could not read $path");
        }

        return new self($contents, $filename ?? basename($path), $contentType);
    }

    /** @return array<string, mixed> */
    public function __debugInfo(): array
    {
        return ['filename' => $this->filename, 'contentType' => $this->contentType, 'bytes' => strlen($this->contents)];
    }
}
