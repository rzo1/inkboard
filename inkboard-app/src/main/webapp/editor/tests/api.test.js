import { equal, deepEqual, ok, rejects } from './assert.js';
import { createApi, mapError, ApiError, buildQuery, CSRF_HEADER, errorMessageKey, safeNextPath, fromServerGrid, safeExtraHeaders } from '../../lib/api.js';
import { createMockBackend, MOCK_CSRF } from '../mock-api.js';

function setup(opts = {}) {
  const backend = createMockBackend(opts);
  const calls = { unauthorized: 0, pw: 0 };
  const api = createApi({
    fetch: backend.fetch,
    onUnauthorized: () => calls.unauthorized++,
    onPasswordChangeRequired: () => calls.pw++,
    createObjectURL: () => 'blob:test',
  });
  return { backend, api, calls };
}

export const tests = {
  'mapError: status and code to kind'() {
    equal(mapError(0, null).kind, 'network');
    equal(mapError(400, { code: 'validation_failed', fields: { a: 'required' } }).kind, 'validation');
    deepEqual(mapError(422, { code: 'validation_failed', fields: { a: 'required' } }).fields, { a: 'required' });
    equal(mapError(401, { code: 'unauthorized' }).kind, 'unauthorized');
    equal(mapError(403, { code: 'password_change_required' }).kind, 'password_change_required');
    equal(mapError(403, { code: 'csrf_invalid' }).kind, 'csrf');
    equal(mapError(403, {}).kind, 'forbidden');
    equal(mapError(404, null).kind, 'not_found');
    equal(mapError(409, { code: 'conflict', current: { version: 3 } }).current.version, 3);
    equal(mapError(429, { code: 'rate_limited' }, { retryAfter: '30' }).retryAfter, 30);
    equal(mapError(500, 'not json').kind, 'server');
    equal(mapError(503, null).kind, 'server');
    equal(mapError(418, null).kind, 'unknown');
    // database conditions (M6c): a 409 without `current` is a busy database, not an edit conflict
    equal(mapError(409, { code: 'conflict', current: { version: 3 } }).kind, 'conflict');
    equal(mapError(409, { code: 'conflict', current: null }).kind, 'conflict', 'current: null (deleted) is a conflict');
    equal(mapError(409, { code: 'conflict', message: 'busy' }).kind, 'busy');
    equal(mapError(503, { code: 'starting' }).kind, 'starting');
    equal(mapError(503, { code: 'database_unavailable' }).kind, 'database_unavailable');
    equal(mapError(503, { code: 'database_timeout' }).kind, 'database_timeout');
    equal(errorMessageKey(mapError(409, { code: 'conflict' })), 'error.busy');
    // permanent 409s are not "busy": they keep kind conflict and their own code
    for (const code of ['slot_in_use', 'slot_exists', 'catalog_missing']) {
      const e = mapError(409, { code, message: 'x' });
      equal(e.kind, 'conflict', code);
      equal(e.code, code);
    }
    // a limit is no edit conflict: own kind, own message (not "changed in the meantime")
    equal(mapError(409, { code: 'limit_reached', message: 'At most 20 pages per target' }).kind, 'limit_reached');
    equal(errorMessageKey(mapError(409, { code: 'limit_reached' })), 'error.limit_reached');
    equal(mapError(403, { error: 'csrf_invalid' }).kind, 'csrf', 'accepts {error: code} too');
  },
  async 'PWA ApiError: a 409 without current is "busy" (retry), with current an edit conflict'() {
    const { ApiError: PwaError } = await import('../../js/api.js');
    equal(new PwaError(409, { code: 'conflict', message: 'x' }).code, 'busy');
    equal(new PwaError(409, { code: 'conflict', current: null }).code, 'conflict');
    equal(new PwaError(409, { code: 'conflict', current: { conflicts: [] } }).code, 'conflict');
    equal(new PwaError(503, { code: 'database_unavailable' }).code, 'database_unavailable');
    equal(new PwaError(409, { code: 'slot_in_use', message: 'x' }).code, 'slot_in_use', 'permanent 409 keeps its code');
    equal(new PwaError(409, { code: 'limit_reached', message: 'x' }).code, 'limit_reached');
  },
  'errorMessageKey'() {
    equal(errorMessageKey(new ApiError({ kind: 'conflict' })), 'error.conflict');
    equal(errorMessageKey(null), 'error.unknown');
  },
  'A1 safeNextPath accepts only same-origin relative paths'() {
    equal(safeNextPath('/editor/index.html?x=1#y'), '/editor/index.html?x=1#y');
    equal(safeNextPath('/'), '/');
    for (const bad of ['//evil.example/x', '/\\evil.example', '\\evil', 'https://evil.example/', 'javascript:alert(1)', 'JaVaScRiPt:alert(1)', 'editor', '', null, '/a\nb', '/\tx', ' /x']) {
      equal(safeNextPath(bad), '/', String(bad));
    }
    equal(safeNextPath('//evil', '/home'), '/home');
  },
  'A1 safeNextPath: dot segments and encodings never normalize into another origin (table)'() {
    const table = [
      // [input, expected]
      ['/..//evil.example', '/'],
      ['/.//evil.example', '/'],
      ['/a/..//evil.example', '/'],
      ['/a/b/../..//evil.example/x', '/'],
      ['/%2e%2e//evil.example', '/'],
      ['/%2E%2E//evil.example', '/'],
      ['/%2e//evil.example', '/'],
      ['/./%2e//evil.example', '/'],
      ['/..%2f/evil.example', '/..%2f/evil.example'], // %2f stays encoded: a same-origin path segment
      ['/../\\evil.example', '/'],
      ['/%5c%5cevil.example', '/'],
      ['/..', '/'], // normalizes to "/" itself
      ['/editor/../lib/x.js?q=//evil#//h', '/lib/x.js?q=//evil#//h'], // "//" in query/hash is harmless
      ['/a/./b', '/a/b'],
      ['/%2f%2fevil.example', '/'], // one more decode would give //evil.example
      ['/%2F/evil.example', '/'],
      ['/%2e%2E/%2fevil.example', '/'],
      ['/a/%2f/b', '/a/%2f/b'], // encoded slash deeper in the path is harmless
    ];
    for (const [input, expected] of table) {
      const r = safeNextPath(input);
      equal(r, expected, input);
      ok(!r.startsWith('//'), input);
      equal(new URL(r, 'http://inkboard.local/').origin, 'http://inkboard.local', input);
    }
  },
  'fromServerGrid keeps the server geometry as sent'() {
    deepEqual(fromServerGrid({ cols: 12, rows: 16, content: { x: 0, y: 36, width: 1072, height: 1412 }, footer: { enabled: true, position: 'top', height: 36 } }), { cols: 12, rows: 16, content: { x: 0, y: 36, width: 1072, height: 1412 }, footer: { enabled: true, position: 'top', height: 36 } });
    equal(fromServerGrid(null), null);
  },
  'buildQuery skips empty values and encodes'() {
    equal(buildQuery({ a: 1, b: undefined, c: '', d: 'x y' }), '?a=1&d=x%20y');
    equal(buildQuery({}), '');
  },
  async 'GET requests carry no CSRF header, mutating ones do'() {
    const { api, backend } = setup();
    await api.listTargets();
    const get = backend.log.find((l) => l.path === '/api/admin/targets');
    equal(get.headers[CSRF_HEADER.toLowerCase()], undefined);
    await api.createPage('t1', 'Neu');
    const post = backend.log.find((l) => l.method === 'POST');
    equal(post.headers[CSRF_HEADER.toLowerCase()], MOCK_CSRF);
    ok(backend.log.some((l) => l.path === '/api/admin/session'), 'token fetched from the session endpoint first');
  },
  async 'CSRF rejection: refresh session and retry once'() {
    const { api, backend } = setup();
    await api.session();
    backend.rejectCsrfOnce();
    const page = await api.createPage('t1', 'Retry');
    equal(page.name, 'Retry');
    equal(backend.log.filter((l) => l.method === 'POST').length, 2);
  },
  async '401 calls the login hook and throws'() {
    const { api, calls } = setup({ authenticated: false });
    const e = await rejects(() => api.listTargets());
    equal(e.kind, 'unauthorized');
    equal(calls.unauthorized, 1);
  },
  async 'session call never triggers the login hook'() {
    const { api, calls } = setup({ authenticated: false });
    const s = await api.session();
    equal(s.authenticated, false);
    equal(calls.unauthorized, 0);
  },
  async '403 password_change_required calls its hook'() {
    const { api, calls } = setup({ passwordChangeRequired: true });
    const e = await rejects(() => api.listTargets());
    equal(e.kind, 'password_change_required');
    equal(calls.pw, 1);
  },
  async 'network failure maps to kind network'() {
    const api = createApi({ fetch: async () => { throw new TypeError('Failed to fetch'); } });
    const e = await rejects(() => api.listTargets());
    ok(e instanceof ApiError);
    equal(e.kind, 'network');
    equal(e.status, 0);
  },
  async 'server error with non-JSON body'() {
    const api = createApi({ fetch: async () => new Response('<html>boom</html>', { status: 502 }) });
    const e = await rejects(() => api.listPersons());
    equal(e.kind, 'server');
    equal(e.status, 502);
  },
  async 'adapters: ids become strings, defaults filled'() {
    const api = createApi({
      fetch: async () => new Response(JSON.stringify([{ id: 7, name: 'K', width: 1072, height: 1448 }]), { status: 200 }),
    });
    const [t] = await api.listTargets();
    equal(t.id, '7');
    equal(t.rotation, 0);
    equal(t.timezone, 'Europe/Berlin');
  },
  async 'layout save: version bump and server ids for new widgets'() {
    const { api } = setup();
    const l = await api.getLayout('t1', 'pg2');
    const widgets = [...l.widgets, { id: null, type: 'core.battery', x: 0, y: 10, w: 3, h: 1, config: { showPercent: true } }];
    const saved = await api.saveLayout('t1', 'pg2', l.version, widgets);
    equal(saved.version, l.version + 1);
    equal(saved.widgets.length, 3);
    ok(saved.widgets[2].id, 'new widget got an id');
    equal(saved.widgets[2].type, 'core.battery', 'response keeps request order');
  },
  async 'layout save with stale version: conflict with current layout'() {
    const { api, backend } = setup();
    const l = await api.getLayout('t1', 'pg1');
    backend.simulateConcurrentEdit('pg1');
    const e = await rejects(() => api.saveLayout('t1', 'pg1', l.version, l.widgets));
    equal(e.kind, 'conflict');
    equal(e.status, 409);
    equal(e.current.version, l.version + 1);
    ok(Array.isArray(e.current.widgets));
    // overwrite with the current version succeeds
    const saved = await api.saveLayout('t1', 'pg1', e.current.version, l.widgets);
    equal(saved.version, l.version + 2);
  },
  async 'layout save: server validation errors carry field keys'() {
    const { api } = setup();
    const l = await api.getLayout('t1', 'pg2');
    const bad = l.widgets.map((w) => (w.type === 'mealplan.week' ? { ...w, config: { ...w.config, slots: [] } } : w));
    const e = await rejects(() => api.saveLayout('t1', 'pg2', l.version, bad));
    equal(e.kind, 'validation');
    ok(Object.keys(e.fields).some((k) => /^widgets\[1\]\.config\.slots$/.test(k)), JSON.stringify(e.fields));
  },
  async 'previews: cache-busting parameter, no-store, draft via POST'() {
    const { api, backend } = setup();
    const u1 = await api.pagePreview('t1', 'pg1');
    equal(u1, 'blob:test');
    await api.pagePreview('t1', 'pg1', { draft: [{ id: null, type: 'core.clock', x: 0, y: 0, w: 12, h: 2, config: {} }] });
    const previews = backend.log.filter((l) => l.path.endsWith('/preview.png'));
    equal(previews.length, 2);
    equal(previews[0].method, 'GET');
    equal(previews[1].method, 'POST');
    ok(previews[0].query.v && previews[1].query.v && previews[0].query.v !== previews[1].query.v, 'distinct v params');
    equal(previews[0].query.view, 'logical');
    equal(previews[1].body.widgets.length, 1);
  },
  async 'widget preview: invalid config gives a validation error'() {
    const { api } = setup();
    const e = await rejects(() => api.widgetPreview('t1', { type: 'calendar.agenda', w: 6, h: 6, config: { daysAhead: 99 } }));
    equal(e.kind, 'validation');
  },
  async 'request options: no-store and same-origin credentials'() {
    let seen = null;
    const api = createApi({ fetch: async (url, init) => { seen = { url, init }; return new Response('[]', { status: 200 }); } });
    await api.listPersons();
    equal(seen.url, '/api/admin/persons');
    equal(seen.init.cache, 'no-store');
    equal(seen.init.credentials, 'same-origin');
  },
  async 'request(): extra headers (If-None-Match) are sent, also on the CSRF retry; owned headers stay the client\'s'() {
    const seen = [];
    let csrfFailures = 1;
    const api = createApi({ fetch: async (url, init) => {
      seen.push({ url, init });
      if (url.endsWith('/api/admin/session')) return new Response(JSON.stringify({ authenticated: true, csrfToken: 'tok' }), { status: 200 });
      if (init.method === 'PUT' && csrfFailures-- > 0) return new Response(JSON.stringify({ code: 'csrf_invalid' }), { status: 403 });
      return new Response('{}', { status: 200 });
    } });
    await api.request('PUT', '/api/x', { body: { a: 1 }, headers: { 'If-None-Match': '*', 'Content-Type': 'text/plain', [CSRF_HEADER]: 'evil' } });
    const puts = seen.filter((s) => s.init.method === 'PUT');
    equal(puts.length, 2, 'retried once after the CSRF refresh');
    for (const p of puts) {
      equal(p.init.headers['If-None-Match'], '*');
      equal(p.init.headers['Content-Type'], 'application/json');
      equal(p.init.headers[CSRF_HEADER], 'tok');
    }
    deepEqual(safeExtraHeaders({ accept: 'x', 'If-Match': 3, skip: null }), { 'If-Match': '3' });
    deepEqual(safeExtraHeaders(undefined), {});
  },
};
