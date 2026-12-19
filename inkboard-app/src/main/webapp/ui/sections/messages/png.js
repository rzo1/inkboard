// PNG requests of the section "Nachrichten": the server-rendered previews of a saved message (list thumbnails) and of
// a draft (editor). The shared client (lib/api.js) returns object URLs only for the layout editor's paths and drops
// the response headers, but the draft preview reports characters the Kindle font lacks in its headers. So this module
// does the same request as the client (CSRF header with one retry, Accept-Language, error mapping to ApiError) and
// keeps the headers. In ?mock=1 it uses the mock's fetch. Promotion candidate: a generic `api.png(method, path, o)`
// that returns {url, headers}.
import { ApiError, CSRF_HEADER, buildQuery, mapError } from '../../../lib/api.js';

const MUTATING = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);
let counter = 0;

/**
 * @param {object} ctx page context (api, mock, lang)
 * @param {string} method
 * @param {string} path
 * @param {{body?: object, query?: object, signal?: AbortSignal}} [o]
 * @returns {Promise<{url: string, headers: Headers}>} an object URL (the caller revokes it) and the response headers
 */
export async function fetchPng(ctx, method, path, o = {}) {
  const doFetch = ctx.mock ? ctx.mock.fetch : (...a) => globalThis.fetch(...a);
  counter += 1;
  const query = { ...(o.query ?? {}), v: `${Date.now()}-${counter}` };
  for (let attempt = 0; ; attempt += 1) {
    const headers = { Accept: 'image/png', 'Accept-Language': ctx.lang };
    if (o.body !== undefined) headers['Content-Type'] = 'application/json';
    if (MUTATING.has(method)) {
      if (!ctx.api.csrfToken) await ctx.api.session();
      if (ctx.api.csrfToken) headers[CSRF_HEADER] = ctx.api.csrfToken;
    }
    let res;
    try {
      res = await doFetch(path + buildQuery(query), {
        method,
        headers,
        body: o.body === undefined ? undefined : JSON.stringify(o.body),
        credentials: 'same-origin',
        cache: 'no-store',
        signal: o.signal,
      });
    } catch (e) {
      if (e && e.name === 'AbortError') throw e;
      throw new ApiError(mapError(0, null));
    }
    if (res.ok) {
      const blob = await res.blob();
      return { url: URL.createObjectURL(blob), headers: res.headers };
    }
    let parsed = null;
    try {
      parsed = await res.json();
    } catch {
      parsed = null;
    }
    const desc = mapError(res.status, parsed, { retryAfter: res.headers?.get?.('Retry-After') ?? null });
    if (desc.kind === 'csrf' && attempt === 0) {
      await ctx.api.session();
      continue;
    }
    if (desc.kind === 'unauthorized' || desc.kind === 'password_change_required') {
      // the shared client owns the session handling (re-login sheet, forced password change): one JSON request
      // through it lets the shell react exactly as for any other call
      ctx.api.request('GET', '/api/admin/messages/tags').catch(() => {});
    }
    throw new ApiError(desc);
  }
}
