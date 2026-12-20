// Pure logic of the section "Personen" (no DOM, unit tested under node: ui/tests/persons.test.js).
//
// The marker set mirrors the server (dev.inkboard.spi.person.PersonMarker): eight styles, each with the few tones
// that stay distinguishable at the Kindle's badge size, 33 markers in suggestion order. The server is authoritative
// (GET /api/admin/persons/markers); this copy only orders and labels what the server sends.

/** Max characters of the short label, counted in code points like the server (an emoji is one). */
export const MAX_SHORT_LABEL = 3;
/** Max characters of a name (dev.inkboard.spi.person.Person.MAX_NAME). */
export const MAX_NAME = 100;
/** Max persons per installation (PersonService.MAX_PERSONS). */
export const MAX_PERSONS = 30;

/** Marker styles in the order the picker shows them (the server's suggestion order), with their allowed tones. */
export const STYLE_TONES = [
  ['solid', [3, 9, 0, 6, 12, 15]],
  ['outline', [0, 3, 6, 9]],
  ['square', [0, 3, 6, 9, 12]],
  ['diamond', [0, 3, 6, 9, 12]],
  ['half', [0, 3, 6, 9, 12]],
  ['square-ring', [0, 3, 6, 9]],
  ['striped', [0, 6]],
  ['dotted', [0, 6]],
];

/** All 33 markers in suggestion order ({tone, style}). */
export function allMarkers() {
  return STYLE_TONES.flatMap(([style, tones]) => tones.map((tone) => ({ tone, style })));
}

/** 'solid:3' */
export function markerKey(m) {
  return m ? `${m.style}:${Number(m.tone)}` : '';
}

/** 'solid:3' -> {style: 'solid', tone: 3}; null for anything else. */
export function parseMarkerKey(key) {
  const m = /^([a-z-]+):(\d{1,2})$/.exec(String(key ?? ''));
  return m ? { style: m[1], tone: Number(m[2]) } : null;
}

/** Length in code points (what the server counts): the shared helper. */
import { codePoints } from '../../components/text.js';

export { codePoints };

/** The short label the server derives from a name when none is given: first two letters/digits, upper case. */
export function defaultShortLabel(name) {
  const letters = [...String(name ?? '').trim()].filter((c) => /[\p{L}\p{N}]/u.test(c)).slice(0, 2).join('').toUpperCase();
  if (letters && codePoints(letters) <= MAX_SHORT_LABEL) return letters;
  const first = [...String(name ?? '').trim()][0];
  return first ?? '';
}

/**
 * Client-side check of a short label (the server checks again). Returns a problem code or null:
 * 'required' (only when `required`), 'tooLong'.
 */
export function shortLabelProblem(value, { required = false } = {}) {
  const v = String(value ?? '').trim();
  if (!v) return required ? 'required' : null;
  if (codePoints(v) > MAX_SHORT_LABEL) return 'tooLong';
  return null;
}

/** Client-side check of a name: 'required' | 'tooLong' | null. */
export function nameProblem(value) {
  const v = String(value ?? '').trim();
  if (!v) return 'required';
  if (codePoints(v) > MAX_NAME) return 'tooLong';
  return null;
}

/**
 * Groups the server's marker list ([{tone, style, takenBy}]) by style in picker order. Markers the server does not
 * list are left out; unknown styles go last (a newer server).
 * @returns {Array<{style: string, markers: Array<{tone: number, style: string, takenBy: string|null}>}>}
 */
export function groupMarkers(markers) {
  const byStyle = new Map();
  for (const m of markers ?? []) {
    if (!m || typeof m.style !== 'string') continue;
    if (!byStyle.has(m.style)) byStyle.set(m.style, []);
    byStyle.get(m.style).push({ tone: Number(m.tone), style: m.style, takenBy: m.takenBy == null ? null : String(m.takenBy) });
  }
  const order = STYLE_TONES.map(([s]) => s);
  const styles = [...byStyle.keys()].sort((a, b) => (order.indexOf(a) + 1 || 99) - (order.indexOf(b) + 1 || 99));
  // dark to light inside a style, so the swatches read like the gray scale
  return styles.map((style) => ({ style, markers: byStyle.get(style).sort((a, b) => a.tone - b.tone) }));
}

/** True if `marker` belongs to another person than `selfId` in the server's list. */
export function takenByOther(markers, marker, selfId) {
  const m = (markers ?? []).find((x) => x.style === marker?.style && Number(x.tone) === Number(marker?.tone));
  return Boolean(m && m.takenBy != null && String(m.takenBy) !== String(selfId));
}

/** The free markers (not taken by anyone but `selfId`). */
export function freeMarkers(markers, selfId) {
  return (markers ?? []).filter((m) => m.takenBy == null || String(m.takenBy) === String(selfId));
}

/** Persons in display order (sort order, then name, then id), like the server. */
export function sortPersons(persons) {
  return [...(persons ?? [])].sort((a, b) => (Number(a.sortOrder) || 0) - (Number(b.sortOrder) || 0)
    || String(a.name).localeCompare(String(b.name)) || String(a.id).localeCompare(String(b.id)));
}

/** Moves the item at `from` to `to` (both clamped), returns a new array. */
export function moveItem(list, from, to) {
  const out = [...list];
  if (from < 0 || from >= out.length) return out;
  const target = Math.max(0, Math.min(out.length - 1, to));
  const [item] = out.splice(from, 1);
  out.splice(target, 0, item);
  return out;
}

/**
 * Drop position while dragging: the index the dragged row would take, from the pointer's y and the rows' vertical
 * midpoints (excluding the dragged row itself, in their current order).
 * @param {number} y pointer y
 * @param {number[]} mids midpoints of the other rows, top to bottom
 */
export function dropIndex(y, mids) {
  let i = 0;
  while (i < mids.length && y > mids[i]) i += 1;
  return i;
}

/**
 * Text of a localized server value ({de, en} or a plain string) in `lang`, German as fallback.
 */
export function localized(value, lang) {
  if (value == null) return '';
  if (typeof value === 'string') return value;
  return value[lang] ?? value.de ?? value.en ?? Object.values(value)[0] ?? '';
}

/**
 * Maps the server's validation answer (`fields: {name: problem text}`) to codes of this section's messages, so the
 * inline errors are translated: {name: 'required'|'tooLong'|'invalid', shortLabel: …, marker: 'taken'|'full'|'invalid'}.
 */
export function serverFieldCodes(fields) {
  const out = {};
  for (const [rawKey, rawText] of Object.entries(fields ?? {})) {
    const key = rawKey.split('.')[0];
    const text = String(typeof rawText === 'string' ? rawText : rawText?.code ?? '');
    if (key === 'marker') {
      out.marker = /already used/i.test(text) ? 'persons.error.markerTaken'
        : /every marker is taken/i.test(text) ? 'persons.error.markersFull' : 'persons.error.markerInvalid';
    } else if (key === 'name' || key === 'shortLabel') {
      out[key] = /required/i.test(text) ? 'common.validation.required'
        : /at most/i.test(text) ? (key === 'name' ? 'persons.error.nameLong' : 'persons.error.shortLabelLong')
          : /visible character/i.test(text) ? 'persons.error.visible'
            : 'persons.error.textInvalid';
    } else if (key === 'personIds') {
      out[''] = 'persons.error.orderStale';
    } else {
      out[key] = 'common.validation.invalid';
    }
  }
  return out;
}

/**
 * The body of PUT /api/admin/persons/{id} from the detail form values. Only the editable properties; an empty short
 * label is not sent (the server keeps the old one, a short label is required once a person exists).
 */
export function updateBody(values) {
  const body = { name: String(values.name ?? '').trim(), active: Boolean(values.active) };
  const label = String(values.shortLabel ?? '').trim();
  if (label) body.shortLabel = label;
  const marker = parseMarkerKey(values.marker);
  if (marker) body.marker = marker;
  return body;
}

/** Body of POST /api/admin/persons: name, short label only when given (the server derives one), marker auto. */
export function createBody(values) {
  const body = { name: String(values.name ?? '').trim() };
  const label = String(values.shortLabel ?? '').trim();
  if (label) body.shortLabel = label;
  return body;
}

/** Sum of the usage counts (how many items the person owns across modules). */
export function usageTotal(usage) {
  return (usage ?? []).reduce((n, u) => n + (Number(u.count) || 0), 0);
}
