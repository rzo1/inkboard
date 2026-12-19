# PWA assets (M8 pre-work)

Files in this directory: `manifest.webmanifest`, `icons/` (SVG sources plus PNG 192/512, maskable 192/512,
`apple-touch-icon.png` 180×180 opaque), `pwa.css` (theme tokens, safe areas, `[hidden]` fix, install hint),
`install.js` (install hint and service worker registration), `service-worker.js` and `sw-routes.js`
(routing rules, unit tested in `editor/tests/sw-routes.test.js`).

## Two deployment modes

| | **Plain HTTP on the LAN (default)** e.g. `http://truenas:8080` | **HTTPS behind a reverse proxy (optional)** |
|---|---|---|
| Secure context (`window.isSecureContext`) | no | yes |
| Manifest, icons, theme color | used | used |
| iOS "Add to Home Screen" (web clip, standalone, apple-touch-icon) | works | works |
| Android: home screen shortcut | via Chrome menu "Add to Home screen" (manual hint shown) | Chrome may offer real installation (`beforeinstallprompt`, button shown) |
| Service worker / offline shell | **not available** (browsers only allow it in secure contexts); `registerServiceWorker()` returns `null` without trying | registered, offline shell, network-first static assets (cache = offline fallback), update prompt |
| Session cookie `Secure` flag | must not be set | may be set (proxy sends `X-Forwarded-Proto: https`) |

The frontend never relies on secure-context APIs on a required path (no `crypto.randomUUID`, `crypto.subtle`,
`navigator.clipboard`, service worker). Client-side temporary ids use a counter plus `Date.now()`.

## What M1 must add to `index.html` (the shell at `/`)

```html
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="theme-color" content="#3a3a3a">
<meta name="color-scheme" content="light">
<!-- iOS home screen web clip; works over plain HTTP -->
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
<meta name="apple-mobile-web-app-title" content="Inkboard">
<link rel="apple-touch-icon" href="/pwa/icons/apple-touch-icon.png">
<link rel="manifest" href="/pwa/manifest.webmanifest">
<link rel="icon" href="/pwa/icons/icon.svg" type="image/svg+xml">
<link rel="stylesheet" href="/pwa/pwa.css">
```

and in the body / app module:

```html
<body class="ib-safe-area">            <!-- padding = env(safe-area-inset-*) -->
  <div id="install-hint-slot"></div>
```

```js
import { setupInstallHint, registerServiceWorker } from '/pwa/install.js';
setupInstallHint(document.getElementById('install-hint-slot'), i18n); // i18n: { t(key), onChange?(fn) }
registerServiceWorker('/sw.js', '/'); // no-op over plain HTTP
```

Messages used by `install.js`: `pwa.iosHint`, `pwa.androidHint`, `pwa.installHint`, `pwa.install`, `pwa.dismiss`
(see `editor/messages/de.json` / `en.json`; copy them into M1's root message files when merging).

With `black-translucent` the page draws under the iOS status bar: fixed or dark header elements need
`padding-top: env(safe-area-inset-top)` (see `.app-header` in `editor/editor.css`), fixed bottom bars
`padding-bottom: env(safe-area-inset-bottom)`.

## Service worker at the root (HTTPS mode only)

A worker only controls URLs below its own path. To cover `/`, the webapp root has `/sw.js` with only

```js
importScripts('/pwa/service-worker.js');
```

There is exactly **one** worker: the shell (`js/app.js`) and the layout editor (`setupServiceWorker`, default URL
`/sw.js`) register the same file with scope `/`, so they never replace each other or delete each other's caches
(review 2026-12-07: the editor used to register a non-existent `/service-worker.js`, and the shell had its own
second worker with the same cache prefix). `sw-routes.test.js` checks that the registered file exists, that it imports
this worker and that every precached path exists.

Rules (`sw-routes.js`):
- `/api/**` and `/health/**`: network only, never cached. This includes previews and the Kindle image.
- Any other `*.png` except the app icons (`/icons/*`, `/pwa/icons/*`): not touched by the worker.
- Navigations: network first, offline fallback to the cached `/` (or `/editor/index.html`).
- Static shell files (`.js .css .json .svg .webmanifest .woff2 .html`, icons): **network first**, the cache is only
  the offline fallback and is refreshed on every successful fetch. So while the server is reachable, the page never
  runs stale or mixed old/new modules. Precached on install; missing optional files are skipped.
- Cache name `inkboard-shell-<VERSION>`; on activate all other `inkboard-shell-*` caches are deleted. A release does
  not need a bump to be picked up (network first); bumping drops old offline copies.
- **Updates:** no automatic `skipWaiting`. When a new worker is installed while a page is controlled,
  `registerServiceWorker(url, scope, { onUpdateAvailable })` calls `onUpdateAvailable(apply)`; the shell shows
  "Update verfügbar / Update available → Neu laden". `apply()` posts `{type: 'SKIP_WAITING'}` to the waiting worker
  and reloads once on `controllerchange`. All of this exists only in HTTPS mode.

## Icons

The logo is an "iB" monogram in grays (the dot of the i is an ink drop), provided by the maintainer for this
project. `icon.svg` and `icon-maskable.svg` are the sources; the PNGs and `/favicon.ico` (16, 32 and 48 px) are
rasterized from the same shapes. `icon.svg` switches to a simplified glyph below 24 px for the browser tab.
The maskable variants keep the artwork inside the 80 % safe zone; `apple-touch-icon.png` is opaque and full bleed
because iOS rounds the corners itself.
