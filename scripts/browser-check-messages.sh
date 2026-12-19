#!/usr/bin/env bash
# Headless check of the messages section (list, WYSIWYG editor, live preview, paste sanitizing) against a
# RUNNING Inkboard, at Pixel 6a / iPhone 17 Pro Max / desktop viewports over plain HTTP (insecure context).
# Screenshots: target/frontend-check/messages-*.png. Needs Node >= 20 and Chrome/Chromium (env CHROME=...).
#
#   INKBOARD_PASSWORD=... scripts/browser-check-messages.sh [BASE_URL]     default BASE_URL http://localhost:8080
#
# On a fresh installation INKBOARD_PASSWORD is the bootstrap password; the check then changes it
# (to INKBOARD_NEW_PASSWORD, or a generated one). It creates demo messages and a target "Flur (Check)".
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
exec node "${flags[@]}" scripts/browser-check-messages.mjs "$@"
