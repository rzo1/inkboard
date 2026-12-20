// Adversary round 1 of the DWD weather warnings feature (feat/warnings).
import { ok } from './assert.js';

await import('../../pwa/sw-routes.js');
const R = globalThis.InkboardSwRoutes;

export const tests = {
  async 'the service worker precaches every shared module the admin UI imports statically'(ctx) {
    // Originally: js/weather-warnings.js, a static import of js/weather.js, was missing from the precache. Offline
    // (service worker active, network-first with the precache as the fallback) a missing module makes the whole ES
    // module graph of the shell fail to load. The admin UI is now ui/: its shell (ui/app.js) imports ui/core/*,
    // ui/components/* and lib/* statically; section modules are loaded on demand. Every static import of the shell
    // graph must be precached.
    const seen = new Set();
    const queue = ['ui/app.js'];
    while (queue.length) {
      const file = queue.shift();
      if (seen.has(file)) continue;
      seen.add(file);
      const src = await ctx.readText(file);
      for (const m of src.matchAll(/^\s*(?:import|export)\s[^;]*?from\s+'(\.{1,2}\/[^']+)'/gm)) {
        const dir = file.slice(0, file.lastIndexOf('/') + 1);
        const url = new URL(m[1], `http://x/${dir}`).pathname.slice(1);
        queue.push(url);
      }
    }
    ok(seen.size > 10, `the shell graph was read (${seen.size} modules)`);
    for (const file of seen) ok(R.PRECACHE.includes(`/${file}`), `the service worker precaches /${file}`);
  },
};
