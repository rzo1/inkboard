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
