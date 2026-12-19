# Test fixtures: source

Quelle: Deutscher Wetterdienst (DWD Open Data, https://opendata.dwd.de, free to use with attribution).
Downloaded 2026-12-06.

| File | Source | Trimming |
|---|---|---|
| `mosmix_stationskatalog.cfg` | https://www.dwd.de/DE/leistungen/met_verfahren_mosmix/mosmix_stationskatalog.cfg?view=nasPublication&nn=16102 | Kept the two header lines, all stations between 47-55.5 N and 5.5-15.5 E, plus 01001 JAN MAYEN, 03005 LERWICK (negative longitude), 82244 SANTARÉM and 83809 SÃO JOSÉ DOS CAMPOS (south/west, ISO-8859-1 characters). Bytes unchanged otherwise (ISO-8859-1). |
| `MOSMIX_L_LATEST_Q246.kmz` | https://opendata.dwd.de/weather/local_forecasts/mos/MOSMIX_L/single_stations/Q246/kml/MOSMIX_L_LATEST_Q246.kmz (issue 2026-12-06 09 UTC, station Q246 NECKARWESTHEIM KKW, nearest to Lauffen am Neckar) | KML re-zipped with only the elements TTT, Td, FF, FX1, DD, N, Neff, ww, RR1c, RRS1c, SunD1, wwP, R101, PPPP and TX (TX kept to test skipping of unused elements). All 247 time steps, header and placemark unchanged. |

## Weather warnings (`warnings/`)

Quelle: Deutscher Wetterdienst (GeoServer WFS `https://maps.dwd.de/geoserver/dwd/ows`, layer
`dwd:Warnungen_Gemeinden`, `outputFormat=application/json`, `propertyName` without `THE_GEOM`). Downloaded 2026-12-19.

| File | Source | Trimming |
|---|---|---|
| `wfs_bergen_2026-12-19.json` | Point query `CQL_FILTER=INTERSECTS(THE_GEOM,POINT(47.79 12.58))` (Bergen/TS, four warnings: frost, slippery roads, wind gusts, gale-force gusts) | Unchanged. |
| `wfs_empty.json` | Point query outside Germany (`POINT(54.0 5.0)`) | Unchanged. |
| `wfs_demo_levels.json` | **Synthetic**, written in exactly the shape of the recorded answers (same properties and formats, texts modelled on real DWD texts) for Lauffen am Neckar, Tuesday 2026-12-08: one warning per level 1–4, a Vorabinformation, the same message in a neighbouring cell (border duplicate), two overlapping frost messages, an expired fog warning, a `STATUS=Test` and a `MSGTYPE=Cancel` message. | — |
