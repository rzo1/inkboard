// Non-JSON requests of the admin UI: PNG previews (messages, WLAN QR codes), downloads (backup, kindle-dash files) and
// plain texts (license documents). The shared client (lib/api.js) answers JSON, and object URLs only for the layout
// editor's preview paths, and it drops the response headers. These helpers make the same request as the client:
// session cookie, Accept-Language, no cache, CSRF header on mutating requests (with one retry after a stale token),
// errors as ApiError (mapError). A 401 or a forced password change is handed to the client once (one JSON request),
// so the shell's re-login or password view opens exactly as for any other call. In ?mock=1 they use the mock's fetch.
// No secure-context API: downloads go through a Blob and an object URL.

import { ApiError, CSRF_HEADER, buildQuery, mapError } from '../../lib/api.js';

const MUTATING = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);
/** A cheap authenticated JSON GET: lets the shared client run its session handling (re-login sheet, password view). */
const SESSION_PROBE = '/api/admin/about';

/**
 * A non-JSON request; resolves with the successful Response.
 * @param {object} ctx page context (api, mock, lang, signal)
 * @param {string} method
 * @param {string} path '/api/admin/…'
 * @param {{accept?: string, body?: any, query?: object, signal?: AbortSignal, fetch?: Function}} [o]
 * @returns {Promise<Response>}
 */
export async function fetchRaw(ctx, method, path, o = {}) {
  const doFetch = o.fetch ?? (ctx.mock ? ctx.mock.fetch : (...a) => globalThis.fetch(...a));
  for (let attempt = 0; ; attempt += 1) {
    const headers = { Accept: o.accept ?? '*/*', 'Accept-Language': ctx.lang };
    if (o.body !== undefined) headers['Content-Type'] = 'application/json';
    if (MUTATING.has(method)) {
      if (!ctx.api.csrfToken && typeof ctx.api.session === 'function') await ctx.api.session();
      if (ctx.api.csrfToken) headers[CSRF_HEADER] = ctx.api.csrfToken;
    }
    let res;
    try {
      res = await doFetch(path + buildQuery(o.query ?? {}), {
        method,
        headers,
        body: o.body === undefined ? undefined : JSON.stringify(o.body),
        credentials: 'same-origin',
        cache: 'no-store',
        signal: o.signal ?? ctx.signal,
      });
    } catch (e) {
      if (e?.name === 'AbortError') throw e;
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
    if (desc.kind === 'csrf' && attempt === 0 && typeof ctx.api.session === 'function') {
      await ctx.api.session();
      continue;
    }
    if (desc.kind === 'unauthorized' || desc.kind === 'password_change_required') {
      ctx.api.request('GET', SESSION_PROBE).catch(() => {});
    }
    throw new ApiError(desc);
  }
}

let counter = 0;

/**
 * A server-rendered PNG as an object URL (the caller revokes it) plus the response headers (the message preview
 * reports unsupported characters in them). A cache-busting `v` parameter is added.
 * @param {object} ctx page context
 * @param {string} method 'GET' or 'POST' (a draft preview)
 * @param {string} path
 * @param {{body?: any, query?: object, signal?: AbortSignal, fetch?: Function, createObjectURL?: Function}} [o]
 * @returns {Promise<{url: string, headers: Headers}>}
 */
export async function fetchPng(ctx, method, path, o = {}) {
  counter += 1;
  const res = await fetchRaw(ctx, method, path, { ...o, accept: 'image/png', query: { ...(o.query ?? {}), v: `${Date.now()}-${counter}` } });
  const createObjectURL = o.createObjectURL ?? ((blob) => URL.createObjectURL(blob));
  return { url: createObjectURL(await res.blob()), headers: res.headers };
}

/** Saves a blob under `name` through an object URL (works over plain HTTP, no secure-context API). */
export function saveBlob(blob, name, doc = document) {
  const url = URL.createObjectURL(blob);
  const link = doc.createElement('a');
  link.href = url;
  link.download = name;
  link.hidden = true;
  doc.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}
