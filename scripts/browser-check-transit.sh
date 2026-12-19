#!/usr/bin/env bash
# Headless check of the departures section (commute form, stop search against a local EFA stub, live preview)
# against a RUNNING Inkboard, at Pixel 6a / iPhone 17 Pro Max / desktop viewports over plain HTTP (insecure context).
# Screenshots: target/transit-check/. Needs Node >= 20 and Chrome/Chromium (env CHROME=...).
#
#   scripts/browser-check-transit.sh BASE_URL ADMIN_PASSWORD
#
# The server must run with INKBOARD_OUTBOUND_ALLOW_LOOPBACK=true (a test switch): the EFA stub listens on 127.0.0.1.
# On a fresh installation pass the bootstrap password and set TRANSIT_CHECK_NEW_PASSWORD (the check changes it).
set -euo pipefail
cd "$(dirname "$0")/.."

if ! command -v node >/dev/null 2>&1; then
  echo "node not found." >&2
  exit 2
fi
major="$(node -p 'process.versions.node.split(".")[0]')"
flags=()
if [ "$major" -lt 22 ]; then
  flags+=(--experimental-websocket)
fi
exec node "${flags[@]}" scripts/browser-check-transit.mjs "$@"
