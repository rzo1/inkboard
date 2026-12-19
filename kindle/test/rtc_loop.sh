#!/bin/sh
# Repeats the "RTC with a pending alarm" case N times (default 200) with the shell SH:
# dash.sh's real set_wake_alarm() against two fake_rtc.py FIFOs with kernel semantics
# (a new alarm is rejected while one is pending). Proves that the fake is deterministic.
#   rtc_loop.sh SH [N]
# Exit 0 only if every iteration ended with both RTCs at since_epoch + 300 and no
# rejected write.
SH=${1:?usage: rtc_loop.sh SH [N]}
N=${2:-200}
HERE=$(cd "$(dirname "$0")" && pwd)
PY=${PYTHON:-python3}
W=$(mktemp -d "${TMPDIR:-/tmp}/inkboard-rtc.XXXXXX") || exit 2
trap 'rm -rf "$W"' EXIT
sed -n '/^set_wake_alarm() {/,/^}/p' "$HERE/../dash.sh" >"$W/f.sh"
grep -q 'echo 0 >' "$W/f.sh" || { echo "set_wake_alarm not found in dash.sh"; exit 2; }

nap() { sleep 0.05 2>/dev/null || sleep 1; }
ok=0
bad=0
i=0
while [ "$i" -lt "$N" ]; do
  i=$((i + 1))
  C=$W/class
  rm -rf "$C"
  mkdir -p "$C/rtc0" "$C/rtc1"
  printf '1000000\n' >"$C/rtc0/since_epoch"
  printf '1000000\n' >"$C/rtc1/since_epoch"
  $PY "$HERE/fake_rtc.py" "$C/rtc0" &
  f0=$!
  $PY "$HERE/fake_rtc.py" "$C/rtc1" &
  f1=$!
  j=0
  while { [ ! -p "$C/rtc0/wakealarm" ] || [ ! -p "$C/rtc1/wakealarm" ]; } && [ "$j" -lt 200 ]; do
    j=$((j + 1))
    nap
  done
  # shellcheck disable=SC2016
  RTC=$W/none RTC_CLASS_DIR=$C "$SH" -c '. "$1"; set_wake_alarm 300' sh "$W/f.sh"
  rc=$?
  j=0
  while { ! grep -q -e '-> set' "$C/rtc0/writes.log" 2>/dev/null || ! grep -q -e '-> set' "$C/rtc1/writes.log" 2>/dev/null; } && [ "$j" -lt 100 ]; do
    j=$((j + 1))
    nap
  done
  kill "$f0" "$f1" 2>/dev/null
  wait "$f0" "$f1" 2>/dev/null
  a0=$(cat "$C/rtc0/alarm" 2>/dev/null)
  a1=$(cat "$C/rtc1/alarm" 2>/dev/null)
  if [ "$rc" = 0 ] && [ "$a0" = 1000300 ] && [ "$a1" = 1000300 ] &&
    ! grep -q EBUSY "$C/rtc0/writes.log" "$C/rtc1/writes.log"; then
    ok=$((ok + 1))
  else
    bad=$((bad + 1))
    echo "iteration $i: rc=$rc rtc0=$a0 rtc1=$a1"
    cat "$C/rtc0/writes.log" "$C/rtc1/writes.log" 2>/dev/null | sed 's/^/  /'
  fi
done
echo "rtc_loop $SH: $ok/$N ok, $bad failed"
[ "$bad" -eq 0 ]
