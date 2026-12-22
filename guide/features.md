# Features

Part of the [Inkboard documentation](../README.md#documentation).

## Widgets and data sources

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

## Pages, layouts and scheduling

- Multiple devices (targets), each with its own resolution, rotation, language, time zone and location.
- A layout editor based on gridstack.js: widgets are placed on a 12-column grid, configured through forms generated
  from each widget's configuration schema, and previewed as server-rendered PNGs.
- A playlist per device: page order, time windows and weekdays (e.g. the meal plan only 16:00–20:00), date ranges,
  exclusive pages for special days, and a refresh interval per window. It is edited on the device page and in the
  layout editor's schedule tab.
- Persons (household members) with grayscale markers that remain distinguishable in 16 gray levels. Widgets filter by
  person and mark the owner of each item.

## Web application

The web application is served at `http://<server>:8080/` and adapts to the screen width. Its labels are German by
default and English on request; this documentation gives the German label first and the English one in parentheses.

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

## Rendering and security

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
domain image (CC0, see [THIRD_PARTY.md](../THIRD_PARTY.md)); the other photos are drawn. The web application screenshots
show its demo mode (`?mock=1`, synthetic data, fixed clock) at the Pixel 6a and desktop viewports.

<table>
  <tr>
    <td align="center" width="25%"><img src="../assets/screenshots/page-morning-portrait-en.png" width="180" alt="Morning page"><br><sub>Morning page: clock, weather, departures, hourly forecast, appointments</sub></td>
    <td align="center" width="25%"><img src="../assets/screenshots/page-family-portrait-en.png" width="180" alt="Family page"><br><sub>Family page: messages, agenda, TODO lists per person, week</sub></td>
    <td align="center" width="25%"><img src="../assets/screenshots/page-evening-portrait-en.png" width="180" alt="Evening page"><br><sub>Evening page: meal plan, open TODOs, tomorrow's appointments</sub></td>
    <td align="center" width="25%"><img src="../assets/screenshots/pixel-6a-start-en.png" width="150" alt="Start page of the web app on a phone"><br><sub>Start page of the web app (Pixel 6a)</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="../assets/screenshots/page-week-landscape-en.png" width="240" alt="Week page in landscape"><br><sub>Week page in landscape orientation</sub></td>
    <td align="center" width="25%"><img src="../assets/screenshots/alone-transit-departures-large.png" width="180" alt="Departures widget"><br><sub>Departures with delays, cancellations and platforms</sub></td>
    <td align="center" width="25%"><img src="../assets/screenshots/alone-photo-daily-large.png" width="180" alt="Photo of the day"><br><sub>Photo of the day, dithered on the server</sub></td>
    <td align="center" width="25%"><img src="../assets/screenshots/edge-sunmoon-en.png" width="180" alt="Sun and moon"><br><sub>Sun and moon</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="../assets/screenshots/edge-waste-morning-banner-en.png" width="180" alt="Waste collection with banner"><br><sub>Waste collection with banner</sub></td>
    <td align="center"><img src="../assets/screenshots/edge-wifi-guests-en.png" width="180" alt="Wi-Fi QR code for guests"><br><sub>Wi-Fi QR code for guests</sub></td>
    <td align="center"><img src="../assets/screenshots/pixel-6a-meals-en.png" width="150" alt="Meal plan week view on a phone"><br><sub>Meal plan, week view (Pixel 6a)</sub></td>
    <td align="center"><img src="../assets/screenshots/pixel-6a-todos-dark-en.png" width="150" alt="To-do lists per person on a phone in dark mode"><br><sub>To-dos per person, dark mode (Pixel 6a)</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="../assets/screenshots/pixel-6a-device-en.png" width="150" alt="Device page with status and battery history on a phone"><br><sub>Device status with battery history (Pixel 6a)</sub></td>
    <td align="center"><img src="../assets/screenshots/pixel-6a-more-en.png" width="150" alt="The More tab listing all areas in groups"><br><sub><i>Mehr</i> (More) with all areas (Pixel 6a)</sub></td>
    <td align="center" colspan="2"><img src="../assets/screenshots/pixel-6a-photos-en.png" width="150" alt="Photo library on a phone: albums as filters and a grid of photos"><br><sub>Photo library with album filters (Pixel 6a)</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="4"><img src="../assets/screenshots/desktop-start-en.png" width="400" alt="Start page on a desktop with the sidebar"><br><sub>Start page with the sidebar (desktop)</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="4"><img src="../assets/screenshots/desktop-editor-en.png" width="560" alt="Layout editor with grid, widget palette and preview"><br><sub>Layout editor with widget palette and preview (desktop; in demo mode the preview is a simplified drawing, with a server it is the rendered Kindle image)</sub></td>
  </tr>
</table>

`scripts/gallery.sh` renders every widget in several sizes, both orientations and both languages into
`target/gallery/final/` (see [Development](development.md#screenshot-gallery)).
