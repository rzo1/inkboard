// Section routing of the signed-in PWA, kept free of DOM access so it is testable under node.
// The URL hash is '#/<section>' or '#/<section>/<sub path>' (e.g. '#/meals/2026-W50').

/**
 * Splits a location hash into the section name and the rest.
 * '#/meals/2026-W50' -> {name: 'meals', sub: '2026-W50'}; '#/targets' -> {name: 'targets', sub: null};
 * '' or '#' -> {name: '', sub: null}.
 */
export function parseHash(hash) {
  const path = String(hash || '').replace(/^#\/?/, '');
  const slash = path.indexOf('/');
  if (slash < 0) return {name: path, sub: null};
  const sub = path.slice(slash + 1);
  return {name: path.slice(0, slash), sub: sub === '' ? null : sub};
}

/**
 * Resolves the hash against a registry (a Map from section name to render function, in nav order).
 * An unknown or empty section falls back to the first registered one, without its sub path.
 */
export function resolveSection(registry, hash) {
  const {name, sub} = parseHash(hash);
  if (registry.has(name)) return {name, sub};
  const [first] = registry.keys();
  return {name: first, sub: null};
}

/** The hash of a section link. */
export function sectionHref(name) {
  return '#/' + name;
}

// ---- unsaved changes: a section with a draft registers a guard, the shell asks before it replaces the view ----

let dirtyCheck = null;

/**
 * Registers what the current view reports as unsaved (a function returning true while there is a draft).
 * The shell clears it before it renders the next view, so a view only registers for itself.
 */
export function setLeaveGuard(isDirty) {
  dirtyCheck = typeof isDirty === 'function' ? isDirty : null;
}

/** True while the current view has unsaved changes. */
export function hasUnsavedChanges() {
  try {
    return dirtyCheck !== null && dirtyCheck() === true;
  } catch (e) {
    return false;
  }
}

/**
 * Whether the current view may be replaced: true without unsaved changes, else what confirmDiscard() answers.
 * After a yes the guard is dropped (the draft is given up), so it does not ask twice.
 */
export function mayLeave(confirmDiscard) {
  if (!hasUnsavedChanges()) {
    return true;
  }
  if (!confirmDiscard()) {
    return false;
  }
  dirtyCheck = null;
  return true;
}

// ---- return path after the login (the layout editor sends '/?next=<editor url>#/login') ----

/**
 * The validated 'next' of a location search ('?next=%2Feditor%2Findex.html'), or null if there is none, it is not a
 * safe same-origin path (safeNextPath of lib/api.js) or it is the shell itself.
 */
export function nextPath(search, safeNextPath) {
  const raw = new URLSearchParams(String(search || '')).get('next');
  if (!raw) {
    return null;
  }
  const safe = safeNextPath(raw, null);
  if (!safe) {
    return null;
  }
  const path = safe.split(/[?#]/)[0];
  return path === '/' || path === '/index.html' ? null : safe;
}
