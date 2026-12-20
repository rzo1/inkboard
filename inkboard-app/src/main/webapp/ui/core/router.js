// Hash router of the admin UI: '#/<route>[/<sub/path>][?query]'. The first segment selects a core page (login-free
// pages of the shell such as 'more' and 'account') or a section of the registry (ui/sections/index.js); the rest is
// matched against the section's own route patterns ('' , ':id', 'subs/:subId', …).
//
// The pure functions are unit tested under node (ui/tests/router.test.js); `createRouter` binds them to the window.

/** Splits a hash into path segments and query: '#/devices/t1?tab=x' -> {path: 'devices/t1', segments, query}. */
export function parseHash(hash) {
  const raw = String(hash ?? '').replace(/^#\/?/, '');
  const q = raw.indexOf('?');
  const pathPart = q < 0 ? raw : raw.slice(0, q);
  const queryPart = q < 0 ? '' : raw.slice(q + 1);
  const segments = pathPart.split('/').filter((s) => s !== '').map(safeDecode);
  return { path: segments.join('/'), segments, query: new URLSearchParams(queryPart) };
}

function safeDecode(s) {
  try {
    return decodeURIComponent(s);
  } catch {
    return s;
  }
}

/** Builds a hash from segments (each encoded) and an optional query object/URLSearchParams. */
export function buildHash(segments, query) {
  const path = segments.filter((s) => s !== null && s !== undefined && s !== '').map((s) => encodeURIComponent(String(s))).join('/');
  let qs = '';
  if (query) {
    const p = query instanceof URLSearchParams ? query : new URLSearchParams(Object.entries(query).filter(([, v]) => v !== undefined && v !== null && v !== ''));
    qs = p.toString();
  }
  return `#/${path}${qs ? `?${qs}` : ''}`;
}

/**
 * Matches route segments against a pattern ('' | 'a/:b' | ':id/edit'). Returns the params object or null.
 * Static parts must be equal; ':name' captures one (non-empty) segment.
 */
export function matchPattern(pattern, segments) {
  const parts = String(pattern).split('/').filter((s) => s !== '');
  if (parts.length !== segments.length) return null;
  const params = {};
  for (let i = 0; i < parts.length; i++) {
    if (parts[i].startsWith(':')) params[parts[i].slice(1)] = segments[i];
    else if (parts[i] !== segments[i]) return null;
  }
  return params;
}

/**
 * Picks the handler of a routes map ({pattern: handler}) for the sub segments. Static patterns win over params when
 * both match ('new' before ':id'), then the order of the map.
 * @returns {{pattern: string, params: object, handler: any} | null}
 */
export function matchRoutes(routes, segments) {
  const entries = Object.entries(routes ?? {});
  const score = (p) => String(p).split('/').filter(Boolean).filter((x) => !x.startsWith(':')).length;
  const sorted = entries.map((e, i) => ({ e, i })).sort((a, b) => score(b.e[0]) - score(a.e[0]) || a.i - b.i);
  for (const { e: [pattern, handler] } of sorted) {
    const params = matchPattern(pattern, segments);
    if (params) return { pattern, params, handler };
  }
  return null;
}

/**
 * Resolves a hash against the core pages and the section registry.
 * @param {string} hash
 * @param {{sections: Array<{id: string, route: string}>, core: string[], fallback: string}} o
 * @returns {{kind: 'core'|'section'|'unknown', id: string, section?: object, sub: string[], path: string, query: URLSearchParams}}
 */
export function resolve(hash, { sections, core, fallback }) {
  const { segments, query, path } = parseHash(hash);
  if (segments.length === 0) return resolve(`#/${fallback}`, { sections, core, fallback });
  const [first, ...sub] = segments;
  if (core.includes(first)) return { kind: 'core', id: first, sub, path, query };
  const section = sections.find((s) => s.route === first);
  if (section) return { kind: 'section', id: section.id, section, sub, path, query };
  return { kind: 'unknown', id: first, sub, path, query };
}

/**
 * Where to go after the login: the `next` parameter of a page outside the shell that sent a signed-out user here
 * (the layout editor: lib/api.js defaultLoginRedirect sends `/?next=<path>#/login`). Same-origin paths only
 * (`safeNextPath`, passed in so this module stays free of the API client); the shell itself is no target.
 * @param {string} search location.search
 * @param {(value: string, fallback: null) => string|null} safeNextPath
 * @returns {string|null}
 */
export function nextTarget(search, safeNextPath) {
  const params = new URLSearchParams(search || '');
  if (!params.has('next')) return null;
  const n = safeNextPath(params.get('next'), null);
  return n && !/^\/(?:index\.html)?(?:[?#]|$)/.test(n) ? n : null;
}

/**
 * The hash of the old admin app (served at '/' before the new UI replaced it) translated to the new routes, or null
 * when `hash` needs no translation. Bookmarks and home-screen clips of the old app keep working:
 * '#/targets' -> '#/devices', '#/calendars' -> '#/calendar', '#/status' -> '#/settings/sources',
 * '#/meals/2026-W50' -> '#/meals?week=2026-W50'. Sections whose old name equals the new route need nothing.
 * @param {string} hash
 * @param {Array<{route: string, legacy?: string|null}>} sections the registry (its `legacy` field is the old name)
 */
export function legacyRedirect(hash, sections) {
  const { segments, query } = parseHash(hash);
  if (!segments.length) return null;
  const [first, ...rest] = segments;
  if (sections.some((s) => s.route === first)) {
    // '#/meals/<ISO week>' was the old week link; the new meal plan keeps the week in the query
    if (first === 'meals' && rest.length === 1 && /^\d{4}-W\d{2}$/.test(rest[0])) {
      query.set('week', rest[0]);
      return buildHash(['meals'], query);
    }
    return null;
  }
  if (first === 'status') return buildHash(['settings', 'sources'], query);
  // the old login and forced password change routes: the new shell shows those views by itself (the session decides)
  if (first === 'login' || first === 'change-password') return buildHash(['start'], null);
  const section = sections.find((s) => s.legacy && s.legacy === first && s.legacy !== s.route);
  return section ? buildHash([section.route, ...rest], query) : null;
}

/** The parent of a hash path: 'devices/t1/pages' -> '#/devices/t1'; a top-level path has none (null). */
export function parentHash(path) {
  const segs = String(path).split('/').filter(Boolean);
  if (segs.length <= 1) return null;
  return buildHash(segs.slice(0, -1));
}

/**
 * In-app history: knows which hashes were visited in this tab, so a back link can use history.back() (keeps the
 * browser history clean and restores the scroll position) when the target is the previous entry, and a plain
 * navigation otherwise (deep link, reload).
 */
export function createHistoryStack() {
  const stack = [];
  return {
    /** Called on every route change with the new hash; `pop` = the browser went back (popstate/hashchange to the previous). */
    visit(hash) {
      if (stack.length >= 2 && stack[stack.length - 2] === hash) stack.pop();
      else if (stack[stack.length - 1] !== hash) stack.push(hash);
    },
    /** True if going "back" to `hash` is the previous entry of this tab. */
    canGoBackTo(hash) {
      return stack.length >= 2 && stack[stack.length - 2] === hash;
    },
    get entries() {
      return [...stack];
    },
  };
}

/**
 * Leave guards: functions that return true when leaving the current page needs a confirmation (unsaved changes).
 * Pure; the router asks it before every navigation.
 */
export function createGuards() {
  const guards = new Set();
  return {
    add(fn) {
      guards.add(fn);
      return () => guards.delete(fn);
    },
    clear() {
      guards.clear();
    },
    /** True if any guard objects. A throwing guard counts as objecting (better ask than lose data). */
    blocked() {
      for (const g of guards) {
        try {
          if (g()) return true;
        } catch {
          return true;
        }
      }
      return false;
    },
    get size() {
      return guards.size;
    },
  };
}

/** Key of the router's entry position in history.state. */
export const HISTORY_KEY = 'inkboardEntry';

/**
 * Binds the router to the window: listens to hashchange, asks the guards (through `confirmLeave`) and calls
 * `render(route)` for every accepted navigation. Only one render runs at a time; a newer navigation aborts the older
 * (its AbortSignal fires).
 *
 * @param {object} o
 * @param {(hash: string) => object} o.resolve hash -> route (see {@link resolve})
 * @param {(route: object, info: {signal: AbortSignal, back: boolean, scrollY: number, reload: boolean}) => Promise<void>} o.render
 *        `reload`: the same hash is rendered again (rerender); otherwise the user moved to another page
 * @param {() => Promise<boolean>} o.confirmLeave asks the user whether to discard changes
 * @param {() => boolean} [o.blocked] an additional leave guard that outlives navigations (e.g. a sheet with input)
 * @param {(hash: string) => string|null} [o.redirect] replaces a hash before it is rendered (old deep links); the
 *        history entry is replaced, not added
 * @param {Window} [o.window]
 */
export function createRouter(o) {
  const win = o.window ?? window;
  const guards = createGuards();
  const history = createHistoryStack();
  let current = win.location.hash || '';
  let controller = null;
  let started = false;
  let asking = false;
  let rendered = null; // the hash of the last render (null after start/stop)
  const scroll = new Map();
  const blocked = () => guards.blocked() || !!o.blocked?.();

  // Every entry this router accepted carries its position in history.state, so a declined navigation can return to
  // the entry it came from (history.go(delta)) instead of overwriting another entry: after Back + "Bleiben" the
  // previous page must still be reachable with Back.
  let index = 0;
  const entryIndex = () => {
    const st = win.history.state;
    return st && typeof st === 'object' && Number.isInteger(st[HISTORY_KEY]) ? st[HISTORY_KEY] : null;
  };
  const stamp = (i) => {
    const st = win.history.state;
    win.history.replaceState({ ...(st && typeof st === 'object' ? st : {}), [HISTORY_KEY]: i }, '');
  };

  /** Undoes a declined navigation: back to the entry of the current page without touching other entries. */
  function returnToCurrent() {
    if ((win.location.hash || '') === current) return;
    const idx = entryIndex();
    if (idx === null) win.history.back(); // a new entry (link, typed URL): step back onto ours, it stays as forward entry
    else if (idx !== index) win.history.go(index - idx); // Back/Forward through known entries: the way back
    else win.history.replaceState(win.history.state, '', current || '#/'); // unknown state: last resort
  }

  /** Applies o.redirect to the location (replaceState: no extra history entry, no hashchange). */
  function redirected() {
    const hash = win.location.hash || '';
    const to = o.redirect?.(hash);
    if (!to || to === hash) return hash;
    win.history.replaceState(win.history.state, '', to);
    return to;
  }

  async function go(force = false, back = false) {
    let hash = redirected();
    if (!force && hash === current) return;
    if (!force && blocked()) {
      // one dialog at a time: a second Back while it is open only moves the location; the answer decides about it
      if (asking) return;
      asking = true;
      let ok;
      try {
        ok = await o.confirmLeave();
      } finally {
        asking = false;
      }
      if (!started) return;
      hash = win.location.hash || '';
      if (!ok) {
        returnToCurrent();
        return;
      }
      if (hash === current) return;
    }
    if (current) scroll.set(current, win.scrollY);
    const reload = rendered !== null && hash === rendered; // rerender() / navigate() to the page on screen
    rendered = hash;
    const idx = entryIndex();
    const wasBack = back || (idx !== null && idx < index) || history.canGoBackTo(hash);
    index = idx ?? index + 1;
    stamp(index);
    history.visit(hash);
    current = hash;
    guards.clear();
    controller?.abort();
    controller = new AbortController();
    await o.render(o.resolve(hash), { signal: controller.signal, back: wasBack, scrollY: wasBack ? scroll.get(hash) ?? 0 : 0, reload });
  }

  const onHash = () => {
    go(false).catch((e) => console.error(e));
  };
  const onBeforeUnload = (e) => {
    if (blocked()) {
      e.preventDefault();
      e.returnValue = '';
    }
  };

  return {
    guards,
    history,
    get current() {
      return current;
    },
    start() {
      if (started) return Promise.resolve();
      started = true;
      win.addEventListener('hashchange', onHash);
      win.addEventListener('beforeunload', onBeforeUnload);
      current = redirected();
      index = entryIndex() ?? index;
      history.visit(current);
      return go(true);
    },
    stop() {
      win.removeEventListener('hashchange', onHash);
      win.removeEventListener('beforeunload', onBeforeUnload);
      controller?.abort();
      guards.clear();
      started = false;
      rendered = null;
    },
    /**
     * Navigates (pushes a history entry). The guards are asked through the hashchange; for the hash that is already
     * on screen (no hashchange) they are asked here, so a "reload" link of a dirty page does not drop the input.
     */
    async navigate(hash) {
      if ((win.location.hash || '') !== hash) {
        win.location.hash = hash;
        return;
      }
      if (blocked()) {
        if (asking) return;
        asking = true;
        let ok;
        try {
          ok = await o.confirmLeave();
        } finally {
          asking = false;
        }
        if (!ok || !started || (win.location.hash || '') !== hash) return;
      }
      await go(true);
    },
    /** Goes back to `hash`: history.back() if it is the previous entry of this tab, else a navigation. */
    back(hash) {
      if (history.canGoBackTo(hash)) {
        win.history.back();
        return Promise.resolve();
      }
      return this.navigate(hash);
    },
    /** Renders the current hash again (after a language switch, a save, …), without asking the guards. */
    rerender() {
      return go(true);
    },
  };
}
