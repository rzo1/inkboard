# Inkboard on the Kindle (kindle-dash)

Kindle-side files that Inkboard hands out per target. The primary target is a jailbroken
Kindle Paperwhite 3 (1072×1448, 16 grays, firmware 5.x) running
[kindle-dash](https://github.com/pascalw/kindle-dash), which pulls a PNG over plain HTTP.

| File | Kind | Goes to (on the Kindle, kindle-dash dir `/mnt/us/dashboard`) |
|---|---|---|
| `fetch-dashboard.sh.tmpl` | template, rendered per target | `local/fetch-dashboard.sh` |
| `env.sh.tmpl` | template, rendered per target | `local/env.sh` |
| `next-wakeup` | static | `next-wakeup` (stock binary becomes `next-wakeup.bin`) |
| `dash.sh` | static, kindle-dash `dash.sh` with PW3 fixes (MIT, see `LICENSE.kindle-dash`) | `dash.sh` |
| `install.sh` | static | run once on the Kindle, copies the files above |
| `test/` | tests, `kindle/test/run.sh` | — |

Research basis: kindle-dash **v1.0.0-beta.4, commit `c83842e7561340e902812f358481f689cdec24a4`**
(2022-07-27; `main` has had no commits since, checked 2026-12-06). Line numbers below refer to that commit.

## How kindle-dash works

* `start.sh` sources `local/env.sh` once (`src/start.sh:11-12`) and starts `dash.sh` in the
  background with output appended to `logs/dash.log` (`src/start.sh:7,17`). Environment changes
  therefore need `stop.sh` + `start.sh` (`src/stop.sh:2` is `pkill -f dash.sh`).
* `dash.sh` `init` (`src/dash.sh:20-34`) requires `TIMEZONE` and `REFRESH_SCHEDULE`, stops the
  Kindle UI with `/etc/init.d/framework stop`, sets the CPU governor to `powersave` and
  `lipc-set-prop com.lab126.powerd preventScreenSaver 1`.
* Main loop (`src/dash.sh:98-119`), once per wake-up:
  1. `log_battery_stats` (`:74-84`): `gasgauge-info -c` → e.g. `73%`; with
     `LOW_BATTERY_REPORTING=true` the last character is stripped and `local/low-battery.sh <n>` runs
     at or below `LOW_BATTERY_THRESHOLD_PERCENT`.
  2. `next_wakeup_secs=$("$DIR/next-wakeup" --schedule="$REFRESH_SCHEDULE" --timezone="$TIMEZONE")`
     (`:102`), **every loop**, from the environment captured at start.
  3. If `next_wakeup_secs > SLEEP_SCREEN_INTERVAL` it shows `sleeping.png` with a full refresh and
     **does not fetch** (`:104-106`, `prepare_sleep` `:36-46`); otherwise `refresh_dashboard`.
  4. `refresh_dashboard` (`:48-72`): `wait-for-wifi.sh "$WIFI_TEST_IP"` (pings up to 30 times, 1 s
     apart, `src/wait-for-wifi.sh:9-23`; its exit code is ignored), then
     `local/fetch-dashboard.sh "$DIR/dash.png"`. **Non-zero exit → screen not updated** (`:52-58`).
     Otherwise `eips -g dash.png` (partial) or `eips -f -g dash.png` (full flash every
     `FULL_DISPLAY_REFRESH_RATE` refreshes, `:60-71`).
  5. `sleep 10` (abort window, `:113`), then `rtc_sleep` (`:86-96`): writes the seconds to
     `/sys/devices/platform/mxc_rtc.0/wakeup_enable` (only if it reads 0) and `echo mem >/sys/power/state`.
     With `DEBUG=true` it uses `sleep` instead.
  Consequence: the wake time is computed *before* the fetch and the 10 s pause, so refreshes happen
  10-40 s after the scheduled minute (also reported in
  [issue #25](https://github.com/pascalw/kindle-dash/issues/25)).
* `local/fetch-dashboard.sh` gets exactly one argument, the output path (`src/local/fetch-dashboard.sh:2-4`,
  example uses `"$(dirname "$0")/../xh" -d -q -o "$1" get <url>`).
* `local/env.sh` variables (`src/local/env.sh`, defaults in `src/dash.sh:10-16`):
  `WIFI_TEST_IP` (default `1.1.1.1`), `REFRESH_SCHEDULE` (5-field cron, default `2,32 8-17 * * MON-FRI`),
  `TIMEZONE` (IANA, used by `next-wakeup`), `FULL_DISPLAY_REFRESH_RATE` (4 in env.sh, 0 in dash.sh),
  `SLEEP_SCREEN_INTERVAL` (3600), `LOW_BATTERY_REPORTING` (false), `LOW_BATTERY_THRESHOLD_PERCENT` (10).
  `RTC` is not configurable upstream: `RTC=/sys/devices/platform/mxc_rtc.0/wakeup_enable` (`src/dash.sh:13`).
* `next-wakeup` is a Rust binary (`src/next-wakeup/src/main.rs`) built for `arm-unknown-linux-musleabi`
  (`Makefile:16-18`) around **cron-parser 0.7.7** (`src/next-wakeup/Cargo.lock`). It prints
  `next - now` in seconds for **one** expression. Dialect (cron-parser 0.7.7 `src/lib.rs`, `parse` and
  `parse_field`): 5 fields; `*`, `*/N`, `N`, `A-B`, lists; weekday names SUN..SAT; **no `A-B/N`**
  (parse error → the binary panics, `main.rs:33` `expect`); day-of-month and day-of-week are ANDed;
  a weekday mismatch adds a whole day keeping hour and minute (can overshoot when the weekday
  does not match; harmless if a weekday-independent expression is part of the schedule).
* HTTP clients: the release ships **xh 0.16.1** built with rustls (`Makefile:20-30`, CHANGELOG
  beta.4). The README notes that the Kindle's built-in `curl` and `wget` cannot do modern HTTPS
  (old OpenSSL, `README.md:54`); irrelevant for Inkboard's plain HTTP on the LAN. xh segfaults on a
  Kindle Keyboard ([issue #24](https://github.com/pascalw/kindle-dash/issues/24)).
  A PW2 firmware 5.11.1.1 root file system dump (`birdsofsummer/kpw2_rom` @ `163b9f6`, platform
  `pinot_wario`, the same "wario" platform as the PW3) contains `/usr/bin/curl` with
  **libcurl 7.61.0** and **OpenSSL 1.0.x** (`libssl.so.1.0.0`), and **BusyBox v1.28.3** with `wget`,
  `od`, `timeout`, `rtcwake`, `mktemp`. The fetch script prefers `curl`, then busybox `wget`, then
  kindle-dash's `xh`.
* Battery reading: only `gasgauge-info -c` (above). Wifi: only the ping in `wait-for-wifi.sh`; no
  explicit wifi on/off. Display: `/usr/sbin/eips -g|-f -g <png>`; images should be grayscale PNGs without
  alpha at the panel resolution (kindle-dash `docs/tipstricks.md:8-9`).

### Upstream kindle-dash does not work on a PW3 as is

[Issue #25](https://github.com/pascalw/kindle-dash/issues/25) (comments of 2024-08-26 and
2026-11-29, a PW3 on FW 5.16.2.1.1): `/etc/init.d/framework: not found` (the UI runs under upstart),
`cat: can't open '/sys/devices/platform/mxc_rtc.0/wakeup_enable'` followed by `sh: bad number`, i.e. the
device suspends without a wake alarm or does not suspend at all. The PW3 has the standard RTC class
devices `/sys/class/rtc/rtc0`, `rtc1` (`max77696-rtc`, `wakealarm`, `since_epoch`) instead. The fork
[kafisatz/kindle-dash](https://github.com/kafisatz/kindle-dash) (commit `2a67a53`, tested on a PW3)
uses `stop framework; stop lab126_gui` and `rtcwake -d /dev/rtc1 -m no -s <secs>`.
`kindle/dash.sh` contains these fixes with automatic fallbacks (see its header); `install.sh` installs it
and keeps the original as `dash.sh.orig`. It also removes the **alarm lag** of upstream: the RTC alarm
is set to the `next-wakeup` value minus the time the cycle has taken since `next-wakeup` was evaluated
(Wi-Fi wait, fetch, `eips`, the 10 s pause), minus a 2 s margin for whole-second clocks, at least 20 s.
Upstream sleeps the full value after the cycle, so every wake came 15-40 s after the cron time. If a Kindle already runs a patched `dash.sh`, ours is
a superset.

## Telemetry sources (basis for the M9 device check)

Each value is validated in the script (numbers only where numeric, range-checked, strings
whitelisted and length-capped, then URL-encoded); a value that cannot be read is **left out** of the
query, never sent empty or guessed. Sources: **V** = verified in source/docs (cited), **P** =
plausible, unverified on a PW3.

| Value | Command / file, in order | Query param | Where Inkboard shows it | Status |
|---|---|---|---|---|
| Battery % | 1. `lipc-get-prop com.lab126.powerd battLevel` (KOReader `frontend/device/kindle/powerd.lua:180-183`; KindleModding `com.lab126.powerd.md`: `battLevel Int r [51]`) 2. `gasgauge-info -c` → `73%` (kindle-dash `dash.sh:75`; on FW 5.11 a shell script that prints `$(cat /sys/class/power_supply/*bat*/capacity)%`) 3. `/sys/class/power_supply/*bat*/capacity`, `/sys/devices/system/wario_battery/wario_battery0/battery_capacity` (KOReader `device.lua:1421`, PW3) | `battery` (0-100) | battery widget, footer (optional battery), device list, device page, 7-day history, *battery low* status | V (lipc on 5.x, sysfs path for PW3 in KOReader), gasgauge script V for FW 5.11 wario |
| Charging | 1. `lipc-get-prop com.lab126.powerd isCharging` (KOReader `powerd.lua:197-205`; KindleModding `isCharging Int r [0]`) 2. `/sys/devices/system/wario_charger/wario_charger0/charging` (KOReader `device.lua:1422`, PW3) 3. `/sys/class/power_supply/*bat*/status` (`Charging` → 1; `Discharging`, `Not charging`, `Full` → 0; KOReader uses `max77696-battery/status` on the PW2, `device.lua:1341`) | `charging` (0/1) | battery widget (charging symbol), device page | V (1, 2), P (3) |
| Wifi signal | 1. `lipc-get-prop com.lab126.wifid signalStrength` → `N/M` bars, sent as `N*100/M` (KindleModding `com.lab126.wifid.md`: `signalStrength Str r [5/5]`; KOReader `device.lua:226` shows `signalStrength "1/5"` events) 2. `/proc/net/wireless`, `wlan0` level in dBm 3. `wpa_cli -i wlan0 signal_poll` → `RSSI=-56`; dBm mapped to `2*(dBm+100)` clamped to 0-100 | `wifi` (0-100 %) | device page, device list | V that the property exists (docs, newer FW); P for PW3 values, P for 2 and 3 |
| Firmware | 1. `/etc/prettyversion.txt` `Kindle 5.16.2.1.1 (…)` → `5.16.2.1.1` (parsing as in KOReader `platform/kindle/koreader.sh:258`; PW2 dump: `Kindle 5.11.1.1 (~~otaVersion~~)`) 2. `/etc/version.txt` text after `:` (PW2 dump: `System Software Version: 001-juno_110101_pinot_wario-352853`), whitelisted, ≤ 40 chars | `fw` | device page | V |
| Model code | `/proc/usid`: serial starting with `B` or `9` → characters 3-4, otherwise characters 4-6; PW3 codes `0G1 0G2 0G4 0G5 0G6 0G7 0KB 0KC 0KD 0KE 0KF 0KG 0LK 0LL` (KOReader `device.lua:2136-2209`). The serial itself is never sent or logged. | `model` | device page (server maps code → "Paperwhite 3") | V |
| Uptime | `/proc/uptime`, integer part | `uptime` (s) | device page | V (standard Linux); P whether suspend time is included on the PW3's 3.0 kernel |
| Battery temperature | `lipc-get-prop com.lab126.powerd battTemperature`, assumed °F (KindleModding: `battTemperature Int r [73]`), sent as °C. `gasgauge-info -k` is not used: on FW 5.11 it prints the raw sysfs value without a unit | `temp` (°C, optional extra) | device page (optional) | P (unit unverified) |
| Free storage | `df -k /mnt/us`, "Available" column | `storage` (MiB, optional extra) | device page (optional) | P |
| Free memory | `/proc/meminfo` `MemAvailable`, else `MemFree+Buffers+Cached` (MemAvailable needs kernel ≥ 3.14) | `mem` (MiB, optional extra) | device page (optional) | P |
| Follows server schedule | `../next-wakeup` contains the Inkboard wrapper marker → 1, stock binary → 0 | `sched` (0/1) | device page; the server uses its schedule for *late/offline* only if `sched=1` | V (own file) |
| Result of the previous fetch | written by the script itself to `local/state/inkboard-last` at the end of every run, validated against the list before sending: `ok`, `size` (valid PNG but not `INKBOARD_WIDTH`×`INKBOARD_HEIGHT`), `png` (not a PNG, truncated, empty or larger than `INKBOARD_MAX_BYTES`), `http4xx`, `http5xx` (any other non-200 status), `net` (no HTTP answer, or the image could not be written), `timeout` (per-attempt deadline hit) | `last` (left out before the first run) | device page ("last fetch failed: …"); `last=size` raises *Auflösung passt nicht – Skript neu installieren* / *Resolution mismatch – reinstall the script* (size or rotation of the target changed after the script was generated). The server learns about failed runs only with the next successful request. | V (own file) |
| Script version | rendered constant `@@INKBOARD_SCRIPT_VERSION@@` | `script` | device page, *script outdated* status | V (own file) |
| Last seen | server-side: time of the request | — | footer ("Stand"), device page, device list, *never seen/online/late/offline* | — |
| Last wake reason | no reliable source found (powerd's `status` property has no wake reason; kindle-dash always wakes by RTC alarm) | not sent | — | not available |

Failure behaviour: every reader suppresses stderr; a missing tool, missing file or garbage output
just moves on to the next source. The exact failure output of `lipc-get-prop` (unknown property,
powerd not running) is unverified, so any non-numeric answer counts as failure; `gasgauge-info -c`
on FW 5.11 prints only `%` when `/sys/class/power_supply/*bat*/capacity` is missing. Note that kindle-dash stops the UI framework but powerd keeps
running (it sets `preventScreenSaver` after `framework stop`, `src/dash.sh:30-33`).

Query order (the M1 endpoint must accept all, ignore unknown ones, never trust them):

```
GET /api/targets/{id}/image.png?token=…&battery=73&charging=1&wifi=60&fw=5.16.2.1.1&model=0G1&uptime=12345&temp=25&storage=2048&mem=50&last=ok&sched=1&script=1
```

## Refresh scheduling

Findings:
* `REFRESH_SCHEDULE` is fixed for the life of `dash.sh` (environment from `start.sh`), but
  `next-wakeup` is **called every loop** (`dash.sh:102`). `fetch-dashboard.sh` is a child process and
  cannot change `dash.sh`'s environment, and its exit code only decides about the screen update.
* One cron expression cannot express "every 3 min 06:30-08:00 Mon-Fri, every 30 min otherwise"
  (minute and hour sets are a cross product, `A-B/N` is not supported).
* The kindle-dash author recommends replacing `next-wakeup` by a shell script for custom intervals
  ([issue #17 comment](https://github.com/pascalw/kindle-dash/issues/17#issuecomment-893769600)).

**Mechanism (implemented and tested here):**
1. With every successful image the server sends
   * `X-Inkboard-Schedule: <cron>;<cron>;…` — the target's whole refresh plan as a union of
     expressions in the target's time zone (1-16 expressions, ≤ 1024 chars, characters
     `0-9 A-Z a-z * , / ; - space`, dialect above);
   * `X-Inkboard-Timezone: Europe/Berlin` — the target's time zone;
   * `X-Inkboard-Tz-Posix: CET-1CEST,M3.5.0,M10.5.0/3` — the same zone as POSIX TZ rule (the last line
     of the zone's TZif file). Kindle FW 5.x ships no zoneinfo files (PW2 5.11.1.1 rootfs:
     `/usr/share/zoneinfo` holds only `zone.tab` and `iso3166.tab`), so this is the only way the device
     can compute UTC offsets. Characters `A-Za-z0-9<>+,./:-`, 4-64 chars, starting with a letter or `<`,
     at least one digit. Always send it together with `X-Inkboard-Timezone`. The script stores it as
     two lines, rule and the zone it came with (`local/state/inkboard-tz-posix`); a valid zone with a
     missing or invalid rule deletes the stored rule, a rule without a valid zone is ignored;
   * `X-Inkboard-Refresh: 180` — the refresh interval that applies now (the transit window's step inside
     a window, the target's refresh hint outside; inside the target's quiet hours the seconds until the
     next planned wake). Logged by the script, used for display only; the device follows the schedule.
2. `fetch-dashboard.sh` validates them and stores them atomically in `local/state/inkboard-schedule`,
   `local/state/inkboard-timezone` and `local/state/inkboard-tz-posix`. Invalid values are ignored (previous ones kept).
3. The `next-wakeup` wrapper evaluates every expression with the stock binary (`next-wakeup.bin`) and
   returns the earliest. Fallback order: stored server schedule → `INKBOARD_SCHEDULE` from `env.sh` →
   `--schedule` (`REFRESH_SCHEDULE`) → `INKBOARD_FALLBACK_INTERVAL` (1800 s). Clamped to 20 s … 1 day.
   It always prints a positive integer.
4. **Repeated hour when DST ends.** cron-parser 0.7.7 resolves an ambiguous local time to the *later*
   instant, so at 02:10 CEST on the fall-back day `0,30 * * * *` yields 02:30 **CET** (80 min) and the
   device sleeps through the first 02:30 (the playlist rules say the repeated hour counts twice). The
   wrapper therefore also evaluates each expression in the current fixed offset (`Etc/GMT-2` for
   CEST) and takes that result if it is earlier and the zone still has the same offset at that
   instant (checked with `TZ=<POSIX rule> date -d @epoch +%z`, verified with busybox 1.28.3). Rule
   source: stored `X-Inkboard-Tz-Posix` (only if its second line equals the stored zone) →
   `INKBOARD_TZ_POSIX` from `env.sh` (only with `TIMEZONE`) → last line of
   `/usr/share/zoneinfo/<zone>` if present. A fixed-offset result is only taken if it is at most
   3600 s earlier than the zone result (a DST overlap never shifts more), so a wrong rule cannot cause
   an early wake of hours. Without a rule, or for zones with a non-whole-hour offset, the overlap is
   not corrected (the device then wakes one cycle late once a year).

**Quiet hours (M9).** A target can have quiet hours (default for new targets 23:00-05:00, target's
local time, editable in the web app): the baseline expressions leave out the quiet hours and add one
wake at their end, so the device suspends through the night (e.g. `*/30 5-22 * * *` for 30 min with
23:00-05:00; quiet hours ending at 05:30 give `*/30 6-22 * * *;30 5 * * *`). A transit window that
reaches into the quiet hours keeps its dense wakes there ("unless a window says otherwise"). Quiet
hours start or end in whole minutes, at most 20 h; overnight works.

Because the device gets the whole plan and not a "next wake in N s" value, window boundaries are
exact (no one-cycle lag); only an *edited* schedule takes effect one wake-up late (the wrapper runs before
the fetch). Battery: outside windows the device suspends to RAM for the whole baseline interval.

**Server side (M5/M8) has to generate the expressions.** Per display window (weekday set, start,
end, step in minutes) emit enumerated minute lists, because `A-B/N` is not available:

| Window | Expressions |
|---|---|
| Mon-Fri 06:30-08:00, every 3 min | `30,33,36,39,42,45,48,51,54,57 6 * * 1-5` · `*/3 7 * * 1-5` · `0 8 * * 1-5` |
| Baseline every 30 min, all days | `0,30 * * * *` |

Header: `X-Inkboard-Schedule: 30,33,36,39,42,45,48,51,54,57 6 * * 1-5;*/3 7 * * 1-5;0 8 * * 1-5;0,30 * * * *`
(this exact value is a test fixture; the wrapper yields 110 s at Mon 06:31:10, 90 s at 07:58:30,
1200 s at 09:10, 1730 s on Saturday 06:31:10, 600 s across the 2027-03-28 DST gap; with
`0,30 * * * *` on 2027-10-31: 600 s at 01:50 CEST, 1200 s at 02:10 CEST and at 02:40 CET).
Rules: always include one weekday-independent baseline expression (`dom` and `dow` `*`), so the
weekday overshoot of cron-parser 0.7.7 cannot skip a window; use `*/N` only where N divides 60;
start windows a few minutes early (lead time) if the transit widget needs fresh data at window start.
`REFRESH_SCHEDULE` in `env.sh` is only the single baseline expression (for a device without the wrapper).

**Status computation (M1): grace constant 120 s.** With `sched=1` the expected next contact is
the next match of the schedule after *last seen*, plus **120 s**; with `sched=0` or no schedule use
the target's plain refresh hint plus the same 120 s. *Last seen* is the time the request arrives, so
only the time until the request is sent counts, not its duration. Measured from the cron time
(`dash.sh` compensates the cycle, see above):

| Step | Normal worst case | Fast-fail worst case |
|---|---|---|
| Alarm margin (2 s) + resume from suspend | 4 s | 4 s |
| `wait-for-wifi.sh`: up to 31 × `ping -c 1` with 30 × `sleep 1` (kindle-dash `src/wait-for-wifi.sh`) | 10 s (association, first ping answers) | 30 s (every ping fails at once, then kindle-dash fetches anyway) |
| `fetch-dashboard.sh` until the request that succeeds is sent | 1 s (first attempt) | 75 s (attempts 1 and 2 each end at the 25 s deadline, or at most 30 s with the TERM/KILL backstop, plus 5 s and 10 s back-off; attempt 3 is sent) |
| **Total** | **15 s** | **109 s** |

The grace of **120 s** covers the fast-fail worst case (109 s, rounded up). Not covered on purpose:
pings that time out instead of failing (busybox `ping` waits up to 10 s, `-W` default; 31 × 10 + 30
= 340 s Wi-Fi wait): such a wake shows up as *late*. The absolute worst case for one wake until the
device suspends again is 4 + 340 + 105 (3 × 30 + 15) + 15 (`eips`, `sleep 10`) = **464 s**; the
device then reports `last=net` or `last=timeout` with the next successful request.

The table above is the upstream timing. **M9 battery settings** (generated `env.sh`, script version 2):
`INKBOARD_RETRIES=2` (attempts 1 and 2, back-off 5 s: fast-fail fetch 25 + 5 = 30 s until attempt 2 is
sent, total fast-fail worst case 4 + 30 + 30 = 64 s, still inside the 120 s grace) and the abort window
of `dash.sh` (see below) 3 s instead of 10 s. A normal wake is about 4 s resume + 3-6 s Wi-Fi + 1-2 s
fetch and `eips` + 3 s abort window ≈ **12 s awake**, against about 20 s upstream.

### Abort window and other battery settings (M9)

Upstream `dash.sh` sleeps 10 s after every screen update before it suspends, so the user can stop it
(`killall dash.sh` over SSH, or the KUAL "stop" entry). The patched `dash.sh` makes that window configurable:

| Variable (`env.sh`) | Generated | Upstream default | Meaning |
|---|---|---|---|
| `ABORT_WINDOW` | `3` | `10` | seconds awake after each update before suspend (0-99) |
| `ABORT_WINDOW_LONG` | `60` | `ABORT_WINDOW` | used on the **first** cycle after start and **while charging** (`lipc-get-prop com.lab126.powerd isCharging`, else the sysfs charger file `CHARGER`), so there is always time to stop it after a start or with the cable in (0-999) |
| `INKBOARD_RETRIES` | `2` | `3` (script) | fetch attempts per wake |
| `FULL_DISPLAY_REFRESH_RATE` | `4` (kept) | `0` | full (flashing) refresh every 4th update; a full refresh costs about 1 s of the panel, not a wake, so it is about ghosting, not battery |

Invalid values fall back to 10 s. The wake alarm still compensates the whole cycle (the abort window
counts into it), so the cron times stay exact.

## Template rendering contract (M8)

Placeholders are `@@NAME@@`, each inside single quotes. Substitute the value with every `'` replaced by
`'\''`, reject values containing newline or NUL, and validate before rendering (the script validates
again and refuses to run with exit 3):

| Placeholder | Template | Value |
|---|---|---|
| `INKBOARD_SERVER_URL` | fetch | `http(s)://host[:port]`, characters `A-Za-z0-9.:/_~%-` (the LAN URL the Kindle can reach) |
| `INKBOARD_TARGET_ID` | fetch | `[A-Za-z0-9_-]+` |
| `INKBOARD_TOKEN` | fetch | the target's token (any characters; the script percent-encodes it) |
| `INKBOARD_SCRIPT_VERSION` | fetch | integer; bump whenever any file in `kindle/` changes behaviour; *script outdated* if the reported value is lower |
| `INKBOARD_WIDTH`, `INKBOARD_HEIGHT` | fetch | pixel size of the PNG exactly as the endpoint serves it (after rotation), PW3: 1072, 1448 |
| `INKBOARD_WIFI_TEST_HOST` | env | host of the server URL |
| `INKBOARD_TIMEZONE` | env | target time zone (IANA) |
| `INKBOARD_FALLBACK_SCHEDULE` | env | one baseline expression, e.g. `*/30 * * * *` |
| `INKBOARD_SCHEDULE` | env | the current `X-Inkboard-Schedule` value |
| `INKBOARD_SLEEP_SCREEN_INTERVAL` | env | seconds; recommended `86400` (keep the dashboard with its "last updated" footer instead of kindle-dash's sleeping picture) |
| `INKBOARD_TZ_POSIX` | env | POSIX TZ rule of the target zone, same value as `X-Inkboard-Tz-Posix` |

Validation rules (`VALIDATORS` in `kindle/test/tool.py`, the reference the server must copy): values
containing newline, carriage return or NUL are always rejected; server URL `https?://[A-Za-z0-9.:/_~%-]+`;
target id `[A-Za-z0-9_-]+`; token non-empty, otherwise any characters (including `@@`); script
version, width (1-20000), height (1-20000), sleep interval decimal integers; Wi-Fi test host
`[A-Za-z0-9.:-]{1,253}`; time zone `[A-Za-z0-9_+/-]{1,64}` without `..`, `//`, leading or trailing
`/`; fallback schedule exactly one cron expression; schedule 1-16 expressions (the tests check that
tool.py and the shell validator agree on every vector); POSIX rule as above. Unknown keys, unused
values and leftover placeholders are errors.

`kindle/test/tool.py render` is a reference implementation. Endpoint behaviour the script relies on:
`200` + `image/png` on success; `401`/`404` for a wrong token or target (the script does not retry
4xx except 408/429); `5xx` is retried (3 attempts, 5 s and 10 s apart, 10 s connect timeout).

**One hard deadline per attempt, for every client:** `INKBOARD_MAX_TIME` = 25 s over connect,
headers and body. busybox wget's `-T` and xh's `--timeout` only limit idle time, so the script runs
the client under `timeout`, whose dialect is detected at run time by probing `timeout … sleep 0`
(not `true`, which need not exist as a binary): `timeout -t SECS` in busybox up to 1.29, such as the
Kindle's 1.28.3 (log: `old`); `timeout -k 2 SECS` in coreutils and in busybox 1.36+, which
accepts `-k` (`newk`); `timeout SECS` in busybox 1.30-1.35 (`new`). The probe order matters: `-k`
is tried before the plain form, because a `timeout` without `-k` that runs the client as its child
(unlike busybox, which execs the client) would TERM the child and exit, and the backstop would then
signal `timeout`'s PID instead of the client, leaving a TERM-ignoring client running. If there is
no usable `timeout`, the client runs
under a watchdog subshell that sends TERM and 2 s later KILL to the client and is itself killed
afterwards. With a timeout applet the watchdog still runs as a backstop 3 s after the deadline
(coreutils-style `timeout` also gets `-k 2`), so a client that ignores TERM cannot outlive it. The
client's PID file is removed as soon as the client is reaped, so the exit trap never kills a reused
PID. curl additionally gets `--max-time`; curl's exit 28 counts as `timeout` only if the attempt ran
up to the deadline, an earlier 28 is a connect timeout (`last=net`, logged as "no connection within
10s").

Tested for every client the stage has (host: curl, xh; Docker: busybox 1.28.3 wget, xh) and every
mechanism, all under the restricted test PATH: watchdog only, the stage's real `timeout` (busybox
1.28.3 `-t` in Docker, coreutils `-k` on the host), and emulations of the three dialects
(`test/fake_timeout.py`, with busybox's process layout: the client keeps the PID, a forked watcher
sends TERM). Per combination: a body dripping 1 B/s ends at the 3 s deadline (≤ 6 s), and a client
that ignores TERM ends at 5 s (watchdog, `-k 2`: KILL at deadline + 2) or 8 s (TERM-only `timeout`:
backstop TERM at deadline + 3, KILL 2 s later), ±1 s, and is not left running.

**Size cap:** curl gets `--max-filesize` = `INKBOARD_MAX_BYTES` (8 MiB), and the output of curl and
wget goes through `head -c MAX+1`, so an endless body is cut at the cap and the client dies of
SIGPIPE; nothing larger than the cap is written to `/mnt/us`. xh writes the file itself and is
bounded only by the deadline. `head -c` and `od -j/-N` are optional busybox features
(`FEATURE_FANCY_HEAD`, `od` options) and are probed at every run (`printf abc | head -c 2`): without
`head -c` the body is written directly and only the deadline (and curl's `--max-filesize`) bound it
before the size check; without `od -j/-N` the PNG header and trailer are read with `dd bs=1 skip= count=`.

**Stale temp files:** files of a run that was killed hard (`.curl-*` contains the token, `.headers-*`,
`.inkboard-*.png`, …) are removed by the next run when they are older than one hour
(`find -mmin +60`; skipped silently if `find` lacks it).

**Token visibility:** curl gets the URL (and token) through a config file (`-K`, in `local/state`,
removed on exit), so it is not in the process list. busybox 1.28.3 wget cannot read the URL from a
file or stdin, and xh needs it as an argument, so on those paths the token is in argv while the
request runs. This is accepted: every process on the Kindle runs as root, and the token is already
stored in plain text in the fetch script on the USB-readable user partition. The token is never written to the logs.

## Serving the files (M8, implemented)

`inkboard-core` packages this directory as resources (`${project.basedir}/../kindle`, target path
`dev/inkboard/core/kindle/dash/`; this directory stays the single source) and renders the templates with
`KindleDashPackage` (a Java port of `test/tool.py render`, byte-identical output and the same validators, checked by
`KindleDashPackageTest` against `python3 tool.py`). Endpoints, all with an admin session (the package contains the
token), `Cache-Control: no-store`, `Content-Disposition: attachment`:

| Endpoint | Content |
|---|---|
| `GET /api/admin/targets/{id}/kindle-dash/inkboard-kindle.zip[?server=URL]` | `inkboard-kindle/` with `install.sh uninstall.sh next-wakeup dash.sh LICENSE.kindle-dash INSTALL.txt local/fetch-dashboard.sh local/env.sh` (deterministic zip) |
| `GET /api/admin/targets/{id}/kindle-dash/fetch-dashboard.sh[?server=URL]` | the rendered fetch script (URL, target id, token, script version, size) |
| `GET /api/admin/targets/{id}/kindle-dash/env.sh` | the rendered `env.sh` (zone, POSIX rule, fallback and server schedule, wifi test host) |

`server` is the URL the **Kindle** uses (scheme, host, port 1-65535 only: no path, query, user info; default: the
URL the browser used). In the web app: *Geräte* → the device → *Kindle einrichten* (Devices → Set up the Kindle). Only the token is secret, and only
`local/fetch-dashboard.sh` contains it. Regenerating the token invalidates the downloaded script (the device then
gets 401 and keeps its last image): download the package again. The refresh schedule in `env.sh` comes from the
target's refresh hint and transit windows (`ScheduleGenerator`), the same as the `X-Inkboard-Schedule` header.

`KindleDashIT` runs the downloaded `fetch-dashboard.sh` against the embedded server with a fake Kindle file system
(`INKBOARD_SYSROOT`: sysfs battery and charging, `/proc/net/wireless`, `/etc/prettyversion.txt`, `/proc/usid`,
`/proc/uptime`) and checks that the image is written and every value arrives in the device status.

## Installation on the Kindle

Prerequisites: jailbroken PW3 with SSH (USBNetwork) and kindle-dash v1.0.0-beta.4 unpacked to
`/mnt/us/dashboard` (kindle-dash README "Installation"). Links (also in `INSTALL.txt` of the package and in the web
app):

- Jailbreak: https://kindlemodding.org/jailbreaking/index.html
- KUAL and MRPI (launcher, optional, for a start/stop menu entry):
  https://kindlemodding.org/jailbreaking/Legacy/post-jailbreak/installing-kual-mrpi/
- USBNetwork (SSH): https://www.mobileread.com/forums/showthread.php?t=225030
- kindle-dash v1.0.0-beta.4: https://github.com/pascalw/kindle-dash/releases/tag/v1.0.0-beta.4

1. In Inkboard: *Geräte* → the device → *Kindle einrichten* (Devices → Set up the Kindle) → check the server URL the
   Kindle will use (e.g. `http://192.168.1.10:8080`; the Kindle resolves no mDNS names) → *Paket (ZIP)*.
2. Unzip, copy `inkboard-kindle/` to the Kindle (USB drive mode or `scp -r inkboard-kindle kindle:/mnt/us/`).
3. On the Kindle: `sh /mnt/us/inkboard-kindle/install.sh /mnt/us/dashboard`
   (keeps the stock `next-wakeup` as `next-wakeup.bin` and replaced foreign files as `*.orig`; an
   existing `*.orig` is never overwritten, later backups get a timestamp suffix). It deletes the
   stored server schedule, zone, POSIX rule and last result in `local/state`, so the new `env.sh`
   applies until the first successful fetch (the package may belong to another target). It sets
   `local/fetch-dashboard.sh` to 700 and `local/env.sh` to 600 (best effort: `/mnt/us` is FAT, where Unix modes do not
   exist, so on the Kindle the token file is readable by every local process; it never leaves the device except in
   the request to Inkboard). Delete the downloaded zip from your computer after the installation.
4. Test one fetch: `/mnt/us/dashboard/local/fetch-dashboard.sh /tmp/test.png && eips -g /tmp/test.png`.
   Inkboard's target should now show *online* with battery, charging, signal and firmware.
5. Start: `/mnt/us/dashboard/stop.sh; /mnt/us/dashboard/start.sh` (or the KUAL entry). On the first cycle
   the device stays awake for the long abort window (`ABORT_WINDOW_LONG`, 60 s in the generated `env.sh`) and then
   suspends, so there is about a minute to stop it; later cycles suspend after `ABORT_WINDOW` (3 s), unless it
   is charging (60 s again). Logs: `/mnt/us/dashboard/logs/dash.log`.

**No `sleep` binary:** the watchdog counts with `sleep 1` and the probes run `sleep 0`, so without
`sleep` (never seen on a Kindle, busybox always has it) there is no hard deadline. The script logs
"no 'sleep' in PATH: the per-attempt deadline cannot be enforced", reports `deadline …, none, no sleep
binary` and still fetches with the client's own limits (curl `--max-time`; wget/xh idle timeouts);
retries then run without a back-off. It never reports a deadline it did not enforce.

## Uninstall

On the Kindle, after stopping the dashboard (`/mnt/us/dashboard/stop.sh`):
`sh /mnt/us/inkboard-kindle/uninstall.sh /mnt/us/dashboard`. It
* moves `next-wakeup.bin` (the stock binary) back to `next-wakeup` (fails, and leaves everything as
  is, if the wrapper is installed but `next-wakeup.bin` is missing);
* moves the first backups `dash.sh.orig`, `local/fetch-dashboard.sh.orig`, `local/env.sh.orig` back;
  without a backup, Inkboard's `local/` files are deleted (they contain the token) and Inkboard's
  `dash.sh` stays (kindle-dash needs one);
* deletes `local/state/inkboard-*` and Inkboard temp files (other files in `local/state` stay);
* lists later timestamped backups (`*.orig.<time>.<pid>`) and a `next-wakeup.orig`, which it leaves
  in place. It is idempotent; `install.sh` works again afterwards. Then start kindle-dash again
  (`/mnt/us/dashboard/start.sh`). Regenerating the target's token in Inkboard additionally revokes
  any copy of the old script.

By hand: `mv next-wakeup.bin next-wakeup`, `mv dash.sh.orig dash.sh`, `mv local/env.sh.orig local/env.sh`,
`mv local/fetch-dashboard.sh.orig local/fetch-dashboard.sh` (or delete it), `rm local/state/inkboard-*`.

## Tests

`kindle/test/run.sh` (needs `python3`; optional `dash`, Docker, `shellcheck`):
* runs the same suite with `dash`, `/bin/sh` and **BusyBox 1.28.3 ash** (the Kindle's version, the
  official `busybox:1.28.3` binary inside `python:3.12-alpine`, with all busybox applets first in
  `PATH`, so `wget`, `od`, `awk`, `sed`, `tr` are busybox 1.28.3 too);
* stubs `lipc-get-prop`, `gasgauge-info`, `wpa_cli`, `df`, `xh`, `eips`, `stop`, `rtcwake`, `sleep`
  (`test/stubs`, `test/dashstubs`) and fakes `/proc`, `/sys`, `/etc` through `INKBOARD_SYSROOT`;
* a Python HTTP stub (`test/stub_server.py`, 127.0.0.1, ephemeral port, killed on exit, self-exit after
  15 min) records the exact query; `test/next_wakeup_stub.py` is a port of next-wakeup/cron-parser 0.7.7;
* cases: all tools present, tools missing, sysfs fallbacks, garbage output, server down, 401, 5xx with
  retry, non-PNG, wrong size, truncated, empty body, special-character token (exact encoding, never
  printed, even when the client prints the URL), schedule headers valid/invalid, cron validator vectors,
  wrapper incl. DST gap and repeated hour, patched `dash.sh` on PW3/K4/rtcwake paths, a fake RTC
  (`test/fake_rtc.py`, FIFO) that rejects a new alarm while one is pending as the kernel does,
  per-attempt deadline for each client × mechanism (dripping server, TERM-ignoring client), size cap, `last=` codes,
  `install.sh` idempotency and backups, `uninstall.sh` (restore, state removal, idempotency,
  reinstall), no `sleep` binary, renderer validation, shellcheck;
* `dash.sh` alarm-lag compensation with a fake clock, `od` without `-j/-N`, curl connect timeout
  (stub), stale temp-file sweep;
* the adversary cases of round 1 (`test/adversary_kindle.sh`; the rebutted argv case only with
  `INKBOARD_ADVERSARY_MINOR=1`), rounds 2-4 (`test/adversary_kindle_r{2,3,4}.sh`; only the rebutted
  R2 connect-timeout case is opt-in);
* `INKBOARD_RTC_LOOP=200 kindle/test/run.sh` additionally runs the fake-RTC case 200 times per shell
  (`test/rtc_loop.sh`, dash.sh's real `set_wake_alarm`); it proves the fake is deterministic (the
  round-1 fake failed 17 of 50 runs on bash).

## Only verifiable on the real device

* `lipc-get-prop` values on the device's firmware (battLevel, isCharging, signalStrength format,
  battTemperature unit), and the sysfs paths as fallbacks.
* That the PW3 wakes from `/sys/class/rtc/rtc1/wakealarm` (or `rtc0`) after `echo mem >/sys/power/state`,
  and the real wake latency; whether `stop framework; stop lab126_gui` is enough for suspend to succeed.
* **rtc1 broken, rtc0 cannot wake the device.** The patched `dash.sh` writes the alarm to every RTC
  that accepts it (`rtc1`, then `rtc0`) and suspends as soon as one write succeeded. If `rtc1` is
  missing or rejects the alarm while `rtc0` accepts it but is not a wake source, the device suspends
  and never wakes (screen frozen on the last image, target goes *offline*, nothing in the log). Check
  `cat /sys/class/rtc/rtc*/name` and test each RTC on the charger: `echo 0 >/sys/class/rtc/rtcN/wakealarm;
  echo $(( $(cat /sys/class/rtc/rtcN/since_epoch) + 60 )) >/sys/class/rtc/rtcN/wakealarm; echo mem >/sys/power/state`.
  If only `rtc0` fails to wake, it is harmless while `rtc1` works; if `rtc1` fails, use
  `rtcwake -d /dev/rtc1` (remove the sysfs loop) or a USB power hold, and report it.
* That busybox `timeout -t` exists on the device's firmware (else the watchdog is used; both are tested).
* That busybox `head -c` and `od -j/-N` exist (`printf abc | head -c 2`, `printf abc | od -An -tx1 -j 1 -N 1`);
  both have tested fallbacks, but without `head -c` the size cap applies only after the download.
* That `find -mmin` works (stale temp-file sweep) and that `date +%s` is sane right after resume
  (alarm-lag compensation; a clock jump only shifts one wake, clamped to ≥ 20 s).
* That `curl` exists on the device's firmware (5.16.x) and behaves as on 5.11 (else `wget`/`xh` are used).
* `eips -g` with Inkboard's 8-bit grayscale PNG, partial vs. full refresh ghosting at 3-min intervals.
* Whether the Kindle charges while suspended (kindle-dash [issue #18](https://github.com/pascalw/kindle-dash/issues/18)).
* Whether `/proc/uptime` includes suspend time; `df`/`meminfo` values.
* **Battery measurement.** The estimate in the main README ("Battery life", about
  30 days with the defaults, 24 days with a Mon-Fri 06:20-08:00 commute every 3 min) rests on assumed
  PW3 currents (1 mA suspended, 150 mA awake, 12 s per wake). Measure on the real device:
  1. Charge to 100 %, unplug, note the time; keep the defaults (30 min, quiet hours 23:00-05:00) and the
     commute window you really use.
  2. After 3-4 days read the battery history on the device page (*Zustand*, one sample per 30 min) and
     note the % per day; `uptime` and `last` there show whether wakes are missed.
  3. Time one wake: *last seen* on the device page (request arrival, to the second in the API) minus the
     scheduled cron time is resume + Wi-Fi + request; add about 1 s for `eips` and the 3 s abort window
     (expected total about 12 s; Wi-Fi association is the unknown). `logs/dash.log` shows
     "Abort window 3s" and the "Going to suspend" line of each cycle.
  4. Report % per day and seconds per wake; if the measured awake time or currents differ, correct
     `BatteryEstimate` (`AWAKE_SECONDS`, `AWAKE_MA`, `SUSPEND_MA`) and the README table.
  5. Check that the device suspends while charging after the 60 s long abort window and charges
     (kindle-dash issue #18 above).
