# shellcheck shell=sh
# ADVERSARY cases for the Kindle-side scripts (adversary round 2).
#
# Sourced by kindle/test/run.sh after adversary_kindle.sh, so every case runs with dash,
# /bin/sh and busybox 1.28.3 ash and can use the suite's helpers. All cases of this round
# are MINOR. Status after the fixes in 5e33278 (adversary round 3): the zone/rule pairing,
# head -c and install.sh cases are fixed and run by default; the curl connect-timeout case
# is rebutted (on macOS, the only stage with curl, a full accept queue still completes the
# handshake: real curl reports time_connect 0.0002 s and "Operation timed out after
# 10008 ms with 0 bytes received", i.e. a stalled server, for which last=timeout is right)
# and stays opt-in (INKBOARD_ADVERSARY_MINOR=1). Each case documents the defect it proved.
#
# shellcheck disable=SC2154,SC2034,SC2016  # variables come from run.sh's inner(); stub scripts in single quotes

adversary_cases_r2() {
  echo "-- ADVERSARY round 2 (MINOR, fixed)"
  cp "$KD/local/fetch-dashboard.sh" "$W/r2-fetch-up.sh"

  # MINOR: zone/rule pairing. fetch-dashboard.sh drops the stored POSIX rule when a new
  # zone arrives *without* X-Inkboard-Tz-Posix, but not when the rule header is present
  # and invalid (store_hint keeps the old rule, line ~735 only checks for an empty
  # header). The old zone's rule (Berlin) is then combined with the new zone (New York):
  # the wrapper's fixed-offset pass (Etc/GMT-1) is "confirmed" by the same wrong rule
  # and the device wakes 6 h early, logged as "repeated hour before a DST change".
  make_root empty
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN" \
    header.X-Inkboard-Timezone=Europe/Berlin 'header.X-Inkboard-Tz-Posix=CET-1CEST,M3.5.0,M10.5.0/3'
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN" \
    header.X-Inkboard-Timezone=America/New_York 'header.X-Inkboard-Tz-Posix=EST5EDT;M3.2.0,M11.1.0'
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "ADVERSARY R2 MINOR: new zone + invalid rule header does not keep the old zone's rule" \
    test "$(cat "$KD/local/state/inkboard-tz-posix" 2>/dev/null)" != 'CET-1CEST,M3.5.0,M10.5.0/3'
  for _f in inkboard-timezone inkboard-tz-posix; do
    rm -f "$NW/local/state/$_f"
    [ -f "$KD/local/state/$_f" ] && cp "$KD/local/state/$_f" "$NW/local/state/$_f"
  done
  printf '0 7 * * *\n' >"$NW/local/state/inkboard-schedule"
  check "ADVERSARY R2 MINOR: New York 00:00 EST, '0 7 * * *' after that exchange -> 25200 s (not 3600)" \
    eq "$(wake 2026-12-07T00:00:00-05:00)" 25200
  # Same root cause from the wrapper side: any stored rule whose offset does not belong
  # to the stored zone is trusted. A sanity bound (fixed result must be exactly one DST
  # shift, <= 3600 s, earlier than the zone result) would reject it.
  printf 'America/New_York\n' >"$NW/local/state/inkboard-timezone"
  printf 'UTC0\n' >"$NW/local/state/inkboard-tz-posix"
  check "ADVERSARY R2 MINOR: rule that does not match the zone is not used for a 5 h early wake" \
    eq "$(wake 2026-12-07T00:00:00-05:00)" 25200
  rm -f "$NW/local/state/inkboard-timezone" "$NW/local/state/inkboard-tz-posix" "$NW/local/state/inkboard-schedule"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"

  # MINOR: the size cap depends on "head -c" (busybox FEATURE_FANCY_HEAD) with no
  # run-time check or fallback. Only od, wget, timeout, rtcwake, mktemp were verified in
  # the firmware dump (README). Without -c, head exits at once, the client dies of
  # SIGPIPE and *every* fetch fails (curl and wget paths): the device never updates.
  if [ "$DEFAULT_CLIENT" != xh ]; then
    mkdir -p "$W/r2-nohead"
    printf '#!/bin/sh\nfor a in "$@"; do case $a in -c*) echo "head: invalid option -- '"'"'c'"'"'" >&2; exit 1 ;; esac; done\nexec %s "$@"\n' \
      "$SYSBIN/head" >"$W/r2-nohead/head"
    chmod +x "$W/r2-nohead/head"
    seed_old
    run_fetch "$DEFAULT_CLIENT" "$W/r2-nohead:$DPATH:$BASEPATH" INKBOARD_RETRIES=1
    check "ADVERSARY R2 MINOR $DEFAULT_CLIENT: fetch still works with a head that has no -c (rc $RC)" eq "$RC" 0
  fi

  # MINOR: install.sh keeps local/state from a previous installation (e.g. the package of
  # another target). The wrapper prefers the stale server schedule/zone over the new
  # env.sh's INKBOARD_SCHEDULE/TIMEZONE (README: env.sh is "used by the wrapper until the
  # server has sent a newer one") until the first successful fetch, and forever if the
  # new target's fetch keeps failing (e.g. 401).
  if [ -d "$I/dashboard/local/state" ]; then
    printf '0 3 * * *\n' >"$I/dashboard/local/state/inkboard-schedule"
    printf 'Asia/Tokyo\n' >"$I/dashboard/local/state/inkboard-timezone"
    env -i PATH="$SYSBIN" "$SUT" "$I/pkg/install.sh" "$I/dashboard" >"$W/inst.log" 2>&1
    check "ADVERSARY R2 MINOR: install.sh drops the stored schedule of a previous installation" \
      test ! -e "$I/dashboard/local/state/inkboard-schedule"
    check "ADVERSARY R2 MINOR: install.sh drops the stored zone of a previous installation" \
      test ! -e "$I/dashboard/local/state/inkboard-timezone"
  fi

  # MINOR: curl exits 28 for a *connect* timeout too, which the script maps to
  # last=timeout and logs as "no complete answer within Ns (deadline)". An unreachable
  # server (SYNs dropped) is a network error, as with wget (README: timeout = per-attempt
  # deadline hit). Peer: a listening socket whose accept queue is full.
  # REBUTTED (round 3): this peer is a connect timeout only on Linux; on macOS (the only
  # stage with curl) the handshake completes and it is a stalled server. The connect
  # timeout itself is covered by the stub-curl case in run.sh.
  if [ "$DEFAULT_CLIENT" = curl ] && [ "${INKBOARD_ADVERSARY_MINOR:-0}" = 1 ]; then
    echo "-- ADVERSARY round 2 (MINOR, rebutted, INKBOARD_ADVERSARY_MINOR=1)"
    rm -f "$W/r2-bl.port"
    $PY -c 'import os, socket, sys, time
s = socket.socket(); s.bind(("127.0.0.1", 0)); s.listen(0)
cs = []
for i in range(16):
    c = socket.socket(); c.setblocking(False)
    try: c.connect(s.getsockname())
    except (BlockingIOError, OSError): pass
    cs.append(c)
time.sleep(0.5)
open(sys.argv[1] + ".tmp", "w").write(str(s.getsockname()[1])); os.replace(sys.argv[1] + ".tmp", sys.argv[1])
time.sleep(40)' "$W/r2-bl.port" &
    _blp=$!
    _i=0
    while [ ! -s "$W/r2-bl.port" ]; do
      _i=$((_i + 1))
      [ "$_i" -le 100 ] || break
      sleep 0.1 2>/dev/null || sleep 1
    done
    render_fetch "$TOKEN" "http://127.0.0.1:$(cat "$W/r2-bl.port" 2>/dev/null)"
    seed_old
    run_fetch curl "$CURLBIN:$BASEPATH" INKBOARD_RETRIES=1 INKBOARD_CONNECT_TIMEOUT=2 INKBOARD_MAX_TIME=10
    kill "$_blp" 2>/dev/null
    wait "$_blp" 2>/dev/null
    check "ADVERSARY R2 MINOR curl: connect timeout (rc $RC) is remembered as last=net, not timeout" \
      eq "$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" net
    check "ADVERSARY R2 MINOR curl: connect timeout is not logged as the 10 s deadline" \
      not_contains "$W/err" "within 10s (deadline)"
  fi

  cp "$W/r2-fetch-up.sh" "$KD/local/fetch-dashboard.sh"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
}
