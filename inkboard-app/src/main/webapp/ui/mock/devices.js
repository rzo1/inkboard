// Mock endpoints of the section "Geräte" (devices) for ?mock=1. Synthetic data only.
//
// The targets themselves live in the layout editor's mock backend (editor/mock-api.js: state.targets, pages,
// layouts, playlists; it answers the pages, layouts, previews and the playlist API). This file gives them what the
// real server sends besides (status, telemetry, refresh plan, token, location, quiet hours) and owns the target
// endpoints: list, read, create, change, delete, new token, battery history and the kindle-dash downloads (so
// ?fail=<status> reaches the device list too). Other sections read the devices through mock.state.devices (never these routes).
// ?fresh=1 is an installation without devices.

import { computeGrid } from '../../editor/grid-math.js';

const SCRIPT_EXPECTED = 2;
const MINUTE = 60 * 1000;
const HOUR = 60 * MINUTE;
const CORNERS = ['bottom-right', 'bottom-left', 'top-right', 'top-left'];

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const st = mock.backend.state;
  const now = mock.now();
  const ago = (ms) => new Date(now.getTime() - ms).toISOString();
  const history = {};
  let tokenCounter = 0;
  const newToken = () => {
    tokenCounter += 1;
    return `mock-token-${String(tokenCounter).padStart(4, '0')}-synthetic`;
  };

  /**
   * Battery samples every 2 h over the last 7 days: from `from` % down to `low` % at sample `chargeAt` (charging for
   * three samples up to 100 %), then down to `to` %, the current level. Without `chargeAt` straight from `from` to `to`.
   */
  function samples(from, to, chargeAt = null, low = 30) {
    const out = [];
    const n = 7 * 12;
    for (let i = 0; i <= n; i += 1) {
      const t = now.getTime() - (n - i) * 2 * HOUR;
      let level;
      let charging = false;
      if (chargeAt === null) level = from + ((to - from) * i) / n;
      else if (i < chargeAt) level = from + ((low - from) * i) / chargeAt;
      else if (i < chargeAt + 3) {
        level = low + ((100 - low) * (i - chargeAt + 1)) / 3;
        charging = true;
      } else level = 100 + ((to - 100) * (i - chargeAt - 3)) / (n - chargeAt - 3);
      out.push({ time: new Date(t).toISOString(), level: Math.round(level), charging });
    }
    return out;
  }

  /** Gives a target of the editor mock the server's extra fields (getters keep footer and page count in sync). */
  function decorate(t, extra) {
    Object.assign(t, {
      refreshSeconds: 1800,
      quietHours: { start: '23:00', end: '05:00' },
      latitude: null,
      longitude: null,
      footerBattery: false,
      tokenUnreadable: false,
      scriptExpected: SCRIPT_EXPECTED,
      expectedNext: null,
      refreshPlan: { schedule: '*/30 5-22 * * *', wakesPerDay: 36, awakeSecondsPerWake: 20, batteryDays: 24 },
      status: { state: 'NEVER_SEEN', flags: [] },
      version: 0,
      telemetry: { battery: null, charging: null, wifi: null, firmware: null, model: null, modelName: null, uptimeSeconds: null, script: null, temperature: null, storageMiB: null, memoryMiB: null, scheduled: null, lastResult: null },
      ...extra,
    });
    const token = newToken();
    t.accessToken = token;
    t.imagePath = `/api/targets/${t.id}/image.png?token=${token}`;
    t.footer ??= { enabled: true, corner: 'bottom-right' };
    Object.defineProperty(t, 'footerEnabled', { enumerable: true, configurable: true, get: () => t.footer.enabled !== false, set: (v) => { t.footer.enabled = !!v; } });
    Object.defineProperty(t, 'footerCorner', { enumerable: true, configurable: true, get: () => t.footer.corner ?? 'bottom-right', set: (v) => { t.footer.corner = v; } });
    Object.defineProperty(t, 'pageCount', { enumerable: true, configurable: true, get: () => (st.pages[t.id] ?? []).length });
    history[t.id] ??= [];
    return t;
  }

  function addTarget(name, extra = {}, pageName = 'Start') {
    const id = extra.id ?? `t${st.nextId++}`;
    const pageId = `pg${st.nextId++}`;
    const t = { id, name, width: 1072, height: 1448, rotation: 0, grayLevels: 16, locale: 'de-DE', timezone: 'Europe/Berlin', lastSeen: null, battery: null, footer: { enabled: true, corner: 'bottom-right' } };
    st.targets.push(t);
    st.pages[id] = [{ id: pageId, name: pageName }];
    st.layouts[pageId] = { version: 1, widgets: [
      { id: `wd${st.nextId++}`, type: 'core.clock', x: 0, y: 0, w: 9, h: 2, config: { format: 'HH:mm', showDate: true, dateStyle: 'long' } },
      { id: `wd${st.nextId++}`, type: 'core.battery', x: 9, y: 0, w: 3, h: 1, config: { showPercent: true, showLastSeen: false } },
    ] };
    st.playlists[id] = { version: 1, entries: [{ pageId, enabled: true, validFrom: null, validUntil: null, exclusive: false, windows: [] }] };
    return decorate(t, extra);
  }

  if (mock.fresh) {
    for (const t of st.targets.splice(0)) {
      for (const p of st.pages[t.id] ?? []) delete st.layouts[p.id];
      delete st.pages[t.id];
      delete st.playlists[t.id];
    }
  } else {
    const byId = (id) => st.targets.find((t) => t.id === id);
    const kitchen = byId('t1');
    if (kitchen) {
      decorate(kitchen, {
        lastSeen: ago(3 * MINUTE), battery: 73, expectedNext: new Date(now.getTime() + 27 * MINUTE).toISOString(),
        latitude: 50.5, longitude: 10.0, footerBattery: true,
        status: { state: 'ONLINE', flags: [] },
        telemetry: { battery: 73, charging: false, wifi: 72, firmware: '5.16.2.1.1', model: '0G1', modelName: 'Kindle Paperwhite 3', uptimeSeconds: 4 * 86400 + 3 * 3600, script: 2, temperature: 21, storageMiB: 2310, memoryMiB: 74, scheduled: true, lastResult: 'ok' },
      });
      history.t1 = samples(88, 73, 40);
    }
    const hall = byId('t2');
    if (hall) {
      decorate(hall, {
        lastSeen: ago(78 * MINUTE), battery: 15, expectedNext: ago(48 * MINUTE),
        latitude: 50.5, longitude: 10.0, refreshSeconds: 3600, quietHours: null,
        status: { state: 'LATE', flags: ['BATTERY_LOW', 'SCRIPT_OUTDATED'] },
        refreshPlan: { schedule: '0 * * * *', wakesPerDay: 24, awakeSecondsPerWake: 20, batteryDays: 31 },
        telemetry: { battery: 15, charging: false, wifi: 38, firmware: '5.16.2.1.1', model: '0G4', modelName: 'Kindle Paperwhite 3', uptimeSeconds: 41 * 3600, script: 1, temperature: null, storageMiB: null, memoryMiB: null, scheduled: false, lastResult: 'timeout' },
      });
      history.t2 = samples(58, 15);
    }
    addTarget('Kinderzimmer', { id: 't3' }, 'Guten Morgen');
  }

  mock.state.devices = {
    /** The targets with status and telemetry (the same objects the API answers with). */
    get targets() {
      return st.targets;
    },
    history,
  };

  // ---------------------------------------------------------------- validation like TargetData

  function problems(t) {
    const f = {};
    const int = (v) => Number.isInteger(v);
    if (typeof t.name !== 'string' || !t.name.trim()) f.name = 'must not be blank';
    else if (t.name.length > 100) f.name = 'must be at most 100 characters';
    if (!int(t.width) || t.width < 100 || t.width > 4096) f.width = 'must be 100-4096';
    if (!int(t.height) || t.height < 100 || t.height > 4096) f.height = 'must be 100-4096';
    if (![0, 90, 180, 270].includes(t.rotation)) f.rotation = 'must be 0, 90, 180 or 270';
    if (!int(t.grayLevels) || t.grayLevels < 2 || t.grayLevels > 256) f.grayLevels = 'must be 2-256';
    if (!/^(de|en)(-[A-Z]{2})?$/.test(String(t.locale))) f.locale = 'must be a de or en language tag';
    try {
      new Intl.DateTimeFormat('en', { timeZone: t.timezone });
    } catch {
      f.timezone = 'unknown time zone';
    }
    if (!int(t.refreshSeconds) || t.refreshSeconds < 60 || t.refreshSeconds > 86400) f.refreshSeconds = 'must be 60-86400';
    if (!CORNERS.includes(t.footerCorner)) f.footerCorner = 'unknown corner';
    const lat = t.latitude;
    const lon = t.longitude;
    if ((lat === null) !== (lon === null)) f.latitude = 'latitude and longitude only together';
    if (lat !== null && !(typeof lat === 'number' && Math.abs(lat) <= 90)) f.latitude = 'must be -90..90';
    if (lon !== null && !(typeof lon === 'number' && Math.abs(lon) <= 180)) f.longitude = 'must be -180..180';
    const q = t.quietHours;
    const time = /^([01]\d|2[0-3]):[0-5]\d$/;
    if (q !== null && (!time.test(q?.start ?? '') || !time.test(q?.end ?? '') || q.start === q.end)) f.quietHours = 'start and end must be times HH:MM (00:00-23:59)';
    return f;
  }

  const KEYS = ['name', 'width', 'height', 'rotation', 'grayLevels', 'locale', 'timezone', 'latitude', 'longitude', 'refreshSeconds', 'footerEnabled', 'footerCorner', 'footerBattery', 'quietHours'];
  const find = (id) => st.targets.find((t) => t.id === id);
  const out = (t) => ({ ...t, grid: computeGrid(t) });

  mock.route('GET', '/api/admin/targets', () => st.targets.map(out));

  mock.route('GET', '/api/admin/targets/:id', ({ params }) => {
    const t = find(params.id);
    return t ? out(t) : mock.error(404, 'not_found');
  });

  mock.route('POST', '/api/admin/targets', ({ body }) => {
    const name = typeof body?.name === 'string' ? body.name.trim() : '';
    if (!name) return mock.error(400, 'validation_failed', { fields: { name: 'must not be blank' } });
    if (name.length > 100) return mock.error(400, 'validation_failed', { fields: { name: 'must be at most 100 characters' } });
    if (st.targets.length >= 20) return mock.error(409, 'limit_reached');
    const t = addTarget(name);
    return mock.json(201, out(t));
  });

  mock.route('PUT', '/api/admin/targets/:id', ({ params, body }) => {
    const t = find(params.id);
    if (!t) return mock.error(404, 'not_found');
    // optional optimistic lock as on the server (core V8 settings_version)
    if (body && body.version !== undefined && body.version !== null && body.version !== t.version) {
      return mock.error(409, 'conflict', { message: 'The device settings were changed in the meantime', current: out(t) });
    }
    const merged = { ...t };
    for (const k of KEYS) if (body && k in body) merged[k] = body[k];
    const f = problems(merged);
    if (Object.keys(f).length) return mock.error(400, 'validation_failed', { fields: f });
    for (const k of KEYS) if (body && k in body) t[k] = merged[k];
    t.version += 1;
    return { ...out(t), adjustedPages: [] };
  });

  mock.route('DELETE', '/api/admin/targets/:id', ({ params }) => {
    const i = st.targets.findIndex((t) => t.id === params.id);
    if (i < 0) return mock.error(404, 'not_found');
    const [t] = st.targets.splice(i, 1);
    for (const p of st.pages[t.id] ?? []) delete st.layouts[p.id];
    delete st.pages[t.id];
    delete st.playlists[t.id];
    delete history[t.id];
    return null;
  });

  mock.route('POST', '/api/admin/targets/:id/token', ({ params }) => {
    const t = find(params.id);
    if (!t) return mock.error(404, 'not_found');
    const token = newToken();
    t.accessToken = token;
    t.imagePath = `/api/targets/${t.id}/image.png?token=${token}`;
    t.tokenUnreadable = false;
    return out(t);
  });

  mock.route('GET', '/api/admin/targets/:id/battery-history', ({ params }) => {
    if (!find(params.id)) return mock.error(404, 'not_found');
    return history[params.id] ?? [];
  });

  mock.route('GET', '/api/admin/targets/:id/kindle-dash/:file', ({ params, query }) => {
    const t = find(params.id);
    if (!t) return mock.error(404, 'not_found');
    const server = query.server ?? '';
    if (server && !/^https?:\/\/[A-Za-z0-9.-]+(:\d+)?\/?$/.test(server)) {
      return mock.error(400, 'validation_failed', { fields: { server: 'must be http(s)://host[:port]' } });
    }
    const base = server || 'http://inkboard.local:8080';
    if (params.file === 'inkboard-kindle.zip') {
      // not a real archive: the mock only proves the download path
      return new Response(new Uint8Array([0x50, 0x4b, 0x05, 0x06, ...new Array(18).fill(0)]), { status: 200, headers: { 'Content-Type': 'application/zip' } });
    }
    if (params.file === 'fetch-dashboard.sh' || params.file === 'env.sh') {
      const text = params.file === 'env.sh'
        ? `# Inkboard (mock)\nINKBOARD_URL='${base}/api/targets/${t.id}/image.png'\nREFRESH_SCHEDULE='*/30 5-22 * * *'\n`
        : `#!/bin/sh\n# Inkboard fetch script (mock), version ${SCRIPT_EXPECTED}\n`;
      return new Response(text, { status: 200, headers: { 'Content-Type': 'text/x-shellscript' } });
    }
    return mock.error(404, 'not_found');
  });
}
