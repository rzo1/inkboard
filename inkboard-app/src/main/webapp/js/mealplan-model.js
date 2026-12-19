// Pure logic of the meal plan view (no DOM, no fetch): ISO weeks, day labels, swipe detection,
// entry drafts and the copy-conflict choice. Tested by editor/tests/mealplan.test.js.

const WEEK_RE = /^(\d{4})-W(\d{2})$/;
const DATE_RE = /^(\d{4})-(\d{2})-(\d{2})$/;
// Server limits in code points (MealEntry.MAX_TEXT_LENGTH / MAX_NOTES_LENGTH, LocalizedName.MAX_LENGTH),
// counted after the same whitespace normalization as the server.
export const MAX_TEXT = 200;
export const MAX_NOTES = 2000;
export const MAX_SLOT_NAME = 40;

/** maxlength (UTF-16 code units) for an input of {@code max} code points: room for surrogate pairs,
 *  so the code-point check with its dedicated message decides, not a silent cut-off. */
export {inputMaxLength} from './text-limits.js';

/** Validates slot names {de, en?}: {ok, body, error}. English falls back to German. */
export function slotNameDraft(de, en) {
  const name = (s) => (s || '').replace(/\s+/g, ' ').trim();
  const d = name(de);
  const e = name(en);
  if (d.length === 0) {
    return {ok: false, body: null, error: 'meal.slots.nameRequired'};
  }
  if ([...d].length > MAX_SLOT_NAME || [...e].length > MAX_SLOT_NAME) {
    return {ok: false, body: null, error: 'meal.error.slotNameTooLong'};
  }
  return {ok: true, body: {name: {de: d, en: e || d}}, error: null};
}

function utcDate(iso) {
  const m = DATE_RE.exec(iso || '');
  if (!m) {
    return null;
  }
  const d = new Date(Date.UTC(+m[1], +m[2] - 1, +m[3]));
  return d.getUTCFullYear() === +m[1] && d.getUTCMonth() === +m[2] - 1 && d.getUTCDate() === +m[3] ? d : null;
}

function isoDate(d) {
  return d.toISOString().slice(0, 10);
}

/** The ISO week id ('2026-W50') of a date 'YYYY-MM-DD', or null. */
export function isoWeekOf(date) {
  const d = utcDate(date);
  if (!d) {
    return null;
  }
  const day = (d.getUTCDay() + 6) % 7; // Monday = 0
  const thursday = new Date(d.getTime() + (3 - day) * 86400000);
  const year = thursday.getUTCFullYear();
  const jan4 = new Date(Date.UTC(year, 0, 4));
  const week1Monday = new Date(jan4.getTime() - ((jan4.getUTCDay() + 6) % 7) * 86400000);
  const number = 1 + Math.round((thursday.getTime() - 3 * 86400000 - week1Monday.getTime()) / (7 * 86400000));
  return `${year}-W${String(number).padStart(2, '0')}`;
}

/** The Monday 'YYYY-MM-DD' of an ISO week id, or null if the id is invalid. */
export function mondayOf(week) {
  const m = WEEK_RE.exec(week || '');
  if (!m) {
    return null;
  }
  const year = +m[1];
  const number = +m[2];
  const jan4 = new Date(Date.UTC(year, 0, 4));
  const monday = new Date(jan4.getTime() - ((jan4.getUTCDay() + 6) % 7) * 86400000 + (number - 1) * 7 * 86400000);
  const iso = isoDate(monday);
  return number >= 1 && isoWeekOf(iso) === week ? iso : null;
}

/** The week id {@code delta} weeks away, or null. */
export function shiftWeek(week, delta) {
  const monday = utcDate(mondayOf(week));
  return monday ? isoWeekOf(isoDate(new Date(monday.getTime() + delta * 7 * 86400000))) : null;
}

/** The URL hash of the meal plan, {@code week} null = the current week. */
export function mealsHash(week) {
  return week && mondayOf(week) ? `#/meals/${week}` : '#/meals';
}

/** The week of a meal plan hash ('#/meals/2026-W50'), null for '#/meals' or anything invalid. */
export function weekFromHash(hash) {
  const m = /^#\/meals\/(\d{4}-W\d{2})$/.exec(hash || '');
  return m && mondayOf(m[1]) ? m[1] : null;
}

/** Today's date 'YYYY-MM-DD' in an IANA zone (falls back to the browser zone for an unknown one). */
export function todayIn(zone, now = new Date()) {
  let format;
  try {
    format = new Intl.DateTimeFormat('en-CA', {timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit'});
  } catch (e) {
    format = new Intl.DateTimeFormat('en-CA', {year: 'numeric', month: '2-digit', day: '2-digit'});
  }
  const parts = Object.fromEntries(format.formatToParts(now).map((p) => [p.type, p.value]));
  return `${parts.year}-${parts.month}-${parts.day}`;
}

/** The browser's IANA zone, or null (then the server uses Europe/Berlin). */
export function browserZone() {
  try {
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    return /^[A-Za-z_]+(\/[A-Za-z0-9_+-]+)*$/.test(zone || '') ? zone : null;
  } catch (e) {
    return null;
  }
}

/** Short day label: DE "Mo 07.12.", EN "Mon 07/12". {@code weekdays} maps MON..SUN to names. */
export function dayLabel(date, lang, weekdays) {
  const m = DATE_RE.exec(date || '');
  if (!m) {
    return '';
  }
  const d = utcDate(date);
  const key = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'][d.getUTCDay()];
  const name = weekdays[key] || key;
  return lang === 'en' ? `${name} ${m[3]}/${m[2]}` : `${name} ${m[3]}.${m[2]}.`;
}

/** Whether a horizontal gesture counts as a swipe: -1 = next week (to the left), 1 = previous, 0 = none. */
export function swipeDirection(dx, dy, ms) {
  if (Math.abs(dx) < 60 || Math.abs(dx) < 2 * Math.abs(dy) || ms > 800) {
    return 0;
  }
  return dx < 0 ? -1 : 1;
}

/** Validates and normalizes a draft {text, notes}: {ok, body, error}. Empty text means "delete". */
export function entryDraft(text, notes) {
  const t = (text || '').replace(/\s+/g, ' ').trim();
  const n = (notes || '').trim();
  if (t.length === 0) {
    return {ok: true, remove: true, body: null, error: null};
  }
  if ([...t].length > MAX_TEXT) {
    return {ok: false, remove: false, body: null, error: 'meal.error.textTooLong'};
  }
  if ([...n].length > MAX_NOTES) {
    return {ok: false, remove: false, body: null, error: 'meal.error.notesTooLong'};
  }
  return {ok: true, remove: false, body: {text: t, notes: n.length === 0 ? null : n}, error: null};
}

/** True if the draft differs from the stored entry (null = no entry). */
export function draftChanged(entry, draft) {
  if (draft.remove) {
    return entry !== null && entry !== undefined;
  }
  return !entry || entry.text !== draft.body.text || (entry.notes || null) !== draft.body.notes;
}

/** Suggestions to show for an input: server results without the current text itself, at most {@code max}. */
export function visibleSuggestions(suggestions, current, max = 6) {
  const now = (current || '').trim().toLowerCase();
  if (now.length < 2) {
    return [];
  }
  return (suggestions || []).map((s) => s.text).filter((text) => text.toLowerCase() !== now).slice(0, max);
}

/** Calls {@code fn} after {@code ms} of quiet; the returned function has cancel(). Timers are injectable. */
// The default timers are wrapped: browsers throw "Illegal invocation" for setTimeout called as a method of another object.
export function debounce(fn, ms, timers = {set: (f, t) => setTimeout(f, t), clear: (h) => clearTimeout(h)}) {
  let handle = null;
  const debounced = (...args) => {
    if (handle !== null) {
      timers.clear(handle);
    }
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

/** Summary of a 409 copy conflict for the dialog: [{date, slotId, existing, incoming}]. */
export function conflictList(error) {
  const conflicts = error && error.current && Array.isArray(error.current.conflicts) ? error.current.conflicts : [];
  return conflicts.map((c) => ({
    date: c.date,
    slotId: c.slotId,
    existing: c.existing ? c.existing.text : '',
    incoming: c.incoming ? c.incoming.text : ''
  }));
}

/** A localized slot name {de, en} in the language (fallback de, then en, then the id). */
export function slotName(slot, lang) {
  const name = slot && slot.name;
  if (!name) {
    return slot ? slot.id : '';
  }
  return name[lang] || name.de || name.en || slot.id;
}
