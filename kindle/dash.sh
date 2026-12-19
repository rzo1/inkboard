#!/usr/bin/env sh
# kindle-dash dash.sh with Paperwhite 3 fixes, maintained by Inkboard.
#
# Based on src/dash.sh of https://github.com/pascalw/kindle-dash at commit
# c83842e7561340e902812f358481f689cdec24a4 (v1.0.0-beta.4),
# Copyright (c) 2021 Pascal Widdershoven, MIT License (see kindle/LICENSE.kindle-dash).
#
# Changes against upstream (each falls back to the upstream behaviour where the
# upstream paths exist, so a Kindle 4 behaves as before):
#   - init: firmware 5.x on a PW3 has no /etc/init.d/framework; stop the upstart jobs
#     framework and lab126_gui instead.
#   - rtc_sleep: a PW3 has no /sys/devices/platform/mxc_rtc.0/wakeup_enable; program
#     the wake alarm through /sys/class/rtc/rtc{1,0}/wakealarm (absolute time from
#     since_epoch), else busybox rtcwake on /dev/rtc1. If suspend-to-RAM fails, sleep
#     instead of looping without a pause.
#   - next_wakeup_secs is checked to be a positive integer (fallback 1800 s), so a
#     failing next-wakeup cannot turn into "sh: bad number" and an alarm-less suspend.
#   - device paths can be overridden through the environment (tests).
#   - battery (Inkboard M9): the pause before suspending ("so this process can be
#     aborted", upstream a fixed 10 s) is ABORT_WINDOW seconds, and ABORT_WINDOW_LONG
#     on the first cycle after start and while the Kindle is charging (time to log in
#     and run stop.sh). Both default to 10 (upstream); Inkboard's env.sh sets 3 and 60.
# Sources for the PW3 behaviour: https://github.com/pascalw/kindle-dash/issues/25
# (reports on a PW3 with FW 5.16.2.1.1) and https://github.com/kafisatz/kindle-dash
# (commit 2a67a53, "stop framework; stop lab126_gui" and rtcwake -d /dev/rtc1).
DEBUG=${DEBUG:-false}
[ "$DEBUG" = true ] && set -x

DIR="$(dirname "$0")"
DASH_PNG="$DIR/dash.png"
FETCH_DASHBOARD_CMD="$DIR/local/fetch-dashboard.sh"
LOW_BATTERY_CMD="$DIR/local/low-battery.sh"

REFRESH_SCHEDULE=${REFRESH_SCHEDULE:-"2,32 8-17 * * MON-FRI"}
FULL_DISPLAY_REFRESH_RATE=${FULL_DISPLAY_REFRESH_RATE:-0}
SLEEP_SCREEN_INTERVAL=${SLEEP_SCREEN_INTERVAL:-3600}
RTC=${RTC:-/sys/devices/platform/mxc_rtc.0/wakeup_enable}
RTC_CLASS_DIR=${RTC_CLASS_DIR:-/sys/class/rtc}
RTCWAKE_DEVICE=${RTCWAKE_DEVICE:-/dev/rtc1}
POWER_STATE=${POWER_STATE:-/sys/power/state}
FRAMEWORK_INIT=${FRAMEWORK_INIT:-/etc/init.d/framework}
CPU_GOVERNOR=${CPU_GOVERNOR:-/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor}
EIPS=${EIPS:-/usr/sbin/eips}
CHARGER=${CHARGER:-/sys/devices/system/wario_charger/wario_charger0/charging}

# seconds, 0-99 and 0-999; anything else falls back to upstream's 10
ABORT_WINDOW=${ABORT_WINDOW:-10}
case $ABORT_WINDOW in '' | *[!0-9]* | ???*) ABORT_WINDOW=10 ;; esac
ABORT_WINDOW_LONG=${ABORT_WINDOW_LONG:-$ABORT_WINDOW}
case $ABORT_WINDOW_LONG in '' | *[!0-9]* | ????*) ABORT_WINDOW_LONG=$ABORT_WINDOW ;; esac

LOW_BATTERY_REPORTING=${LOW_BATTERY_REPORTING:-false}
LOW_BATTERY_THRESHOLD_PERCENT=${LOW_BATTERY_THRESHOLD_PERCENT:-10}

num_refresh=0

init() {
  if [ -z "$TIMEZONE" ] || [ -z "$REFRESH_SCHEDULE" ]; then
    echo "Missing required configuration."
    echo "Timezone: ${TIMEZONE:-(not set)}."
    echo "Schedule: ${REFRESH_SCHEDULE:-(not set)}."
    exit 1
  fi

  echo "Starting dashboard with $REFRESH_SCHEDULE refresh..."

  if [ -x "$FRAMEWORK_INIT" ]; then
    "$FRAMEWORK_INIT" stop
  else
    # FW 5.x on PW2/PW3 and later: the UI runs under upstart
    stop framework >/dev/null 2>&1
    stop lab126_gui >/dev/null 2>&1
  fi
  initctl stop webreader >/dev/null 2>&1
  echo powersave >"$CPU_GOVERNOR" 2>/dev/null
  lipc-set-prop com.lab126.powerd preventScreenSaver 1
}

prepare_sleep() {
  echo "Preparing sleep"

  "$EIPS" -f -g "$DIR/sleeping.png"

  # Give screen time to refresh
  sleep 2

  # Ensure a full screen refresh is triggered after wake from sleep
  num_refresh=$FULL_DISPLAY_REFRESH_RATE
}

refresh_dashboard() {
  echo "Refreshing dashboard"
  "$DIR/wait-for-wifi.sh" "$WIFI_TEST_IP"

  "$FETCH_DASHBOARD_CMD" "$DASH_PNG"
  fetch_status=$?

  if [ "$fetch_status" -ne 0 ]; then
    echo "Not updating screen, fetch-dashboard returned $fetch_status"
    return 1
  fi

  if [ "$num_refresh" -eq "$FULL_DISPLAY_REFRESH_RATE" ]; then
    num_refresh=0

    # trigger a full refresh once in every 4 refreshes, to keep the screen clean
    echo "Full screen refresh"
    "$EIPS" -f -g "$DASH_PNG"
  else
    echo "Partial screen refresh"
    "$EIPS" -g "$DASH_PNG"
  fi

  num_refresh=$((num_refresh + 1))
}

log_battery_stats() {
  battery_level=$(gasgauge-info -c)
  echo "$(date) Battery level: $battery_level."

  if [ "$LOW_BATTERY_REPORTING" = true ]; then
    battery_level_numeric=${battery_level%?}
    if [ "$battery_level_numeric" -le "$LOW_BATTERY_THRESHOLD_PERCENT" ]; then
      "$LOW_BATTERY_CMD" "$battery_level_numeric"
    fi
  fi
}

# is_charging: true if the Kindle reports that it is charging (powerd, else the PW3
# charger file). Unknown counts as not charging.
is_charging() {
  _c=$(lipc-get-prop com.lab126.powerd isCharging 2>/dev/null | tr -dc '0-9')
  case $_c in
    1) return 0 ;;
    0) return 1 ;;
  esac
  [ -r "$CHARGER" ] || return 1
  _c=$(tr -dc '0-9' <"$CHARGER")
  [ "$_c" = 1 ]
}

# set_wake_alarm SECONDS: program the RTC to wake the device in SECONDS.
set_wake_alarm() {
  duration=$1

  if [ -e "$RTC" ]; then
    # Kindle 4 and other mxc_rtc devices (upstream behaviour)
    [ "$(cat "$RTC")" -eq 0 ] && printf '%s' "$duration" >"$RTC"
    return 0
  fi

  alarm_set=false
  for rtc in "$RTC_CLASS_DIR/rtc1" "$RTC_CLASS_DIR/rtc0"; do
    [ -w "$rtc/wakealarm" ] && [ -r "$rtc/since_epoch" ] || continue
    now=$(cat "$rtc/since_epoch" 2>/dev/null)
    case $now in '' | *[!0-9]*) continue ;; esac
    echo 0 >"$rtc/wakealarm" 2>/dev/null
    if echo $((now + duration)) >"$rtc/wakealarm" 2>/dev/null; then
      alarm_set=true
    fi
  done
  [ "$alarm_set" = true ] && return 0

  if command -v rtcwake >/dev/null 2>&1 && rtcwake -d "$RTCWAKE_DEVICE" -m no -s "$duration" >/dev/null 2>&1; then
    return 0
  fi

  echo "Could not program a wake alarm"
  return 1
}

rtc_sleep() {
  duration=$1

  if [ "$DEBUG" = true ]; then
    sleep "$duration"
  else
    if ! set_wake_alarm "$duration"; then
      # without an alarm the device would not wake up again
      sleep "$duration"
      return
    fi
    if ! echo "mem" >"$POWER_STATE"; then
      echo "Suspend failed, sleeping instead"
      sleep "$duration"
    fi
  fi
}

# alarm_in SECS START: SECS (from next-wakeup, evaluated at START) minus the time this
# cycle has taken since START (Wi-Fi wait, fetch, eips, the 10 s pause), so the device
# wakes at the cron time and not one cycle later. Two seconds are kept as margin
# (whole-second clocks), so it never wakes before the cron time and gets "1 s" from
# next-wakeup. At least 20 s.
alarm_in() {
  _end=$(date +%s 2>/dev/null)
  case $_end in '' | *[!0-9]*) _end=$2 ;; esac
  _lag=$((_end - $2 - 2))
  [ "$_lag" -gt 0 ] || _lag=0
  _in=$(($1 - _lag))
  [ "$_in" -ge 20 ] || _in=20
  echo "$_in"
}

main_loop() {
  first_cycle=true
  while true; do
    log_battery_stats

    cycle_start=$(date +%s 2>/dev/null)
    case $cycle_start in '' | *[!0-9]*) cycle_start=0 ;; esac
    next_wakeup_secs=$("$DIR/next-wakeup" --schedule="$REFRESH_SCHEDULE" --timezone="$TIMEZONE")
    case $next_wakeup_secs in
      '' | *[!0-9]* | 0)
        echo "next-wakeup returned '$next_wakeup_secs', using 1800"
        next_wakeup_secs=1800
        ;;
    esac

    if [ "$next_wakeup_secs" -gt "$SLEEP_SCREEN_INTERVAL" ]; then
      action="sleep"
      prepare_sleep
    else
      action="suspend"
      refresh_dashboard
    fi

    # take a bit of time before going to sleep, so this process can be aborted; longer
    # after the start and while charging (no battery cost then), short otherwise
    if [ "$first_cycle" = true ] || is_charging; then
      pause=$ABORT_WINDOW_LONG
    else
      pause=$ABORT_WINDOW
    fi
    first_cycle=false
    echo "Abort window ${pause}s"
    [ "$pause" -gt 0 ] && sleep "$pause"

    if [ "$cycle_start" -gt 0 ]; then
      sleep_secs=$(alarm_in "$next_wakeup_secs" "$cycle_start")
    else
      sleep_secs=$next_wakeup_secs
    fi
    echo "Going to $action, next wakeup in ${sleep_secs}s (next-wakeup said ${next_wakeup_secs}s)"

    rtc_sleep "$sleep_secs"
  done
}

init
main_loop
