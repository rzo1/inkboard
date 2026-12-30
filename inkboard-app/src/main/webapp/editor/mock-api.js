// In-memory mock backend that implements the admin REST API (as lib/api.js uses it) at the HTTP level.
// It is a fake `fetch`: lib/api.js runs unchanged on top of it (editor `?mock=1`, Node tests).
// Previews are drawn with a canvas (placeholder, not the real renderer).

import { gridSpec, widgetPixelRect, computeGrid, footerRect } from './grid-math.js';
import { validateLayout } from './layout-model.js';
import { validateValues } from '../lib/form-model.js';
import { pickLocalized } from '../lib/i18n.js';
import { wallToInstant, instantToWall } from '../lib/tz.js';
import { eligiblePages } from './playlist-model.js';

const L = (de, en) => ({ de, en });
const WEEKDAYS_MF = ['MON', 'TUE', 'WED', 'THU', 'FRI'];

export const MOCK_CSRF = 'mock-csrf-token';

export function mockWidgetTypes() {
  return [
    {
      id: 'core.clock', module: 'core', name: L('Datum und Uhrzeit', 'Date and time'),
      description: L('Kopfzeile mit Uhrzeit und Datum', 'Header with time and date'),
      minSize: { w: 4, h: 1 }, defaultSize: { w: 12, h: 2 },
      configSchema: { fields: [
        { key: 'format', type: 'select', label: L('Zeitformat', 'Time format'), required: true, default: 'HH:mm',
          options: [{ value: 'HH:mm', label: L('24 Stunden', '24 hours') }, { value: 'h:mm a', label: L('12 Stunden', '12 hours') }] },
        { key: 'showDate', type: 'boolean', label: L('Datum anzeigen', 'Show date'), default: true },
        { key: 'dateStyle', type: 'select', label: L('Datumsformat', 'Date style'), default: 'long',
          options: [{ value: 'long', label: L('Lang (Sonntag, 6. Dezember)', 'Long (Sunday, December 6)') }, { value: 'short', label: L('Kurz (So 06.12.)', 'Short (Sun 12/06)') }] },
      ] },
    },
    {
      id: 'core.battery', module: 'core', name: L('Akku', 'Battery'),
      minSize: { w: 2, h: 1 }, defaultSize: { w: 3, h: 1 },
      configSchema: { fields: [
        { key: 'showPercent', type: 'boolean', label: L('Prozent anzeigen', 'Show percent'), default: true },
        { key: 'showLastSeen', type: 'boolean', label: L('Zuletzt gesehen anzeigen', 'Show last seen'), default: false },
      ] },
    },
    {
      id: 'core.text', module: 'core', name: L('Notiz', 'Note'),
      minSize: { w: 2, h: 1 }, defaultSize: { w: 6, h: 3 },
      configSchema: { fields: [
        { key: 'text', type: 'text', label: L('Text', 'Text'), required: true, multiline: true, maxLength: 500, default: '' },
        { key: 'size', type: 'select', label: L('Schriftgröße', 'Font size'), default: 'medium',
          options: [{ value: 'small', label: L('Klein', 'Small') }, { value: 'medium', label: L('Mittel', 'Medium') }, { value: 'large', label: L('Groß', 'Large') }] },
        { key: 'person', type: 'person', label: L('Für', 'For'), allowShared: true, default: null,
          help: L('Zeigt die Markierung der Person an.', 'Shows the person\'s marker.') },
      ] },
    },
    {
      id: 'calendar.agenda', module: 'calendar', name: L('Termine', 'Agenda'),
      minSize: { w: 4, h: 3 }, defaultSize: { w: 6, h: 8 },
      configSchema: { fields: [
        { key: 'persons', type: 'multi-person', label: L('Personen', 'Persons'), emptyMeans: 'all', default: [] },
        { key: 'daysAhead', type: 'number', label: L('Tage voraus', 'Days ahead'), required: true, integer: true, min: 1, max: 14, default: 7 },
        { key: 'maxItems', type: 'number', label: L('Max. Einträge', 'Max. items'), integer: true, min: 1, max: 50, default: 12 },
        { key: 'showAllDay', type: 'boolean', label: L('Ganztägige Termine', 'All-day events'), default: true },
        { key: 'showMarker', type: 'boolean', label: L('Personenmarkierung', 'Person marker'), default: true },
      ] },
    },
    {
      id: 'calendar.week', module: 'calendar', name: L('Wochenübersicht', 'Week overview'),
      minSize: { w: 6, h: 4 }, defaultSize: { w: 12, h: 6 },
      configSchema: { fields: [
        { key: 'persons', type: 'multi-person', label: L('Personen', 'Persons'), emptyMeans: 'all', default: [] },
        { key: 'start', type: 'select', label: L('Beginn', 'Start'), default: 'monday',
          options: [{ value: 'monday', label: L('Montag', 'Monday') }, { value: 'today', label: L('Heute', 'Today') }] },
      ] },
    },
    {
      id: 'weather.current', module: 'weather', name: L('Wetter jetzt', 'Current weather'),
      minSize: { w: 3, h: 2 }, defaultSize: { w: 6, h: 3 },
      configSchema: { fields: [
        { key: 'showWind', type: 'boolean', label: L('Wind anzeigen', 'Show wind'), default: true },
        { key: 'showDewPoint', type: 'boolean', label: L('Taupunkt anzeigen', 'Show dew point'), default: false },
      ] },
    },
    {
      id: 'weather.forecast', module: 'weather', name: L('Vorhersage', 'Forecast'),
      minSize: { w: 4, h: 2 }, defaultSize: { w: 12, h: 3 },
      configSchema: { fields: [
        { key: 'days', type: 'number', label: L('Tage', 'Days'), required: true, integer: true, min: 1, max: 7, default: 4 },
      ] },
    },
    {
      id: 'mealplan.week', module: 'mealplan', name: L('Essensplan', 'Meal plan'),
      minSize: { w: 6, h: 4 }, defaultSize: { w: 12, h: 5 },
      configSchema: { fields: [
        { key: 'slots', type: 'multi-select', label: L('Mahlzeiten', 'Meals'), required: true, minItems: 1, default: ['lunch', 'dinner'],
          options: [{ value: 'breakfast', label: L('Frühstück', 'Breakfast') }, { value: 'lunch', label: L('Mittagessen', 'Lunch') }, { value: 'dinner', label: L('Abendessen', 'Dinner') }] },
        { key: 'range', type: 'select', label: L('Zeitraum', 'Range'), default: 'currentWeek',
          options: [{ value: 'currentWeek', label: L('Aktuelle Woche (Mo–So)', 'Current week (Mon–Sun)') }, { value: 'next7', label: L('Nächste 7 Tage', 'Next 7 days') }] },
        { key: 'highlightToday', type: 'boolean', label: L('Heute hervorheben', 'Highlight today'), default: true },
        { key: 'hideEmptyDays', type: 'boolean', label: L('Leere Tage ausblenden', 'Hide empty days'), default: false },
      ] },
    },
    {
      id: 'transit.departures', module: 'transit', name: L('Abfahrten', 'Departures'),
      minSize: { w: 4, h: 3 }, defaultSize: { w: 6, h: 5 },
      configSchema: { fields: [
        { key: 'commutes', type: 'multi-select', label: L('Pendelstrecken', 'Commutes'), required: true, default: [],
          options: [{ value: 'c1', label: L('Lauffen → Heilbronn (MEX12)', 'Lauffen → Heilbronn (MEX12)') }, { value: 'c2', label: L('Lauffen → Stuttgart (MEX18)', 'Lauffen → Stuttgart (MEX18)') }, { value: 'c3', label: L('Bus 664', 'Bus 664') }] },
        { key: 'maxRows', type: 'number', label: L('Max. Zeilen', 'Max. rows'), integer: true, min: 1, max: 12, default: 5 },
        { key: 'showInLeadTime', type: 'boolean', label: L('Schon in der Vorlaufzeit zeigen', 'Show already in the lead time'), default: false },
        { key: 'showLeaveIn', type: 'boolean', label: L('Zeit bis zur Abfahrt zeigen („in X min“)', 'Show time until departure ("in X min")'), default: true },
        { key: 'showDestination', type: 'boolean', label: L('Ziel zeigen', 'Show destination'), default: true },
        { key: 'style', type: 'select', label: L('Darstellung', 'Style'), default: 'compact',
          options: [{ value: 'compact', label: L('Kompakt', 'Compact') }, { value: 'large', label: L('Groß', 'Large') }] },
      ] },
    },
    {
      id: 'todo.list', module: 'todo', name: L('Aufgaben', 'To-dos'),
      minSize: { w: 3, h: 3 }, defaultSize: { w: 6, h: 6 },
      configSchema: { fields: [
        { key: 'persons', type: 'multi-person', label: L('Personen', 'Persons'), emptyMeans: 'all', default: [] },
        { key: 'maxItems', type: 'number', label: L('Max. Einträge', 'Max. items'), integer: true, min: 1, max: 30, default: 10 },
        { key: 'done', type: 'select', label: L('Erledigte', 'Done items'), default: 'hide',
          options: [{ value: 'hide', label: L('Ausblenden', 'Hide') }, { value: 'struck', label: L('Durchgestrichen', 'Struck through') }] },
      ] },
    },
  ];
}

export function mockPersons() {
  return [
    { id: 'p1', name: 'Anna', shortLabel: 'AN', marker: { tone: 2, style: 'solid' }, sortOrder: 1, active: true },
    { id: 'p2', name: 'Ben', shortLabel: 'BE', marker: { tone: 6, style: 'striped' }, sortOrder: 2, active: true },
    { id: 'p3', name: 'Clara', shortLabel: 'CL', marker: { tone: 11, style: 'outline' }, sortOrder: 3, active: true },
    { id: 'p4', name: 'Opa Karl', shortLabel: 'OK', marker: { tone: 4, style: 'dotted' }, sortOrder: 4, active: false },
  ];
}

function initialState() {
  const targets = [
    { id: 't1', name: 'Küche', width: 1072, height: 1448, rotation: 0, grayLevels: 16, locale: 'de-DE', timezone: 'Europe/Berlin', lastSeen: '2026-12-06T07:58:00+01:00', battery: 73, footer: { enabled: true, corner: 'bottom-right' } },
    { id: 't2', name: 'Flur (quer)', width: 1072, height: 1448, rotation: 90, grayLevels: 16, locale: 'de-DE', timezone: 'Europe/Berlin', lastSeen: null, battery: null, footer: { enabled: true, corner: 'top-left' } },
  ];
  const pages = {
    t1: [{ id: 'pg1', name: 'Morgen' }, { id: 'pg2', name: 'Abend' }],
    t2: [{ id: 'pg3', name: 'Übersicht' }],
  };
  const layouts = {
    pg1: { version: 1, widgets: [
      { id: 'wd1', type: 'core.clock', x: 0, y: 0, w: 9, h: 2, config: { format: 'HH:mm', showDate: true, dateStyle: 'long' } },
      { id: 'wd2', type: 'core.battery', x: 9, y: 0, w: 3, h: 1, config: { showPercent: true, showLastSeen: false } },
      { id: 'wd3', type: 'calendar.agenda', x: 0, y: 2, w: 6, h: 8, config: { persons: ['p1', 'p2'], daysAhead: 7, maxItems: 12, showAllDay: true, showMarker: true } },
      { id: 'wd4', type: 'weather.current', x: 6, y: 2, w: 6, h: 3, config: { showWind: true, showDewPoint: false } },
      { id: 'wd5', type: 'transit.departures', x: 6, y: 5, w: 6, h: 5, config: { commutes: ['c1', 'c2'], maxRows: 5, showInLeadTime: false, style: 'compact' } },
      { id: 'wd6', type: 'todo.list', x: 0, y: 10, w: 12, h: 6, config: { persons: ['p4'], maxItems: 10, done: 'hide' } },
    ] },
    pg2: { version: 1, widgets: [
      { id: 'wd7', type: 'core.clock', x: 0, y: 0, w: 12, h: 2, config: { format: 'HH:mm', showDate: true, dateStyle: 'long' } },
      { id: 'wd8', type: 'mealplan.week', x: 0, y: 2, w: 12, h: 8, config: { slots: ['lunch', 'dinner'], range: 'currentWeek', highlightToday: true, hideEmptyDays: false } },
    ] },
    pg3: { version: 1, widgets: [
      { id: 'wd9', type: 'core.clock', x: 0, y: 0, w: 12, h: 2, config: { format: 'HH:mm', showDate: true, dateStyle: 'short' } },
      { id: 'wd10', type: 'weather.forecast', x: 0, y: 2, w: 12, h: 4, config: { days: 4 } },
    ] },
  };
  const playlists = {
    t1: { version: 1, entries: [
      { pageId: 'pg1', enabled: true, windows: [{ start: '06:00', end: '09:00', days: WEEKDAYS_MF }] },
      { pageId: 'pg2', enabled: true, windows: [{ start: '16:00', end: '20:00', days: ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'] }] },
    ] },
    t2: { version: 1, entries: [{ pageId: 'pg3', enabled: true, windows: [] }] },
  };
  return { targets, pages, layouts, playlists, persons: mockPersons(), types: mockWidgetTypes(), nextId: 100 };
}

/**
 * @param {object} [o]
 * @param {number} [o.latencyMs] artificial latency
 * @param {boolean} [o.authenticated]
 * @param {boolean} [o.passwordChangeRequired]
 * @param {() => Date} [o.now]
 */
export function createMockBackend(o = {}) {
  const state = initialState();
  const session = { authenticated: o.authenticated ?? true, username: 'admin', passwordChangeRequired: !!o.passwordChangeRequired, csrfToken: MOCK_CSRF };
  const latency = o.latencyMs ?? 0;
  const now = o.now ?? (() => new Date());
  const log = [];
  let failNext = null;
  let rejectCsrf = false;
  let loginCount = 0;

  const typesById = () => new Map(state.types.map((t) => [t.id, t]));
  // the mock plays the server: it computes the authoritative grid (G1–G3) and sends it with targets and layouts
  const withGrid = (t) => ({ ...t, grid: computeGrid(t) });
  const serverSpec = (t) => gridSpec(t, computeGrid(t));
  const findTarget = (tid) => state.targets.find((t) => t.id === tid);
  const pageList = (tid) => (state.pages[tid] || []).map((p, i) => ({ id: p.id, name: p.name, position: i, widgetCount: state.layouts[p.id]?.widgets.length ?? 0, enabled: state.playlists[tid]?.entries.find((e) => e.pageId === p.id)?.enabled !== false }));

  function json(status, body, headers = {}) {
    return new Response(body === null ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } });
  }
  const err = (status, code, extra = {}) => json(status, { code, message: code, ...extra });

  async function handle(method, path, query, body, headers) {
    if (failNext) {
      const f = failNext;
      failNext = null;
      return err(f.status, f.code, f.extra || {});
    }
    if (path === '/api/admin/session' && method === 'GET') return json(200, session);
    if (path === '/api/admin/login' && method === 'POST') {
      if (body?.password !== 'admin') return err(401, 'invalid_credentials');
      // A2: a new session (id) and a new CSRF token after every login
      session.authenticated = true;
      loginCount += 1;
      session.csrfToken = `${MOCK_CSRF}-${loginCount}`;
      return json(200, session);
    }
    if (!session.authenticated) return err(401, 'unauthorized');
    if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(method)) {
      if (rejectCsrf) {
        rejectCsrf = false;
        return err(403, 'csrf_invalid');
      }
      if (headers['x-csrf-token'] !== session.csrfToken) return err(403, 'csrf_invalid');
    }
    if (session.passwordChangeRequired && path !== '/api/admin/password' && path !== '/api/admin/logout') return err(403, 'password_change_required');

    if (path === '/api/admin/widget-types' && method === 'GET') return json(200, state.types);
    if (path === '/api/admin/persons' && method === 'GET') return json(200, state.persons);
    if (path === '/api/admin/targets' && method === 'GET') return json(200, state.targets.map(withGrid));

    const m = path.match(/^\/api\/admin\/targets\/([^/]+)(\/.*)?$/);
    if (!m) return err(404, 'not_found');
    const tid = decodeURIComponent(m[1]);
    const target = findTarget(tid);
    if (!target) return err(404, 'not_found');
    const rest = m[2] || '';
    if (rest === '' && method === 'GET') return json(200, withGrid(target));

    if (rest === '/pages' && method === 'GET') return json(200, pageList(tid));
    if (rest === '/pages' && method === 'POST') {
      const name = String(body?.name ?? '').trim();
      if (!name) return err(400, 'validation_failed', { fields: { name: 'required' } });
      const page = { id: `pg${state.nextId++}`, name };
      state.pages[tid].push(page);
      const g = computeGrid(target);
      state.layouts[page.id] = { version: 1, widgets: [], grid: gridKey(g) };
      state.playlists[tid].entries.push({ pageId: page.id, enabled: true, windows: [] });
      state.playlists[tid].version += 1;
      return json(201, pageList(tid).find((p) => p.id === page.id));
    }
    if (rest === '/pages/order' && method === 'PUT') {
      const ids = body?.pageIds || [];
      const current = state.pages[tid].map((p) => p.id);
      if (ids.length !== current.length || !current.every((id) => ids.includes(id))) return err(400, 'validation_failed', { fields: { pageIds: 'notAPermutation' } });
      state.pages[tid] = ids.map((id) => state.pages[tid].find((p) => p.id === id));
      const pl = state.playlists[tid];
      pl.entries = ids.map((id) => pl.entries.find((e) => e.pageId === id));
      pl.version += 1;
      return json(200, pageList(tid));
    }
    if (rest === '/playlist' && method === 'GET') return json(200, state.playlists[tid]);
    if (rest === '/playlist' && method === 'PUT') {
      const pl = state.playlists[tid];
      if (body?.version !== pl.version) return err(409, 'conflict', { current: pl });
      const ids = (body.entries || []).map((e) => e.pageId);
      const current = state.pages[tid].map((p) => p.id);
      if (ids.length !== current.length || !current.every((id) => ids.includes(id))) return err(400, 'validation_failed', { fields: { entries: 'notAPermutation' } });
      state.playlists[tid] = { version: pl.version + 1, entries: JSON.parse(JSON.stringify(body.entries)) };
      state.pages[tid] = ids.map((id) => state.pages[tid].find((p) => p.id === id));
      return json(200, state.playlists[tid]);
    }
    if (rest === '/playlist/check' && method === 'POST') {
      // like the server: a wall time of the target's zone; inside a DST gap the first instant after it
      const at = String(body?.at ?? '');
      const instant = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/.test(at) ? wallToInstant(at.slice(0, 16), target.timezone) : new Date(at);
      if (!instant || Number.isNaN(instant.getTime())) return err(400, 'validation_failed', { fields: { at: 'invalid' } });
      const wall = instantToWall(instant, target.timezone);
      const entries = Array.isArray(body?.entries) ? body.entries : state.playlists[tid].entries;
      const res = eligiblePages({ entries }, { weekday: wall.weekday, minutes: wall.minutes, date: wall.wall.slice(0, 10) });
      return json(200, { at: instant.toISOString(), local: wall.wall, weekday: wall.weekday, timezone: target.timezone, gap: /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(at) && wall.wall !== at.slice(0, 16), overlap: false, ...res });
    }
    if (rest === '/widget-preview.png' && method === 'POST') {
      const type = typesById().get(body?.type);
      if (!type) return err(400, 'validation_failed', { fields: { type: 'unknown' } });
      const v = configErrors(type.configSchema, body.config || {}, state.persons);
      if (!v.valid) return err(400, 'validation_failed', { fields: prefixKeys(v.errors, 'config.') });
      const spec = serverSpec(target);
      const w = { type: body.type, x: 0, y: 0, w: body.w, h: body.h, config: body.config };
      const rect = widgetPixelRect(w, spec);
      return png(await drawPreview({ width: rect.width, height: rect.height, widgets: [{ ...w, rect: { x: 0, y: 0, width: rect.width, height: rect.height } }], at: query.at }));
    }

    const pm = rest.match(/^\/pages\/([^/]+)(\/.*)?$/);
    if (!pm) return err(404, 'not_found');
    const pid = decodeURIComponent(pm[1]);
    const page = (state.pages[tid] || []).find((p) => p.id === pid);
    if (!page) return err(404, 'not_found');
    const sub = pm[2] || '';
    if (sub === '' && method === 'PATCH') {
      const name = String(body?.name ?? '').trim();
      if (!name) return err(400, 'validation_failed', { fields: { name: 'required' } });
      page.name = name;
      return json(200, pageList(tid).find((p) => p.id === pid));
    }
    if (sub === '' && method === 'DELETE') {
      state.pages[tid] = state.pages[tid].filter((p) => p.id !== pid);
      delete state.layouts[pid];
      const pl = state.playlists[tid];
      pl.entries = pl.entries.filter((e) => e.pageId !== pid);
      pl.version += 1;
      return new Response(null, { status: 204 });
    }
    const spec = serverSpec(target);
    const grid = computeGrid(target);
    if (sub === '/layout' && method === 'GET') {
      const l = state.layouts[pid];
      return json(200, { pageId: pid, version: l.version, grid, widgets: l.widgets });
    }
    if (sub === '/layout' && method === 'PUT') {
      const l = state.layouts[pid];
      const current = () => ({ pageId: pid, version: l.version, grid, widgets: l.widgets });
      if (body?.version !== l.version || staleGrid(l, body, grid)) return err(409, 'conflict', { current: current() });
      const widgets = (body.widgets || []).map((w, i) => ({ ...w, cid: String(i) }));
      const problems = validateLayout(widgets, spec.columns, spec.rows, typesById());
      const fields = {};
      for (const p of problems) fields[`widgets[${p.cid}]`] = p.code;
      widgets.forEach((w, i) => {
        const type = typesById().get(w.type);
        if (!type) return;
        const v = configErrors(type.configSchema, w.config || {}, state.persons);
        for (const [k, e] of Object.entries(v.errors)) fields[`widgets[${i}].config.${k}`] = e.code;
      });
      if (Object.keys(fields).length) return err(400, 'validation_failed', { fields });
      l.version += 1;
      l.grid = gridKey(grid);
      l.widgets = widgets.map(({ cid, ...w }) => ({ ...w, id: w.id ?? `wd${state.nextId++}` }));
      return json(200, current());
    }
    if (sub === '/preview.png' && (method === 'GET' || method === 'POST')) {
      const l = state.layouts[pid];
      const versioned = Number.isInteger(body?.version);
      if (method === 'POST' && ((versioned && body.version !== l.version) || ((versioned || body?.grid) && staleGrid(l, body, grid)))) {
        return err(409, 'conflict', { current: { pageId: pid, version: l.version, grid, widgets: l.widgets } });
      }
      const widgets = method === 'POST' ? body?.widgets || [] : state.layouts[pid].widgets;
      const rendered = widgets.map((w) => ({ ...w, rect: widgetPixelRect(w, spec) }));
      return png(await drawPreview({ width: spec.logicalWidth, height: spec.logicalHeight, widgets: rendered, at: query.at, rotation: query.view === 'device' ? spec.rotation : 0, title: page.name, draft: method === 'POST', footer: footerRect(spec) }));
    }
    const wm = sub.match(/^\/widgets\/([^/]+)\/preview\.png$/);
    if (wm && method === 'GET') {
      const w = state.layouts[pid].widgets.find((x) => x.id === decodeURIComponent(wm[1]));
      if (!w) return err(404, 'not_found');
      const rect = widgetPixelRect(w, spec);
      return png(await drawPreview({ width: rect.width, height: rect.height, widgets: [{ ...w, rect: { x: 0, y: 0, width: rect.width, height: rect.height } }], at: query.at }));
    }
    return err(404, 'not_found');
  }

  function png(blob) {
    return new Response(blob, { status: 200, headers: { 'Content-Type': 'image/png', 'Cache-Control': 'no-store' } });
  }

  function drawPreview(opts) {
    return renderMockPng({ ...opts, types: typesById(), persons: state.persons, now: opts.at ? new Date(opts.at) : now() });
  }

  async function mockFetch(input, init = {}) {
    const url = new URL(typeof input === 'string' ? input : input.url, 'http://mock.local');
    const method = (init.method || 'GET').toUpperCase();
    const headers = {};
    for (const [k, v] of Object.entries(init.headers || {})) headers[k.toLowerCase()] = v;
    const body = init.body ? JSON.parse(init.body) : undefined;
    const query = Object.fromEntries(url.searchParams.entries());
    log.push({ method, path: url.pathname, query, headers, body });
    if (latency) await new Promise((r) => setTimeout(r, latency));
    if (init.signal?.aborted) throw new DOMException('aborted', 'AbortError');
    return handle(method, url.pathname, query, body, headers);
  }

  return {
    fetch: mockFetch,
    state,
    session,
    log,
    /** Makes the next request fail with the given status/code (e.g. 500, 'server_error'). */
    failNextRequest(status, code, extra) {
      failNext = { status, code, extra };
    },
    /** Simulates another editor saving the page: bumps the version, so the next save gets 409. */
    simulateConcurrentEdit(pageId) {
      const l = state.layouts[pageId];
      if (l) l.version += 1;
    },
    /**
     * Simulates turning a target by 90 degrees in the PWA's target settings (like the server's updateTarget):
     * widgets are moved into the new grid; a moved page gets a new layout version (made on the new grid), an
     * unmoved one keeps its version and its grid stamp (the old grid).
     */
    simulateRotation(targetId) {
      const target = state.targets.find((t) => t.id === targetId);
      if (!target) return;
      const oldKey = gridKey(computeGrid(target));
      target.rotation = (target.rotation + 90) % 360;
      const { columns, rows } = serverSpec(target);
      for (const page of state.pages[targetId] || []) {
        const l = state.layouts[page.id];
        if (!l) continue;
        const before = JSON.stringify(l.widgets);
        l.widgets = l.widgets.map((w) => {
          const width = Math.min(w.w, columns);
          const height = Math.min(w.h, rows);
          return { ...w, w: width, h: height, x: Math.min(w.x, columns - width), y: Math.min(w.y, rows - height) };
        });
        l.grid = l.grid ?? oldKey;
        if (JSON.stringify(l.widgets) !== before) {
          l.version += 1;
          l.grid = gridKey(computeGrid(target));
        }
      }
    },
    /** Simulates an expired session: every admin call answers 401 until the client logs in again (password admin). */
    expireSession() {
      session.authenticated = false;
    },
    /** Rejects the next mutating request with 403 csrf_invalid (the client must refresh and retry). */
    rejectCsrfOnce() {
      rejectCsrf = true;
    },
  };
}

/** "<cols>x<rows>" of a server grid. */
function gridKey(g) {
  return `${g.cols}x${g.rows}`;
}

/**
 * Like the server's check: the sent grid is not the current one, or (no grid sent) the layout's version was made on
 * another grid. A layout without a stamp (seed data) is not checked.
 */
/**
 * Config validation like the server's ConfigSchema.validate: the client's rules plus "a select is always one of its
 * option values" (a present null is 'missing' on the server, the client alone would accept it for optional selects).
 */
function configErrors(schema, config, persons) {
  const v = validateValues(schema, config, { persons });
  const errors = { ...v.errors };
  for (const f of schema?.fields ?? []) {
    if (f && f.type === 'select' && Object.prototype.hasOwnProperty.call(config, f.key) && config[f.key] === null) errors[f.key] = { code: 'missing' };
  }
  return { valid: Object.keys(errors).length === 0, errors };
}

function staleGrid(layout, body, grid) {
  if (body?.grid) return gridKey(body.grid) !== gridKey(grid);
  return !!layout.grid && layout.grid !== gridKey(grid);
}

function prefixKeys(errors, prefix) {
  const out = {};
  for (const [k, v] of Object.entries(errors)) out[prefix + k] = v.code;
  return out;
}

// 1x1 white PNG, used where no canvas exists (Node tests).
const TINY_PNG_B64 = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAACklEQVR4nGP4DwABAQEAWjZJ7wAAAABJRU5ErkJggg==';

/** Draws a grayscale placeholder of the page (boxes, names, a clock). Returns a PNG Blob. */
export async function renderMockPng({ width, height, widgets, types, persons = [], now = new Date(), rotation = 0, title = '', draft = false, footer = null }) {
  const canDraw = typeof OffscreenCanvas !== 'undefined' || typeof document !== 'undefined';
  if (!canDraw) {
    const bin = atob(TINY_PNG_B64);
    return new Blob([Uint8Array.from(bin, (c) => c.charCodeAt(0))], { type: 'image/png' });
  }
  const rotated = rotation === 90 || rotation === 270;
  const cw = Math.max(1, rotated ? height : width);
  const ch = Math.max(1, rotated ? width : height);
  const canvas = typeof OffscreenCanvas !== 'undefined' ? new OffscreenCanvas(cw, ch) : Object.assign(document.createElement('canvas'), { width: cw, height: ch });
  const g = canvas.getContext('2d');
  g.fillStyle = '#fff';
  g.fillRect(0, 0, cw, ch);
  g.save();
  if (rotation) {
    g.translate(cw / 2, ch / 2);
    g.rotate((rotation * Math.PI) / 180);
    g.translate(-width / 2, -height / 2);
  }
  const unit = Math.max(12, Math.round(Math.min(width, height) / 40));
  const lang = 'de';
  const personName = new Map(persons.map((p) => [p.id, p]));
  for (const w of widgets) {
    const r = w.rect;
    const type = types.get(w.type);
    g.fillStyle = '#eee';
    g.fillRect(r.x + 4, r.y + 4, r.width - 8, r.height - 8);
    g.strokeStyle = '#000';
    g.lineWidth = 3;
    g.strokeRect(r.x + 4, r.y + 4, r.width - 8, r.height - 8);
    g.fillStyle = '#000';
    g.textBaseline = 'top';
    g.font = `bold ${unit}px sans-serif`;
    clipText(g, type ? pickLocalized(type.name, lang) : w.type, r.x + 16, r.y + 14, r.width - 32);
    g.font = `${Math.round(unit * 0.75)}px sans-serif`;
    g.fillStyle = '#444';
    if (w.type === 'core.clock') {
      const hh = String(now.getHours()).padStart(2, '0');
      const mm = String(now.getMinutes()).padStart(2, '0');
      g.font = `bold ${Math.min(r.height - 30, unit * 3)}px sans-serif`;
      g.fillStyle = '#000';
      g.textBaseline = 'bottom';
      g.fillText(`${hh}:${mm}`, r.x + 16, r.y + r.height - 12);
    } else if (w.type === 'core.text') {
      clipText(g, String(w.config?.text || '…'), r.x + 16, r.y + 20 + unit, r.width - 32);
    } else {
      const ids = Array.isArray(w.config?.persons) ? w.config.persons : [];
      const label = ids.map((id) => personName.get(id)?.shortLabel ?? '?').join(' ');
      clipText(g, `${w.w}×${w.h}${label ? `  ${label}` : ''}`, r.x + 16, r.y + 20 + unit, r.width - 32);
      for (let i = 0; i < 4; i += 1) {
        const y = r.y + 30 + unit * (2.2 + i * 1.2);
        if (y + unit > r.y + r.height - 10) break;
        g.fillStyle = `rgb(${120 + i * 30},${120 + i * 30},${120 + i * 30})`;
        g.fillRect(r.x + 16, y, (r.width - 32) * (0.9 - i * 0.15), unit * 0.6);
      }
    }
  }
  g.fillStyle = '#000';
  g.textBaseline = 'bottom';
  g.font = `${Math.round(unit * 0.7)}px sans-serif`;
  if (footer) {
    // the "last updated" footer band (G1), drawn by the pipeline, never covered by widgets
    g.fillStyle = '#ddd';
    g.fillRect(footer.x, footer.y, footer.width, footer.height);
    g.fillStyle = '#000';
    g.textBaseline = 'middle';
    g.font = `${Math.round(footer.height * 0.55)}px sans-serif`;
    const stamp = `${draft ? 'Entwurf · ' : ''}Mock ${title} · Stand: ${now.toLocaleTimeString('de-DE')}`;
    g.textAlign = 'right';
    g.fillText(stamp, footer.x + footer.width - 8, footer.y + footer.height / 2);
    g.textAlign = 'left';
  }
  g.restore();
  if (canvas.convertToBlob) return canvas.convertToBlob({ type: 'image/png' });
  return new Promise((resolve) => canvas.toBlob(resolve, 'image/png'));
}

function clipText(g, text, x, y, maxWidth) {
  let s = text;
  while (s.length > 1 && g.measureText(s).width > maxWidth) s = s.slice(0, -2) + '…';
  if (maxWidth > 0) g.fillText(s, x, y);
}
