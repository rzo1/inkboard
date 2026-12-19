#!/usr/bin/env bash
#
# Final screenshot gallery (M9) in target/gallery/final/:
#   kindle/*.png   Kindle PNGs of the fixed demo data set at fixed clocks, rendered by the production renderer of
#                  the Kindle endpoint and checked (1072 x 1448, 8-bit gray, <= 16 palette values, rotation);
#                  byte-for-byte reproducible
#   pwa/*.png      web app screens at the Pixel 6a and iPhone 17 Pro Max viewports (only with --pwa)
#   index.html     grouped overview with captions
#
#   scripts/gallery.sh           Kindle PNGs + index.html (needs only Maven and a JDK)
#   scripts/gallery.sh --pwa     first the web app screens, then the Kindle PNGs + index.html. Starts its own
#                                server with scripts/run-local.sh (Docker for PostgreSQL, a fresh volume that is
#                                removed afterwards, free ports), seeds the demo household through the API and takes
#                                the screenshots with headless Chrome (Node >= 20, Chrome/Chromium or CHROME=...).
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "${1:-}" = "--pwa" ]; then
  scripts/gallery-pwa.sh
fi

mvn -q -pl inkboard-app -am test -Dtest=FinalGalleryRender -Dsurefire.failIfNoSpecifiedTests=false
echo "gallery: target/gallery/final/index.html"
