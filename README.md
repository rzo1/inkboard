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
JavaScript and no TLS client, so devices with an outdated TLS stack remain usable. The server fetches and caches all
data (calendars, weather, departures, photos). Rendering never waits for the network; data older than its expected
refresh interval is marked in the image. Configuration happens in a responsive web application (German and English)
whose layout editor previews pages with the same renderer that produces the Kindle image. The server runs as one
Docker container next to a PostgreSQL container and uses no cloud services.

## Features

- **Widgets:** calendar (CalDAV and ICS), weather forecasts and warnings (DWD), sun and moon, meal plan, public
  transit departures (EFA, DB OpenBoards), TODO lists, rich-text messages, waste collection, Wi-Fi QR code for guests,
  photo of the day, device status.
- **Pages:** several devices, each with its own resolution, rotation, language, time zone and location; a 12-column
  layout editor with server-rendered preview; a playlist with time windows, weekdays, date ranges and refresh
  intervals.
- **Persons:** household members with grayscale markers; widgets filter by person and mark the owner of each item.
- **Device status:** battery history, charging state, Wi-Fi signal, firmware, last contact, and a "last updated"
  footer on every image.
- **Web application:** phones, tablets and desktops, light and dark mode, plain HTTP on the LAN.
- **Security:** one admin account, PBKDF2 password hashing, CSRF protection, encrypted secrets, an access token per
  device and an SSRF guard on every outbound URL.

Details and the screenshot gallery: [guide/features.md](guide/features.md).

## Quick start

Requirements: a host with Docker, JDK 25 and Maven 3.9 to build the image, and a jailbroken Kindle with
[kindle-dash](https://github.com/pascalw/kindle-dash).

1. Build the image: `scripts/build-image.sh` produces `inkboard:latest` (other tags and multi-arch builds:
   [Docker image](guide/configuration.md#docker-image)).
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
5. Install the Kindle client ([Kindle setup](guide/kindle.md)).

The Kindle requests one URL, contained in the generated package:
`http://<server>:8080/api/targets/<target id>/image.png?token=<token>&battery=…`.

The web application gives German labels; this documentation names the German label first and the English one in
parentheses.

## Documentation

| Page | Content |
|---|---|
| [Features](guide/features.md) | Widgets, pages and scheduling, web application, rendering and security, screenshots |
| [Configuration](guide/configuration.md) | Environment variables, database timeouts, Docker image, HTTPS through a reverse proxy |
| [TrueNAS SCALE](guide/truenas.md) | Installation as a Custom App, datasets, updates |
| [Kindle setup](guide/kindle.md) | Installation of the Kindle client, refresh and battery life |
| [Kindle client reference](kindle/README.md) | kindle-dash internals, telemetry, refresh scheduling, tests |
| [Module configuration](guide/modules.md) | Notes on transit, weather warnings, waste collection, Wi-Fi, photos, special days |
| [Operations](guide/operations.md) | Updating, PostgreSQL major upgrade, backup and restore |
| [Architecture](guide/architecture.md) | Runtime, Maven modules, writing a module |
| [Development](guide/development.md) | Build, tests, local run, browser checks, screenshot gallery |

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
