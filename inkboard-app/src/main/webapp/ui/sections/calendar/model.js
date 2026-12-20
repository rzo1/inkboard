// Pure logic of the section "Kalender" (calendar subscriptions): state of a subscription, failure texts, the request
// bodies (create, update, connection test) with the password rules of the server, the interpretation of a connection
// test (incl. the hint for HTTP 405/501: the address is no CalDAV calendar collection) and the gray tone the server
// derives. No DOM, unit tested under node (ui/tests/calendar.test.js).
//
// Server API (inkboard-module-calendar, CalendarResource):
//   GET/POST /api/admin/calendar/subscriptions, GET/PUT/DELETE …/{id}, POST …/{id}/refresh,
//   POST /api/admin/calendar/test, GET /api/admin/calendar/events, GET/PUT /api/admin/calendar/settings.
// A subscription never carries its password, only `hasPassword`.

export const API = '/api/admin/calendar';

/** Limits of the server (SubscriptionInput). */
export const LIMITS = { name: 100, url: 2048, username: 200, password: 1000, refreshMin: 5, refreshMax: 1440, refreshDefault: 30 };

/** Tone of a subscription without color and explicit tone, and the lightest derived one (Subscription.java). */
export const DEFAULT_TONE = 5;
export const MAX_DERIVED_TONE = 11;

/** Failure codes the server reports (CalendarFetchException.Failure plus BUSY and INTERNAL). */
export const FAILURE_CODES = ['BLOCKED_URL', 'REDIRECT', 'UNAUTHORIZED', 'FORBIDDEN', 'NOT_FOUND', 'NOT_CALDAV', 'HTTP_STATUS',
  'TOO_LARGE', 'TIMEOUT', 'NETWORK', 'INVALID_RESPONSE', 'INTERRUPTED', 'BUSY', 'INTERNAL'];

/**
 * State of a subscription for the list: 'disabled' (not fetched), 'never' (no attempt yet), 'failing' (the last
 * attempt failed; old events may still be shown with a stale marker), 'problems' (fetched, but some events could not
 * be read) or 'ok'.
 */
export function subscriptionState(sub) {
  if (!sub || sub.enabled === false) return 'disabled';
  const st = sub.status ?? {};
  if (!st.lastAttempt) return 'never';
  if (st.failing) return 'failing';
  if (Number(st.problemCount) > 0) return 'problems';
  return 'ok';
}

/** Chip tone of a state (the chip always pairs an icon/dot with text, never colour alone). */
export const STATE_TONE = { ok: 'ok', problems: 'warn', failing: 'danger', never: 'muted', disabled: 'muted' };

/** i18n key of a failure code ('calendar.failure.<CODE>'), or null for an unknown code. */
export function failureKey(code) {
  return FAILURE_CODES.includes(code) ? `calendar.failure.${code}` : null;
}

/**
 * The failure of a fetch status in the UI language: the server's localized text, else the text of its code, else the
 * technical message.
 * @param {object} status subscription.status
 * @param {string} lang 'de' | 'en'
 * @param {(key: string) => string} t
 */
export function failureText(status, lang, t) {
  const localized = status?.lastErrorText ? (status.lastErrorText[lang] || status.lastErrorText.de) : null;
  if (localized) return localized;
  const key = failureKey(status?.lastErrorCode);
  if (key) return t(key);
  return status?.lastError || t('calendar.failure.INTERNAL');
}

/**
 * True when a request would send Basic auth credentials over plain HTTP: an http:// URL (webcal:// becomes https://)
 * together with a user name or a password (typed or stored).
 */
export function insecureBasicAuth(url, username, hasPassword) {
  return /^http:\/\//i.test(String(url ?? '').trim()) && (String(username ?? '').trim() !== '' || hasPassword === true);
}

/** The gray tone the server uses (Subscription.effectiveTone): explicit tone, else derived from the color, else 5. */
export function effectiveTone(grayTone, color) {
  if (grayTone !== null && grayTone !== undefined && grayTone !== '') return Number(grayTone);
  if (typeof color === 'string' && /^#[0-9a-fA-F]{6}$/.test(color)) {
    const rgb = Number.parseInt(color.slice(1), 16);
    const r = (rgb >> 16) & 0xff;
    const g = (rgb >> 8) & 0xff;
    const b = rgb & 0xff;
    const luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
    // Java's Math.round: half up
    return Math.min(MAX_DERIVED_TONE, Math.floor((luminance / 255) * 15 + 0.5));
  }
  return DEFAULT_TONE;
}

/**
 * Form values -> request body of POST (create) or PUT (update). Values come from readForm() (strings) and may miss
 * keys (the add sheet has no tone/refresh fields).
 * Password rules (same as the old UI): a typed password is sent; "remove stored password" sends null; on create an
 * empty password sends null; otherwise the key is left out and the server keeps the stored one.
 * @param {Record<string, string>} v name, kind, url, username, password, clearPassword ('true'|'false'),
 *        ownerPersonId ('' = household), grayTone ('' = automatic), refreshMinutes, enabled ('true'|'false')
 * @param {{create?: boolean}} [o]
 */
export function subscriptionBody(v, o = {}) {
  const body = {};
  if ('name' in v) body.name = String(v.name ?? '').trim();
  if ('kind' in v) body.kind = v.kind === 'caldav' ? 'caldav' : 'ics';
  if ('url' in v) body.url = String(v.url ?? '').trim();
  if ('username' in v) body.username = String(v.username ?? '').trim() || null;
  if ('ownerPersonId' in v) body.ownerPersonId = v.ownerPersonId ? String(v.ownerPersonId) : null;
  if ('grayTone' in v) body.grayTone = v.grayTone === '' || v.grayTone === undefined || v.grayTone === null ? null : Number(v.grayTone);
  if ('refreshMinutes' in v) {
    const n = Number(v.refreshMinutes);
    body.refreshMinutes = Number.isFinite(n) && v.refreshMinutes !== '' ? Math.round(n) : LIMITS.refreshDefault;
  }
  if ('enabled' in v) body.enabled = v.enabled === true || v.enabled === 'true' || v.enabled === 'on';
  const password = String(v.password ?? '');
  if (password) body.password = password;
  else if (o.create || v.clearPassword === 'true' || v.clearPassword === true) body.password = null;
  return body;
}

/**
 * Request body of "Verbindung testen". Without a typed password, an existing subscription's stored password is used
 * by the server (only for the same origin as its stored URL), unless the user ticked "remove stored password".
 * @param {Record<string, string>} v kind, url, username, password, clearPassword
 * @param {{id: string, hasPassword?: boolean}|null} existing
 */
export function testBody(v, existing) {
  const body = {
    kind: v.kind === 'caldav' ? 'caldav' : 'ics',
    url: String(v.url ?? '').trim(),
    username: String(v.username ?? '').trim() || null,
  };
  if (v.password) body.password = String(v.password);
  else if (existing && existing.hasPassword && v.clearPassword !== 'true') body.subscriptionId = String(existing.id);
  return body;
}

/**
 * Interpretation of a connection test answer ({ok, code, message, httpStatus, eventCount, problemCount}).
 * @returns {{ok: boolean, textKey: string, params: object, hintKey: string|null, detail: string|null, suggestIcs: boolean}}
 *   textKey: the main sentence; hintKey: what to do next; suggestIcs: offer "use as ICS address" (a CalDAV REPORT
 *   was refused with HTTP 405/501 or answered with a plain file (HTTP 200), typical for a .ics address entered as
 *   CalDAV). params.status is 0 when there is no error status to show.
 */
export function testOutcome(result, kind) {
  const r = result ?? {};
  if (r.ok) {
    return { ok: true, textKey: 'calendar.test.ok', params: { count: Number(r.eventCount) || 0, problems: Number(r.problemCount) || 0 },
      hintKey: Number(r.problemCount) > 0 ? 'calendar.test.okProblems' : null, detail: null, suggestIcs: false };
  }
  const code = String(r.code ?? 'INTERNAL');
  const status = Number(r.httpStatus) || 0;
  let hintKey = null;
  let suggestIcs = false;
  let shownStatus = status;
  if (code === 'NOT_CALDAV' && (status === 405 || status === 501)) {
    hintKey = 'calendar.hint.notCaldavStatus';
    suggestIcs = kind === 'caldav';
  } else if (code === 'NOT_CALDAV' && status === 200) {
    // the REPORT was answered with a plain file (CalDavClient: HTTP 200 but no multistatus): the typical .ics address
    // entered as CalDAV. 200 is no error status, so it is not shown as "(HTTP 200)".
    hintKey = 'calendar.hint.notCaldavFile';
    suggestIcs = kind === 'caldav';
    shownStatus = 0;
  } else if (FAILURE_CODES.includes(code) && code !== 'INTERNAL' && code !== 'INTERRUPTED') {
    hintKey = `calendar.hint.${code}`;
  }
  return {
    ok: false,
    textKey: failureKey(code) ?? 'calendar.failure.INTERNAL',
    params: { status: shownStatus },
    hintKey,
    detail: r.message ? String(r.message) : null,
    suggestIcs,
  };
}

/** Message key of a manual refresh result ('updated', 'unchanged', 'failed', 'busy', 'skipped'). */
export function refreshKey(result) {
  const r = String(result ?? '').toLowerCase();
  return ['updated', 'unchanged', 'failed', 'busy', 'skipped'].includes(r) ? `calendar.refresh.${r}` : 'calendar.refresh.updated';
}

/** Toast kind of a refresh result. */
export function refreshKind(result) {
  const r = String(result ?? '').toLowerCase();
  return r === 'failed' ? 'error' : r === 'busy' || r === 'skipped' ? 'info' : 'success';
}

/** Subscriptions sorted like the server (by name, locale aware). */
export function sortSubscriptions(subs, lang = 'de') {
  return [...(subs ?? [])].sort((a, b) => String(a.name).localeCompare(String(b.name), lang, { sensitivity: 'base' }));
}

/** The owner of a subscription among the persons (null = household; also for an unknown id). */
export function ownerOf(sub, persons) {
  if (!sub?.ownerPersonId) return null;
  return (persons ?? []).find((p) => String(p.id) === String(sub.ownerPersonId)) ?? null;
}

/**
 * The next events of one subscription from GET /events (already filtered by the server), at most `max`, ordered by
 * start (all-day events of a day first).
 */
export function nextEvents(events, max = 5) {
  const key = (e) => (e.allDay ? `${e.start}T00:00:00` : String(e.start));
  return [...(events ?? [])].sort((a, b) => {
    const da = e2day(a);
    const db = e2day(b);
    if (da !== db) return da < db ? -1 : 1;
    if (a.allDay !== b.allDay) return a.allDay ? -1 : 1;
    return new Date(key(a)).getTime() - new Date(key(b)).getTime();
  }).slice(0, max);
}

function e2day(e) {
  return String(e.start ?? '').slice(0, 10);
}

/** Origin (scheme, lower-case host, effective port) of a feed URL like the server sees it (webcal -> https), or null. */
export function originOf(url) {
  const raw = String(url ?? '').trim().replace(/^webcals?:\/\//i, 'https://');
  let u;
  try {
    u = new URL(raw);
  } catch {
    return null;
  }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') return null;
  if (!u.hostname) return null;
  const port = u.port || (u.protocol === 'https:' ? '443' : '80');
  return `${u.protocol}//${u.hostname.toLowerCase()}:${port}`;
}

/** Subscription.sameOrigin: same scheme, host and effective port (false if either URL cannot be read). */
export function sameOrigin(a, b) {
  const oa = originOf(a);
  return oa !== null && oa === originOf(b);
}

/**
 * The server's rule on update (SubscriptionService.update): a stored password is never sent to another server, so a
 * URL change to another origin needs the password typed again (or "remove stored password"). True when the form would
 * be refused for that reason. A URL that cannot be read is left to the URL check.
 * @param {{url: string, hasPassword?: boolean}|null} existing the stored subscription
 * @param {Record<string, string>} v form values (url, password, clearPassword)
 */
export function needsPasswordAgain(existing, v) {
  if (!existing || !existing.hasPassword) return false;
  if (v.password) return false;
  if (v.clearPassword === 'true' || v.clearPassword === true) return false;
  if (originOf(v.url) === null) return false;
  return !sameOrigin(existing.url, v.url);
}

/** True when a URL carries "user:password@" (or "user@") before the host; the server refuses it (SubscriptionInput.url). */
export function urlHasCredentials(url) {
  return /^[a-z][a-z0-9+.-]*:\/\/[^/?#]*@/i.test(String(url ?? '').trim());
}

/**
 * The field problems of the calendar API are English sentences (SubscriptionInput, SubscriptionService,
 * CalendarResource), not codes. This maps each known sentence to a message key (+ params) of the UI, so the user sees
 * the reason in DE/EN instead of "Dieser Wert ist ungültig."; null for an unknown sentence.
 * @param {string} text the server's text of one field
 * @returns {{key: string, params?: object}|null}
 */
export function serverFieldMessage(text) {
  const s = String(text ?? '').trim();
  const exact = {
    'enter the password again (the server of the URL changed)': 'calendar.error.passwordAgain',
    'must not contain a user name or password; use the credential fields': 'calendar.error.urlCredentials',
    'must be an http, https or webcal URL': 'calendar.error.urlScheme',
    'not a valid URL': 'calendar.error.urlInvalid',
    'has no valid host name': 'calendar.error.urlHost',
    'must not contain control characters': 'calendar.error.characters',
    'must not contain control characters or line breaks': 'calendar.error.characters',
    'contains an invalid character': 'calendar.error.characters',
    'must not contain bidirectional control characters': 'calendar.error.characters',
    "must not contain ':'": 'calendar.auth.usernameColon',
    'must be caldav or ics': 'calendar.error.kind',
    'must be a time zone id such as Europe/Berlin': 'calendar.error.timezone',
    'no such person': 'calendar.error.owner',
    'must be a person id or null': 'calendar.error.owner',
    unknown_person: 'calendar.error.owner',
    'must be a whole number': 'calendar.error.number',
    'must be a number': 'calendar.error.number',
    'must be a string': 'calendar.error.invalid',
    required: 'calendar.error.required',
  };
  if (exact[s]) return { key: exact[s] };
  let m = /^must have at most (\d+) characters and must not contain ':'$/.exec(s);
  if (m) return { key: 'calendar.error.username', params: { max: Number(m[1]) } };
  m = /^must have at most (\d+) characters$/.exec(s);
  if (m) return { key: 'calendar.error.tooLong', params: { max: Number(m[1]) } };
  m = /^must be between (\d+) and (\d+)$/.exec(s);
  if (m) return { key: 'calendar.error.range', params: { min: Number(m[1]), max: Number(m[2]) } };
  return null;
}
