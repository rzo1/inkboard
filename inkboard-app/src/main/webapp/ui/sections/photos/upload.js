// Photo uploads of the section "Fotos": one file per request (raw body, as the server wants it), one after the
// other (the server decodes one photo at a time and answers 503 busy meanwhile; the queue then waits as told by
// Retry-After and sends again). The queue lives as long as the app, not the page: going to a photo's detail while
// five photos are uploading does not stop them; the page only subscribes to its state while it is shown.
//
// The transport is injected: XMLHttpRequest on the real server (upload progress events; no secure context needed),
// the mock's fetch in ?mock=1. Both send the CSRF header like lib/api.js.

import { ApiError, mapError, CSRF_HEADER } from '../../../lib/api.js';
import { looksLikeImage, tooLarge, retryable, retryDelay, paths, sleep as abortableSleep } from './model.js';

let seq = 0;

/**
 * @param {object} o
 * @param {(file: File, o: {onProgress: (fraction: number) => void, signal: AbortSignal}) => Promise<object>} o.send
 *        uploads one file, resolves with the created photo, rejects with an ApiError
 * @param {(ms: number, signal: AbortSignal) => Promise<void>} [o.sleep]
 */
export function createUploadQueue(o) {
  const sleep = o.sleep ?? abortableSleep;
  /** @type {Array<{id: number, file: File, name: string, status: string, progress: number, attempt: number, error: object|null, photo: object|null, wait: number}>} */
  let items = [];
  const listeners = new Set();
  const finished = new Set();
  let running = false;
  let controller = new AbortController();

  const snapshot = () => {
    const done = items.filter((i) => i.status === 'done').length;
    const failed = items.filter((i) => i.status === 'failed').length;
    const current = items.find((i) => i.status === 'sending' || i.status === 'waiting-retry') ?? null;
    return {
      items: items.map((i) => ({ ...i })),
      total: items.length,
      done,
      failed,
      /** Position (1-based) of the file being sent. */
      position: current ? items.indexOf(current) + 1 : done + failed,
      current: current ? { ...current } : null,
      running,
    };
  };
  const emit = () => {
    const s = snapshot();
    for (const fn of listeners) fn(s);
  };

  async function run() {
    if (running) return;
    running = true;
    const signal = controller.signal;
    emit();
    try {
      for (;;) {
        const item = items.find((i) => i.status === 'queued');
        if (!item || signal.aborted) break;
        await process(item, signal);
        emit();
      }
    } finally {
      running = false;
      const s = snapshot();
      emit();
      if (!signal.aborted) for (const fn of finished) fn(s);
    }
  }

  async function process(item, signal) {
    item.error = null;
    if (!looksLikeImage(item.file)) {
      item.status = 'failed';
      item.error = { kind: 'validation', code: 'unsupported_format' };
      return;
    }
    if (tooLarge(item.file, item.maxUploadMb)) {
      item.status = 'failed';
      item.error = { kind: 'validation', code: 'too_large' };
      return;
    }
    for (;;) {
      // "Stopp" during a Retry-After wait (or between files): never start another request with a dead signal
      if (signal.aborted) {
        item.status = 'failed';
        item.error = { kind: 'aborted' };
        return;
      }
      item.attempt += 1;
      item.status = 'sending';
      item.progress = 0;
      emit();
      try {
        item.photo = await o.send(item.file, {
          signal,
          onProgress: (fraction) => {
            item.progress = Math.max(0, Math.min(1, fraction));
            emit();
          },
        });
        item.progress = 1;
        item.status = 'done';
        return;
      } catch (err) {
        if (signal.aborted || err?.name === 'AbortError') {
          item.status = 'failed';
          item.error = { kind: 'aborted' };
          return;
        }
        if (retryable(err, item.attempt)) {
          item.status = 'waiting-retry';
          item.wait = retryDelay(err);
          emit();
          await sleep(item.wait * 1000, signal);
          continue;
        }
        item.status = 'failed';
        item.error = err;
        return;
      }
    }
  }

  return {
    /**
     * Queues files and starts sending.
     * @param {File[]} files
     * @param {{maxUploadMb?: number}} [limits]
     */
    add(files, limits = {}) {
      // a finished batch is replaced by the new one; a running batch grows
      if (!running) items = items.filter((i) => i.status !== 'done' && i.status !== 'failed');
      for (const file of files) {
        seq += 1;
        items.push({ id: seq, file, name: file.name || '', status: 'queued', progress: 0, attempt: 0, error: null, photo: null, wait: 0, maxUploadMb: limits.maxUploadMb });
      }
      emit();
      return run();
    },
    /** Sends a failed file again. */
    retry(id) {
      const item = items.find((i) => i.id === id && i.status === 'failed');
      if (!item) return Promise.resolve();
      item.status = 'queued';
      item.attempt = 0;
      item.error = null;
      emit();
      return run();
    },
    /** Forgets the finished and failed files (the progress card disappears). */
    clear() {
      items = items.filter((i) => !['done', 'failed'].includes(i.status));
      emit();
    },
    /** Stops sending (the file in flight is aborted, the rest is dropped). */
    abort() {
      controller.abort();
      controller = new AbortController();
      items = items.filter((i) => i.status === 'done' || i.status === 'failed');
      emit();
    },
    state: snapshot,
    /** Calls `fn(state)` on every change; returns the unsubscribe function. */
    subscribe(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
    /** Calls `fn(state)` when a batch ends; returns the unsubscribe function. */
    onFinished(fn) {
      finished.add(fn);
      return () => finished.delete(fn);
    },
  };
}

/** The CSRF token of the session (fetched once if the client has none yet). */
async function csrf(api) {
  if (api.csrfToken) return api.csrfToken;
  const s = await api.session();
  return s?.csrfToken ?? '';
}

function contentType(file) {
  return file && /^image\//.test(file.type || '') ? file.type : 'application/octet-stream';
}

function parse(text) {
  try {
    return text ? JSON.parse(text) : null;
  } catch {
    return null;
  }
}

/**
 * A 401 of an upload: one ordinary API call lets the app notice the expired session (it shows the re-login sheet),
 * since the upload does not go through lib/api.js.
 */
function noticeSession(api, err) {
  if (err.kind === 'unauthorized' || err.kind === 'password_change_required') api.request('GET', paths.settings()).catch(() => {});
}

/**
 * Deadline of one upload: 2 minutes plus 4 s per MiB (a 100 MiB file over a slow 256 KiB/s link still fits; a stalled
 * server is noticed after minutes, not never).
 */
export function uploadTimeoutMs(file) {
  return 120_000 + Math.ceil((Number(file?.size) || 0) / (1024 * 1024)) * 4_000;
}

/**
 * Upload over XMLHttpRequest (real server): progress events of the request body, the CSRF header, one retry with
 * a fresh token on 403 csrf_invalid.
 * @param {object} api lib/api.js client
 * @param {() => XMLHttpRequest} [createXhr]
 */
export function xhrSender(api, createXhr = () => new XMLHttpRequest()) {
  const once = (file, token, { onProgress, signal }) => new Promise((resolve, reject) => {
    // an 'abort' listener added to an already aborted signal never fires: refuse before anything is sent
    if (signal?.aborted) {
      reject(new DOMException('aborted', 'AbortError'));
      return;
    }
    const xhr = createXhr();
    xhr.open('POST', paths.photos());
    xhr.setRequestHeader('Accept', 'application/json');
    xhr.setRequestHeader('Content-Type', contentType(file));
    xhr.setRequestHeader(CSRF_HEADER, token);
    xhr.withCredentials = true;
    // one deadline over the whole exchange (body upload and answer); a stalled server ends as a network error with
    // the manual retry instead of "Foto n von m" forever
    xhr.timeout = uploadTimeoutMs(file);
    if (xhr.upload) {
      xhr.upload.onprogress = (e) => {
        if (e.lengthComputable && e.total > 0) onProgress(e.loaded / e.total);
      };
    }
    const onAbort = () => xhr.abort();
    signal?.addEventListener('abort', onAbort, { once: true });
    xhr.onload = () => {
      signal?.removeEventListener('abort', onAbort);
      const body = parse(xhr.responseText);
      if (xhr.status >= 200 && xhr.status < 300) resolve(body);
      else reject(new ApiError(mapError(xhr.status, body, { retryAfter: xhr.getResponseHeader('Retry-After') })));
    };
    xhr.onerror = () => {
      signal?.removeEventListener('abort', onAbort);
      reject(new ApiError(mapError(0, null)));
    };
    xhr.ontimeout = () => {
      signal?.removeEventListener('abort', onAbort);
      reject(new ApiError(mapError(0, null)));
    };
    xhr.onabort = () => {
      signal?.removeEventListener('abort', onAbort);
      reject(new DOMException('aborted', 'AbortError'));
    };
    xhr.send(file);
  });
  return async (file, o) => {
    try {
      return await once(file, await csrf(api), o);
    } catch (err) {
      if (err?.kind === 'csrf') {
        const s = await api.session();
        return once(file, s?.csrfToken ?? '', o);
      }
      if (err?.kind) noticeSession(api, err);
      throw err;
    }
  };
}

/**
 * Upload through a fetch function (the mock in ?mock=1; also works against the server, without progress events).
 * Reports 0.5 when the request starts and 1 when it is done.
 */
export function fetchSender(api, fetchFn) {
  const once = async (file, token, { onProgress, signal }) => {
    if (signal?.aborted) throw new DOMException('aborted', 'AbortError');
    onProgress(0.5);
    let res;
    try {
      res = await fetchFn(paths.photos(), {
        method: 'POST', body: file, signal, credentials: 'same-origin', cache: 'no-store',
        headers: { Accept: 'application/json', 'Content-Type': contentType(file), [CSRF_HEADER]: token },
      });
    } catch (e) {
      if (e?.name === 'AbortError') throw e;
      throw new ApiError(mapError(0, null));
    }
    const body = parse(await res.text());
    if (!res.ok) throw new ApiError(mapError(res.status, body, { retryAfter: res.headers?.get?.('Retry-After') ?? null }));
    onProgress(1);
    return body;
  };
  return async (file, o) => {
    try {
      return await once(file, await csrf(api), o);
    } catch (err) {
      if (err?.kind === 'csrf') {
        const s = await api.session();
        return once(file, s?.csrfToken ?? '', o);
      }
      if (err?.kind) noticeSession(api, err);
      throw err;
    }
  };
}

let shared = null;

/**
 * The app-wide upload queue (created on first use with the transport of this app: the mock's fetch in ?mock=1,
 * XMLHttpRequest otherwise).
 */
export function uploadQueue(ctx) {
  if (!shared) {
    const send = ctx.mock ? fetchSender(ctx.api, ctx.mock.fetch) : xhrSender(ctx.api);
    shared = createUploadQueue({ send });
  }
  return shared;
}
