#!/usr/bin/env bash
# Headless check of the layout editor (palette, config forms, save, preview, playlist and its check) against a
# RUNNING Inkboard, at Pixel 6a / iPhone 17 Pro Max / desktop viewports over plain HTTP (insecure context).
# Screenshots: target/frontend-check/editor-*.png. Needs Node >= 20 and Chrome/Chromium (env CHROME=...).
#
#   INKBOARD_PASSWORD=... scripts/browser-check-editor.sh [BASE_URL]     default BASE_URL http://localhost:8080
#
# On a fresh installation INKBOARD_PASSWORD is the bootstrap password; the check then changes it
# (to INKBOARD_NEW_PASSWORD, or a generated one). It creates two persons and a target "Küche (Editor-Check)".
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
exec node "${flags[@]}" scripts/browser-check-editor.mjs "$@"
