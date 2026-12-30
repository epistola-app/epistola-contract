#!/usr/bin/env bash
# SPDX-FileCopyrightText: Epistola Nederland B.V.
#
# SPDX-License-Identifier: EUPL-1.2

#
# Runs PHP for this client's own development: the installed one when it is new enough, else the official
# Composer image, which holds PHP too, with Podman or Docker.
#
#     ./php.sh script.php          runs a script
#     ./php.sh composer install    runs Composer
#
# EPISTOLA_PHP_IMAGE picks another image, to test with another PHP version.
set -euo pipefail

IMAGE="${EPISTOLA_PHP_IMAGE:-}"
API_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)"

if [[ -z "$IMAGE" ]] && command -v php >/dev/null && php -r 'exit(PHP_VERSION_ID >= 80500 ? 0 : 1);' \
  && { [[ "${1:-}" != composer ]] || command -v composer >/dev/null; }; then
  if [[ "${1:-}" == composer ]]; then exec "$@"; fi
  exec php "$@"
fi

for ENGINE in podman docker none; do
  command -v "$ENGINE" >/dev/null && break
done
if [[ "$ENGINE" == none ]]; then
  echo "This needs PHP 8.5 or later with Composer, or Podman or Docker to run them in." >&2
  exit 1
fi

ARGS=(run --rm -i -v "$API_ROOT:$API_ROOT" -w "$(pwd -P)" -e COMPOSER_CACHE_DIR=/tmp/composer-cache -e EPISTOLA_TRANSPORT)
if [[ "$(uname)" == Linux ]]; then
  # The container shares the host's network, and must not leave files owned by root.
  ARGS+=(--network host)
  if [[ "$ENGINE" == docker ]]; then ARGS+=(--user "$(id -u):$(id -g)" -e HOME=/tmp); fi
else
  # On macOS a container runs in a virtual machine, where the host's loopback has another name.
  ARGS+=(-e "EPISTOLA_LOOPBACK=host.docker.internal")
fi
if [[ "${1:-}" != composer ]]; then set -- php "$@"; fi
exec "$ENGINE" "${ARGS[@]}" "${IMAGE:-docker.io/library/composer:2}" "$@"
