/* Inkboard service worker routing rules. Classic script without import/export so it works
 * (1) via importScripts() in the service worker and (2) via import() in tests (browser and Node):
 * it only assigns `InkboardSwRoutes` on the global object. Keep it free of side effects otherwise. */
(function (root) {
  'use strict';

  /** Cache generation. Files are served network-first, so a release does not need a bump to be picked up; bumping it
   *  only drops old offline copies (and changes the worker script, which triggers the update prompt). */
  var VERSION = '2026-12-20.2';
  var CACHE_PREFIX = 'inkboard-shell-';
  var CACHE_NAME = CACHE_PREFIX + VERSION;

  /** Precached on install: the admin UI's shell (index.html, ui/ core and components, the shared strings, Bootstrap CSS,
   *  the icon sprite) and the layout editor. Section modules are cached when they are opened (network-first). Missing
   *  entries are skipped; sw-routes.test.js checks that every entry exists in the webapp, contract.test.js that every
   *  shared module of ui/ is listed. */
  var PRECACHE = [
    '/',
    '/index.html',
    '/manifest.webmanifest',
    '/favicon.ico',
    '/icons/icon.svg',
    '/icons/icon-192.png',
    '/icons/icon-512.png',
    '/icons/apple-touch-icon.png',
    '/pwa/pwa.css',
    '/pwa/install.js',
    '/pwa/icons/icon-maskable-192.png',
    '/pwa/icons/icon-maskable-512.png',
    '/vendor/bootstrap/css/bootstrap.min.css',
    '/vendor/bootstrap-icons/sprite.svg',
    '/vendor/gridstack/gridstack-all.js',
    '/vendor/gridstack/gridstack.min.css',
    '/lib/api.js',
    '/lib/i18n.js',
    '/lib/dom.js',
    '/lib/forms.js',
    '/lib/form-model.js',
    '/lib/tz.js',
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
    '/ui/core/auth.js',
    '/ui/core/chrome.js',
    '/ui/core/dom.js',
    '/ui/core/format.js',
    '/ui/core/i18n.js',
    '/ui/core/page.js',
    '/ui/core/pages.js',
    '/ui/core/router.js',
    '/ui/core/section-css.js',
    '/ui/core/shell.js',
    '/ui/core/theme.js',
    '/ui/components/async.js',
    '/ui/components/base.js',
    '/ui/components/button.js',
    '/ui/components/choice.js',
    '/ui/components/display.js',
    '/ui/components/download.js',
    '/ui/components/fields.js',
    '/ui/components/index.js',
    '/ui/components/list.js',
    '/ui/components/savebar.js',
    '/ui/components/sheet.js',
    '/ui/components/text.js',
    '/ui/components/timefield.js',
    '/ui/components/toast.js',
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
    '/editor/messages/en.json'
  ];

  var STATIC_EXT = /\.(?:js|mjs|css|json|svg|webmanifest|woff2?|ttf|html)$/i;

  /** The app's own icons (/icons/, maskable ones under /pwa/icons/). */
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
    // the admin UI (its document uses absolute asset paths, so it also works under an old /ui/ address)
    return '/';
  }

  /**
   * Cache key of a static asset: its URL without the content version `?v=…` the server adds to module URLs
   * (ModuleVersions.java), so one offline copy per file is kept (refreshed by every fetch) and the precached
   * unversioned entry answers a versioned request offline. Other queries stay part of the key.
   */
  function cacheKey(href) {
    var url;
    try {
      url = new URL(href);
    } catch (e) {
      return href;
    }
    url.searchParams.delete('v');
    return url.href;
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
    cacheKey: cacheKey,
    staleCaches: staleCaches
  };
})(typeof self !== 'undefined' ? self : globalThis);
