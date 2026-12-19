// Mock endpoints of the section "Kalender" (calendar) for ?mock=1: the calendar module's admin API
// (inkboard-module-calendar CalendarResource) on synthetic data. Persons come from the editor mock (p1 Anna, p2 Ben,
// p3 Clara, p4 Opa Karl). The connection test answers by address so every result can be shown:
//   …501… or a CalDAV test of a .ics address  -> NOT_CALDAV, HTTP 501 (the hint case)
//   a CalDAV test of …/export… or a .ical one -> NOT_CALDAV, HTTP 200 (the server answered the REPORT with a file)
//   …unauthorized… or user "wrong"            -> UNAUTHORIZED, HTTP 401
//   …missing…                                 -> NOT_FOUND, HTTP 404
//   …timeout…                                 -> TIMEOUT
//   localhost / 127.* / 192.168.* / 10.*       -> BLOCKED_URL
//   anything else                             -> ok, 17 events
// Rules of the real server that change what the UI must show are mirrored: the origin rule for a kept password
// (SubscriptionService.update), no user:password@ in the URL, the tone derived from the colour. Person ids are
// compared as strings (the editor mock uses 'p1', the server numbers; the UI sends ids as strings either way).

import { effectiveTone, sameOrigin } from '../sections/calendar/model.js';

const API = '/api/admin/calendar';

/** Localized failure texts like the server's CalendarMessages (synthetic copy for the mock). */
const FAILURES = {
  NOT_FOUND: { de: 'Adresse nicht gefunden.', en: 'Address not found.' },
  UNAUTHORIZED: { de: 'Benutzername oder Passwort falsch.', en: 'Wrong user name or password.' },
  NOT_CALDAV: { de: 'Kein CalDAV-Kalender unter dieser Adresse.', en: 'No CalDAV calendar at this address.' },
};

const minutesAgo = (now, m) => new Date(now.getTime() - m * 60000).toISOString();

function status(o = {}) {
  return {
    failing: false, consecutiveFailures: 0, eventCount: 0, problemCount: 0, lastAttempt: null, lastSuccess: null,
    lastFailure: null, dataFetchedAt: null, lastError: null, lastErrorCode: null, lastErrorText: null, problems: [], ...o,
  };
}

function seed(now) {
  return [
    { id: '1', name: 'Familie', kind: 'ics', url: 'https://calendar.example.org/family/basic.ics', hasPassword: false, enabled: true,
      refreshMinutes: 30, tone: 5, username: null, ownerPersonId: null, color: null, grayTone: null,
      status: status({ eventCount: 23, lastAttempt: minutesAgo(now, 37), lastSuccess: minutesAgo(now, 37), dataFetchedAt: minutesAgo(now, 37) }) },
    { id: '2', name: 'Anna Arbeit', kind: 'caldav', url: 'https://mail.example.org/SOGo/dav/anna/Calendar/personal/', hasPassword: true,
      enabled: true, refreshMinutes: 15, tone: 2, username: 'anna@example.org', ownerPersonId: 'p1', color: null, grayTone: 2,
      status: status({ eventCount: 13, problemCount: 1, problems: ['Event without DTSTART skipped'], lastAttempt: minutesAgo(now, 9),
        lastSuccess: minutesAgo(now, 9), dataFetchedAt: minutesAgo(now, 9) }) },
    { id: '3', name: 'Ben Schule', kind: 'ics', url: 'https://schule.example.org/klasse-5b/plan.ics', hasPassword: false, enabled: true,
      refreshMinutes: 60, tone: 8, username: null, ownerPersonId: 'p2', color: '#8a8a8a', grayTone: null,
      status: status({ failing: true, consecutiveFailures: 3, eventCount: 8, lastAttempt: minutesAgo(now, 22), lastSuccess: minutesAgo(now, 26 * 60),
        lastFailure: minutesAgo(now, 22), dataFetchedAt: minutesAgo(now, 26 * 60), lastErrorCode: 'NOT_FOUND', lastErrorText: FAILURES.NOT_FOUND,
        lastError: 'HTTP 404 from https://schule.example.org/klasse-5b/plan.ics' }) },
    { id: '4', name: 'Feiertage', kind: 'ics', url: 'https://feiertage.example.org/de-bw.ics', hasPassword: false, enabled: false,
      refreshMinutes: 1440, tone: 11, username: null, ownerPersonId: null, color: null, grayTone: 11, status: status() },
  ];
}

/** Synthetic events per subscription, as day offsets from today plus a local time ('HH:MM') or null for all-day. */
const EVENTS = {
  1: [[0, null, 'Weihnachtsmarkt'], [1, '10:00', 'Brunch bei Nachbarn'], [2, '16:30', 'Elternabend'], [4, null, 'Heiligabend'], [6, '09:00', 'Tierarzt']],
  2: [[0, '09:00', 'Team-Frühstück'], [2, '08:30', 'Projektbesprechung'], [3, '14:00', 'Kundentermin'], [5, '11:00', 'Jahresrückblick']],
  3: [[2, '07:55', 'Mathe-Test'], [3, null, 'Wandertag']],
  4: [[5, null, '1. Weihnachtstag'], [6, null, '2. Weihnachtstag']],
};

function berlinOffset(day) {
  // Europe/Berlin: +01:00 in winter, +02:00 from the last Sunday of March to the last Sunday of October (mock only)
  const m = Number(day.slice(5, 7));
  return m > 3 && m < 11 ? '+02:00' : '+01:00';
}

function addDays(day, n) {
  const d = new Date(`${day}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const now = mock.now();
  const subs = mock.fresh ? [] : seed(now);
  const settings = { timezone: mock.timeZone };
  let nextId = 10;
  mock.state.calendar = { subscriptions: subs, settings };

  const find = (id) => subs.find((s) => s.id === String(id));
  const notFound = () => mock.error(404, 'not_found', { message: 'Subscription not found' });
  const today = () => new Intl.DateTimeFormat('en-CA', { timeZone: settings.timezone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(mock.now());

  function validate(body, base) {
    const fields = {};
    const has = (k) => Object.prototype.hasOwnProperty.call(body, k);
    if (!base || has('name')) {
      const n = typeof body.name === 'string' ? body.name.trim() : '';
      if (!n) fields.name = 'required';
      else if (n.length > 100) fields.name = 'must have at most 100 characters';
    }
    if ((!base || has('kind')) && !['ics', 'caldav'].includes(body.kind)) fields.kind = 'must be caldav or ics';
    if (!base || has('url')) {
      const u = typeof body.url === 'string' ? body.url.trim() : '';
      if (!u) fields.url = 'required';
      else if (/^[a-z]+:\/\/[^/?#]*@/i.test(u)) fields.url = 'must not contain a user name or password; use the credential fields';
      else if (!/^(https?|webcal):\/\/[^/\s:@]+(:\d+)?(\/\S*)?$/i.test(u)) fields.url = 'must be an http, https or webcal URL';
    }
    if (has('username') && body.username && String(body.username).includes(':')) fields.username = "must not contain ':'";
    if (has('ownerPersonId') && body.ownerPersonId !== null && !mock.persons.some((p) => String(p.id) === String(body.ownerPersonId))) fields.ownerPersonId = 'unknown_person';
    if (has('grayTone') && body.grayTone !== null && !(Number.isInteger(body.grayTone) && body.grayTone >= 0 && body.grayTone <= 15)) fields.grayTone = 'must be between 0 and 15';
    if (has('refreshMinutes') && body.refreshMinutes !== null && !(Number.isInteger(body.refreshMinutes) && body.refreshMinutes >= 5 && body.refreshMinutes <= 1440)) {
      fields.refreshMinutes = 'must be between 5 and 1440';
    }
    return Object.keys(fields).length ? mock.error(400, 'validation_failed', { fields }) : null;
  }

  function apply(target, body) {
    for (const k of ['name', 'kind', 'url', 'username', 'ownerPersonId', 'grayTone', 'refreshMinutes', 'enabled', 'color']) {
      if (Object.prototype.hasOwnProperty.call(body, k)) target[k] = typeof body[k] === 'string' ? body[k].trim() : body[k];
    }
    if (target.url) target.url = target.url.replace(/^webcal:/i, 'https:');
    if (Object.prototype.hasOwnProperty.call(body, 'password')) target.hasPassword = Boolean(body.password);
    target.tone = effectiveTone(target.grayTone, target.color); // like Subscription.effectiveTone
  }

  mock.route('GET', `${API}/subscriptions`, () => [...subs].sort((a, b) => a.name.localeCompare(b.name, 'de')));
  mock.route('POST', `${API}/subscriptions`, ({ body }) => {
    const b = body ?? {};
    const invalid = validate(b, null);
    if (invalid) return invalid;
    const created = { id: String(nextId++), username: null, ownerPersonId: null, color: null, grayTone: null, enabled: true,
      refreshMinutes: 30, hasPassword: false, status: status() };
    apply(created, b);
    subs.push(created);
    return mock.json(201, created);
  });
  mock.route('GET', `${API}/subscriptions/:id`, ({ params }) => find(params.id) ?? notFound());
  mock.route('PUT', `${API}/subscriptions/:id`, ({ params, body }) => {
    const s = find(params.id);
    if (!s) return notFound();
    const invalid = validate(body ?? {}, s);
    if (invalid) return invalid;
    // SubscriptionService.update: a kept password is never sent to another server
    const b = body ?? {};
    const keepsPassword = !Object.prototype.hasOwnProperty.call(b, 'password');
    if (keepsPassword && s.hasPassword && typeof b.url === 'string' && !sameOrigin(s.url, b.url)) {
      return mock.error(400, 'validation_failed', { fields: { password: 'enter the password again (the server of the URL changed)' } });
    }
    const fetchBefore = `${s.kind} ${s.url} ${s.username} ${s.hasPassword}`;
    apply(s, body ?? {});
    if (`${s.kind} ${s.url} ${s.username} ${s.hasPassword}` !== fetchBefore) s.status = status();
    return s;
  });
  mock.route('DELETE', `${API}/subscriptions/:id`, ({ params }) => {
    const i = subs.findIndex((s) => s.id === String(params.id));
    if (i < 0) return notFound();
    subs.splice(i, 1);
    return null;
  });
  mock.route('POST', `${API}/subscriptions/:id/refresh`, ({ params }) => {
    const s = find(params.id);
    if (!s) return notFound();
    if (!s.enabled) return { result: 'skipped', subscription: s };
    const at = mock.now().toISOString();
    const outcome = probe(s.kind, s.url, s.username);
    if (!outcome.ok) {
      s.status = { ...s.status, failing: true, consecutiveFailures: s.status.consecutiveFailures + 1, lastAttempt: at, lastFailure: at,
        lastErrorCode: outcome.code, lastErrorText: FAILURES[outcome.code] ?? null, lastError: outcome.message };
      return { result: 'failed', subscription: s };
    }
    const count = (EVENTS[s.id] ?? []).length * 4 + 3;
    s.status = { ...s.status, failing: false, consecutiveFailures: 0, lastAttempt: at, lastSuccess: at, dataFetchedAt: at, eventCount: count,
      lastErrorCode: null, lastErrorText: null, lastError: null };
    return { result: 'updated', subscription: s };
  });

  /** The answer of a fetch by address (see module comment). */
  function probe(kind, url, username) {
    const u = String(url ?? '').toLowerCase();
    const host = u.replace(/^[a-z]+:\/\//, '').split(/[/:]/)[0];
    if (host === 'localhost' || /^(127\.|10\.|192\.168\.)/.test(host)) {
      return { ok: false, code: 'BLOCKED_URL', httpStatus: null, message: `The address ${url} is not allowed (private or loopback address)` };
    }
    if (kind === 'caldav' && (u.includes('/export') || /\.ical(\?|$)/.test(u))) {
      return { ok: false, code: 'NOT_CALDAV', httpStatus: 200, message: `The server answered the CalDAV REPORT at ${url} with HTTP 200 but no multistatus; is this a calendar collection?` };
    }
    if (u.includes('501') || (kind === 'caldav' && /\.ics(\?|$)/.test(u))) {
      return { ok: false, code: 'NOT_CALDAV', httpStatus: 501, message: `The server does not accept a CalDAV REPORT at ${url} (HTTP 501); is this the URL of a calendar collection?` };
    }
    if (u.includes('unauthorized') || username === 'wrong') return { ok: false, code: 'UNAUTHORIZED', httpStatus: 401, message: `HTTP 401 from ${url}` };
    if (u.includes('missing') || u.includes('klasse-5b')) return { ok: false, code: 'NOT_FOUND', httpStatus: 404, message: `HTTP 404 from ${url}` };
    if (u.includes('timeout')) return { ok: false, code: 'TIMEOUT', httpStatus: null, message: `No complete answer from ${host} within 20 s` };
    return { ok: true, code: 'OK', httpStatus: 200, message: null };
  }

  mock.route('POST', `${API}/test`, ({ body }) => {
    const b = body ?? {};
    const fields = {};
    if (!['ics', 'caldav'].includes(b.kind)) fields.kind = 'must be caldav or ics';
    const u = typeof b.url === 'string' ? b.url.trim() : '';
    if (!u) fields.url = 'required';
    else if (/^[a-z]+:\/\/[^/?#]*@/i.test(u)) fields.url = 'must not contain a user name or password; use the credential fields';
    else if (!/^(https?|webcal):\/\/[^/\s:@]+(:\d+)?(\/\S*)?$/i.test(u)) fields.url = 'must be an http, https or webcal URL';
    if (Object.keys(fields).length) return mock.error(400, 'validation_failed', { fields });
    const r = probe(b.kind, u, b.username);
    return { ok: r.ok, code: r.code, message: r.message, httpStatus: r.httpStatus, eventCount: r.ok ? 17 : 0, problemCount: 0, problems: [] };
  });

  mock.route('GET', `${API}/events`, ({ query }) => {
    const from = /^\d{4}-\d{2}-\d{2}$/.test(query.from ?? '') ? query.from : today();
    const days = Math.max(1, Math.min(31, Number(query.days) || 7));
    const ids = query.subscriptions ? String(query.subscriptions).split(',') : subs.map((s) => s.id);
    const first = today();
    const events = [];
    for (const id of ids) {
      for (const [offset, time, title] of EVENTS[id] ?? []) {
        const day = addDays(first, offset);
        if (day < from || day >= addDays(from, days)) continue;
        const allDay = time === null;
        events.push({ subscriptionId: id, uid: `${id}-${offset}@example.org`, recurrenceId: null, title, location: '', allDay,
          start: allDay ? day : `${day}T${time}:00${berlinOffset(day)}`, end: allDay ? addDays(day, 1) : `${day}T${time}:00${berlinOffset(day)}` });
      }
    }
    return { timezone: settings.timezone, from, days, events };
  });

  mock.route('GET', `${API}/settings`, () => ({ ...settings }));
  mock.route('PUT', `${API}/settings`, ({ body }) => {
    const z = typeof body?.timezone === 'string' ? body.timezone.trim() : '';
    let valid = Boolean(z);
    try {
      new Intl.DateTimeFormat('en', { timeZone: z });
    } catch {
      valid = false;
    }
    if (!valid) return mock.error(400, 'validation_failed', { fields: { timezone: 'must be a time zone id such as Europe/Berlin' } });
    settings.timezone = z;
    return { ...settings };
  });
}
