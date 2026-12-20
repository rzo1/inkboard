// Mock endpoints of the section "Essensplan" (meals) for ?mock=1: the meal plan API of the server
// (MealPlanResource, /api/admin/mealplan/...) on synthetic data, relative to the mock clock (mock.now()).
//
// mock.state.meals (read by other sections, e.g. the start page's "Heute essen"):
//   slots: [{id, name: {de, en}, sortOrder, active}]   every slot, display order = sortOrder
//   entries: Map 'YYYY-MM-DD|slotId' -> {date, slotId, text, notes}
//   today(): 'YYYY-MM-DD' in the mock's time zone
//   day(date): [{slot, entry|null}] for the active slots (plus inactive ones with an entry) of that day
// With ?fresh=1 there are the three default slots (the server seeds them too) and no meals.

import { isoDay, addDays } from '../core/format.js';
import { isoWeekOf, mondayOf, shiftWeek, normalizeText, codePoints, MAX_TEXT, MAX_NOTES, MAX_SLOT_NAME } from '../sections/meals/model.js';

const BASE = '/api/admin/mealplan';
const SLOT_ID = /^[a-z][a-z0-9_-]{0,31}$/;
const WEEKDAY = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];

/** Synthetic meals relative to the Monday of the current week: [day offset, slot, text, notes?]. */
const SEED = [
  // the week before (for "Vorwoche übernehmen")
  [-7, 'lunch', 'Linsensuppe'], [-7, 'dinner', 'Ofenkartoffeln mit Quark'],
  [-6, 'dinner', 'Spaghetti mit Tomatensoße'],
  [-5, 'lunch', 'Gemüsecurry mit Reis'], [-5, 'dinner', 'Brotzeit'],
  [-4, 'dinner', 'Flammkuchen mit Lauch'],
  [-3, 'dinner', 'Pizza'],
  [-2, 'breakfast', 'Pfannkuchen'], [-2, 'dinner', 'Kürbissuppe'],
  [-1, 'breakfast', 'Rührei'], [-1, 'lunch', 'Käsespätzle'], [-1, 'snack', 'Apfelkuchen'],
  // this week
  [0, 'breakfast', 'Müsli'], [0, 'lunch', 'Linsensuppe'], [0, 'dinner', 'Brotzeit'],
  [1, 'lunch', 'Gemüsecurry mit Reis'], [1, 'dinner', 'Spaghetti mit Tomatensoße', 'Parmesan kaufen'],
  [2, 'dinner', 'Flammkuchen mit Lauch'],
  [3, 'lunch', 'Kartoffelsuppe'], [3, 'dinner', 'Gemüsepfanne'],
  [4, 'dinner', 'Pizza', 'Teig am Vormittag ansetzen'],
  [5, 'breakfast', 'Pfannkuchen'], [5, 'dinner', 'Käsespätzle'],
  [6, 'lunch', 'Kürbissuppe'],
  // next week
  [7, 'dinner', 'Ofenkartoffeln mit Quark'], [9, 'lunch', 'Linsensuppe'],
];

function defaultSlots(fresh) {
  const slots = [
    { id: 'breakfast', name: { de: 'Frühstück', en: 'Breakfast' }, sortOrder: 10, active: true },
    { id: 'lunch', name: { de: 'Mittagessen', en: 'Lunch' }, sortOrder: 20, active: true },
    { id: 'dinner', name: { de: 'Abendessen', en: 'Dinner' }, sortOrder: 30, active: true },
  ];
  if (!fresh) slots.push({ id: 'snack', name: { de: 'Kaffee und Kuchen', en: 'Afternoon snack' }, sortOrder: 40, active: false });
  return slots;
}

/** Like the server's MealSlot.suggestId: a slug of the German name, unique among `taken`. */
export function suggestId(name, taken) {
  const base = normalizeText(name).toLowerCase()
    .replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss')
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').replace(/^[^a-z]+/, '').slice(0, 28) || 'slot';
  let id = base;
  for (let i = 2; taken.has(id); i++) id = `${base}-${i}`;
  return id;
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const slots = defaultSlots(mock.fresh);
  const entries = new Map();
  const key = (date, slotId) => `${date}|${slotId}`;
  const today = () => isoDay(mock.now(), mock.timeZone);
  const sorted = () => [...slots].sort((a, b) => a.sortOrder - b.sortOrder || a.id.localeCompare(b.id));
  const slotById = (id) => slots.find((s) => s.id === id);

  if (!mock.fresh) {
    const monday = mondayOf(isoWeekOf(today()));
    for (const [offset, slotId, text, notes] of SEED) {
      const date = addDays(monday, offset);
      entries.set(key(date, slotId), { date, slotId, text, notes: notes ?? null });
    }
  }

  const entriesBetween = (from, to) => [...entries.values()].filter((e) => e.date >= from && e.date <= to);
  const shownSlots = (inWeek) => sorted().filter((s) => s.active || inWeek.some((e) => e.slotId === s.id));

  function day(date) {
    const inDay = entriesBetween(date, date);
    return shownSlots(inDay).map((slot) => ({ slot, entry: entries.get(key(date, slot.id)) ?? null }));
  }

  mock.state.meals = { slots, entries, today, day };

  const invalid = (field, message) => mock.error(400, 'validation_failed', { fields: { [field]: message } });

  function weekJson(week) {
    const monday = mondayOf(week);
    const sunday = addDays(monday, 6);
    const inWeek = entriesBetween(monday, sunday);
    const shown = shownSlots(inWeek);
    const days = [];
    for (let i = 0; i < 7; i++) {
      const date = addDays(monday, i);
      const e = {};
      for (const s of shown) {
        const entry = entries.get(key(date, s.id));
        if (entry) e[s.id] = { ...entry };
      }
      days.push({ date, weekday: WEEKDAY[new Date(`${date}T12:00:00Z`).getUTCDay()], entries: e });
    }
    return {
      week, year: Number(week.slice(0, 4)), number: Number(week.slice(6)), monday, sunday,
      previous: shiftWeek(week, -1), next: shiftWeek(week, 1), today: today(),
      slots: shown.map((s) => ({ ...s, name: { ...s.name } })), days,
    };
  }

  const validDate = (date) => /^\d{4}-\d{2}-\d{2}$/.test(date) && isoWeekOf(date) !== null;

  // ---- weeks
  mock.route('GET', `${BASE}/weeks/current`, () => weekJson(isoWeekOf(today())));
  mock.route('GET', `${BASE}/weeks/:week`, ({ params }) => (mondayOf(params.week) ? weekJson(params.week) : invalid('week', 'must be an ISO week such as 2026-W05')));
  mock.route('POST', `${BASE}/weeks/:week/copy`, ({ params, body }) => {
    const target = params.week;
    if (!mondayOf(target)) return invalid('week', 'must be an ISO week such as 2026-W05');
    const source = body?.from ?? shiftWeek(target, -1);
    if (!mondayOf(source)) return invalid('from', 'must be an ISO week such as 2026-W05');
    if (source === target) return invalid('from', 'must differ from the target week');
    const policy = body?.policy ?? 'fail';
    if (!['fail', 'skip-existing', 'overwrite'].includes(policy)) return invalid('policy', 'must be one of fail, skip-existing, overwrite');
    const sMon = mondayOf(source);
    const tMon = mondayOf(target);
    const plan = [];
    const conflicts = [];
    const result = { source, target, written: 0, copied: [], overwritten: [], skippedConflicts: [], unchanged: [], skippedInactive: [] };
    for (const e of entriesBetween(sMon, addDays(sMon, 6))) {
      const offset = Math.round((Date.parse(`${e.date}T12:00:00Z`) - Date.parse(`${sMon}T12:00:00Z`)) / 86400000);
      const incoming = { date: addDays(tMon, offset), slotId: e.slotId, text: e.text, notes: e.notes };
      if (!slotById(e.slotId)?.active) {
        result.skippedInactive.push(incoming);
        continue;
      }
      const existing = entries.get(key(incoming.date, incoming.slotId));
      if (!existing) plan.push(['copy', incoming]);
      else if (existing.text === incoming.text && (existing.notes ?? null) === (incoming.notes ?? null)) result.unchanged.push(existing);
      else conflicts.push({ date: incoming.date, slotId: incoming.slotId, incoming, existing: { ...existing } });
    }
    if (conflicts.length && policy === 'fail') {
      return mock.json(409, { code: 'conflict', message: 'The target week has other meals in these slots', current: { conflicts } });
    }
    for (const [, incoming] of plan) {
      entries.set(key(incoming.date, incoming.slotId), incoming);
      result.copied.push(incoming);
    }
    for (const c of conflicts) {
      if (policy === 'overwrite') {
        entries.set(key(c.date, c.slotId), c.incoming);
        result.overwritten.push(c);
      } else result.skippedConflicts.push(c);
    }
    result.written = result.copied.length + result.overwritten.length;
    return result;
  });

  // ---- entries
  const checkEntry = (params) => {
    if (!validDate(params.date)) return invalid('date', 'must be a date YYYY-MM-DD');
    return null;
  };
  mock.route('GET', `${BASE}/entries/:date/:slotId`, ({ params }) => checkEntry(params)
    ?? (entries.get(key(params.date, params.slotId)) ?? mock.error(404, 'not_found')));
  mock.route('PUT', `${BASE}/entries/:date/:slotId`, ({ params, body, query, headers }) => {
    const bad = checkEntry(params);
    if (bad) return bad;
    const createOnlyFlag = query.createOnly;
    if (createOnlyFlag !== undefined && !['', 'true', 'false'].includes(createOnlyFlag)) return invalid('createOnly', 'must be true or false');
    const createOnly = createOnlyFlag === 'true' || String(headers['if-none-match'] ?? '').trim() === '*';
    if (typeof body?.text !== 'string') return invalid('text', 'required');
    const text = normalizeText(body.text);
    const notes = typeof body.notes === 'string' && body.notes.trim() ? body.notes.trim() : null;
    if (!text) return invalid('text', 'must not be blank');
    if (codePoints(text) > MAX_TEXT) return invalid('text', `must have at most ${MAX_TEXT} characters`);
    if (notes && codePoints(notes) > MAX_NOTES) return invalid('notes', `must have at most ${MAX_NOTES} characters`);
    const slot = slotById(params.slotId);
    if (!SLOT_ID.test(params.slotId)) return invalid('slotId', 'invalid');
    if (!slot) return invalid('slotId', 'unknown');
    if (!slot.active) return invalid('slotId', 'inactive');
    const k = key(params.date, params.slotId);
    if (createOnly && entries.has(k)) {
      return mock.json(409, { code: 'conflict', message: 'The meal was saved meanwhile by someone else', current: { ...entries.get(k) } });
    }
    const entry = { date: params.date, slotId: params.slotId, text, notes };
    entries.set(k, entry);
    return { ...entry };
  });
  mock.route('DELETE', `${BASE}/entries/:date/:slotId`, ({ params }) => {
    const bad = checkEntry(params);
    if (bad) return bad;
    if (!entries.delete(key(params.date, params.slotId))) return mock.error(404, 'not_found');
    return null;
  });

  // ---- suggestions (like MealAutocomplete: most used first, then most recent; prefix before word before inner match)
  mock.route('GET', `${BASE}/suggestions`, ({ query }) => {
    const limit = query.limit === undefined ? 8 : Number(query.limit);
    if (!Number.isInteger(limit) || limit < 1 || limit > 50) return invalid('limit', 'must be 1..50');
    const fold = (s) => normalizeText(s).toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/ß/g, 'ss');
    const byText = new Map();
    for (const e of entries.values()) {
      const k = fold(e.text);
      const c = byText.get(k) ?? { text: e.text, count: 0, lastUsed: e.date, key: k };
      c.count += 1;
      if (e.date >= c.lastUsed) {
        c.lastUsed = e.date;
        c.text = e.text;
      }
      byText.set(k, c);
    }
    const all = [...byText.values()].sort((a, b) => b.count - a.count || b.lastUsed.localeCompare(a.lastUsed) || a.key.localeCompare(b.key));
    const q = fold(query.q ?? '');
    const rank = (c) => {
      const i = c.key.indexOf(q);
      if (i === 0) return 0;
      if (i > 0 && c.key[i - 1] === ' ') return 1;
      return i > 0 ? 2 : -1;
    };
    const hits = q ? all.filter((c) => rank(c) >= 0).sort((a, b) => rank(a) - rank(b)) : all;
    return hits.slice(0, limit).map(({ text, count, lastUsed }) => ({ text, count, lastUsed }));
  });

  // ---- slots
  const slotJson = (s) => ({ ...s, name: { ...s.name } });
  const readName = (name) => {
    if (typeof name === 'string') name = { de: name };
    if (!name || typeof name !== 'object' || typeof name.de !== 'string') return { error: invalid('name', 'required') };
    const de = normalizeText(name.de);
    const en = normalizeText(name.en ?? '') || de;
    if (!de) return { error: invalid('name', 'must not be blank') };
    if (codePoints(de) > MAX_SLOT_NAME || codePoints(en) > MAX_SLOT_NAME) return { error: invalid('name', `must have at most ${MAX_SLOT_NAME} characters`) };
    return { name: { de, en } };
  };
  mock.route('GET', `${BASE}/slots`, () => sorted().map(slotJson));
  mock.route('POST', `${BASE}/slots`, ({ body }) => {
    const { name, error } = readName(body?.name);
    if (error) return error;
    const taken = new Set(slots.map((s) => s.id));
    const id = body?.id ?? suggestId(name.de, taken);
    if (!SLOT_ID.test(id)) return invalid('id', 'must match [a-z][a-z0-9_-]{0,31}');
    if (taken.has(id)) return mock.json(409, { code: 'slot_exists', message: `slot ${id} exists`, fields: { id: 'exists' } });
    const slot = { id, name, sortOrder: Math.max(0, ...slots.map((s) => s.sortOrder)) + 10, active: body?.active !== false };
    slots.push(slot);
    return mock.json(201, slotJson(slot));
  });
  mock.route('PUT', `${BASE}/slots/order`, ({ body }) => {
    const ids = body?.ids;
    if (!Array.isArray(ids)) return invalid('ids', 'required');
    if (ids.length !== slots.length || new Set(ids).size !== ids.length || ids.some((id) => !slotById(id))) return invalid('ids', 'must list every slot once');
    ids.forEach((id, i) => {
      slotById(id).sortOrder = (i + 1) * 10;
    });
    return sorted().map(slotJson);
  });
  mock.route('PATCH', `${BASE}/slots/:id`, ({ params, body }) => {
    const slot = slotById(params.id);
    if (!slot) return mock.error(404, 'not_found');
    if (body?.name !== undefined && body?.name !== null) {
      const { name, error } = readName(body.name);
      if (error) return error;
      slot.name = name;
    }
    if (typeof body?.active === 'boolean') slot.active = body.active;
    return slotJson(slot);
  });
  mock.route('DELETE', `${BASE}/slots/:id`, ({ params }) => {
    const i = slots.findIndex((s) => s.id === params.id);
    if (i < 0) return mock.error(404, 'not_found');
    if ([...entries.values()].some((e) => e.slotId === params.id)) return mock.error(409, 'slot_in_use');
    slots.splice(i, 1);
    return null;
  });
}
