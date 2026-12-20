// Inkboard admin API client: the ONLY place that knows server paths and JSON shapes.
// The contract is defined by the server's REST resources. If they change, adapt `paths` and the
// from*/to* functions below; the editor and PWA code only see the client-side model.
//
// Pure module: no DOM access at import time (runs under `node --test`).

export const CSRF_HEADER = 'X-CSRF-Token';

const MUTATING = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

/** Server paths. Keep every URL of the admin API here. */
export const paths = {
  session: () => '/api/admin/session',
  login: () => '/api/admin/login',
  logout: () => '/api/admin/logout',
  password: () => '/api/admin/password',
  targets: () => '/api/admin/targets',
  target: (t) => `/api/admin/targets/${enc(t)}`,
  pages: (t) => `/api/admin/targets/${enc(t)}/pages`,
  page: (t, p) => `/api/admin/targets/${enc(t)}/pages/${enc(p)}`,
  pageOrder: (t) => `/api/admin/targets/${enc(t)}/pages/order`,
  layout: (t, p) => `/api/admin/targets/${enc(t)}/pages/${enc(p)}/layout`,
  pagePreview: (t, p) => `/api/admin/targets/${enc(t)}/pages/${enc(p)}/preview.png`,
  savedWidgetPreview: (t, p, w) => `/api/admin/targets/${enc(t)}/pages/${enc(p)}/widgets/${enc(w)}/preview.png`,
  widgetPreview: (t) => `/api/admin/targets/${enc(t)}/widget-preview.png`,
  widgetTypes: () => '/api/admin/widget-types',
  playlist: (t) => `/api/admin/targets/${enc(t)}/playlist`,
  playlistCheck: (t) => `/api/admin/targets/${enc(t)}/playlist/check`,
  persons: () => '/api/admin/persons',
};

function enc(v) {
  return encodeURIComponent(String(v));
}

/** Error raised by every API call. `kind` is the stable, client-side classification. */
export class ApiError extends Error {
  constructor({ kind, status = 0, code = null, message = '', fields = {}, current = null, retryAfter = null }) {
    super(message || kind);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = status;
    this.code = code;
    this.fields = fields || {};
    this.current = current;
    this.retryAfter = retryAfter;
  }
}

/**
 * Maps an HTTP status plus (parsed) error body to an error descriptor. Pure, tested.
 * @param {number} status HTTP status, 0 for network errors
 * @param {object|null} body parsed JSON body or null
 * @param {{retryAfter?: string|null}} [extra]
 */
export function mapError(status, body, extra = {}) {
  const b = body && typeof body === 'object' ? body : {};
  const code = typeof b.code === 'string' ? b.code : (typeof b.error === 'string' ? b.error : null);
  const message = typeof b.message === 'string' ? b.message : '';
  const fields = b.fields && typeof b.fields === 'object' ? b.fields : {};
  const base = { status, code, message, fields, current: b.current ?? null };
  let kind;
  if (!status) kind = 'network';
  else if (status === 400 || status === 422 || status === 413) kind = 'validation';
  else if (status === 401) kind = 'unauthorized';
  else if (status === 403) {
    if (code === 'password_change_required') kind = 'password_change_required';
    else if (code === 'csrf_invalid' || code === 'csrf') kind = 'csrf';
    else kind = 'forbidden';
  } else if (status === 404) kind = 'not_found';
  // 409 `conflict` without `current`: the database was busy (lock timeout, deadlock), not an edit conflict; retry.
  // `limit_reached` (too many pages, targets, ...) is its own kind: it is no edit conflict and needs its own message.
  // Other 409 codes (slot_in_use, ...) are permanent and keep kind 'conflict' with their own code.
  else if (status === 409) {
    if (code === 'limit_reached') kind = 'limit_reached';
    else kind = code === 'conflict' && !Object.prototype.hasOwnProperty.call(b, 'current') ? 'busy' : 'conflict';
  }
  else if (status === 429) kind = 'rate_limited';
  else if (status === 503 && (code === 'starting' || code === 'database_unavailable' || code === 'database_timeout')) {
    kind = code;
  } else if (status >= 500) kind = 'server';
  else kind = 'unknown';
  let retryAfter = null;
  if (extra.retryAfter != null && extra.retryAfter !== '') {
    const n = Number(extra.retryAfter);
    retryAfter = Number.isFinite(n) && n >= 0 ? n : null;
  }
  return { ...base, kind, retryAfter };
}

/** i18n key for an error kind (messages in editor/messages/*.json, `error.<kind>`). */
export function errorMessageKey(err) {
  const kind = err && err.kind ? err.kind : 'unknown';
  return `error.${kind}`;
}

// ---- adapters (server JSON -> client model, client model -> server JSON) ----

const id = (v) => (v === null || v === undefined ? null : String(v));

export function fromServerSession(s) {
  return {
    authenticated: !!s.authenticated,
    username: s.username ?? null,
    passwordChangeRequired: !!s.passwordChangeRequired,
    csrfToken: s.csrfToken ?? null,
  };
}

export function fromServerTarget(t) {
  return {
    id: id(t.id),
    name: t.name ?? '',
    width: Number(t.width) || 1072,
    height: Number(t.height) || 1448,
    rotation: Number(t.rotation) || 0,
    grayLevels: Number(t.grayLevels) || 16,
    locale: t.locale ?? 'de-DE',
    timezone: t.timezone ?? 'Europe/Berlin',
    lastSeen: t.lastSeen ?? null,
    battery: t.battery ?? null,
    // the server sends the footer settings flat (`footerEnabled`, `footerCorner`); the mock nests them
    footer: t.footer
      ? { enabled: t.footer.enabled !== false, corner: t.footer.corner ?? 'bottom-right' }
      : typeof t.footerEnabled === 'boolean'
        ? { enabled: t.footerEnabled, corner: t.footerCorner ?? 'bottom-right' }
        : null,
    grid: fromServerGrid(t.grid),
  };
}

/** Server grid (G1–G3) as sent; null if missing or malformed. */
export function fromServerGrid(g) {
  if (!g || !g.content) return null;
  const n = (v) => Number(v);
  return {
    cols: n(g.cols ?? g.columns),
    rows: n(g.rows),
    content: { x: n(g.content.x) || 0, y: n(g.content.y) || 0, width: n(g.content.width), height: n(g.content.height) },
    footer: g.footer
      ? { enabled: !!g.footer.enabled, position: g.footer.position === 'top' ? 'top' : 'bottom', height: n(g.footer.height) || 0 }
      : { enabled: false, position: 'bottom', height: 0 },
  };
}

export function fromServerPage(p) {
  return { id: id(p.id), name: p.name ?? '', position: Number(p.position) || 0, widgetCount: p.widgetCount ?? null, enabled: p.enabled !== false };
}

export function fromServerWidget(w) {
  return {
    id: id(w.id),
    type: String(w.type),
    x: Number(w.x) || 0,
    y: Number(w.y) || 0,
    w: Number(w.w) || 1,
    h: Number(w.h) || 1,
    config: w.config && typeof w.config === 'object' ? structuredCloneSafe(w.config) : {},
  };
}

export function toServerWidget(w) {
  const out = { type: w.type, x: w.x, y: w.y, w: w.w, h: w.h, config: w.config || {} };
  if (w.id !== null && w.id !== undefined) out.id = w.id;
  return out;
}

export function fromServerLayout(l) {
  return {
    pageId: id(l.pageId),
    version: l.version ?? 0,
    grid: fromServerGrid(l.grid),
    widgets: Array.isArray(l.widgets) ? l.widgets.map(fromServerWidget) : [],
  };
}

export function fromServerWidgetType(t) {
  const size = (s, fb) => ({ w: Number(s?.w) || fb.w, h: Number(s?.h) || fb.h });
  const minSize = size(t.minSize, { w: 1, h: 1 });
  return {
    id: String(t.id),
    module: t.module ?? String(t.id).split('.')[0],
    name: t.name ?? { en: String(t.id) },
    description: t.description ?? null,
    minSize,
    defaultSize: size(t.defaultSize, minSize),
    maxSize: t.maxSize ? size(t.maxSize, { w: 12, h: 99 }) : null,
    configSchema: t.configSchema && Array.isArray(t.configSchema.fields) ? t.configSchema : { fields: [] },
  };
}

export function fromServerPerson(p) {
  return {
    id: id(p.id),
    name: p.name ?? '',
    shortLabel: p.shortLabel ?? '',
    marker: { tone: Number(p.marker?.tone ?? 0), style: p.marker?.style ?? 'solid' },
    sortOrder: Number(p.sortOrder) || 0,
    active: p.active !== false,
  };
}

// Playlist (core V7): per entry an optional date range (`validFrom`/`validUntil`,
// 'YYYY-MM-DD' or null), the `exclusive` flag and per window an optional `refreshMinutes` (1..30 or null). Every field
// must survive server -> editor -> server unchanged: a dropped field here is silently reset to null/false on the next save.
const dateOrNull = (v) => (typeof v === 'string' && v !== '' ? v : null);
const minutesOrNull = (v) => (v === null || v === undefined || v === '' ? null : Number(v));

function fromServerWindow(w) {
  return { start: w.start, end: w.end, days: [...(w.days || [])], refreshMinutes: minutesOrNull(w.refreshMinutes) };
}

function toServerWindow(w) {
  return { start: w.start, end: w.end, days: [...(w.days || [])], refreshMinutes: minutesOrNull(w.refreshMinutes) };
}

export function fromServerPlaylist(pl) {
  return {
    version: pl.version ?? 0,
    entries: (pl.entries || []).map((e) => ({
      pageId: id(e.pageId),
      enabled: e.enabled !== false,
      validFrom: dateOrNull(e.validFrom),
      validUntil: dateOrNull(e.validUntil),
      exclusive: e.exclusive === true,
      // read-only, computed by the server for the target's local date; never sent back
      expired: e.expired === true,
      windows: (e.windows || []).map(fromServerWindow),
    })),
  };
}

export function toServerPlaylist(pl) {
  return {
    version: pl.version,
    entries: pl.entries.map((e) => ({
      pageId: e.pageId,
      enabled: !!e.enabled,
      validFrom: dateOrNull(e.validFrom),
      validUntil: dateOrNull(e.validUntil),
      exclusive: e.exclusive === true,
      windows: (e.windows || []).map(toServerWindow),
    })),
  };
}

/** Result of the server's "what shows when" check. */
export function fromServerPlaylistCheck(r) {
  return {
    at: r.at ?? null,
    local: r.local ?? null,
    weekday: r.weekday ?? null,
    timezone: r.timezone ?? null,
    gap: !!r.gap,
    overlap: !!r.overlap,
    pageIds: (r.pageIds || []).map(String),
    fallback: !!r.fallback,
    builtin: !!r.builtin,
    exclusive: r.exclusive === true,
  };
}

function structuredCloneSafe(v) {
  return JSON.parse(JSON.stringify(v));
}

// ---- default hooks ----

/**
 * A1: validates a `next` redirect target. Only same-origin relative paths starting with exactly one `/` are accepted;
 * `//host`, `/\host`, backslashes, schemes (`javascript:`, `https:`), control characters and anything that does not
 * resolve to the same origin are rejected. Returns the safe path or `fallback`.
 *
 * Both the raw input and the NORMALIZED result are checked: URL normalization collapses dot segments, so
 * `/..//evil`, `/.//evil` or `/%2e%2e//evil` normalize to `//evil` (protocol-relative = other host).
 */
export function safeNextPath(value, fallback = '/') {
  if (typeof value !== 'string' || value.length === 0 || value.length > 2048) return fallback;
  if (value[0] !== '/' || value[1] === '/' || value.includes('\\')) return fallback;
  if (/[\u0000-\u001f\u007f]/.test(value)) return fallback;
  try {
    const base = 'http://inkboard.invalid';
    const u = new URL(value, base);
    if (u.origin !== base) return fallback;
    const result = u.pathname + u.search + u.hash;
    if (!isSafeResult(result, base)) return fallback;
    // also against the real origin when running in a page
    if (typeof location !== 'undefined' && location.origin && location.origin !== 'null' && !isSafeResult(result, location.origin)) return fallback;
    return result;
  } catch {
    return fallback;
  }
}

function isSafeResult(result, origin) {
  // `/%2f…` and `/%5c…` become `//…` / `/\…` after one more decode: reject them, sinks must never decode `next` again anyway
  if (result[0] !== '/' || result.startsWith('//') || result.includes('\\') || /^\/%(2f|5c)/i.test(result)) return false;
  const again = new URL(result, origin);
  // stable under a second resolution (no further normalization to another path/host)
  return again.origin === origin && again.pathname + again.search + again.hash === result;
}

function currentUrl() {
  if (typeof location === 'undefined') return '/';
  return safeNextPath(location.pathname + location.search + location.hash);
}

/** Default 401 hook: M1's shell owns the login screen at `/`. */
export function defaultLoginRedirect() {
  if (typeof location !== 'undefined') location.assign(`/?next=${encodeURIComponent(currentUrl())}#/login`);
}

/** Default 403 password_change_required hook. */
export function defaultPasswordChangeRedirect() {
  if (typeof location !== 'undefined') location.assign(`/?next=${encodeURIComponent(currentUrl())}#/change-password`);
}

// ---- client ----

/**
 * @param {object} opts
 * @param {string} [opts.baseUrl] prefix for all paths ('' = same origin)
 * @param {Function} [opts.fetch] fetch implementation (mock mode passes a fake)
 * @param {Function} [opts.onUnauthorized] called on 401 (default: redirect to login)
 * @param {Function} [opts.onPasswordChangeRequired] called on 403 password_change_required
 * @param {Function} [opts.createObjectURL] Blob -> URL (default URL.createObjectURL)
 * @param {Function} [opts.acceptLanguage] () => 'de' | 'en'
 */
export function createApi(opts = {}) {
  const baseUrl = opts.baseUrl ?? '';
  const doFetch = opts.fetch ?? ((...a) => globalThis.fetch(...a));
  const onUnauthorized = opts.onUnauthorized ?? defaultLoginRedirect;
  const onPasswordChangeRequired = opts.onPasswordChangeRequired ?? defaultPasswordChangeRedirect;
  const createObjectURL = opts.createObjectURL ?? ((blob) => URL.createObjectURL(blob));
  const acceptLanguage = opts.acceptLanguage ?? (() => 'de');
  let csrfToken = null;
  let previewCounter = 0;

  // `extra`: additional request headers of the caller (e.g. If-None-Match: * for a create-only PUT). They cannot
  // replace the headers this client owns (Accept, Content-Type, the CSRF token).
  async function raw(method, path, { body, query, signal, accept = 'application/json', headers: extra, retried = false, silent = false } = {}) {
    const headers = { ...safeExtraHeaders(extra), Accept: accept, 'Accept-Language': acceptLanguage() };
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    if (MUTATING.has(method)) {
      if (csrfToken === null && path !== paths.session()) await refreshSession();
      if (csrfToken) headers[CSRF_HEADER] = csrfToken;
    }
    const url = baseUrl + path + buildQuery(query);
    let res;
    try {
      res = await doFetch(url, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        credentials: 'same-origin',
        cache: 'no-store',
        signal,
      });
    } catch (e) {
      if (e && e.name === 'AbortError') throw e;
      throw new ApiError(mapError(0, null));
    }
    if (res.ok) return res;
    let parsed = null;
    try {
      parsed = await res.json();
    } catch {
      parsed = null;
    }
    const desc = mapError(res.status, parsed, { retryAfter: res.headers?.get?.('Retry-After') ?? null });
    if (desc.kind === 'csrf' && !retried) {
      await refreshSession();
      return raw(method, path, { body, query, signal, accept, headers: extra, retried: true, silent });
    }
    if (!silent) {
      if (desc.kind === 'unauthorized') onUnauthorized(desc);
      else if (desc.kind === 'password_change_required') onPasswordChangeRequired(desc);
    }
    throw new ApiError(desc);
  }

  async function json(method, path, options) {
    const res = await raw(method, path, options);
    if (res.status === 204) return null;
    const text = await res.text();
    return text ? JSON.parse(text) : null;
  }

  async function refreshSession() {
    const s = fromServerSession(await json('GET', paths.session(), { silent: true }));
    csrfToken = s.csrfToken;
    return s;
  }

  async function png(method, path, { body, query, signal } = {}) {
    previewCounter += 1;
    const res = await raw(method, path, { body, query: { ...query, v: `${Date.now()}-${previewCounter}` }, signal, accept: 'image/png' });
    const blob = await res.blob();
    return createObjectURL(blob);
  }

  return {
    /** Low level access (sections): request(method, path, {body, query, signal, headers}) -> parsed JSON or null. */
    request: json,
    get csrfToken() {
      return csrfToken;
    },

    session: refreshSession,
    async login(username, password) {
      const s = fromServerSession(await json('POST', paths.login(), { body: { username, password }, silent: true }));
      csrfToken = s.csrfToken ?? csrfToken;
      if (!s.csrfToken) await refreshSession();
      return s;
    },
    async logout() {
      await json('POST', paths.logout(), {});
      csrfToken = null;
    },

    async listTargets() {
      return (await json('GET', paths.targets())).map(fromServerTarget);
    },
    async getTarget(targetId) {
      return fromServerTarget(await json('GET', paths.target(targetId)));
    },

    async listPages(targetId) {
      return (await json('GET', paths.pages(targetId))).map(fromServerPage);
    },
    async createPage(targetId, name) {
      return fromServerPage(await json('POST', paths.pages(targetId), { body: { name } }));
    },
    async renamePage(targetId, pageId, name) {
      return fromServerPage(await json('PATCH', paths.page(targetId, pageId), { body: { name } }));
    },
    async deletePage(targetId, pageId) {
      await json('DELETE', paths.page(targetId, pageId));
    },
    async reorderPages(targetId, pageIds) {
      return (await json('PUT', paths.pageOrder(targetId), { body: { pageIds } })).map(fromServerPage);
    },

    async getLayout(targetId, pageId) {
      return fromServerLayout(await json('GET', paths.layout(targetId, pageId)));
    },
    /**
     * Throws ApiError kind 'conflict' with `.current` = server layout (client model) on 409.
     * `grid` ({cols, rows}) is the grid the layout was edited on: after a rotation the server answers 409.
     */
    async saveLayout(targetId, pageId, version, widgets, grid) {
      const body = { version, widgets: widgets.map(toServerWidget) };
      if (grid) body.grid = { cols: grid.cols, rows: grid.rows };
      try {
        return fromServerLayout(await json('PUT', paths.layout(targetId, pageId), { body }));
      } catch (e) {
        if (e instanceof ApiError && e.kind === 'conflict' && e.current) e.current = fromServerLayout(e.current);
        throw e;
      }
    },

    async listWidgetTypes() {
      return (await json('GET', paths.widgetTypes())).map(fromServerWidgetType);
    },
    async listPersons() {
      return (await json('GET', paths.persons())).map(fromServerPerson);
    },

    async getPlaylist(targetId) {
      return fromServerPlaylist(await json('GET', paths.playlist(targetId)));
    },
    async savePlaylist(targetId, playlist) {
      try {
        return fromServerPlaylist(await json('PUT', paths.playlist(targetId), { body: toServerPlaylist(playlist) }));
      } catch (e) {
        if (e instanceof ApiError && e.kind === 'conflict' && e.current) e.current = fromServerPlaylist(e.current);
        throw e;
      }
    },
    /**
     * "What shows when": the pages the target shows at `at` (wall time of the target's zone, 'YYYY-MM-DDTHH:mm'),
     * evaluated by the server with the Kindle endpoint's rules; `entries` = an unsaved playlist (optional).
     */
    async checkPlaylist(targetId, { at, entries, signal } = {}) {
      const body = { at };
      if (entries) body.entries = toServerPlaylist({ version: null, entries }).entries;
      return fromServerPlaylistCheck(await json('POST', paths.playlistCheck(targetId), { body, signal }));
    },

    /**
     * Page preview as object URL (caller revokes). With `draft` widgets it renders the unsaved state.
     * With `version`/`grid` (what the draft is based on) a stale draft answers 409 `conflict`.
     * @param {{view?: 'logical'|'device', at?: string, draft?: object[], version?: number, grid?: {cols: number, rows: number}, signal?: AbortSignal}} o
     */
    pagePreview(targetId, pageId, o = {}) {
      const query = { view: o.view ?? 'logical', at: o.at };
      if (o.draft) {
        const body = { widgets: o.draft.map(toServerWidget) };
        if (Number.isInteger(o.version)) body.version = o.version;
        if (o.grid) body.grid = { cols: o.grid.cols, rows: o.grid.rows };
        return png('POST', paths.pagePreview(targetId, pageId), { body, query, signal: o.signal });
      }
      return png('GET', paths.pagePreview(targetId, pageId), { query, signal: o.signal });
    },
    /** Preview of one (possibly unsaved) widget as object URL. */
    widgetPreview(targetId, widget, o = {}) {
      return png('POST', paths.widgetPreview(targetId), {
        body: { type: widget.type, w: widget.w, h: widget.h, config: widget.config || {} },
        query: { at: o.at },
        signal: o.signal,
      });
    },
  };
}

/** The caller's extra request headers without the ones the client owns. Pure, tested. */
export function safeExtraHeaders(extra) {
  const out = {};
  if (!extra || typeof extra !== 'object') return out;
  const owned = new Set(['accept', 'accept-language', 'content-type', CSRF_HEADER.toLowerCase()]);
  for (const [k, v] of Object.entries(extra)) {
    if (v === undefined || v === null || owned.has(String(k).toLowerCase())) continue;
    out[k] = String(v);
  }
  return out;
}

export function buildQuery(query) {
  if (!query) return '';
  const parts = [];
  for (const [k, v] of Object.entries(query)) {
    if (v === undefined || v === null || v === '') continue;
    parts.push(`${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`);
  }
  return parts.length ? `?${parts.join('&')}` : '';
}
