# shellcheck shell=sh
# ADVERSARY cases for the Kindle-side scripts (adversary round 4).
#
# Sourced by kindle/test/run.sh after adversary_kindle_r3.sh, so every case runs with dash,
# /bin/sh and busybox 1.28.3 ash and can use the suite's helpers (check, eq, run_fetch,
# adv_server, render_fetch, seed_old, no_temp_files, ...). Round 4 attacks the round-3 fix
# (timeout probe with "sleep 0", every deadline mechanism per client): timeouts that
# accept a syntax but do not enforce it, timeouts that reject every syntax, and a PATH
# without sleep. Regression cases run by default; the MINOR case is opt-in
# (INKBOARD_ADVERSARY_MINOR=1).
#
# shellcheck disable=SC2154,SC2034,SC2016  # variables come from run.sh's inner(); stub scripts in single quotes

adversary_cases_r4() {
  echo "-- ADVERSARY round 4 (regression)"
  cp "$KD/local/fetch-dashboard.sh" "$W/r4-fetch-up.sh"

  # A timeout that accepts the busybox <= 1.29 syntax but never signals (a broken or
  # foreign "timeout" on some firmware): the probe says "old", so only the watchdog
  # backstop (deadline + 3 s, TERM) can end a dripping body. Without the backstop the
  # attempt would run until the server gives up (25 s here). The client obeys TERM.
  mkdir -p "$W/r4-lying"
  printf '#!/bin/sh\n[ "$1" = -t ] || exit 1\nshift 2\nexec "$@"\n' >"$W/r4-lying/timeout"
  chmod +x "$W/r4-lying/timeout"
  adv_server drip --seconds 25
  render_fetch "$TOKEN" "$ADV_URL"
  seed_old
  _t0=$(date +%s)
  run_fetch "$DEFAULT_CLIENT" "$W/r4-lying:$DPATH:$BASEPATH" INKBOARD_RETRIES=1 INKBOARD_MAX_TIME=3
  _el=$(($(date +%s) - _t0))
  adv_server_stop
  check "ADVERSARY R4: non-enforcing 'timeout -t' detected as old" contains "$W/err" "(deadline 3s, old),"
  # (curl also stops itself at --max-time 3; busybox wget and xh rely on the backstop)
  check "ADVERSARY R4: non-enforcing 'timeout -t': backstop ends the dripping body (took ${_el}s, allowed <= 8)" \
    test "$_el" -le 8
  check "ADVERSARY R4: non-enforcing 'timeout -t': rc 1, last=timeout, image kept" \
    eq "$RC/$(cat "$KD/local/state/inkboard-last" 2>/dev/null)/$(cat "$KD/dash.png")" 1/timeout/OLD-IMAGE
  check "ADVERSARY R4: non-enforcing 'timeout -t': no temp files" no_temp_files

  # A timeout that rejects every syntax (exit 1, like a usage error): watchdog only,
  # a healthy server still delivers.
  mkdir -p "$W/r4-reject"
  printf '#!/bin/sh\necho "timeout: usage" >&2\nexit 1\n' >"$W/r4-reject/timeout"
  chmod +x "$W/r4-reject/timeout"
  cp "$W/r4-fetch-up.sh" "$KD/local/fetch-dashboard.sh"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$W/r4-reject:$DPATH:$BASEPATH" INKBOARD_RETRIES=1
  check "ADVERSARY R4: timeout rejecting every syntax -> watchdog, fetch ok" \
    eq "$RC/$(grep -c ', watchdog),' "$W/err")" 0/1

  # The watchdog's FIRED marker is the only timeout signal for a client that exits on TERM
  # with an ordinary error code (here 1, not 143/137/124/28). Mutation evidence: deleting
  # ': >"$FIRED"' from watchdog() left the whole suite green, because every other client
  # dies of the signal and the exit-code fallback classifies it.
  mkdir -p "$W/r4-term1"
  printf '#!/bin/sh\nsleep 60 >/dev/null 2>&1 &\np=$!\ntrap '"'"'kill $p; exit 1'"'"' TERM\nwait $p\n' >"$W/r4-term1/client"
  chmod +x "$W/r4-term1/client"
  ln -sf "$W/r4-term1/client" "$W/r4-term1/curl"
  ln -sf "$W/r4-term1/client" "$W/r4-term1/wget"
  if [ "$DEFAULT_CLIENT" = xh ]; then
    _tp=$BASEPATH
    _tx=INKBOARD_XH="$W/r4-term1/client"
  else
    _tp="$W/r4-term1:$BASEPATH"
    _tx=INKBOARD_XH="$XH"
  fi
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$_tp" INKBOARD_RETRIES=1 INKBOARD_MAX_TIME=3 INKBOARD_DEADLINE_MODE=watchdog "$_tx"
  check "ADVERSARY R4: watchdog TERM, client exits 1 -> rc 1, last=timeout" \
    eq "$RC/$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" 1/timeout
  check "ADVERSARY R4: watchdog TERM, client exits 1 -> logged as deadline" contains "$W/err" "within 3s (deadline)"
  check "ADVERSARY R4: watchdog TERM, client exits 1 -> no temp files" no_temp_files

  # firmware string with CR line end and model/fw characters that must not reach the query raw
  make_root empty
  printf 'Kindle 5.16.2.1.1 (4479530001)\r\n' >"$ROOT/etc/prettyversion.txt"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "ADVERSARY R4: prettyversion.txt with CRLF -> fw=5.16.2.1.1" contains "$SRV/requests.log" "&fw=5.16.2.1.1&"
  rm -f "$ROOT/etc/prettyversion.txt"
  printf 'System Software Version: 5.16 beta (x&y=z) "q"\n' >"$ROOT/etc/version.txt"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "ADVERSARY R4: version.txt with blanks and URL metacharacters -> sanitized fw" \
    contains "$SRV/requests.log" "&fw=5.16betaxyzq&script=1"
  make_root empty

  # (MINOR fixed in the builder's round-4 commit: opt-in removed, assertions unchanged)
  echo "-- ADVERSARY round 4 (MINOR, fixed)"

  # MINOR: the watchdog counts with "sleep 1" and never checks that sleep runs. Without a
  # sleep binary in PATH every "sleep 1" fails at once, the watchdog "fires" after 0 s and
  # kills the client: every fetch against a healthy server fails as last=timeout
  # ("no complete answer within 25s (deadline)" after 0 s). The timeout probes fail too
  # (timeout execs sleep from PATH), so a present timeout applet is not used either.
  # Expected: a startup check (have sleep) with a clear log line, or a deadline that does
  # not depend on sleep succeeding; at least not a misleading "deadline" after 0 s.
  mkdir -p "$W/r4-nosleep"
  for _f in "$SYSBIN"/*; do
    [ "$(basename "$_f")" = sleep ] || ln -sf "$_f" "$W/r4-nosleep/$(basename "$_f")"
  done
  _np=$W/r4-nosleep
  [ "$DEFAULT_CLIENT" = xh ] || _np="$DPATH:$W/r4-nosleep"
  seed_old
  _t0=$(date +%s)
  run_fetch "$DEFAULT_CLIENT" "$_np" INKBOARD_RETRIES=1
  _el=$(($(date +%s) - _t0))
  check "ADVERSARY R4 MINOR: no sleep binary: healthy server, fetch not killed as 'deadline' after ${_el}s (rc $RC, last=$(cat "$KD/local/state/inkboard-last" 2>/dev/null))" \
    eval '[ "$RC" = 0 ] || ! grep -q "(deadline)" "$W/err"'

  cp "$W/r4-fetch-up.sh" "$KD/local/fetch-dashboard.sh"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
}
