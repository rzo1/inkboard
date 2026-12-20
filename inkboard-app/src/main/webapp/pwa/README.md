# PWA assets (M8 pre-work)

Files in this directory: `icons/` (SVG sources plus PNG 192/512, maskable 192/512,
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

## Where it is used

The web app manifest is the one `/manifest.webmanifest` at the webapp root (start URL `/`, shortcuts to the meal plan,
to-dos, devices and the layout editor, theme and background colour = the "Calm paper" paper colour). The admin UI's
`index.html` and `editor/index.html` link it; there is no second copy here any more.

The admin UI (`index.html`, `ui/app.js`, see `ui/README.md`) has the web-clip meta tags (`apple-mobile-web-app-*`,
`viewport-fit=cover`, `apple-touch-icon` = `/icons/apple-touch-icon.png`), `theme-color` for light and dark (updated
by `ui/theme-init.js` when the user picks a theme), registers `/sw.js` through `registerServiceWorker('/sw.js', '/',
{onUpdateAvailable})` (no-op over plain HTTP) and shows the home-screen hint on its "Konto" page (`installHintKind`).
The layout editor uses `setupInstallHint` and `setupServiceWorker` with the strings `pwa.*` of `editor/messages/`.

With `black-translucent` the page draws under the iOS status bar: fixed or dark header elements need
`padding-top: env(safe-area-inset-top)` (the admin UI's app bar, the editor's `.ui-chrome` header), fixed bottom bars
`padding-bottom: env(safe-area-inset-bottom)` (the tab bar).

## Service worker at the root (HTTPS mode only)

A worker only controls URLs below its own path. To cover `/`, the webapp root has `/sw.js` with only

```js
importScripts('/pwa/service-worker.js');
```

There is exactly **one** worker: the admin UI (`ui/app.js`) and the layout editor (`setupServiceWorker`, default URL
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
