// Pure logic of the start page (no DOM, no fetch): greeting, device problems, today's meals, the to-dos due today,
// the next waste pickup and the "Erste Schritte" progress. Unit tested in ui/tests/start.test.js (node and browser).

/** Greeting key by the hour (0–23) of the household's local time. */
export function greetingKey(hour) {
  if (hour < 11) return 'start.greeting.morning';
  if (hour < 18) return 'start.greeting.day';
  return 'start.greeting.evening';
}

/** The hour (0–23) of `date` in `timeZone`. */
export function hourIn(date, timeZone) {
  const text = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', hourCycle: 'h23', timeZone }).format(date);
  const n = Number(text);
  return Number.isFinite(n) ? n % 24 : 0;
}

/** Whole days from ISO day `from` to ISO day `to` ('2026-12-19' → '2026-12-22' = 3). */
export function dayDiff(from, to) {
  const a = Date.parse(`${from}T12:00:00Z`);
  const b = Date.parse(`${to}T12:00:00Z`);
  if (!Number.isFinite(a) || !Number.isFinite(b)) return NaN;
  return Math.round((b - a) / 86400000);
}

// ------------------------------------------------------------------ devices

const FLAG_KIND = { BATTERY_LOW: 'batteryLow', SCRIPT_OUTDATED: 'scriptOutdated', RESOLUTION_MISMATCH: 'resolutionMismatch' };

/** Warning kinds of the server's flags ('BATTERY_LOW' → 'batteryLow'), unknown flags left out. */
export function warningKinds(flags) {
  return (Array.isArray(flags) ? flags : []).map((f) => FLAG_KIND[String(f).toUpperCase()]).filter(Boolean);
}

/**
 * The start page's view of one device of GET /api/admin/status.
 * `problem`: late, offline or any warning (the amber card). A device that was never seen is not a problem but a setup
 * step (`setup`).
 */
export function deviceView(t) {
  const state = String(t?.state ?? 'NEVER_SEEN').toUpperCase();
  const warnings = warningKinds(t?.flags);
  const level = t?.battery === null || t?.battery === undefined || t?.battery === '' ? null : Number(t.battery);
  return {
    id: String(t?.id ?? ''),
    name: String(t?.name ?? ''),
    state,
    warnings,
    battery: Number.isFinite(level) ? level : null,
    charging: t?.charging === true,
    lastSeen: t?.lastSeen ?? null,
    problem: state === 'LATE' || state === 'OFFLINE' || warnings.length > 0,
    setup: state === 'NEVER_SEEN',
  };
}

/** Devices in display order: problems first, then never seen, then the rest; by name within. */
export function sortDevices(devices) {
  const rank = (d) => (d.problem ? 0 : d.setup ? 1 : 2);
  return [...devices].sort((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name));
}

// ------------------------------------------------------------------ meals

/** The slot's name in the UI language ({de, en} or a plain string), falling back to German, then the id. */
export function slotName(slot, lang) {
  const n = slot?.name;
  if (n && typeof n === 'object') return (lang === 'en' && n.en) || n.de || n.en || String(slot.id ?? '');
  return typeof n === 'string' && n ? n : String(slot?.id ?? '');
}

/**
 * Today's meals from a week of GET /api/admin/mealplan/weeks/current: the active slots in order, each with the entry
 * of `today` (or null). `today` defaults to the week's own `today`.
 * @returns {{date: string|null, rows: Array<{slot: object, entry: object|null}>}}
 */
export function todayMeals(week, today = week?.today) {
  const day = (week?.days ?? []).find((d) => d.date === today) ?? null;
  const slots = (week?.slots ?? []).filter((s) => s.active !== false)
    .sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0));
  const entries = day?.entries ?? {};
  return { date: day ? day.date : today ?? null, rows: slots.map((slot) => ({ slot, entry: entries[slot.id] ?? null })) };
}

/** The conflicts of a 409 of POST …/weeks/{week}/copy (error.current.conflicts), [] if none. */
export function copyConflicts(err) {
  const c = err?.current?.conflicts ?? err?.current;
  return Array.isArray(c) ? c : [];
}

/**
 * What undoes a copy of a week (the answer of POST …/weeks/{week}/copy): the copied entries are deleted, the
 * overwritten ones get their previous text back. Each op carries `expect`, the meal the copy wrote: the undo only
 * touches a slot that still holds exactly that (see undoStep), so an edit made after the copy is never lost.
 * @returns {Array<{method: 'DELETE'|'PUT', date: string, slotId: string, expect: {text: string, notes: string|null},
 *   body?: {text: string, notes: string|null}}>}
 */
export function copyUndoOps(result) {
  const ops = (result?.copied ?? []).map((e) => ({ method: 'DELETE', date: e.date, slotId: e.slotId,
    expect: { text: e.text, notes: e.notes ?? null } }));
  for (const c of result?.overwritten ?? []) {
    const old = c.existing ?? {};
    const inc = c.incoming ?? {};
    ops.push({ method: 'PUT', date: c.date ?? old.date, slotId: c.slotId ?? old.slotId,
      expect: { text: inc.text, notes: inc.notes ?? null }, body: { text: old.text, notes: old.notes ?? null } });
  }
  return ops;
}

/** Same meal (text and note; an empty note equals none). */
export function sameMeal(a, b) {
  if (!a || !b) return false;
  return String(a.text ?? '') === String(b.text ?? '') && String(a.notes ?? '') === String(b.notes ?? '');
}

/**
 * What one undo op does with the slot as it is now (`current`: the entry, null if empty):
 * 'apply' when it still holds what the copy wrote; 'done' when there is nothing left to undo (a copied entry that is
 * gone already); 'skip' when someone changed it after the copy (or emptied an overwritten slot): that change stays.
 * @returns {'apply'|'done'|'skip'}
 */
export function undoStep(op, current) {
  if (!current) return op.method === 'DELETE' ? 'done' : 'skip';
  return sameMeal(current, op.expect) ? 'apply' : 'skip';
}

/** maxlength (UTF-16 code units) for a field the server limits to `max` code points: room for surrogate pairs. */
export function inputMaxLength(max) {
  return String(max * 2);
}

/** Length in code points, as the server counts its text limits. */
export function codePointLength(text) {
  return [...String(text ?? '')].length;
}

/** Server text limits (code points): meal text and note (MealEntry), to-do title (TodoContent). */
export const LIMITS = Object.freeze({ mealText: 200, mealNotes: 2000, todoTitle: 200 });

// ------------------------------------------------------------------ to-dos

/**
 * The open to-dos that are due today or overdue, overdue first (oldest first), then today's (timed ones by time, then
 * the untimed ones), high priority first among equals; the server's list order otherwise.
 * @param {Array<object>} items GET /api/admin/todos?status=open
 * @param {string} today ISO day of the household
 */
export function dueTodos(items, today) {
  const due = (items ?? []).filter((it) => !it.done && it.due?.date && it.due.date <= today);
  return due.map((it, i) => ({ it, i })).sort((a, b) => {
    const da = a.it.due.date;
    const db = b.it.due.date;
    if (da !== db) return da < db ? -1 : 1;
    const ta = a.it.due.time ?? '99:99';
    const tb = b.it.due.time ?? '99:99';
    if (ta !== tb) return ta < tb ? -1 : 1;
    const pa = a.it.priority === 'high' ? 0 : 1;
    const pb = b.it.priority === 'high' ? 0 : 1;
    return pa - pb || a.i - b.i;
  }).map((x) => x.it);
}

/** 'overdue' | 'today' | 'later' | null (no due date) of an item relative to `today`. */
export function dueKind(item, today) {
  const d = item?.due?.date;
  if (!d) return null;
  if (d < today) return 'overdue';
  if (d === today) return 'today';
  return 'later';
}

/** The body of POST /api/admin/todos for a quick add: due today, owner person id or null (household). */
export function quickTodo(title, personId, today) {
  return { title: String(title ?? '').trim(), personId: personId || null, notes: null, priority: 'normal', due: { date: today, time: null } };
}

// ------------------------------------------------------------------ waste

/**
 * The next pickup day of GET /api/admin/waste/upcoming: {date, days (from today), items, putOutTonight} or null.
 * `putOutTonight`: the pickup is tomorrow and something goes to the kerb.
 */
export function nextPickup(upcoming, today = upcoming?.today) {
  const days = (upcoming?.days ?? []).filter((d) => d.date >= today && (d.items ?? []).length);
  const first = days[0];
  if (!first) return null;
  const diff = dayDiff(today, first.date);
  return { date: first.date, days: diff, items: first.items, putOutTonight: diff === 1 && first.items.some((i) => i.putOut) };
}

/** Sprite icon of a waste type (the sprite has no per-type icons, so the shapes are generic). */
export function wasteIcon(type) {
  return { organic: 'leaf', paper: 'journal-text', glass: 'cup-straw', packaging: 'box-seam', bulky: 'truck', green: 'tree', hazardous: 'exclamation-triangle' }[type] ?? 'trash3';
}

// ------------------------------------------------------------------ first steps

/**
 * Progress of a new installation.
 * @param {{persons: number, devices: number, pages: number, seen: number}} counts seen = devices that fetched once
 * @returns {{steps: Array<{id: string, done: boolean}>, done: number, show: boolean, fresh: boolean}}
 *          show: the card is shown while no device exists, none has a page, or none has ever fetched an image
 */
export function firstSteps(counts) {
  const steps = [
    { id: 'persons', done: counts.persons > 0 },
    { id: 'device', done: counts.devices > 0 },
    { id: 'page', done: counts.pages > 0 },
    { id: 'kindle', done: counts.seen > 0 },
  ];
  const done = steps.filter((s) => s.done).length;
  return { steps, done, fresh: counts.devices === 0, show: counts.devices === 0 || counts.pages === 0 || counts.seen === 0 };
}
