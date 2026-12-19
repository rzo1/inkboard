# shellcheck shell=sh
# ADVERSARY cases for the Kindle-side scripts (adversary round 1).
#
# Sourced by kindle/test/run.sh at the end of the inner suite, so every case runs with
# dash, /bin/sh and busybox 1.28.3 ash and can use the suite's helpers (check, eq,
# render_fetch, run_fetch, client_path, wake, ...). Each case documents the defect it
# proves. MAJOR cases and fixed MINOR cases always run; the rebutted MINOR case only with
# INKBOARD_ADVERSARY_MINOR=1.
#
# shellcheck disable=SC2154,SC2034  # variables come from run.sh's inner()

adv_now() {
  date +%s
}

# adv_server MODE [ARGS...]: start adversary_server.py, set ADV_PID and ADV_URL
adv_server() {
  _m=$1
  shift
  ADV_DIR=$W/adv-$_m
  rm -rf "$ADV_DIR"
  mkdir -p "$ADV_DIR"
  $PY "$HERE/adversary_server.py" --dir "$ADV_DIR" --mode "$_m" "$@" &
  ADV_PID=$!
  _i=0
  while [ ! -s "$ADV_DIR/port" ]; do
    _i=$((_i + 1))
    [ "$_i" -le 100 ] || break
    sleep 0.1 2>/dev/null || sleep 1
  done
  ADV_URL="http://127.0.0.1:$(cat "$ADV_DIR/port" 2>/dev/null)"
}
adv_server_stop() {
  kill "$ADV_PID" 2>/dev/null
  wait "$ADV_PID" 2>/dev/null
}

adversary_cases() {
  echo "-- ADVERSARY (MAJOR)"
  cp "$KD/local/fetch-dashboard.sh" "$W/adv-fetch-up.sh"

  # MAJOR: no deadline over the whole exchange for busybox wget.
  # fetch-dashboard.sh passes INKBOARD_MAX_TIME to wget as -T, which busybox wget uses
  # as an *idle* timeout (retrieve_file_data resets its counter on every byte). A peer
  # that keeps sending one byte per second therefore keeps the Kindle awake (no
  # suspend, battery drain, display frozen) for as long as it likes, although
  # kindle/README.md promises "60 s total per attempt" and the project rules make "one deadline
  # over the whole HTTP exchange, including reading the body" mandatory. curl's
  # --max-time is the control case. (xh is only a Python stub here and is not judged.)
  for _c in $CLIENTS; do
    [ "$_c" = xh ] && continue
    adv_server drip --seconds 25
    render_fetch "$TOKEN" "$ADV_URL"
    seed_old
    _t0=$(adv_now)
    run_fetch "$_c" "$(client_path "$_c"):$BASEPATH" INKBOARD_MAX_TIME=3 INKBOARD_RETRIES=1
    _el=$(($(adv_now) - _t0))
    adv_server_stop
    check "ADVERSARY $_c: body dripping 1 B/s ends within the 3 s deadline (took ${_el}s, rc $RC)" \
      test "$_el" -le 10
    check "ADVERSARY $_c: dripped body not displayed" old_kept
  done
  cp "$W/adv-fetch-up.sh" "$KD/local/fetch-dashboard.sh"

  # Coverage gaps found by mutation (each of these production lines could be deleted
  # without any builder check failing). They pass today and pin the behaviour.
  printf '#!/bin/sh\necho 200000\n' >"$W/adv-bigbin"
  chmod +x "$W/adv-bigbin"
  check "ADVERSARY coverage: wrapper clamps 200000 s to MAX_SLEEP 86400" \
    eq "$(wake 2026-12-07T06:31:10+01:00 INKBOARD_NEXT_WAKEUP_BIN="$W/adv-bigbin" "INKBOARD_SCHEDULE=$SCHED")" 86400
  reset_rtc
  run_dash STUB_NEXT=0
  check "ADVERSARY coverage: dash.sh treats next-wakeup 0 as invalid (no 0 s alarm loop)" \
    contains "$W/dash.log" "returned '0', using 1800"
  make_root empty
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$STUBS:$DPATH:$BASEPATH" STUB_LIPC_signalStrength=08/10
  check "ADVERSARY coverage: leading zero is decimal, not octal (signalStrength 08/10 -> wifi=80)" \
    contains "$SRV/requests.log" "&wifi=80&"

  # MINOR cases fixed in round 1 (opt-in removed; the argv case below stays opt-in,
  # because the token in wget/xh argv is an accepted risk).
  echo "-- ADVERSARY (MINOR, fixed)"

  # MINOR: a token containing "@@" makes the rendered script refuse to run (exit 3,
  # "not rendered by Inkboard"), although the README contract says the token may have
  # "any characters". The device would never fetch again.
  render_fetch 'ab@@cd' "$SERVER"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok 'token=ab@@cd'
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "ADVERSARY MINOR: token containing @@ is accepted (rc $RC)" eq "$RC" 0
  cp "$W/adv-fetch-up.sh" "$KD/local/fetch-dashboard.sh"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"

  # MINOR: the reference renderer does not implement the README contract "reject values
  # containing newline or NUL" (the server is told to copy tool.py's rules).
  _nl='a
b'
  $PY "$HERE/tool.py" render "$KINDLE/fetch-dashboard.sh.tmpl" "$W/adv-nl.sh" \
    "INKBOARD_SERVER_URL=$SERVER" INKBOARD_TARGET_ID=kitchen-1 "INKBOARD_TOKEN=$_nl" \
    INKBOARD_SCRIPT_VERSION=1 INKBOARD_WIDTH=1072 INKBOARD_HEIGHT=1448 >/dev/null 2>&1
  check "ADVERSARY MINOR: tool.py render rejects a value with a newline" test "$?" -ne 0

  # MINOR: DST overlap. At 02:10 CEST on 2027-10-31 the next '0,30 * * * *' match is
  # 02:30 CEST (20 min); cron-parser's .latest() picks 02:30 CET, so the device sleeps
  # 80 min through the repeated hour (the playlist rule says it counts twice).
  printf '0,30 * * * *\n' >"$NW/local/state/inkboard-schedule"
  check "ADVERSARY MINOR: DST overlap 02:10 CEST -> 02:30 CEST is 1200 s" \
    eq "$(wake 2027-10-31T02:10:00+02:00)" 1200
  rm -f "$NW/local/state/inkboard-schedule"

  # MINOR: INKBOARD_MAX_BYTES is only checked after the download; a 64 MiB body is
  # written in full to /mnt/us (curl has --max-filesize, wget/xh could be capped).
  for _c in $CLIENTS; do
    [ "$_c" = xh ] && continue
    adv_server big --bytes 67108864
    render_fetch "$TOKEN" "$ADV_URL"
    seed_old
    run_fetch "$_c" "$(client_path "$_c"):$BASEPATH" INKBOARD_MAX_BYTES=1048576 INKBOARD_RETRIES=1
    adv_server_stop
    _sent=$(cat "$ADV_DIR/sent" 2>/dev/null || echo 0)
    check "ADVERSARY MINOR $_c: download aborted near INKBOARD_MAX_BYTES (accepted $_sent B)" \
      test "$_sent" -le 8388608
  done
  cp "$W/adv-fetch-up.sh" "$KD/local/fetch-dashboard.sh"

  [ "${INKBOARD_ADVERSARY_MINOR:-0}" = 1 ] || return 0
  echo "-- ADVERSARY (MINOR rebutted, INKBOARD_ADVERSARY_MINOR=1)"

  # MINOR: with wget (and xh) the URL including the token is a command-line argument,
  # visible in ps / /proc/*/cmdline; only the curl path hides it (-K -).
  if _real=$(PATH=$WGETBIN command -v wget 2>/dev/null); then
    mkdir -p "$W/adv-shim"
    printf '#!/bin/sh\nprintf "%%s\\n" "$*" >>"%s"\nexec "%s" "$@"\n' "$W/adv-argv.log" "$_real" >"$W/adv-shim/wget"
    chmod +x "$W/adv-shim/wget"
    : >"$W/adv-argv.log"
    run_fetch wget "$W/adv-shim:$BASEPATH"
    check "ADVERSARY MINOR wget: token not in the client's argv" not_contains "$W/adv-argv.log" "$TOKEN"
  fi
}
