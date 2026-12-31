#!/usr/bin/env bash
# SPDX-FileCopyrightText: Epistola Nederland B.V.
#
# SPDX-License-Identifier: EUPL-1.2

#
# Packs the client as a Composer package, release/epistola-client-php-<version>.zip, and checks it by
# installing it in an empty project.
#
#     ./generate.sh && ./pack.sh 2.3.0
#
# Composer takes the version from the package itself, and accepts no other pre-releases than -dev, -alpha,
# -beta and -rc, the last three with a number (2.3.0-rc.1).
set -euo pipefail

VERSION="${1:?usage: pack.sh <version>}"
cd "$(dirname "${BASH_SOURCE[0]}")"
if [[ ! "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-dev|-(alpha|beta|rc)\.[0-9]+)?$ ]]; then
  echo "Composer does not accept $VERSION as a version" >&2
  exit 1
fi
if [[ ! -f generated/Contract/ContractVersion.php ]]; then
  echo "Run ./generate.sh first" >&2
  exit 1
fi

PACKAGE=build/package
ZIP="$PWD/release/epistola-client-php-$VERSION.zip"
rm -rf "$PACKAGE" "$ZIP"
mkdir -p "$PACKAGE" release
cp -R src generated README.md CHANGELOG.md ../../../../LICENSE "$PACKAGE/"
# What only this repository needs stays out of the package's composer.json.
node - composer.json "$PACKAGE/composer.json" "$VERSION" <<'NODE'
const { readFileSync, writeFileSync } = require('node:fs')
const [source, target, version] = process.argv.slice(2)
const { name, description, 'require-dev': _, 'autoload-dev': __, scripts, config, ...rest } = JSON.parse(readFileSync(source, 'utf8'))
writeFileSync(target, `${JSON.stringify({ name, description, version, ...rest }, null, 4)}\n`)
NODE
(cd "$PACKAGE" && zip -q -X -r "$ZIP" .)

# As an application would install it, without Packagist, so that a dependency would fail here.
CONSUMER=build/consumer
rm -rf "$CONSUMER"
mkdir -p "$CONSUMER/packages"
cp "$ZIP" "$CONSUMER/packages/"
cat > "$CONSUMER/composer.json" <<JSON
{
    "repositories": [{ "type": "artifact", "url": "packages" }, { "packagist.org": false }],
    "require": { "epistola/client": "$VERSION" }
}
JSON
cat > "$CONSUMER/use.php" <<'PHP'
<?php
require __DIR__ . '/vendor/autoload.php';

use Composer\InstalledVersions;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\TransportException;
use Epistola\Client\Identity\ClientIdentity;

if (InstalledVersions::getPrettyVersion('epistola/client') !== $argv[1]) {
    throw new Exception('Installed as ' . InstalledVersions::getPrettyVersion('epistola/client'));
}
// Every class loads, except the adapter for a package that is not here.
$root = realpath(InstalledVersions::getInstallPath('epistola/client'));
$loaded = 0;
foreach (['src', 'generated'] as $folder) {
    foreach (new RecursiveIteratorIterator(new RecursiveDirectoryIterator("$root/$folder", FilesystemIterator::SKIP_DOTS)) as $file) {
        $class = 'Epistola\\Client\\' . strtr(substr($file->getPathname(), strlen("$root/$folder/"), -4), '/', '\\');
        if (!class_exists($class) && !interface_exists($class) && !trait_exists($class)) {
            throw new Exception("$class is not in {$file->getPathname()}");
        }
        $loaded++;
    }
}
try {
    new EpistolaClient('http://127.0.0.1:1/api', new ClientIdentity('packed'))->tenants()->listTenants();
    throw new Exception('Something answered');
} catch (TransportException) {
    echo "Installed $argv[1]: $loaded classes load, and a request is sent\n";
}
PHP
cd "$CONSUMER"
../../php.sh composer install --no-interaction --quiet
../../php.sh use.php "$VERSION"
echo "$ZIP"
