// Mock endpoints of the section "Einstellungen" (settings) for ?mock=1. Synthetic data only.
//
// Owned routes (rule 7): GET /api/admin/status (devices + data sources), GET /api/admin/backup, GET /api/admin/about,
// GET /api/admin/about/licenses/:id. The device part of the status comes from mock.state.devices (the devices
// section's targets with state and telemetry) when it is there, else from the editor mock's targets.
//
// The "Erweitert" page also edits settings that other sections own (calendar and waste time zones, photo limits,
// warning polling, meal slots). This file does NOT register those routes: like the start page's mock it adds a
// FALLBACK behind the mock's fetch that answers only requests no registered route matches (404 without an owner).
// Once the owning section mocks them, the fallback is never reached for those paths. Its data lives in
// mock.state.settings.fallback.
//
// Flags: ?fresh=1 (no sources, no devices), ?fail=<status> (also the fallback answers it), ?backup=busy (the backup
// answers 409 like a second concurrent backup), ?backup=fail (500 backup_failed).

import { matchPattern } from '../core/router.js';

const MIN = 60 * 1000;
const HOUR = 60 * MIN;

/** The data sources as GET /api/admin/status sends them, anchored at `now` (synthetic names only). */
export function demoSources(now) {
  const t = (ms) => new Date(now.getTime() + ms).toISOString();
  const label = (de, en = de) => ({ de, en });
  return [
    { id: 'calendar.sub-1', label: label('Familie'), lastSuccess: t(-12 * MIN), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(18 * MIN) },
    { id: 'calendar.sub-2', label: label('Schule'), lastSuccess: t(-14 * HOUR), lastFailure: t(-7 * MIN), lastError: 'HTTP 503 from the server',
      lastErrorText: label('Server nicht verfügbar', 'Server not available'), nextAttempt: t(13 * MIN) },
    { id: 'weather.catalog', label: label('DWD-Stationsliste', 'DWD station list'), lastSuccess: t(-3 * 24 * HOUR), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(4 * 24 * HOUR) },
    { id: 'weather.station.X999', label: label('Wetter Musterstadt', 'Weather Musterstadt'), lastSuccess: t(-30 * MIN), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(30 * MIN) },
    { id: 'weather.warnings.49.1_9.2', label: label('Wetterwarnungen Küche, Flur', 'Weather warnings Küche, Flur'), lastSuccess: t(-4 * MIN), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(6 * MIN) },
    { id: 'transit.provider-p1', label: label('Abfahrten: EFA-BW', 'Departures: EFA-BW'), lastSuccess: t(-1 * MIN), lastFailure: t(-26 * HOUR), lastError: 'timeout after 10 s', lastErrorText: null, nextAttempt: null },
    { id: 'waste.sub-1', label: label('Abfuhrkalender Musterstadt', 'Waste calendar Musterstadt'), lastSuccess: t(-5 * HOUR), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(-1 * MIN) },
  ];
}

/** A target of the devices mock (status + telemetry) or the editor mock as GET /api/admin/status sends it. */
export function statusTarget(t, i, now) {
  const at = (ms) => new Date(now.getTime() + ms).toISOString();
  const base = { id: t.id, name: t.name, refreshSeconds: t.refreshSeconds ?? 1800, quietHours: t.quietHours ?? null, scriptExpected: t.scriptExpected ?? 2, batteryHistory: [] };
  if (t.status && t.telemetry) {
    const tm = t.telemetry;
    return {
      ...base, state: t.status.state, flags: [...(t.status.flags ?? [])], lastSeen: t.lastSeen ?? null, expectedNext: t.expectedNext ?? null,
      battery: tm.battery, charging: tm.charging, wifi: tm.wifi, firmware: tm.firmware, model: tm.model, modelName: tm.modelName,
      uptimeSeconds: tm.uptimeSeconds, script: tm.script, scheduled: tm.scheduled, lastResult: tm.lastResult,
      temperature: tm.temperature, storageMiB: tm.storageMiB, memoryMiB: tm.memoryMiB,
    };
  }
  const empty = { charging: null, wifi: null, firmware: null, model: null, modelName: null, uptimeSeconds: null, script: null, scheduled: null, lastResult: null, temperature: null, storageMiB: null, memoryMiB: null };
  if (i === 0) return { ...base, ...empty, state: 'ONLINE', flags: [], battery: 73, charging: false, lastSeen: at(-3 * MIN), expectedNext: at(27 * MIN), firmware: '5.16.2.1.1', script: 2, lastResult: 'ok' };
  if (i === 1) return { ...base, ...empty, state: 'LATE', flags: ['BATTERY_LOW', 'SCRIPT_OUTDATED'], battery: 15, charging: false, lastSeen: at(-78 * MIN), expectedNext: at(-48 * MIN), script: 1, lastResult: 'timeout' };
  return { ...base, ...empty, state: 'NEVER_SEEN', flags: [], battery: null, lastSeen: null, expectedNext: null };
}

const LICENSES = {
  'third-party': 'Third-party components (mock text)\n\n| Component | License |\n|---|---|\n| TwelveMonkeys ImageIO | BSD-3-Clause |\n| Bootstrap 5.3.8 (CSS) | MIT |\n| Bootstrap Icons | MIT |\n| gridstack.js | MIT |\n| Atkinson Hyperlegible | OFL-1.1 |\n',
  license: '                                 Apache License\n                           Version 2.0, January 2004\n                        http://www.apache.org/licenses/\n\n(mock text)\n',
  notice: 'Inkboard\nCopyright 2026 (mock text)\n\nThis product includes software developed at The Apache Software Foundation.\n',
};

/** Fallback data of the endpoints other sections own (see the module comment). */
export function fallbackData() {
  return {
    calendar: { timezone: 'Europe/Berlin' },
    waste: { timezone: 'Europe/Berlin' },
    photo: { maxUploadMb: 25, maxMegapixels: 50 },
    warnings: { intervalMinutes: 10, minIntervalMinutes: 10, maxIntervalMinutes: 60, staleAfterMinutes: 30 },
    slots: [
      { id: 'breakfast', name: { de: 'Frühstück', en: 'Breakfast' }, sortOrder: 0, active: true },
      { id: 'lunch', name: { de: 'Mittagessen', en: 'Lunch' }, sortOrder: 1, active: true },
      { id: 'dinner', name: { de: 'Abendessen', en: 'Dinner' }, sortOrder: 2, active: true },
      { id: 'coffee', name: { de: 'Kaffee & Kuchen', en: 'Coffee & cake' }, sortOrder: 3, active: false },
    ],
    /** Slots with meal plan entries (cannot be deleted: 409 slot_in_use). */
    used: new Set(['breakfast', 'lunch', 'dinner']),
    nextSlot: 1,
  };
}

function isZone(z) {
  if (typeof z !== 'string' || !/^[A-Za-z][A-Za-z0-9_+\-/]*$/.test(z)) return false;
  try {
    new Intl.DateTimeFormat('en', { timeZone: z });
    return true;
  } catch {
    return false;
  }
}

const inRange = (v, min, max) => Number.isInteger(v) && v >= min && v <= max;

/** The fallback routes (method, pattern, handler) on `data` (exported for the unit tests). */
export function fallbackRoutes(mock, data) {
  const err = (status, code, extra) => mock.error(status, code, extra);
  const zone = (key) => [
    { method: 'GET', pattern: `api/admin/${key}/settings`, handler: () => ({ ...data[key] }) },
    { method: 'PUT', pattern: `api/admin/${key}/settings`, handler: ({ body }) => {
      if (body && 'timezone' in body) {
        if (!isZone(body.timezone)) return err(400, 'validation_failed', { fields: { timezone: 'invalid' } });
        data[key].timezone = body.timezone;
      }
      return { ...data[key] };
    } },
  ];
  const slotName = (n) => {
    const de = typeof n?.de === 'string' ? n.de.trim() : '';
    const en = typeof n?.en === 'string' ? n.en.trim() : '';
    if (!de || [...de].length > 40 || [...en].length > 40) return null;
    return { de, en: en || de };
  };
  const ordered = () => data.slots.slice().sort((a, b) => a.sortOrder - b.sortOrder).map((s) => ({ ...s, name: { ...s.name } }));
  return [
    ...zone('calendar'),
    ...zone('waste'),
    { method: 'GET', pattern: 'api/admin/photo/settings', handler: () => ({ ...data.photo }) },
    { method: 'PUT', pattern: 'api/admin/photo/settings', handler: ({ body }) => {
      const fields = {};
      if (body?.maxUploadMb !== undefined && !inRange(body.maxUploadMb, 1, 100)) fields.maxUploadMb = 'invalid';
      if (body?.maxMegapixels !== undefined && !inRange(body.maxMegapixels, 1, 200)) fields.maxMegapixels = 'invalid';
      if (Object.keys(fields).length) return err(400, 'validation_failed', { fields });
      Object.assign(data.photo, { maxUploadMb: body.maxUploadMb ?? data.photo.maxUploadMb, maxMegapixels: body.maxMegapixels ?? data.photo.maxMegapixels });
      return { ...data.photo };
    } },
    { method: 'GET', pattern: 'api/admin/weather/warnings', handler: () => ({
      settings: { ...data.warnings },
      attribution: { de: 'Quelle: Deutscher Wetterdienst', en: 'Source: Deutscher Wetterdienst' },
      locations: [], targetsWithoutLocation: [],
    }) },
    { method: 'PUT', pattern: 'api/admin/weather/warnings/settings', handler: ({ body }) => {
      if (!inRange(body?.intervalMinutes, data.warnings.minIntervalMinutes, data.warnings.maxIntervalMinutes)) {
        return err(400, 'validation_failed', { fields: { intervalMinutes: 'invalid' } });
      }
      data.warnings.intervalMinutes = body.intervalMinutes;
      data.warnings.staleAfterMinutes = Math.max(30, 3 * body.intervalMinutes);
      return { ...data.warnings };
    } },
    { method: 'GET', pattern: 'api/admin/mealplan/slots', handler: () => ordered() },
    { method: 'POST', pattern: 'api/admin/mealplan/slots', handler: ({ body }) => {
      const name = slotName(body?.name);
      if (!name) return err(400, 'validation_failed', { fields: { name: 'required' } });
      const id = `slot${data.nextSlot++}`;
      const slot = { id, name, sortOrder: Math.max(-1, ...data.slots.map((s) => s.sortOrder)) + 1, active: body.active !== false };
      data.slots.push(slot);
      return mock.json(201, { ...slot, name: { ...slot.name } });
    } },
    { method: 'PUT', pattern: 'api/admin/mealplan/slots/order', handler: ({ body }) => {
      const ids = Array.isArray(body?.ids) ? body.ids : null;
      if (!ids || ids.length !== data.slots.length || new Set(ids).size !== ids.length || !ids.every((id) => data.slots.some((s) => s.id === id))) {
        return err(400, 'validation_failed', { fields: { ids: 'invalid' } });
      }
      ids.forEach((id, i) => {
        data.slots.find((s) => s.id === id).sortOrder = i;
      });
      return ordered();
    } },
    { method: 'PATCH', pattern: 'api/admin/mealplan/slots/:id', handler: ({ params, body }) => {
      const slot = data.slots.find((s) => s.id === params.id);
      if (!slot) return err(404, 'not_found');
      if (body?.name !== undefined) {
        const name = slotName(body.name);
        if (!name) return err(400, 'validation_failed', { fields: { name: 'required' } });
        slot.name = name;
      }
      if (typeof body?.active === 'boolean') slot.active = body.active;
      return { ...slot, name: { ...slot.name } };
    } },
    { method: 'DELETE', pattern: 'api/admin/mealplan/slots/:id', handler: ({ params }) => {
      const i = data.slots.findIndex((s) => s.id === params.id);
      if (i < 0) return err(404, 'not_found');
      if (data.used.has(params.id)) return err(409, 'slot_in_use');
      data.slots.splice(i, 1);
      return null;
    } },
  ];
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const now = mock.now();
  const sources = mock.fresh ? [] : demoSources(now);
  const fallback = fallbackData();
  const backupMode = mock.params.get('backup');
  mock.state.settings = { sources, fallback, backupBusy: backupMode === 'busy', backupFail: backupMode === 'fail', backups: 0 };
  const st = mock.state.settings;

  const targets = () => {
    const decorated = mock.state.devices?.targets;
    // the devices mock (status + telemetry) when it is there; ?fresh=1 is an installation without devices
    const list = Array.isArray(decorated) && decorated.every((t) => t.status) ? decorated : mock.fresh ? [] : mock.targets;
    return (list ?? []).map((t, i) => statusTarget(t, i, mock.now()));
  };

  mock.route('GET', '/api/admin/status', () => ({ targets: targets(), dataSources: st.sources.map((s) => ({ ...s })) }));

  mock.route('GET', '/api/admin/backup', () => {
    if (st.backupBusy) return mock.json(409, { code: 'conflict', message: 'A backup is being created right now, try again in a moment' });
    if (st.backupFail) return mock.json(500, { code: 'backup_failed', message: 'The backup could not be created (see the server log)' });
    st.backups += 1;
    // a tiny gzip member (empty payload): synthetic, only the file type matters
    const bytes = new Uint8Array([0x1f, 0x8b, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x03, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00]);
    return new Response(bytes, { status: 200, headers: {
      'Content-Type': 'application/gzip',
      'Content-Disposition': 'attachment; filename="inkboard-backup-20261219-064200Z.sql.gz"',
      'Cache-Control': 'no-store',
    } });
  });

  mock.route('GET', '/api/admin/about', () => ({
    version: '0.1.0-mock', java: '25.0.1+8', server: 'Apache Tomcat (TomEE 11.0.0-M2, mock)',
    modules: ['core', 'calendar', 'mealplan', 'messages', 'photo', 'todo', 'transit', 'waste', 'weather', 'wifi'],
    licenses: Object.keys(LICENSES).sort(),
  }));

  mock.route('GET', '/api/admin/about/licenses/:id', ({ params }) => (LICENSES[params.id]
    ? new Response(LICENSES[params.id], { status: 200, headers: { 'Content-Type': 'text/plain; charset=UTF-8' } })
    : mock.error(404, 'not_found')));

  // ---- fallback for the endpoints other sections own (never shadows an owner) ----
  const routes = fallbackRoutes(mock, fallback);
  const failStatus = Number(mock.params.get('fail') || 0);
  const inner = mock.fetch;
  mock.fetch = async (input, init = {}) => {
    const res = await inner(input, init);
    if (res.status !== 404) return res;
    const url = new URL(typeof input === 'string' ? input : input.url, 'http://mock.local');
    const method = (init.method || 'GET').toUpperCase();
    const segs = url.pathname.split('/').filter(Boolean);
    if (mock.routes.some((r) => r.method === method && matchPattern(r.pattern, segs))) return res;
    for (const r of routes) {
      if (r.method !== method) continue;
      const params = matchPattern(r.pattern, segs);
      if (!params) continue;
      const headers = {};
      for (const [k, v] of Object.entries(init.headers || {})) headers[k.toLowerCase()] = v;
      if (!mock.session.authenticated) return mock.error(401, 'unauthorized');
      if (method !== 'GET' && headers['x-csrf-token'] !== mock.session.csrfToken) return mock.error(403, 'csrf_invalid');
      if (mock.session.passwordChangeRequired) return mock.error(403, 'password_change_required');
      if (failStatus) return mock.error(failStatus, failStatus === 503 ? 'starting' : 'server_error');
      let body;
      if (typeof init.body === 'string' && init.body) {
        try {
          body = JSON.parse(init.body);
        } catch {
          body = undefined;
        }
      }
      const out = await r.handler({ params, query: Object.fromEntries(url.searchParams.entries()), body });
      if (out instanceof Response) return out;
      if (out === null || out === undefined) return new Response(null, { status: 204 });
      return mock.json(200, out);
    }
    return res;
  };
}
