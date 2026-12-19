// Loads the server-rendered QR preview of a network as an object URL. The shared client (lib/api.js) returns object
// URLs only for the layout editor's preview paths, and a plain <img src> would not reach the mock backend in ?mock=1,
// so this module does the GET itself (Accept-Language, error mapping to ApiError like the client). Session errors go
// through one JSON request of the shared client so the shell reacts as for any other call (re-login sheet).
// Promotion candidate: a generic `api.png(method, path, o)` in lib/api.js (the messages section has the same need).
import { ApiError, buildQuery, mapError } from '../../../lib/api.js';

/**
 * @param {object} ctx page context (api, mock, lang)
 * @param {string} path
 * @param {{query?: object, signal?: AbortSignal, fetch?: Function, createObjectURL?: Function}} [o]
 * @returns {Promise<string>} an object URL; the caller revokes it
 */
export async function fetchPng(ctx, path, o = {}) {
  const doFetch = o.fetch ?? (ctx.mock ? ctx.mock.fetch : (...a) => globalThis.fetch(...a));
  const createObjectURL = o.createObjectURL ?? ((blob) => URL.createObjectURL(blob));
  let res;
  try {
    res = await doFetch(path + buildQuery(o.query ?? {}), {
      method: 'GET',
      headers: { Accept: 'image/png', 'Accept-Language': ctx.lang },
      credentials: 'same-origin',
      cache: 'no-store',
      signal: o.signal,
    });
  } catch (e) {
    if (e && e.name === 'AbortError') throw e;
    throw new ApiError(mapError(0, null));
  }
  if (res.ok) return createObjectURL(await res.blob());
  let parsed = null;
  try {
    parsed = await res.json();
  } catch {
    parsed = null;
  }
  const desc = mapError(res.status, parsed, { retryAfter: res.headers?.get?.('Retry-After') ?? null });
  if (desc.kind === 'unauthorized' || desc.kind === 'password_change_required') {
    ctx.api.request('GET', '/api/admin/wifi/networks').catch(() => {});
  }
  throw new ApiError(desc);
}
