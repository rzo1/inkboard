// Mock mode (`/ui/?mock=1`), for screenshots and development without a server: a fake `fetch` for lib/api.js.
// It wraps the layout editor's in-memory backend (editor/mock-api.js: session, targets, pages, layouts, playlists,
// persons, widget types, previews) and lets every section add its own endpoints in ui/mock/<id>.js:
//
//   export default function install(mock) {
//     const items = mock.state.todos = [...];
//     mock.route('GET', '/api/admin/todos', () => items);
//     mock.route('POST', '/api/admin/todos', ({ body }) => { … return mock.json(201, created); });
//     mock.route('DELETE', '/api/admin/todos/:id', ({ params }) => null);   // null -> 204
//   }
//
// Query flags: auth=0 (signed out; password "admin"), pwchange=1 (forced password change), fresh=1 (empty
// installation: sections should seed nothing), now=<ISO instant> (clock; default Sat 19.12.2026 07:42 Berlin),
// latency=<ms>, fail=<status> (every extension route answers that status). Synthetic data only.

import { createMockBackend, MOCK_CSRF } from '../../editor/mock-api.js';
import { SECTIONS } from '../sections/index.js';
import { matchPattern } from './router.js';

export const DEMO_NOW = '2026-12-19T07:42:00+01:00';
export const DEMO_TIME_ZONE = 'Europe/Berlin';

/** Identity of a route for the duplicate check: param names do not matter (':id' and ':targetId' are the same). */
export function routeKey(method, segments) {
  return `${method} /${segments.map((x) => (x.startsWith(':') ? ':' : x)).join('/')}`;
}

function json(status, body, headers = {}) {
  return new Response(body === null || body === undefined ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } });
}

/**
 * @param {object} [o]
 * @param {URLSearchParams} [o.params] flags (see module comment)
 * @param {boolean} [o.loadExtensions] import ui/mock/<id>.js of every section (default true)
 */
export async function createUiMock(o = {}) {
  const params = o.params ?? new URLSearchParams();
  const nowParam = params.get('now');
  const fixed = new Date(nowParam || DEMO_NOW);
  const nowDate = Number.isNaN(fixed.getTime()) ? new Date(DEMO_NOW) : fixed;
  const now = () => new Date(nowDate.getTime());
  const backend = createMockBackend({
    authenticated: params.get('auth') !== '0',
    passwordChangeRequired: params.get('pwchange') === '1',
    now,
  });
  const session = backend.session;
  let password = params.get('pwchange') === '1' ? 'bootstrap' : 'admin';
  const latency = Number(params.get('latency') || 0);
  const failStatus = Number(params.get('fail') || 0);
  const routes = [];
  let logins = 0;
  /** The section whose ui/mock/<id>.js is being installed (owner of the routes it registers). */
  let owner;

  const mock = {
    /** Shared state of all extensions (a section stores its data under its id). */
    state: {},
    /** The editor's backend (state.targets, state.persons, state.pages, …). */
    backend,
    session,
    now,
    timeZone: DEMO_TIME_ZONE,
    /** Empty installation (?fresh=1). */
    fresh: params.get('fresh') === '1',
    params,
    json,
    /** An error answer like the server's ApiError JSON. */
    error: (status, code, extra = {}) => json(status, { code, message: code, ...extra }),
    /** Persons of the editor mock (Anna, Ben, Clara, Opa Karl). */
    get persons() {
      return backend.state.persons;
    },
    /** Targets of the editor mock (Küche, Flur). */
    get targets() {
      return backend.state.targets;
    },
    /**
     * Registers an endpoint. `path` is matched segment-wise (':name' captures). The handler gets
     * {method, path, params, query, body, headers} and returns a Response, a plain value (200 JSON) or null (204).
     * Auth, CSRF and the forced password change are checked like on the server before the handler runs.
     * Every method + path belongs to exactly one section: registering one that another section (or the same one)
     * already registered throws, so one section's mock can never silently shadow another's. A section that needs
     * another section's data reads it from `mock.state.<id>` instead of mocking that section's endpoints.
     */
    route(method, path, handler) {
      const m = method.toUpperCase();
      const segments = path.split('/').filter(Boolean);
      const key = routeKey(m, segments);
      const clash = routes.find((r) => r.key === key);
      if (clash) throw new Error(`mock route ${m} ${path} of '${owner ?? 'core'}' is already registered by '${clash.owner ?? 'core'}' (${clash.method} /${clash.pattern})`);
      routes.push({ method: m, segments, pattern: segments.join('/'), key, owner, handler });
    },
    /** The registered routes ({method, pattern, owner}), read-only copies. */
    get routes() {
      return routes.map(({ method: m, pattern, owner: o }) => ({ method: m, pattern, owner: o }));
    },
    /** Owner of a registered route ('wifi', …), or undefined (for tests and the duplicate check). */
    ownerOf(method, path) {
      return routes.find((r) => r.key === routeKey(method.toUpperCase(), path.split('/').filter(Boolean)))?.owner;
    },
    /** Requests seen so far (method, path, query, body). */
    log: backend.log,
  };

  async function own(method, path, query, body, headers) {
    // core endpoints the editor mock does not have (or has with a fixed password)
    if (path === '/api/admin/login' && method === 'POST') {
      if (body?.password !== password) return mock.error(401, 'invalid_credentials');
      session.authenticated = true;
      logins += 1;
      session.csrfToken = `${MOCK_CSRF}-ui-${logins}`;
      return json(200, session);
    }
    if (path === '/api/admin/logout' && method === 'POST') {
      session.authenticated = false;
      return new Response(null, { status: 204 });
    }
    if (path === '/api/admin/password' && method === 'POST') {
      if (!session.authenticated) return mock.error(401, 'unauthorized');
      if (headers['x-csrf-token'] !== session.csrfToken) return mock.error(403, 'csrf_invalid');
      if (body?.currentPassword !== password) return mock.error(400, 'validation_failed', { fields: { currentPassword: 'invalid_credentials' } });
      const next = String(body?.newPassword ?? '');
      if ([...next].length < 8 || !next.trim()) return mock.error(400, 'validation_failed', { fields: { newPassword: 'password_too_short' } });
      if (next === password) return mock.error(400, 'validation_failed', { fields: { newPassword: 'password_unchanged' } });
      password = next;
      session.passwordChangeRequired = false;
      return json(200, session);
    }
    const segs = path.split('/').filter(Boolean);
    for (const r of routes) {
      if (r.method !== method) continue;
      const p = matchPattern(r.pattern, segs);
      if (!p) continue;
      if (!session.authenticated) return mock.error(401, 'unauthorized');
      if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(method) && headers['x-csrf-token'] !== session.csrfToken) return mock.error(403, 'csrf_invalid');
      if (session.passwordChangeRequired) return mock.error(403, 'password_change_required');
      if (failStatus) return mock.error(failStatus, failStatus === 503 ? 'starting' : 'server_error');
      const r2 = await r.handler({ method, path, params: p, query, body, headers });
      if (r2 instanceof Response) return r2;
      if (r2 === null || r2 === undefined) return new Response(null, { status: 204 });
      return json(200, r2);
    }
    return null;
  }

  async function fetchImpl(input, init = {}) {
    const url = new URL(typeof input === 'string' ? input : input.url, 'http://mock.local');
    const method = (init.method || 'GET').toUpperCase();
    const headers = {};
    for (const [k, v] of Object.entries(init.headers || {})) headers[k.toLowerCase()] = v;
    let body;
    if (typeof init.body === 'string' && init.body) {
      try {
        body = JSON.parse(init.body);
      } catch {
        body = init.body;
      }
    } else body = init.body;
    const query = Object.fromEntries(url.searchParams.entries());
    if (latency) await new Promise((r) => setTimeout(r, latency));
    if (init.signal?.aborted) throw new DOMException('aborted', 'AbortError');
    const r = await own(method, url.pathname, query, body, headers);
    if (r) {
      backend.log.push({ method, path: url.pathname, query, headers, body });
      return r;
    }
    return backend.fetch(input, init);
  }
  mock.fetch = fetchImpl;

  if (o.loadExtensions !== false) {
    for (const s of SECTIONS) {
      const mod = await import(new URL(`../mock/${s.id}.js`, import.meta.url).href);
      owner = s.id;
      try {
        if (typeof mod.default === 'function') await mod.default(mock);
      } finally {
        owner = undefined;
      }
    }
  }
  return mock;
}
