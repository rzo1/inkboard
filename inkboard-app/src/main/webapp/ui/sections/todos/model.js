// Pure logic of the section "Aufgaben" (todos): owners and filters, due states in the household's time zone, recently
// done, reorder requests and request bodies. No DOM; unit tested under node (ui/tests/todos.test.js).
//
// Server shapes (dev.inkboard.todo.web.TodoJson):
//   Todo = {id, personId: "1" | null, title, notes | null, due: {date: "YYYY-MM-DD", time: "HH:mm" | null} | null,
//           priority: "normal" | "high", done, doneAt: ISO | null, createdAt: ISO, version}
//   GET /api/admin/todos/lists -> [{personId, open, done, items: Todo[]}] (every person, then the household)

import { parseTime } from '../../components/timefield.js';

/** Key of the household (shared) list in filters and selects. */
export const SHARED = 'shared';
/** Filter value of "all lists". */
export const ALL = 'all';
/** Title and notes limits of the server (TodoContent), in code points. */
export const MAX_TITLE = 200;
export const MAX_NOTES = 2000;
/** "Zuletzt erledigt": done items of the last RECENT_DAYS days, at most RECENT_MAX unless expanded. */
export const RECENT_DAYS = 7;
export const RECENT_MAX = 5;

/** 'shared' for the household (null), else the person id as a string. */
export function ownerKey(personId) {
  return personId === null || personId === undefined || personId === '' ? SHARED : String(personId);
}

/** The personId of an owner key (null for the household). */
export function personIdOf(key) {
  return key === SHARED || key === null || key === undefined ? null : String(key);
}

/** Wall clock in a time zone: {day: 'YYYY-MM-DD', time: 'HH:mm'}. */
export function wallClock(now, timeZone) {
  const parts = Object.fromEntries(new Intl.DateTimeFormat('en-CA', {
    timeZone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(now).map((p) => [p.type, p.value]));
  return { day: `${parts.year}-${parts.month}-${parts.day}`, time: `${parts.hour}:${parts.minute}` };
}

/** Whole days from `today` to `day` (both 'YYYY-MM-DD'). */
export function dayOffset(day, today) {
  return Math.round((Date.parse(`${day}T12:00:00Z`) - Date.parse(`${today}T12:00:00Z`)) / 86400000);
}

/**
 * 'overdue' | 'today' | 'upcoming' | null for an open item's due date. A due time today that has passed (or is now)
 * counts as overdue, like on the Kindle.
 * @param {{date: string, time?: string|null}|null} due
 * @param {{day: string, time: string}} clock see {@link wallClock}
 */
export function dueState(due, clock) {
  if (!due || !due.date) return null;
  if (due.date < clock.day) return 'overdue';
  if (due.date > clock.day) return 'upcoming';
  return due.time && due.time <= clock.time ? 'overdue' : 'today';
}

/**
 * The lists to show as owners: every active person (in sort order), inactive and unknown persons only while their
 * list has items, the household last.
 * @param {Array<{personId: string|null, items: object[]}>} lists
 * @param {Array<{id: string, name: string, active: boolean, sortOrder?: number}>} persons
 * @returns {Array<{key: string, personId: string|null, person: object|null, items: object[], open: number, done: number}>}
 */
export function buildOwners(lists, persons) {
  const byKey = new Map((lists ?? []).map((l) => [ownerKey(l.personId), l.items ?? []]));
  const sorted = [...(persons ?? [])].sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0));
  const out = [];
  const add = (key, person) => {
    const items = byKey.get(key) ?? [];
    out.push({ key, personId: personIdOf(key), person, items, open: items.filter((i) => !i.done).length, done: items.filter((i) => i.done).length });
  };
  for (const p of sorted) {
    const key = ownerKey(p.id);
    if (p.active !== false || (byKey.get(key) ?? []).length) add(key, p);
  }
  for (const key of byKey.keys()) {
    if (key !== SHARED && !out.some((o) => o.key === key) && (byKey.get(key) ?? []).length) add(key, null);
  }
  add(SHARED, null);
  return out;
}

/** Recounts an owner's open/done after its items changed. */
export function recount(owner) {
  owner.open = owner.items.filter((i) => !i.done).length;
  owner.done = owner.items.filter((i) => i.done).length;
  return owner;
}

/** A valid filter for these owners: 'all', or the key of an existing owner. */
export function normalizeFilter(filter, owners) {
  if (filter === ALL) return ALL;
  return owners.some((o) => o.key === filter) ? filter : ALL;
}

/** The owners a filter shows. */
export function visibleOwners(owners, filter) {
  return filter === ALL ? owners : owners.filter((o) => o.key === filter);
}

/**
 * Done items of the visible owners, newest first: `recent` = done within RECENT_DAYS before `now`, `all` = every one.
 * Items without doneAt count as old.
 */
export function doneItems(owners, now, days = RECENT_DAYS) {
  const all = owners.flatMap((o) => o.items.filter((i) => i.done).map((item) => ({ item, owner: o })))
    .sort((a, b) => String(b.item.doneAt ?? '').localeCompare(String(a.item.doneAt ?? '')));
  const limit = now.getTime() - days * 86400000;
  const recent = all.filter(({ item }) => item.doneAt && Date.parse(item.doneAt) >= limit);
  return { recent, all };
}

/**
 * The position request after a drag: the open items of one list in their new order and the moved item's id.
 * Returns {move: 'after', anchorId} (behind the new predecessor) or {move: 'before', anchorId} (first), or null if
 * nothing moved.
 * @param {string[]} newOrder ids of the open items after the drop
 * @param {string[]} oldOrder ids before the drag
 * @param {string} id the moved item
 */
export function dropRequest(newOrder, oldOrder, id) {
  if (newOrder.length !== oldOrder.length || newOrder.indexOf(id) === oldOrder.indexOf(id)) return null;
  const at = newOrder.indexOf(id);
  if (at < 0) return null;
  if (at > 0) return { move: 'after', anchorId: newOrder[at - 1] };
  if (newOrder.length < 2) return null;
  return { move: 'before', anchorId: newOrder[1] };
}

/**
 * The position request of "Nach oben" (dir -1) / "Nach unten" (dir +1) among the open items of the item's list, or
 * null at the ends (and for done items).
 */
export function stepRequest(openItems, id, dir) {
  const i = openItems.findIndex((x) => x.id === id);
  if (i < 0) return null;
  const j = i + dir;
  if (j < 0 || j >= openItems.length) return null;
  return dir < 0 ? { move: 'before', anchorId: openItems[j].id } : { move: 'after', anchorId: openItems[j].id };
}

/** Code points of a string: the shared helper. */
import { codePoints } from '../../components/text.js';

export { codePoints };

/** 'required' | 'tooLong' | null for a title (whitespace collapsed like the server, so never stricter). */
export function titleProblem(text) {
  const t = String(text ?? '').replace(/\s+/g, ' ').trim();
  if (!t) return 'required';
  return codePoints(t) > MAX_TITLE ? 'tooLong' : null;
}

/** 'tooLong' | null for the notes. */
export function notesProblem(text) {
  return codePoints(String(text ?? '').trim()) > MAX_NOTES ? 'tooLong' : null;
}

/**
 * The due time as the server wants it ("HH:mm" or null). The own time field only rewrites "730" / "7" / "18.00" on
 * blur, and Enter (or Android's Go key) submits without a blur, so the typed text is normalized here once more.
 * Something unparseable goes out as typed (validateForm has refused it already; the server answers 400).
 * @param {string} [typed]
 */
export function dueTime(typed) {
  const raw = String(typed ?? '').trim();
  if (!raw) return null;
  const r = parseTime(raw);
  return r.ok ? r.value || null : raw;
}

/**
 * The PUT/POST body of the sheet. `personId` is only sent when it differs from the item's owner (the server then
 * appends the item to the end of the new list); for a new item (no `item`) always.
 * @param {{title: string, notes: string, date: string, time: string, priority: string, owner: string}} v
 * @param {object} [item] the item being edited
 */
export function itemBody(v, item) {
  const body = {
    title: String(v.title ?? '').trim(),
    notes: String(v.notes ?? '').trim() ? v.notes : null,
    due: v.date ? { date: v.date, time: dueTime(v.time) } : null,
    priority: v.priority === 'high' ? 'high' : 'normal',
  };
  if (!item || ownerKey(item.personId) !== v.owner) body.personId = personIdOf(v.owner);
  if (item) body.version = item.version;
  return body;
}

/** Replaces an item (same id) in the owners' lists; moves it to the end of another owner's list if its owner changed. */
export function replaceItem(owners, updated) {
  const key = ownerKey(updated.personId);
  for (const o of owners) {
    const i = o.items.findIndex((x) => x.id === updated.id);
    if (i < 0) continue;
    if (o.key === key) {
      o.items[i] = updated;
      recount(o);
      return owners;
    }
    o.items.splice(i, 1);
    recount(o);
  }
  const target = owners.find((o) => o.key === key);
  if (target) {
    target.items.push(updated);
    recount(target);
  }
  return owners;
}

/** Removes an item by id. */
export function removeItem(owners, id) {
  for (const o of owners) {
    const i = o.items.findIndex((x) => x.id === id);
    if (i >= 0) {
      o.items.splice(i, 1);
      recount(o);
    }
  }
  return owners;
}

/** The owner list that holds an item id. */
export function ownerOfItem(owners, id) {
  return owners.find((o) => o.items.some((x) => x.id === id)) ?? null;
}
