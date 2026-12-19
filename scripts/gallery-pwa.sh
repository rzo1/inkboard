#!/usr/bin/env bash
#
# PWA screens of the final screenshot gallery (target/gallery/final/pwa/): starts a FRESH Inkboard with
# scripts/run-local.sh (own PostgreSQL container and Docker volume, own data directory, free ports; all removed
# afterwards), seeds the demo household through the admin API and takes the screens at the Pixel 6a and
# iPhone 17 Pro Max viewports with headless Chrome (scripts/gallery-pwa.mjs). Usually called by
# "scripts/gallery.sh --pwa", which renders the Kindle PNGs and index.html afterwards.
#
# Needs Docker, Maven, Node >= 20 and Chrome/Chromium (or CHROME=...). Server log: inkboard-app/target/gallery-pwa.log
set -euo pipefail
cd "$(dirname "$0")/.."
root="$(pwd)"

for tool in docker node curl python3; do
  command -v "$tool" >/dev/null 2>&1 || { echo "gallery-pwa: $tool not found" >&2; exit 2; }
done

free_port() {
  python3 -I -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()'
}

http_port="$(free_port)"
shutdown_port="$(free_port)"
ajp_port="$(free_port)"
volume="inkboard-gallery-pwa-$$"
data_dir="$root/inkboard-app/target/gallery-pwa-data-$$"
log="$root/inkboard-app/target/gallery-pwa.log"
bootstrap="gallery-bootstrap-$$-$(date +%s)"
mkdir -p "$root/inkboard-app/target"
rm -rf "$data_dir"

server_pid=""
cleanup() {
  if [ -n "$server_pid" ] && kill -0 "$server_pid" 2>/dev/null; then
    # run-local.sh passes TERM on to Maven, which stops TomEE; its EXIT trap removes the PostgreSQL container
    kill -TERM "$server_pid" 2>/dev/null || true
    for _ in $(seq 1 60); do
      kill -0 "$server_pid" 2>/dev/null || break
      sleep 1
    done
  fi
  exec 4>&- 2>/dev/null || true
  rm -f "${console:-}"
  docker volume rm "$volume" >/dev/null 2>&1 || true
  rm -rf "$data_dir"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

echo "gallery-pwa: starting Inkboard on 127.0.0.1:$http_port (log $log)"
# tomee:run reads commands from standard input: give it a pipe that stays open (EOF would stop the server)
console="$root/inkboard-app/target/gallery-pwa-console-$$"
rm -f "$console"
mkfifo "$console"
exec 4<>"$console"
INKBOARD_LOCAL_PG_VOLUME="$volume" \
INKBOARD_ADMIN_BOOTSTRAP_PASSWORD="$bootstrap" \
INKBOARD_OUTBOUND_ALLOW_LOOPBACK=true \
  scripts/run-local.sh -q -DskipTests -Dinkboard.http.port="$http_port" -Dtomee-plugin.shutdown="$shutdown_port" \
    -Dtomee-plugin.ajp="$ajp_port" -Dinkboard.data.dir="$data_dir" <"$console" >"$log" 2>&1 &
server_pid=$!

ready=no
for _ in $(seq 1 300); do
  if ! kill -0 "$server_pid" 2>/dev/null; then
    break
  fi
  if [ "$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$http_port/health/ready" || true)" = "200" ]; then
    ready=yes
    break
  fi
  sleep 1
done
if [ "$ready" != yes ]; then
  echo "gallery-pwa: the server did not become ready, see $log" >&2
  exit 1
fi

major="$(node -p 'process.versions.node.split(".")[0]')"
flags=()
if [ "$major" -lt 22 ]; then
  flags+=(--experimental-websocket)
fi
mkdir -p target/gallery/final/pwa
rm -f target/gallery/final/pwa/*.png
node "${flags[@]}" scripts/gallery-pwa.mjs "http://localhost:$http_port" "$bootstrap"
echo "gallery-pwa: screens in target/gallery/final/pwa/"
