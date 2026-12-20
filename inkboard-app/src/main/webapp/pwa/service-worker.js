/* Inkboard service worker (optional, HTTPS mode only: browsers allow service workers only in secure contexts).
 * Offline shell; static files network-first with the cache as offline fallback (no stale files while online, no mix of
 * old and new modules); versioned cache with cleanup. Never caches /api/** (admin data, previews, the Kindle image)
 * or /health.
 *
 * Updates: a new worker waits until the user confirms "update available -> reload" in the page (message SKIP_WAITING,
 * see pwa/install.js registerServiceWorker); no automatic skipWaiting, so a running page never switches workers midway.
 *
 * Must be served from the root to control the whole app: `/sw.js` contains only
 *   importScripts('/pwa/service-worker.js');
 * and is what the shell and the editor register (see pwa/README.md). Rules live in sw-routes.js (unit tested). */
/* global self, caches, fetch, Response, Request, importScripts */
'use strict';

importScripts('/pwa/sw-routes.js');

var R = self.InkboardSwRoutes;

self.addEventListener('install', function (event) {
  event.waitUntil(
    caches.open(R.CACHE_NAME).then(function (cache) {
      // one by one, so a missing optional file does not abort the install
      return Promise.all(
        R.PRECACHE.map(function (path) {
          return fetch(new Request(path, { cache: 'reload', credentials: 'same-origin' }))
            .then(function (res) {
              if (res.ok && res.type === 'basic') return cache.put(path, res);
              return undefined;
            })
            .catch(function () {
              return undefined;
            });
        }),
      );
    }),
  );
});

self.addEventListener('message', function (event) {
  if (event.data && event.data.type === 'SKIP_WAITING') self.skipWaiting();
});

self.addEventListener('activate', function (event) {
  event.waitUntil(
    caches.keys().then(function (names) {
      return Promise.all(R.staleCaches(names).map(function (n) {
        return caches.delete(n);
      }));
    }).then(function () {
      return self.clients.claim();
    }),
  );
});

function networkFirst(req, fallbackPath) {
  // one entry per file: the content version of module URLs (?v=…) is not part of the key
  var key = fallbackPath || R.cacheKey(req.url);
  return caches.open(R.CACHE_NAME).then(function (cache) {
    return fetch(req)
      .then(function (res) {
        if (res.ok && res.type === 'basic') cache.put(key, res.clone());
        return res;
      })
      .catch(function () {
        return cache.match(key, { ignoreSearch: !!fallbackPath }).then(function (hit) {
          if (hit) return hit;
          throw new Error('offline and not cached');
        });
      });
  });
}

self.addEventListener('fetch', function (event) {
  var req = event.request;
  var kind = R.classify({ url: req.url, method: req.method, mode: req.mode, origin: self.location.origin });
  if (kind === 'bypass' || kind === 'network-only') return; // browser default: straight to the network, nothing stored

  if (kind === 'navigation') {
    event.respondWith(
      fetch(req).catch(function () {
        var path = new URL(req.url).pathname;
        return caches.match(R.offlineFallback(path), { ignoreSearch: true }).then(function (hit) {
          return hit || caches.match('/index.html').then(function (h2) {
            return h2 || new Response('<!doctype html><meta charset="utf-8"><title>Inkboard</title><p>Offline. / Keine Verbindung.</p>', {
              status: 503,
              headers: { 'Content-Type': 'text/html; charset=utf-8' },
            });
          });
        });
      }),
    );
    return;
  }

  // network-first for the static shell
  event.respondWith(networkFirst(req));
});
