// Date, time and number formatting for the admin UI, always through Intl in the UI language (never ISO strings in
// the UI). Pure functions; `lang` is 'de' or 'en', `timeZone` an IANA zone (default: the browser's).
//
// Values: a Date, an ISO instant ('2026-12-19T07:42:00Z'), epoch millis, or a calendar date 'YYYY-MM-DD' (formatted
// as that calendar day, independent of the time zone).

import { LOCALES } from './i18n.js';

const DATE_ONLY = /^\d{4}-\d{2}-\d{2}$/;

/** Intl locale of a UI language. */
export function localeOf(lang) {
  return LOCALES[lang] ?? 'de-DE';
}

/** A Date for a value (see module comment); null for empty or invalid input. */
export function toDate(value) {
  if (value === null || value === undefined || value === '') return null;
  if (value instanceof Date) return Number.isNaN(value.getTime()) ? null : value;
  if (typeof value === 'number') return new Date(value);
  const s = String(value);
  const d = DATE_ONLY.test(s) ? new Date(`${s}T12:00:00Z`) : new Date(s);
  return Number.isNaN(d.getTime()) ? null : d;
}

function zoneFor(value, timeZone) {
  // a calendar date is formatted in UTC (noon), so the day never shifts
  return typeof value === 'string' && DATE_ONLY.test(value) ? 'UTC' : timeZone;
}

const STYLES = {
  /** 19.12.2026 / 19/12/2026 */
  short: { day: '2-digit', month: '2-digit', year: 'numeric' },
  /** 19. Dez. 2026 / 19 Dec 2026 */
  medium: { day: 'numeric', month: 'short', year: 'numeric' },
  /** 19. Dezember 2026 / 19 December 2026 */
  long: { day: 'numeric', month: 'long', year: 'numeric' },
  /** Sa., 19.12. / Sat 19/12 */
  dayShort: { weekday: 'short', day: '2-digit', month: '2-digit' },
  /** Samstag, 19. Dezember / Saturday 19 December */
  dayLong: { weekday: 'long', day: 'numeric', month: 'long' },
  /** Samstag / Saturday */
  weekday: { weekday: 'long' },
  /** Dezember 2026 */
  month: { month: 'long', year: 'numeric' },
};

/**
 * @param {Date|string|number} value
 * @param {{lang?: string, timeZone?: string, style?: keyof STYLES, options?: Intl.DateTimeFormatOptions}} [o]
 */
export function formatDate(value, o = {}) {
  const d = toDate(value);
  if (!d) return '';
  const opts = o.options ?? STYLES[o.style ?? 'short'] ?? STYLES.short;
  return new Intl.DateTimeFormat(localeOf(o.lang), { ...opts, timeZone: zoneFor(value, o.timeZone) }).format(d);
}

/** 07:42 (24 h in both languages). */
export function formatTime(value, o = {}) {
  const d = toDate(value);
  if (!d) return '';
  return new Intl.DateTimeFormat(localeOf(o.lang), { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: o.timeZone }).format(d);
}

/** Sa., 19.12., 07:42 */
export function formatDateTime(value, o = {}) {
  const d = toDate(value);
  if (!d) return '';
  return new Intl.DateTimeFormat(localeOf(o.lang), {
    weekday: 'short', day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: o.timeZone,
  }).format(d);
}

/**
 * Relative to `now`: "gerade eben"-like 'jetzt' / 'now' under a minute, then minutes, hours, days
 * ("vor 3 Min." / "3 min ago", "in 2 Std." / "in 2 hr").
 */
export function formatRelative(value, now = new Date(), o = {}) {
  const d = toDate(value);
  const n = toDate(now);
  if (!d || !n) return '';
  const rtf = new Intl.RelativeTimeFormat(localeOf(o.lang), { numeric: 'auto', style: o.style ?? 'short' });
  const s = Math.round((d.getTime() - n.getTime()) / 1000);
  const abs = Math.abs(s);
  if (abs < 60) return rtf.format(0, 'second');
  if (abs < 3600) return rtf.format(Math.round(s / 60), 'minute');
  if (abs < 86400) return rtf.format(Math.round(s / 3600), 'hour');
  return rtf.format(Math.round(s / 86400), 'day');
}

/** Weekday codes in display order (Monday first, as on the server: MON … SUN). */
export const WEEKDAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];

/** 'MON' -> 'Mo' / 'Mon' (short), 'Montag' / 'Monday' (long), 'M' (narrow). */
export function formatWeekday(code, o = {}) {
  const i = WEEKDAYS.indexOf(String(code).toUpperCase());
  if (i < 0) return '';
  // 2024-01-01 was a Monday
  const d = new Date(Date.UTC(2024, 0, 1 + i, 12));
  const s = new Intl.DateTimeFormat(localeOf(o.lang), { weekday: o.width ?? 'short', timeZone: 'UTC' }).format(d);
  return o.width === 'short' || !o.width ? s.replace(/\.$/, '') : s;
}

/**
 * Weekday codes as a compact range text: ['MON'..'FRI'] -> 'Mo–Fr', all seven -> `everyDay` (e.g. 'täglich'),
 * ['SAT','SUN'] -> 'Sa–So', ['MON','WED'] -> 'Mo, Mi'.
 */
export function formatWeekdays(codes, o = {}) {
  const set = new Set((codes ?? []).map((c) => String(c).toUpperCase()));
  const idx = WEEKDAYS.map((c, i) => (set.has(c) ? i : -1)).filter((i) => i >= 0);
  if (idx.length === 7 && o.everyDay) return o.everyDay;
  const parts = [];
  for (let i = 0; i < idx.length; i++) {
    let j = i;
    while (j + 1 < idx.length && idx[j + 1] === idx[j] + 1) j++;
    const a = formatWeekday(WEEKDAYS[idx[i]], o);
    const b = formatWeekday(WEEKDAYS[idx[j]], o);
    if (j - i >= 2) parts.push(`${a}–${b}`);
    else if (j === i) parts.push(a);
    else parts.push(a, b);
    i = j;
  }
  return parts.join(', ');
}

/** A number in the UI language (1.234,5 / 1,234.5). */
export function formatNumber(value, o = {}) {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) return '';
  return new Intl.NumberFormat(localeOf(o.lang), o.options).format(Number(value));
}

/** 73 % / 73% from a value 0–100. */
export function formatPercent(value, o = {}) {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) return '';
  return new Intl.NumberFormat(localeOf(o.lang), { style: 'percent', maximumFractionDigits: 0 }).format(Number(value) / 100);
}

/** 'YYYY-MM-DD' of a Date in a time zone (for API parameters, never for display). */
export function isoDay(value, timeZone) {
  const d = toDate(value);
  if (!d) return '';
  return new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(d);
}

/** Adds days to a calendar date 'YYYY-MM-DD'. */
export function addDays(day, n) {
  const d = new Date(`${day}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

/** True if `zone` is an IANA time zone this browser knows. */
export function isTimeZone(zone) {
  if (typeof zone !== 'string' || !zone) return false;
  try {
    new Intl.DateTimeFormat('en', { timeZone: zone });
    return true;
  } catch {
    return false;
  }
}

/**
 * The household's time zone for display: the zone most of the targets use (ties: the first target's), so "today"
 * and times in the UI match the Kindle. Undefined (the browser's zone) when there is no target with a valid zone.
 * @param {Array<{timezone?: string}>} targets
 * @returns {string|undefined}
 */
export function householdTimeZone(targets) {
  const counts = new Map();
  for (const t of Array.isArray(targets) ? targets : []) {
    if (isTimeZone(t?.timezone)) counts.set(t.timezone, (counts.get(t.timezone) ?? 0) + 1);
  }
  let best;
  for (const [zone, n] of counts) if (best === undefined || n > counts.get(best)) best = zone;
  return best;
}
