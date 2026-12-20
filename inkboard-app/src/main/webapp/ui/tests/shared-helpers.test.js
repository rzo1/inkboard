// Unit tests of the helpers promoted from the sections into ui/components at integration: code-point limits
// (text.js), "only the latest answer counts" (async.js) and non-JSON requests (download.js).
import { ok, equal, deepEqual, skip } from './assert.js';
import { codePoints, inputMaxLength } from '../components/text.js';
import { latestOnly } from '../components/async.js';
import { fetchRaw, fetchPng } from '../components/download.js';

function response(status, body, headers = {}) {
  return new Response(body, { status, headers });
}

export const tests = {
  'text: code points count an emoji once; maxlength leaves room for surrogate pairs'() {
    equal(codePoints('☕a'), 2);
    equal(codePoints('😀😀'), 2);
    equal(codePoints(null), 0);
    equal(inputMaxLength(200), '400');
  },

  async 'latestOnly: an older answer that arrives late is stale, errors of older calls are swallowed'() {
    const resolvers = [];
    const run = latestOnly((x) => new Promise((resolve, reject) => resolvers.push({ x, resolve, reject })));
    const first = run('S');
    const second = run('Suppe');
    resolvers[1].resolve(['Suppe mit Brot']);
    resolvers[0].resolve(['Salat']);
    deepEqual(await second, { stale: false, value: ['Suppe mit Brot'] });
    deepEqual(await first, { stale: true });
    const third = run('x');
    const fourth = run('y');
    resolvers[2].reject(new Error('old'));
    resolvers[3].resolve(1);
    deepEqual(await third, { stale: true });
    equal((await fourth).value, 1);
  },

  async 'fetchRaw: Accept-Language, CSRF on mutating requests with one retry after a stale token'() {
    const calls = [];
    let token = 'old';
    const api = {
      get csrfToken() { return token; },
      session: async () => { token = 'fresh'; },
      request: async () => null,
    };
    const fake = async (url, init) => {
      calls.push({ url, init });
      if (init.headers['X-CSRF-Token'] === 'old') return response(403, JSON.stringify({ code: 'csrf_invalid' }), { 'Content-Type': 'application/json' });
      return response(200, 'png-bytes', { 'Content-Type': 'image/png', 'X-Warn': '1' });
    };
    const ctx = { lang: 'en', api, mock: null };
    const res = await fetchRaw(ctx, 'POST', '/api/admin/messages/preview.png', { accept: 'image/png', body: { a: 1 }, fetch: fake });
    equal(res.status, 200);
    equal(calls.length, 2, 'one retry after csrf_invalid');
    equal(calls[1].init.headers['X-CSRF-Token'], 'fresh');
    equal(calls[1].init.headers['Accept-Language'], 'en');
    equal(calls[1].init.body, '{"a":1}');
    const png = await fetchPng(ctx, 'GET', '/x.png', { fetch: fake, createObjectURL: () => 'blob:x' });
    equal(png.url, 'blob:x');
    equal(png.headers.get('X-Warn'), '1');
    ok(/[?&]v=/.test(calls.at(-1).url), 'cache-busting parameter');
    equal(calls.at(-1).init.headers['X-CSRF-Token'], undefined, 'no CSRF header on GET');
  },

  async 'fetchRaw: a lost session is handed to the JSON client once and still throws'() {
    let probes = 0;
    const ctx = { lang: 'de', mock: null, api: { csrfToken: 't', request: async () => { probes += 1; } } };
    let err = null;
    try {
      await fetchRaw(ctx, 'GET', '/api/admin/backup', { fetch: async () => response(401, JSON.stringify({ code: 'unauthorized' }), { 'Content-Type': 'application/json' }) });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'unauthorized');
    equal(probes, 1);
    err = null;
    try {
      await fetchRaw(ctx, 'GET', '/x', { fetch: async () => { throw new TypeError('offline'); } });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'network');
  },

  async 'sheet: an extra action runs once and blocks cancel until it is done (DOM)'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { openSheet } = await import('../components/sheet.js');
    let runs = 0;
    let finish;
    const p = openSheet({
      title: 'T', content: [], onSubmit: async () => true,
      extraActions: [{ label: 'Löschen', run: () => { runs += 1; return new Promise((r) => { finish = r; }); } }],
    });
    const dialog = [...document.querySelectorAll('dialog.ui-sheet')].at(-1);
    const extra = dialog.querySelector('.is-extra');
    extra.click();
    extra.click();
    dialog.dispatchEvent(new Event('cancel', { cancelable: true }));
    dialog.querySelector('[data-cancel]').click();
    await new Promise((r) => setTimeout(r, 0));
    equal(runs, 1, 'a double tap runs the action once');
    ok(dialog.open, 'Escape and Abbrechen are ignored while the action runs');
    finish('deleted');
    equal(await p, 'deleted');
    ok(!dialog.isConnected);
  },
};
