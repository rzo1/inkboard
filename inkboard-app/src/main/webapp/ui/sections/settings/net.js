// Non-JSON GETs of the settings section (the backup download, the license texts): the api client of lib/api.js only
// answers JSON and PNG previews. Same rules as the client: session cookie, Accept-Language, no cache, errors as
// ApiError. A 401 or a forced password change is passed on to the client once, so the shell's re-login opens as for
// any other request. Works in ?mock=1 through the mock's fetch.

import { ApiError, mapError } from '../../../lib/api.js';

/**
 * GET of a non-JSON admin resource.
 * @param {object} ctx page context
 * @param {string} path '/api/admin/…'
 * @param {{accept: string, signal?: AbortSignal}} o
 * @returns {Promise<Response>} the successful response
 */
export async function fetchRaw(ctx, path, o) {
  const doFetch = ctx.mock ? ctx.mock.fetch : (u, i) => fetch(u, i);
  let res;
  try {
    res = await doFetch(path, {
      method: 'GET',
      headers: { Accept: o.accept, 'Accept-Language': ctx.lang },
      credentials: 'same-origin',
      cache: 'no-store',
      signal: o.signal,
    });
  } catch (e) {
    if (e?.name === 'AbortError') throw e;
    throw new ApiError(mapError(0, null));
  }
  if (res.ok) return res;
  let body = null;
  try {
    body = await res.json();
  } catch {
    body = null;
  }
  const err = new ApiError(mapError(res.status, body, { retryAfter: res.headers?.get?.('Retry-After') ?? null }));
  if (err.kind === 'unauthorized' || err.kind === 'password_change_required') {
    // the JSON client knows what to do (re-login sheet, password change view)
    ctx.api.request('GET', '/api/admin/about').catch(() => {});
  }
  throw err;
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
