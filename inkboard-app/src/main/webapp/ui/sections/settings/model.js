// Pure helpers of the section "Einstellungen" (settings): data sources of GET /api/admin/status (group, state,
// texts), device problems, the backup file name, time zones, meal slot names, photo and warning limits.
// No DOM: unit tested under node (ui/tests/settings.test.js).

/** Data source groups in display order, by the source id prefix the modules use (DataSourceStatus ids). */
export const SOURCE_GROUPS = [
  { id: 'calendar', prefixes: ['calendar.'], section: 'calendar', icon: 'calendar3', tone: 'red' },
  { id: 'weather', prefixes: ['weather.station.', 'weather.catalog', 'weather.mosmix'], section: 'weather', icon: 'cloud-sun', tone: 'blue' },
  { id: 'warnings', prefixes: ['weather.warnings'], section: 'weather', icon: 'exclamation-triangle', tone: 'amber' },
  { id: 'transit', prefixes: ['transit.', 'transit'], section: 'transit', icon: 'bus-front', tone: 'blue' },
  { id: 'waste', prefixes: ['waste.', 'waste'], section: 'waste', icon: 'recycle', tone: 'green' },
  { id: 'photos', prefixes: ['photo.', 'photos.'], section: 'photos', icon: 'images', tone: 'purple' },
  { id: 'other', prefixes: [], section: null, icon: 'database', tone: 'gray' },
];

/** The group id of a data source id ('calendar.sub-3' -> 'calendar'; unknown -> 'other'). */
export function sourceGroup(id) {
  const s = String(id ?? '');
  for (const g of SOURCE_GROUPS) {
    if (g.prefixes.some((p) => (p.endsWith('.') ? s.startsWith(p) : s === p || s.startsWith(`${p}.`)))) return g.id;
  }
  return 'other';
}

/** A {de, en} text in the UI language (German as the fallback), or the fallback string. */
export function localized(text, lang, fallback = '') {
  if (!text || typeof text !== 'object') return typeof text === 'string' && text ? text : fallback;
  return text[lang] || text.de || text.en || fallback;
}

const time = (v) => {
  const t = v ? new Date(v).getTime() : NaN;
  return Number.isFinite(t) ? t : null;
};

/** 'failing' when the last failure is newer than the last success (or there was no success), else 'ok'. */
export function sourceState(source) {
  const failure = time(source?.lastFailure);
  const success = time(source?.lastSuccess);
  if (failure !== null && (success === null || failure > success)) return 'failing';
  if (success === null && failure === null) return 'pending';
  return 'ok';
}

/**
 * The error of a source as shown: the localized category plus the technical detail in parentheses (as the old
 * status page), or only the detail; null without an error.
 */
export function sourceError(source, lang) {
  if (!source?.lastFailure) return null;
  const text = localized(source.lastErrorText, lang, '');
  const detail = typeof source.lastError === 'string' && source.lastError.trim() ? source.lastError.trim() : '';
  if (text && detail && text !== detail) return `${text} (${detail})`;
  return text || detail || null;
}

/**
 * When the source is fetched next: {kind: 'onDemand'} (no time: transit fetches only inside display windows),
 * {kind: 'due'} (the time has passed: at the next scheduler tick), {kind: 'at', at: Date}, or {kind: 'unknown'}.
 */
export function nextFetch(source, now) {
  const at = time(source?.nextAttempt);
  if (at === null) return { kind: sourceGroup(source?.id) === 'transit' ? 'onDemand' : 'unknown' };
  if (at <= new Date(now).getTime()) return { kind: 'due' };
  return { kind: 'at', at: new Date(at) };
}

/**
 * The data sources grouped for display: [{group, sources: [...]}] in SOURCE_GROUPS order, each group sorted by
 * label (failing ones first); empty groups are left out.
 */
export function groupSources(sources, lang) {
  const byGroup = new Map();
  for (const s of sources ?? []) {
    const g = sourceGroup(s.id);
    if (!byGroup.has(g)) byGroup.set(g, []);
    byGroup.get(g).push(s);
  }
  const label = (s) => localized(s.label, lang, s.id);
  return SOURCE_GROUPS.filter((g) => byGroup.has(g.id)).map((g) => ({
    group: g,
    sources: byGroup.get(g.id).slice().sort((a, b) => {
      const fa = sourceState(a) === 'failing' ? 0 : 1;
      const fb = sourceState(b) === 'failing' ? 0 : 1;
      return fa - fb || label(a).localeCompare(label(b), lang);
    }),
  }));
}

/** Device states that count as a problem (besides warning flags). */
const PROBLEM_STATES = new Set(['LATE', 'OFFLINE']);

/** Warning flags of the server as chip kinds (BATTERY_LOW -> batteryLow); unknown flags are dropped. */
export function warningKinds(flags) {
  const map = { BATTERY_LOW: 'batteryLow', SCRIPT_OUTDATED: 'scriptOutdated', RESOLUTION_MISMATCH: 'resolutionMismatch' };
  return (flags ?? []).map((f) => map[String(f).toUpperCase()]).filter(Boolean);
}

/** True when a device of GET /api/admin/status needs attention: late, offline or a warning flag. */
export function deviceProblem(target) {
  return PROBLEM_STATES.has(String(target?.state ?? '').toUpperCase()) || warningKinds(target?.flags).length > 0;
}

/** Counts for the index page: {sources, failing, devices, problems}. */
export function statusSummary(status) {
  const sources = status?.dataSources ?? [];
  const targets = status?.targets ?? [];
  return {
    sources: sources.length,
    failing: sources.filter((s) => sourceState(s) === 'failing').length,
    devices: targets.length,
    problems: targets.filter(deviceProblem).length,
  };
}

const FALLBACK_BACKUP_NAME = 'inkboard-backup.sql.gz';

/**
 * The file name of a Content-Disposition header (attachment; filename="inkboard-backup-….sql.gz"), reduced to a
 * plain file name; a fallback if there is none or it looks unsafe.
 */
export function backupFileName(disposition) {
  const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(String(disposition || ''));
  const name = match ? match[1].trim() : '';
  return /^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/.test(name) && !name.includes('..') ? name : FALLBACK_BACKUP_NAME;
}

/** True for an IANA time zone id the browser knows ('Europe/Berlin', 'UTC'). */
export function isTimeZone(zone) {
  const z = String(zone ?? '').trim();
  if (!z || z.length > 64 || !/^[A-Za-z][A-Za-z0-9_+\-/]*$/.test(z)) return false;
  try {
    new Intl.DateTimeFormat('en', { timeZone: z });
    return true;
  } catch {
    return false;
  }
}

/** The time zones the browser knows (for the suggestion list), or a short list without Intl.supportedValuesOf. */
export function knownTimeZones() {
  if (typeof Intl.supportedValuesOf === 'function') {
    try {
      return Intl.supportedValuesOf('timeZone');
    } catch {
      // fall through
    }
  }
  return ['Europe/Berlin', 'Europe/Vienna', 'Europe/Zurich', 'Europe/London', 'UTC'];
}

/** Longest meal slot name in code points (MealSlot on the server). */
export const MAX_SLOT_NAME = 40;

/**
 * Validates the names of a meal slot ({de, en?}, whitespace collapsed; English falls back to German):
 * {ok: true, body: {name: {de, en}}} or {ok: false, field: 'nameDe'|'nameEn', error: 'required'|'tooLong'}.
 */
export function slotNameDraft(de, en) {
  const clean = (s) => String(s ?? '').replace(/\s+/g, ' ').trim();
  const d = clean(de);
  const e = clean(en);
  if (!d) return { ok: false, field: 'nameDe', error: 'required' };
  if ([...d].length > MAX_SLOT_NAME) return { ok: false, field: 'nameDe', error: 'tooLong' };
  if ([...e].length > MAX_SLOT_NAME) return { ok: false, field: 'nameEn', error: 'tooLong' };
  return { ok: true, body: { name: { de: d, en: e || d } } };
}

/** The slot ids with the slot at `index` moved by `delta` (-1 up, +1 down); null when it cannot move. */
export function movedIds(slots, index, delta) {
  const ids = (slots ?? []).map((s) => s.id);
  const to = index + delta;
  if (index < 0 || index >= ids.length || to < 0 || to >= ids.length) return null;
  [ids[index], ids[to]] = [ids[to], ids[index]];
  return ids;
}

/** Limits of the photo settings (PhotoSettings on the server). */
export const PHOTO_LIMITS = { maxUploadMb: { min: 1, max: 100 }, maxMegapixels: { min: 1, max: 200 } };

/** A whole number in [min, max] from a form value, or null. */
export function wholeNumber(value, min, max) {
  const s = String(value ?? '').trim();
  if (!/^\d+$/.test(s)) return null;
  const n = Number(s);
  return n >= min && n <= max ? n : null;
}

/** License documents of GET /api/admin/about/licenses/{id}, in display order. */
export const LICENSE_DOCUMENTS = ['third-party', 'license', 'notice'];
