#!/usr/bin/env bash
# Headless check of the frontend at Pixel 6a / iPhone 17 Pro Max / desktop viewports, over plain HTTP on a
# non-localhost host name (insecure context, like http://truenas:8080). Screenshots: target/frontend-check/.
# Needs Node >= 20 and Chrome/Chromium (env CHROME=... to override). No npm, no Playwright package.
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
exec node "${flags[@]}" scripts/browser-check-frontend.mjs
