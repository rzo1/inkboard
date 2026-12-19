// Unit tests of the section "Wetter" (weather). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/weather.js';
import {
  stationsById, weatherState, problemTargets, localized, intervalProblem, warningBadge, warningTone, warningCount,
  stationQuery, latestOnly, haversineKm, stateIcon, STATION_ID,
} from '../sections/weather/model.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';
import * as fmt from '../core/format.js';

async function mockApi(query = '') {
  const mock = await createUiMock({ params: new URLSearchParams(query) });
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
  return { mock, api };
}

const OVERVIEW = {
  targets: [
    { targetId: 'a', name: 'A', latitude: 49, longitude: 9, source: 'NEAREST', station: { id: 'S1', name: 'ONE', distanceKm: 1.2 } },
    { targetId: 'b', name: 'B', latitude: 49, longitude: 9, source: 'OVERRIDE', station: { id: 'S2', name: 'TWO' } },
    { targetId: 'c', name: 'C', latitude: null, longitude: null, source: 'NONE', station: null, problem: 'NO_LOCATION' },
    { targetId: 'd', name: 'D', latitude: 1, longitude: 1, source: 'NONE', station: null, problem: 'CATALOG_MISSING' },
    { targetId: 'e', name: 'E', latitude: 49, longitude: 9, source: 'NEAREST', station: { id: 'S3', name: 'THREE' } },
    { targetId: 'f', name: 'F', latitude: 49, longitude: 9, source: 'NEAREST', station: { id: 'S4', name: 'FOUR' } },
  ],
  stations: [
    { id: 'S1', forecast: { status: 'FRESH', refreshing: true } },
    { id: 'S2', forecast: { status: 'STALE', lastError: 'HTTP 503' } },
    { id: 'S3', forecast: { status: 'MISSING' } },
    { id: 'S4', forecast: { status: 'MISSING', lastError: 'timeout' } },
  ],
};

/** A small page context for DOM tests: real mock API, key-echo strings, real formatting. */
function fakeCtx(api, o = {}) {
  const view = document.createElement('div');
  view.dataset.section = 'weather';
  document.body.append(view);
  const cleanups = [];
  const controller = new AbortController();
  const ctx = {
    params: o.params ?? {}, query: {}, sub: [], signal: controller.signal, view, api, lang: 'de', timeZone: 'Europe/Berlin',
    t: (k, p) => (p ? `${k}${JSON.stringify(p)}` : k),
    tn: (k, n) => `${k}#${n}`,
    now: () => new Date('2026-12-19T06:42:00Z'),
    fmt: {
      date: (v) => fmt.formatDate(v, { lang: 'de' }),
      time: (v) => fmt.formatTime(v, { lang: 'de' }),
      dateTime: (v) => fmt.formatDateTime(v, { lang: 'de', timeZone: 'Europe/Berlin' }),
      relative: (v) => fmt.formatRelative(v, new Date('2026-12-19T06:42:00Z'), { lang: 'de' }),
      number: (v, options) => fmt.formatNumber(v, { lang: 'de', options }),
    },
    href: (...p) => `#/${p.join('/')}`,
    titles: [],
    rerenders: 0,
    page(p) {
      this.titles.push(p.title);
      const body = document.createElement('div');
      view.replaceChildren(body);
      return body;
    },
    setTitle(t) {
      this.titles.push(t);
    },
    rerender() {
      ctx.rerenders += 1;
    },
    current: () => ctx,
    onCleanup: (fn) => cleanups.push(fn),
    handleError: (e) => {
      throw e;
    },
    dispose() {
      cleanups.forEach((fn) => fn());
      controller.abort();
      view.remove();
    },
  };
  return ctx;
}

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

export const tests = {
  'the section has an overview, a warnings page and a device page (static "warnings" wins over :id)'() {
    ok(typeof routes[''] === 'function');
    ok(typeof routes.warnings === 'function');
    ok(typeof routes[':id'] === 'function');
  },

  'weatherState: forecast status, missing location and missing catalog'() {
    const byId = stationsById(OVERVIEW);
    const [a, b, c, d, e, f] = OVERVIEW.targets.map((t) => weatherState(t, byId));
    deepEqual([a.kind, a.tone, a.problem, a.refreshing], ['fresh', 'ok', false, true]);
    deepEqual([b.kind, b.tone, b.problem], ['stale', 'warn', true]);
    deepEqual([c.kind, c.tone, c.problem], ['noLocation', 'warn', true]);
    deepEqual([d.kind, d.tone, d.problem], ['catalogMissing', 'muted', true]);
    deepEqual([e.kind, e.problem], ['missing', false], 'no data right after a start is not a problem yet');
    deepEqual([f.kind, f.problem], ['missing', true], 'no data after a failed fetch is');
    equal(weatherState({ station: { id: 'X' } }, new Map()).kind, 'missing', 'a station without snapshot');
    equal(weatherState({ station: { id: 'S1' } }, new Map([['S1', { forecast: { status: 'BOGUS' } }]])).kind, 'missing');
    for (const k of ['fresh', 'stale', 'missing', 'noLocation', 'catalogMissing']) ok(stateIcon(k) !== 'info-circle', k);
  },

  'problemTargets lists the devices that need attention, in order'() {
    deepEqual(problemTargets(OVERVIEW).map((t) => t.targetId), ['b', 'c', 'd', 'f']);
    deepEqual(problemTargets({}), []);
  },

  'localized: UI language, German fallback, plain strings'() {
    equal(localized({ de: 'Quelle', en: 'Source' }, 'en'), 'Source');
    equal(localized({ de: 'Quelle' }, 'en'), 'Quelle');
    equal(localized('x', 'en'), 'x');
    equal(localized(null, 'de'), '');
  },

  'intervalProblem: whole minutes within the server range only'() {
    const s = { minIntervalMinutes: 10, maxIntervalMinutes: 60 };
    equal(intervalProblem('15', s), null);
    equal(intervalProblem(' 10 ', s), null);
    equal(intervalProblem('60', s), null);
    equal(intervalProblem('', s).key, 'common.validation.required');
    for (const bad of ['9', '61', '12.5', '1e1', '-10', 'abc', '15 min']) {
      deepEqual(intervalProblem(bad, s), { key: 'weather.warnings.intervalInvalid', params: { min: 10, max: 60 } }, bad);
    }
  },

  'warning badge and tone: level number, "!" for a preliminary information'() {
    equal(warningBadge({ kind: 'WARNING', level: 2, rank: 2 }), '2');
    equal(warningBadge({ kind: 'PRELIMINARY', level: 1, rank: 3 }), '!');
    equal(warningBadge({ kind: 'HEAT', level: 1 }), '1', 'rank missing: the level');
    equal(warningTone({ kind: 'WARNING', rank: 2 }), 'warn');
    equal(warningTone({ kind: 'WARNING', rank: 3 }), 'danger');
    equal(warningTone({ kind: 'PRELIMINARY', rank: 3 }), 'danger');
    equal(warningCount({ locations: [{ warnings: [1, 2] }, { warnings: [] }, {}] }), 2);
  },

  'stationQuery: q and/or the device location; nothing without either'() {
    equal(stationQuery('  ', { latitude: null, longitude: null }), null);
    deepEqual(stationQuery('', { latitude: 49.07, longitude: 9.15 }), { limit: '15', lat: '49.07', lon: '9.15' });
    deepEqual(stationQuery(' neckar ', { latitude: null }), { limit: '15', q: 'neckar' });
    deepEqual(stationQuery('x', { latitude: 1, longitude: 2 }, 5), { limit: '5', q: 'x', lat: '1', lon: '2' });
    equal(stationQuery('a'.repeat(150), {}).q.length, 100, 'the server limit');
    ok(STATION_ID.test('Q4711') && STATION_ID.test('10637') && !STATION_ID.test('Q47') && !STATION_ID.test('Q47-1'));
  },

  async 'latestOnly: an older, slower answer never replaces a newer one'() {
    const resolvers = [];
    const run = latestOnly((v) => new Promise((r) => resolvers.push(() => r(v))));
    const first = run('old');
    const second = run('new');
    resolvers[1]();
    resolvers[0]();
    deepEqual(await second, { stale: false, value: 'new' });
    deepEqual(await first, { stale: true });
    const failing = latestOnly(async (fail) => {
      if (fail) throw new Error('boom');
      return 1;
    });
    let thrown = null;
    try {
      await failing(true);
    } catch (e) {
      thrown = e;
    }
    ok(thrown?.message === 'boom', 'the latest call reports its error');
  },

  'haversineKm matches the server (GeoMath) to 0.1 km'() {
    equal(Math.round(haversineKm(49.07, 9.15, 49.08, 9.13) * 10) / 10, 1.8);
    equal(haversineKm(1, 2, 1, 2), 0);
  },

  async 'mock: overview with nearest, override and a stale forecast; attribution of the DWD'() {
    const { api } = await mockApi('');
    const o = await api.request('GET', '/api/admin/weather');
    equal(o.attribution.de, 'Quelle: Deutscher Wetterdienst');
    equal(o.catalog.available, true);
    const t1 = o.targets.find((t) => t.targetId === 't1');
    const t2 = o.targets.find((t) => t.targetId === 't2');
    equal(t1.source, 'NEAREST');
    equal(t1.station.id, 'Q4711');
    equal(t2.source, 'OVERRIDE');
    equal(o.stations.find((s) => s.id === 'Q4712').forecast.status, 'STALE');
    deepEqual(o.stations.find((s) => s.id === 'Q4711').targets, ['t1']);
  },

  async 'mock: search by name, by id, nearest without q; validation like the server'() {
    const { api } = await mockApi('');
    const nearest = await api.request('GET', '/api/admin/weather/stations', { query: { lat: '49.07', lon: '9.15', limit: '3' } });
    equal(nearest.stations.length, 3);
    equal(nearest.stations[0].id, 'Q4711');
    ok(nearest.stations[0].distanceKm <= nearest.stations[1].distanceKm);
    const byName = await api.request('GET', '/api/admin/weather/stations', { query: { q: 'neckartal' } });
    deepEqual(byName.stations.map((s) => s.name), ['NECKARTAL-MITTE', 'NECKARTAL-NORD', 'NECKARTAL-SUED']);
    equal(byName.stations[0].distanceKm, undefined, 'no distance without a location');
    const byId = await api.request('GET', '/api/admin/weather/stations', { query: { q: 'q4760' } });
    equal(byId.stations[0].id, 'Q4760');
    const empty = await api.request('GET', '/api/admin/weather/stations', {});
    deepEqual(empty.stations, []);
    let err = null;
    try {
      await api.request('GET', '/api/admin/weather/stations', { query: { lat: '1' } });
    } catch (e) {
      err = e;
    }
    equal(err?.status, 400);
  },

  async 'mock: pick a station by hand and go back to the nearest'() {
    const { api } = await mockApi('');
    const picked = await api.request('PUT', '/api/admin/weather/targets/t1/station', { body: { stationId: 'Q4720' } });
    equal(picked.source, 'OVERRIDE');
    equal(picked.station.id, 'Q4720');
    ok(picked.station.distanceKm > 0);
    let err = null;
    try {
      await api.request('PUT', '/api/admin/weather/targets/t1/station', { body: { stationId: 'ZZZZZ' } });
    } catch (e) {
      err = e;
    }
    equal(err?.status, 400);
    const back = await api.request('DELETE', '/api/admin/weather/targets/t1/station');
    equal(back.source, 'NEAREST');
    equal(back.station.id, 'Q4711');
  },

  async 'mock: a location set by the devices section is used (and a cleared one leaves the device without station)'() {
    const { mock, api } = await mockApi('');
    const t1 = mock.targets.find((t) => t.id === 't1');
    t1.latitude = 50.05;
    t1.longitude = 8.6;
    let o = await api.request('GET', '/api/admin/weather');
    equal(o.targets.find((t) => t.targetId === 't1').station.id, 'Q4810');
    t1.latitude = null;
    t1.longitude = null;
    o = await api.request('GET', '/api/admin/weather');
    equal(o.targets.find((t) => t.targetId === 't1').problem, 'NO_LOCATION');
  },

  async 'mock: fresh installation: no catalog, no station, the pick is refused with catalog_missing'() {
    const { api } = await mockApi('fresh=1');
    const o = await api.request('GET', '/api/admin/weather');
    equal(o.catalog.available, false);
    ok(o.targets.every((t) => !t.station));
    let err = null;
    try {
      await api.request('PUT', '/api/admin/weather/targets/t1/station', { body: { stationId: 'Q4711' } });
    } catch (e) {
      err = e;
    }
    equal(err?.status, 409);
    const w = await api.request('GET', '/api/admin/weather/warnings');
    deepEqual(w.locations, []);
  },

  async 'mock: warnings per location, interval 10-60, refresh'() {
    const { api } = await mockApi('');
    const w = await api.request('GET', '/api/admin/weather/warnings');
    equal(w.locations.length, 1, 'both devices share one location');
    equal(w.locations[0].targets.length, 2);
    equal(w.locations[0].warnings.length, 2);
    equal(w.settings.intervalMinutes, 10);
    const saved = await api.request('PUT', '/api/admin/weather/warnings/settings', { body: { intervalMinutes: 20 } });
    equal(saved.intervalMinutes, 20);
    equal(saved.staleAfterMinutes, 60);
    let err = null;
    try {
      await api.request('PUT', '/api/admin/weather/warnings/settings', { body: { intervalMinutes: 5 } });
    } catch (e) {
      err = e;
    }
    equal(err?.status, 400);
    await api.request('POST', '/api/admin/weather/warnings/refresh', { body: {} });
    await api.request('POST', '/api/admin/weather/refresh', { body: {} });
  },

  async 'DOM: the overview lists every device with its station and state, the warnings summary and the DWD source'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { api } = await mockApi('');
    const ctx = fakeCtx(api);
    try {
      await routes[''](ctx);
      const rows = [...ctx.view.querySelectorAll('.weather-stations [data-target-id]')];
      deepEqual(rows.map((r) => r.getAttribute('href')), ['#/weather/t1', '#/weather/t2']);
      ok(rows[0].textContent.includes('NECKARTAL-MITTE'));
      ok(rows[1].querySelector('.weather-state').textContent.includes('weather.state.stale'));
      ok(ctx.view.querySelector('.weather-attention [data-problem="stale"]'), 'the stale device is in the amber card');
      equal(ctx.view.querySelector('.weather-attribution').textContent, 'Quelle: Deutscher Wetterdienst');
      ok(ctx.view.querySelector('#weather-warnings-link').getAttribute('href') === '#/weather/warnings');
      ok(!ctx.view.innerHTML.includes('<script'), 'sanity');
    } finally {
      ctx.dispose();
    }
  },

  async 'DOM: a device page links to the device for its location and can go back to the nearest station'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { api, mock } = await mockApi('');
    const ctx = fakeCtx(api, { params: { id: 't2' } });
    try {
      await routes[':id'](ctx);
      equal(ctx.titles.at(-1), 'Flur (quer)');
      equal(ctx.view.querySelector('#weather-edit-location').getAttribute('href'), '#/devices/t2');
      ok(ctx.view.querySelector('.weather-forecast [data-error]').textContent.includes('HTTP 503'));
      ctx.view.querySelector('#weather-use-nearest').click();
      await tick(20);
      equal(ctx.rerenders, 1, 'the page is rendered again');
      equal(mock.state.weather.overrides.t2, undefined, 'the override is gone');
    } finally {
      ctx.dispose();
      document.querySelectorAll('.ui-toast').forEach((n) => n.remove());
    }
  },

  async 'DOM: the station picker searches, ignores typing as "dirty" input and saves the picked station'() {
    if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
    const { api, mock } = await mockApi('');
    const ctx = fakeCtx(api, { params: { id: 't1' } });
    try {
      await routes[':id'](ctx);
      ctx.view.querySelector('#weather-choose').click();
      await tick(30);
      const dialog = document.querySelector('dialog.weather-picker[open]');
      ok(dialog, 'the picker is open');
      ok(dialog.querySelectorAll('.weather-pick').length > 1, 'nearest stations without input');
      ok(dialog.querySelector('.weather-pick[aria-current="true"]'), 'the current station is marked');
      const input = dialog.querySelector('input[type="search"]');
      input.value = 'kocher';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      ok(!('dirty' in dialog.dataset), 'a search term is no leave guard');
      await tick(350);
      const hits = [...dialog.querySelectorAll('.weather-pick')];
      equal(hits.length, 1);
      hits[0].click();
      await tick(30);
      ok(!dialog.isConnected, 'closed after the pick');
      equal(mock.state.weather.overrides.t1, 'Q4740');
      equal(ctx.rerenders, 1);
    } finally {
      ctx.dispose();
      document.querySelectorAll('dialog.ui-sheet').forEach((d) => d.close());
      document.querySelectorAll('.ui-toast').forEach((n) => n.remove());
    }
  },

  async 'DOM: the warnings page shows each area with its warnings, devices and the polling interval'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { api } = await mockApi('');
    const ctx = fakeCtx(api);
    try {
      await routes.warnings(ctx);
      const area = ctx.view.querySelector('.weather-area');
      ok(area.textContent.includes('Landkreis Neckartal'));
      equal(area.querySelectorAll('[data-warning]').length, 2);
      ok(area.textContent.includes('Küche, Flur (quer)'));
      ok(ctx.view.querySelector('#weather-interval').textContent.includes('weather.warnings.everyMinutes{"minutes":10}'));
    } finally {
      ctx.dispose();
    }
  },
};
