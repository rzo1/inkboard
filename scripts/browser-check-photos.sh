#!/usr/bin/env bash
# Headless check of the photos section (upload through the file input, JPEG-only refusal, edit form with long
# texts, focal point, server-rendered preview, language switch) against a RUNNING Inkboard, at Pixel 6a /
# iPhone 17 Pro Max / desktop viewports over plain HTTP (insecure context).
# Screenshots: target/photos-check/. Needs Node >= 20 and Chrome/Chromium (env CHROME=...).
#
#   scripts/browser-check-photos.sh BASE_URL ADMIN_PASSWORD
#
# On a fresh installation pass the bootstrap password and set PHOTO_CHECK_NEW_PASSWORD (the check changes it).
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
exec node "${flags[@]}" scripts/browser-check-photos.mjs "$@"
