<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\Http\FileUpload;
use PHPUnit\Framework\Attributes\TestWith;
use PHPUnit\Framework\TestCase;

final class FileUploadTest extends TestCase
{
    public function testTakesTheNameOfAFile(): void
    {
        $upload = FileUpload::fromPath(__FILE__, 'text/x-php');

        self::assertSame('FileUploadTest.php', $upload->filename);
        self::assertSame(file_get_contents(__FILE__), $upload->contents);
        self::assertStringNotContainsString('namespace', print_r($upload, true));
    }

    #[TestWith(['/does/not/exist'])]
    #[TestWith([__DIR__])]
    public function testAFileThatCannotBeReadIsAnException(string $path): void
    {
        $this->expectException(\InvalidArgumentException::class);
        FileUpload::fromPath($path, 'image/png');
    }

    #[TestWith(['', 'image/png'])]
    #[TestWith(['a.png', ''])]
    #[TestWith(['a.png', 'png'])]
    #[TestWith(['a.png', "image/png\r\nX-Evil: 1"])]
    #[TestWith(['a.png', "image/png\r\n\r\n;charset=utf-8"])]
    public function testRefusesWhatAServerWouldNotSeeAsAFile(string $filename, string $contentType): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new FileUpload('x', $filename, $contentType);
    }
}
