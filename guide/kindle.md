# Kindle setup

Part of the [Inkboard documentation](../README.md#documentation).

The Kindle client is [kindle-dash](https://github.com/pascalw/kindle-dash) with a configuration that Inkboard
generates per target.

## Installation

1. Jailbreak the Kindle and install kindle-dash (links in the
   [Kindle client reference](../kindle/README.md#installation-on-the-kindle)).
2. In Inkboard: *Geräte* → the device → section *Kindle einrichten* (Set up the Kindle) → enter the server URL as the
   Kindle reaches it (an IP address, e.g. `http://192.168.1.10:8080`; the Kindle resolves no mDNS names) → *Paket (ZIP)*
   (Package (ZIP)).
3. Copy `inkboard-kindle/` to the Kindle, run `sh /mnt/us/inkboard-kindle/install.sh /mnt/us/dashboard`, test with
   `/mnt/us/dashboard/local/fetch-dashboard.sh /tmp/test.png && eips -g /tmp/test.png`, then start kindle-dash.
4. The device page (*Geräte* → the device, section *Zustand*, Status) shows the device as *online* with battery,
   signal and firmware. The start page lists devices that need attention.

The full procedure, the uninstallation, the telemetry sources, the refresh scheduling and the device tests are
described in the [Kindle client reference](../kindle/README.md#installation-on-the-kindle).

## Refresh and battery life

Each target has a refresh interval (default 30 min, range 5 min to 24 h) and optional quiet hours (default
23:00–05:00 for new targets). Transit windows add wake-ups every 1–30 min (default 3) only inside the window and its
lead time. The image response carries the refresh hint in `X-Inkboard-Refresh`; the generated scripts keep each wake
short (3 s abort window, 2 fetch attempts). Weather warnings and waste dates never add wake-ups. The mechanism is
described in [Refresh scheduling](../kindle/README.md#refresh-scheduling).

`BatteryEstimate` computes the expected runtime per charge for a Paperwhite 3 under these assumptions: 1420 mAh,
90 % usable, 1 mA suspended, 150 mA awake, 12 s awake per wake-up.

| Configuration | Wake-ups per day | Days per charge |
|---|---|---|
| Every 5 min around the clock | 288 | 7.7 |
| Every 30 min around the clock | 48 | 26.7 |
| Every 30 min, quiet 23:00–05:00 (default) | 36 | 30.5 |
| Default plus a Mon–Fri 06:20–08:00 window every 3 min | 58.1 | 24.2 |
| Every 60 min, quiet 23:00–05:00 | 18 | 38.8 |

The suspend current dominates at the default settings: with 2 mA instead of 1 mA the default configuration lasts
19.4 days. These figures are estimates and have not yet been measured on a device.
