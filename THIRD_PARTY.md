# Third-party software and assets

What Inkboard ships or adds to the server, with licenses. Test-only dependencies are not listed.

Inkboard's own code is licensed under the [Apache License, Version 2.0](LICENSE) (see also [NOTICE](NOTICE)). Every
component below is a separate work that keeps its own license; none of them is relicensed by Inkboard. All bundled
components are under permissive licenses that allow distribution together with Apache-2.0 code (MIT, BSD, Apache-2.0,
Unicode License v3, and the SIL Open Font License 1.1 for the font, which is shipped unmodified with its license text
and not sold on its own). The GPL-licensed parts of the Docker image (the Temurin JRE under GPL-2.0 with Classpath
Exception, busybox in the Alpine base) are separate programs aggregated in the image, not linked into Inkboard.

## Bundled assets

| Asset | Where | License |
|---|---|---|
| Atkinson Hyperlegible Regular and Bold (font), © 2020 Braille Institute of America, Inc. | `inkboard-spi/src/main/resources/dev/inkboard/spi/fonts/` | SIL Open Font License 1.1; full text next to the fonts in `OFL.txt` (shipped inside `inkboard-spi.jar`) |
| TeX hyphenation patterns, German reformed spelling (`hyph-de-1996.tex`, version 2024-02-28), © 2013-2024 Stephan Hennig, Werner Lemberg, Günter Milde, Sander van Geloven, Georg Pfeiffer, Gisbert W. Selke, Tobias Wendorf, Keno Wehr (Deutschsprachige Trennmustermannschaft) | `inkboard-spi/src/main/resources/dev/inkboard/spi/hyphenation/` | MIT; the licence text is in the file's header (shipped unchanged inside `inkboard-spi.jar`). From the hyph-utf8 package (TeX Live 2025) |
| TeX hyphenation patterns, British English (`hyph-en-gb.tex`), © 1992, 1996, 2005, 2016 Dominik Wujastyk, Graham Toal | same directory | MIT; licence text in the file's header (shipped unchanged). From the hyph-utf8 package (TeX Live 2025) |
| Windows time zone name → IANA zone table (`windows-zones.txt`), derived from Unicode CLDR `common/supplemental/windowsZones.xml` (the "001" default-territory entries), © Unicode, Inc. | `inkboard-module-calendar/src/main/resources/dev/inkboard/calendar/ical/` | Unicode License v3 (https://www.unicode.org/license.txt); reformatted as `name=zone` lines (shipped inside `inkboard-module-calendar.jar`) |
| Photo "Tabby cat with blue eyes" (`tabby-cat.jpg`, downscaled to 999 × 1200 and recompressed, metadata removed), by AdinaVoicu (Pixabay), from Wikimedia Commons: https://commons.wikimedia.org/wiki/File:Tabby_cat_with_blue_eyes-3336579.jpg | `inkboard-module-photo/src/main/resources/dev/inkboard/photo/demo/` (demo photo of the screenshot gallery, shipped inside `inkboard-module-photo.jar`); `inkboard-app/src/main/webapp/ui/mock/` (demo mode of the web app, dev only, not in the WAR) | CC0 1.0 Universal (public domain dedication) |

The font is used for every rendered Kindle image; it covers German umlauts, `ß`, `€` and `°`. The hyphenation
patterns are read by Inkboard's own Liang implementation (`dev.inkboard.spi.render.Hyphenator`) to hyphenate long
words in narrow widgets; the American English patterns (`hyph-en-us.tex`, custom licence) are deliberately not used.
The CLDR table maps Windows time zone names (Outlook/Exchange `TZID`s in calendar feeds) to IANA zones. The cat photo is
used only as demo data (gallery, tests, README screenshots); CC0 requires no attribution, the source is listed here
anyway.

## Libraries in the WAR (`WEB-INF/lib`)

| Library | Version | License |
|---|---|---|
| Flyway Core (`org.flywaydb:flyway-core`) and its PostgreSQL support (`flyway-database-postgresql`) | 13.13.0 | Apache License 2.0 |
| TwelveMonkeys ImageIO (`imageio-core`, `imageio-jpeg`, `imageio-metadata`, `common-lang`, `common-io`, `common-image`) | 3.15.3 | BSD 3-Clause |
| iCal4j (`org.mnode.ical4j:ical4j`, calendar and waste modules) | 4.5.0 | BSD 3-Clause |
| Apache Commons Codec (`commons-codec:commons-codec`, via ical4j) | 1.23.0 | Apache License 2.0 |
| Apache Commons Lang (`org.apache.commons:commons-lang3`, via ical4j) | 3.21.0 | Apache License 2.0 |
| ThreeTen-Extra (`org.threeten:threeten-extra`, via ical4j) | 1.8.0 | BSD 3-Clause |
| QR Code generator library (`io.nayuki:qrcodegen`, Wi-Fi module), © Project Nayuki | 1.8.0 | MIT |

## Libraries added to the TomEE `lib/` directory (`<libs>` in `inkboard-app/pom.xml`)

| Library | Version | License |
|---|---|---|
| PostgreSQL JDBC Driver (`org.postgresql:postgresql`) | 42.7.15 | BSD 2-Clause |
| Apache Log4j 2 (`log4j-api`, `log4j-core`, `log4j-jul`, `log4j-slf4j2-impl`) | 2.26.1 | Apache License 2.0 |

`slf4j-jdk14` is removed from the distribution's `lib/` so that Log4j2 is the only SLF4J provider.
`lib/inkboard-resolver.jar` (JEP 418 resolver guard) and `lib/inkboard-tomcat.jar` (start
guard) are Inkboard's own code, built by `inkboard-app`; they contain no third-party classes.

## Kindle package (`kindle/`, served by the kindle-dash endpoints)

| Component | License |
|---|---|
| `dash.sh` from kindle-dash v1.0.0-beta.4 (© 2021 Pascal Widdershoven), with PW3 fixes | MIT, full text in `kindle/LICENSE.kindle-dash`, shipped inside every package as `LICENSE.kindle-dash` |
| `fetch-dashboard.sh.tmpl`, `env.sh.tmpl`, `next-wakeup` wrapper, `install.sh`, `uninstall.sh` | Inkboard's own |

kindle-dash itself (and its `next-wakeup` binary) is installed by the user from its release; the jailbreak, KUAL
and USBNetwork are only linked.

## Docker image (`Dockerfile`)

Everything in the image, besides Inkboard's own WAR and jars:

| Component | Version | License | Source |
|---|---|---|---|
| Eclipse Temurin JRE (OpenJDK) | 25 (`eclipse-temurin:25-jre-alpine`, e.g. 25.0.5.1) | GPL-2.0 with Classpath Exception | base image |
| Alpine Linux base (musl, busybox, apk-tools, ...) | of the base image | MIT (musl), GPL-2.0 (busybox) and others, see `/lib/apk/db/installed` in the image | base image |
| fontconfig, freetype, font-dejavu (the JDK uses freetype to rasterize every font, including Inkboard's bundled one, and fontconfig to enumerate the system fonts when Java2D initializes its font system; its cache goes to `$XDG_CACHE_HOME` = `temp/cache`, see `setenv.sh`. DejaVu is never drawn: Inkboard renders only with its bundled font) | of the base image | MIT-like (fontconfig), FreeType License (freetype), Bitstream Vera / public domain (DejaVu) | base image |
| tzdata, ca-certificates, OpenSSL libraries | of the base image | public domain (tzdata), MPL-2.0 (ca-certificates), Apache-2.0 (OpenSSL 3) | base image |
| Apache TomEE MicroProfile (incl. Tomcat, OpenEJB, OpenWebBeans, OpenJPA, CXF, Johnzon, SmallRye, Geronimo specs) | 11.0.0-M2 | Apache License 2.0 (`/usr/local/tomee/LICENSE`, `NOTICE`) | `apache-tomee-11.0.0-M2-microprofile.zip`, Maven Central, SHA-256 pinned |
| Apache Log4j 2 (`log4j-api`, `log4j-core`, `log4j-jul`, `log4j-slf4j2-impl`) | 2.26.1 | Apache License 2.0 | Maven Central, SHA-256 pinned |
| PostgreSQL JDBC Driver | 42.7.15 | BSD 2-Clause | Maven Central, SHA-256 pinned |
| `HealthProbe` (healthcheck, `docker/HealthProbe.java`) | – | Inkboard's own | compiled in the build stage |

The PostgreSQL server is not in the image: `postgres:18-alpine` (PostgreSQL License) runs as the second service of
`docker-compose.yml`.

## Data used at runtime (not shipped)

| Data | Terms | Attribution on the image |
|---|---|---|
| Timetable and real-time departures of EFA-BW / MobiData BW (NVBW), transit module | Datenlizenz Deutschland – Namensnennung – Version 2.0 (`dl-de/by-2-0`, https://www.govdata.de/dl-de/by-2-0) | "Daten: NVBW / EFA-BW, dl-de/by-2-0" |
| Departures of the VVS EFA instance (optional), transit module | terms of use of the provider (VVS / NVBW) | "Daten: VVS / NVBW (EFA)" |
| DB OpenBoards departures (DB API Marketplace, optional), transit module | "Nutzungsbedingungen Web-Bahnhofstafel" of DB InfraGO AG (display only, not an open licence) | "Daten: DB InfraGO AG" / "Data: DB InfraGO AG" |
| DWD MOSMIX_L forecasts and station catalog, weather module | DWD Open Data | "Quelle: Deutscher Wetterdienst" |
| DWD weather warnings (GeoServer WFS `dwd:Warnungen_Gemeinden`), weather module | DWD Open Data / GeoWebService (free, attribution) | "Quelle: Deutscher Wetterdienst" |

## Runtime platform (not shipped by Inkboard)

Apache TomEE 11.0.0-M2 MicroProfile (Apache License 2.0) with what it contains, among others
OpenJPA, OpenWebBeans, CXF, Johnzon and SmallRye.

PostgreSQL 18 (PostgreSQL License), as the official `postgres:18-alpine` image: the second service of
`docker-compose.yml`, not part of the Inkboard image.

## Web app (vendored JavaScript and CSS)

| Component | Version | License | Where | Source |
|---|---|---|---|---|
| gridstack.js | 14.1.1 | MIT | `inkboard-app/src/main/webapp/vendor/gridstack/` | npm tarball, see below |
| Bootstrap (CSS only) | 5.3.8 | MIT | `inkboard-app/src/main/webapp/vendor/bootstrap/` | npm tarball, see below |
| Bootstrap Icons (subset as SVG sprite) | 1.13.1 | MIT | `inkboard-app/src/main/webapp/vendor/bootstrap-icons/` | npm tarball, see below |

### gridstack.js 14.1.1

- Copyright (c) 2019-2026 Alain Dumesny; v0.4.0 and older (c) 2014-2018 Pavel Reznikov, Dylan Weiss.
- License: MIT, full text in `inkboard-app/src/main/webapp/vendor/gridstack/LICENSE` (copied unchanged from the package).
- Downloaded once on 2026-12-06 from the official npm registry:
  `https://registry.npmjs.org/gridstack/-/gridstack-14.1.1.tgz`
  - tarball SHA-256: `ec2e64d15597d9b39e8f2f0cc7144647014f8f2ea787377c71aace155f9bbf7f`
  - tarball integrity (npm, SHA-512): `sha512-7oxosr/htheY2QCgONtyMt/lQAS0z/34aQpib7X/VEDTWsINIiJQ/aI7+yVAvoW1GI7BhRBlbo/gXlXhLM/LOg==` (verified)
- Vendored files (unchanged copies from `package/dist/` and `package/`):

| File | SHA-256 |
|---|---|
| `gridstack-all.js` (UMD bundle, sets `window.GridStack`) | `83667b6e2baea97c4cd01f365c5858231192eb1a0ba45ee82af6f11d096aac9f` |
| `gridstack-all.js.LICENSE.txt` | `ceeafdc9e0260abbae2b73ea2f95fa443eca2eb8af6793252958c26d376e40df` |
| `gridstack.min.css` | `74efc82159c5e8d28cb2cebd9f912be9d728bb07fa83896a6b62f4a843207126` |
| `LICENSE` | `699f41ea8adc362300e41bf712a6f10455dab5d0ed365af8f9fa57a3a1a151f6` |

Update procedure: download the new tarball, verify the npm integrity value, copy the same four files, update this table.

### Bootstrap 5.3.8 and Bootstrap Icons 1.13.1

- Copyright (c) 2011-2025 The Bootstrap Authors (Bootstrap); (c) 2019-2024 The Bootstrap Authors (Bootstrap Icons).
- License: MIT, full texts in `vendor/bootstrap/LICENSE` and `vendor/bootstrap-icons/LICENSE` (copied unchanged).
- Downloaded on 2026-12-19 from the npm registry: `https://registry.npmjs.org/bootstrap/-/bootstrap-5.3.8.tgz` and
  `https://registry.npmjs.org/bootstrap-icons/-/bootstrap-icons-1.13.1.tgz`.
- `bootstrap.min.css` is the file from `package/dist/css/`, with only the trailing
  `sourceMappingURL` comment removed (the maps are not vendored). `sprite.svg` is generated from 228 files of
  `package/icons/` by `scripts/build-icon-sprite.mjs` (each `<svg>` becomes a `<symbol id="name">`, paths
  unchanged; the list of icons is in the script); the symbol ids name the icons. Tarball SHA-256: bootstrap `06bdf78289c3c12ea99d40df84eedf6278c724c73eebf38f11f3a65b44ec8c94`, bootstrap-icons `5ec2a52a7de279ac2f26d193dd5748343ec00ba613413bd5ab9202b36d06a8e2` (npm integrity `sha512-ijombt4v6bv5CLeXvRWKy7CuM3TRTuPEuGaGKvTV5cz65rQSY8RQ2JcHt6b90cBBAC7s8fsf2EkQDldzCoXUjw==`).

| File | SHA-256 |
|---|---|
| `bootstrap/css/bootstrap.min.css` | `06395d93f5adbc0593ed84544eb043fa32ab8619c6b7195e803e119f5b9f3672` |
| `bootstrap-icons/sprite.svg` | `d8069adebeb7220c32c775642cb699e2d5852c363950250077885b1988e1be24` |
