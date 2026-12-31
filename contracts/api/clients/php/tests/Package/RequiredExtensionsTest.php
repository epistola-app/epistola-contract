<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Package;

use PHPUnit\Framework\TestCase;

/**
 * An extension that PHP can be without, such as ctype, must be in composer.json. Otherwise Composer installs
 * the client where it cannot work, and it fails on the first call.
 */
final class RequiredExtensionsTest extends TestCase
{
    /** In every PHP 8.5: it cannot be built without them. */
    private const array ALWAYS = ['Core', 'date', 'hash', 'json', 'lexbor', 'pcre', 'random', 'Reflection', 'SPL', 'standard', 'uri'];

    /** Suggested in composer.json, for one class each. */
    private const array SUGGESTED = ['CurlTransport.php' => 'curl', 'SelfSignedJwt.php' => 'openssl'];

    public function testEveryFunctionIsInAnExtensionThatIsRequired(): void
    {
        $composer = json_decode((string) file_get_contents(__DIR__ . '/../../composer.json'), true);
        self::assertIsArray($composer);
        self::assertIsArray($composer['require']);
        $required = [...self::ALWAYS, ...array_map(static fn (string $name): string => str_replace('ext-', '', $name), array_map(strval(...), array_keys($composer['require'])))];
        $calls = 0;
        foreach (['src', 'generated'] as $folder) {
            foreach (new \RecursiveIteratorIterator(new \RecursiveDirectoryIterator(__DIR__ . "/../../$folder", \FilesystemIterator::SKIP_DOTS)) as $file) {
                self::assertInstanceOf(\SplFileInfo::class, $file);
                foreach (self::functions((string) file_get_contents($file->getPathname())) as $function) {
                    $extension = new \ReflectionFunction($function)->getExtensionName();
                    if ($extension === false || $extension === (self::SUGGESTED[$file->getFilename()] ?? null)) {
                        continue;
                    }
                    self::assertContains($extension, $required, "{$file->getFilename()} calls $function()");
                    $calls++;
                }
            }
        }
        self::assertGreaterThan(50, $calls);
    }

    /** @return iterable<callable-string> the functions that are called, and not the methods */
    private static function functions(string $code): iterable
    {
        $tokens = array_values(array_filter(\PhpToken::tokenize($code), static fn (\PhpToken $token): bool => !$token->isIgnorable()));
        foreach ($tokens as $i => $token) {
            if ($token->is([T_STRING, T_NAME_FULLY_QUALIFIED]) && ($tokens[$i + 1] ?? null)?->is('(')
                && !($tokens[$i - 1] ?? null)?->is([T_OBJECT_OPERATOR, T_NULLSAFE_OBJECT_OPERATOR, T_DOUBLE_COLON, T_FUNCTION, T_NEW])
                && is_callable($name = ltrim($token->text, '\\'))) {
                yield $name;
            }
        }
    }
}
