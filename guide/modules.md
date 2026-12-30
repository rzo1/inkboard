# Module configuration

Part of the [Inkboard documentation](../README.md#documentation).

Notes on settings whose meaning is not evident from the forms of the web application.

## Transit

The departures widget needs a data source and one or more commutes.

- Data sources: EFA-BW (`https://www.efa-bw.de/nvbw`) exists by default and needs no key. Further EFA instances
  such as VVS (`https://www3.vvs.de/mngvvs`), MobiData BW with an API key, or DB OpenBoards with client id and API key
  can be added.
- A commute has a stop (e.g. `Lauffen (Neckar), Bahnhof`, `de:08125:1438`), optional filters for direction, lines
  (e.g. `MEX12`, `MEX18`), platforms or stop points (e.g. `Hp2` for bus `664`), a walking time, time windows with
  weekdays, a lead time and a refresh interval inside the windows.

Departures are fetched only for displayed commutes inside their windows, cached for 60 s and rate-limited per
source.

The widget options "Zeit bis zur Abfahrt zeigen" and "Ziel zeigen" (both on by default) hide the "in X min" column
and the destination. With both off, a board fits in half the width (6 of 12 columns), so two commutes can be placed
side by side.

## Weather warnings

Source: the DWD GeoServer WFS (`https://maps.dwd.de/geoserver/dwd/ows`, layer `dwd:Warnungen_Gemeinden`), queried every
10–60 min for each location that a displayed widget needs. The four warning levels are distinguished by frame style and
inversion instead of color.

## Waste collection

Add the municipal ICS subscription (`https://` or `webcal://`, optional Basic auth). Event
titles are mapped to waste types by editable keyword rules; one-off pickups can be entered manually. The banner
appears from 15:00 (configurable) on the evening before until 09:00 on the pickup day.

## Wi-Fi

The SSID must match the router exactly. Choose WPA/WPA2/WPA3 for mixed-mode routers and *WPA3 only
(SAE)* only for WPA3-only networks. Anyone who can see the display can join the network; use a guest network.

## Photos

JPEG only (detected from the content), up to 25 MB and 50 megapixels by default. The server stores a
normalized copy (sRGB, long edge at most 2400 px) and a thumbnail without metadata in the database, so the backup
contains them. On iPhone, Safari converts HEIC to JPEG when a photo is picked in the upload dialog.

## Special days

A playlist entry with a date range, the option *exclusive* and an all-day window shows only that
page (and other exclusive pages) on those dates, with its own refresh interval; afterwards the normal playlist
applies. *Was zeigt der Kindle wann?* (What does the Kindle show when?) in the layout editor's *Zeitplan* (Schedule)
tab evaluates the rules for any point in time. Date ranges and time windows can also be edited on the device page
under *Seiten und Zeitplan* (Pages and schedule).
