#!/bin/sh
# Reverts install.sh in a kindle-dash installation.
# Run on the Kindle (SSH):   sh /mnt/us/inkboard-kindle/uninstall.sh [/mnt/us/dashboard]
# Stop the dashboard first (/mnt/us/dashboard/stop.sh).
#
# - next-wakeup: the Inkboard wrapper is replaced by the stock binary (next-wakeup.bin);
# - dash.sh, local/fetch-dashboard.sh, local/env.sh: the first backup (*.orig) is moved
#   back; without a backup an Inkboard file is removed from local/ (it contains the
#   token), an Inkboard dash.sh is kept (kindle-dash needs one) and reported;
# - local/state/inkboard-* and Inkboard temp files are removed.
# Later backups with a timestamp (*.orig.<time>.<pid>, from installing over foreign files)
# and a next-wakeup.orig are left in place and listed. Idempotent.
set -e

DEST=${1:-/mnt/us/dashboard}
MARKER=INKBOARD-NEXT-WAKEUP-WRAPPER

fail() {
  echo "uninstall: $*" >&2
  exit 1
}
note() {
  echo "uninstall: $*"
}

[ -f "$DEST/dash.sh" ] && [ -f "$DEST/start.sh" ] ||
  fail "$DEST does not look like a kindle-dash installation (dash.sh, start.sh missing)"

# 1. next-wakeup
if grep -q "$MARKER" "$DEST/next-wakeup" 2>/dev/null; then
  if [ -f "$DEST/next-wakeup.bin" ]; then
    mv -f "$DEST/next-wakeup.bin" "$DEST/next-wakeup"
    note "stock next-wakeup restored"
  else
    fail "next-wakeup.bin is missing: cannot restore the stock next-wakeup (wrapper left in place)"
  fi
elif [ -f "$DEST/next-wakeup.bin" ]; then
  note "next-wakeup is not the Inkboard wrapper; next-wakeup.bin left in place"
fi

# 2. dash.sh and local files
for f in dash.sh local/fetch-dashboard.sh local/env.sh; do
  if [ -f "$DEST/$f.orig" ]; then
    mv -f "$DEST/$f.orig" "$DEST/$f"
    note "$f restored from $f.orig"
  elif [ -f "$DEST/$f" ] && grep -q 'Inkboard' "$DEST/$f" 2>/dev/null; then
    if [ "$f" = dash.sh ]; then
      note "no dash.sh.orig: the Inkboard dash.sh stays (kindle-dash needs a dash.sh)"
    else
      rm -f "$DEST/$f"
      note "$f removed (Inkboard file, no backup)"
    fi
  fi
done

# 3. state and temp files
rm -f "$DEST"/local/state/inkboard-* "$DEST"/local/state/.inkboard-* "$DEST"/local/state/.curl-* \
  "$DEST"/local/state/.headers-* "$DEST"/local/state/.errors-* "$DEST"/local/state/.pid-* \
  "$DEST"/local/state/.rc-* "$DEST"/local/state/.fired-* "$DEST"/local/state/.last-* "$DEST"/.inkboard-*.png
rmdir "$DEST/local/state" 2>/dev/null || true

for f in "$DEST"/next-wakeup.orig* "$DEST"/dash.sh.orig.* "$DEST"/local/*.orig.*; do
  [ -e "$f" ] && note "left in place: $f"
done
note "done; start kindle-dash again with $DEST/start.sh"
