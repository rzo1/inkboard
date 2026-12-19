#!/bin/sh
# Tests for the Kindle-side scripts in kindle/.
#
#   kindle/test/run.sh                 all stages: host shells (dash, /bin/sh), busybox 1.28.3
#                                      ash in Docker (if Docker is available), shellcheck
#   kindle/test/run.sh --no-docker     skip the busybox stage
#   kindle/test/run.sh --inner NAME SH run the suite once with shell SH (used by the stages)
#
# Needs python3 (HTTP stub server, template renderer, next-wakeup stand-in). Everything
# runs in a temporary directory; the stub server listens on 127.0.0.1 on an ephemeral
# port and is stopped on exit (it also exits by itself after 15 minutes).
#
# SC2016: single-quoted $ is intended (stub scripts, sh -c snippets);
# SC2329: helper functions are called through check().
# shellcheck disable=SC2016,SC2329
set -u

HERE=$(cd "$(dirname "$0")" && pwd)
KINDLE=$(dirname "$HERE")
PY=${PYTHON:-python3}

# =========================================================================== inner suite

PASS=0
FAIL=0
ok() {
  PASS=$((PASS + 1))
  echo "  ok   $*"
}
nok() {
  FAIL=$((FAIL + 1))
  echo "  FAIL $*"
}
# check DESCRIPTION COMMAND...: pass if COMMAND succeeds
check() {
  _d=$1
  shift
  if "$@"; then ok "$_d"; else nok "$_d"; fi
}
eq() {
  [ "$1" = "$2" ] && return 0
  echo "    expected: $2"
  echo "    actual:   $1"
  return 1
}
contains() { # FILE STRING
  grep -F -q -- "$2" "$1" 2>/dev/null && return 0
  echo "    '$2' not found in $(basename "$1"):"
  sed 's/^/      | /' "$1" 2>/dev/null | head -n 20
  return 1
}
not_contains() { # FILE STRING
  grep -F -q -- "$2" "$1" 2>/dev/null || return 0
  echo "    '$2' found in $(basename "$1")"
  return 1
}
same_file() {
  cmp -s "$1" "$2"
}

inner() {
  NAME=$1
  SUT=$2
  echo "== suite: $NAME ($SUT)"
  W=$(mktemp -d "${TMPDIR:-/tmp}/inkboard-kindle-test.XXXXXX")
  SRV=$W/srv
  SERVER_PID=
  # shellcheck disable=SC2329
  cleanup_inner() {
    [ -n "$SERVER_PID" ] && kill "$SERVER_PID" 2>/dev/null && wait "$SERVER_PID" 2>/dev/null
    rm -rf "$W"
  }
  trap cleanup_inner EXIT
  trap 'exit 130' INT TERM

  # ---------------------------------------------------------------- tool directories
  SYSBIN=$W/sysbin
  mkdir -p "$SYSBIN"
  for t in awk basename cat chmod cmp cp cut date dd dirname env find grep head ls mkdir mv od rm sed sleep tail tr true wc python3; do
    p=$(command -v "$t" 2>/dev/null) || { echo "missing tool $t"; exit 2; }
    case $p in
      /*) ;;
      *) # a shell builtin (e.g. true): link the binary of the same name instead
        p=
        for d in /bin /usr/bin /bbbin /usr/local/bin; do
          [ -x "$d/$t" ] && { p=$d/$t; break; }
        done
        [ -n "$p" ] || { echo "missing tool $t (no binary)"; exit 2; }
        ;;
    esac
    ln -s "$p" "$SYSBIN/$t"
  done
  # optional: the timeout applet / coreutils timeout (busybox stage: "timeout -t SECS")
  if p=$(command -v timeout 2>/dev/null); then ln -s "$p" "$SYSBIN/timeout"; fi
  # BSD date (macOS) has no "-d @EPOCH"; busybox and GNU date have. Test shim only.
  if ! "$SYSBIN/date" -d @0 +%s >/dev/null 2>&1; then
    _real_date=$(command -v date)
    rm -f "$SYSBIN/date"
    printf '#!/bin/sh\n# test shim: BSD date lacks -d @EPOCH\nif [ "$1" = -d ]; then e=${2#@}; shift 2; exec %s -r "$e" "$@"; fi\nexec %s "$@"\n' \
      "$_real_date" "$_real_date" >"$SYSBIN/date"
    chmod +x "$SYSBIN/date"
  fi
  # Style the fetch script will detect, probed the same way under the same restricted
  # PATH (old = busybox <= 1.29 "-t SECS", newk = coreutils "-k", new = busybox >= 1.30)
  DEADLINE_KIND=watchdog
  if [ -e "$SYSBIN/timeout" ]; then
    if env -i PATH="$SYSBIN" timeout -t 5 sleep 0 >/dev/null 2>&1; then
      DEADLINE_KIND=old
    elif env -i PATH="$SYSBIN" timeout -k 2 5 sleep 0 >/dev/null 2>&1; then
      DEADLINE_KIND=newk
    elif env -i PATH="$SYSBIN" timeout 5 sleep 0 >/dev/null 2>&1; then
      DEADLINE_KIND=new
    fi
  fi
  echo "   (deadline mechanism by default: $DEADLINE_KIND)"
  # the same tools without "true" (the device need not have it as a binary)
  NOTRUE=$W/sysbin-notrue
  mkdir -p "$NOTRUE"
  for f in "$SYSBIN"/*; do
    [ "$(basename "$f")" = true ] || ln -s "$f" "$NOTRUE/$(basename "$f")"
  done
  # timeout emulations of the three dialects (test/fake_timeout.py)
  for d in bb128 coreutils bb130; do
    mkdir -p "$W/tmo-$d"
    printf '#!/bin/sh\nFAKE_TIMEOUT_DIALECT=%s exec python3 %s "$@"\n' "$d" "$HERE/fake_timeout.py" >"$W/tmo-$d/timeout"
    chmod +x "$W/tmo-$d/timeout"
  done
  CURLBIN=$W/curlbin
  WGETBIN=$W/wgetbin
  mkdir -p "$CURLBIN" "$WGETBIN"
  CLIENTS="xh"
  if p=$(command -v curl 2>/dev/null); then
    ln -s "$p" "$CURLBIN/curl"
    CLIENTS="curl $CLIENTS"
  fi
  if p=$(command -v wget 2>/dev/null); then
    ln -s "$p" "$WGETBIN/wget"
    CLIENTS="wget $CLIENTS"
  fi
  STUBS=$HERE/stubs
  XH=$STUBS/xh

  # ---------------------------------------------------------------- stub server
  mkdir -p "$SRV"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok
  $PY "$HERE/stub_server.py" --dir "$SRV" &
  SERVER_PID=$!
  i=0
  while [ ! -s "$SRV/port" ]; do
    i=$((i + 1))
    [ "$i" -le 100 ] || { echo "stub server did not start"; exit 2; }
    sleep 0.1 2>/dev/null || sleep 1
  done
  PORT=$(cat "$SRV/port")
  SERVER="http://127.0.0.1:$PORT"

  # ---------------------------------------------------------------- render
  TOKEN='Tk_4f9-Zq.~x'
  KD=$W/kd
  mkdir -p "$KD/local"
  render_fetch() { # TOKEN SERVER [OUT]
    $PY "$HERE/tool.py" render "$KINDLE/fetch-dashboard.sh.tmpl" "${3:-$KD/local/fetch-dashboard.sh}" \
      "INKBOARD_SERVER_URL=$2" INKBOARD_TARGET_ID=kitchen-1 "INKBOARD_TOKEN=$1" \
      INKBOARD_SCRIPT_VERSION=1 INKBOARD_WIDTH=1072 INKBOARD_HEIGHT=1448
  }
  render_fetch "$TOKEN" "$SERVER"
  check "rendered fetch script has no placeholders" not_contains "$KD/local/fetch-dashboard.sh" "@@INKBOARD_"
  check "rendered fetch script passes sh -n" "$SUT" -n "$KD/local/fetch-dashboard.sh"

  SCHED='30,33,36,39,42,45,48,51,54,57 6 * * 1-5;*/3 7 * * 1-5;0 8 * * 1-5;0,30 * * * *'
  $PY "$HERE/tool.py" render "$KINDLE/env.sh.tmpl" "$KD/local/env.sh" \
    INKBOARD_WIFI_TEST_HOST=192.168.1.10 INKBOARD_TIMEZONE=Europe/Berlin 'INKBOARD_TZ_POSIX=CET-1CEST,M3.5.0,M10.5.0/3' \
    'INKBOARD_FALLBACK_SCHEDULE=*/30 * * * *' "INKBOARD_SCHEDULE=$SCHED" INKBOARD_SLEEP_SCREEN_INTERVAL=86400
  # shellcheck disable=SC2016
  envout=$(env -i PATH="$SYSBIN" "$SUT" -c '. "$1"; printf "%s|%s|%s|%s|%s|%s" "$WIFI_TEST_IP" "$TIMEZONE" "$REFRESH_SCHEDULE" "$INKBOARD_SCHEDULE" "$SLEEP_SCREEN_INTERVAL" "$FULL_DISPLAY_REFRESH_RATE"' sh "$KD/local/env.sh")
  check "env.sh: sourced values survive quoting (spaces, *, ;)" eq "$envout" "192.168.1.10|Europe/Berlin|*/30 * * * *|$SCHED|86400|4"
  # shellcheck disable=SC2016
  envexp=$(env -i PATH="$SYSBIN" "$SUT" -c '. "$1"; env' sh "$KD/local/env.sh" | grep -c -e '^TIMEZONE=' -e '^REFRESH_SCHEDULE=' -e '^INKBOARD_SCHEDULE=' -e '^WIFI_TEST_IP=' -e '^SLEEP_SCREEN_INTERVAL=' -e '^INKBOARD_TZ_POSIX=CET-1CEST,M3.5.0,M10.5.0/3$')
  check "env.sh: variables are exported to dash.sh" eq "$envexp" 6
  # shellcheck disable=SC2016
  envbat=$(env -i PATH="$SYSBIN" "$SUT" -c '. "$1"; env' sh "$KD/local/env.sh" | grep -c -e '^ABORT_WINDOW=3$' -e '^ABORT_WINDOW_LONG=60$' -e '^INKBOARD_RETRIES=2$')
  check "env.sh: battery settings exported (abort window 3 s / 60 s, 2 fetch attempts)" eq "$envbat" 3

  # ---------------------------------------------------------------- sysroot fixtures
  ROOT=$W/root
  make_root() { # full | sysfs | garbage | empty
    rm -rf "$ROOT"
    mkdir -p "$ROOT/proc/net" "$ROOT/etc" "$ROOT/sys/class/power_supply/max77696-battery" \
      "$ROOT/sys/devices/system/wario_charger/wario_charger0" "$ROOT/mnt/us"
    case $1 in
      full | sysfs)
        printf 'G090G1XXXXXXXXXX\n' >"$ROOT/proc/usid"
        printf '12345.67 23456.78\n' >"$ROOT/proc/uptime"
        printf 'Kindle 5.16.2.1.1 (4479530001)\n' >"$ROOT/etc/prettyversion.txt"
        printf 'System Software Version: 001-juno_110101_pinot_wario-352853\n' >"$ROOT/etc/version.txt"
        printf 'MemTotal:         506212 kB\nMemFree:           40960 kB\nBuffers:            2048 kB\nCached:             8192 kB\n' >"$ROOT/proc/meminfo"
        printf 'Inter-| sta-|   Quality        |   Discarded packets               | Missed | WE\n face | tus | link level noise |  nwid  crypt   frag  retry   misc | beacon | 22\n wlan0: 0000   45.  -67.  -256        0      0      0      0      0        0\n' >"$ROOT/proc/net/wireless"
        printf '64\n' >"$ROOT/sys/class/power_supply/max77696-battery/capacity"
        printf 'Discharging\n' >"$ROOT/sys/class/power_supply/max77696-battery/status"
        printf '0\n' >"$ROOT/sys/devices/system/wario_charger/wario_charger0/charging"
        ;;
      garbage)
        printf 'X\n' >"$ROOT/proc/usid"
        printf 'abc def\n' >"$ROOT/proc/uptime"
        printf 'Kindle ../../etc/passwd\n' >"$ROOT/etc/prettyversion.txt"
        printf 'System Software Version: 001-juno <script>rm -rf /</script>&x=1\n' >"$ROOT/etc/version.txt"
        printf 'MemFree: lots kB\n' >"$ROOT/proc/meminfo"
        printf 'h1\nh2\n wlan0: 0000   45.  abc.  -256\n' >"$ROOT/proc/net/wireless"
        printf -- '-5\n' >"$ROOT/sys/class/power_supply/max77696-battery/capacity"
        printf 'Unknown\n' >"$ROOT/sys/class/power_supply/max77696-battery/status"
        printf 'yes\n' >"$ROOT/sys/devices/system/wario_charger/wario_charger0/charging"
        ;;
      empty) ;;
    esac
  }
  FULL_ENV="STUB_LIPC_battLevel=73 STUB_LIPC_isCharging=1 STUB_LIPC_signalStrength=3/5 STUB_LIPC_battTemperature=77 STUB_GASGAUGE_C=70% STUB_WPA_SIGNAL_POLL=RSSI=-40"
  DF_OUT='Filesystem           1K-blocks      Used Available Use% Mounted on
/dev/loop/0            3122000      1000   2097152   1% /mnt/us'

  # run_fetch CLIENT PATHDIRS [VAR=VALUE...]: runs the rendered script; sets RC
  run_fetch() {
    _client=$1
    _path=$2
    shift 2
    rm -f "$SRV/requests.log" "$SRV/count"
    env -i PATH="$_path" HOME="$W" INKBOARD_SYSROOT="$ROOT" INKBOARD_RETRY_DELAY=0 \
      INKBOARD_CONNECT_TIMEOUT=3 INKBOARD_MAX_TIME=10 INKBOARD_HTTP_CLIENT="$_client" INKBOARD_XH="$XH" \
      DEBUG=true "$@" "$SUT" "$KD/local/fetch-dashboard.sh" "$KD/dash.png" >"$W/out" 2>"$W/err"
    RC=$?
    cat "$W/out" "$W/err" >"$W/all"
  }
  requests() {
    if [ -f "$SRV/requests.log" ]; then wc -l <"$SRV/requests.log" | tr -d ' '; else echo 0; fi
  }
  last_request() {
    tail -n 1 "$SRV/requests.log" 2>/dev/null
  }
  seed_old() {
    printf 'OLD-IMAGE' >"$KD/dash.png"
    rm -rf "$KD/local/state"
  }
  no_temp_files() {
    _left=
    for _f in "$KD"/.inkboard-* "$KD"/local/state/.headers-* "$KD"/local/state/.errors-* \
      "$KD"/local/state/.inkboard-* "$KD"/local/state/.last-* "$KD"/local/state/.curl-* \
      "$KD"/local/state/.pid-* "$KD"/local/state/.rc-* "$KD"/local/state/.fired-*; do
      [ -e "$_f" ] && _left="$_left $(basename "$_f")"
    done
    eq "$_left" ""
  }
  old_kept() {
    eq "$(cat "$KD/dash.png")" OLD-IMAGE
  }
  BASEPATH="$SYSBIN"
  P="/api/targets/kitchen-1/image.png"
  DEFAULT_CLIENT=${CLIENTS%% *}
  client_path() {
    case $1 in
      curl) echo "$CURLBIN" ;;
      wget) echo "$WGETBIN" ;;
      xh) echo "$W/none" ;;
    esac
  }
  DPATH=$(client_path "$DEFAULT_CLIENT")

  # ---------------------------------------------------------------- telemetry
  echo "-- telemetry (client $DEFAULT_CLIENT)"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"

  make_root full
  seed_old
  # shellcheck disable=SC2086
  run_fetch "$DEFAULT_CLIENT" "$STUBS:$DPATH:$BASEPATH" $FULL_ENV STUB_DF="$DF_OUT"
  check "all tools: exit 0" eq "$RC" 0
  check "all tools: exact query" eq "$(last_request)" "$P?token=$TOKEN&battery=73&charging=1&wifi=60&fw=5.16.2.1.1&model=0G1&uptime=12345&temp=25&storage=2048&mem=50&script=1"
  check "all tools: image replaced by the served PNG" eq "$(od -An -tx1 -N8 "$KD/dash.png" | tr -d ' \n')" 89504e470d0a1a0a
  check "all tools: no temp files left" no_temp_files
  check "all tools: token not in output (DEBUG=true in env)" not_contains "$W/all" "$TOKEN"
  check "all tools: serial number not sent or logged" not_contains "$W/all" "G090G1X"
  check "all tools: serial number not in request" not_contains "$SRV/requests.log" "G090G1X"

  make_root sysfs
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH" STUB_DF="$DF_OUT"
  check "no Kindle tools, sysfs/proc fallbacks: exit 0" eq "$RC" 0
  check "no Kindle tools, sysfs/proc fallbacks: exact query" eq "$(last_request)" "$P?token=$TOKEN&battery=64&charging=0&wifi=66&fw=5.16.2.1.1&model=0G1&uptime=12345&mem=50&script=1"

  make_root sysfs
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$STUBS:$DPATH:$BASEPATH" STUB_LIPC_battLevel='Failed to get property' STUB_GASGAUGE_C=' 42%' STUB_WPA_SIGNAL_POLL='RSSI=-60
LINKSPEED=65' STUB_LIPC_signalStrength=''
  check "lipc garbage -> gasgauge-info -c; wifi via /proc: exact query" eq "$(last_request)" "$P?token=$TOKEN&battery=42&charging=0&wifi=66&fw=5.16.2.1.1&model=0G1&uptime=12345&mem=50&script=1"

  rm -f "$ROOT/proc/net/wireless"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$STUBS:$DPATH:$BASEPATH" STUB_WPA_SIGNAL_POLL='RSSI=-60
LINKSPEED=65'
  check "wifi via wpa_cli when lipc and /proc are missing" eq "$(last_request)" "$P?token=$TOKEN&battery=64&charging=0&wifi=80&fw=5.16.2.1.1&model=0G1&uptime=12345&mem=50&script=1"

  make_root empty
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "tools and files missing: exit 0" eq "$RC" 0
  check "tools and files missing: only token and script" eq "$(last_request)" "$P?token=$TOKEN&script=1"

  make_root garbage
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$STUBS:$DPATH:$BASEPATH" STUB_LIPC_battLevel=abc STUB_GASGAUGE_C='1000%' \
    STUB_LIPC_isCharging=2 STUB_LIPC_signalStrength=9/5 STUB_WPA_SIGNAL_POLL='RSSI=foo' \
    STUB_LIPC_battTemperature=hot STUB_DF='garbage'
  check "garbage everywhere: exit 0" eq "$RC" 0
  check "garbage everywhere: only sanitized values" eq "$(last_request)" "$P?token=$TOKEN&fw=001-junoscriptrm-rfscriptx1&script=1"

  make_root full
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$STUBS:$DPATH:$BASEPATH" STUB_LIPC_battLevel=0000000000073 STUB_LIPC_isCharging=' 1 ' \
    STUB_LIPC_signalStrength='5/5' STUB_LIPC_battTemperature=-4
  check "over-long number rejected, padded values trimmed, old serial format" eq "$(last_request)" "$P?token=$TOKEN&battery=64&charging=1&wifi=100&fw=5.16.2.1.1&model=0G1&uptime=12345&temp=-20&mem=50&script=1"
  printf 'B024XXXXXXXXXXXX\n' >"$ROOT/proc/usid"
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "model code of a B-serial (Paperwhite 1) is characters 3-4" contains "$SRV/requests.log" "&model=24&"
  printf 'G090g1;rm\n' >"$ROOT/proc/usid"
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "model code with invalid characters is dropped" not_contains "$SRV/requests.log" "model="

  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH" INKBOARD_EXTRAS=0
  check "INKBOARD_EXTRAS=0 omits temp, storage, mem" not_contains "$SRV/requests.log" "mem="

  make_root empty
  seed_old
  cp "$KINDLE/next-wakeup" "$KD/next-wakeup"
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "Inkboard next-wakeup wrapper installed -> sched=1" eq "$(last_request)" "$P?token=$TOKEN&sched=1&script=1"
  printf 'STOCK-BINARY\n' >"$KD/next-wakeup"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "stock next-wakeup -> sched=0" eq "$(last_request)" "$P?token=$TOKEN&sched=0&script=1"
  rm -f "$KD/next-wakeup"

  # ---------------------------------------------------------------- server behaviour per client
  make_root empty
  for C in $CLIENTS; do
    CP="$(client_path "$C"):$BASEPATH"
    echo "-- server behaviour (client $C)"

    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN" \
      "header.X-Inkboard-Schedule=$SCHED" header.X-Inkboard-Timezone=Europe/Berlin header.X-Inkboard-Refresh=180 \
      'header.X-Inkboard-Tz-Posix=CET-1CEST,M3.5.0,M10.5.0/3'
    seed_old
    run_fetch "$C" "$CP"
    check "$C ok: exit 0" eq "$RC" 0
    check "$C ok: PNG written" eq "$(od -An -tx1 -N8 "$KD/dash.png" | tr -d ' \n')" 89504e470d0a1a0a
    check "$C ok: schedule stored" eq "$(cat "$KD/local/state/inkboard-schedule" 2>/dev/null)" "$SCHED"
    check "$C ok: time zone stored" eq "$(cat "$KD/local/state/inkboard-timezone" 2>/dev/null)" Europe/Berlin
    check "$C ok: POSIX TZ rule stored" eq "$(head -n 1 "$KD/local/state/inkboard-tz-posix" 2>/dev/null)" 'CET-1CEST,M3.5.0,M10.5.0/3'
    check "$C ok: POSIX TZ rule stored with its zone" eq "$(sed -n 2p "$KD/local/state/inkboard-tz-posix" 2>/dev/null)" Europe/Berlin
    check "$C ok: result remembered" eq "$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" ok
    check "$C ok: refresh hint logged" contains "$W/err" "next refresh in 180s"
    check "$C ok: no temp files" no_temp_files
    check "$C ok: one request" eq "$(requests)" 1

    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN" \
      'header.X-Inkboard-Schedule=30-59/3 6 * * 1-5' 'header.X-Inkboard-Timezone=../../etc/passwd'
    cp "$KD/local/state/inkboard-schedule" "$W/sched.before"
    run_fetch "$C" "$CP"
    check "$C invalid schedule header: image still updated" eq "$RC" 0
    check "$C invalid schedule header: previous schedule kept" same_file "$KD/local/state/inkboard-schedule" "$W/sched.before"
    check "$C invalid time zone header: previous zone kept" eq "$(cat "$KD/local/state/inkboard-timezone")" Europe/Berlin
    check "$C invalid headers: logged" contains "$W/err" "ignoring invalid X-Inkboard-Schedule"
    check "$C invalid zone header: stored rule kept" eq "$(head -n 1 "$KD/local/state/inkboard-tz-posix" 2>/dev/null)" 'CET-1CEST,M3.5.0,M10.5.0/3'
    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN" header.X-Inkboard-Timezone=America/New_York
    run_fetch "$C" "$CP"
    check "$C new zone without a rule: old rule dropped" test ! -e "$KD/local/state/inkboard-tz-posix"

    for mode in notpng wrongsize truncated empty; do
      $PY "$HERE/tool.py" config "$SRV/config.json" "mode=$mode" "token=$TOKEN"
      seed_old
      run_fetch "$C" "$CP"
      check "$C $mode: exit 5" eq "$RC" 5
      check "$C $mode: previous image kept" old_kept
      check "$C $mode: retried 3 times" eq "$(requests)" 3
      check "$C $mode: no temp files" no_temp_files
    done

    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok token=other-token
    seed_old
    run_fetch "$C" "$CP"
    check "$C wrong token (401): exit 4" eq "$RC" 4
    check "$C wrong token (401): no retry" eq "$(requests)" 1
    check "$C wrong token (401): previous image kept" old_kept
    check "$C wrong token (401): token not printed" not_contains "$W/all" "$TOKEN"

    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN" fail_first=2
    seed_old
    run_fetch "$C" "$CP"
    check "$C 500, 500, 200: exit 0 after retries" eq "$RC" 0
    check "$C 500, 500, 200: three requests" eq "$(requests)" 3

    $PY "$HERE/tool.py" config "$SRV/config.json" mode=status status=503 "token=$TOKEN"
    seed_old
    run_fetch "$C" "$CP" INKBOARD_RETRIES=2
    check "$C 503: exit 1, INKBOARD_RETRIES=2 respected" eq "$RC/$(requests)" 1/2
    check "$C 503: previous image kept" old_kept

    DOWN=$($PY "$HERE/tool.py" free-port)
    render_fetch "$TOKEN" "http://127.0.0.1:$DOWN" "$W/fetch-down.sh"
    cp "$KD/local/fetch-dashboard.sh" "$W/fetch-up.sh"
    cp "$W/fetch-down.sh" "$KD/local/fetch-dashboard.sh"
    seed_old
    run_fetch "$C" "$CP"
    check "$C server down: exit 1" eq "$RC" 1
    check "$C server down: previous image kept" old_kept
    check "$C server down: 3 attempts logged" contains "$W/err" "attempt 3/3"
    check "$C server down: token not printed" not_contains "$W/all" "$TOKEN"
    if [ "$C" = xh ]; then
      # xh/reqwest print the full URL on connection errors; the script must redact it
      check "$C server down: client error logged with the token redacted" contains "$W/err" "token=***&script=1"
    fi
    check "$C server down: no temp files" no_temp_files
    cp "$W/fetch-up.sh" "$KD/local/fetch-dashboard.sh"

    # token with shell and URL metacharacters
    SPECIAL=$($PY "$HERE/tool.py" special-token)
    SPECIAL_ENC=$($PY "$HERE/tool.py" urlencode "$SPECIAL")
    render_fetch "$SPECIAL" "$SERVER" "$W/fetch-special.sh"
    cp "$W/fetch-special.sh" "$KD/local/fetch-dashboard.sh"
    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$SPECIAL"
    seed_old
    run_fetch "$C" "$CP"
    check "$C special token: accepted by the server (decodes to the same token)" eq "$RC" 0
    check "$C special token: exact encoding" eq "$(last_request)" "$P?token=$SPECIAL_ENC&script=1"
    check "$C special token: raw token not printed" not_contains "$W/all" "$SPECIAL"
    check "$C special token: encoded token not printed" not_contains "$W/all" "$SPECIAL_ENC"
    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok token=nope
    run_fetch "$C" "$CP"
    check "$C special token, 401: nothing printed" not_contains "$W/all" "$SPECIAL_ENC"
    render_fetch "$SPECIAL" "http://127.0.0.1:$DOWN" "$KD/local/fetch-dashboard.sh"
    run_fetch "$C" "$CP"
    check "$C special token, server down: encoded token not printed" not_contains "$W/all" "$SPECIAL_ENC"
    check "$C special token, server down: raw token not printed" not_contains "$W/all" "$SPECIAL"
    cp "$W/fetch-up.sh" "$KD/local/fetch-dashboard.sh"
  done

  echo "-- client selection and configuration errors"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
  seed_old
  run_fetch auto "$BASEPATH" INKBOARD_XH="$W/none/xh"
  check "no HTTP client at all: exit 1, image kept" eq "$RC/$(cat "$KD/dash.png")" 1/OLD-IMAGE
  run_fetch auto "$BASEPATH"
  check "auto falls back to kindle-dash's xh" eq "$RC" 0
  env -i PATH="$BASEPATH" "$SUT" "$KD/local/fetch-dashboard.sh" >"$W/out" 2>&1
  check "missing output argument: exit 2" eq "$?" 2
  cp "$KINDLE/fetch-dashboard.sh.tmpl" "$W/unrendered.sh"
  env -i PATH="$BASEPATH" "$SUT" "$W/unrendered.sh" "$W/x.png" >"$W/out" 2>&1
  check "unrendered template refuses to run: exit 3" eq "$?" 3
  $PY "$HERE/tool.py" render --unchecked "$KINDLE/fetch-dashboard.sh.tmpl" "$W/badurl.sh" \
    'INKBOARD_SERVER_URL=http://x"y' INKBOARD_TARGET_ID=kitchen-1 INKBOARD_TOKEN=t \
    INKBOARD_SCRIPT_VERSION=1 INKBOARD_WIDTH=1072 INKBOARD_HEIGHT=1448
  env -i PATH="$BASEPATH" "$SUT" "$W/badurl.sh" "$W/x.png" >"$W/out" 2>&1
  check "server URL with a quote is rejected: exit 3" eq "$?" 3
  $PY "$HERE/tool.py" render --unchecked "$KINDLE/fetch-dashboard.sh.tmpl" "$W/badtarget.sh" \
    "INKBOARD_SERVER_URL=$SERVER" 'INKBOARD_TARGET_ID=../admin' INKBOARD_TOKEN=t \
    INKBOARD_SCRIPT_VERSION=1 INKBOARD_WIDTH=1072 INKBOARD_HEIGHT=1448
  env -i PATH="$BASEPATH" "$SUT" "$W/badtarget.sh" "$W/x.png" >"$W/out" 2>&1
  check "target id with path characters is rejected: exit 3" eq "$?" 3
  render_rejects() { # KEY=VALUE: the reference renderer refuses it
    ! $PY "$HERE/tool.py" render "$KINDLE/fetch-dashboard.sh.tmpl" "$W/rej.sh" \
      "INKBOARD_SERVER_URL=$SERVER" INKBOARD_TARGET_ID=kitchen-1 INKBOARD_TOKEN=t \
      INKBOARD_SCRIPT_VERSION=1 INKBOARD_WIDTH=1072 INKBOARD_HEIGHT=1448 "$1" >/dev/null 2>&1
  }
  check "tool.py render refuses a server URL with a quote" render_rejects 'INKBOARD_SERVER_URL=http://x"y'
  check "tool.py render refuses a target id with path characters" render_rejects 'INKBOARD_TARGET_ID=../admin'
  check "tool.py render refuses a non-numeric width" render_rejects 'INKBOARD_WIDTH=10x'
  check "tool.py render refuses a NUL-free but CR-containing token" render_rejects "INKBOARD_TOKEN=a$(printf '\r')b"
  check "tool.py render refuses an unknown key" render_rejects 'INKBOARD_FOO=1'
  env_rejects() { # KEY=VALUE for env.sh
    ! $PY "$HERE/tool.py" render "$KINDLE/env.sh.tmpl" "$W/rej.sh" INKBOARD_WIFI_TEST_HOST=h \
      INKBOARD_TIMEZONE=Europe/Berlin 'INKBOARD_TZ_POSIX=CET-1CEST,M3.5.0,M10.5.0/3' \
      'INKBOARD_FALLBACK_SCHEDULE=*/30 * * * *' 'INKBOARD_SCHEDULE=*/30 * * * *' \
      INKBOARD_SLEEP_SCREEN_INTERVAL=86400 "$1" >/dev/null 2>&1
  }
  check "tool.py render refuses an invalid schedule" env_rejects 'INKBOARD_SCHEDULE=30-59/3 6 * * 1-5'
  check "tool.py render refuses two expressions as fallback schedule" env_rejects 'INKBOARD_FALLBACK_SCHEDULE=0 * * * *;5 * * * *'
  check "tool.py render refuses a time zone with .." env_rejects 'INKBOARD_TIMEZONE=../etc'
  check "tool.py render refuses a POSIX rule that names a file" env_rejects 'INKBOARD_TZ_POSIX=:/etc/localtime'

  # ---------------------------------------------------------------- schedule validation
  echo "-- schedule validation (shared block)"
  for f in "$KINDLE/fetch-dashboard.sh.tmpl" "$KINDLE/next-wakeup"; do
    for b in inkboard-common inkboard-schedule; do
      sed -n "/^# >>> $b/,/^# <<< $b/p" "$f" >"$W/$(basename "$f").$b"
    done
  done
  check "common block identical in fetch script and wrapper" same_file "$W/fetch-dashboard.sh.tmpl.inkboard-common" "$W/next-wakeup.inkboard-common"
  check "schedule block identical in fetch script and wrapper" same_file "$W/fetch-dashboard.sh.tmpl.inkboard-schedule" "$W/next-wakeup.inkboard-schedule"
  cat "$W/next-wakeup.inkboard-common" "$W/next-wakeup.inkboard-schedule" >"$W/validate.sh"
  valid() {
    # shellcheck disable=SC2016
    env -i PATH="$SYSBIN" "$SUT" -c '. "$1"; schedule_list "$2"' sh "$W/validate.sh" "$1"
  }
  for s in '*/5 * * * *' '0,30 * * * *' '2,32 8-17 * * MON-FRI' '0 6 * * sun-sat' '0 0 1 1 0' '59 23 31 12 6' "$SCHED"; do
    check "valid: $s" valid "$s"
    check "valid (tool.py agrees): $s" "$PY" "$HERE/tool.py" validate-schedule "$s"
  done
  seventeen='0 * * * *'
  i=1
  while [ "$i" -lt 17 ]; do
    seventeen="$seventeen;0 * * * *"
    i=$((i + 1))
  done
  nl='0 6 * * 1
* * * * *'
  for s in '' '* * * *' '* * * * * *' '30-59/3 6 * * 1-5' '*/0 * * * *' '*/60 * * * *' '60 * * * *' \
    '0 24 * * *' '0 0 0 * *' '0 0 * 13 *' '0 0 * * 7' '5-1 * * * *' '1,,2 * * * *' ',1 * * * *' \
    'a * * * *' '0 6 * * MON-FUN' '* * * * * ; rm -rf /' '$(id) * * * *' '0 6 * * 1-2-3' "$nl" "$seventeen" '0 6 * * 1;;0 7 * * 1'; do
    check "invalid: $(printf '%s' "$s" | tr '\n' '|' | cut -c1-40)" eval '! valid "$s"'
    check "invalid (tool.py agrees): $(printf '%s' "$s" | tr '\n' '|' | cut -c1-40)" eval '! $PY "$HERE/tool.py" validate-schedule "$s"'
  done

  # ---------------------------------------------------------------- next-wakeup wrapper
  echo "-- next-wakeup wrapper"
  NW=$W/nw
  mkdir -p "$NW/local/state"
  cp "$KINDLE/next-wakeup" "$NW/next-wakeup"
  cp "$HERE/next_wakeup_stub.py" "$NW/next-wakeup.bin"
  chmod +x "$NW/next-wakeup" "$NW/next-wakeup.bin"
  wake() { # NOW [VAR=VALUE...] ; prints the wrapper's stdout, stderr in $W/nw.err
    _now=$1
    shift
    env -i PATH="$SYSBIN" INKBOARD_TEST_NOW="$_now" INKBOARD_NOW_EPOCH="$($PY "$HERE/tool.py" epoch "$_now")" \
      INKBOARD_TZ_POSIX='CET-1CEST,M3.5.0,M10.5.0/3' INKBOARD_ZONEINFO="$W/none" \
      ${PYTHONTZPATH:+PYTHONTZPATH="$PYTHONTZPATH"} "$@" \
      "$SUT" "$NW/next-wakeup" --schedule='*/30 * * * *' --timezone=Europe/Berlin 2>"$W/nw.err"
  }
  printf '%s\n' "$SCHED" >"$NW/local/state/inkboard-schedule"
  check "Mon 06:31:10 inside window -> 06:33" eq "$(wake 2026-12-07T06:31:10+01:00)" 110
  check "Mon 07:58:30 end of window -> 08:00" eq "$(wake 2026-12-07T07:58:30+01:00)" 90
  check "Mon 09:10 outside window -> baseline 09:30" eq "$(wake 2026-12-07T09:10:00+01:00)" 1200
  check "Sat 06:31:10 window is Mon-Fri -> baseline 07:00" eq "$(wake 2026-12-12T06:31:10+01:00)" 1730
  check "Sun 23:50 -> baseline midnight" eq "$(wake 2026-12-13T23:50:00+01:00)" 600
  check "source logged" contains "$W/nw.err" "server schedule"
  printf '0,30 * * * *\n' >"$NW/local/state/inkboard-schedule"
  check "DST gap 2027-03-28 01:50 CET -> 03:00 CEST is 10 min" eq "$(wake 2027-03-28T01:50:00+01:00)" 600
  check "MIN_SLEEP clamps 10 s to 20 s" eq "$(wake 2026-12-07T06:59:50+01:00)" 20
  printf '30-59/3 6 * * 1-5\n' >"$NW/local/state/inkboard-schedule"
  check "invalid state -> INKBOARD_SCHEDULE from env.sh" eq "$(wake 2026-12-07T06:31:10+01:00 "INKBOARD_SCHEDULE=$SCHED")" 110
  check "invalid state logged" contains "$W/nw.err" "ignoring invalid"
  check "invalid state, no env -> --schedule argument" eq "$(wake 2026-12-07T06:31:10+01:00)" 1730
  rm -f "$NW/local/state/inkboard-schedule"
  printf '../../x\n' >"$NW/local/state/inkboard-timezone"
  check "invalid stored zone ignored, --timezone used" eq "$(wake 2026-12-07T06:31:10+01:00 "INKBOARD_SCHEDULE=$SCHED")" 110
  printf 'America/New_York\n' >"$NW/local/state/inkboard-timezone"
  check "stored zone from the server wins over --timezone" eq "$(wake 2026-12-07T06:31:10+01:00 'INKBOARD_SCHEDULE=0 1 * * *')" 1730
  rm -f "$NW/local/state/inkboard-timezone"
  check "next-wakeup.bin missing -> fallback 1800" eq "$(wake 2026-12-07T06:31:10+01:00 INKBOARD_NEXT_WAKEUP_BIN="$W/none")" 1800
  check "missing binary logged" contains "$W/nw.err" "missing or not executable"
  printf '#!/bin/sh\necho garbage\n' >"$W/badbin"
  chmod +x "$W/badbin"
  check "next-wakeup.bin prints garbage -> fallback 1800" eq "$(wake 2026-12-07T06:31:10+01:00 INKBOARD_NEXT_WAKEUP_BIN="$W/badbin")" 1800
  check "INKBOARD_FALLBACK_INTERVAL honoured" eq "$(wake 2026-12-07T06:31:10+01:00 INKBOARD_NEXT_WAKEUP_BIN="$W/badbin" INKBOARD_FALLBACK_INTERVAL=900)" 900
  # shellcheck disable=SC2016
  out=$(env -i PATH="$SYSBIN" INKBOARD_TEST_NOW=2026-12-07T06:31:10+01:00 ${PYTHONTZPATH:+PYTHONTZPATH="$PYTHONTZPATH"} "$SUT" "$NW/next-wakeup" -s '*/30 * * * *' -tz Europe/Berlin 2>/dev/null)
  check "short options with separate values" eq "$out" 1730
  out=$(env -i PATH="$SYSBIN" "$SUT" "$NW/next-wakeup" 2>/dev/null)
  check "no arguments at all -> still a positive number" eq "$out" 1800

  # DST fall-back (repeated hour). 2027-10-31: 03:00 CEST -> 02:00 CET.
  printf '0,30 * * * *\n' >"$NW/local/state/inkboard-schedule"
  check "fall-back 01:50 CEST -> 02:00 CEST (first pass) is 600 s" eq "$(wake 2027-10-31T01:50:00+02:00)" 600
  check "repeated-hour fix logged" contains "$W/nw.err" "repeated hour before a DST change"
  check "fall-back 02:40 CET (second pass) -> 03:00 CET is 1200 s" eq "$(wake 2027-10-31T02:40:00+01:00)" 1200
  printf '0 6 * * *\n' >"$NW/local/state/inkboard-schedule"
  check "fall-back eve 22:00 CEST, '0 6' -> 06:00 CET (no early wake from the fixed offset)" eq "$(wake 2027-10-30T22:00:00+02:00)" 32400
  printf '0,30 * * * *\n' >"$NW/local/state/inkboard-schedule"
  check "without a POSIX rule no fix (documented limitation): 4800 s" eq "$(wake 2027-10-31T02:10:00+02:00 INKBOARD_TZ_POSIX=)" 4800
  printf 'Europe/Berlin\n' >"$NW/local/state/inkboard-timezone"
  printf 'CET-1CEST,M3.5.0,M10.5.0/3\nEurope/Berlin\n' >"$NW/local/state/inkboard-tz-posix"
  check "rule stored by the server is used with the stored zone" eq "$(wake 2027-10-31T02:10:00+02:00 INKBOARD_TZ_POSIX=)" 1200
  printf 'CET-1CEST,M3.5.0,M10.5.0/3\nEurope/Paris\n' >"$NW/local/state/inkboard-tz-posix"
  check "stored rule of another zone is ignored" eq "$(wake 2027-10-31T02:10:00+02:00 INKBOARD_TZ_POSIX=)" 4800
  printf 'CET-1CEST,M3.5.0,M10.5.0/3\n' >"$NW/local/state/inkboard-tz-posix"
  check "stored rule without its zone is ignored" eq "$(wake 2027-10-31T02:10:00+02:00 INKBOARD_TZ_POSIX=)" 4800
  printf 'EST5EDT,M3.2.0,M11.1.0\n' >"$NW/local/state/inkboard-tz-posix"
  printf 'America/New_York\n' >"$NW/local/state/inkboard-timezone"
  printf '30 2 * * *\n' >"$NW/local/state/inkboard-schedule"
  check "env.sh rule (Berlin) is not combined with a server zone (New York)" eq "$(wake 2027-10-31T02:10:00+02:00)" 22800
  rm -f "$NW/local/state/inkboard-tz-posix" "$NW/local/state/inkboard-timezone"
  ZI=${PYTHONTZPATH:-/usr/share/zoneinfo}
  if [ -r "$ZI/Europe/Berlin" ]; then
    check "rule from the zoneinfo footer when no rule is configured" eq "$(wake 2027-10-31T02:10:00+02:00 INKBOARD_TZ_POSIX= INKBOARD_ZONEINFO="$ZI")" 1200
  fi
  rm -f "$NW/local/state/inkboard-schedule"

  # ---------------------------------------------------------------- dash.sh (PW3 fixes)
  echo "-- dash.sh"
  DB=$W/dashbin
  mkdir -p "$DB"
  for t in eips stop initctl lipc-set-prop rtcwake; do ln -s "$HERE/dashstubs/logcall" "$DB/$t"; done
  ln -s "$HERE/dashstubs/sleep" "$DB/sleep"
  ln -s "$STUBS/gasgauge-info" "$DB/gasgauge-info"
  D=$W/dash
  mkdir -p "$D/local" "$W/rtc"
  cp "$KINDLE/dash.sh" "$D/dash.sh"
  printf '#!/bin/sh\necho "$STUB_NEXT"\n' >"$D/next-wakeup"
  printf '#!/bin/sh\necho "wait-for-wifi $1" >>"$STUB_LOG"\n' >"$D/wait-for-wifi.sh"
  printf '#!/bin/sh\necho "fetch $1" >>"$STUB_LOG"\nprintf IMG >"$1"\nexit "${STUB_FETCH_RC:-0}"\n' >"$D/local/fetch-dashboard.sh"
  printf '#!/bin/sh\necho "framework $1" >>"$STUB_LOG"\n' >"$W/framework-init"
  chmod +x "$D/dash.sh" "$D/next-wakeup" "$D/wait-for-wifi.sh" "$D/local/fetch-dashboard.sh" "$W/framework-init"
  run_dash() { # [VAR=VALUE...]
    : >"$W/stub.log"
    env -i PATH="$DB:$SYSBIN" STUB_LOG="$W/stub.log" STUB_SLEEP_KILL_AFTER=2 STUB_GASGAUGE_C=73% \
      TIMEZONE=Europe/Berlin REFRESH_SCHEDULE='*/5 * * * *' FULL_DISPLAY_REFRESH_RATE=4 SLEEP_SCREEN_INTERVAL=86400 \
      WIFI_TEST_IP=192.168.1.10 RTC="$W/rtc/mxc" RTC_CLASS_DIR="$W/rtc/class" POWER_STATE="$W/rtc/state" \
      FRAMEWORK_INIT="$W/none" CPU_GOVERNOR="$W/rtc/governor" EIPS="$DB/eips" STUB_NEXT=300 \
      "$@" "$SUT" "$D/dash.sh" >"$W/dash.log" 2>&1 &
    _pid=$!
    (
      sleep 20
      kill "$_pid" 2>/dev/null
    ) &
    _dog=$!
    wait "$_pid"
    kill "$_dog" 2>/dev/null
    wait "$_dog" 2>/dev/null
  }
  reset_rtc() {
    rm -rf "$W/rtc"
    mkdir -p "$W/rtc/class/rtc0" "$W/rtc/class/rtc1"
    for r in rtc0 rtc1; do
      printf '0\n' >"$W/rtc/class/$r/wakealarm"
      printf '1000000\n' >"$W/rtc/class/$r/since_epoch"
    done
    : >"$W/rtc/state"
  }

  reset_rtc
  run_dash
  check "PW3: upstart jobs stopped" contains "$W/stub.log" "stop lab126_gui"
  check "PW3: framework stopped" contains "$W/stub.log" "stop framework"
  check "PW3: screensaver prevented" contains "$W/stub.log" "lipc-set-prop com.lab126.powerd preventScreenSaver 1"
  check "PW3: fetched into dash.png" contains "$W/stub.log" "fetch $D/dash.png"
  check "PW3: eips shows dash.png" contains "$W/stub.log" "eips -g $D/dash.png"
  check "PW3: rtc1 wakealarm = since_epoch + 300" eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1000300
  check "PW3: rtc0 wakealarm = since_epoch + 300" eq "$(cat "$W/rtc/class/rtc0/wakealarm")" 1000300
  check "PW3: suspend to RAM requested" eq "$(cat "$W/rtc/state")" mem
  check "PW3: loop continued to the next refresh" eq "$(grep -c '^fetch ' "$W/stub.log")" 2

  reset_rtc
  rm -rf "$W/rtc/class/rtc0" "$W/rtc/class/rtc1"
  mkdir -p "$W/rtc/class/rtc0" "$W/rtc/class/rtc1"
  printf '1000000\n' >"$W/rtc/class/rtc0/since_epoch"
  printf '1000000\n' >"$W/rtc/class/rtc1/since_epoch"
  $PY "$HERE/fake_rtc.py" "$W/rtc/class/rtc0" &
  _f0=$!
  $PY "$HERE/fake_rtc.py" "$W/rtc/class/rtc1" &
  _f1=$!
  _i=0
  while [ ! -p "$W/rtc/class/rtc0/wakealarm" ] || [ ! -p "$W/rtc/class/rtc1/wakealarm" ]; do
    _i=$((_i + 1))
    [ "$_i" -le 100 ] || break
    sleep 0.1 2>/dev/null || sleep 1
  done
  run_dash
  # the fakes process writes asynchronously: wait (bounded) until both are settled
  _i=0
  while ! grep -q -e '-> set' "$W/rtc/class/rtc0/writes.log" 2>/dev/null ||
    ! grep -q -e '-> set' "$W/rtc/class/rtc1/writes.log" 2>/dev/null; do
    _i=$((_i + 1))
    [ "$_i" -le 50 ] || break
    sleep 0.1 2>/dev/null || sleep 1
  done
  kill "$_f0" "$_f1" 2>/dev/null
  wait "$_f0" "$_f1" 2>/dev/null
  check "RTC with a pending alarm: rtc1 accepted since_epoch + 300 (cleared first)" eq "$(cat "$W/rtc/class/rtc1/alarm")" 1000300
  check "RTC with a pending alarm: rtc0 accepted since_epoch + 300" eq "$(cat "$W/rtc/class/rtc0/alarm")" 1000300
  check "RTC with a pending alarm: no write rejected" not_contains "$W/rtc/class/rtc1/writes.log" EBUSY

  reset_rtc
  rm -rf "$W/rtc/class"
  printf '0\n' >"$W/rtc/mxc"
  run_dash FRAMEWORK_INIT="$W/framework-init"
  check "K4 path: /etc/init.d/framework stop used" contains "$W/stub.log" "framework stop"
  check "K4 path: mxc_rtc wakeup_enable = 300" eq "$(cat "$W/rtc/mxc")" 300

  reset_rtc
  rm -rf "$W/rtc/class"
  run_dash
  check "no sysfs RTC: busybox rtcwake on /dev/rtc1" contains "$W/stub.log" "rtcwake -d /dev/rtc1 -m no -s 300"

  reset_rtc
  # alarm lag: the cycle's own duration is subtracted (date +%s: 1000 at the start, then
  # 1000 + STUB_CYCLE), 2 s margin, at least 20 s
  mkdir -p "$W/dateshim"
  printf '#!/bin/sh\nif [ "$1" = +%%s ]; then\n  n=$(cat "$STUB_DATE_FILE" 2>/dev/null || echo 0)\n  echo $((n + 1)) >"$STUB_DATE_FILE"\n  if [ "$n" -eq 0 ]; then echo 1000; else echo $((1000 + STUB_CYCLE)); fi\n  exit 0\nfi\nexec %s "$@"\n' \
    "$SYSBIN/date" >"$W/dateshim/date"
  chmod +x "$W/dateshim/date"
  reset_rtc
  rm -f "$W/datecount"
  run_dash PATH="$W/dateshim:$DB:$SYSBIN" STUB_DATE_FILE="$W/datecount" STUB_CYCLE=45
  check "alarm lag: 45 s cycle -> alarm in 300 - 43 = 257 s" eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1000257
  check "alarm lag: logged with the next-wakeup value" contains "$W/dash.log" "next wakeup in 257s (next-wakeup said 300s)"
  reset_rtc
  rm -f "$W/datecount"
  run_dash PATH="$W/dateshim:$DB:$SYSBIN" STUB_DATE_FILE="$W/datecount" STUB_CYCLE=1
  check "alarm lag: 1 s cycle (within the margin) -> 300 s" eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1000300
  reset_rtc
  rm -f "$W/datecount"
  run_dash PATH="$W/dateshim:$DB:$SYSBIN" STUB_DATE_FILE="$W/datecount" STUB_CYCLE=295
  check "alarm lag: cycle longer than the interval -> minimum 20 s" eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1000020

  if [ -n "${INKBOARD_RTC_LOOP:-}" ]; then
    "$HERE/rtc_loop.sh" "$SUT" "$INKBOARD_RTC_LOOP" >"$W/rtcloop.log" 2>&1
    check "fake RTC deterministic: $(tail -n 1 "$W/rtcloop.log")" test "$?" -eq 0
  fi

  reset_rtc
  run_dash STUB_NEXT=garbage
  check "invalid next-wakeup output -> 1800 s" contains "$W/dash.log" "using 1800"
  check "invalid next-wakeup output: alarm in 1800 s" eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1001800

  reset_rtc
  run_dash STUB_FETCH_RC=1
  check "fetch fails: screen not updated" not_contains "$W/stub.log" "eips -g $D/dash.png"
  check "fetch fails: logged" contains "$W/dash.log" "Not updating screen, fetch-dashboard returned 1"

  reset_rtc
  rm -f "$W/rtc/state"
  mkdir "$W/rtc/state"
  run_dash
  check "suspend fails: falls back to sleep" contains "$W/stub.log" "sleep 300"

  # battery (M9): abort window before suspending; the sleep stub ends dash.sh at its 2nd call
  nth_sleep() { grep '^sleep ' "$W/stub.log" | sed -n "${1}p"; }
  reset_rtc
  run_dash
  check "abort window: upstream 10 s without configuration (first cycle)" eq "$(nth_sleep 1)" "sleep 10"
  check "abort window: upstream 10 s without configuration (next cycle)" eq "$(nth_sleep 2)" "sleep 10"
  reset_rtc
  run_dash ABORT_WINDOW=3 ABORT_WINDOW_LONG=60
  check "abort window: long (60 s) on the first cycle after start" eq "$(nth_sleep 1)" "sleep 60"
  check "abort window: short (3 s) afterwards, not charging" eq "$(nth_sleep 2)" "sleep 3"
  check "abort window: logged" contains "$W/dash.log" "Abort window 3s"
  check "abort window: alarm still compensated (no extra lag)" eq "$(cat "$W/rtc/class/rtc1/wakealarm")" 1000300
  reset_rtc
  printf '1\n' >"$W/rtc/charging"
  run_dash ABORT_WINDOW=3 ABORT_WINDOW_LONG=60 CHARGER="$W/rtc/charging"
  check "abort window: long while charging (charger file)" eq "$(nth_sleep 2)" "sleep 60"
  reset_rtc
  printf '0\n' >"$W/rtc/charging"
  run_dash PATH="$DB:$STUBS:$SYSBIN" STUB_LIPC_isCharging=1 ABORT_WINDOW=3 ABORT_WINDOW_LONG=60 CHARGER="$W/rtc/charging"
  check "abort window: long while charging (powerd isCharging wins over the file)" eq "$(nth_sleep 2)" "sleep 60"
  reset_rtc
  run_dash PATH="$DB:$STUBS:$SYSBIN" STUB_LIPC_isCharging=0 ABORT_WINDOW=3 ABORT_WINDOW_LONG=60
  check "abort window: short when powerd says not charging" eq "$(nth_sleep 2)" "sleep 3"
  reset_rtc
  run_dash ABORT_WINDOW='1;x' ABORT_WINDOW_LONG=abc
  check "abort window: invalid values fall back to 10 s" eq "$(nth_sleep 1)/$(nth_sleep 2)" "sleep 10/sleep 10"
  # the generated env.sh, sourced as start.sh does, drives dash.sh: 60 s after start, then 3 s
  reset_rtc
  # shellcheck disable=SC2016
  envabort=$(env -i PATH="$SYSBIN" "$SUT" -c '. "$1"; printf "%s %s" "$ABORT_WINDOW" "$ABORT_WINDOW_LONG"' sh "$KD/local/env.sh")
  run_dash ABORT_WINDOW="${envabort% *}" ABORT_WINDOW_LONG="${envabort#* }"
  check "generated env.sh values in dash.sh: 60 s after start, then 3 s" eq "$(nth_sleep 1)/$(nth_sleep 2)" "sleep 60/sleep 3"

  # ---------------------------------------------------------------- install.sh
  echo "-- install.sh"
  I=$W/inst
  mkdir -p "$I/dashboard/local" "$I/pkg/local"
  printf 'STOCK-BINARY\n' >"$I/dashboard/next-wakeup"
  printf '#!/usr/bin/env sh\necho upstream dash\n' >"$I/dashboard/dash.sh"
  printf '#!/usr/bin/env sh\n' >"$I/dashboard/start.sh"
  printf '#!/usr/bin/env sh\nxh example\n' >"$I/dashboard/local/fetch-dashboard.sh"
  printf 'export TIMEZONE=Europe/Amsterdam\n' >"$I/dashboard/local/env.sh"
  cp "$KINDLE/install.sh" "$KINDLE/next-wakeup" "$KINDLE/dash.sh" "$I/pkg/"
  cp "$KD/local/fetch-dashboard.sh" "$KD/local/env.sh" "$I/pkg/local/"
  env -i PATH="$SYSBIN" "$SUT" "$I/pkg/install.sh" "$I/dashboard" >"$W/inst.log" 2>&1
  check "install: exit 0" eq "$?" 0
  check "install: stock binary kept as next-wakeup.bin" eq "$(cat "$I/dashboard/next-wakeup.bin")" STOCK-BINARY
  check "install: wrapper installed" same_file "$I/dashboard/next-wakeup" "$KINDLE/next-wakeup"
  check "install: upstream dash.sh backed up" contains "$I/dashboard/dash.sh.orig" "upstream dash"
  check "install: patched dash.sh installed" same_file "$I/dashboard/dash.sh" "$KINDLE/dash.sh"
  check "install: fetch script installed" same_file "$I/dashboard/local/fetch-dashboard.sh" "$KD/local/fetch-dashboard.sh"
  check "install: old env.sh backed up" contains "$I/dashboard/local/env.sh.orig" "Amsterdam"
  check "install: state dir created" test -d "$I/dashboard/local/state"
  env -i PATH="$SYSBIN" "$SUT" "$I/pkg/install.sh" "$I/dashboard" >"$W/inst.log" 2>&1
  check "install twice: exit 0" eq "$?" 0
  check "install twice: next-wakeup.bin still the stock binary" eq "$(cat "$I/dashboard/next-wakeup.bin")" STOCK-BINARY
  check "install twice: backups untouched" contains "$I/dashboard/dash.sh.orig" "upstream dash"
  check "install twice: no next-wakeup.orig" test ! -e "$I/dashboard/next-wakeup.orig"
  env -i PATH="$SYSBIN" "$SUT" "$I/pkg/install.sh" "$W/none" >"$W/inst.log" 2>&1
  check "install into a non-kindle-dash directory fails" test "$?" -ne 0
  # a foreign dash.sh / fetch script appears later (e.g. kindle-dash upgrade): the first
  # backups stay, the new ones get a timestamp
  printf '#!/usr/bin/env sh\necho other fork\n' >"$I/dashboard/dash.sh"
  printf '#!/usr/bin/env sh\nxh other\n' >"$I/dashboard/local/fetch-dashboard.sh"
  printf 'OTHER-BINARY\n' >"$I/dashboard/next-wakeup"
  env -i PATH="$SYSBIN" "$SUT" "$I/pkg/install.sh" "$I/dashboard" >"$W/inst.log" 2>&1
  check "install over foreign files: exit 0" eq "$?" 0
  check "install over foreign files: first dash.sh.orig untouched" contains "$I/dashboard/dash.sh.orig" "upstream dash"
  check "install over foreign files: foreign dash.sh kept with a timestamp" eval 'cat "$I"/dashboard/dash.sh.orig.* 2>/dev/null | grep -q "other fork"'
  check "install over foreign files: foreign fetch script kept with a timestamp" eval 'cat "$I"/dashboard/local/fetch-dashboard.sh.orig.* 2>/dev/null | grep -q "xh other"'
  check "install over foreign files: next-wakeup.bin still the stock binary" eq "$(cat "$I/dashboard/next-wakeup.bin")" STOCK-BINARY
  check "install over foreign files: foreign next-wakeup kept" eval 'cat "$I"/dashboard/next-wakeup.orig* 2>/dev/null | grep -q OTHER-BINARY'
  check "install over foreign files: wrapper installed" same_file "$I/dashboard/next-wakeup" "$KINDLE/next-wakeup"

  # ---------------------------------------------------------------- uninstall.sh
  echo "-- uninstall.sh"
  U=$W/uninst
  mkdir -p "$U/dashboard/local" "$U/pkg/local"
  printf 'STOCK-BINARY\n' >"$U/dashboard/next-wakeup"
  printf '#!/usr/bin/env sh\necho upstream dash\n' >"$U/dashboard/dash.sh"
  printf '#!/usr/bin/env sh\n' >"$U/dashboard/start.sh"
  printf 'export TIMEZONE=Europe/Amsterdam\n' >"$U/dashboard/local/env.sh"
  cp "$KINDLE/install.sh" "$KINDLE/uninstall.sh" "$KINDLE/next-wakeup" "$KINDLE/dash.sh" "$U/pkg/"
  cp "$KD/local/fetch-dashboard.sh" "$KD/local/env.sh" "$U/pkg/local/"
  env -i PATH="$SYSBIN" "$SUT" "$U/pkg/install.sh" "$U/dashboard" >"$W/uninst.log" 2>&1
  printf '0,30 * * * *\n' >"$U/dashboard/local/state/inkboard-schedule"
  printf 'ok\n' >"$U/dashboard/local/state/inkboard-last"
  printf 'url = "secret"\n' >"$U/dashboard/local/state/.curl-77"
  printf 'mine\n' >"$U/dashboard/local/state/notes.txt"
  env -i PATH="$SYSBIN" "$SUT" "$U/pkg/uninstall.sh" "$U/dashboard" >"$W/uninst.log" 2>&1
  check "uninstall: exit 0" eq "$?" 0
  check "uninstall: stock next-wakeup restored, no .bin left" \
    eq "$(cat "$U/dashboard/next-wakeup")/$(test -e "$U/dashboard/next-wakeup.bin" && echo bin)" STOCK-BINARY/
  check "uninstall: upstream dash.sh restored from .orig" eq "$(cat "$U/dashboard/dash.sh")/$(test -e "$U/dashboard/dash.sh.orig" && echo orig)" \
    "#!/usr/bin/env sh
echo upstream dash/"
  check "uninstall: env.sh restored from .orig" eq "$(cat "$U/dashboard/local/env.sh")" "export TIMEZONE=Europe/Amsterdam"
  check "uninstall: Inkboard fetch script without backup removed (token)" test ! -e "$U/dashboard/local/fetch-dashboard.sh"
  check "uninstall: state and temp files removed" \
    eval '[ ! -e "$U/dashboard/local/state/inkboard-schedule" ] && [ ! -e "$U/dashboard/local/state/inkboard-last" ] && [ ! -e "$U/dashboard/local/state/.curl-77" ]'
  check "uninstall: foreign files in local/state kept" test -e "$U/dashboard/local/state/notes.txt"
  env -i PATH="$SYSBIN" "$SUT" "$U/pkg/uninstall.sh" "$U/dashboard" >"$W/uninst.log" 2>&1
  check "uninstall twice: exit 0, nothing changed" eq "$?/$(cat "$U/dashboard/next-wakeup")" 0/STOCK-BINARY
  env -i PATH="$SYSBIN" "$SUT" "$U/pkg/install.sh" "$U/dashboard" >"$W/uninst.log" 2>&1
  _urc=$?
  check "install after uninstall: exit 0, wrapper and stock binary in place" \
    eval '[ "$_urc" = 0 ] && cmp -s "$U/dashboard/next-wakeup" "$KINDLE/next-wakeup" && [ "$(cat "$U/dashboard/next-wakeup.bin")" = STOCK-BINARY ]'
  rm -f "$U/dashboard/next-wakeup.bin"
  env -i PATH="$SYSBIN" "$SUT" "$U/pkg/uninstall.sh" "$U/dashboard" >"$W/uninst.log" 2>&1
  _urc=$?
  check "uninstall without next-wakeup.bin: fails and leaves the wrapper" \
    eval '[ "$_urc" -ne 0 ] && cmp -s "$U/dashboard/next-wakeup" "$KINDLE/next-wakeup"'
  env -i PATH="$SYSBIN" "$SUT" "$U/pkg/uninstall.sh" "$W/none" >"$W/uninst.log" 2>&1
  check "uninstall in a non-kindle-dash directory fails" test "$?" -ne 0

  # ---------------------------------------------------------------- no sleep binary
  echo "-- no sleep binary"
  mkdir -p "$W/nosleep"
  for f in "$SYSBIN"/*; do
    [ "$(basename "$f")" = sleep ] || ln -sf "$f" "$W/nosleep/$(basename "$f")"
  done
  _nsp=$W/nosleep
  [ "$DEFAULT_CLIENT" = xh ] || _nsp="$DPATH:$W/nosleep"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$_nsp" INKBOARD_RETRIES=1
  check "no sleep binary: healthy server, image fetched" eq "$RC/$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" 0/ok
  check "no sleep binary: logged honestly" contains "$W/err" "no 'sleep' in PATH: the per-attempt deadline cannot be enforced"
  check "no sleep binary: no deadline mechanism claimed" contains "$W/err" "(deadline 10s, none, no sleep binary),"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=status status=503 "token=$TOKEN"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$_nsp" INKBOARD_RETRIES=2
  check "no sleep binary: 5xx retried without a delay, reported as http5xx (not deadline)" \
    eval '[ "$RC/$(cat "$KD/local/state/inkboard-last")" = 1/http5xx ] && ! grep -q "(deadline)" "$W/err"'
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"

  # ---------------------------------------------------------------- deadline, size cap, last result
  echo "-- deadline, size cap and last= (previous result)"
  cp "$KD/local/fetch-dashboard.sh" "$W/fetch-up2.sh"
  # Every mechanism, every client, under the restricted PATH the script runs with:
  #   watchdog   INKBOARD_DEADLINE_MODE=watchdog (TERM at the deadline, KILL 2 s later)
  #   auto       the real timeout of this stage (busybox 1.28.3 in Docker: "old"), if any
  #   bb128      emulated busybox <= 1.29: timeout -t SECS, TERM only, +3 s backstop
  #   coreutils  emulated coreutils: timeout -k 2 SECS
  #   bb130      emulated busybox >= 1.30: timeout SECS, TERM only, +3 s backstop
  # Two cases each, deadline 3 s: a server dripping 1 B/s (the client obeys TERM) and a
  # client that ignores TERM (only KILL ends it). Expected end of the TERM-ignoring case:
  # watchdog and -k 2: KILL at 3 + 2 = 5 s; TERM-only timeouts: backstop TERM at 6 s,
  # KILL at 8 s.
  mkdir -p "$W/deaf"
  # TERM is ignored from the first instruction (a Python stub could still be starting when
  # the deadline TERM arrives under load); the ignored disposition survives exec, the PID
  # stays the same.
  printf '#!/bin/sh\ntrap "" TERM\necho $$ >"$DEAF_PIDFILE"\nexec sleep 60\n' >"$W/deaf/client"
  chmod +x "$W/deaf/client"
  for C in curl wget; do ln -sf "$W/deaf/client" "$W/deaf/$C"; done
  for C in $CLIENTS; do
    CP="$(client_path "$C"):$BASEPATH"
    for MODE in watchdog auto bb128 coreutils bb130; do
      case $MODE in
        watchdog) _pre='' _style=watchdog _env=INKBOARD_DEADLINE_MODE=watchdog _deaf=5 ;;
        auto)
          [ "$DEADLINE_KIND" = watchdog ] && continue
          _pre='' _style=$DEADLINE_KIND _env=INKBOARD_DEADLINE_MODE=auto
          if [ "$_style" = newk ]; then _deaf=5; else _deaf=8; fi
          ;;
        bb128) _pre="$W/tmo-bb128:" _style=old _env=INKBOARD_DEADLINE_MODE=auto _deaf=8 ;;
        coreutils) _pre="$W/tmo-coreutils:" _style=newk _env=INKBOARD_DEADLINE_MODE=auto _deaf=5 ;;
        bb130) _pre="$W/tmo-bb130:" _style=new _env=INKBOARD_DEADLINE_MODE=auto _deaf=8 ;;
      esac
      : >"$W/tmo.log"
      $PY "$HERE/adversary_server.py" --dir "$W" --mode drip --seconds 25 &
      _dp=$!
      rm -f "$W/port"
      _i=0
      while [ ! -s "$W/port" ]; do
        _i=$((_i + 1))
        [ "$_i" -le 100 ] || break
        sleep 0.1 2>/dev/null || sleep 1
      done
      render_fetch "$TOKEN" "http://127.0.0.1:$(cat "$W/port")"
      seed_old
      _t0=$(date +%s)
      run_fetch "$C" "$_pre$CP" INKBOARD_MAX_TIME=3 INKBOARD_RETRIES=1 "$_env" FAKE_TIMEOUT_LOG="$W/tmo.log"
      _el=$(($(date +%s) - _t0))
      kill "$_dp" 2>/dev/null
      wait "$_dp" 2>/dev/null
      rm -f "$W/port" "$W/sent"
      check "$C deadline ($MODE): detected as '$_style'" contains "$W/err" "(deadline 3s, $_style),"
      case $MODE in
        bb128 | coreutils | bb130) check "$C deadline ($MODE): client ran under the emulated timeout" contains "$W/tmo.log" "$MODE secs=3" ;;
      esac
      check "$C deadline ($MODE): dripping body stopped after 3 s (took ${_el}s)" test "$_el" -le 6
      check "$C deadline ($MODE): exit 1, image kept" eq "$RC/$(cat "$KD/dash.png")" 1/OLD-IMAGE
      check "$C deadline ($MODE): logged as deadline" contains "$W/err" "within 3s (deadline)"
      check "$C deadline ($MODE): result remembered as timeout" eq "$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" timeout
      check "$C deadline ($MODE): no temp files" no_temp_files

      # client that ignores TERM
      rm -f "$W/deaf.pid"
      seed_old
      if [ "$C" = xh ]; then
        _dpath="$_pre$CP"
        _dx=INKBOARD_XH="$W/deaf/client"
      else
        _dpath="$_pre$W/deaf:$BASEPATH"
        _dx=INKBOARD_XH="$XH"
      fi
      _t0=$(date +%s)
      run_fetch "$C" "$_dpath" INKBOARD_MAX_TIME=3 INKBOARD_RETRIES=1 "$_env" "$_dx" DEAF_PIDFILE="$W/deaf.pid"
      _el=$(($(date +%s) - _t0))
      _dpid=$(cat "$W/deaf.pid" 2>/dev/null)
      check "$C TERM ignored ($MODE): ends after ${_deaf} s (took ${_el}s, allowed $((_deaf - 1))-$((_deaf + 2)))" \
        eval '[ "$_el" -ge $((_deaf - 1)) ] && [ "$_el" -le $((_deaf + 2)) ]'
      check "$C TERM ignored ($MODE): rc 1, last=timeout" eq "$RC/$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" 1/timeout
      check "$C TERM ignored ($MODE): client killed, not left running" eval '[ -n "$_dpid" ] && ! kill -0 "$_dpid" 2>/dev/null'
      [ -n "$_dpid" ] && kill -9 "$_dpid" 2>/dev/null
      check "$C TERM ignored ($MODE): no temp files" no_temp_files
    done
  done
  # detection does not depend on a "true" binary (round-3 finding)
  if [ "$DEADLINE_KIND" != watchdog ]; then
    seed_old
    run_fetch "$DEFAULT_CLIENT" "$DPATH:$NOTRUE"
    check "timeout detected without a 'true' binary in PATH ($DEADLINE_KIND)" contains "$W/err" "(deadline 10s, $DEADLINE_KIND),"
  fi
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$W/tmo-bb128:$DPATH:$NOTRUE"
  check "busybox 1.28 dialect detected without a 'true' binary in PATH" contains "$W/err" "(deadline 10s, old),"
  cp "$W/fetch-up2.sh" "$KD/local/fetch-dashboard.sh"
  make_root empty
  # last=<code> of the previous run is sent with the next request
  last_after() { # MODE-CONFIG... : one failing run, then one ok run; prints the ok run's last=
    seed_old
    $PY "$HERE/tool.py" config "$SRV/config.json" "$@"
    run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH" INKBOARD_RETRIES=1
    $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
    run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
    last_request | sed -n 's/.*[?&]last=\([a-z0-9]*\).*/\1/p'
  }
  check "last=png after a non-PNG answer" eq "$(last_after mode=notpng "token=$TOKEN")" png
  check "last=png after a truncated PNG" eq "$(last_after mode=truncated "token=$TOKEN")" png
  check "last=size after a PNG of the wrong resolution" eq "$(last_after mode=wrongsize "token=$TOKEN")" size
  check "last=http4xx after 401" eq "$(last_after mode=ok token=other)" http4xx
  check "last=http5xx after 503" eq "$(last_after mode=status status=503 "token=$TOKEN")" http5xx
  check "last=ok after success" eq "$(last_after mode=ok "token=$TOKEN")" ok
  seed_old
  render_fetch "$TOKEN" "http://127.0.0.1:$($PY "$HERE/tool.py" free-port)"
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH" INKBOARD_RETRIES=1
  cp "$W/fetch-up2.sh" "$KD/local/fetch-dashboard.sh"
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "last=net after server down" contains "$SRV/requests.log" "&last=net&"
  printf 'rm -rf /\n' >"$KD/local/state/inkboard-last"
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "garbage in the last-result file is not sent" eq "$(last_request)" "$P?token=$TOKEN&script=1"

  # curl exit 28 before the deadline = connect timeout (real curl against a black-holed
  # address: "(28) Failed to connect ... after 2011 ms", time_connect 0) -> last=net
  mkdir -p "$W/connto"
  printf '#!/bin/sh\nsleep 2\necho "curl: (28) Failed to connect to 10.255.255.1 port 9 after 2001 ms: Timeout was reached" >&2\nexit 28\n' >"$W/connto/curl"
  chmod +x "$W/connto/curl"
  seed_old
  run_fetch curl "$W/connto:$BASEPATH" INKBOARD_HTTP_CLIENT=curl INKBOARD_RETRIES=1 INKBOARD_CONNECT_TIMEOUT=2 INKBOARD_MAX_TIME=10
  check "curl connect timeout (exit 28 after 2 s): last=net" eq "$RC/$(cat "$KD/local/state/inkboard-last" 2>/dev/null)" 1/net
  check "curl connect timeout: logged as connect failure" contains "$W/err" "no connection within 2s"
  check "curl connect timeout: not logged as the deadline" not_contains "$W/err" "(deadline)"

  # od without -j/-N (optional busybox feature): dd fallback for the PNG checks
  mkdir -p "$W/nood"
  printf '#!/bin/sh\nfor a in "$@"; do case $a in -j* | -N*) echo "od: invalid option" >&2; exit 1 ;; esac; done\nexec %s "$@"\n' \
    "$SYSBIN/od" >"$W/nood/od"
  chmod +x "$W/nood/od"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$W/nood:$DPATH:$BASEPATH"
  check "od without -j/-N: valid image accepted" eq "$RC/$(od -An -tx1 -N8 "$KD/dash.png" | tr -d ' \n')" 0/89504e470d0a1a0a
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=wrongsize "token=$TOKEN"
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$W/nood:$DPATH:$BASEPATH" INKBOARD_RETRIES=1
  check "od without -j/-N: wrong size still detected" eq "$RC/$(cat "$KD/local/state/inkboard-last")" 5/size
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"
  # temp files of killed runs are swept after an hour, fresh ones are left alone
  mkdir -p "$KD/local/state"
  printf 'url = "secret"\n' >"$KD/local/state/.curl-1"
  printf 'x\n' >"$KD/local/state/.headers-1"
  printf 'x\n' >"$KD/.inkboard-1.png"
  touch -t 202001010000 "$KD/local/state/.curl-1" "$KD/local/state/.headers-1" "$KD/.inkboard-1.png"
  printf 'fresh\n' >"$KD/local/state/.curl-2"
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "stale temp files (1 h) swept: .curl-*" test ! -e "$KD/local/state/.curl-1"
  check "stale temp files (1 h) swept: .headers-*, .inkboard-*.png" eval '[ ! -e "$KD/local/state/.headers-1" ] && [ ! -e "$KD/.inkboard-1.png" ]'
  check "fresh temp files of a concurrent run are kept" test -e "$KD/local/state/.curl-2"
  rm -f "$KD/local/state/.curl-2"

  # a token that contains @@ (README: any characters)
  render_fetch 'x@@INKBOARD_TOKEN@@y' "$SERVER"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok 'token=x@@INKBOARD_TOKEN@@y'
  seed_old
  run_fetch "$DEFAULT_CLIENT" "$DPATH:$BASEPATH"
  check "token containing a placeholder-like @@NAME@@ is accepted" eq "$RC" 0
  cp "$W/fetch-up2.sh" "$KD/local/fetch-dashboard.sh"
  $PY "$HERE/tool.py" config "$SRV/config.json" mode=ok "token=$TOKEN"

  # ADVERSARY round 1 (kindle/test/adversary_kindle.sh): MAJOR and fixed MINOR cases
  # always, the rebutted MINOR case with INKBOARD_ADVERSARY_MINOR=1
  # shellcheck disable=SC1091 # checked on its own in the shellcheck stage
  . "$HERE/adversary_kindle.sh"
  adversary_cases
  # ADVERSARY round 2 (kindle/test/adversary_kindle_r2.sh): fixed MINOR cases always,
  # the rebutted one with INKBOARD_ADVERSARY_MINOR=1
  # shellcheck disable=SC1091
  . "$HERE/adversary_kindle_r2.sh"
  adversary_cases_r2
  # ADVERSARY round 3 (kindle/test/adversary_kindle_r3.sh): regression cases, always
  # shellcheck disable=SC1091
  . "$HERE/adversary_kindle_r3.sh"
  adversary_cases_r3
  # ADVERSARY round 4 (kindle/test/adversary_kindle_r4.sh): all cases always (MINOR fixed)
  # shellcheck disable=SC1091
  . "$HERE/adversary_kindle_r4.sh"
  adversary_cases_r4

  echo "RESULT $NAME pass=$PASS fail=$FAIL"
  [ "$FAIL" -eq 0 ]
}

if [ "${1:-}" = --inner ]; then
  inner "$2" "$3"
  exit $?
fi

# =========================================================================== stages

NO_DOCKER=false
[ "${1:-}" = --no-docker ] && NO_DOCKER=true
command -v "$PY" >/dev/null 2>&1 || { echo "python3 is required"; exit 2; }

TOTAL_PASS=0
TOTAL_FAIL=0
SUMMARY=
run_stage() { # NAME COMMAND...
  _name=$1
  shift
  _log=$(mktemp "${TMPDIR:-/tmp}/inkboard-kindle-stage.XXXXXX")
  "$@" 2>&1 | tee "$_log"
  _res=$(grep '^RESULT ' "$_log" | tail -n 1)
  rm -f "$_log"
  if [ -z "$_res" ]; then
    TOTAL_FAIL=$((TOTAL_FAIL + 1))
    SUMMARY="$SUMMARY
  $_name: did not finish"
    return
  fi
  _p=${_res#*pass=}
  _p=${_p%% *}
  _f=${_res#*fail=}
  TOTAL_PASS=$((TOTAL_PASS + _p))
  TOTAL_FAIL=$((TOTAL_FAIL + _f))
  SUMMARY="$SUMMARY
  $_name: $_p passed, $_f failed"
}

if command -v dash >/dev/null 2>&1; then
  run_stage "dash" "$HERE/run.sh" --inner dash "$(command -v dash)"
else
  SUMMARY="$SUMMARY
  dash: SKIPPED (not installed)"
fi
run_stage "/bin/sh" "$HERE/run.sh" --inner "/bin/sh" /bin/sh

if [ "$NO_DOCKER" = false ] && command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
  BBDIR=$(mktemp -d "${TMPDIR:-/tmp}/inkboard-busybox.XXXXXX")
  if docker pull -q busybox:1.28.3 >/dev/null 2>&1 && docker pull -q python:3.12-alpine >/dev/null 2>&1; then
    cid=$(docker create busybox:1.28.3)
    docker cp "$cid:/bin/busybox" "$BBDIR/busybox" >/dev/null
    docker rm "$cid" >/dev/null
    ZI=/usr/share/zoneinfo
    run_stage "busybox 1.28.3 ash (Docker)" docker run --rm --network none \
      -v "$KINDLE:/kindle:ro" -v "$BBDIR/busybox:/bb/busybox:ro" -v "$ZI:/zoneinfo:ro" \
      -e PYTHONTZPATH=/zoneinfo -e INKBOARD_ADVERSARY_MINOR="${INKBOARD_ADVERSARY_MINOR:-0}" \
      -e INKBOARD_RTC_LOOP="${INKBOARD_RTC_LOOP:-}" python:3.12-alpine /bb/busybox sh -c \
      'mkdir -p /bbbin && /bb/busybox --install -s /bbbin && PATH=/bbbin:/usr/local/bin exec /bbbin/sh /kindle/test/run.sh --inner busybox-1.28.3 /bbbin/sh'
  else
    SUMMARY="$SUMMARY
  busybox 1.28.3: SKIPPED (images not available)"
  fi
  rm -rf "$BBDIR"
else
  SUMMARY="$SUMMARY
  busybox 1.28.3: SKIPPED (no Docker or --no-docker)"
fi

if command -v shellcheck >/dev/null 2>&1; then
  echo "== shellcheck"
  SC=$(mktemp -d "${TMPDIR:-/tmp}/inkboard-sc.XXXXXX")
  $PY "$HERE/tool.py" render "$KINDLE/fetch-dashboard.sh.tmpl" "$SC/fetch-dashboard.sh" \
    INKBOARD_SERVER_URL=http://inkboard:8080 INKBOARD_TARGET_ID=t1 INKBOARD_TOKEN=tok \
    INKBOARD_SCRIPT_VERSION=1 INKBOARD_WIDTH=1072 INKBOARD_HEIGHT=1448
  $PY "$HERE/tool.py" render "$KINDLE/env.sh.tmpl" "$SC/env.sh" INKBOARD_WIFI_TEST_HOST=inkboard \
    INKBOARD_TIMEZONE=Europe/Berlin 'INKBOARD_TZ_POSIX=CET-1CEST,M3.5.0,M10.5.0/3' 'INKBOARD_FALLBACK_SCHEDULE=*/30 * * * *' \
    'INKBOARD_SCHEDULE=*/30 * * * *' INKBOARD_SLEEP_SCREEN_INTERVAL=86400
  if shellcheck -s sh "$SC/fetch-dashboard.sh" "$SC/env.sh" "$KINDLE/next-wakeup" "$KINDLE/dash.sh" \
    "$KINDLE/install.sh" "$KINDLE/uninstall.sh" "$HERE/run.sh" "$HERE/adversary_kindle.sh" "$HERE/adversary_kindle_r2.sh" "$HERE/adversary_kindle_r3.sh" "$HERE/adversary_kindle_r4.sh" "$HERE/rtc_loop.sh" "$HERE/stubs/lipc-get-prop" "$HERE/stubs/gasgauge-info" \
    "$HERE/stubs/wpa_cli" "$HERE/stubs/df" "$HERE/dashstubs/logcall" "$HERE/dashstubs/sleep"; then
    TOTAL_PASS=$((TOTAL_PASS + 1))
    SUMMARY="$SUMMARY
  shellcheck -s sh: clean"
  else
    TOTAL_FAIL=$((TOTAL_FAIL + 1))
    SUMMARY="$SUMMARY
  shellcheck -s sh: FINDINGS"
  fi
  rm -rf "$SC"
else
  SUMMARY="$SUMMARY
  shellcheck: SKIPPED (not installed)"
fi

echo "== summary$SUMMARY"
echo "TOTAL pass=$TOTAL_PASS fail=$TOTAL_FAIL"
[ "$TOTAL_FAIL" -eq 0 ]
