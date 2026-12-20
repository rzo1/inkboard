// Regression tests of the production bug 2026-12-20 ("Geräte" showed "Unerwarteter Fehler." after the deploy of 1.0.0):
// Safari reused a stale copy of editor/playlist-model.js from its module cache, so importing the new
// sections/devices.js failed with "SyntaxError: Importing binding name 'validateEntry' is not found". The server now
// versions every module URL (ModuleVersions.java); when a section still cannot be loaded because the page and the
// served files belong to different releases, the page says so and offers "Neu laden" instead of the generic error.
import { ok, equal, skip } from './assert.js';
import { ApiError } from '../../lib/api.js';
import { newVersionAvailable, sectionLoadFailure, BUILD_HEADER } from '../core/section-css.js';
import { errorState } from '../components/display.js';
import { coreSuites } from './core-suites.js';

const docWith = (build) => ({
  querySelector: (sel) => (build && sel === 'meta[name="inkboard-build"]' ? { getAttribute: () => build } : null),
});
const served = (build, calls = []) => async (url, init) => {
  calls.push({ url, init });
  return { ok: true, status: 200, headers: { get: (name) => (name === BUILD_HEADER ? build : null) } };
};

export const tests = {
  async 'the import failure of the 1.0.0 deploy (a missing export) is "new version, reload", not "Unerwarteter Fehler"'() {
    const safari = new SyntaxError("Importing binding name 'validateEntry' is not found.");
    const chrome = new SyntaxError("The requested module '../../../editor/playlist-model.js' does not provide an export named 'validateEntry'");
    for (const err of [safari, chrome]) {
      const mapped = await sectionLoadFailure(err, { doc: docWith('aaaaaaaaaaaa'), fetch: served('aaaaaaaaaaaa') });
      ok(mapped instanceof ApiError, err.message);
      equal(mapped.kind, 'outdated');
    }
  },

  async 'a failed module fetch after a deploy (the server answers 404 to old module versions) is "new version"'() {
    const calls = [];
    const err = new TypeError('Importing a module script failed.');
    const mapped = await sectionLoadFailure(err, { doc: docWith('oldbuild0001'), fetch: served('newbuild0002', calls) });
    equal(mapped.kind, 'outdated');
    equal(calls.length, 1);
    equal(calls[0].url, '/');
    equal(calls[0].init.method, 'HEAD');
    equal(calls[0].init.cache, 'no-store');
  },

  async 'a failed module fetch with the same build, offline, or without a build id stays the network error'() {
    const err = () => new TypeError('Failed to fetch dynamically imported module: /ui/sections/meals.js');
    equal((await sectionLoadFailure(err(), { doc: docWith('same00000001'), fetch: served('same00000001') })).kind, 'network');
    const offline = async () => {
      throw new TypeError('Failed to fetch');
    };
    equal((await sectionLoadFailure(err(), { doc: docWith('same00000001'), fetch: offline })).kind, 'network');
    // mock mode and the static test server have no build id
    let asked = false;
    equal((await sectionLoadFailure(err(), { doc: docWith(null), fetch: async () => { asked = true; return null; } })).kind, 'network');
    ok(!asked, 'no request without a build id of the page');
    equal((await sectionLoadFailure(err(), { doc: docWith('same00000001'), fetch: served(null) })).kind, 'network');
  },

  async 'a server that does not answer the version check in time counts as no new version'() {
    const hanging = (url, init) => new Promise((resolve, reject) => {
      init.signal?.addEventListener('abort', () => reject(Object.assign(new Error('aborted'), { name: 'AbortError' })));
    });
    equal(await newVersionAvailable({ doc: docWith('b00000000001'), fetch: hanging, timeoutMs: 10 }), false);
  },

  async 'API errors and programming errors keep their meaning'() {
    const api = new ApiError({ kind: 'forbidden', status: 403 });
    ok((await sectionLoadFailure(api, { doc: docWith(null) })) === api);
    const boom = new Error('boom');
    ok((await sectionLoadFailure(boom, { doc: docWith(null) })) === boom);
  },

  'the outdated error state offers "Neu laden" (a reload), not "Erneut versuchen"'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    let reloaded = 0;
    let retried = 0;
    const el = errorState({ error: new ApiError({ kind: 'outdated' }), onRetry: () => { retried += 1; }, reload: () => { reloaded += 1; } });
    ok(el.classList.contains('is-outdated'));
    const button = el.querySelector('button[data-action="reload"]');
    ok(button, 'reload button');
    ok(!/Erneut versuchen|Try again/.test(el.textContent), el.textContent);
    ok(!/Unerwarteter Fehler|Unexpected error/.test(el.textContent), el.textContent);
    button.click();
    equal(reloaded, 1);
    equal(retried, 0);
  },

  'this suite is registered with the core suites'() {
    ok(coreSuites.includes('module-versions.test.js'));
  },
};
