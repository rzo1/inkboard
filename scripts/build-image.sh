#!/usr/bin/env bash
#
# Builds the Inkboard Docker image: first the WAR and the container jars with Maven (no tests, no install), then the
# image from the Dockerfile at the repository root.
#
#   scripts/build-image.sh                                  # local image inkboard:latest (this machine's platform)
#   scripts/build-image.sh -t inkboard:0.1.0                # another tag
#   scripts/build-image.sh --platform linux/amd64,linux/arm64 -t registry.example/inkboard:0.1.0 --push
#                                                           # multi-arch (TrueNAS is amd64) with docker buildx; a
#                                                           # multi-platform image must be pushed (or --output ...)
#   INKBOARD_SKIP_MAVEN=1 scripts/build-image.sh            # reuse inkboard-app/target from an earlier build
#
# All arguments go to "docker buildx build". Without -t/--tag the image is tagged inkboard:latest; without --platform,
# --push or --output it is loaded into the local Docker engine (--load).
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "${INKBOARD_SKIP_MAVEN:-}" != "1" ]; then
  mvn -q -pl inkboard-app -am package -DskipTests
fi
for f in inkboard-app/target/inkboard.war inkboard-app/target/tomee-lib/inkboard-resolver.jar \
         inkboard-app/target/tomee-lib/inkboard-tomcat.jar; do
  [ -f "$f" ] || { echo "build-image: $f missing (run without INKBOARD_SKIP_MAVEN)" >&2; exit 1; }
done

args=("$@")
has() {
  local a
  for a in "${args[@]+"${args[@]}"}"; do
    case "$a" in "$1"|"$1"=*) return 0 ;; esac
  done
  return 1
}
extra=()
if ! has -t && ! has --tag; then
  extra+=(-t inkboard:latest)
fi
if ! has --platform && ! has --push && ! has --output && ! has -o && ! has --load; then
  extra+=(--load)
fi
exec docker buildx build "${extra[@]+"${extra[@]}"}" "${args[@]+"${args[@]}"}" .
