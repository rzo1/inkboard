#!/usr/bin/env bash
# Runs the frontend logic tests with Node's built-in test runner (no npm, no packages).
# Needs Node >= 20. The webapp files are plain ES modules with a .js extension and there is no
# package.json, so Node < 22 needs --experimental-default-type=module (22.12+ detects ES modules itself).
# Without Node: open http://<server>/editor/tests.html in a browser (see inkboard-app/src/main/webapp/editor/README.md).
set -euo pipefail
cd "$(dirname "$0")/.."

if ! command -v node >/dev/null 2>&1; then
  echo "node not found. Open /editor/tests.html in a browser instead." >&2
  exit 2
fi

major="$(node -p 'process.versions.node.split(".")[0]')"
flags=()
if [ "$major" -lt 20 ]; then
  echo "Node >= 20 required (found $(node --version))." >&2
  exit 2
elif [ "$major" -lt 22 ]; then
  flags+=(--experimental-default-type=module)
fi

exec node "${flags[@]}" --test --test-reporter=spec scripts/test-frontend.mjs
