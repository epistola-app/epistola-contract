#!/usr/bin/env bash
# SPDX-FileCopyrightText: Epistola Nederland B.V.
#
# SPDX-License-Identifier: EUPL-1.2

# Publishes a release's packages to a Forgejo package registry.
#
# Usage:
#   scripts/publish-forgejo.sh maven VERSION MODULE_DIR ARTIFACT_ID   build and publish one Gradle module
#   scripts/publish-forgejo.sh npm VERSION TARBALL...     under `next` for a pre-release, else `latest`
#   scripts/publish-forgejo.sh nuget NUPKG...
#   scripts/publish-forgejo.sh python DIST...             wheels and sdists
#   scripts/publish-forgejo.sh image VERSION NAME SOURCE  copy a multi-platform image, with skopeo;
#                                                         a release also becomes `latest`
#
# Environment:
#   FORGEJO_URL    the instance, e.g. https://code.example.org
#   FORGEJO_OWNER  the user or organization that owns the packages
#   FORGEJO_TOKEN  an access token with write:package for that owner
#
# A version that is already there is left as it is, so a failed release job can be run again. Forgejo
# never replaces a Maven file: a module whose upload stopped halfway fails with 409 until its version
# is deleted in Forgejo.
set -euo pipefail

: "${FORGEJO_URL:?}" "${FORGEJO_OWNER:?}" "${FORGEJO_TOKEN:?}"
export FORGEJO_URL="${FORGEJO_URL%/}"
PACKAGES="$FORGEJO_URL/api/packages/$FORGEJO_OWNER"
HERE="$(cd "$(dirname "$0")" && pwd)"

KIND="${1:?usage: $0 maven|npm|nuget|python|image ...}"
shift

case "$KIND" in
  maven)
    VERSION="$1"
    MODULE="$2"
    ARTIFACT="$3"
    COMPLETE=true
    for file in .pom .module .jar -sources.jar -javadoc.jar; do
      curl --fail --silent --output /dev/null --header "Authorization: token $FORGEJO_TOKEN" \
        "$PACKAGES/maven/app/epistola/contract/$ARTIFACT/$VERSION/$ARTIFACT-$VERSION$file" || COMPLETE=false
    done
    if [ "$COMPLETE" = true ]; then
      echo "$ARTIFACT $VERSION is already published"
      exit 0
    fi
    cd "$MODULE"
    ./gradlew --init-script "$HERE/forgejo-repository.init.gradle.kts" \
      publishAllPublicationsToForgejoRepository -Pversion="$VERSION"
    ;;
  npm)
    VERSION="$1"
    shift
    case "$VERSION" in *-*) TAG=next ;; *) TAG=latest ;; esac
    NPMRC=$(mktemp)
    trap 'rm -f "$NPMRC"' EXIT
    # npm expands the variable itself, so the token is never written to disk.
    echo "${PACKAGES#*:}/npm/:_authToken=\${FORGEJO_TOKEN}" > "$NPMRC"
    for tarball in "$@"; do
      NAME=$(tar -xOzf "$tarball" package/package.json | node -p 'JSON.parse(require("fs").readFileSync(0)).name')
      PUBLISHED=$(npm view "$NAME@$VERSION" version --registry "$PACKAGES/npm/" --userconfig "$NPMRC" 2>/dev/null || true)
      if [ "$PUBLISHED" = "$VERSION" ]; then
        echo "$NAME $VERSION is already published"
        continue
      fi
      npm publish "$tarball" --registry "$PACKAGES/npm/" --userconfig "$NPMRC" --tag "$TAG"
    done
    ;;
  nuget)
    INSECURE=()
    case "$FORGEJO_URL" in http://localhost:*) INSECURE=(--allow-insecure-connections) ;; esac
    for nupkg in "$@"; do
      dotnet nuget push "$nupkg" --source "$PACKAGES/nuget/index.json" --api-key "$FORGEJO_TOKEN" \
        --skip-duplicate ${INSECURE[@]+"${INSECURE[@]}"}
    done
    ;;
  python)
    # Forgejo identifies the user by the token; the user name is not looked at.
    UV_PUBLISH_USERNAME=token UV_PUBLISH_PASSWORD="$FORGEJO_TOKEN" \
      uv publish --publish-url "$PACKAGES/pypi" --check-url "$PACKAGES/pypi/simple/" "$@"
    ;;
  image)
    VERSION="$1"
    TARGET="${FORGEJO_URL#*://}/$FORGEJO_OWNER/$2"
    TLS=true
    case "$FORGEJO_URL" in http://localhost:*) TLS=false ;; esac
    TAGS=("$VERSION")
    case "$VERSION" in *-*) ;; *) TAGS+=(latest) ;; esac
    AUTH=$(mktemp)
    trap 'rm -f "$AUTH"' EXIT
    echo '{}' > "$AUTH"
    # As above, the token identifies the user.
    skopeo login --authfile "$AUTH" --tls-verify="$TLS" --username token --password-stdin \
      "${FORGEJO_URL#*://}" <<< "$FORGEJO_TOKEN"
    for tag in "${TAGS[@]}"; do
      skopeo copy --all --dest-authfile "$AUTH" --dest-tls-verify="$TLS" "docker://$3" "docker://$TARGET:$tag"
    done
    ;;
  *)
    echo "error: unknown package kind '$KIND'" >&2
    exit 2
    ;;
esac
