/* Inkboard service worker routing rules. Classic script without import/export so it works
 * (1) via importScripts() in the service worker and (2) via import() in tests (browser and Node):
 * it only assigns `InkboardSwRoutes` on the global object. Keep it free of side effects otherwise. */
(function (root) {
  'use strict';

  /** Cache generation. Files are served network-first, so a release does not need a bump to be picked up; bumping it
   *  only drops old offline copies (and changes the worker script, which triggers the update prompt). */
  var VERSION = '2026-12-19.4';
  var CACHE_PREFIX = 'inkboard-shell-';
  var CACHE_NAME = CACHE_PREFIX + VERSION;

  /** Precached on install: the shell (index.html, js/, css/, messages/, i18n/), the layout editor and the new admin UI. Missing entries
   *  are skipped; sw-routes.test.js checks that every entry exists in the webapp. */
  var PRECACHE = [
    '/',
    '/index.html',
    '/manifest.webmanifest',
    '/icons/icon.svg',
    '/icons/icon-192.png',
    '/icons/icon-512.png',
    '/icons/apple-touch-icon.png',
    '/css/app.css',
    '/css/mealplan.css',
    '/js/app.js',
    '/js/api.js',
    '/js/i18n.js',
    '/js/views.js',
    '/js/sections.js',
    '/js/target-model.js',
    '/js/text-limits.js',
    '/js/settings.js',
    '/js/mealplan.js',
    '/js/mealplan-model.js',
    '/js/weather.js',
    '/js/weather-warnings.js',
    '/js/persons.js',
    '/js/calendars.js',
    '/js/status.js',
    '/js/status-model.js',
    '/js/todos.js',
    '/js/transit.js',
    '/js/wifi.js',
    '/js/waste.js',
    '/js/photos.js',
    '/js/photos-model.js',
    '/css/photos.css',
    '/i18n/de.json',
    '/i18n/en.json',
    '/messages/messages.css',
    '/messages/messages-view.js',
    '/messages/rich-editor.js',
    '/messages/rich-model.js',
    '/messages/schedule.js',
    '/messages/warnings.js',
    '/messages/addressees.js',
    '/pwa/manifest.webmanifest',
    '/pwa/pwa.css',
    '/pwa/install.js',
    '/pwa/icons/icon.svg',
    '/pwa/icons/icon-192.png',
    '/pwa/icons/icon-512.png',
    '/pwa/icons/icon-maskable-512.png',
    '/pwa/icons/apple-touch-icon.png',
    '/lib/api.js',
    '/lib/i18n.js',
    '/lib/dom.js',
    '/lib/forms.js',
    '/lib/form-model.js',
    '/lib/tz.js',
    '/vendor/gridstack/gridstack-all.js',
    '/vendor/gridstack/gridstack.min.css',
    '/editor/index.html',
    '/editor/editor.css',
    '/editor/editor.js',
    '/editor/chrome-nav.js',
    '/editor/grid-math.js',
    '/editor/layout-model.js',
    '/editor/playlist-model.js',
    '/editor/grid-view.js',
    '/editor/palette.js',
    '/editor/inspector.js',
    '/editor/preview-pane.js',
    '/editor/page-list.js',
    '/editor/playlist-editor.js',
    '/editor/messages/de.json',
    '/editor/messages/en.json',
    // the new admin UI (/ui/): its shell and shared modules; sections are cached when they are opened
    '/ui/index.html',
    '/ui/theme-init.js',
    '/ui/tokens.css',
    '/ui/chrome.css',
    '/ui/theme.css',
    '/ui/shell.css',
    '/ui/components.css',
    '/ui/app.js',
    '/ui/sections/index.js',
    '/ui/messages/common.de.json',
    '/ui/messages/common.en.json',
    '/vendor/bootstrap/css/bootstrap.min.css',
    '/vendor/bootstrap-icons/sprite.svg',
    '/ui/core/auth.js',
    '/ui/core/dom.js',
    '/ui/core/format.js',
    '/ui/core/i18n.js',
    '/ui/core/page.js',
    '/ui/core/pages.js',
    '/ui/core/router.js',
    '/ui/core/shell.js',
    '/ui/core/theme.js',
    '/ui/core/chrome.js',
    '/ui/components/base.js',
    '/ui/components/button.js',
    '/ui/components/choice.js',
    '/ui/components/display.js',
    '/ui/components/fields.js',
    '/ui/components/index.js',
    '/ui/components/list.js',
    '/ui/components/savebar.js',
    '/ui/components/sheet.js',
    '/ui/components/timefield.js',
    '/ui/components/toast.js',
    '/ui/components/download.js',
    '/ui/components/text.js',
    '/ui/components/async.js'
  ];

  var STATIC_EXT = /\.(?:js|mjs|css|json|svg|webmanifest|woff2?|ttf|html)$/i;

  /** The app's own icons (shell: /icons/, editor: /pwa/icons/). */
  function isIcon(p) {
    return p.indexOf('/pwa/icons/') === 0 || p.indexOf('/icons/') === 0;
  }

  /**
   * Decides how the service worker treats a request.
   *  'bypass'       – not handled by the worker (browser default: network, HTTP cache rules apply)
   *  'network-only' – API and health: always network, never cached
   *  'navigation'   – page load: network first, offline fallback to the cached shell
   *  'network-first'– static asset of the shell: network first (fresh files, no stale mix of old and new modules
 *                   while online), the cache is only the offline fallback and is refreshed on every successful fetch
   * @param {{url: string, method: string, mode?: string, origin: string}} req
   */
  function classify(req) {
    var url;
    try {
      url = new URL(req.url, req.origin);
    } catch (e) {
      return 'bypass';
    }
    if (String(req.method || 'GET').toUpperCase() !== 'GET') return 'bypass';
    if (url.origin !== req.origin) return 'bypass';
    var p = url.pathname;
    if (p === '/api' || p.indexOf('/api/') === 0 || p === '/health' || p.indexOf('/health/') === 0) return 'network-only';
    // previews, Kindle images and any other PNG are never cached; only our own icons are
    if (/\.png$/i.test(p) && !isIcon(p)) return 'bypass';
    if (p.indexOf('/openapi') === 0 || p.indexOf('/tomee') === 0) return 'bypass';
    if (req.mode === 'navigate') return 'navigation';
    if (STATIC_EXT.test(p) || isIcon(p)) return 'network-first';
    return 'bypass';
  }

  /** Cached page used when a navigation fails offline. */
  function offlineFallback(pathname) {
    if (pathname.indexOf('/editor/') === 0) return '/editor/index.html';
    if (pathname === '/ui' || pathname.indexOf('/ui/') === 0) return '/ui/index.html';
    return '/';
  }

  /** Old caches of this app to delete on activate. */
  function staleCaches(names) {
    return names.filter(function (n) {
      return n.indexOf(CACHE_PREFIX) === 0 && n !== CACHE_NAME;
    });
  }

  root.InkboardSwRoutes = {
    VERSION: VERSION,
    CACHE_PREFIX: CACHE_PREFIX,
    CACHE_NAME: CACHE_NAME,
    PRECACHE: PRECACHE,
    classify: classify,
    offlineFallback: offlineFallback,
    staleCaches: staleCaches
  };
})(typeof self !== 'undefined' ? self : globalThis);
