// Pure logic of the section "Müllabfuhr" (waste): type names, the pickup agenda (subscription pickups merged with the
// one-off dates, grouped by week), subscription status, rule and form payloads. No DOM; unit tested under node.

import { addDays } from '../../core/format.js';

/** API base of the waste module. */
export const API = '/api/admin/waste';

/** Tabs of the main page: id -> route below '#/waste'. */
export const TABS = [
  { id: 'dates', sub: [] },
  { id: 'subscriptions', sub: ['subscriptions'] },
  { id: 'rules', sub: ['rules'] },
];

/** Days of subscription pickups the Termine tab asks for first, the step of "show more", and the server's maximum. */
export const HORIZON = { initial: 42, step: 56, max: 366 };

/** Icon (sprite) and tile tone per waste type (the Kindle draws its own grayscale icons; these only mark the type). */
export const TYPE_LOOK = {
  residual: { icon: 'trash3', tone: 'gray' },
  organic: { icon: 'leaf', tone: 'green' },
  paper: { icon: 'journal-text', tone: 'blue' },
  packaging: { icon: 'recycle', tone: 'amber' },
  glass: { icon: 'cup-straw', tone: 'accent' },
  bulky: { icon: 'box-seam', tone: 'orange' },
  green: { icon: 'tree', tone: 'green' },
  hazardous: { icon: 'exclamation-triangle', tone: 'red' },
  other: { icon: 'calendar-event', tone: 'purple' },
};

/** Look of a type id (unknown ids look like "other"). */
export function typeLook(id) {
  return TYPE_LOOK[id] ?? TYPE_LOOK.other;
}

/** A {de, en} text of the server in the UI language (German as the fallback). */
export function localized(text, lang) {
  if (!text) return '';
  if (typeof text === 'string') return text;
  return text[lang] || text.de || text.en || '';
}

/** The built-in name of a type ("Gelber Sack"). */
export function defaultName(type, lang) {
  return localized(type?.name, lang) || type?.id || '';
}

/** The name shown for a type id: the own label, else the built-in name; the id for unknown types. */
export function typeLabel(types, id, lang) {
  const type = (types ?? []).find((x) => x.id === id);
  if (!type) return id;
  return type.customLabel || defaultName(type, lang);
}

/**
 * The form narrow widgets on the Kindle show: the own label itself, else the built-in short name ("Gelb"), else the
 * name (as the server's UpcomingPickups.shortLabel).
 */
export function shortName(type, lang) {
  if (!type) return '';
  if (type.customLabel) return type.customLabel;
  return localized(type.shortName, lang) || defaultName(type, lang);
}

/** Types for a select: [{value, label, hidden}] in server order; `withOther` false leaves out "other" (rules). */
export function typeOptions(types, lang, { withOther = true } = {}) {
  return (types ?? []).filter((t) => withOther || t.id !== 'other').map((t) => ({ value: t.id, label: typeLabel(types, t.id, lang), hidden: !!t.hidden }));
}

/** Monday of the ISO week of a calendar date 'YYYY-MM-DD'. */
export function mondayOf(day) {
  const d = new Date(`${day}T12:00:00Z`);
  const offset = (d.getUTCDay() + 6) % 7;
  return addDays(day, -offset);
}

/** ISO week number of a calendar date. */
export function isoWeek(day) {
  const d = new Date(`${day}T00:00:00Z`);
  // the Thursday of the same week decides the year
  d.setUTCDate(d.getUTCDate() + 4 - (d.getUTCDay() || 7));
  const yearStart = Date.UTC(d.getUTCFullYear(), 0, 1);
  return Math.ceil(((d.getTime() - yearStart) / 86400000 + 1) / 7);
}

/**
 * The Termine list: the days of GET /upcoming (rules applied, hidden types left out, own labels; subscription and
 * one-off pickups merged by the server) plus the one-off dates (GET /entries) that are not in it (hidden type, after
 * the horizon). An item of /upcoming that a one-off date explains (same day and type; for "other" the same name) is
 * that one-off date (source 'manual' with its entry, so it can be edited and deleted); the rest is 'subscription'.
 * One-off dates before today come back separately in `past` (still deletable, as in the old page).
 *
 * @param {object} o
 * @param {{days: Array<{date: string, items: Array<{type: string, label: string, putOut?: boolean}>}>}} o.upcoming
 * @param {Array<{id: string, date: string, type: string, note?: string|null}>} o.entries
 * @param {Array<object>} o.types GET /types
 * @param {string} o.today 'YYYY-MM-DD' (the server's today in the waste time zone)
 * @param {string} o.lang
 * @returns {{items: Array<object>, past: Array<object>}} items sorted by date; each
 *          {key, date, type, label, source: 'subscription'|'manual', entry?, hidden?, putOut}
 */
export function buildAgenda({ upcoming, entries, types, today, lang }) {
  const byType = new Map((types ?? []).map((t) => [t.id, t]));
  const free = [...(entries ?? [])].sort((a, b) => a.date.localeCompare(b.date) || String(a.id).localeCompare(String(b.id)));
  const used = new Set();
  const items = [];
  const matches = (entry, date, item) => entry.date === date && entry.type === item.type
    && (item.type !== 'other' || (entry.note ?? '') === item.label);
  for (const day of upcoming?.days ?? []) {
    for (const item of day.items ?? []) {
      const entry = free.find((e) => !used.has(e.id) && matches(e, day.date, item));
      if (entry) used.add(entry.id);
      items.push({
        key: entry ? `e:${entry.id}` : `s:${day.date}:${item.type}:${item.label}`,
        date: day.date, type: item.type, label: item.label, putOut: item.putOut !== false,
        source: entry ? 'manual' : 'subscription', entry: entry ?? undefined,
      });
    }
  }
  const past = [];
  for (const entry of free) {
    if (used.has(entry.id)) continue;
    const type = byType.get(entry.type);
    const label = entry.type === 'other' && entry.note ? entry.note : typeLabel(types, entry.type, lang);
    const item = { key: `e:${entry.id}`, date: entry.date, type: entry.type, label, putOut: true, source: 'manual', entry, hidden: !!type?.hidden };
    if (entry.date < today) past.push(item);
    else items.push(item);
  }
  const order = new Map((types ?? []).map((t, i) => [t.id, i]));
  items.sort((a, b) => a.date.localeCompare(b.date) || (order.get(a.type) ?? 99) - (order.get(b.type) ?? 99) || a.label.localeCompare(b.label));
  past.sort((a, b) => b.date.localeCompare(a.date));
  return { items, past };
}

/**
 * Groups agenda items by ISO week (Monday first). `kind`: 'this' (the week of today), 'next', or 'later'.
 * @returns {Array<{monday: string, sunday: string, week: number, kind: string, items: object[]}>}
 */
export function groupByWeek(items, today) {
  const thisMonday = mondayOf(today);
  const nextMonday = addDays(thisMonday, 7);
  const groups = new Map();
  for (const item of items) {
    const monday = mondayOf(item.date);
    if (!groups.has(monday)) {
      groups.set(monday, {
        monday, sunday: addDays(monday, 6), week: isoWeek(item.date),
        kind: monday === thisMonday ? 'this' : monday === nextMonday ? 'next' : 'later', items: [],
      });
    }
    groups.get(monday).items.push(item);
  }
  return [...groups.values()].sort((a, b) => a.monday.localeCompare(b.monday));
}

/** 'today' | 'tomorrow' | null for a calendar date relative to today. */
export function relativeDay(date, today) {
  if (date === today) return 'today';
  if (date === addDays(today, 1)) return 'tomorrow';
  return null;
}

// ------------------------------------------------------------------ subscriptions

/**
 * The state of a subscription for the list and the detail:
 *   'off'      disabled
 *   'pending'  enabled, never fetched yet
 *   'failing'  the last attempt failed (stored pickups stay)
 *   'ok'       the last attempt succeeded
 */
export function subscriptionState(sub) {
  if (!sub?.enabled) return 'off';
  const s = sub.status ?? {};
  if (!s.lastAttempt) return 'pending';
  return s.failing ? 'failing' : 'ok';
}

/** The localized text of the last error ("Server antwortet nicht"), else the code. */
export function errorLabel(status, lang) {
  if (!status) return '';
  return localized(status.lastErrorText, lang) || status.lastErrorCode || '';
}

/** True when credentials would go over plain http:// (the old page's warning). */
export function insecureBasicAuth(url, username, hasPassword) {
  return /^http:\/\//i.test(String(url ?? '').trim()) && (String(username ?? '').trim() !== '' || hasPassword === true);
}

/** Schemes the server accepts for a feed URL. */
export function urlProblem(url) {
  const v = String(url ?? '').trim();
  if (!v) return 'required';
  if (!/^(https?|webcal):\/\/[^\s/]+/i.test(v)) return 'scheme';
  if (/\s/.test(v)) return 'scheme';
  return null;
}

/** Refresh interval choices in hours (the server accepts 1–168); the current value is always offered. */
export function intervalChoices(current) {
  const base = [1, 3, 6, 12, 24, 48, 72, 168];
  const n = Number(current);
  if (Number.isInteger(n) && n >= 1 && n <= 168 && !base.includes(n)) base.push(n);
  return base.sort((a, b) => a - b);
}

/**
 * The PUT/POST body of a subscription from the form values. The password is only sent when typed; a new
 * subscription without one sends null, "remove the stored password" sends null.
 * @param {{name: string, url: string, username: string, password: string, clearPassword?: boolean, refreshHours: string|number, enabled: boolean}} v
 * @param {boolean} isNew
 */
export function subscriptionBody(v, isNew) {
  const body = {
    name: String(v.name ?? '').trim(),
    url: String(v.url ?? '').trim(),
    username: String(v.username ?? '').trim() || null,
    refreshHours: Number(v.refreshHours) || 24,
    enabled: !!v.enabled,
  };
  if (v.password) body.password = v.password;
  else if (v.clearPassword || isNew) body.password = null;
  return body;
}

/**
 * The body of POST /test from the form: the typed password, or (for a saved subscription whose password was not
 * removed) its id, so the server uses the stored one (only for the same origin as the stored URL).
 */
export function testBody(v, subscription) {
  const body = { url: String(v.url ?? '').trim(), username: String(v.username ?? '').trim() || null };
  if (v.password) body.password = v.password;
  else if (subscription && subscription.hasPassword && !v.clearPassword) body.subscriptionId = String(subscription.id);
  return body;
}

// ------------------------------------------------------------------ rules

/** Normalization of the classifier, for the "has a letter or digit" check and duplicates (case, umlauts). */
export function normalizeKeyword(text) {
  return String(text ?? '').toLowerCase().normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/ß/g, 'ss').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
}

/** Problem code of a keyword: 'required' | 'tooLong' | 'noLetter' | 'lineBreak' | null. */
export function keywordProblem(keyword) {
  const v = String(keyword ?? '');
  if (!v.trim()) return 'required';
  if (/[\r\n]/.test(v)) return 'lineBreak';
  if (v.trim().length > 60) return 'tooLong';
  if (!normalizeKeyword(v)) return 'noLetter';
  return null;
}

/** Whether `keyword` already exists in `rules` (ignoring the rule at `except`). */
export function duplicateRule(rules, keyword, type, except = -1) {
  const k = normalizeKeyword(keyword);
  return rules.some((r, i) => i !== except && normalizeKeyword(r.keyword) === k && r.type === type);
}

/** Rules as the server takes them: trimmed keywords, empty ones dropped. */
export function cleanRules(rules) {
  return (rules ?? []).map((r) => ({ keyword: String(r.keyword ?? '').trim(), type: r.type })).filter((r) => r.keyword !== '');
}

/** The type settings that changed: [{id, label, hidden}] for PUT /types/{id}. */
export function changedTypes(types, values) {
  const out = [];
  for (const t of types ?? []) {
    const v = values[t.id];
    if (!v) continue;
    const label = String(v.label ?? '').trim() || null;
    if (label !== (t.customLabel || null) || !!v.hidden !== !!t.hidden) out.push({ id: t.id, label, hidden: !!v.hidden });
  }
  return out;
}

/** The first `n` pickups of a connection test result. */
export function samplePickups(result, n = 5) {
  return (result?.next ?? []).slice(0, n);
}
