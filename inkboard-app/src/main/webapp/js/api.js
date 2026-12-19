// Small client for the Inkboard admin API:
// JSON, session cookie, CSRF header X-CSRF-Token on mutating requests. Errors have the body
// {code, message, fields, current}. Uses no secure-context browser APIs (plain HTTP on the LAN).
const CSRF_HEADER = 'X-CSRF-Token';
let csrfToken = null;

export class ApiError extends Error {
  constructor(status, body) {
    super(body && body.message ? body.message : `HTTP ${status}`);
    this.status = status;
    this.code = body && body.code ? body.code : 'http_' + status;
    this.fields = body && body.fields ? body.fields : {};
    this.current = body && body.current !== undefined ? body.current : null;
    if (status === 409 && this.code === 'conflict' && !(body && Object.prototype.hasOwnProperty.call(body, 'current'))) {
      // a 409 without the server's version of the data is the database being busy (lock timeout, deadlock):
      // not an edit conflict to resolve, just "please retry"
      this.code = 'busy';
    }
    this.retryAfter = null;
  }
}

export function setCsrfToken(token) {
  csrfToken = token || null;
}

let onSessionExpired = null;

/**
 * Hook called when a request is answered 401 {@code unauthorized} (the session expired or was ended elsewhere), so the
 * shell can show the login instead of leaving every section on "please log in again". Not called for a wrong password
 * at login (401 {@code invalid_credentials}).
 */
export function setSessionExpiredHandler(handler) {
  onSessionExpired = handler || null;
}

function failed(status, body) {
  const error = new ApiError(status, body);
  if (status === 401 && error.code === 'unauthorized' && onSessionExpired) {
    onSessionExpired(error);
  }
  return error;
}

/** fetch() that turns a network failure (TypeError "Failed to fetch" / "Load failed") into ApiError code 'network'. */
async function send(url, init) {
  try {
    return await fetch(url, init);
  } catch (e) {
    if (e && e.name === 'AbortError') {
      throw e;
    }
    throw new ApiError(0, {code: 'network', message: e && e.message ? e.message : 'network error'});
  }
}

async function refreshCsrf() {
  const session = await api('GET', '/admin/session');
  setCsrfToken(session.csrfToken);
}

/**
 * A binary response (preview PNGs, the backup download): {blob, headers}. Same session, CSRF and error handling as
 * api(). signal: optional AbortSignal (a newer preview replaces an older one). options.accept: the Accept header
 * (default PNG; error answers are JSON either way).
 */
export async function apiBinary(method, path, body, signal, options = {}) {
  const retried = options.retried === true;
  const headers = {'Accept': (options.accept || 'image/png') + ', application/json'};
  if (method !== 'GET') {
    if (!csrfToken) {
      await refreshCsrf();
    }
    headers[CSRF_HEADER] = csrfToken;
  }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  const response = await send('/api' + path, {
    method, headers, signal, credentials: 'same-origin', cache: 'no-store',
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  if (!response.ok) {
    let json = null;
    try {
      json = await response.json();
    } catch (e) {
      json = null;
    }
    const error = failed(response.status, json);
    if (method !== 'GET' && error.code === 'csrf_invalid' && !retried) {
      await refreshCsrf();
      return apiBinary(method, path, body, signal, {...options, retried: true});
    }
    throw error;
  }
  return {blob: await response.blob(), headers: response.headers};
}

/** {@code options.headers}: extra request headers (e.g. If-None-Match: * for create-only). */
export async function api(method, path, body, options = {}) {
  const headers = {'Accept': 'application/json', ...(options.headers || {})};
  const retried = options.retried === true;
  const mutating = method !== 'GET' && method !== 'HEAD';
  if (mutating) {
    if (!csrfToken) {
      await refreshCsrf();
    }
    headers[CSRF_HEADER] = csrfToken;
  }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  const response = await send('/api' + path, {
    method,
    headers,
    credentials: 'same-origin',
    cache: 'no-store',
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  if (response.status === 204) {
    return null;
  }
  let json = null;
  try {
    json = await response.json();
  } catch (e) {
    json = null;
  }
  if (!response.ok) {
    const error = failed(response.status, json);
    error.retryAfter = response.headers.get('Retry-After');
    if (mutating && error.code === 'csrf_invalid' && !retried) {
      // the session changed (e.g. logged in elsewhere): fetch the current token and retry once
      await refreshCsrf();
      return api(method, path, body, {...options, retried: true});
    }
    throw error;
  }
  return json;
}

/**
 * Uploads one file as the raw request body (no multipart; the server sniffs the content, the Content-Type only has to
 * be image/* or application/octet-stream). Same session, CSRF and error handling as api(); returns the JSON answer.
 */
export async function apiUpload(path, file, options = {}) {
  const retried = options.retried === true;
  if (!csrfToken) {
    await refreshCsrf();
  }
  const type = file && file.type && /^image\//.test(file.type) ? file.type : 'application/octet-stream';
  const response = await send('/api' + path, {
    method: 'POST', credentials: 'same-origin', cache: 'no-store', signal: options.signal,
    headers: {'Accept': 'application/json', 'Content-Type': type, [CSRF_HEADER]: csrfToken},
    body: file
  });
  let json = null;
  try {
    json = await response.json();
  } catch (e) {
    json = null;
  }
  if (!response.ok) {
    const error = failed(response.status, json);
    error.retryAfter = response.headers.get('Retry-After');
    if (error.code === 'csrf_invalid' && !retried) {
      await refreshCsrf();
      return apiUpload(path, file, {...options, retried: true});
    }
    throw error;
  }
  return json;
}
