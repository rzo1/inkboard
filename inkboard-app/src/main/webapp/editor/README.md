# Layout editor

Vanilla ES modules, no build step. Talks to the server only through `../lib/api.js`
(the contract is defined by the server's REST resources; `lib/api.js` is the only place that knows paths and JSON shapes).

| File | Purpose |
|---|---|
| `index.html`, `editor.css`, `editor.js` | page, styles (on the admin UI's tokens, light and dark), wiring (targets, pages, save, tabs, leave guard) |
| `chrome-nav.js` | the admin UI chrome: icon rail (from `ui/sections/index.js`), breadcrumb, "‹ <Gerät>" back link, titles, one-visit `?lang=` |
| `grid-view.js` | gridstack wrapper: 12 columns, rows from the target aspect ratio, keyboard move/resize |
| `grid-math.js` | rows/cell geometry (pure, shared rules with the renderer) |
| `layout-model.js` | placement, min sizes, overlap/bounds validation, clamping, dirty snapshot (pure) |
| `palette.js` | widget palette (drag in on desktop, tap/Enter to add; bottom sheet on phones) |
| `inspector.js` | geometry fields, generic config form (`../lib/forms.js`), per-widget preview |
| `preview-pane.js` | live page preview (draft via POST when dirty), debounced, cache busting |
| `page-list.js` | pages: select, add, rename, reorder, delete |
| `playlist-editor.js`, `playlist-model.js` | playlist order, time windows, weekdays, "what shows when" check |
| `mock-api.js` | in-memory backend as a fake `fetch` (implements the contract) with canvas-drawn previews |
| `messages/de.json`, `messages/en.json` | UI strings (German default) |
| `tests.html`, `tests/` | test runner page and test suites |

## Chrome and URL flags

The page looks like part of the admin UI (`/ui/`): `ui/theme-init.js`, `ui/tokens.css` and `ui/chrome.css`, never
Bootstrap or the shell CSS. Phones get "‹ <Gerät>" back to the device detail (`/ui/#/devices/<id>`) and no tab bar
(focus screen; the editor's own "+ Widget / Speichern" bar stays); from 768 px an icon rail and the breadcrumb
"Geräte › <Gerät> › Layout|Zeitplan". Every link that leaves the page carries `data-leave` and asks before unsaved
changes are dropped. The language is the admin UI's (Konto); there is no language select any more.

Layout: the header scrolls away on phones and is sticky from 768 px; `editor.js` keeps `--ed-header-h` at its
height, which `editor.css` turns into `scroll-padding-top`, so the error/conflict banner and the revealed inspector
never land under it. Three columns (pages and palette 210 px, canvas, inspector 300 px) only from 1000 px, so the
64 px icon rail never makes the Kindle canvas narrower than before the rail; below that a single column with the
bottom bar. From 768 to 1199 px the breadcrumb drops "Geräte ›" (the rail leads there) and the toolbar is compact;
a long device name is cut with an ellipsis. `scripts/ui-checks/editor.mjs` checks all of this (`headerGeometry`).
The schedule's time fields are text fields (numeric keyboard, "7" → "07:00"), so an end of day shows as 24:00.

URL flags: `target=<id>`, `page=<id>`, `tab=playlist` (opens the Zeitplan tab), `lang=de|en` (this visit only),
`theme=light|dark`, `mock=1`. Links into `/ui/` carry `mock`, `theme` and `lang`.

## Mock mode

Open `/editor/index.html?mock=1` (optional `&latency=300` to simulate a slow server). Everything runs in memory;
`window.inkboardEditor.mock` exposes helpers such as `simulateConcurrentEdit(pageId)` (next save gets 409),
`failNextRequest(503, 'x')`, `rejectCsrfOnce()`,

`expireSession()` (every admin call answers 401 until the in-page re-login with password `admin`).

**Not in the production WAR:** `mock-api.js`, `tests.html`, `tests/` and the READMEs are excluded by
`warSourceExcludes` in `inkboard-app/pom.xml` (property `inkboard.war.excludes`; `-Dinkboard.war.excludes=none` keeps
them for a local build). In the shipped app `?mock=1` only shows "mock mode unavailable". Use the source tree:

Any static file server works, e.g. `python3 -m http.server -d inkboard-app/src/main/webapp 0` and then
`http://<your-lan-ip>:<port>/editor/index.html?mock=1`.

## Tests

- Node (no npm): `scripts/test-frontend.sh` runs all suites with `node --test` (DOM tests are skipped there).
- Browser: open `/editor/tests.html` (served by TomEE or any static server). All suites, including DOM tests,
  run in the page; the summary line says `OK` or `FAILED`.
- Headless at Pixel 6a / iPhone 17 Pro Max / desktop viewports: `scripts/browser-check-frontend.sh`
  (Chrome via the DevTools protocol, over plain HTTP on the host name `inkboard.test` mapped to 127.0.0.1, i.e. an
  insecure context like the real LAN deployment). Screenshots and `report.json` go to `target/frontend-check/`.

## Keyboard

Widgets in the grid are focusable: arrow keys move, Shift + arrows resize, Delete removes (with confirmation),
Enter opens the settings. The inspector also has numeric position/size fields. Ctrl/Cmd+S saves.
