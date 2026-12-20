// On-demand stylesheets of the sections (sections/<id>.css), and the error a failed section load shows.

import { ApiError } from '../../lib/api.js';

/**
 * A loader for section stylesheets: one <link> per section, loaded once. A stylesheet that fails to load (network
 * gone while a section opens for the first time) is NOT cached: its <link> is removed and the promise rejects, so
 * "Erneut versuchen" or the next visit loads it again. Caching the failure would leave the section unstyled until
 * a full reload, and a home-screen web clip has no reload button.
 * A slow stylesheet does not block the page longer than `timeoutMs` (the page renders, the CSS applies later).
 * @param {{doc?: Document, href: (id: string) => string, timeoutMs?: number}} o
 * @returns {(id: string) => Promise<void>}
 */
export function createSectionCssLoader({ doc = document, href, timeoutMs = 3000 }) {
  const loaded = new Map();
  return function load(id) {
    const cached = loaded.get(id);
    if (cached) return cached;
    const p = new Promise((resolve, reject) => {
      let settled = false;
      const link = doc.createElement('link');
      link.rel = 'stylesheet';
      link.href = href(id);
      link.dataset.sectionCss = id;
      link.addEventListener('load', () => {
        settled = true;
        resolve();
      });
      link.addEventListener('error', () => {
        console.error(`section css ${id} failed to load`);
        if (loaded.get(id) === p) loaded.delete(id);
        link.remove();
        if (!settled) {
          settled = true;
          reject(new TypeError(`Failed to fetch section stylesheet ${id}`));
        }
      });
      setTimeout(() => {
        if (!settled) {
          settled = true;
          resolve();
        }
      }, timeoutMs);
      doc.head.append(link);
    });
    loaded.set(id, p);
    return p;
  };
}

/**
 * The error a section shows when its code, stylesheet or messages could not be loaded: a fetch failure (offline,
 * server gone, an HTTP error of the message file; a TypeError from import() / fetch / the loader above) becomes the API client's network error, so the
 * page says "Keine Verbindung zum Server" instead of "Unerwarteter Fehler". Other errors stay as they are.
 */
export function sectionLoadError(err) {
  if (err && !err.kind && (err instanceof TypeError || err.loadFailure === true)) return new ApiError({ kind: 'network', message: err.message });
  return err;
}

/** Name of the meta element and the response header with the build id of the served pages (ModuleVersions.java). */
export const BUILD_META = 'inkboard-build';
export const BUILD_HEADER = 'X-Inkboard-Build';

/**
 * Is a newer release of the web app served than the one this page runs? Compares the build id of this document
 * (`<meta name="inkboard-build">`, injected by the server) with the one of a fresh HEAD request for `/`. False when
 * either is unknown (mock mode, the static test server, offline) or the request fails or takes longer than
 * `timeoutMs`.
 * @param {{doc?: Document, fetch?: Function, timeoutMs?: number}} [o]
 */
export async function newVersionAvailable(o = {}) {
  const doc = o.doc ?? (typeof document === 'undefined' ? null : document);
  const current = doc?.querySelector?.(`meta[name="${BUILD_META}"]`)?.getAttribute('content');
  const doFetch = o.fetch ?? (typeof fetch === 'function' ? fetch : null);
  if (!current || !doFetch) return false;
  const controller = typeof AbortController === 'function' ? new AbortController() : null;
  const timer = setTimeout(() => controller?.abort(), o.timeoutMs ?? 4000);
  try {
    const res = await doFetch('/', { method: 'HEAD', cache: 'no-store', credentials: 'same-origin', signal: controller?.signal });
    const latest = res?.headers?.get?.(BUILD_HEADER);
    return !!latest && latest !== current;
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * sectionLoadError plus the "new version" case (kind `outdated`, shown with a reload button):
 * - a SyntaxError of import() means the modules of the page do not fit together (an export one module imports is
 *   missing in the copy the browser has: production bug 2026-12-20, Safari reused a stale module across a deploy).
 *   Only loading the page again helps;
 * - a failed fetch while the server already serves another build: the page belongs to an older release (the server
 *   answers 404 to module URLs of an older release).
 * Everything else as sectionLoadError.
 * @param {unknown} err
 * @param {{doc?: Document, fetch?: Function, timeoutMs?: number}} [o]
 */
export async function sectionLoadFailure(err, o = {}) {
  if (err && !err.kind && err instanceof SyntaxError) return new ApiError({ kind: 'outdated', message: err.message });
  const mapped = sectionLoadError(err);
  if (mapped?.kind === 'network' && (await newVersionAvailable(o))) return new ApiError({ kind: 'outdated', message: mapped.message });
  return mapped;
}
