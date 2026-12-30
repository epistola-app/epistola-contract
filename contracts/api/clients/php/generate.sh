#!/usr/bin/env bash
# SPDX-FileCopyrightText: Epistola Nederland B.V.
#
# SPDX-License-Identifier: EUPL-1.2

#
# Regenerates the Epistola PHP client's generated half, in generated/, from the bundled OpenAPI spec:
# the models, the operations and the contract constants. See gen/generate.mjs.
#
# Run `make bundle` first (this fails early if the bundled spec is missing).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
API_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
SPEC="$API_ROOT/build/openapi.yaml"
REDOCLY="$API_ROOT/tools/node_modules/.bin/redocly"

if [[ ! -f "$SPEC" || ! -x "$REDOCLY" ]]; then
  cat >&2 <<MSG
Bundled OpenAPI spec not found at: $SPEC

Run from the repository root:
    make bundle
MSG
  exit 1
fi

echo "==> Generating PHP client from $SPEC"
mkdir -p "$SCRIPT_DIR/build"
rm -rf "$SCRIPT_DIR/generated"
# As JSON, so the generator needs no YAML parser and the tests can read the spec too.
"$REDOCLY" bundle "$SPEC" -o "$SCRIPT_DIR/build/openapi.json" 2>/dev/null
node "$SCRIPT_DIR/gen/generate.mjs" "$SCRIPT_DIR/build/openapi.json" "$SCRIPT_DIR/generated"
echo "==> Done. Test with: ./php.sh composer install && ./php.sh composer test"
