#!/usr/bin/env bash
# SPDX-FileCopyrightText: Epistola Nederland B.V.
#
# SPDX-License-Identifier: EUPL-1.2
#
# Generates the PHP client and its autoloader. Runs once per suite, not once per scenario.
set -euo pipefail
CLIENT_DIR="$(cd "$(dirname "$0")/../../../clients/php" && pwd)"
cd "$CLIENT_DIR"

# The generated half is not committed, so generate it if it is absent.
if [ ! -d "$CLIENT_DIR/generated" ]; then
  "$CLIENT_DIR/generate.sh"
fi

./php.sh composer install --no-interaction --quiet
