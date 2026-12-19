// Pure logic of the section "Essensplan" (meals): ISO weeks, drafts and limits of meal entries and slot names, the
// "next free slot", swipe detection, suggestions and the copy conflicts. No DOM, no fetch: tested under node
// (ui/tests/meals.test.js). Server limits: MealEntry.MAX_TEXT_LENGTH / MAX_NOTES_LENGTH, LocalizedName.MAX_LENGTH
// (in code points, after the server's whitespace normalisation).

export const MAX_TEXT = 200;
export const MAX_NOTES = 2000;
export const MAX_SLOT_NAME = 40;

const WEEK_RE = /^(\d{4})-W(\d{2})$/;
const DATE_RE = /^(\d{4})-(\d{2})-(\d{2})$/;

/** Number of code points (an emoji counts once, like on the server). */
export function codePoints(s) {
  return [...String(s ?? '')].length;
}

/** maxlength (UTF-16 units) for a field of `max` code points: room for surrogate pairs, so the code-point check
 *  with its own message decides, never a silent cut-off. */
export function inputMaxLength(max) {
  return max * 2;
}

function utcDate(iso) {
  const m = DATE_RE.exec(iso || '');
  if (!m) return null;
  const d = new Date(Date.UTC(+m[1], +m[2] - 1, +m[3]));
  return d.getUTCFullYear() === +m[1] && d.getUTCMonth() === +m[2] - 1 && d.getUTCDate() === +m[3] ? d : null;
}

const isoDate = (d) => d.toISOString().slice(0, 10);

/** The ISO week id ('2026-W51') of a date 'YYYY-MM-DD', or null. */
export function isoWeekOf(date) {
  const d = utcDate(date);
  if (!d) return null;
  const day = (d.getUTCDay() + 6) % 7; // Monday = 0
  const thursday = new Date(d.getTime() + (3 - day) * 86400000);
  const year = thursday.getUTCFullYear();
  const jan4 = new Date(Date.UTC(year, 0, 4));
  const week1Monday = new Date(jan4.getTime() - ((jan4.getUTCDay() + 6) % 7) * 86400000);
  const number = 1 + Math.round((thursday.getTime() - 3 * 86400000 - week1Monday.getTime()) / (7 * 86400000));
  return `${String(year).padStart(4, '0')}-W${String(number).padStart(2, '0')}`;
}

/** The Monday 'YYYY-MM-DD' of an ISO week id, or null if the id is invalid. */
export function mondayOf(week) {
  const m = WEEK_RE.exec(week || '');
  if (!m) return null;
  const year = +m[1];
  const number = +m[2];
  if (year < 1 || number < 1) return null;
  const jan4 = new Date(Date.UTC(year, 0, 4));
  jan4.setUTCFullYear(year); // years < 100
  const monday = new Date(jan4.getTime() - ((jan4.getUTCDay() + 6) % 7) * 86400000 + (number - 1) * 7 * 86400000);
  const iso = isoDate(monday);
  return isoWeekOf(iso) === week ? iso : null;
}

/** A valid week id from a query value, else null ('2026-W51' -> '2026-W51', '2026-W99' -> null). */
export function parseWeek(value) {
  return mondayOf(value) ? value : null;
}

/** The week id `delta` weeks away, or null. */
export function shiftWeek(week, delta) {
  const monday = utcDate(mondayOf(week));
  return monday ? isoWeekOf(isoDate(new Date(monday.getTime() + delta * 7 * 86400000))) : null;
}

/** Whether a horizontal gesture counts as a swipe: -1 = to the left (next week), 1 = to the right (previous), 0 = none. */
export function swipeDirection(dx, dy, ms) {
  if (Math.abs(dx) < 60 || Math.abs(dx) < 2 * Math.abs(dy) || ms > 800) return 0;
  return dx < 0 ? -1 : 1;
}

/** Collapses whitespace like the server (TextNormalizer) for the single-line meal text. */
export function normalizeText(s) {
  return String(s ?? '').replace(/\s+/g, ' ').trim();
}

/**
 * Validates and normalises a meal: {ok, body: {text, notes}, error}. `error` is a message key of this section.
 * An empty text is an error here: deleting is its own action ("Eintrag löschen").
 */
export function entryDraft(text, notes) {
  const t = normalizeText(text);
  const n = String(notes ?? '').trim();
  if (!t) return { ok: false, body: null, error: 'meals.error.textRequired', field: 'text' };
  if (codePoints(t) > MAX_TEXT) return { ok: false, body: null, error: 'meals.error.textTooLong', field: 'text' };
  if (codePoints(n) > MAX_NOTES) return { ok: false, body: null, error: 'meals.error.notesTooLong', field: 'notes' };
  return { ok: true, body: { text: t, notes: n ? n : null }, error: null };
}

/** True if a valid draft body differs from the stored entry (null = no entry). */
export function draftChanged(entry, body) {
  if (!entry) return true;
  return entry.text !== body.text || (entry.notes || null) !== (body.notes || null);
}

/** Validates slot names {de, en}: {ok, body: {name: {de, en}}, error, field}. English falls back to German. */
export function slotNameDraft(de, en) {
  const d = normalizeText(de);
  const e = normalizeText(en);
  if (!d) return { ok: false, body: null, error: 'meals.slots.error.nameRequired', field: 'nameDe' };
  if (codePoints(d) > MAX_SLOT_NAME) return { ok: false, body: null, error: 'meals.slots.error.nameTooLong', field: 'nameDe' };
  if (codePoints(e) > MAX_SLOT_NAME) return { ok: false, body: null, error: 'meals.slots.error.nameTooLong', field: 'nameEn' };
  return { ok: true, body: { name: { de: d, en: e || d } }, error: null };
}

/** The slot name in a language (fallback German, English, the id). */
export function slotName(slot, lang) {
  const name = slot && slot.name;
  if (!name) return slot ? String(slot.id) : '';
  if (typeof name === 'string') return name;
  return name[lang] || name.de || name.en || slot.id;
}

/**
 * The slots a week shows: the active ones plus inactive ones that still have an entry in this week (so the entry
 * can be seen and deleted). Display order of the server.
 * @param {{slots: object[], days: Array<{entries: object}>}} week
 */
export function visibleSlots(week) {
  const slots = Array.isArray(week?.slots) ? week.slots : [];
  const days = Array.isArray(week?.days) ? week.days : [];
  return slots.filter((s) => s.active || days.some((d) => d.entries && d.entries[s.id]));
}

/** The entry of a day and slot, or null. */
export function entryAt(week, date, slotId) {
  const day = (week?.days ?? []).find((d) => d.date === date);
  return (day && day.entries && day.entries[slotId]) || null;
}

/**
 * The next empty, active slot after (date, slotId) in reading order (day by day, slots in display order), within
 * the week; wraps around to the start of the week. Null when every active slot is filled.
 * @returns {{date: string, slotId: string}|null}
 */
export function nextFreeSlot(week, date, slotId) {
  const active = (week?.slots ?? []).filter((s) => s.active);
  const order = [];
  for (const d of week?.days ?? []) for (const s of active) order.push({ date: d.date, slotId: s.id });
  if (!order.length) return null;
  const start = order.findIndex((o) => o.date === date && o.slotId === slotId);
  for (let i = 1; i <= order.length; i++) {
    const o = order[(start + i + order.length) % order.length];
    if (o.date === date && o.slotId === slotId) continue;
    if (!entryAt(week, o.date, o.slotId)) return o;
  }
  return null;
}

/** Stores an entry (or null = deleted) in the week model; returns the model. */
export function putEntry(week, date, slotId, entry) {
  const day = (week?.days ?? []).find((d) => d.date === date);
  if (!day) return week;
  day.entries = { ...(day.entries ?? {}) };
  if (entry) day.entries[slotId] = entry;
  else delete day.entries[slotId];
  return week;
}

/** Number of filled cells of a week. */
export function filledCount(week) {
  return (week?.days ?? []).reduce((n, d) => n + Object.keys(d.entries ?? {}).length, 0);
}

/**
 * Suggestion texts to show as chips: the server's suggestions without the text that is already typed (case
 * insensitive) and without duplicates, at most `max`.
 */
export function suggestionTexts(suggestions, current, max = 8) {
  const now = normalizeText(current).toLowerCase();
  const seen = new Set();
  const out = [];
  for (const s of Array.isArray(suggestions) ? suggestions : []) {
    const text = typeof s === 'string' ? s : s?.text;
    if (!text) continue;
    const key = text.toLowerCase();
    if (key === now || seen.has(key)) continue;
    seen.add(key);
    out.push(text);
    if (out.length >= max) break;
  }
  return out;
}

/**
 * The conflicts of a 409 copy answer: [{date, slotId, existing, incoming, notesOnly}] (texts). `notesOnly`: the
 * texts are the same and only the note would change (the server counts text and note).
 */
export function copyConflicts(error) {
  const list = error && error.current && Array.isArray(error.current.conflicts) ? error.current.conflicts : [];
  return list.map((c) => {
    const existing = c.existing ? c.existing.text : '';
    const incoming = c.incoming ? c.incoming.text : '';
    return { date: c.date, slotId: c.slotId, existing, incoming, notesOnly: existing === incoming };
  });
}

/** Calls `fn` after `ms` of quiet; the returned function has cancel(). Timers are injectable for tests. */
export function debounce(fn, ms, timers = { set: (f, t) => setTimeout(f, t), clear: (x) => clearTimeout(x) }) {
  let handle = null;
  const debounced = (...args) => {
    if (handle !== null) timers.clear(handle);
    handle = timers.set(() => {
      handle = null;
      fn(...args);
    }, ms);
  };
  debounced.cancel = () => {
    if (handle !== null) {
      timers.clear(handle);
      handle = null;
    }
  };
  return debounced;
}

/** The order of slot ids after moving `id` by `delta` (-1 up, +1 down); null if it cannot move. */
export function movedOrder(slots, id, delta) {
  const ids = (slots ?? []).map((s) => s.id);
  const i = ids.indexOf(id);
  const j = i + delta;
  if (i < 0 || j < 0 || j >= ids.length) return null;
  [ids[i], ids[j]] = [ids[j], ids[i]];
  return ids;
}
