# Transit test fixtures

## `efa/` (EFA rapidJSON)

| File | Origin |
|---|---|
| `efa-bw-dm-lauffen-bahnhof-2026-12-06.json` | **Live** EFA-BW `XML_DM_REQUEST`, Lauffen (Neckar) Bahnhof `de:08125:1438`, 25 departures, recorded 2026-12-06 ~13:47 local. |
| `efa-bw-stopfinder-lauffen-2026-12-06.json` | **Live** EFA-BW `XML_STOPFINDER_REQUEST` for "Lauffen (Neckar)", recorded 2026-12-06. Note: contains a `systemMessages` error `-8011` next to valid locations. |
| `efa-bw-dm-lauffen-bahnhof-mon-0630-recorded-2026-12-06.json` | **Live** EFA-BW `XML_DM_REQUEST` with `itdDate=20261207&itdTime=0630` (Monday morning, planned times only, 30 departures incl. buses from Hp1/Hp2), recorded 2026-12-06. Verifies that `itdDate`/`itdTime` are local time. |
| `efa-bw-stopfinder-heilbronn-hbf-2026-12-06.json`, `efa-bw-dm-heilbronn-hbf-2026-12-06.json` | **Live** EFA-BW stop finder for "Heilbronn Hbf" and `XML_DM_REQUEST` for `de:08121:26` (Heilbronn, Hauptbahnhof), recorded 2026-12-06 ~19:01 local (M5 check of stop point ids at a large station: area segment shared by two platforms, one departure with the bare stop id). |
| `efa-bw-dm-unknown-stop-2026-12-06.json` | **Live** EFA-BW `XML_DM_REQUEST` for the non-existing id `de:08125:99999999`: HTTP 200, no `stopEvents`, empty `locations`, no `systemMessages`. |
| `vvs-dm-lauffen-bahnhof-2026-12-06.json` | **Live** VVS (`www3.vvs.de/mngvvs`) `XML_DM_REQUEST` for the same stop, recorded 2026-12-06. Differences to EFA-BW: product class `0` for the MEX trains, `platformName` "Gleis 2", WGS84 coordinates. |
| `efa-bw-dm-variant-*.json` | **Derived** by editing copies of the live DM recording `efa-bw-dm-lauffen-bahnhof-2026-12-06.json` (by a script that is not published); each file says what was changed in its `_derived` field: delay, cancellation (`isCancelled` and `realtimeStatus: TRIP_CANCELLED`), platform change, bus only, error (`systemMessages`), empty `stopEvents`, sparse/missing fields. |

## `openboards/` (DB OpenBoards)

**From documentation, unverified against the live API** (no credentials yet). Hand-written to match the
OpenAPI 1.0.3 schema published on the DB API Marketplace,
which contains no example payloads. EVA numbers and ids are placeholders.
