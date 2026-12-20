import { equal, deepEqual, ok } from './assert.js';

// sw-routes.js is a classic script that assigns globalThis/self.InkboardSwRoutes.
await import('../../pwa/sw-routes.js');
const R = globalThis.InkboardSwRoutes;
const ORIGIN = 'http://truenas:8080';
const c = (path, extra = {}) => R.classify({ url: ORIGIN + path, method: 'GET', mode: 'cors', origin: ORIGIN, ...extra });

export const tests = {
  'API and health are network-only (never cached)'() {
    equal(c('/api/admin/targets'), 'network-only');
    equal(c('/api/admin/session'), 'network-only');
    equal(c('/health'), 'network-only');
    equal(c('/health/ready'), 'network-only');
    equal(c('/api'), 'network-only');
  },
  'Kindle image and previews are never cached'() {
    equal(c('/api/targets/1/image.png?token=x&battery=50'), 'network-only');
    equal(c('/api/admin/targets/1/pages/2/preview.png?v=3'), 'network-only');
    equal(c('/api/admin/targets/1/widget-preview.png'), 'network-only');
    equal(c('/some/other/image.png'), 'bypass');
    ok(R.PRECACHE.every((p) => !p.startsWith('/api') && !p.startsWith('/health')));
    ok(R.PRECACHE.filter((p) => p.endsWith('.png')).every((p) => p.startsWith('/pwa/icons/') || p.startsWith('/icons/')));
    equal(c('/icons/icon-192.png'), 'network-first', 'the shell icons are app icons too');
  },
  'static shell assets are network-first (cache = offline fallback)'() {
    equal(c('/lib/api.js'), 'network-first');
    equal(c('/editor/editor.css'), 'network-first');
    equal(c('/vendor/gridstack/gridstack-all.js'), 'network-first');
    equal(c('/manifest.webmanifest'), 'network-first');
    equal(c('/pwa/icons/icon-192.png'), 'network-first');
    equal(c('/editor/messages/de.json'), 'network-first');
  },
  'navigations are network-first with offline fallback'() {
    equal(c('/', { mode: 'navigate' }), 'navigation');
    equal(c('/editor/', { mode: 'navigate' }), 'navigation');
    equal(R.offlineFallback('/editor/index.html'), '/editor/index.html');
    equal(R.offlineFallback('/targets'), '/');
  },
  'the admin UI at / is the offline fallback, also for old /ui/ addresses'() {
    equal(c('/ui/', { mode: 'navigate' }), 'navigation');
    equal(R.offlineFallback('/'), '/');
    equal(R.offlineFallback('/ui/'), '/');
    equal(R.offlineFallback('/ui/index.html'), '/');
    for (const p of ['/', '/index.html', '/ui/app.js', '/ui/theme-init.js', '/ui/tokens.css', '/ui/theme.css', '/ui/shell.css', '/ui/components.css',
      '/ui/sections/index.js', '/ui/messages/common.de.json', '/ui/messages/common.en.json', '/vendor/bootstrap/css/bootstrap.min.css', '/vendor/bootstrap-icons/sprite.svg']) {
      ok(R.PRECACHE.includes(p), `precached: ${p}`);
    }
    ok(!R.PRECACHE.some((p) => p.startsWith('/ui/tests/') || p.startsWith('/ui/mock/') || p === '/ui/core/mock.js'), 'nothing that is not shipped');
    ok(!R.PRECACHE.some((p) => p.startsWith('/js/') || p.startsWith('/css/') || p.startsWith('/i18n/')), 'nothing of the old admin app');
  },
  'non-GET, cross-origin and container endpoints bypass the worker'() {
    equal(c('/lib/api.js', { method: 'POST' }), 'bypass');
    equal(R.classify({ url: 'https://cdn.example.org/x.js', method: 'GET', origin: ORIGIN }), 'bypass');
    equal(c('/openapi'), 'bypass');
    equal(c('/tomee/ejb'), 'bypass');
    equal(c('/unknown-path'), 'bypass');
  },
  async 'updates wait for the user: skipWaiting only on an explicit SKIP_WAITING message'(ctx) {
    const src = await ctx.readText('pwa/service-worker.js');
    const calls = src.match(/self\.skipWaiting\(\)/g) || [];
    equal(calls.length, 1, 'exactly one skipWaiting call');
    ok(/SKIP_WAITING'\) self\.skipWaiting\(\)/.test(src), 'inside the message handler');
    const install = await ctx.readText('pwa/install.js');
    ok(/isSecure\(window\)/.test(install) && /postMessage\(\{ type: 'SKIP_WAITING' \}\)/.test(install));
  },
  async 'one worker: the registered /sw.js exists and runs pwa/service-worker.js, shell and editor register it'(ctx) {
    const root = await ctx.readText('sw.js');
    ok(/importScripts\('\/pwa\/service-worker\.js'\)/.test(root), 'sw.js imports the worker');
    const install = await ctx.readText('pwa/install.js');
    equal((install.match(/url = '\/sw\.js'/g) || []).length, 2, 'registerServiceWorker and setupServiceWorker default to /sw.js');
    ok(!install.includes("'/service-worker.js'"), 'no registration of a missing /service-worker.js');
    const app = await ctx.readText('ui/app.js');
    ok(app.includes("registerServiceWorker('/sw.js', '/'"), 'the admin UI registers the same worker');
    ok(!/serviceWorker\.register\(/.test(app), 'the shell has no second registration path');
  },
  async 'every precached path exists in the webapp'(ctx) {
    for (const path of R.PRECACHE) {
      const file = path === '/' ? 'index.html' : path.slice(1);
      try {
        await ctx.readText(file);
      } catch (e) {
        throw new Error(`precached ${path} does not exist (${e.message})`);
      }
    }
  },
  async 'every module the layout editor imports statically is precached (offline boot over HTTPS)'(ctx) {
    // regression: editor/chrome-nav.js was missing, so offline the whole editor module graph failed to load
    const seen = new Set();
    const queue = ['editor/editor.js'];
    while (queue.length) {
      const file = queue.shift();
      if (seen.has(file)) continue;
      seen.add(file);
      const src = await ctx.readText(file);
      const dir = file.split('/').slice(0, -1);
      for (const m of src.matchAll(/^\s*(?:import|export)\s[^;'"]*?from\s*['"](\.{1,2}\/[^'"]+)['"]|^\s*import\s*['"](\.{1,2}\/[^'"]+)['"]/gm)) {
        const parts = [...dir];
        for (const seg of (m[1] ?? m[2]).split('/')) {
          if (seg === '..') parts.pop();
          else if (seg !== '.') parts.push(seg);
        }
        queue.push(parts.join('/'));
      }
    }
    ok(seen.has('editor/chrome-nav.js'), 'the walk follows editor.js imports');
    for (const file of seen) ok(R.PRECACHE.includes(`/${file}`), `pwa/sw-routes.js PRECACHE lacks /${file} (static import of the editor)`);
  },
  'versioned cache name and cleanup of old caches only'() {
    ok(R.CACHE_NAME.startsWith(R.CACHE_PREFIX));
    deepEqual(R.staleCaches([R.CACHE_NAME, `${R.CACHE_PREFIX}old`, 'other-app']), [`${R.CACHE_PREFIX}old`]);
    deepEqual(R.staleCaches(['inkboard-shell-v8']), ['inkboard-shell-v8'], 'the former second worker\'s cache is dropped');
  },
  'content-versioned module URLs share one cache entry with the precached file (offline over HTTPS)'() {
    equal(R.cacheKey(`${ORIGIN}/ui/app.js?v=Ab3_xY9-k2Lm`), `${ORIGIN}/ui/app.js`);
    equal(R.cacheKey(`${ORIGIN}/editor/playlist-model.js?v=old&x=1`), `${ORIGIN}/editor/playlist-model.js?x=1`);
    equal(R.cacheKey(`${ORIGIN}/ui/messages/common.de.json`), `${ORIGIN}/ui/messages/common.de.json`);
    equal(c('/ui/app.js?v=Ab3_xY9-k2Lm'), 'network-first');
  },
};
