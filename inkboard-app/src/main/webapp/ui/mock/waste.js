// Mock endpoints of the section "Müllabfuhr" (waste) for ?mock=1. Synthetic data only: the waste calendar of the
// made-up "Musterstadt" (abfall.example), a second, failing feed, two one-off dates, the default keyword rules.
// Same paths and JSON shapes as dev.inkboard.waste.web.WasteResource, including GET/PUT /api/admin/waste/settings (the
// time zone is edited in Einstellungen › Erweitert, but the endpoint belongs to the waste module). Not mocked: /preview.png.
//
// mock.state.waste = {subscriptions, entries, types, rules, pickups} for other sections (the start page reads
// /upcoming through the API, which this file serves).

import { addDays, isoDay } from '../core/format.js';

const TYPE_TEXT = {
  residual: [{ de: 'Restmüll', en: 'Residual waste' }, { de: 'Rest', en: 'Residual' }],
  organic: [{ de: 'Biomüll', en: 'Organic waste' }, { de: 'Bio', en: 'Organic' }],
  paper: [{ de: 'Papier', en: 'Paper' }, { de: 'Papier', en: 'Paper' }],
  packaging: [{ de: 'Gelber Sack', en: 'Packaging (yellow bag)' }, { de: 'Gelb', en: 'Yellow' }],
  glass: [{ de: 'Glas', en: 'Glass' }, { de: 'Glas', en: 'Glass' }],
  bulky: [{ de: 'Sperrmüll', en: 'Bulky waste' }, { de: 'Sperr', en: 'Bulky' }],
  green: [{ de: 'Grünschnitt', en: 'Garden waste' }, { de: 'Grün', en: 'Garden' }],
  hazardous: [{ de: 'Schadstoffe', en: 'Hazardous waste' }, { de: 'Schadst.', en: 'Hazard.' }],
  other: [{ de: 'Sonstiges', en: 'Other' }, { de: 'Sonst.', en: 'Other' }],
};

/** The server's default rules (WasteRule.DEFAULTS). */
export const DEFAULT_RULES = [
  ['Rest', 'residual'], ['Hausmüll', 'residual'], ['Graue Tonne', 'residual'], ['Schwarze Tonne', 'residual'],
  ['Bio', 'organic'], ['Braune Tonne', 'organic'], ['Papier', 'paper'], ['Pappe', 'paper'], ['Blaue Tonne', 'paper'],
  ['Gelber Sack', 'packaging'], ['Gelbe Säcke', 'packaging'], ['Gelbe Tonne', 'packaging'], ['Wertstoffe', 'packaging'],
  ['Wertstofftonne', 'packaging'], ['Wertstoffsack', 'packaging'], ['Verpackung', 'packaging'], ['Glas', 'glass'],
  ['Sperrmüll', 'bulky'], ['Grünschnitt', 'green'], ['Grüngut', 'green'], ['Häckselgut', 'green'], ['Häckseln', 'green'],
  ['Gartenabfall', 'green'], ['Christbaum', 'green'], ['Weihnachtsbaum', 'green'], ['Schadstoff', 'hazardous'],
  ['Problemstoff', 'hazardous'], ['Sondermüll', 'hazardous'], ['Giftmobil', 'hazardous'],
].map(([keyword, type]) => ({ keyword, type }));

const DAY_TEXT = {
  de: { today: 'Heute', tomorrow: 'Morgen', days: ['So', 'Mo', 'Di', 'Mi', 'Do', 'Fr', 'Sa'] },
  en: { today: 'Today', tomorrow: 'Tomorrow', days: ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'] },
};

/** Normalization like the server's WasteClassifier (case, umlauts, punctuation). */
function norm(text) {
  return String(text ?? '').toLowerCase().normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/ß/g, 'ss').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
}

/** Types of an event summary: every rule whose keyword occurs; none -> other. */
export function classify(summary, rules) {
  const s = ` ${norm(summary)} `;
  const out = [];
  for (const r of rules) {
    const k = norm(r.keyword);
    if (k && s.includes(k) && !out.includes(r.type)) out.push(r.type);
  }
  return out.length ? out : ['other'];
}

/** Synthetic pickups of the Musterstadt calendar from `from` for about four months. */
function musterstadt(from) {
  const out = [];
  const start = addDays(from, -((new Date(`${from}T12:00:00Z`).getUTCDay() + 6) % 7)); // Monday
  for (let w = 0; w < 18; w++) {
    const mon = addDays(start, w * 7);
    out.push({ date: addDays(mon, 1), summary: w % 2 === 0 ? 'Biomüll' : 'Restmüll' });
    if (w % 2 === 1) out.push({ date: addDays(mon, 1), summary: 'Biomüll' });
    if (w % 2 === 0) out.push({ date: addDays(mon, 2), summary: 'Gelber Sack / Gelbe Tonne' });
    if (w % 4 === 1) out.push({ date: addDays(mon, 3), summary: 'Papiertonne' });
    if (w % 3 === 2) out.push({ date: addDays(mon, 4), summary: 'Glas, Depotcontainer' });
  }
  out.push({ date: addDays(start, 10), summary: 'Wertstoffhof Sonderöffnung' });
  out.push({ date: addDays(start, 19), summary: 'Christbaumabholung' });
  out.push({ date: addDays(start, 27), summary: 'Schadstoffmobil' });
  return out.sort((a, b) => a.date.localeCompare(b.date));
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const settings = { timezone: mock.timeZone };
  const today = () => isoDay(mock.now(), settings.timezone);
  const fresh = mock.fresh;
  const t0 = today();
  const at = (days, hh = '17:05') => new Date(`${addDays(t0, days)}T${hh}:00+01:00`).toISOString();

  const types = Object.entries(TYPE_TEXT).map(([id, [name, shortName]]) => ({
    id, name, shortName, hidden: !fresh && id === 'glass', customLabel: !fresh && id === 'paper' ? 'Blaue Tonne' : null,
  }));
  let ruleSet = { revision: fresh ? 1 : 3, rules: DEFAULT_RULES.map((r) => ({ ...r })) };
  let nextId = 20;

  const status = (o = {}) => ({
    failing: false, consecutiveFailures: 0, eventCount: 0, pickupCount: 0, problemCount: 0,
    lastAttempt: null, lastSuccess: null, lastFailure: null, dataFetchedAt: null,
    lastError: null, lastErrorCode: null, lastErrorText: null, problems: [], ...o,
  });
  const subscriptions = fresh ? [] : [
    {
      id: '1', name: 'Abfallkalender Musterstadt', url: 'https://abfall.example/ical/musterstadt.ics?bezirk=7',
      username: null, hasPassword: false, enabled: true, refreshHours: 24,
      status: status({ eventCount: 96, pickupCount: 102, problemCount: 1, lastAttempt: at(-1), lastSuccess: at(-1), dataFetchedAt: at(-3),
        problems: ['Termin „Feiertagsverschiebung“ ohne Datum übersprungen'] }),
    },
    {
      id: '2', name: 'Grünschnitt Sammelplätze', url: 'https://gruen.example/termine.ics',
      username: 'haushalt', hasPassword: true, enabled: true, refreshHours: 72,
      status: status({ failing: true, consecutiveFailures: 2, lastAttempt: at(0, '06:30'), lastFailure: at(0, '06:30'),
        lastSuccess: at(-9, '06:00'), dataFetchedAt: at(-9, '06:00'), eventCount: 12, pickupCount: 0,
        lastError: 'GET https://gruen.example/… did not answer within 20 s', lastErrorCode: 'TIMEOUT',
        lastErrorText: { de: 'Server antwortet nicht', en: 'Server does not answer' } }),
    },
  ];
  const entries = fresh ? [] : [
    { id: '11', date: addDays(t0, 20), type: 'bulky', note: 'Altes Regal und Matratze' },
    { id: '12', date: addDays(t0, -29), type: 'bulky', note: 'Sofa' },
    { id: '13', date: addDays(t0, 55), type: 'other', note: 'Elektroschrott-Sammlung' },
  ];
  const pickups = fresh ? [] : musterstadt(t0);
  mock.state.waste = { subscriptions, entries, types, get rules() {
    return ruleSet;
  }, pickups };

  const nextRefresh = (s) => {
    if (!s.enabled || !s.status.lastAttempt) return null;
    const wait = s.status.failing ? Math.min(15 * 2 ** (Math.max(1, s.status.consecutiveFailures) - 1), s.refreshHours * 60) : s.refreshHours * 60;
    return new Date(new Date(s.status.lastAttempt).getTime() + wait * 60000).toISOString();
  };
  const view = (s) => {
    const { password, ...rest } = s;
    return { ...rest, nextRefresh: nextRefresh(s) };
  };
  const find = (id) => subscriptions.find((s) => s.id === String(id));
  const invalid = (fields) => mock.error(400, 'validation_failed', { fields });
  const label = (type, lang) => type.customLabel || type.name[lang] || type.name.de;

  function subscriptionInput(body, base) {
    const fields = {};
    const v = { ...(base ?? { enabled: true, refreshHours: 24, username: null, hasPassword: false }) };
    if (!base || 'name' in body) {
      const name = String(body.name ?? '').trim();
      if (!name) fields.name = 'required';
      else if (name.length > 100) fields.name = 'must have at most 100 characters';
      v.name = name;
    }
    if (!base || 'url' in body) {
      const url = String(body.url ?? '').trim();
      if (!/^(https?|webcal):\/\/[^\s/]+\S*$/i.test(url)) fields.url = 'must be an http(s) or webcal URL';
      v.url = url.replace(/^webcal:/i, 'https:');
    }
    if ('username' in body) v.username = body.username ? String(body.username).trim() : null;
    if ('password' in body) v.hasPassword = !!body.password;
    if ('enabled' in body) v.enabled = !!body.enabled;
    if ('refreshHours' in body) {
      const n = Number(body.refreshHours);
      if (!Number.isInteger(n) || n < 1 || n > 168) fields.refreshHours = 'must be between 1 and 168';
      v.refreshHours = n;
    }
    return { v, fields };
  }

  mock.route('GET', '/api/admin/waste/subscriptions', () => [...subscriptions].sort((a, b) => a.name.localeCompare(b.name, 'de')).map(view));
  mock.route('POST', '/api/admin/waste/subscriptions', ({ body }) => {
    const { v, fields } = subscriptionInput(body ?? {}, null);
    if (Object.keys(fields).length) return invalid(fields);
    const created = { ...v, id: String(nextId++), status: status() };
    subscriptions.push(created);
    return mock.json(201, view(created));
  });
  mock.route('GET', '/api/admin/waste/subscriptions/:id', ({ params }) => {
    const s = find(params.id);
    return s ? view(s) : mock.error(404, 'not_found');
  });
  mock.route('PUT', '/api/admin/waste/subscriptions/:id', ({ params, body }) => {
    const s = find(params.id);
    if (!s) return mock.error(404, 'not_found');
    const { v, fields } = subscriptionInput(body ?? {}, s);
    if (Object.keys(fields).length) return invalid(fields);
    if (v.url !== s.url || v.username !== s.username) v.status = status();
    Object.assign(s, v);
    return view(s);
  });
  mock.route('DELETE', '/api/admin/waste/subscriptions/:id', ({ params }) => {
    const i = subscriptions.findIndex((s) => s.id === params.id);
    if (i >= 0) subscriptions.splice(i, 1);
    return null;
  });
  mock.route('POST', '/api/admin/waste/subscriptions/:id/refresh', ({ params }) => {
    const s = find(params.id);
    if (!s) return mock.error(404, 'not_found');
    const now = mock.now().toISOString();
    if (/gruen|fehler|timeout/i.test(s.url)) {
      s.status = { ...s.status, failing: true, consecutiveFailures: s.status.consecutiveFailures + 1, lastAttempt: now, lastFailure: now,
        lastErrorCode: 'TIMEOUT', lastErrorText: { de: 'Server antwortet nicht', en: 'Server does not answer' } };
      return { result: 'failed', subscription: view(s) };
    }
    const changed = !s.status.lastSuccess;
    s.status = { ...s.status, failing: false, consecutiveFailures: 0, lastAttempt: now, lastSuccess: now, lastError: null, lastErrorCode: null,
      lastErrorText: null, pickupCount: s.status.pickupCount || 102, eventCount: s.status.eventCount || 96, dataFetchedAt: changed ? now : s.status.dataFetchedAt };
    return { result: changed ? 'updated' : 'unchanged', subscription: view(s) };
  });
  mock.route('POST', '/api/admin/waste/test', ({ body }) => {
    const url = String(body?.url ?? '').trim();
    if (!/^(https?|webcal):\/\/[^\s/]+\S*$/i.test(url)) return invalid({ url: 'must be an http(s) or webcal URL' });
    const fail = (code, de, en, httpStatus = null) => ({
      ok: false, code, message: '', httpStatus, eventCount: 0, pickupCount: 0, problemCount: 0, problems: [], next: [], codeText: { de, en },
    });
    if (/gruen|timeout/i.test(url)) return fail('TIMEOUT', 'Server antwortet nicht', 'Server does not answer');
    if (/geheim|privat/i.test(url) && !(body.password || body.subscriptionId)) return fail('UNAUTHORIZED', 'Anmeldung abgelehnt', 'Login refused', 401);
    if (/leer|empty/i.test(url)) return { ok: true, code: 'OK', message: null, httpStatus: 200, eventCount: 0, pickupCount: 0, problemCount: 0, problems: [], next: [] };
    const sample = musterstadt(today()).filter((p) => p.date >= today());
    return {
      ok: true, code: 'OK', message: null, httpStatus: 200, eventCount: 96, pickupCount: 102, problemCount: 0, problems: [],
      next: sample.slice(0, 10).map((p) => ({ date: p.date, summary: p.summary, types: classify(p.summary, ruleSet.rules) })),
    };
  });

  mock.route('GET', '/api/admin/waste/rules', () => ruleSet);
  const rulesProblems = (rules) => {
    const fields = {};
    if (!Array.isArray(rules)) fields.rules = 'must be an array';
    else if (rules.length > 200) fields.rules = 'at most 200 rules';
    else {
      rules.forEach((r, i) => {
        if (!r || !norm(r.keyword) || String(r.keyword).length > 60) fields[`rules[${i}].keyword`] = 'needs at least one letter or digit';
        if (!r || !TYPE_TEXT[r.type] || r.type === 'other') fields[`rules[${i}].type`] = 'must be a waste type';
      });
    }
    return fields;
  };
  mock.route('PUT', '/api/admin/waste/rules', ({ body }) => {
    const fields = rulesProblems(body?.rules);
    if (Object.keys(fields).length) return invalid(fields);
    if (body.revision !== ruleSet.revision) return mock.json(409, { code: 'conflict', message: 'The rules were changed meanwhile', current: ruleSet });
    ruleSet = { revision: ruleSet.revision + 1, rules: body.rules.map((r) => ({ keyword: String(r.keyword).trim(), type: r.type })) };
    return ruleSet;
  });
  mock.route('POST', '/api/admin/waste/rules/reset', ({ body }) => {
    if (body?.revision !== ruleSet.revision) return mock.json(409, { code: 'conflict', message: 'The rules were changed meanwhile', current: ruleSet });
    ruleSet = { revision: ruleSet.revision + 1, rules: DEFAULT_RULES.map((r) => ({ ...r })) };
    return ruleSet;
  });

  mock.route('GET', '/api/admin/waste/types', () => types.map((t) => ({ ...t })));
  mock.route('PUT', '/api/admin/waste/types/:id', ({ params, body }) => {
    const type = types.find((t) => t.id === params.id);
    if (!type) return mock.error(404, 'not_found');
    if ('label' in (body ?? {})) {
      const l = body.label ? String(body.label).trim() : '';
      if (l.length > 40) return invalid({ label: 'must have at most 40 characters' });
      type.customLabel = l || null;
    }
    if ('hidden' in (body ?? {})) type.hidden = !!body.hidden;
    return { ...type };
  });

  const entryInput = (body) => {
    const fields = {};
    const date = String(body?.date ?? '');
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) || date < '2000-01-01' || date > '2199-12-31') fields.date = 'must be a date YYYY-MM-DD between 2000 and 2199';
    if (!TYPE_TEXT[body?.type]) fields.type = 'must be a waste type id';
    const note = body?.note ? String(body.note).trim() : null;
    if (note && note.length > 100) fields.note = 'must have at most 100 characters';
    if (body?.type === 'other' && !note && !Object.keys(fields).length) fields.note = 'required for type other (it is the name shown)';
    return { fields, value: { date, type: body?.type, note: note || null } };
  };
  mock.route('GET', '/api/admin/waste/entries', () => [...entries].sort((a, b) => a.date.localeCompare(b.date)));
  mock.route('POST', '/api/admin/waste/entries', ({ body }) => {
    const { fields, value } = entryInput(body);
    if (Object.keys(fields).length) return invalid(fields);
    const created = { id: String(nextId++), ...value };
    entries.push(created);
    return mock.json(201, created);
  });
  mock.route('PUT', '/api/admin/waste/entries/:id', ({ params, body }) => {
    const e = entries.find((x) => x.id === params.id);
    if (!e) return mock.error(404, 'not_found');
    const { fields, value } = entryInput(body);
    if (Object.keys(fields).length) return invalid(fields);
    Object.assign(e, value);
    return { ...e };
  });
  mock.route('DELETE', '/api/admin/waste/entries/:id', ({ params }) => {
    const i = entries.findIndex((x) => x.id === params.id);
    if (i >= 0) entries.splice(i, 1);
    return null;
  });

  mock.route('GET', '/api/admin/waste/upcoming', ({ query }) => {
    const days = query.days === undefined ? 30 : Number(query.days);
    if (!Number.isInteger(days) || days < 1 || days > 366) return invalid({ days: 'must be between 1 and 366' });
    const lang = String(query.locale ?? 'de').startsWith('en') ? 'en' : 'de';
    const first = today();
    const last = addDays(first, days - 1);
    const byDay = new Map();
    const add = (date, typeId, own, putOut) => {
      const type = types.find((t) => t.id === typeId);
      if (!type || type.hidden) return;
      const text = own || label(type, lang);
      if (!byDay.has(date)) byDay.set(date, new Map());
      const key = `${typeId}|${text}`;
      const prev = byDay.get(date).get(key);
      byDay.get(date).set(key, { type: typeId, label: text, putOut: (prev?.putOut ?? false) || (putOut && typeId !== 'hazardous' && typeId !== 'other') });
    };
    const enabled = new Set(subscriptions.filter((s) => s.enabled && s.status.lastSuccess).map((s) => s.id));
    if (enabled.has('1')) {
      for (const p of pickups) {
        if (p.date < first || p.date > last) continue;
        for (const type of classify(p.summary, ruleSet.rules)) add(p.date, type, type === 'other' ? p.summary : null, true);
      }
    }
    for (const e of entries) {
      if (e.date < first || e.date > last) continue;
      add(e.date, e.type, e.type === 'other' ? e.note : null, true);
    }
    const order = Object.keys(TYPE_TEXT);
    const d = DAY_TEXT[lang];
    return {
      timezone: settings.timezone, today: first,
      days: [...byDay.keys()].sort().map((date) => {
        const dt = new Date(`${date}T12:00:00Z`);
        const dd = String(dt.getUTCDate()).padStart(2, '0');
        const mm = String(dt.getUTCMonth() + 1).padStart(2, '0');
        const relative = date === first ? d.today : date === addDays(first, 1) ? d.tomorrow : `${d.days[dt.getUTCDay()]} ${dd}.${mm}.`;
        const items = [...byDay.get(date).values()].sort((a, b) => order.indexOf(a.type) - order.indexOf(b.type) || a.label.localeCompare(b.label));
        return { date, relative, items };
      }),
    };
  });

  mock.route('GET', '/api/admin/waste/settings', () => ({ ...settings }));
  mock.route('PUT', '/api/admin/waste/settings', ({ body }) => {
    if (body && 'timezone' in body) {
      const z = typeof body.timezone === 'string' ? body.timezone.trim() : '';
      let valid = /^[A-Za-z][A-Za-z0-9_+\-/]*$/.test(z);
      try {
        new Intl.DateTimeFormat('en', { timeZone: z });
      } catch {
        valid = false;
      }
      if (!valid) return mock.error(400, 'validation_failed', { fields: { timezone: 'must be a time zone id such as Europe/Berlin' } });
      settings.timezone = z;
    }
    return { ...settings };
  });
}
