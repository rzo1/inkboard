// Playlist rules: time windows, weekdays, eligibility. Pure, tested.
// Semantics (rules P1–P3, the same as the server's playlist): HH:mm, end may be 24:00, start inclusive, end exclusive,
// end < start = overnight window whose `days` refer to the start day, start == end invalid, >= 1 day.
// Evaluated on the target's local WALL time (P2): in the repeated DST hour a window is active in both occurrences,
// a boundary inside the skipped hour takes effect at the first instant after the gap (03:00 >= 02:30).
// Fallback (P1): first enabled page without windows, else the built-in "no active page" page.
// Date ranges (2026-12-19): optional validFrom/validUntil ('YYYY-MM-DD', inclusive, local dates of the target); a page
// is eligible only on wall-clock dates inside its range and is never the fallback outside it. Exclusive pages: if at
// least one eligible page is exclusive, only the eligible exclusive pages rotate. A window may carry its own refresh
// interval (refreshMinutes 1..30, null = the target's normal schedule).

export const WEEKDAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const MINUTES_PER_DAY = 24 * 60;

/** "HH:mm" -> minutes since midnight, or null. `allow24` accepts "24:00" (end times only). */
export function parseTime(s, { allow24 = false } = {}) {
  if (typeof s !== 'string') return null;
  const m = /^([01]\d|2[0-4]):([0-5]\d)$/.exec(s.trim());
  if (!m) return null;
  const hh = Number(m[1]);
  const mm = Number(m[2]);
  if (hh === 24) return allow24 && mm === 0 ? MINUTES_PER_DAY : null;
  return hh * 60 + mm;
}

/**
 * Normalizes a time typed into the schedule's own time field (a text field: <input type="time"> cannot show 24:00 and
 * follows the browser's language). Accepts "7", "730", "7:30", "07.30", "24" and returns "07:30" / "24:00", or null
 * when it is not a time (`allow24`: end times only).
 */
export function normalizeTimeInput(input, { allow24 = false } = {}) {
  const s = String(input ?? '').trim().replace(/\s+/g, '').replace(/[.,h]/gi, ':');
  let m;
  let hh;
  let mm;
  if ((m = /^(\d{1,2}):(\d{2})$/.exec(s))) [hh, mm] = [Number(m[1]), Number(m[2])];
  else if ((m = /^(\d{1,2}):?$/.exec(s))) [hh, mm] = [Number(m[1]), 0];
  else if ((m = /^(\d{1,2})(\d{2})$/.exec(s))) [hh, mm] = [Number(m[1]), Number(m[2])];
  else return null;
  if (hh === 24 && mm === 0) return allow24 ? '24:00' : null;
  if (hh > 23 || mm > 59) return null;
  return formatTime(hh * 60 + mm);
}

export function formatTime(minutes) {
  const hh = Math.floor(minutes / 60);
  const mm = minutes % 60;
  return `${String(hh).padStart(2, '0')}:${String(mm).padStart(2, '0')}`;
}

export function isOvernight(win) {
  const s = parseTime(win.start);
  const e = parseTime(win.end, { allow24: true });
  return s !== null && e !== null && e < s;
}

export const MIN_REFRESH = 1;
export const MAX_REFRESH = 30;
/** Longest date range in days, both ends included (server: Playlist.Entry.MAX_RANGE_DAYS). */
export const MAX_RANGE_DAYS = 366;

/** 'YYYY-MM-DD' -> days since 1970-01-01 (UTC calendar), or null if not a real date. */
export function dayNumber(s) {
  const m = /^(2\d{3})-(\d{2})-(\d{2})$/.exec(typeof s === 'string' ? s : '');
  if (!m) return null;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const t = Date.UTC(y, mo - 1, d);
  const back = new Date(t);
  if (back.getUTCFullYear() !== y || back.getUTCMonth() !== mo - 1 || back.getUTCDate() !== d) return null;
  return t / 86400000;
}

/** Today's local date of `timeZone` as 'YYYY-MM-DD' (Intl only). */
export function todayIn(timeZone, now = new Date()) {
  const p = Object.fromEntries(
    new Intl.DateTimeFormat('en-US', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(now).map((x) => [x.type, x.value]),
  );
  return `${p.year}-${p.month}-${p.day}`;
}

/** Entry-level problems: the date range. @returns {{field: 'validFrom'|'validUntil', code: string}[]} */
export function validateEntry(entry) {
  const errors = [];
  const from = entry?.validFrom ?? null;
  const until = entry?.validUntil ?? null;
  const f = from === null || from === '' ? null : dayNumber(from);
  const u = until === null || until === '' ? null : dayNumber(until);
  if (from !== null && from !== '' && f === null) errors.push({ field: 'validFrom', code: 'invalidDate' });
  if (until !== null && until !== '' && u === null) errors.push({ field: 'validUntil', code: 'invalidDate' });
  if (f !== null && u !== null) {
    if (u < f) errors.push({ field: 'validUntil', code: 'rangeInverted' });
    else if (u - f + 1 > MAX_RANGE_DAYS) errors.push({ field: 'validUntil', code: 'rangeTooLong' });
  }
  return errors;
}

/** The date range lies entirely before `today` ('YYYY-MM-DD'): shown as "expired", never deleted. */
export function isExpired(entry, today) {
  const u = dayNumber(entry?.validUntil);
  const t = dayNumber(today);
  return u !== null && t !== null && u < t;
}

/** Is the local date `date` ('YYYY-MM-DD') inside the entry's range? Open ends are unbounded. */
export function isOnDate(entry, date) {
  const d = dayNumber(date);
  if (d === null) return true;
  const f = dayNumber(entry?.validFrom);
  const u = dayNumber(entry?.validUntil);
  return (f === null || d >= f) && (u === null || d <= u);
}

/** @returns {{field: 'start'|'end'|'days'|'refreshMinutes', code: string}[]} */
export function validateWindow(win) {
  const errors = [];
  const s = parseTime(win?.start);
  const e = parseTime(win?.end, { allow24: true });
  if (s === null) errors.push({ field: 'start', code: 'invalidTime' });
  if (e === null) errors.push({ field: 'end', code: 'invalidTime' });
  // 00:00–24:00 (whole day) is valid; 00:00–00:00 is empty and therefore invalid
  if (s !== null && e !== null && s === e) errors.push({ field: 'end', code: 'emptyWindow' });
  const days = Array.isArray(win?.days) ? win.days : [];
  if (days.length === 0) errors.push({ field: 'days', code: 'noWeekdays' });
  else if (days.some((d) => !WEEKDAYS.includes(d))) errors.push({ field: 'days', code: 'invalidWeekday' });
  else if (new Set(days).size !== days.length) errors.push({ field: 'days', code: 'duplicateWeekday' });
  const r = win?.refreshMinutes;
  if (r !== null && r !== undefined && r !== '' && !(Number.isInteger(r) && r >= MIN_REFRESH && r <= MAX_REFRESH)) {
    errors.push({ field: 'refreshMinutes', code: 'invalidRefresh' });
  }
  return errors;
}

/** Occupied intervals of a window on a weekly timeline (minutes since Monday 00:00), overnight split. */
function weeklyIntervals(win) {
  const s = parseTime(win.start);
  const e = parseTime(win.end, { allow24: true });
  const out = [];
  if (s === null || e === null || s === e) return out;
  for (const d of win.days || []) {
    const di = WEEKDAYS.indexOf(d);
    if (di < 0) continue;
    const base = di * MINUTES_PER_DAY;
    if (e > s) out.push([base + s, base + e]);
    else {
      out.push([base + s, base + MINUTES_PER_DAY]);
      const nextBase = ((di + 1) % 7) * MINUTES_PER_DAY;
      if (e > 0) out.push([nextBase, nextBase + e]);
    }
  }
  return out;
}

/** True if two windows overlap at some point of the week (a warning, not an error). */
export function windowsOverlap(a, b) {
  const ia = weeklyIntervals(a);
  const ib = weeklyIntervals(b);
  return ia.some(([s1, e1]) => ib.some(([s2, e2]) => s1 < e2 && s2 < e1));
}

/**
 * Validates a playlist against the page list.
 * @returns {{valid: boolean, global: {code: string, pageId?: string}[], entries: {pageId, errors: object[], windows: object[][], warnings: object[]}[]}}
 */
export function validatePlaylist(playlist, pages) {
  const global = [];
  const pageIds = new Set(pages.map((p) => p.id));
  const seen = new Set();
  const entries = playlist.entries.map((e) => {
    if (!pageIds.has(e.pageId)) global.push({ code: 'unknownPage', pageId: e.pageId });
    if (seen.has(e.pageId)) global.push({ code: 'duplicatePage', pageId: e.pageId });
    seen.add(e.pageId);
    const windows = e.windows.map(validateWindow);
    const warnings = [];
    for (let i = 0; i < e.windows.length; i += 1) {
      for (let j = i + 1; j < e.windows.length; j += 1) {
        if (windows[i].length === 0 && windows[j].length === 0 && windowsOverlap(e.windows[i], e.windows[j])) {
          warnings.push({ code: 'overlap', a: i, b: j });
        }
      }
    }
    return { pageId: e.pageId, errors: validateEntry(e), windows, warnings };
  });
  for (const p of pages) if (!seen.has(p.id)) global.push({ code: 'missingPage', pageId: p.id });
  // P1: warnings only, saving stays allowed
  const WARNINGS = ['noEnabledPage', 'noFallbackPage'];
  if (!playlist.entries.some((e) => e.enabled)) global.push({ code: 'noEnabledPage' });
  else if (!playlist.entries.some((e) => e.enabled && (!e.windows || e.windows.length === 0) && !e.validFrom && !e.validUntil)) global.push({ code: 'noFallbackPage' });
  const valid =
    global.filter((g) => !WARNINGS.includes(g.code)).length === 0 && entries.every((e) => e.errors.length === 0 && e.windows.every((w) => w.length === 0));
  return { valid, global, entries };
}

/**
 * Local weekday and minutes of `date` in `timeZone` (IANA), via Intl.
 * @returns {{weekday: string, minutes: number}}
 */
export function localTimeParts(date, timeZone) {
  const fmt = new Intl.DateTimeFormat('en-US', { timeZone, weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
  const parts = Object.fromEntries(fmt.formatToParts(date).map((p) => [p.type, p.value]));
  const weekday = parts.weekday.toUpperCase().slice(0, 3);
  return { weekday, minutes: Number(parts.hour) * 60 + Number(parts.minute) };
}

/** Is `win` active at {weekday, minutes}? Handles overnight windows (days = start day). */
export function isWindowActive(win, at) {
  if (validateWindow(win).length) return false;
  const s = parseTime(win.start);
  const e = parseTime(win.end, { allow24: true });
  const days = new Set(win.days);
  if (e > s) return days.has(at.weekday) && at.minutes >= s && at.minutes < e;
  // overnight
  const prev = WEEKDAYS[(WEEKDAYS.indexOf(at.weekday) + 6) % 7];
  return (days.has(at.weekday) && at.minutes >= s) || (days.has(prev) && at.minutes < e);
}

/** `at`: {weekday, minutes, date?}; with `date` ('YYYY-MM-DD') the entry's date range applies too. */
export function isEntryEligible(entry, at) {
  if (!entry.enabled) return false;
  if (at?.date && !isOnDate(entry, at.date)) return false;
  if (!entry.windows || entry.windows.length === 0) return true;
  return entry.windows.some((w) => isWindowActive(w, at));
}

/**
 * Page ids shown at `at` ({weekday, minutes, date?} of the target's wall time) in playlist order; if an eligible
 * page is exclusive, only the eligible exclusive pages (`exclusive: true` in the result).
 * P1 fallback when nothing is eligible: the first enabled page without windows (inside its date range); if there is
 * none, the server's built-in "Keine Seite aktiv / No active page" page (`builtin: true`, no page ids).
 * @returns {{pageIds: string[], fallback: boolean, builtin: boolean, exclusive?: true}}
 */
export function eligiblePages(playlist, at) {
  const eligible = playlist.entries.filter((e) => isEntryEligible(e, at));
  const exclusive = eligible.filter((e) => e.exclusive === true);
  if (exclusive.length) return { pageIds: exclusive.map((e) => e.pageId), fallback: false, builtin: false, exclusive: true };
  const ids = eligible.map((e) => e.pageId);
  if (ids.length) return { pageIds: ids, fallback: false, builtin: false };
  const first = playlist.entries.find((e) => e.enabled && (!e.windows || e.windows.length === 0) && (!at?.date || isOnDate(e, at.date)));
  if (first) return { pageIds: [first.pageId], fallback: true, builtin: false };
  return { pageIds: [], fallback: true, builtin: true };
}

export function isAllDay(win) {
  return win && win.start === '00:00' && win.end === '24:00';
}

/** Makes sure every page has exactly one entry; keeps playlist order, appends new pages, drops removed ones. */
export function normalizePlaylist(playlist, pages) {
  const pageIds = new Set(pages.map((p) => p.id));
  const seen = new Set();
  const entries = [];
  for (const e of playlist?.entries || []) {
    if (pageIds.has(e.pageId) && !seen.has(e.pageId)) {
      seen.add(e.pageId);
      entries.push({
        pageId: e.pageId,
        enabled: e.enabled !== false,
        validFrom: e.validFrom || null,
        validUntil: e.validUntil || null,
        exclusive: e.exclusive === true,
        windows: (e.windows || []).map((w) => ({
          start: w.start,
          end: w.end,
          days: [...(w.days || [])],
          refreshMinutes: Number.isInteger(w.refreshMinutes) ? w.refreshMinutes : null,
        })),
      });
    }
  }
  for (const p of pages) if (!seen.has(p.id)) entries.push({ pageId: p.id, enabled: true, validFrom: null, validUntil: null, exclusive: false, windows: [] });
  return { version: playlist?.version ?? 0, entries };
}

export function moveItem(list, from, to) {
  const out = list.slice();
  if (from < 0 || from >= out.length || to < 0 || to >= out.length) return out;
  const [item] = out.splice(from, 1);
  out.splice(to, 0, item);
  return out;
}

/** New window with sensible defaults (weekdays, 07:00–09:00, the target's normal refresh). */
export function newWindow() {
  return { start: '07:00', end: '09:00', days: WEEKDAYS.slice(0, 5), refreshMinutes: null };
}
