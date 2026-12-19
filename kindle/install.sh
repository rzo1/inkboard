#!/bin/sh
# Installs the Inkboard files into an existing kindle-dash installation.
# Run on the Kindle (SSH):   sh /mnt/us/inkboard-kindle/install.sh [/mnt/us/dashboard]
#
# Expects next to itself (the layout of Inkboard's kindle-dash.zip):
#   next-wakeup  dash.sh  local/fetch-dashboard.sh  local/env.sh
# Idempotent. Replaced foreign files are kept as *.orig (never overwritten; later
# backups get a timestamp), the stock
# next-wakeup binary becomes next-wakeup.bin (the Inkboard wrapper calls it).
set -e

SRC=$(dirname "$0")
DEST=${1:-/mnt/us/dashboard}
MARKER=INKBOARD-NEXT-WAKEUP-WRAPPER

fail() {
  echo "install: $*" >&2
  exit 1
}

for f in next-wakeup dash.sh local/fetch-dashboard.sh local/env.sh; do
  [ -f "$SRC/$f" ] || fail "missing $SRC/$f"
done
[ -f "$DEST/dash.sh" ] && [ -f "$DEST/start.sh" ] ||
  fail "$DEST does not look like a kindle-dash installation (dash.sh, start.sh missing)"

# backup FILE: move FILE aside as FILE.orig; an existing FILE.orig is never overwritten,
# a timestamped name is used instead.
backup() {
  [ -f "$1" ] || return 0
  if [ -e "$1.orig" ]; then
    mv -f "$1" "$1.orig.$(date +%Y%m%d%H%M%S).$$"
  else
    mv -f "$1" "$1.orig"
  fi
}

# 1. next-wakeup: keep the stock binary as next-wakeup.bin, install the wrapper
if [ -f "$DEST/next-wakeup" ] && ! grep -q "$MARKER" "$DEST/next-wakeup" 2>/dev/null; then
  if [ -f "$DEST/next-wakeup.bin" ]; then
    backup "$DEST/next-wakeup"
  else
    mv -f "$DEST/next-wakeup" "$DEST/next-wakeup.bin"
  fi
fi
[ -f "$DEST/next-wakeup.bin" ] || fail "no stock next-wakeup binary found in $DEST (needed as next-wakeup.bin)"
cp -f "$SRC/next-wakeup" "$DEST/next-wakeup"

# 2. dash.sh with the PW3 fixes (a foreign dash.sh is kept as a backup)
if ! grep -q 'maintained by Inkboard' "$DEST/dash.sh" 2>/dev/null; then
  backup "$DEST/dash.sh"
fi
cp -f "$SRC/dash.sh" "$DEST/dash.sh"

# 3. local/ files (contain the target's token)
mkdir -p "$DEST/local/state"
# State from a previous installation (possibly another target) must not override the new
# env.sh: drop the stored server schedule, zone, POSIX rule and last result.
rm -f "$DEST/local/state/inkboard-schedule" "$DEST/local/state/inkboard-timezone" \
  "$DEST/local/state/inkboard-tz-posix" "$DEST/local/state/inkboard-last"
for f in fetch-dashboard.sh env.sh; do
  if [ -f "$DEST/local/$f" ] && ! grep -q 'Inkboard' "$DEST/local/$f" 2>/dev/null; then
    backup "$DEST/local/$f"
  fi
  cp -f "$SRC/local/$f" "$DEST/local/$f"
done

chmod +x "$DEST/next-wakeup" "$DEST/next-wakeup.bin" "$DEST/dash.sh" 2>/dev/null || true
# local/fetch-dashboard.sh holds the target's token: owner only (rwx------), env.sh likewise (rw-------).
# Best effort: /mnt/us is a FAT file system on the Kindle, where the mount options decide the modes
# and chmod changes nothing (everything there runs as root anyway); it matters on copies elsewhere.
chmod 700 "$DEST/local/fetch-dashboard.sh" 2>/dev/null || true
chmod 600 "$DEST/local/env.sh" 2>/dev/null || true

echo "Inkboard files installed in $DEST."
echo "Restart the dashboard:  $DEST/stop.sh; $DEST/start.sh"
echo "Test one fetch first:   $DEST/local/fetch-dashboard.sh /tmp/inkboard-test.png"
