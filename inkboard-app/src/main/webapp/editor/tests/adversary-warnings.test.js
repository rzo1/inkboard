// Adversary round 1 of the DWD weather warnings feature (feat/warnings).
import { ok } from './assert.js';

await import('../../pwa/sw-routes.js');
const R = globalThis.InkboardSwRoutes;

export const tests = {
  async 'the service worker precaches js/weather-warnings.js, a static import of js/weather.js'(ctx) {
    // js/app.js imports js/weather.js statically, and js/weather.js imports js/weather-warnings.js statically.
    // Offline (service worker active, network-first with the precache as the fallback) a missing module makes the
    // whole ES module graph of the shell fail to load, so the offline shell does not start at all.
    const weather = await ctx.readText('js/weather.js');
    ok(/from '\.\/weather-warnings\.js'/.test(weather), 'weather.js imports weather-warnings.js');
    ok(R.PRECACHE.includes('/js/weather-warnings.js'), 'the service worker precaches /js/weather-warnings.js');
  },
};
