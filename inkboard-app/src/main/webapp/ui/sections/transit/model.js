// Pure logic of the section "Abfahrten" (transit): request bodies, window rules, provider and departure states.
// No DOM, no i18n lookups (keys only), so everything here is unit tested under node (ui/tests/transit.test.js).
//
// Server contract (inkboard-module-transit, web/TransitResource.java, config/CommuteInput.java, config/ProviderInput.java):
//   commute  {name, personIds: ["1"], providerId, stopId, stopName, destinations: [], via: [], lines: [], products: [],
//             platforms: [], walkingMinutes 0..180, maxRows 1..20, leadMinutes 0..120, refreshMinutes 1..30, enabled,
//             windows: [{days: ["MON"], start: "06:30", end: "08:00"|"24:00"}] (max 8), version (PUT)}
//   provider {name, kind: efa|openboards (create only), baseUrl?, apiKeyHeader?, apiKey?, clientId?, enabled?}
//            absent secret = keep, string = replace, null = remove; a stored secret is never kept when the base URL moves
//            to another origin; for EFA key and header name go together.

import { parseTime } from '../../components/timefield.js';

export const API = '/api/admin/transit';

export const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
export const WORKDAYS = DAYS.slice(0, 5);

/** Products of the filter, in the server's wire names (CommuteRecord.wireName). */
export const PRODUCTS = ['long-distance', 'regional', 's-bahn', 'u-bahn', 'tram', 'bus', 'ferry', 'other'];

export const LIMITS = {
  name: 100,
  stopId: 100,
  stopName: 200,
  filterItems: 20,
  filterLength: 100,
  windows: 8,
  walking: [0, 180],
  rows: [1, 20],
  lead: [0, 120],
  refresh: [1, 30],
  baseUrl: 500,
  header: 64,
  secret: 1000,
  searchMin: 3,
  searchMax: 100,
};

/** Defaults of a new commute (same as the old view and CommuteInput). */
export const DEFAULTS = { walkingMinutes: 5, maxRows: 5, leadMinutes: 10, refreshMinutes: 3 };

/** The window a new commute starts with, and the one "Zeitfenster hinzufügen" proposes. */
export const DEFAULT_WINDOW = Object.freeze({ days: WORKDAYS, start: '06:30', end: '08:00' });

/** Default base URLs of the provider kinds (ProviderKind.java). */
export const KIND_DEFAULT_URL = {
  efa: 'https://www.efa-bw.de/nvbw',
  openboards: 'https://apis.deutschebahn.com/db-api-marketplace/apis/open-boards/v1',
};

// ------------------------------------------------------------------ lists of text

/** One value per line (values may contain commas, e.g. "Stuttgart, Hbf"); blank lines and duplicates dropped. */
export function parseLines(text) {
  const out = [];
  for (const raw of String(text ?? '').split(/\r?\n/)) {
    const v = raw.trim();
    if (v && !out.includes(v)) out.push(v);
  }
  return out;
}

/** The problem of a filter list, or null: 'tooMany' (> 20 entries) or 'tooLong' (an entry > 100 characters). */
export function linesProblem(text) {
  const values = parseLines(text);
  if (values.length > LIMITS.filterItems) return 'tooMany';
  if (values.some((v) => v.length > LIMITS.filterLength)) return 'tooLong';
  return null;
}

/** "a, b, c" from a CSV of checkbox values ('' -> []). */
function csv(value) {
  return String(value ?? '').split(',').map((s) => s.trim()).filter(Boolean);
}

// ------------------------------------------------------------------ windows

/** Normalised copy of a server window (days in week order). */
export function normalizeWindow(w) {
  const days = DAYS.filter((d) => (w?.days ?? []).map((x) => String(x).toUpperCase()).includes(d));
  return { days, start: String(w?.start ?? ''), end: String(w?.end ?? '') };
}

/**
 * The problem of a window, or null. Same rules as the server: at least one day, start HH:mm (no 24:00), end HH:mm or
 * 24:00, start != end; end before start = over midnight (allowed).
 * @returns {null|'days'|'start'|'start24'|'end'|'same'}
 */
export function windowProblem(w) {
  if (!w || !Array.isArray(w.days) || !w.days.some((d) => DAYS.includes(d))) return 'days';
  const s = parseTime(w.start, { required: true });
  if (!s.ok) return s.error === 'no24' ? 'start24' : 'start';
  const e = parseTime(w.end, { allow24: true, required: true });
  if (!e.ok) return 'end';
  const end = e.minutes === 0 ? 1440 : e.minutes; // 00:00 as the end means midnight (CommuteInput)
  if (s.minutes === end) return 'same';
  return null;
}

/** True when the window runs over midnight (end before start; 24:00 and 00:00 as end are the end of the day). */
export function isOvernight(w) {
  const s = parseTime(w?.start, {});
  const e = parseTime(w?.end, { allow24: true });
  if (!s.ok || !e.ok || s.minutes === null || e.minutes === null) return false;
  const end = e.minutes === 0 ? 1440 : e.minutes;
  return end < s.minutes;
}

/** "06:30–08:00" */
export function windowTimes(w) {
  return `${w.start}–${w.end}`;
}

/** "Mo–Fr 06:30–08:00" with a weekday formatter (ctx.fmt.weekdays). */
export function windowLabel(w, weekdays) {
  return `${weekdays(w.days)} ${windowTimes(w)}`;
}

/** Windows sorted by first day, then start (stable for equal ones), for a calm list. */
export function sortWindows(windows) {
  const first = (w) => Math.min(...w.days.map((d) => DAYS.indexOf(d)).filter((i) => i >= 0), 7);
  return [...windows].sort((a, b) => first(a) - first(b) || String(a.start).localeCompare(String(b.start)));
}

// ------------------------------------------------------------------ commute

/**
 * The API body of a commute from the form values (readForm: checkbox groups joined with ',') and the edited windows.
 * @param {Record<string,string>} v
 * @param {Array<{days,start,end}>} windows
 * @param {{version?: number}} [o] version for PUT
 */
export function commuteBody(v, windows, o = {}) {
  const num = (x, fallback) => {
    const n = Number(String(x ?? '').trim());
    return String(x ?? '').trim() !== '' && Number.isFinite(n) ? n : fallback;
  };
  const stopId = String(v.stopId ?? '').trim();
  const stopName = String(v.stopName ?? '').trim();
  const body = {
    name: String(v.name ?? '').trim(),
    providerId: String(v.providerId ?? ''),
    stopId,
    stopName: stopName || stopId,
  };
  // personIds only when the form knows them: a list of ids (the section collects them), or a CSV of checkbox values.
  // Absent = keep the stored riders (the persons could not be loaded).
  if ('personIds' in v) body.personIds = Array.isArray(v.personIds) ? v.personIds.map(String) : csv(v.personIds);
  if ('destinations' in v) body.destinations = parseLines(v.destinations);
  if ('via' in v) body.via = parseLines(v.via);
  if ('lines' in v) body.lines = parseLines(v.lines);
  if ('platforms' in v) body.platforms = parseLines(v.platforms);
  if ('products' in v) body.products = PRODUCTS.filter((p) => csv(v.products).includes(p));
  if ('walkingMinutes' in v) body.walkingMinutes = num(v.walkingMinutes, DEFAULTS.walkingMinutes);
  if ('maxRows' in v) body.maxRows = num(v.maxRows, DEFAULTS.maxRows);
  if ('leadMinutes' in v) body.leadMinutes = num(v.leadMinutes, DEFAULTS.leadMinutes);
  if ('refreshMinutes' in v) body.refreshMinutes = num(v.refreshMinutes, DEFAULTS.refreshMinutes);
  if ('enabled' in v) body.enabled = v.enabled === 'true' || v.enabled === true;
  body.windows = windows.map((w) => ({ days: DAYS.filter((d) => w.days.includes(d)), start: w.start, end: w.end }));
  if (o.version !== undefined) body.version = o.version;
  return body;
}

/** Commutes by name (the server already sorts; kept stable for the mock and after local changes). */
export function sortCommutes(list, lang = 'de') {
  return [...(list ?? [])].sort((a, b) => String(a.name).localeCompare(String(b.name), lang) || String(a.id).localeCompare(String(b.id)));
}

/** The persons of a commute in the household's order; unknown ids are dropped (deleted persons). */
export function commutePersons(commute, persons) {
  const ids = (commute?.personIds ?? []).map(String);
  return (persons ?? []).filter((p) => ids.includes(String(p.id)));
}

/**
 * State of a commute for the list: 'disabled' (switched off), 'active' (inside a window now), 'noWindows' (never
 * shown), 'idle' (waits for its next window).
 */
export function commuteState(c) {
  if (!c || c.enabled === false) return 'disabled';
  if (!c.windows?.length) return 'noWindows';
  if (c.active) return 'active';
  return 'idle';
}

// ------------------------------------------------------------------ providers

/** 'disabled' | 'failing' | 'never' (no request since the start) | 'ok' */
export function providerState(p) {
  if (!p || p.enabled === false) return 'disabled';
  const st = p.status ?? {};
  if (st.failing) return 'failing';
  if (!st.lastAttempt) return 'never';
  return 'ok';
}

/** Same scheme, host and port (default ports explicit), like ProviderInput.sameOrigin. Invalid URLs: false. */
export function sameOrigin(a, b) {
  try {
    const x = new URL(String(a));
    const y = new URL(String(b));
    const port = (u) => u.port || (u.protocol === 'https:' ? '443' : '80');
    return x.protocol === y.protocol && x.hostname.toLowerCase() === y.hostname.toLowerCase() && port(x) === port(y);
  } catch {
    return false;
  }
}

/** Host of a base URL for the list ("www.efa-bw.de"), or the text itself. */
export function hostOf(url) {
  try {
    return new URL(String(url)).host;
  } catch {
    return String(url ?? '');
  }
}

/** A base URL the server accepts: absolute http(s) with a host, no user info, query or fragment. */
export function baseUrlProblem(text, { required = false } = {}) {
  const s = String(text ?? '').trim();
  if (!s) return required ? 'required' : null;
  if (s.length > LIMITS.baseUrl) return 'tooLong';
  let u;
  try {
    u = new URL(s);
  } catch {
    return 'url';
  }
  if (!['http:', 'https:'].includes(u.protocol) || !u.hostname) return 'url';
  if (u.username || u.password || u.search || u.hash || s.includes('?') || s.includes('#')) return 'urlExtra';
  return null;
}

/** A header name the server accepts (letters, digits and '-', at most 64). */
export function headerProblem(text) {
  const s = String(text ?? '').trim();
  if (!s) return null;
  return /^[A-Za-z0-9-]{1,64}$/.test(s) ? null : 'header';
}

/**
 * What a provider form would store, from the form values and the stored provider (null = create).
 * @returns {{hasKey: boolean, hasClientId: boolean, header: string|null, originMoved: boolean}}
 */
export function secretsAfter(v, provider) {
  const clear = v.clearSecrets === 'true';
  const typedKey = String(v.apiKey ?? '').trim() !== '';
  const typedClient = String(v.clientId ?? '').trim() !== '';
  const base = String(v.baseUrl ?? '').trim();
  const originMoved = Boolean(provider && base && !sameOrigin(provider.baseUrl, base));
  const keptKey = Boolean(provider?.hasApiKey) && !clear && !originMoved;
  const keptClient = Boolean(provider?.hasClientId) && !clear && !originMoved;
  const header = clear && !typedKey ? null : (String(v.apiKeyHeader ?? '').trim() || null);
  return { hasKey: typedKey || keptKey, hasClientId: typedClient || keptClient, header, originMoved };
}

/**
 * Client-side problems of a provider form ({fieldName: messageKeySuffix}), the same rules the server applies:
 * EFA key and header together; a stored secret must be entered again when the server (origin) changes.
 */
export function providerProblems(v, provider, kind) {
  const out = {};
  const s = secretsAfter(v, provider);
  const clear = v.clearSecrets === 'true';
  if (provider && s.originMoved && !clear) {
    if (provider.hasApiKey && !String(v.apiKey ?? '').trim()) out.apiKey = 'reenter';
    if (kind === 'openboards' && provider.hasClientId && !String(v.clientId ?? '').trim()) out.clientId = 'reenter';
  }
  if (kind === 'efa' && !out.apiKey) {
    if (s.header && !s.hasKey) out.apiKey = 'keyWithoutHeader';
    else if (!s.header && s.hasKey) out.apiKeyHeader = 'headerWithoutKey';
  }
  return out;
}

/**
 * The API body of a provider. Secrets: a typed value replaces the stored one; "remove stored credentials" sends null
 * (also the header name); an empty field keeps the stored value (not sent).
 * @param {Record<string,string>} v form values
 * @param {object|null} provider stored provider (null = create; then `v.kind` is sent)
 */
export function providerBody(v, provider) {
  const kind = provider ? provider.kind : String(v.kind ?? 'efa');
  const body = { name: String(v.name ?? '').trim() };
  if (!provider) body.kind = kind;
  if ('enabled' in v) body.enabled = v.enabled === 'true' || v.enabled === true;
  else if (!provider) body.enabled = true;
  const base = String(v.baseUrl ?? '').trim();
  if (base) body.baseUrl = base;
  const clear = v.clearSecrets === 'true';
  if (kind === 'efa' && 'apiKeyHeader' in v) body.apiKeyHeader = String(v.apiKeyHeader ?? '').trim() || null;
  const key = String(v.apiKey ?? '').trim();
  if (clear) {
    body.apiKey = null;
    body.clientId = null;
    // the header name belongs to the key: removed with it, unless a new key is typed in the same save
    if (kind === 'efa' && !key) body.apiKeyHeader = null;
  }
  if (key) body.apiKey = key;
  const client = String(v.clientId ?? '').trim();
  if (kind === 'openboards' && client) body.clientId = client;
  return body;
}

// ------------------------------------------------------------------ departures (live preview)

/**
 * How a departure row is shown: {status, key, params}. key is the message key (transit.leave.*), never colour alone.
 *   LEAVE_IN n>0 -> 'in' {minutes}, n<=0 -> 'now'; MISSED -> 'missed'; DEPARTED -> 'departed'; CANCELLED -> 'cancelled'
 */
export function leaveInfo(d) {
  const status = String(d?.leave ?? (d?.cancelled ? 'CANCELLED' : 'LEAVE_IN'));
  if (status === 'CANCELLED' || d?.cancelled) return { status: 'CANCELLED', key: 'transit.leave.cancelled', params: {} };
  if (status === 'DEPARTED') return { status, key: 'transit.leave.departed', params: {} };
  if (status === 'MISSED') return { status, key: 'transit.leave.missed', params: {} };
  const minutes = Math.trunc(Number(d?.leaveMinutes) || 0);
  if (minutes <= 0) return { status: 'LEAVE_IN', key: 'transit.leave.now', params: {} };
  return { status: 'LEAVE_IN', key: 'transit.leave.in', params: { minutes } };
}

/** The delay in whole minutes when it is worth showing (> 0), else null. */
export function delayOf(d) {
  const n = Number(d?.delayMinutes);
  return Number.isFinite(n) && n > 0 ? Math.trunc(n) : null;
}

/** The platform to show ({text, changed}) or null. */
export function platformOf(d) {
  const text = d?.platform || d?.plannedPlatform || '';
  if (!text) return null;
  return { text: String(text), changed: Boolean(d?.platformChanged) && Boolean(d?.platform) };
}

/** Error kinds of a provider fetch (TransitProviderException.Kind) that have their own message. */
export const PROVIDER_ERROR_KINDS = ['NETWORK', 'HTTP_STATUS', 'AUTH', 'RATE_LIMITED', 'PARSE', 'PROVIDER_ERROR', 'UNKNOWN_STOP', 'TOO_LARGE', 'URL_REJECTED', 'NOT_CONFIGURED'];

/** Message key of a provider error kind (falls back to the generic one). */
export function providerErrorKey(kind) {
  return PROVIDER_ERROR_KINDS.includes(String(kind)) ? `transit.providerError.${kind}` : 'transit.providerError.other';
}

/**
 * Server field problems (ApiError.fields: free English text per field) that have a better message of their own,
 * as {text-fragment: message key}; used to pass `messages` to applyServerErrors.
 */
export const SERVER_MESSAGES = [
  ['is required', 'common.validation.required'],
  ['no such provider', 'transit.server.noProvider'],
  ['no person with id', 'transit.server.unknownPerson'],
  ['must be set together', 'transit.server.keyAndHeader'],
  ['enter the key again', 'transit.server.reenter'],
  ['enter the client id again', 'transit.server.reenter'],
  ['letters, digits', 'transit.validation.header'],
  ['http or https URL', 'common.validation.url'],
  ['user name, query or fragment', 'transit.validation.urlExtra'],
  ['at most 8 windows', 'transit.windows.tooMany'],
  ['at most 20 entries', 'transit.server.tooMany'],
  ['must be a list of person ids', 'transit.server.persons'],
  ['at most 30 persons', 'transit.server.persons'],
  ['unknown product', 'transit.server.product'],
  ['must have at most', 'transit.server.tooLong'],
  ['entries must have at most', 'transit.server.entryTooLong'],
  ['line breaks or control characters', 'transit.server.controlChars'],
  ['required, a whole number', 'transit.server.version'],
];

/** "must be a whole number from 0 to 180" (Inputs.integer): the range, for a localized message with {min, max}. */
const RANGE = /whole number from (-?\d+) to (-?\d+)/;

/**
 * {serverText: messageKey or text} for the problems of an ApiError, so that no English server text reaches the UI:
 * known fragments (SERVER_MESSAGES; the longest match wins), number ranges with their bounds (needs `t`), and the
 * generic "invalid" message for everything else.
 * @param {object} err ApiError
 * @param {(key: string, params?: object) => string} [t] translator for messages with parameters
 */
export function serverMessages(err, t) {
  const out = {};
  for (const text of Object.values(err?.fields ?? {})) {
    if (typeof text !== 'string') continue;
    const range = RANGE.exec(text);
    if (range && t && !text.includes('required')) {
      out[text] = t('transit.server.range', { min: range[1], max: range[2] });
      continue;
    }
    const hits = SERVER_MESSAGES.filter(([frag]) => text.includes(frag)).sort((a, b) => b[0].length - a[0].length);
    out[text] = hits.length ? hits[0][1] : 'common.validation.invalid';
  }
  return out;
}

/** Server field names that are not form control names: windows[3].start -> windows. */
export function serverNames(err) {
  const out = {};
  for (const k of Object.keys(err?.fields ?? {})) {
    if (/^windows(\[|$)/.test(k)) out[k] = 'windows';
  }
  return out;
}
