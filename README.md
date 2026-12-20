# Inkboard

Inkboard is a self-hosted server that renders grayscale dashboard images for jailbroken e-ink Kindles and provides a
web application to configure them.

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
![Java 25](https://img.shields.io/badge/Java-25-orange.svg)
![Apache TomEE 11](https://img.shields.io/badge/Apache_TomEE-11.0.0--M2-yellow.svg)
![PostgreSQL 18](https://img.shields.io/badge/PostgreSQL-18-336791.svg)

<p align="center">
  <img src="assets/screenshots/page-morning-portrait-en.png" width="230" alt="Morning page: clock, weather, train and bus departures, hourly forecast and today's appointments">
  <img src="assets/screenshots/page-family-portrait-en.png" width="230" alt="Family page: messages, agenda, TODO lists per person and the week">
  <img src="assets/screenshots/page-evening-portrait-en.png" width="230" alt="Evening page: meal plan of the week, open TODOs and tomorrow's appointments">
  &nbsp;
  <img src="assets/screenshots/pixel-6a-start-en.png" width="155" alt="Web app on a phone: start page with device status, today's meals and to-dos, bottom tab bar">
</p>
<p align="center"><sub>Kindle Paperwhite 3 images (1072 × 1448, 16 gray levels) and the start page of the web app on a phone, rendered from synthetic demo data.</sub></p>

## Overview

The Kindle wakes up, fetches one PNG over plain HTTP, displays it and suspends again. It runs no browser, no
JavaScript and no TLS client, so devices with an outdated TLS stack remain usable. All data (calendars, weather,
departures, photos) is fetched and cached on the server. Rendering never waits for the network; data older than its
expected refresh interval is marked in the image. Configuration happens in a responsive web application (German and
English) whose layout editor previews pages with the same renderer that produces the Kindle image. On phones it uses
a bottom tab bar, on desktops a sidebar (see [Web application](#web-application)). The server runs as one Docker
container next to a PostgreSQL container and uses no cloud services.

## Features

### Widgets and data sources

| Area | Function |
|---|---|
| Calendar | CalDAV (Basic auth, e.g. SOGo/mailcow app passwords) and ICS subscriptions; recurrences, exceptions, time zones, all-day events; agenda, today and week widgets with a marker for the person the calendar belongs to |
| Weather | DWD Open Data MOSMIX_L forecasts for the nearest station (or a manually chosen one): current conditions, hourly strip, multi-day forecast. DWD severe weather warnings for the device's municipality |
| Sun and moon | Sunrise, sunset, day length and its change, twilight, moon phase, next full and new moon, moonrise and moonset; computed locally |
| Meal plan | Configurable slots per day, week view for phones, autocomplete, copy of the previous week |
| Public transit | Departures from EFA (EFA-BW/NVBW, VVS, MobiData BW) or DB OpenBoards; commutes per person with time windows, walking time and "leave in X min" |
| TODOs | Lists per person and for the household, due dates, priorities, overdue highlighting |
| Messages | Rich text (bold, italic, underline, sizes, alignment, lists) written in a WYSIWYG editor, with schedules such as date ranges or 06:00–09:00 |
| Waste collection | Pickup dates from a municipal ICS calendar, waste types assigned by keyword rules, a banner on the evening before a pickup |
| Wi-Fi for guests | A Wi-Fi QR code in the standard `WIFI:` format; the password is stored encrypted |
| Photo of the day | JPEG upload from the web app; the server tone-maps, sharpens and dithers (Floyd–Steinberg or Atkinson) to the target's gray levels, cropped at a focal point or fitted with white bars. Stored without metadata |
| Device status | Battery level and history, charging state, Wi-Fi signal, firmware, last contact; status *never seen*, *online*, *late*, *offline*, *battery low*, *script outdated*; a "last updated" footer on every image |

### Pages, layouts and scheduling

- Multiple devices (targets), each with its own resolution, rotation, language, time zone and location.
- A layout editor based on gridstack.js: widgets are placed on a 12-column grid, configured through forms generated
  from each widget's configuration schema, and previewed as server-rendered PNGs.
- A playlist per device: page order, time windows and weekdays (e.g. the meal plan only 16:00–20:00), date ranges,
  exclusive pages for special days, and a refresh interval per window. It is edited on the device page and in the
  layout editor's schedule tab.
- Persons (household members) with grayscale markers that remain distinguishable in 16 gray levels. Widgets filter by
  person and mark the owner of each item.

### Web application

The web application is served at `http://<server>:8080/` and adapts to the screen width. Its labels are German by
default and English on request; this README gives the German label first and the English one in parentheses.

| Width | Navigation |
|---|---|
| Phones (below 768 px) | Bottom tab bar: *Start* (Home), *Essen* (Meals), *Aufgaben* (To-dos), *Geräte* (Devices), *Mehr* (More). *Mehr* lists all areas in the groups of the sidebar |
| Tablets (768–1023 px) | Icon rail with the same entries as the sidebar |
| Desktops (1024 px and wider) | Sidebar with *Start*; *Inhalte* (Content): meal plan, to-dos, photos, messages, calendars; *Anzeige* (Display): devices, layout editor; *Haushalt* (Household): persons, waste collection, departures, weather, guest Wi-Fi; *Einstellungen* (Settings). It can be collapsed to the rail |

- *Start* shows the devices that need attention (amber card), today's meals and to-dos, the next waste pickup and
  quick actions. Until a Kindle has fetched its first image, it also lists the four setup steps.
- A device page (*Geräte* → device) combines status (battery history of 7 days, charging state, signal, firmware,
  last contact), pages and schedule, a preview, display, location and refresh settings, the Kindle setup, and a
  danger zone (new access token, deletion).
- *Mehr* → *Einstellungen* → *Datenquellen & Status* (Data sources & status) shows the last successful fetch and the
  last error of every data source. *Konto* (Account, the person icon at the top right) sets the language, light or
  dark mode, and the password.
- Short edits open in a bottom sheet on phones and in a dialog on wider screens, with *Abbrechen* (Cancel) next to
  *Speichern* (Save). Longer forms are pages with a save bar.
- The interface uses the system font at a 17 px base size and has a light and a dark mode. It targets WCAG 2.2 AA:
  contrast, visible focus, labelled controls, 44 px touch targets, keyboard operation and reduced motion.
- It is tested at the Pixel 6a (Chrome), iPhone 17 Pro Max (Safari and home-screen web clip, safe areas) and desktop
  viewports.
- The layout editor is a separate page (`/editor/`) with the same header, colours and dark mode.

### Rendering and security

- 8-bit grayscale PNGs quantized to the target's gray levels (16 for the Paperwhite 3), rotated as configured, with
  the bundled Atkinson Hyperlegible font. Text in the images is German or English, set per device.
- The web application works over plain HTTP on the LAN; no API that requires a secure context is used on a required
  path. HTTPS through a reverse proxy is optional.
- One admin account with a forced password change on first login, PBKDF2 password hashing, login rate limiting, an
  HttpOnly and SameSite=Strict session cookie (`Secure` only when the request arrives over HTTPS), a CSRF header on
  mutating requests, a regenerable access token per device, AES-GCM encryption of stored secrets and an SSRF guard on
  every outbound URL.

## Screenshots

The Kindle images are produced by the production renderer from a synthetic demo data set. The cat photo is a public
domain image (CC0, see [THIRD_PARTY.md](THIRD_PARTY.md)); the other photos are drawn. The web application screenshots
show its demo mode (`?mock=1`, synthetic data, fixed clock) at the Pixel 6a and desktop viewports.

<table>
  <tr>
    <td align="center" width="25%"><img src="assets/screenshots/page-week-landscape-en.png" width="240" alt="Week page in landscape"><br><sub>Week page in landscape orientation</sub></td>
    <td align="center" width="25%"><img src="assets/screenshots/alone-transit-departures-large.png" width="180" alt="Departures widget"><br><sub>Departures with delays, cancellations and platforms</sub></td>
    <td align="center" width="25%"><img src="assets/screenshots/alone-photo-daily-large.png" width="180" alt="Photo of the day"><br><sub>Photo of the day, dithered on the server</sub></td>
    <td align="center" width="25%"><img src="assets/screenshots/edge-sunmoon-en.png" width="180" alt="Sun and moon"><br><sub>Sun and moon</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="assets/screenshots/edge-waste-morning-banner-en.png" width="180" alt="Waste collection with banner"><br><sub>Waste collection with banner</sub></td>
    <td align="center"><img src="assets/screenshots/edge-wifi-guests-en.png" width="180" alt="Wi-Fi QR code for guests"><br><sub>Wi-Fi QR code for guests</sub></td>
    <td align="center"><img src="assets/screenshots/pixel-6a-meals-en.png" width="150" alt="Meal plan week view on a phone"><br><sub>Meal plan, week view (Pixel 6a)</sub></td>
    <td align="center"><img src="assets/screenshots/pixel-6a-todos-dark-en.png" width="150" alt="To-do lists per person on a phone in dark mode"><br><sub>To-dos per person, dark mode (Pixel 6a)</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="assets/screenshots/pixel-6a-device-en.png" width="150" alt="Device page with status and battery history on a phone"><br><sub>Device status with battery history (Pixel 6a)</sub></td>
    <td align="center"><img src="assets/screenshots/pixel-6a-more-en.png" width="150" alt="The More tab listing all areas in groups"><br><sub><i>Mehr</i> (More) with all areas (Pixel 6a)</sub></td>
    <td align="center" colspan="2"><img src="assets/screenshots/pixel-6a-photos-en.png" width="150" alt="Photo library on a phone: albums as filters and a grid of photos"><br><sub>Photo library with album filters (Pixel 6a)</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="4"><img src="assets/screenshots/desktop-start-en.png" width="400" alt="Start page on a desktop with the sidebar"><br><sub>Start page with the sidebar (desktop)</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="4"><img src="assets/screenshots/desktop-editor-en.png" width="560" alt="Layout editor with grid, widget palette and preview"><br><sub>Layout editor with widget palette and preview (desktop; in demo mode the preview is a simplified drawing, with a server it is the rendered Kindle image)</sub></td>
  </tr>
</table>

`scripts/gallery.sh` renders every widget in several sizes, both orientations and both languages into
`target/gallery/final/` (see [Development](#development)).

## Quick start

Requirements: a host with Docker, JDK 25 and Maven 3.9 to build the image, and a jailbroken Kindle with
[kindle-dash](https://github.com/pascalw/kindle-dash).

1. Build the image: `scripts/build-image.sh` produces `inkboard:latest` (other tags and multi-arch builds:
   [Docker image](#docker-image)).
2. Start the stack defined in [`docker-compose.yml`](docker-compose.yml) (Inkboard and `postgres:18-alpine`). The
   database password is a Docker secret that must be readable by UID 568:
   ```sh
   mkdir -p secrets && openssl rand -base64 32 | tr -d '\n' > secrets/db_password.txt
   sudo chown 568:568 secrets/db_password.txt && sudo chmod 400 secrets/db_password.txt
   echo 'INKBOARD_ADMIN_BOOTSTRAP_PASSWORD=choose-a-first-password' > .env   # optional; otherwise generated
   docker compose up -d && docker compose ps                                # "healthy" after about 15 s
   docker compose logs inkboard | grep -i bootstrap                         # the generated password, if any
   ```
3. Open `http://<server>:8080`, log in with the bootstrap password and set a new one. The start page then lists the
   first setup steps.
4. Add persons (*Mehr* → *Personen*; More → People) and a device (*Geräte* → *+* *Neues Gerät*; Devices → New
   device; default 1072×1448). On the device page, set the time zone and the location for the weather, then design
   its pages in the layout editor (*Layout bearbeiten*, Edit layout). Add the data sources under *Mehr*
   (*Kalender*, *Abfahrten*, *Müllabfuhr*, *Wetter*; Calendars, Departures, Waste collection, Weather).
5. Install the Kindle client (see [Kindle setup](#kindle-setup)).

The Kindle requests one URL, contained in the generated package:
`http://<server>:8080/api/targets/<target id>/image.png?token=<token>&battery=…`.

## Configuration

All functional configuration is stored in the database and edited in the web application. The server reads only
bootstrap values from the environment (MicroProfile Config):

| Variable | Default | Meaning |
|---|---|---|
| `INKBOARD_DATA_DIR` | `/data` | Data directory: `secret.key` (encryption key of stored secrets), weather cache |
| `INKBOARD_DB_URL` | `jdbc:postgresql://localhost:5432/inkboard` | PostgreSQL JDBC URL |
| `INKBOARD_DB_USER` | `inkboard` | Database user; owns the database, since Flyway creates the tables |
| `INKBOARD_DB_PASSWORD` / `INKBOARD_DB_PASSWORD_FILE` | – | Password, or a file containing it (Docker secret); not both |
| `INKBOARD_ADMIN_BOOTSTRAP_PASSWORD` | generated, logged once at WARN | First admin password; must be changed at the first login |
| `INKBOARD_DB_STARTUP_TIMEOUT` | `120` | Seconds to wait for an unreachable database at startup before exiting with status 1 |
| `INKBOARD_TRUSTED_PROXIES` | – | Comma-separated IP addresses of reverse proxies whose `X-Forwarded-Proto` and `X-Forwarded-For` are trusted |
| `INKBOARD_WEATHER_WARNINGS_WFS_URL` | DWD GeoServer | Alternative WFS endpoint for weather warnings (tests, or if DWD moves the service) |
| `TZ` | `Europe/Berlin` in the compose file | Time zone of the logs; images use each target's own time zone |

Compose variables (in `.env`): `INKBOARD_IMAGE` (default `inkboard:latest`), `INKBOARD_HTTP_PORT` (default `8080`;
`127.0.0.1:8080` publishes on loopback only), `INKBOARD_ADMIN_BOOTSTRAP_PASSWORD`.

Inkboard adds deadlines to the configured JDBC URL; parameters already present in the URL take precedence. The
request pool (web app and Kindle endpoint, at most 8 connections) uses `lock_timeout=5s`, `statement_timeout=8s` and
driver timeouts of 5 s (connect, login) and 10 s (socket). A frozen database therefore ends in HTTP 503 after about
10 s, or about 20 s when requests queue for a connection; both are below the 25 s timeout of the Kindle script. The
maintenance pool (Flyway, backup download) uses `lock_timeout=60s`, no statement timeout and a 900 s socket timeout.

If the database is unreachable at startup, Inkboard retries with backoff and answers 503 on `/health/ready` and the
API. After `INKBOARD_DB_STARTUP_TIMEOUT` it exits with status 1, and the container restart policy starts it again.
Other startup failures (unreadable password file, unusable data directory, failed migration) also end the JVM with
status 1.

### Docker image

```sh
scripts/build-image.sh                        # mvn package (no tests) + docker buildx build --load -t inkboard:latest .
scripts/build-image.sh -t inkboard:1.0.0      # another tag
scripts/build-image.sh --platform linux/amd64,linux/arm64 -t registry.example/inkboard:1.0.0 --push
                                              # multi-arch; requires a docker-container builder (docker buildx create --use)
scripts/docker-check.sh inkboard:latest       # compose stack, smoke test, stop/restart checks; removes everything afterwards
```

The [`Dockerfile`](Dockerfile) installs the official Apache TomEE 11.0.0-M2 MicroProfile distribution (SHA-256
pinned) on `eclipse-temurin:25-jre-alpine`, replaces TomEE's `slf4j-jdk14` by Log4j2, adds the PostgreSQL driver,
and unpacks the WAR as `webapps/ROOT`. The image is about 320 MB.

- The process runs as UID/GID 568 (the TrueNAS "apps" user), never as root. The root file system can be read-only;
  only `/data` and the tmpfs mounts of the compose file are writable.
- Port 8080, plain HTTP. No shutdown port, no auto-deployment.
- The healthcheck succeeds only on HTTP 200 from `/health/ready` (database reachable, migrations applied).
- The JVM runs as PID 1, so `docker stop` (SIGTERM) shuts Inkboard down in about one second.
- The JVM heap is half of the container memory limit (`mem_limit: 1g` in the compose file; at least 768 MB).

Without Docker Swarm, compose bind-mounts a file secret with the owner and mode of the host file; the `uid`, `gid`
and `mode` options are ignored. The password file therefore needs owner `568:568` and mode `400`. The `postgres`
service reads it as root before switching users. If Inkboard cannot read the file, it logs the path, its own UID and
the file's owner and mode, and exits.

### TrueNAS SCALE

1. Create datasets, e.g. `apps/inkboard/data`, `apps/inkboard/postgres` and `apps/inkboard/secrets`. Run
   `chown 568:568` on the data dataset and create the password file in `secrets` as above.
2. Push the image to a registry the NAS can pull from (`scripts/build-image.sh --platform linux/amd64 -t
   <registry>/inkboard:<version> --push`), or transfer it with `docker save inkboard:latest | ssh <nas> docker load`.
3. Apps → Discover Apps → Custom App → Install via YAML: paste `docker-compose.yml`, set `image:`, replace the named
   volumes by host paths (`/mnt/<pool>/apps/inkboard/data:/data`, `/mnt/<pool>/apps/inkboard/postgres:/var/lib/postgresql`),
   and set the secret `file:` to the absolute path of the password file.

## Kindle setup

The Kindle client is a configuration of kindle-dash generated per target. Summary:

1. Jailbreak the Kindle and install kindle-dash (links in [kindle/README.md](kindle/README.md)).
2. In Inkboard: *Geräte* → the device → section *Kindle einrichten* (Set up the Kindle) → enter the server URL as the
   Kindle reaches it (an IP address, e.g. `http://<server-ip>:8080`) → *Paket (ZIP)* (Package (ZIP)).
3. Copy `inkboard-kindle/` to the Kindle, run `sh /mnt/us/inkboard-kindle/install.sh /mnt/us/dashboard`, test with
   `/mnt/us/dashboard/local/fetch-dashboard.sh /tmp/test.png && eips -g /tmp/test.png`, then start kindle-dash.
4. The device page (*Geräte* → the device, section *Zustand*, Status) shows the device as *online* with battery,
   signal and firmware. The start page lists devices that need attention.

The full procedure, the telemetry sources, the refresh scheduling and the device tests are described in
[kindle/README.md](kindle/README.md#installation-on-the-kindle).

### Refresh and battery life

Each target has a refresh interval (default 30 min, range 5 min to 24 h) and optional quiet hours (default
23:00–05:00 for new targets). Transit windows add wake-ups every 1–30 min (default 3) only inside the window and its
lead time. The image response carries the refresh hint in `X-Inkboard-Refresh`; the generated scripts keep each wake
short (3 s abort window, 2 fetch attempts). Weather warnings and waste dates never add wake-ups.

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

## Module configuration notes

- **Transit.** A data source (EFA-BW `https://www.efa-bw.de/nvbw` exists by default and needs no key; further EFA
  instances such as VVS `https://www3.vvs.de/mngvvs`, MobiData BW with an API key, or DB OpenBoards with client id and
  API key) and one or more commutes: stop (e.g. `Lauffen (Neckar), Bahnhof`, `de:08125:1438`), optional filters for
  direction, lines (e.g. `MEX12`, `MEX18`), platforms or stop points (e.g. `Hp2` for bus `664`), walking time, time
  windows with weekdays, lead time and refresh interval inside the windows. Departures are fetched only for displayed
  commutes inside their windows, cached for 60 s and rate-limited per source.
- **Weather warnings.** Source: the DWD GeoServer WFS (`https://maps.dwd.de/geoserver/dwd/ows`, layer
  `dwd:Warnungen_Gemeinden`), queried every 10–60 min for each location that a displayed widget needs. The four
  warning levels are distinguished by frame style and inversion instead of color.
- **Waste collection.** Add the municipal ICS subscription (`https://` or `webcal://`, optional Basic auth). Event
  titles are mapped to waste types by editable keyword rules; one-off pickups can be entered manually. The banner
  appears from 15:00 (configurable) on the evening before until 09:00 on the pickup day.
- **Wi-Fi.** The SSID must match the router exactly. Choose WPA/WPA2/WPA3 for mixed-mode routers and *WPA3 only
  (SAE)* only for WPA3-only networks. Anyone who can see the display can join the network; use a guest network.
- **Photos.** JPEG only (detected from the content), up to 25 MB and 50 megapixels by default. The server stores a
  normalized copy (sRGB, long edge at most 2400 px) and a thumbnail without metadata in the database, so the backup
  contains them. On iPhone, Safari converts HEIC to JPEG when a photo is picked in the upload dialog.
- **Special days.** A playlist entry with a date range, the option *exclusive* and an all-day window shows only that
  page (and other exclusive pages) on those dates, with its own refresh interval; afterwards the normal playlist
  applies. *Was zeigt der Kindle wann?* (What does the Kindle show when?) in the layout editor's *Zeitplan* (Schedule)
  tab evaluates the rules for any point in time. Date ranges and time windows can also be edited on the device page
  under *Seiten und Zeitplan* (Pages and schedule).

## Updating

1. Download a backup and keep `secret.key` (see [Backup and restore](#backup-and-restore)).
2. Build or pull the new image and run `docker compose up -d` (TrueNAS: change the image tag of the Custom App).
3. Flyway migrates the database at startup; `/health/ready` reports healthy afterwards. Downgrading requires a
   backup taken with the older version.

The web application's files are served with `Cache-Control: no-cache` and a content-hash ETag, so browsers load the
new version on the next request. In addition, every JavaScript module is loaded under a URL that contains a hash of
its content (an import map in the HTML pages), because Safari can keep a module in memory despite `no-cache`. A page
that was opened before the update and loads a section afterwards says that a new version is available and offers a
reload button. Browsers that cached the web application before 2026-12-19 need one hard reload.
The interface with tab bar and sidebar keeps the address `http://<server>:8080/`, so bookmarks and home-screen web
clips need no change. The former `/ui/` address and links to former sections (e.g. `#/targets`, `#/status`) are
redirected to their new places.

The Kindle needs no change unless its device page reports *Skript veraltet* (script outdated); in that case download
the package again and re-run `install.sh`.

### PostgreSQL major upgrade

PostgreSQL cannot open the data directory of an older major version. Dump, start the new major on a new volume and
restore:

```sh
docker compose exec -T postgres pg_dump -U inkboard -d inkboard -Fc > inkboard-pg18.pgdump
docker compose down                                  # keeps the volumes
# docker-compose.yml: image postgres:19-alpine and a new volume for /var/lib/postgresql (e.g. pgdata19)
docker compose up -d postgres
docker compose exec -T postgres pg_restore -U inkboard -d inkboard --no-owner < inkboard-pg18.pgdump
docker compose up -d
```

Minor updates (e.g. 18.1 to 18.2) require only a new image.

## Backup and restore

An installation consists of two parts, and both must be backed up:

1. The database.
2. **`secret.key` in the data directory.** Stored secrets (CalDAV passwords, API keys, device tokens) are encrypted
   with it. Without the key, Inkboard starts with a new one, every Kindle is refused with 401 until its token is
   regenerated, and calendar subscriptions and transit API keys must be entered again.

*Mehr* → *Einstellungen* → *Sicherung* → *Sicherung herunterladen* (More → Settings → Backup → Download backup;
`GET /api/admin/backup`) produces `inkboard-backup-<time>.sql.gz`, a consistent data-only dump in `psql` format. It
contains no schema; the restore target must have been created by the same Inkboard version, which the script checks
before changing anything. The script runs in one transaction.

```sh
docker compose stop inkboard
# for a new, empty database only: let the same Inkboard version create the tables once
#   docker compose up -d inkboard && (wait for /health/ready) && docker compose stop inkboard
gunzip -c inkboard-backup-20261206-120000Z.sql.gz \
  | docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U inkboard -d inkboard
# restore secret.key into the data volume (owner 568, mode 600); the volume is "<project>_data", see docker volume ls
docker run --rm -v inkboard_data:/data -v "$PWD":/in:ro alpine \
  sh -c 'cp /in/secret.key /data/secret.key && chown 568:568 /data/secret.key && chmod 600 /data/secret.key'
docker compose start inkboard
```

With a host path instead of a named volume, copy `secret.key` as root and apply the same owner and mode. The
`postgres` commands use the container's Unix socket, which the compose file sets to `trust`; a volume initialized
before that setting needs `-e PGPASSWORD="$(cat secrets/db_password.txt)"` after `exec -T`.

Volume backups are an alternative: back up `data` (`/data`) and `pgdata` (`/var/lib/postgresql`). A file-level copy
of `pgdata` is consistent only while PostgreSQL is stopped or as an atomic snapshot (e.g. ZFS); otherwise use the
download above or `pg_dump -Fc` and `pg_restore --clean --if-exists`.

## HTTPS

Inkboard serves plain HTTP because the Kindle cannot use current TLS versions; Kindles always fetch
`http://<server>:8080/...` directly. Do not expose port 8080 to the internet. For the web application, a reverse
proxy (Caddy, Traefik, nginx) can terminate HTTPS:

- Set `INKBOARD_TRUSTED_PROXIES=<proxy IP>`. Inkboard then trusts `X-Forwarded-Proto` and `X-Forwarded-For` from that
  address, marks the session cookie `Secure` and applies login rate limiting to the real client address.
- The proxy must send `X-Forwarded-Proto: https` and `X-Forwarded-For` (Caddy and Traefik do by default). Example
  (Caddy): `inkboard.example.lan { reverse_proxy <server>:8080 }`.
- In a secure context the web application also registers a service worker (offline shell, installable app). Over
  plain HTTP it works without one; "Add to Home Screen" works on iOS and Android in both cases.

## Architecture

```mermaid
flowchart LR
    K["Kindle<br/>(kindle-dash)"] -- "GET image.png?token=…&battery=…<br/>plain HTTP" --> S
    P["Phone / desktop<br/>web app"] -- "configuration, meal plan, TODOs, photos" --> S
    subgraph S["Inkboard server (Docker)"]
      R["Java2D renderer<br/>gray levels, rotation, footer"]
      M["Modules<br/>calendar · weather · transit · …"]
      C[("PostgreSQL<br/>configuration + caches")]
      M --> C --> R
    end
    M -- "background fetches,<br/>cached" --> D["CalDAV / ICS · DWD Open Data ·<br/>EFA-BW / DB OpenBoards · waste ICS"]
```

- **Runtime.** Java 25 on Apache TomEE 11.0.0-M2 (MicroProfile flavor): Jakarta REST, CDI, JSON-B, MicroProfile
  Config and Health (`/health/live`, `/health/ready`). Logging through Log4j2. No Spring.
- **Data.** PostgreSQL 18 through TomEE's JTA DataSource; JPA (OpenJPA) where it fits and a small JDBC helper for
  bulk or PostgreSQL-specific SQL. Flyway owns the schema, with one migration location per module.
- **Rendering.** Java2D and TwelveMonkeys ImageIO. Each widget draws into its grid cell; the pipeline adds the
  footer, quantizes to the target's gray levels and rotates. The layout editor's preview uses the same renderer.
- **Web application.** Vanilla JavaScript (ES modules) without a build step. Bootstrap 5.3 CSS, a Bootstrap Icons
  sprite and gridstack.js are vendored; strings are in German and English message files.

The Maven modules:

| Module | Content |
|---|---|
| `inkboard-spi` | Module and widget SPI, render context, i18n and network helpers |
| `inkboard-core` | Authentication, settings, persons, targets, pages and layouts, playlist, render pipeline, Kindle endpoint, core widgets (clock, battery, text) |
| `inkboard-module-calendar`, `-weather`, `-mealplan`, `-transit`, `-todo`, `-messages`, `-photo`, `-waste`, `-wifi` | One module per feature |
| `inkboard-testsupport` | PostgreSQL test infrastructure |
| `inkboard-app` | WAR: wiring, `resources.xml`, web application, TomEE configuration, end-to-end tests. Also builds `inkboard-resolver.jar` (DNS guard against metadata and link-local addresses) and `inkboard-tomcat.jar` (startup guard) for TomEE's `lib/` |

A feature module consists of an `InkboardModule` bean, Flyway migrations and `WidgetType` beans, discovered through
CDI; the core needs no changes:

```java
@ApplicationScoped
public class MyModule implements InkboardModule {
    public String id() { return "mymodule"; }
    public String migrationLocation() { return "db/migration/mymodule"; }  // Flyway SQL migrations
}

@ApplicationScoped
public class MyWidget implements WidgetType {           // id prefixed with the module id
    public String id() { return "mymodule.hello"; }
    // name(), configSchema() (drives the editor form), minSize(), defaultSize(), and:
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) { … }
}
```

At deployment, `dev.inkboard.core.module.InkboardExtension` collects all modules and widget types and refuses to
start on duplicate ids, widget types without a module, or a missing migration location. Widgets must render
deterministically for a given clock and data, report the age of their data through the `RenderContext`, and never
wait for the network. Modules may add JAX-RS resources and a JPA persistence unit. `inkboard-module-wifi` is a small,
complete example; a new module is added to the parent `pom.xml` and as a dependency of `inkboard-app`.

## Development

Requirements: JDK 25, Maven 3.9 and a running Docker engine. The component and end-to-end tests start one
PostgreSQL container (`postgres:18-alpine`, Testcontainers) per test JVM and give each test class its own database.

```sh
mvn -q verify                       # unit, component (ApplicationComposer) and end-to-end (tomee-embedded) tests
scripts/test-frontend.sh            # web application unit tests (Node)
scripts/run-local.sh -DskipTests    # http://localhost:8080 with its own PostgreSQL container
scripts/smoke.sh                    # smoke test against the running server (second terminal)
scripts/gallery.sh [--pwa]          # screenshot gallery in target/gallery/final/
```

- An existing PostgreSQL server can replace Testcontainers:
  `-Dinkboard.test.postgres.url=jdbc:postgresql://host:5432/postgres -Dinkboard.test.postgres.user=…
  -Dinkboard.test.postgres.password=…` (the user needs `CREATEDB`).
- `scripts/run-local.sh` starts a PostgreSQL container (data in the Docker volume `inkboard-run-local-pgdata`) and
  removes it when TomEE ends. With `INKBOARD_DB_URL` set it uses that database; `mvn -pl inkboard-app -am tomee:run`
  works the same way.
- Browser checks with headless Chrome at the Pixel 6a, iPhone 17 Pro Max and desktop viewports over plain HTTP, in
  light and dark mode: `scripts/browser-check-ui.sh` serves the web application from the source tree in demo mode
  (`?mock=1`, synthetic data, fixed clock, no server or database) and checks every section (console and CSP errors,
  missing strings, overflow, safe areas, contrast, labels, 44 px targets); screenshots go to `target/ui-shots/`. With
  `--base <url> --password <password>` it checks a running server. `scripts/browser-check-frontend.sh` and
  `scripts/browser-check-editor.sh` cover the remaining pages; each script documents its parameters in its header.
- The demo mode exists only in the source tree; the WAR excludes it. The structure of the web application and the
  rules for new sections are described in
  [`inkboard-app/src/main/webapp/ui/README.md`](inkboard-app/src/main/webapp/ui/README.md).
- `INKBOARD_OUTBOUND_ALLOW_LOOPBACK=true` (development and tests only, logged at WARN) allows outbound requests to
  stubs on 127.0.0.1, which the SSRF guard otherwise refuses.
- `scripts/gallery.sh` renders the Kindle images of the demo data set at fixed clocks through the production
  renderer and checks them (size, 8-bit gray, at most 16 gray values, rotation); the output is byte-for-byte
  reproducible. `--pwa` additionally starts a server with a temporary database and captures the web application
  (requires Docker, Node 20 or later and Chrome or Chromium).

## Data sources and attribution

Inkboard fetches public data from the server and draws the required attribution on every image that shows it.

| Data | Terms | Text on the image |
|---|---|---|
| Weather forecasts (MOSMIX_L) and warnings, [Deutscher Wetterdienst](https://opendata.dwd.de/) | DWD Open Data | "Quelle: Deutscher Wetterdienst" |
| Departures from EFA-BW / MobiData BW (NVBW) | [Datenlizenz Deutschland – Namensnennung 2.0](https://www.govdata.de/dl-de/by-2-0) (`dl-de/by-2-0`) | "Daten: NVBW / EFA-BW, dl-de/by-2-0" |
| Departures from the VVS EFA instance (optional) | Terms of use of VVS / NVBW | "Daten: VVS / NVBW (EFA)" |
| Departures from DB OpenBoards (optional, DB API Marketplace account) | "Nutzungsbedingungen Web-Bahnhofstafel" of DB InfraGO AG (display only) | "Daten: DB InfraGO AG" |
| Calendars and waste collection dates | The user's own CalDAV/ICS subscriptions | – |

Request volumes are kept low: all data is cached, and departures are fetched only inside the configured time windows.

## License

Inkboard is licensed under the [Apache License, Version 2.0](LICENSE); see also [NOTICE](NOTICE). Bundled
third-party components keep their own licenses, among them the Atkinson Hyperlegible font (SIL Open Font License
1.1), Bootstrap and Bootstrap Icons (MIT), gridstack.js (MIT) and kindle-dash's `dash.sh` (MIT).
[THIRD_PARTY.md](THIRD_PARTY.md) lists all components with versions and licenses.

Inkboard is not affiliated with Amazon. Kindle is a trademark of Amazon.com, Inc. or its affiliates. Jailbreaking a
device is done at the user's own risk.
