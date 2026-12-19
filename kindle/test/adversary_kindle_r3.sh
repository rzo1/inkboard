# shellcheck shell=sh
# ADVERSARY cases for the Kindle-side scripts (adversary round 3).
#
# Sourced by kindle/test/run.sh after adversary_kindle_r2.sh, so every case runs with dash,
# /bin/sh and busybox 1.28.3 ash and can use the suite's helpers (check, eq, wake,
# run_dash, reset_rtc, render_fetch, run_fetch, adv_server, ...). Round 3 attacks the
# round-2 fixes: alarm-lag arithmetic under clock steps, the od/head fallbacks, the
# watchdog backstop, the start-up sweep and the zone/rule pairing of the stored POSIX
# rule. These cases found no open defect; they run by default as regression tests.
#
# shellcheck disable=SC2154,SC2034,SC2016  # variables come from run.sh's inner(); stub scripts in single quotes

adversary_cases_r3() {
  echo "-- ADVERSARY round 3 (MAJOR)"
  cp "$KD/local/fetch-dashboard.sh" "$W/r3-fetch-up.sh"

  # MAJOR (test gap on the device's deadline path): deadline_style() probes the timeout
  # applet with "timeout -t 5 true" / "timeout -k 2 5 true" / "timeout 5 true". timeout
  # execs "true" from PATH, and the suite runs the script with env -i PATH=$SYSBIN, which
  # has no "true" (run.sh's tool list). Every probe fails with 127 ("can't execute
  # 'true'"), DEADLINE_STYLE is empty and every "deadline (auto)" case, the TERM-ignoring
  # case below and all other fetch cases run the watchdog-only path. The path the Kindle
  # actually uses (busybox 1.28.3 "timeout -t 25" + backstop at +3 s) and the coreutils
  # "-k 2" path (round-2 fix 8) are never executed by the suite, although the README says
  # the deadline is "tested with curl, wget and xh and both mechanisms". run.sh's own
  # DEADLINE_KIND probe runs under the outer PATH (where true exists) and so believes the
  # applet is used. Manual check (busybox 1.28.3, /bin/true present): TERM-ignoring client
  # ended after 8 s with MAX_TIME=3 (timeout -t TERM at 3 s, backstop TERM 6 s, KILL 8 s),
  # i.e. the production code works; only its proof is missing.
  if [ -e "$SYSBIN/timeout" ]; then
    seed_old
    run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH" INKBOARD_RETRIES=1
    check "ADVERSARY R3 MAJOR: with a timeout applet in PATH the fetch script uses it (auto mode is not watchdog-only)" \
      not_contains "$W/err" ", watchdog),"
  fi
  echo "-- ADVERSARY round 3 (regression)"

  # ---------------------------------------------------------------- dash.sh alarm lag
  # The date shim (run.sh) answers 1000 for the first "date +%s" (cycle start) and
  # 1000 + STUB_CYCLE afterwards. next-wakeup says 300 s.
  # Clock stepped back by 100 s during the cycle (NTP correction of a fast clock): the
  # negative elapsed time must not lengthen the alarm beyond the next-wakeup value.
  reset_rtc
  rm -f "$W/datecount"
  run_dash PATH="$W/dateshim:$DB:$SYSBIN" STUB_DATE_FILE="$W/datecount" STUB_CYCLE=-100
  check "ADVERSARY R3: clock stepped back 100 s during the cycle -> alarm 300 s, not 400" \
    eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1000300
  # Clock still at 1970 when the cycle started, set by NTP during the fetch: the huge
  # elapsed time clamps to the 20 s minimum (the next wake recomputes with a sane clock).
  reset_rtc
  rm -f "$W/datecount"
  run_dash PATH="$W/dateshim:$DB:$SYSBIN" STUB_DATE_FILE="$W/datecount" STUB_CYCLE=1796000000
  check "ADVERSARY R3: 1970 clock set to 2026 during the cycle -> 20 s minimum, no overflow" \
    eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1000020

  # ---------------------------------------------------------------- zone/rule pairing
  # Differential setup: zone Europe/Berlin, schedule '0 7 * * *', Mon 00:00 CET. With the
  # stored rule EET-2EEST (a rule that does NOT belong to Berlin) the fixed-offset pass
  # (Etc/GMT-2) yields 06:00 CET = 21600 s, within the 3600 s bound, so the result shows
  # whether the wrapper used the stored rule (21600) or ignored it (25200).
  printf 'Europe/Berlin\n' >"$NW/local/state/inkboard-timezone"
  printf '0 7 * * *\n' >"$NW/local/state/inkboard-schedule"
  printf 'EET-2EEST,M3.5.0/3,M10.5.0/4\nEurope/Berlin\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R3: control: a well-formed rule/zone pair is used (21600)" \
    eq "$(wake 2026-12-07T00:00:00+01:00)" 21600
  printf 'EET-2EEST,M3.5.0/3,M10.5.0/4\r\nEurope/Berlin\r\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R3: CRLF rule/zone file is not used" eq "$(wake 2026-12-07T00:00:00+01:00)" 25200
  printf 'EET-2EEST,M3.5.0/3,M10.5.0/4\nEurope/Berlin\r\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R3: CR on the zone line only is tolerated (stripped like blanks)" \
    eq "$(wake 2026-12-07T00:00:00+01:00)" 21600
  printf 'EET-2EEST,M3.5.0/3,M10.5.0/4\n\nEurope/Berlin\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R3: empty second line (zone on line 3): not used" eq "$(wake 2026-12-07T00:00:00+01:00)" 25200
  printf 'EET-2EEST,M3.5.0/3,M10.5.0/4\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R3: one-line file of the previous script version: not used" \
    eq "$(wake 2026-12-07T00:00:00+01:00)" 25200
  printf 'EET-2EEST,M3.5.0/3,M10.5.0/4\nEurope/Berlinx\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R3: zone line with a suffix: not used" eq "$(wake 2026-12-07T00:00:00+01:00)" 25200
  printf '\nEurope/Berlin\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R3: empty rule line: no error, zone result" eq "$(wake 2026-12-07T00:00:00+01:00)" 25200
  rm -f "$NW/local/state/inkboard-tz-posix" "$NW/local/state/inkboard-timezone" "$NW/local/state/inkboard-schedule"

  # ---------------------------------------------------------------- od fallback speed
  # Without od -j/-N the PNG checks use dd bs=1 skip=N count=M. On a regular file busybox
  # dd seeks, so even an 8 MiB file costs 36 one-byte reads, not 8 million.
  _fns=$W/r3-png-fns.sh
  for _fn in trim as_int file_size hex_bytes png_ok; do
    sed -n "/^$_fn() {/,/^}/p" "$KD/local/fetch-dashboard.sh"
  done >"$_fns"
  $PY -c 'import struct, sys, zlib
ihdr = struct.pack(">IIBBBBB", 1072, 1448, 8, 0, 0, 0, 0)
chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
with open(sys.argv[1], "wb") as f:
    f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", b"\0" * (8 * 1024 * 1024 - 200)) + chunk(b"IEND", b""))' "$W/r3-big.png"
  _t0=$(date +%s)
  _why=$("$SUT" -c '. "$1"; OD_SEEK=false INKBOARD_MAX_BYTES=999999999 INKBOARD_WIDTH=1072 INKBOARD_HEIGHT=1448; png_ok "$2"; echo "rc=$?"' \
    sh "$_fns" "$W/r3-big.png" 2>&1)
  _el=$(($(date +%s) - _t0))
  check "ADVERSARY R3: dd fallback accepts an 8 MiB PNG ($_why)" eq "$_why" rc=0
  check "ADVERSARY R3: dd fallback reads only header and trailer (${_el}s for 8 MiB)" test "$_el" -le 3
  rm -f "$W/r3-big.png"

  # ---------------------------------------------------------------- direct write (no head -c)
  # Without head -c an oversized body is written directly; it must be rejected and the
  # partial file removed (the image stays, no temp file left).
  mkdir -p "$W/r3-nohead"
  printf '#!/bin/sh\nfor a in "$@"; do case $a in -c*) echo "head: invalid option" >&2; exit 1 ;; esac; done\nexec %s "$@"\n' \
    "$SYSBIN/head" >"$W/r3-nohead/head"
  chmod +x "$W/r3-nohead/head"
  adv_server big --bytes 16777216
  render_fetch "$TOKEN" "$ADV_URL"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$W/r3-nohead:$DPATH:$BASEPATH" INKBOARD_RETRIES=1
  adv_server_stop
  check "ADVERSARY R3 $DEFAULT_CLIENT: no head -c, 16 MiB body -> rejected as png (rc $RC)" \
    eq "$RC/$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" 5/png
  check "ADVERSARY R3 $DEFAULT_CLIENT: no head -c, 16 MiB body -> image kept" old_kept
  check "ADVERSARY R3 $DEFAULT_CLIENT: no head -c, 16 MiB body -> partial file removed" no_temp_files
  cp "$W/r3-fetch-up.sh" "$KD/local/fetch-dashboard.sh"

  # ---------------------------------------------------------------- watchdog backstop
  # A client that ignores SIGTERM (busybox 1.28.3 timeout -t only sends TERM): the
  # backstop must KILL it, the attempt must end and the client must not outlive the run.
  mkdir -p "$W/r3-deaf"
  printf '#!/usr/bin/env python3\nimport os, signal, sys, time\nsignal.signal(signal.SIGTERM, signal.SIG_IGN)\nopen(os.environ["R3_PIDFILE"], "w").write(str(os.getpid()))\ntime.sleep(60)\n' \
    >"$W/r3-deaf/curl"
  chmod +x "$W/r3-deaf/curl"
  rm -f "$W/r3-deaf.pid"
  seed_old
  _t0=$(date +%s)
  run_fetch curl "$W/r3-deaf:$BASEPATH" INKBOARD_HTTP_CLIENT=curl INKBOARD_RETRIES=1 INKBOARD_MAX_TIME=3 \
    R3_PIDFILE="$W/r3-deaf.pid"
  _el=$(($(date +%s) - _t0))
  _dp=$(cat "$W/r3-deaf.pid" 2>/dev/null)
  check "ADVERSARY R3: TERM-ignoring client ends within deadline + backstop (took ${_el}s)" test "$_el" -le 12
  check "ADVERSARY R3: TERM-ignoring client -> rc 1, last=timeout" \
    eq "$RC/$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" 1/timeout
  check "ADVERSARY R3: TERM-ignoring client does not outlive the run" eval '[ -n "$_dp" ] && ! kill -0 "$_dp" 2>/dev/null'
  [ -n "$_dp" ] && kill -9 "$_dp" 2>/dev/null
  check "ADVERSARY R3: TERM-ignoring client: no temp files" no_temp_files

  # ---------------------------------------------------------------- start-up sweep
  # Paths with spaces; old state files, dash.png's siblings and user files must survive,
  # only our own stale temp files go.
  SP="$W/k d"
  rm -rf "$SP"
  mkdir -p "$SP/local/state"
  render_fetch "$TOKEN" "$SERVER" "$SP/local/fetch-dashboard.sh"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
  printf 'old\n' >"$SP/local/state/.curl-9"
  printf 'old\n' >"$SP/local/state/.inkboard-timezone-9"
  printf 'old\n' >"$SP/.inkboard-9.png"
  printf '0,30 * * * *\n' >"$SP/local/state/inkboard-schedule"
  printf 'notes\n' >"$SP/local/state/notes.txt"
  printf 'sleep\n' >"$SP/sleeping.png"
  printf 'user\n' >"$SP/inkboard-photo.png"
  printf 'user\n' >"$SP/.inkboard-notes.txt"
  touch -t 202001010000 "$SP/local/state/.curl-9" "$SP/local/state/.inkboard-timezone-9" "$SP/.inkboard-9.png" \
    "$SP/local/state/inkboard-schedule" "$SP/local/state/notes.txt" "$SP/sleeping.png" "$SP/inkboard-photo.png" \
    "$SP/.inkboard-notes.txt"
  r3_sweep() { # PATH-PREFIX
    env -i PATH="$1$DPATH:$BASEPATH" HOME="$W" INKBOARD_SYSROOT="$ROOT" INKBOARD_RETRY_DELAY=0 \
      INKBOARD_HTTP_CLIENT="$DEFAULT_CLIENT" INKBOARD_XH="$XH" \
      "$SUT" "$SP/local/fetch-dashboard.sh" "$SP/dash.png" >"$W/out" 2>"$W/err"
  }
  r3_sweep ""
  check "ADVERSARY R3: path with a space: fetch ok" eq "$?/$(od -An -tx1 -N4 "$SP/dash.png" 2>/dev/null | tr -d ' \n')" 0/89504e47
  check "ADVERSARY R3: sweep (path with a space) removes stale .curl-* and .inkboard-*" \
    eval '[ ! -e "$SP/local/state/.curl-9" ] && [ ! -e "$SP/local/state/.inkboard-timezone-9" ] && [ ! -e "$SP/.inkboard-9.png" ]'
  check "ADVERSARY R3: sweep keeps old state, user files and other PNGs" \
    eval '[ -e "$SP/local/state/inkboard-schedule" ] && [ -e "$SP/local/state/notes.txt" ] && [ -e "$SP/sleeping.png" ] && [ -e "$SP/inkboard-photo.png" ] && [ -e "$SP/.inkboard-notes.txt" ]'
  # find without -mmin (busybox FEATURE_FIND_MMIN off): nothing deleted, fetch unaffected
  mkdir -p "$W/r3-nommin"
  printf '#!/bin/sh\nfor a in "$@"; do [ "$a" = -mmin ] && { echo "find: unrecognized: -mmin" >&2; exit 1; }; done\nexec %s "$@"\n' \
    "$(command -v find)" >"$W/r3-nommin/find"
  chmod +x "$W/r3-nommin/find"
  printf 'old\n' >"$SP/local/state/.curl-8"
  touch -t 202001010000 "$SP/local/state/.curl-8"
  r3_sweep "$W/r3-nommin:"
  _rc=$?
  check "ADVERSARY R3: find without -mmin: fetch still ok, no error logged" \
    eval '[ "$_rc" = 0 ] && ! grep -q "find:" "$W/err"'
  check "ADVERSARY R3: find without -mmin: nothing swept" test -e "$SP/local/state/.curl-8"
  rm -rf "$SP"

  cp "$W/r3-fetch-up.sh" "$KD/local/fetch-dashboard.sh"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
}
