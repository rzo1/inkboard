// Pure logic of the section "Nachrichten" (messages): schedule summary in the UI language, tags, the request body of
// a save, client-side checks and the mapping of the server's field problems onto the form. No DOM, unit tested under
// node (ui/tests/messages.test.js). The schedule/addressee/warning helpers of the old view are reused unchanged.
import { DAYS, isRestricted, scheduleFromForm } from '../../../messages/schedule.js';
import { addresseeOptions, addresseePayload, addresseePersons } from '../../../messages/addressees.js';
import { warningTexts, warningsFromHeaders, clustersOf } from '../../../messages/warnings.js';
import { MAX_CHARACTERS, characterCount, isBlank, normalizeModel, plainText } from '../../../messages/rich-model.js';

export { DAYS, isRestricted, scheduleFromForm, addresseeOptions, addresseePayload, addresseePersons, warningTexts,
  warningsFromHeaders, clustersOf, MAX_CHARACTERS, characterCount, isBlank, normalizeModel, plainText };

/** MessageJson.MAX_TITLE_LENGTH (code points). */
export const MAX_TITLE = 100;
/** Tags.MAX_TAGS / Tags.MAX_LENGTH of the server. */
export const MAX_TAGS = 10;
export const MAX_TAG_LENGTH = 30;
const TAG = /^[\p{L}\p{N}][\p{L}\p{N}\p{M} _-]*$/u;

/** Preview sizes in grid cells (the widget's size on a page), as in the old editor. */
export const PREVIEW_PRESETS = { small: { w: 4, h: 2 }, medium: { w: 6, h: 4 }, large: { w: 12, h: 6 } };
/** Thumbnail of a saved message in the list (cells). */
export const THUMB = { w: 6, h: 3 };

/** The renderer's locale for a UI language (the preview draws in the language of the app). */
export function previewLocale(lang) {
  return lang === 'en' ? 'en-GB' : 'de-DE';
}

/** Length in code points (as the server counts): the shared helper. */
import { codePoints } from '../../components/text.js';

export { codePoints };

/**
 * The tags typed into the field ("Morgen, gruss ,, morgen") as the server will store them: trimmed, lower case,
 * inner spaces collapsed, NFC, without duplicates, in the typed order.
 */
export function parseTags(text) {
  const out = [];
  for (const raw of String(text ?? '').split(',')) {
    const tag = raw.trim().normalize('NFC').toLowerCase().replace(/\s+/g, ' ');
    if (tag && !out.includes(tag)) out.push(tag);
  }
  return out;
}

/** The field text for a tag list. */
export function formatTags(tags) {
  return (tags ?? []).join(', ');
}

/**
 * The first problem of a tag list, or null: 'count' (more than 10), 'length' (a tag longer than 30), 'chars'
 * (other characters than letters, digits, space, - and _; must start with a letter or digit).
 * @returns {{code: 'count'|'length'|'chars', tag?: string}|null}
 */
export function tagProblem(tags) {
  if (tags.length > MAX_TAGS) return { code: 'count' };
  for (const tag of tags) {
    if (codePoints(tag) > MAX_TAG_LENGTH) return { code: 'length', tag };
    if (!TAG.test(tag)) return { code: 'chars', tag };
  }
  return null;
}

/** Known tags that are not in the field yet (suggestion chips), in the server's order. */
export function tagSuggestions(known, current) {
  const have = new Set(current);
  return (known ?? []).filter((tag) => !have.has(tag));
}

/** Appends a tag to the field text ("a, b" + "c" -> "a, b, c"); no-op when it is there already. */
export function addTag(text, tag) {
  const tags = parseTags(text);
  if (tags.includes(tag)) return formatTags(tags);
  return formatTags([...tags, tag]);
}

/**
 * One-line summary of a schedule in the UI language: "Mo–Fr · 06:00–09:00 · 01.12.2026 – 24.12.2026", or the
 * "always" text. `fmt` is ctx.fmt (date(iso, 'short'), weekdays(codes)); `t` the translation function.
 */
export function scheduleSummary(schedule, { fmt, t }) {
  if (!isRestricted(schedule)) return t('messages.schedule.always');
  const parts = [];
  const days = schedule.days ?? [];
  if (days.length && days.length < 7) parts.push(fmt.weekdays(days));
  if (schedule.start && schedule.end) parts.push(`${schedule.start}–${schedule.end}`);
  if (schedule.from && schedule.until) {
    parts.push(schedule.from === schedule.until ? fmt.date(schedule.from, 'short') : `${fmt.date(schedule.from, 'short')} – ${fmt.date(schedule.until, 'short')}`);
  } else if (schedule.from) {
    parts.push(t('messages.schedule.fromDate', { date: fmt.date(schedule.from, 'short') }));
  } else if (schedule.until) {
    parts.push(t('messages.schedule.untilDate', { date: fmt.date(schedule.until, 'short') }));
  }
  return parts.join(' · ');
}

/**
 * State of a message in the list: 'active' (enabled and inside its schedule now), 'waiting' (enabled, outside its
 * schedule), 'off' (disabled). The server computes activeNow in the household's time zone.
 */
export function messageState(message) {
  if (!message.enabled) return 'off';
  return message.activeNow ? 'active' : 'waiting';
}

/**
 * The form values as the request body of POST/PUT, plus the client-side problems
 * ({control name: message key}). `values`: {title, enabled, tags (text), addressees (ids), scheduled, from, until,
 * days (codes), start, end, content (model)}; `persons` the household (addressees not in it are dropped);
 * `version` (null for a new message).
 */
export function buildPayload(values, persons, version) {
  const problems = {};
  const title = String(values.title ?? '').trim();
  if (!title) problems.title = 'messages.problem.titleRequired';
  else if (codePoints(title) > MAX_TITLE) problems.title = 'messages.problem.titleTooLong';
  const tags = parseTags(values.tags);
  const tagIssue = tagProblem(tags);
  if (tagIssue) problems.tags = `messages.problem.tags.${tagIssue.code}`;
  const content = normalizeModel(values.content);
  if (isBlank(content)) problems.content = 'messages.problem.contentRequired';
  else if (characterCount(content) > MAX_CHARACTERS) problems.content = 'messages.problem.contentTooLong';
  const { schedule, problems: scheduleProblems } = scheduleFromForm({
    enabled: Boolean(values.scheduled), from: values.from, until: values.until, start: values.start, end: values.end,
    days: values.days ?? [],
  });
  for (const [key, code] of Object.entries(scheduleProblems)) {
    const name = key.replace(/^schedule\./, '');
    // the own time field already explains a malformed time; 'both', 'same' and 'order' are the cross-field rules
    problems[name] = `messages.schedule.problem.${code}`;
  }
  const body = {
    title,
    enabled: Boolean(values.enabled),
    tags,
    addressees: addresseePayload(persons, values.addressees ?? []),
    schedule,
    content,
  };
  if (version !== null && version !== undefined) body.version = version;
  return { body, problems };
}

/** Control name in the form for a field path of the server ("schedule.start" -> "start"). */
export function controlName(path) {
  const p = String(path ?? '');
  if (p.startsWith('schedule.')) return p.slice('schedule.'.length).split('.')[0];
  if (p.startsWith('content')) return 'content';
  if (p.startsWith('addressees')) return 'addressees';
  if (p.startsWith('tags')) return 'tags';
  if (p === 'title') return 'title';
  if (p === 'schedule') return 'from';
  return null;
}

/**
 * Message key for a problem text of the server (English, technical) on a field path. The server stays the last
 * word; these keys explain its usual answers in the UI language.
 */
export function serverProblemKey(path, text) {
  const s = String(text ?? '');
  const p = String(path ?? '');
  if (p === 'title') return /at most/.test(s) ? 'messages.problem.titleTooLong' : 'messages.problem.titleRequired';
  if (p.startsWith('tags')) return /at most \d+ tags|at most \d+ strings/.test(s) ? 'messages.problem.tags.count' : 'messages.problem.tags.chars';
  if (p.startsWith('content')) return /visible text|required/.test(s) ? 'messages.problem.contentRequired' : /at most|too (long|many)/.test(s) ? 'messages.problem.contentTooLong' : 'messages.problem.content';
  if (p.startsWith('addressees')) return 'messages.problem.addressees';
  if (p.startsWith('schedule')) {
    if (/before from/.test(s)) return 'messages.schedule.problem.order';
    if (/only together/.test(s)) return 'messages.schedule.problem.both';
    if (/differ/.test(s)) return 'messages.schedule.problem.same';
    if (/24:00/.test(s) && /only allowed as an end/.test(s)) return 'messages.schedule.problem.time';
    if (/HH:mm/.test(s)) return 'messages.schedule.problem.time';
    if (/YYYY-MM-DD/.test(s)) return 'messages.schedule.problem.date';
    if (/MON\.\.SUN/.test(s)) return 'messages.schedule.problem.days';
  }
  return null;
}

/**
 * The field problems of a server validation error as [{name, key, text}] (name: control name or null for the form
 * alert; key: message key or null; text: the server's own text as a fallback).
 */
export function serverProblems(err) {
  const fields = err && err.fields && typeof err.fields === 'object' ? err.fields : {};
  return Object.entries(fields).map(([path, text]) => ({
    name: controlName(path),
    key: serverProblemKey(path, text),
    text: String(text ?? ''),
    path,
  }));
}

/**
 * Body of the draft preview (POST /api/admin/messages/preview.png): a preset size or the full page of a target
 * (12 columns, the target's rows, at most 40).
 */
export function previewBody({ content, lang, addressees, size, targets }) {
  const body = { content: normalizeModel(content), locale: previewLocale(lang), addressees: [...(addressees ?? [])] };
  if (String(size).startsWith('target:')) {
    const target = (targets ?? []).find((x) => `target:${x.id}` === size);
    if (target) {
      body.targetId = String(target.id);
      body.w = 12;
      body.h = Math.max(1, Math.min(40, target.grid && target.grid.rows ? target.grid.rows : 16));
      return body;
    }
  }
  Object.assign(body, PREVIEW_PRESETS[size] ?? PREVIEW_PRESETS.medium);
  return body;
}

/** Sorts messages like the server (title, case-insensitive), for lists that changed locally. */
export function sortMessages(list, lang) {
  const collator = new Intl.Collator(previewLocale(lang), { sensitivity: 'base' });
  return [...list].sort((a, b) => collator.compare(a.title ?? '', b.title ?? ''));
}

/** Filters of the list: 'all', 'active' (shown now), 'off' (disabled), or a tag 'tag:<name>'. */
export function filterMessages(list, filter) {
  if (!filter || filter === 'all') return list;
  if (filter === 'active') return list.filter((m) => messageState(m) === 'active');
  if (filter === 'off') return list.filter((m) => !m.enabled);
  if (filter.startsWith('tag:')) {
    const tag = filter.slice(4);
    return list.filter((m) => (m.tags ?? []).includes(tag));
  }
  return list;
}

/** All tags of the messages, sorted (for the filter chips). */
export function allTags(list, lang) {
  const set = new Set();
  for (const m of list) for (const tag of m.tags ?? []) set.add(tag);
  const collator = new Intl.Collator(previewLocale(lang), { sensitivity: 'base' });
  return [...set].sort((a, b) => collator.compare(a, b));
}
