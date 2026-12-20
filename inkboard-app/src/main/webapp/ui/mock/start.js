// Mock of the section "Start" (start) for ?mock=1. Synthetic data only.
//
// The start page has no endpoint of its own: it reads the endpoints of other areas (core status, meal plan, to-dos,
// waste), which their sections mock (rule 7: one owner per endpoint). So that the start page also works while those
// mocks are not there yet (each section is built on its own branch), this file adds a FALLBACK behind the mock's
// fetch: it answers only requests that got a 404 because NO registered route matches them. As soon as the owning
// section registers its routes, the fallback for those paths is never reached again (also not for a 404 the owner
// answers on purpose). It registers no route, so it never clashes with an owner. Its data lives in
// mock.state.start.fallback (never in another section's state).

import { matchPattern } from '../core/router.js';
import { isoDay, addDays } from '../core/format.js';

/** ISO week ('2026-W51') and its Monday of a calendar day. */
export function isoWeekOf(day) {
  const d = new Date(`${day}T12:00:00Z`);
  const dow = (d.getUTCDay() + 6) % 7; // Monday 0
  const monday = addDays(day, -dow);
  const thursday = new Date(`${addDays(monday, 3)}T12:00:00Z`);
  const year = thursday.getUTCFullYear();
  const jan1 = new Date(Date.UTC(year, 0, 1, 12));
  const week = 1 + Math.floor((thursday - jan1) / (7 * 86400000));
  return { week: `${year}-W${String(week).padStart(2, '0')}`, monday };
}

const SLOTS = [
  { id: 'breakfast', name: { de: 'Frühstück', en: 'Breakfast' }, sortOrder: 0, active: true },
  { id: 'lunch', name: { de: 'Mittagessen', en: 'Lunch' }, sortOrder: 1, active: true },
  { id: 'dinner', name: { de: 'Abendessen', en: 'Dinner' }, sortOrder: 2, active: true },
];

const WEEKDAY = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];

const WASTE_LABELS = {
  organic: { de: 'Biomüll', en: 'Organic waste' },
  paper: { de: 'Papier', en: 'Paper' },
  residual: { de: 'Restmüll', en: 'Residual waste' },
  packaging: { de: 'Gelber Sack', en: 'Packaging' },
};

/** The fallback data set (synthetic), anchored at the demo day Sat 19.12.2026. */
export function fallbackData(o = {}) {
  const fresh = !!o.fresh;
  const meals = new Map();
  const put = (date, slotId, text, notes = null) => meals.set(`${date}|${slotId}`, { date, slotId, text, notes });
  if (!fresh) {
    // week 50 (the week before the demo day)
    put('2026-12-07', 'dinner', 'Spaghetti Bolognese');
    put('2026-12-08', 'dinner', 'Linsensuppe');
    put('2026-12-09', 'lunch', 'Ofenkartoffeln');
    put('2026-12-10', 'dinner', 'Flammkuchen mit Lauch');
    put('2026-12-12', 'breakfast', 'Rührei');
    put('2026-12-13', 'lunch', 'Kürbissuppe');
    // week 51 (the demo week)
    put('2026-12-14', 'dinner', 'Gemüsecurry');
    put('2026-12-16', 'dinner', 'Linsensuppe');
    put('2026-12-17', 'lunch', 'Nudelauflauf');
    put('2026-12-19', 'breakfast', 'Pfannkuchen');
    put('2026-12-19', 'lunch', 'Käsespätzle');
  }
  const todo = (id, personId, title, due, priority = 'normal', time = null) => ({
    id, personId, title, notes: null, due: due ? { date: due, time } : null, priority, done: false, doneAt: null,
    createdAt: '2026-12-10T08:00:00Z', version: 1,
  });
  const todos = fresh ? [] : [
    todo('sd1', 'p1', 'Geschenk für Oma einpacken', '2026-12-19', 'high'),
    todo('sd2', 'p1', 'Bücherei-Bücher zurückgeben', '2026-12-17'),
    todo('sd3', 'p2', 'Fahrradlicht reparieren', '2026-12-19'),
    todo('sd4', 'p3', 'Flöte üben', '2026-12-19', 'normal', '16:00'),
    todo('sd5', null, 'Altglas wegbringen', '2026-12-18'),
    todo('sd6', null, 'Plätzchen backen', '2026-12-19'),
    todo('sd7', 'p2', 'Steuerunterlagen sortieren', '2027-01-10'),
    todo('sd8', 'p3', 'Schlittschuhe schleifen lassen', null),
  ];
  const waste = fresh ? [] : [
    { date: '2026-12-22', items: [{ type: 'organic', putOut: true }, { type: 'paper', putOut: true }] },
    { date: '2026-12-29', items: [{ type: 'residual', putOut: true }] },
    { date: '2027-01-05', items: [{ type: 'packaging', putOut: true }] },
  ];
  const suggestions = ['Pfannkuchen', 'Pizza', 'Flammkuchen mit Lauch', 'Linsensuppe', 'Käsespätzle', 'Kürbissuppe', 'Gemüsecurry', 'Spaghetti Bolognese', 'Ofenkartoffeln', 'Rührei'];
  return { meals, todos, waste, suggestions, nextId: 100 };
}

/** The fallback routes: [{method, pattern, handler({params, query, body, headers})}] over `data` (headers lower-cased). */
export function fallbackRoutes(mock, data) {
  const today = () => isoDay(mock.now(), mock.timeZone);
  const err = (status, code, extra) => mock.error(status, code, extra);
  const weekJson = (week, monday) => {
    const days = WEEKDAY.map((wd, i) => {
      const date = addDays(monday, i);
      const entries = {};
      for (const s of SLOTS) {
        const e = data.meals.get(`${date}|${s.id}`);
        if (e) entries[s.id] = { ...e };
      }
      return { date, weekday: wd, entries };
    });
    return {
      week, monday, sunday: addDays(monday, 6), previous: isoWeekOf(addDays(monday, -7)).week, next: isoWeekOf(addDays(monday, 7)).week,
      today: today(), slots: SLOTS.map((s) => ({ ...s })), days,
    };
  };
  const mondayOf = (week) => {
    const m = /^(\d{4})-W(\d{2})$/.exec(week ?? '');
    if (!m) return null;
    const jan4 = `${m[1]}-01-04`;
    return addDays(isoWeekOf(jan4).monday, (Number(m[2]) - 1) * 7);
  };
  const statusTarget = (t, i) => {
    const now = mock.now().getTime();
    const base = { id: t.id, name: t.name, refreshSeconds: 900, quietHours: null, charging: false, wifi: null, firmware: '5.16.2.1.1',
      model: null, modelName: 'Kindle Paperwhite 3', script: '3', scriptExpected: '3', batteryHistory: [] };
    if (i === 0) return { ...base, state: 'ONLINE', flags: [], battery: 73, lastSeen: new Date(now - 3 * 60000).toISOString(), expectedNext: new Date(now + 12 * 60000).toISOString() };
    if (i === 1) return { ...base, state: 'LATE', flags: ['BATTERY_LOW', 'SCRIPT_OUTDATED'], battery: 14, script: '2', lastSeen: new Date(now - 2 * 3600000).toISOString(), expectedNext: new Date(now - 90 * 60000).toISOString() };
    return { ...base, state: 'NEVER_SEEN', flags: [], battery: null, firmware: null, modelName: null, script: null, lastSeen: null, expectedNext: null };
  };
  return [
    { method: 'GET', pattern: 'api/admin/status', handler: () => ({
      targets: mock.fresh ? [] : mock.targets.map(statusTarget), dataSources: [],
    }) },
    { method: 'GET', pattern: 'api/admin/mealplan/weeks/current', handler: () => {
      const { week, monday } = isoWeekOf(today());
      return weekJson(week, monday);
    } },
    { method: 'GET', pattern: 'api/admin/mealplan/entries/:date/:slotId', handler: ({ params }) => {
      const e = data.meals.get(`${params.date}|${params.slotId}`);
      return e ? { ...e } : err(404, 'not_found');
    } },
    { method: 'PUT', pattern: 'api/admin/mealplan/entries/:date/:slotId', handler: ({ params, body, headers }) => {
      const text = String(body?.text ?? '').trim();
      if (!text) return err(400, 'validation_failed', { fields: { text: 'required' } });
      if ([...text].length > 200) return err(400, 'validation_failed', { fields: { text: 'tooLong' } });
      if (!SLOTS.some((s) => s.id === params.slotId)) return err(400, 'validation_failed', { fields: { slotId: 'unknown' } });
      // like the server: If-None-Match: * is create-only, a meal saved meanwhile is a 409 with current = that meal
      const existing = data.meals.get(`${params.date}|${params.slotId}`);
      if (String(headers?.['if-none-match'] ?? '').trim() === '*' && existing) {
        return mock.json(409, { code: 'conflict', message: 'conflict', current: { ...existing } });
      }
      const entry = { date: params.date, slotId: params.slotId, text, notes: body?.notes ? String(body.notes) : null };
      data.meals.set(`${params.date}|${params.slotId}`, entry);
      if (!data.suggestions.includes(text)) data.suggestions.unshift(text);
      return entry;
    } },
    { method: 'DELETE', pattern: 'api/admin/mealplan/entries/:date/:slotId', handler: ({ params }) => {
      if (!data.meals.delete(`${params.date}|${params.slotId}`)) return err(404, 'not_found');
      return null;
    } },
    { method: 'GET', pattern: 'api/admin/mealplan/suggestions', handler: ({ query }) => {
      const q = String(query.q ?? '').toLowerCase();
      const limit = Number(query.limit ?? 8) || 8;
      return data.suggestions.filter((s) => s.toLowerCase().includes(q)).slice(0, limit)
        .map((text, i) => ({ text, count: 10 - i, lastUsed: '2026-12-10' }));
    } },
    { method: 'POST', pattern: 'api/admin/mealplan/weeks/:week/copy', handler: ({ params, body }) => {
      const target = mondayOf(params.week);
      const source = mondayOf(body?.from);
      if (!target || !source) return err(400, 'validation_failed', { fields: { week: 'invalid' } });
      const policy = body?.policy ?? 'fail';
      const copied = [];
      const overwritten = [];
      const skippedConflicts = [];
      const unchanged = [];
      for (let i = 0; i < 7; i++) {
        for (const s of SLOTS) {
          const src = data.meals.get(`${addDays(source, i)}|${s.id}`);
          if (!src) continue;
          const date = addDays(target, i);
          const existing = data.meals.get(`${date}|${s.id}`);
          const incoming = { date, slotId: s.id, text: src.text, notes: src.notes };
          if (!existing) copied.push(incoming);
          else if (existing.text === src.text && existing.notes === src.notes) unchanged.push(existing);
          else (policy === 'overwrite' ? overwritten : skippedConflicts).push({ date, slotId: s.id, incoming, existing: { ...existing } });
        }
      }
      if (policy === 'fail' && skippedConflicts.length) {
        return mock.json(409, { code: 'conflict', message: 'conflict', current: { conflicts: skippedConflicts } });
      }
      for (const e of copied) data.meals.set(`${e.date}|${e.slotId}`, e);
      for (const c of overwritten) data.meals.set(`${c.date}|${c.slotId}`, c.incoming);
      return { source: body.from, target: params.week, written: copied.length + overwritten.length, copied, overwritten, skippedConflicts, unchanged, skippedInactive: [] };
    } },
    { method: 'GET', pattern: 'api/admin/todos', handler: ({ query }) => {
      const status = query.status ?? 'open';
      return data.todos.filter((t) => status === 'all' || (status === 'done' ? t.done : !t.done)).map((t) => ({ ...t }));
    } },
    { method: 'POST', pattern: 'api/admin/todos', handler: ({ body }) => {
      const title = String(body?.title ?? '').trim();
      if (!title || [...title].length > 200) return err(400, 'validation_failed', { fields: { title: title ? 'tooLong' : 'required' } });
      data.nextId += 1;
      const created = { id: `sd${data.nextId}`, personId: body.personId ?? null, title, notes: body.notes ?? null, due: body.due ?? null,
        priority: body.priority ?? 'normal', done: false, doneAt: null, createdAt: mock.now().toISOString(), version: 1 };
      data.todos.push(created);
      return mock.json(201, created);
    } },
    { method: 'PUT', pattern: 'api/admin/todos/:id/done', handler: ({ params, body }) => {
      const item = data.todos.find((t) => t.id === params.id);
      if (!item) return mock.json(409, { code: 'conflict', message: 'conflict', current: null });
      if (Number(body?.version) !== item.version) return mock.json(409, { code: 'conflict', message: 'conflict', current: { ...item } });
      item.done = !!body.done;
      item.doneAt = item.done ? mock.now().toISOString() : null;
      item.version += 1;
      return { ...item };
    } },
    { method: 'GET', pattern: 'api/admin/waste/upcoming', handler: ({ query }) => {
      const lang = String(query.locale ?? 'de').startsWith('en') ? 'en' : 'de';
      const t = today();
      const last = addDays(t, Number(query.days ?? 30) - 1);
      return {
        timezone: mock.timeZone, today: t,
        days: data.waste.filter((d) => d.date >= t && d.date <= last).map((d) => ({
          date: d.date, relative: d.date,
          items: d.items.map((i) => ({ type: i.type, label: WASTE_LABELS[i.type]?.[lang] ?? i.type, putOut: i.putOut })),
        })),
      };
    } },
  ];
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const data = fallbackData({ fresh: mock.fresh });
  mock.state.start = { fallback: data };
  const routes = fallbackRoutes(mock, data);
  const failStatus = Number(mock.params.get('fail') || 0);
  const inner = mock.fetch;
  mock.fetch = async (input, init = {}) => {
    const res = await inner(input, init);
    if (res.status !== 404) return res;
    const url = new URL(typeof input === 'string' ? input : input.url, 'http://mock.local');
    const method = (init.method || 'GET').toUpperCase();
    const segs = url.pathname.split('/').filter(Boolean);
    // an owning section's route matched (and answered 404 itself): never shadow it
    if (mock.routes.some((r) => r.method === method && matchPattern(r.pattern, segs))) return res;
    for (const r of routes) {
      if (r.method !== method) continue;
      const params = matchPattern(r.pattern, segs);
      if (!params) continue;
      if (failStatus) return mock.error(failStatus, failStatus === 503 ? 'starting' : 'server_error');
      let body;
      if (typeof init.body === 'string' && init.body) {
        try {
          body = JSON.parse(init.body);
        } catch {
          body = undefined;
        }
      }
      const headers = Object.fromEntries(Object.entries(init.headers || {}).map(([k, v]) => [k.toLowerCase(), v]));
      const out = await r.handler({ params, query: Object.fromEntries(url.searchParams.entries()), body, headers });
      if (out instanceof Response) return out;
      if (out === null || out === undefined) return new Response(null, { status: 204 });
      return mock.json(200, out);
    }
    return res;
  };
}
