// Mock endpoints of the section "Wetter" (weather) for ?mock=1: the weather module's admin API
// (inkboard-module-weather: WeatherResource, WarningsResource) with a small synthetic station catalog, forecast
// states and DWD warnings. Synthetic data only; the clock is mock.now().
//
// Owned routes:
//   GET    /api/admin/weather
//   GET    /api/admin/weather/stations?q=&lat=&lon=&limit=
//   PUT    /api/admin/weather/targets/:id/station   {stationId}
//   DELETE /api/admin/weather/targets/:id/station
//   POST   /api/admin/weather/refresh
//   GET    /api/admin/weather/warnings
//   PUT    /api/admin/weather/warnings/settings      {intervalMinutes}
//   POST   /api/admin/weather/warnings/refresh
//
// The device location belongs to the devices section (PUT /api/admin/targets/:id): this mock reads
// `latitude`/`longitude` of mock.targets on every request, so a location changed there shows up here. Targets that
// carry no location fields at all (the editor mock's plain targets) get the synthetic defaults below.

import { haversineKm, STATION_ID } from '../sections/weather/model.js';

const ATTRIBUTION = { de: 'Quelle: Deutscher Wetterdienst', en: 'Source: Deutscher Wetterdienst' };

/** Synthetic catalog in the DWD style (upper-case names, 4-5 character ids). Made-up names and coordinates. */
const CATALOG = [
  { id: 'Q4711', name: 'TALAUE-MITTE', latitude: 50.51, longitude: 9.98, elevation: 172 },
  { id: 'Q4712', name: 'TALAUE-NORD', latitude: 50.58, longitude: 10.07, elevation: 158 },
  { id: 'Q4720', name: 'WEINBERG-HOEHE', latitude: 50.45, longitude: 9.90, elevation: 310 },
  { id: 'Q4733', name: 'HUEGELLAND', latitude: 50.48, longitude: 9.83, elevation: 205 },
  { id: 'Q4740', name: 'SEITENTAL', latitude: 50.63, longitude: 10.25, elevation: 190 },
  { id: 'Q4751', name: 'WALDRUECKEN', latitude: 50.43, longitude: 9.75, elevation: 420 },
  { id: 'Q4760', name: 'OSTHOEHEN', latitude: 50.51, longitude: 10.23, elevation: 480 },
  { id: 'Q4772', name: 'KORNFELD-OST', latitude: 50.61, longitude: 9.80, elevation: 230 },
  { id: 'Q4780', name: 'FLUSSBOGEN', latitude: 50.38, longitude: 9.85, elevation: 240 },
  { id: 'Q4791', name: 'HOCHEBENE-FLUGPLATZ', latitude: 50.12, longitude: 10.07, elevation: 371 },
  { id: 'Q4802', name: 'TIEFLAND-NORD', latitude: 49.51, longitude: 8.55, elevation: 96 },
  { id: 'Q4810', name: 'FLUSSUFER', latitude: 50.05, longitude: 8.60, elevation: 100 },
  { id: 'Q4825', name: 'KUESTE-WEST', latitude: 53.63, longitude: 9.99, elevation: 11 },
  { id: 'Q4830', name: 'ALPENRAND', latitude: 47.80, longitude: 11.00, elevation: 720 },
  { id: 'Q4841', name: 'SPREEBOGEN', latitude: 52.47, longitude: 13.40, elevation: 48 },
  { id: 'Q4850', name: 'TALAUE-SUED', latitude: 50.43, longitude: 10.03, elevation: 195 },
];

/** Location of the editor mock's targets when the devices mock did not give them one. */
const DEFAULT_LOCATION = { t1: { latitude: 50.5, longitude: 10.0 }, t2: { latitude: 50.5, longitude: 10.0 } };

const fold = (s) => String(s).toUpperCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[^A-Z0-9 ]/g, ' ').replace(/\s+/g, ' ').trim();
const round1 = (n) => Math.round(n * 10) / 10;

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const fresh = mock.fresh;
  const now = () => mock.now().getTime();
  const iso = (msAgo) => new Date(now() - msAgo).toISOString();
  const min = 60_000;
  const hour = 60 * min;

  const state = (mock.state.weather = {
    catalog: fresh
      ? { available: false, stations: 0, fetchedAt: null, lastAttempt: iso(2 * min), lastError: null }
      : { available: true, stations: CATALOG.length, fetchedAt: iso(26 * hour), lastAttempt: iso(26 * hour), lastError: null },
    refreshIntervalMinutes: 60,
    staleAfterMinutes: 360,
    /** target id -> station id chosen by hand */
    overrides: fresh ? {} : { t2: 'Q4712' },
    /** station id -> forecast snapshot; stations without an entry get a fresh one */
    forecasts: fresh ? {} : {
      Q4712: { status: 'STALE', refreshing: false, fetchedAt: iso(9 * hour), issueTime: iso(11 * hour), validUntil: iso(-230 * hour),
        lastAttempt: iso(14 * min), lastError: 'HTTP 503 von opendata.dwd.de' },
    },
    warnings: {
      settings: { intervalMinutes: 10, minIntervalMinutes: 10, maxIntervalMinutes: 60 },
      /** target ids that show the widget "Wetterwarnungen" on an active page */
      widgetTargets: fresh ? [] : ['t1', 't2'],
      areaName: 'Landkreis Talaue',
      fetchedAt: fresh ? null : iso(6 * min),
      lastAttempt: fresh ? null : iso(6 * min),
      lastError: null,
      list: fresh ? [] : [
        { id: 'w1', event: { de: 'Glätte', en: 'Black ice' }, level: 1, rank: 1, kind: 'WARNING', group: 'ICE',
          levelText: { de: 'Wetterwarnung', en: 'Weather warning' },
          period: { de: 'bis Sa 10:00', en: 'until Sat 10:00' }, headline: 'Amtliche WARNUNG vor GLÄTTE', active: true },
        { id: 'w2', event: { de: 'Sturmböen', en: 'Storm gusts' }, level: 2, rank: 2, kind: 'WARNING', group: 'WIND',
          levelText: { de: 'Markante Wetterwarnung', en: 'Severe weather warning' },
          period: { de: 'Sa 18:00 – So 06:00', en: 'Sat 18:00 – Sun 06:00' }, headline: 'Amtliche WARNUNG vor STURMBÖEN', active: false },
      ],
    },
  });

  const catalogNow = () => (state.catalog.available ? CATALOG : []);
  const byId = (id) => catalogNow().find((s) => s.id === id) ?? null;
  const locationOf = (t) => {
    if ('latitude' in t || 'longitude' in t) {
      const lat = Number.isFinite(t.latitude) ? t.latitude : null;
      const lon = Number.isFinite(t.longitude) ? t.longitude : null;
      return lat === null || lon === null ? { latitude: null, longitude: null } : { latitude: lat, longitude: lon };
    }
    if (fresh) return { latitude: null, longitude: null };
    return DEFAULT_LOCATION[t.id] ?? { latitude: null, longitude: null };
  };
  const nearest = (lat, lon, limit) => catalogNow()
    .map((s) => ({ s, d: haversineKm(lat, lon, s.latitude, s.longitude) }))
    .sort((a, b) => a.d - b.d)
    .slice(0, limit);
  const stationJson = (s, distanceKm) => ({ id: s.id, name: s.name, latitude: s.latitude, longitude: s.longitude, elevation: s.elevation,
    ...(distanceKm === null || distanceKm === undefined ? {} : { distanceKm: round1(distanceKm) }) });

  function resolve(t) {
    const { latitude, longitude } = locationOf(t);
    const located = latitude !== null;
    const manual = state.overrides[t.id] ? byId(state.overrides[t.id]) : null;
    if (manual) return { station: manual, source: 'OVERRIDE', distanceKm: located ? haversineKm(latitude, longitude, manual.latitude, manual.longitude) : null, problem: null };
    if (!located) return { station: null, source: 'NONE', distanceKm: null, problem: 'NO_LOCATION' };
    const hit = nearest(latitude, longitude, 1)[0];
    return hit ? { station: hit.s, source: 'NEAREST', distanceKm: hit.d, problem: null } : { station: null, source: 'NONE', distanceKm: null, problem: 'CATALOG_MISSING' };
  }

  function targetJson(t) {
    const a = resolve(t);
    const { latitude, longitude } = locationOf(t);
    return { targetId: t.id, name: t.name, latitude, longitude, source: a.source,
      station: a.station ? stationJson(a.station, a.distanceKm) : null, ...(a.problem ? { problem: a.problem } : {}) };
  }

  function snapshot(stationId) {
    return state.forecasts[stationId] ?? { status: 'FRESH', refreshing: false, fetchedAt: iso(38 * min), issueTime: iso(3 * hour),
      validUntil: iso(-237 * hour), lastAttempt: iso(38 * min), lastError: null };
  }

  const findTarget = (id) => mock.targets.find((t) => t.id === id);

  mock.route('GET', '/api/admin/weather', () => {
    const targets = mock.targets.map(targetJson);
    const used = new Map();
    for (const t of targets) {
      if (!t.station) continue;
      const entry = used.get(t.station.id) ?? { ...stationJson(byId(t.station.id)), sourceId: `weather:${t.station.id}`, targets: [], forecast: snapshot(t.station.id) };
      entry.targets.push(t.targetId);
      used.set(t.station.id, entry);
    }
    return {
      catalog: { ...state.catalog },
      refreshIntervalMinutes: state.refreshIntervalMinutes,
      staleAfterMinutes: state.staleAfterMinutes,
      attribution: ATTRIBUTION,
      targets,
      stations: [...used.values()],
    };
  });

  mock.route('GET', '/api/admin/weather/stations', ({ query }) => {
    const limit = query.limit ? Number(query.limit) : 20;
    if (!Number.isInteger(limit) || limit < 1 || limit > 50) return mock.error(400, 'validation_failed');
    const has = (v) => v !== undefined && v !== '';
    if (has(query.lat) !== has(query.lon)) return mock.error(400, 'validation_failed');
    const lat = has(query.lat) ? Number(query.lat) : null;
    const lon = has(query.lon) ? Number(query.lon) : null;
    const q = String(query.q ?? '').trim();
    if (q.length > 100) return mock.error(400, 'validation_failed');
    let hits;
    if (!q) {
      hits = lat === null ? [] : nearest(lat, lon, limit).map((x) => stationJson(x.s, x.d));
    } else {
      const fq = fold(q);
      const raw = q.toUpperCase();
      hits = catalogNow()
        .map((s) => ({ s, rank: s.id === raw ? 0 : raw.length >= 2 && s.id.startsWith(raw) ? 1 : fold(s.name).startsWith(fq) ? 2 : fold(s.name).includes(fq) ? 3 : 9 }))
        .filter((x) => x.rank < 9)
        .sort((a, b) => a.rank - b.rank || a.s.name.localeCompare(b.s.name))
        .slice(0, limit)
        .map((x) => stationJson(x.s, lat === null ? null : haversineKm(lat, lon, x.s.latitude, x.s.longitude)));
    }
    return { catalogAvailable: state.catalog.available, stations: hits };
  });

  mock.route('PUT', '/api/admin/weather/targets/:id/station', ({ params, body }) => {
    const t = findTarget(params.id);
    if (!t) return mock.error(404, 'not_found');
    const id = body?.stationId;
    if (typeof id !== 'string' || !STATION_ID.test(id)) return mock.error(400, 'validation_failed');
    if (!state.catalog.available) return mock.error(409, 'catalog_missing');
    if (!byId(id)) return mock.error(400, 'unknown_station');
    state.overrides[t.id] = id;
    return targetJson(t);
  });

  mock.route('DELETE', '/api/admin/weather/targets/:id/station', ({ params }) => {
    const t = findTarget(params.id);
    if (!t) return mock.error(404, 'not_found');
    delete state.overrides[t.id];
    return targetJson(t);
  });

  mock.route('POST', '/api/admin/weather/refresh', () => {
    // the server refreshes in the background; the mock "succeeds" at once
    for (const id of Object.keys(state.forecasts)) {
      state.forecasts[id] = { ...state.forecasts[id], status: 'FRESH', fetchedAt: iso(0), lastAttempt: iso(0), lastError: null, refreshing: false };
    }
    if (!state.catalog.available && !fresh) state.catalog = { ...state.catalog, available: true, stations: CATALOG.length, fetchedAt: iso(0) };
    return mock.json(202, { scheduled: true });
  });

  // ---- warnings

  const settingsJson = () => {
    const s = state.warnings.settings;
    return { ...s, staleAfterMinutes: Math.max(30, s.intervalMinutes * 3) };
  };

  mock.route('GET', '/api/admin/weather/warnings', () => {
    const w = state.warnings;
    const shown = mock.targets.filter((t) => w.widgetTargets.includes(t.id));
    const groups = new Map();
    const without = [];
    for (const t of shown) {
      const { latitude, longitude } = locationOf(t);
      if (latitude === null) {
        without.push({ targetId: t.id, name: t.name });
        continue;
      }
      const key = `${latitude.toFixed(2)},${longitude.toFixed(2)}`;
      const g = groups.get(key) ?? { id: key, latitude: Number(latitude.toFixed(2)), longitude: Number(longitude.toFixed(2)), sourceId: `warnings:${key}`, targets: [] };
      g.targets.push({ targetId: t.id, name: t.name });
      groups.set(key, g);
    }
    const locations = [...groups.values()].map((g) => ({
      ...g,
      areaName: w.fetchedAt ? w.areaName : '',
      fetchedAt: w.fetchedAt,
      lastAttempt: w.lastAttempt,
      lastError: w.lastError,
      warnings: w.fetchedAt ? w.list.map((x) => ({ ...x })) : [],
    }));
    return { settings: settingsJson(), attribution: ATTRIBUTION, locations, targetsWithoutLocation: without };
  });

  mock.route('PUT', '/api/admin/weather/warnings/settings', ({ body }) => {
    const v = body?.intervalMinutes;
    const s = state.warnings.settings;
    if (typeof v !== 'number' || !Number.isInteger(v) || v < s.minIntervalMinutes || v > s.maxIntervalMinutes) return mock.error(400, 'validation_failed');
    s.intervalMinutes = v;
    return settingsJson();
  });

  mock.route('POST', '/api/admin/weather/warnings/refresh', () => {
    const w = state.warnings;
    if (w.widgetTargets.length) {
      w.fetchedAt = iso(0);
      w.lastAttempt = iso(0);
      w.lastError = null;
    }
    return mock.json(202, { scheduled: true });
  });
}
