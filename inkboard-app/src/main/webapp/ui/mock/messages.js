// Mock endpoints of the section "Nachrichten" (messages) for ?mock=1: the messages API of the server
// (dev.inkboard.messages.web.MessagesResource) with synthetic data, previews drawn with a canvas (a placeholder of
// the server's renderer: wrapped text in the model's sizes, alignment and the addressees' initials).
// Shared state: mock.state.messages.items (the start page may read it).

import { DAYS } from '../../messages/schedule.js';
import { characterCount, isBlank, normalizeModel } from '../../messages/rich-model.js';

const API = '/api/admin/messages';
const TAG = /^[\p{L}\p{N}][\p{L}\p{N}\p{M} _-]*$/u;
const TINY_PNG_B64 = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAACklEQVR4nGP4DwABAQEAWjZJ7wAAAABJRU5ErkJggg==';
const SIZE_SCALE = { S: 0.75, M: 1, L: 1.4, XL: 1.9 };

const p = (text, o = {}) => ({ ...o, runs: Array.isArray(text) ? text : [{ text }] });
const doc = (...paragraphs) => ({ version: 1, paragraphs });

function seed() {
  return [
    {
      id: 'm1', title: 'Guten Morgen', enabled: true, tags: ['morgen'], addressees: [],
      schedule: { from: null, until: null, days: [], start: '06:00', end: '09:00' },
      content: doc(p([{ text: 'Guten Morgen! ', bold: true, size: 'XL' }, { text: '☀', size: 'XL' }], { align: 'center' }),
        p('Habt einen schönen Tag.', { align: 'center' })),
    },
    {
      id: 'm2', title: 'Viel Erfolg, Ben', enabled: true, tags: ['gruss'], addressees: ['p2'],
      schedule: { from: '2026-12-14', until: '2026-12-18', days: ['MON', 'TUE', 'WED', 'THU', 'FRI'], start: null, end: null },
      content: doc(p([{ text: 'Viel Erfolg, Ben!', bold: true, size: 'L' }], { align: 'center' }),
        p('Freitag ist die Mathe-Arbeit – du schaffst das ★', { align: 'center' })),
    },
    {
      id: 'm3', title: 'Danke fürs Kochen', enabled: false, tags: ['gruss'], addressees: ['p1'], schedule: null,
      content: doc(p([{ text: 'Danke fürs Kochen ♥', bold: true, size: 'L' }], { align: 'center' }),
        p([{ text: 'Die Käsespätzle waren super.', italic: true }], { align: 'center' })),
    },
    {
      id: 'm4', title: 'Weihnachten', enabled: true, tags: ['feiertag'], addressees: [],
      schedule: { from: '2026-12-24', until: '2026-12-26', days: [], start: null, end: null },
      content: doc(p([{ text: 'Frohe Weihnachten!', bold: true, size: 'XL' }], { align: 'center' }),
        p('Heute Abend:', {}), p('Bescherung um 18:00', { bullet: true }), p('Essen um 19:30', { bullet: true })),
    },
    {
      id: 'm5', title: 'Gute Nacht', enabled: true, tags: ['abend'], addressees: ['p1', 'p2'],
      schedule: { from: null, until: null, days: ['FRI', 'SAT'], start: '20:00', end: '24:00' },
      content: doc(p([{ text: 'Gute Nacht', size: 'L' }, { text: ' – ', size: 'L' }, { text: 'schlaft gut', size: 'L', underline: true }], { align: 'center' })),
    },
  ].map((m, i) => ({
    ...m,
    content: normalizeModel(m.content),
    version: 1,
    createdAt: `2026-12-0${i + 1}T09:00:00Z`,
    updatedAt: `2026-12-1${i}T09:00:00Z`,
  }));
}

/** Local date ('YYYY-MM-DD'), weekday code and minutes of the day of an instant in a zone. */
function localParts(date, timeZone) {
  const parts = Object.fromEntries(new Intl.DateTimeFormat('en-GB', {
    timeZone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23', weekday: 'short',
  }).formatToParts(date).map((x) => [x.type, x.value]));
  return {
    day: `${parts.year}-${parts.month}-${parts.day}`,
    weekday: parts.weekday.slice(0, 3).toUpperCase(),
    minutes: Number(parts.hour) * 60 + Number(parts.minute),
  };
}

function minutesOf(hhmm) {
  const [h, m] = String(hhmm).split(':').map(Number);
  return h * 60 + m;
}

function previousDay(day) {
  const d = new Date(`${day}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() - 1);
  return d.toISOString().slice(0, 10);
}

/** The server's rule in short: the window's day (overnight windows belong to their start day) must match. */
export function activeAt(schedule, now, timeZone) {
  if (!schedule) return true;
  const { day, weekday, minutes } = localParts(now, timeZone);
  let refDay = day;
  let refWeekday = weekday;
  if (schedule.start && schedule.end) {
    const s = minutesOf(schedule.start);
    const e = minutesOf(schedule.end);
    if (s < e) {
      if (minutes < s || minutes >= e) return false;
    } else if (minutes >= s) {
      // overnight, evening part: today is the start day
    } else if (minutes < e) {
      refDay = previousDay(day);
      refWeekday = DAYS[(DAYS.indexOf(weekday) + 6) % 7];
    } else return false;
  }
  if (schedule.from && refDay < schedule.from) return false;
  if (schedule.until && refDay > schedule.until) return false;
  if (schedule.days && schedule.days.length && !schedule.days.includes(refWeekday)) return false;
  return true;
}

function validate(body, persons, { requireVersion }) {
  const fields = {};
  const known = new Set(['title', 'content', 'enabled', 'tags', 'addressees', 'schedule', 'version']);
  for (const key of Object.keys(body ?? {})) if (!known.has(key)) fields[key] = 'unknown key';
  const title = typeof body?.title === 'string' ? body.title.trim() : '';
  if (!title) fields.title = 'required';
  else if ([...title].length > 100) fields.title = 'at most 100 characters';
  const content = normalizeModel(body?.content);
  if (isBlank(content)) fields.content = 'must contain visible text';
  else if (characterCount(content) > 2000) fields.content = 'at most 2000 characters';
  const tags = Array.isArray(body?.tags) ? body.tags.map((t) => String(t).trim().toLowerCase().replace(/\s+/g, ' ')) : [];
  if (tags.length > 10) fields.tags = 'at most 10 tags';
  else if (tags.some((t) => !t || [...t].length > 30 || !TAG.test(t))) fields.tags = 'each tag must be 1..30 letters, digits, spaces, - or _';
  const addressees = Array.isArray(body?.addressees) ? body.addressees.map(String) : [];
  if (addressees.some((id) => !persons.some((x) => String(x.id) === id))) fields.addressees = 'unknown person';
  const s = body?.schedule ?? null;
  if (s) {
    if (s.from && s.until && s.until < s.from) fields['schedule.until'] = 'must not be before from';
    if (Boolean(s.start) !== Boolean(s.end)) fields['schedule.end'] = 'start and end only together';
    else if (s.start && s.start === s.end) fields['schedule.end'] = 'must differ from start';
    if (s.start === '24:00') fields['schedule.start'] = '24:00 is only allowed as an end';
  }
  if (requireVersion && !Number.isInteger(body?.version)) fields.version = 'required';
  return {
    fields,
    data: { title, content, enabled: body?.enabled !== false, tags: [...new Set(tags)], addressees, schedule: s && Object.values(s).some((v) => (Array.isArray(v) ? v.length : v)) ? s : null },
  };
}

/** Code points the mock "font" cannot draw: anything outside the Basic Multilingual Plane (emoji). */
function unsupported(model) {
  const out = [];
  for (const para of model.paragraphs) {
    for (const run of para.runs) {
      for (const ch of run.text) if (ch.codePointAt(0) > 0xffff && !out.includes(ch)) out.push(ch);
    }
  }
  return out;
}

function warningsOf(model) {
  const missing = unsupported(model);
  return missing.length ? [{ code: 'unsupported_characters', characters: missing, codePoints: missing.map((c) => `U+${c.codePointAt(0).toString(16).toUpperCase()}`) }] : [];
}

async function tinyPng() {
  const bin = atob(TINY_PNG_B64);
  return new Blob([Uint8Array.from(bin, (c) => c.charCodeAt(0))], { type: 'image/png' });
}

/** Draws the message into a w x h cell widget of a 1072 x 1448 portrait target (16 rows), shrink-to-fit. */
async function drawMessage({ model, w, h, persons }) {
  if (typeof OffscreenCanvas === 'undefined' && typeof document === 'undefined') return tinyPng();
  const width = Math.round((1072 * w) / 12);
  const height = Math.round((1412 * h) / 16);
  const canvas = typeof OffscreenCanvas !== 'undefined' ? new OffscreenCanvas(width, height) : Object.assign(document.createElement('canvas'), { width, height });
  const g = canvas.getContext('2d');
  g.fillStyle = '#fff';
  g.fillRect(0, 0, width, height);
  const pad = 18;
  const markers = persons.map((x) => x.shortLabel || '?');
  let top = pad;
  if (markers.length) {
    g.font = 'bold 20px sans-serif';
    g.textBaseline = 'middle';
    markers.forEach((label, i) => {
      const cx = pad + 18 + i * 42;
      g.fillStyle = '#333';
      g.beginPath();
      g.arc(cx, pad + 18, 18, 0, Math.PI * 2);
      g.fill();
      g.fillStyle = '#fff';
      g.textAlign = 'center';
      g.fillText(label, cx, pad + 19);
    });
    top += 44;
  }
  const lineLayout = (scale) => {
    const lines = [];
    for (const para of model.paragraphs) {
      const words = [];
      for (const run of para.runs) {
        for (const part of run.text.split(/(\s+)/)) if (part) words.push({ text: part, run });
      }
      let line = { items: [], width: 0, size: 0, align: para.align ?? 'left' };
      const indent = para.bullet ? 34 * scale : 0;
      const max = width - 2 * pad - indent;
      const flush = () => {
        line.indent = indent;
        line.bullet = para.bullet && !lines.some((l) => l.para === para);
        line.para = para;
        lines.push(line);
        line = { items: [], width: 0, size: 0, align: para.align ?? 'left' };
      };
      for (const word of words) {
        const px = Math.round(44 * scale * (SIZE_SCALE[word.run.size] ?? 1));
        g.font = `${word.run.italic ? 'italic ' : ''}${word.run.bold ? 'bold ' : ''}${px}px sans-serif`;
        const wWidth = g.measureText(word.text).width;
        if (line.width + wWidth > max && line.items.length && word.text.trim()) flush();
        if (!line.items.length && !word.text.trim()) continue;
        line.items.push({ ...word, px, width: wWidth });
        line.width += wWidth;
        line.size = Math.max(line.size, px);
      }
      if (!line.size) line.size = Math.round(44 * scale);
      flush();
    }
    return lines;
  };
  let scale = 1;
  let lines = lineLayout(scale);
  const total = (ls) => ls.reduce((s, l) => s + l.size * 1.25, 0);
  while (total(lines) > height - top - pad && scale > 0.3) {
    scale *= 0.9;
    lines = lineLayout(scale);
  }
  let y = top + Math.max(0, (height - top - pad - total(lines)) / 2);
  g.textBaseline = 'alphabetic';
  g.textAlign = 'left';
  g.fillStyle = '#000';
  for (const line of lines) {
    const baseline = y + line.size;
    let x = pad + line.indent;
    const free = width - 2 * pad - line.indent - line.width;
    if (line.align === 'center') x += free / 2;
    if (line.align === 'right') x += free;
    if (line.bullet) {
      g.beginPath();
      g.arc(pad + line.indent / 2, baseline - line.size * 0.32, Math.max(3, line.size * 0.12), 0, Math.PI * 2);
      g.fill();
    }
    for (const item of line.items) {
      g.font = `${item.run.italic ? 'italic ' : ''}${item.run.bold ? 'bold ' : ''}${item.px}px sans-serif`;
      g.fillText(item.text, x, baseline);
      if (item.run.underline) g.fillRect(x, baseline + 4, item.width, Math.max(2, item.px / 16));
      x += item.width;
    }
    y += line.size * 1.25;
  }
  if (canvas.convertToBlob) return canvas.convertToBlob({ type: 'image/png' });
  return new Promise((resolve) => canvas.toBlob(resolve, 'image/png'));
}

function png(blob, headers = {}) {
  return new Response(blob, { status: 200, headers: { 'Content-Type': 'image/png', 'Cache-Control': 'no-store', ...headers } });
}

const cells = (v, def, max) => {
  const n = Number(v);
  return Number.isInteger(n) && n >= 1 && n <= max ? n : def;
};

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const items = mock.fresh ? [] : seed();
  mock.state.messages = { items };
  let next = items.length + 1;
  const zoneOf = (query) => query.zone || mock.timeZone;
  const view = (m, zone) => ({ ...m, activeNow: m.enabled && activeAt(m.schedule, mock.now(), zone), warnings: warningsOf(m.content) });
  const find = (id) => items.find((m) => m.id === id);
  const personsOf = (ids) => mock.persons.filter((x) => (ids ?? []).map(String).includes(String(x.id)));

  mock.route('GET', API, ({ query }) => [...items].sort((a, b) => a.title.localeCompare(b.title, 'de')).map((m) => view(m, zoneOf(query))));
  mock.route('GET', `${API}/tags`, () => [...new Set(items.flatMap((m) => m.tags))].sort());
  mock.route('POST', API, ({ body, query }) => {
    const { fields, data } = validate(body, mock.persons, { requireVersion: false });
    if (Object.keys(fields).length) return mock.error(400, 'validation_failed', { fields });
    const now = mock.now().toISOString();
    const created = { id: `m${next++}`, ...data, version: 0, createdAt: now, updatedAt: now };
    items.push(created);
    return mock.json(201, view(created, zoneOf(query)));
  });
  mock.route('POST', `${API}/preview.png`, async ({ body }) => {
    const model = normalizeModel(body?.content);
    const missing = unsupported(model);
    const headers = missing.length ? { 'X-Inkboard-Unsupported-Characters': missing.map((c) => `U+${c.codePointAt(0).toString(16).toUpperCase()}`).join(',') } : {};
    const target = body?.targetId ? mock.targets.find((x) => String(x.id) === String(body.targetId)) : null;
    if (body?.targetId && !target) return mock.error(404, 'not_found');
    return png(await drawMessage({ model, w: cells(body?.w, 6, 12), h: cells(body?.h, 4, 40), persons: personsOf(body?.addressees) }), headers);
  });
  mock.route('GET', `${API}/:id`, ({ params, query }) => {
    const m = find(params.id);
    return m ? view(m, zoneOf(query)) : mock.error(404, 'not_found');
  });
  mock.route('PUT', `${API}/:id`, ({ params, body, query }) => {
    const m = find(params.id);
    if (!m) return mock.error(404, 'not_found');
    const { fields, data } = validate(body, mock.persons, { requireVersion: true });
    if (Object.keys(fields).length) return mock.error(400, 'validation_failed', { fields });
    if (body.version !== m.version) return mock.json(409, { code: 'conflict', message: 'The message was changed in the meantime', current: view(m, zoneOf(query)) });
    Object.assign(m, data, { version: m.version + 1, updatedAt: mock.now().toISOString() });
    return view(m, zoneOf(query));
  });
  mock.route('PATCH', `${API}/:id`, ({ params, body, query }) => {
    const m = find(params.id);
    if (!m) return mock.error(404, 'not_found');
    if (typeof body?.enabled !== 'boolean' || Object.keys(body).length !== 1) return mock.error(400, 'validation_failed', { fields: { enabled: 'required, true or false (nothing else)' } });
    Object.assign(m, { enabled: body.enabled, version: m.version + 1, updatedAt: mock.now().toISOString() });
    return view(m, zoneOf(query));
  });
  mock.route('DELETE', `${API}/:id`, ({ params }) => {
    const i = items.findIndex((m) => m.id === params.id);
    if (i < 0) return mock.error(404, 'not_found');
    items.splice(i, 1);
    return null;
  });
  mock.route('GET', `${API}/:id/preview.png`, async ({ params, query }) => {
    const m = find(params.id);
    if (!m) return mock.error(404, 'not_found');
    return png(await drawMessage({ model: m.content, w: cells(query.w, 6, 12), h: cells(query.h, 4, 40), persons: personsOf(m.addressees) }));
  });
}
