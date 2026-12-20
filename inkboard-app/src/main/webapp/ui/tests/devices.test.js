// Unit tests of the section "Geräte" (devices). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/devices.js';
import {
  applyWindow, batterySamples, batteryTrend, editorHref, findWindow, flagKind, formValues, hasProblem, kindleDashPath, locationProblem,
  parseCoordinate, refreshLabelParts, refreshOptions, scriptLabel, suggestedServerUrl, unfitPages, updateBody,
  uptimeParts, validServerUrl, wallTime, warningsOf, wifiBars, localeOptions,
} from '../sections/devices/model.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';

const TARGET = {
  id: 't9', name: 'Küche', width: 1072, height: 1448, rotation: 90, grayLevels: 16, locale: 'en-GB', timezone: 'Europe/Berlin',
  latitude: 50.52, longitude: 10.04, refreshSeconds: 900, footerEnabled: false, footerCorner: 'top-left', footerBattery: true,
  quietHours: { start: '22:30', end: '06:00' },
};

async function mockApi(query = '') {
  const mock = await createUiMock({ params: new URLSearchParams(query) });
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
  return { mock, api };
}

export const tests = {
  'the section has a list page and a detail page'() {
    ok(typeof routes[''] === 'function');
    ok(typeof routes[':id'] === 'function');
  },

  'form values and the PUT body round-trip every field of the form'() {
    const v = formValues(TARGET);
    equal(v.rotation, '90');
    equal(v.latitude, '50.52');
    equal(v.quietEnabled, true);
    equal(v.footerEnabled, false);
    const body = updateBody({ ...v, name: '  Küche  ' });
    deepEqual(body, {
      name: 'Küche', rotation: 90, locale: 'en-GB', timezone: 'Europe/Berlin', footerEnabled: false, footerCorner: 'top-left',
      footerBattery: true, latitude: 50.52, longitude: 10.04, refreshSeconds: 900, quietHours: { start: '22:30', end: '06:00' },
      width: 1072, height: 1448, grayLevels: 16,
    });
    equal(updateBody({ ...v, quietEnabled: false }).quietHours, null);
    // not a whole number: sent as text so the server names the field (null would mean "unchanged")
    equal(updateBody({ ...v, width: '10.5' }).width, '10.5');
    // an empty location clears it
    const cleared = updateBody({ ...v, latitude: '', longitude: ' ' });
    equal(cleared.latitude, null);
    equal(cleared.longitude, null);
  },

  'the location fields show the decimal comma in German and round-trip (verification r1)'() {
    const de = formValues(TARGET, 'de');
    equal(de.latitude, '50,52');
    equal(formValues({ latitude: 50.5, longitude: -7 }, 'de').latitude, '50,5');
    equal(formValues({ latitude: 50.5, longitude: -7 }, 'de').longitude, '-7');
    equal(formValues({ latitude: 50.5 }, 'en').latitude, '50.5');
    equal(formValues({ latitude: 0 }, 'de').latitude, '0');
    equal(formValues({ latitude: null }, 'de').latitude, '');
    // the German text is read back as the same number
    equal(updateBody({ ...de }).latitude, 50.52);
    equal(updateBody({ ...de }).longitude, 10.04);
  },

  'defaults of a target without the optional fields'() {
    const v = formValues({ name: 'Flur' });
    equal(v.width, '1072');
    equal(v.height, '1448');
    equal(v.grayLevels, '16');
    equal(v.refreshSeconds, '1800');
    equal(v.footerEnabled, true);
    equal(v.quietEnabled, false);
    equal(v.quietStart, '23:00');
    equal(v.latitude, '');
  },

  'coordinates accept a decimal comma and reject text, ranges and a single value'() {
    equal(parseCoordinate('50,52', 90), 50.52);
    equal(parseCoordinate('-9.5', 180), -9.5);
    equal(parseCoordinate('', 90), null);
    ok(Number.isNaN(parseCoordinate('91', 90)));
    ok(Number.isNaN(parseCoordinate('abc', 90)));
    ok(Number.isNaN(parseCoordinate('1e3', 180)));
    equal(locationProblem('49', '9'), null);
    equal(locationProblem('', ''), null);
    equal(locationProblem('49', ''), 'both');
    equal(locationProblem('x', '9'), 'latitude');
    equal(locationProblem('49', '181'), 'longitude');
  },

  'refresh options keep a stored other value and label it'() {
    ok(refreshOptions(1800).includes(1800));
    deepEqual(refreshOptions(1500).filter((s) => s >= 1200 && s <= 1800), [1200, 1500, 1800]);
    deepEqual(refreshLabelParts(3600), { unit: 'hours', amount: 1 });
    deepEqual(refreshLabelParts(900), { unit: 'minutes', amount: 15 });
    deepEqual(refreshLabelParts(90), { unit: 'seconds', amount: 90 });
    deepEqual(localeOptions('de-AT'), ['de-DE', 'en-GB', 'en-US', 'de-AT']);
  },

  'status helpers: flags, problems, Wi-Fi bars, uptime, script'() {
    equal(flagKind('BATTERY_LOW'), 'batteryLow');
    equal(flagKind('RESOLUTION_MISMATCH'), 'resolutionMismatch');
    const t = { status: { state: 'ONLINE', flags: ['SCRIPT_OUTDATED'] } };
    deepEqual(warningsOf(t), ['scriptOutdated']);
    ok(hasProblem(t));
    ok(!hasProblem({ status: { state: 'ONLINE', flags: [] } }));
    ok(!hasProblem({ status: { state: 'NEVER_SEEN', flags: [] } }), 'never seen alone is no problem');
    ok(hasProblem({ status: { state: 'OFFLINE', flags: [] } }));
    equal(wifiBars(null), null);
    equal(wifiBars(0), 0);
    equal(wifiBars(60), 3);
    equal(wifiBars(100), 4);
    deepEqual(uptimeParts(93784), [[1, 'd'], [2, 'h']]);
    deepEqual(uptimeParts(59), [[0, 'min']]);
    deepEqual(uptimeParts(null), []);
    deepEqual(scriptLabel(1, 2), { version: 1, expected: 2 });
    deepEqual(scriptLabel(2, 2), { version: 2, expected: null });
    equal(scriptLabel(null, 2), null);
  },

  'the battery trend keeps the last 7 days and shades charging'() {
    const now = new Date('2026-12-19T12:00:00Z');
    const history = [
      { time: '2026-12-01T12:00:00Z', level: 99 }, // older than 7 days: dropped
      { time: '2026-12-13T12:00:00Z', level: 80, charging: true },
      { time: '2026-12-16T12:00:00Z', level: 60 },
      { time: '2026-12-19T12:00:00Z', level: 40 },
    ];
    const t = batteryTrend(history, now, 280, 56);
    equal(t.min, 40);
    equal(t.max, 80);
    equal(t.first, 80);
    equal(t.last, 40);
    equal(t.charging.length, 1);
    ok(t.area.startsWith('M') && t.area.endsWith('Z'));
    equal(t.points.split(' ').length, 3);
    equal(batteryTrend(history.slice(0, 2), now), null, 'one sample in the window is no trend');
  },

  'window helpers: apply, remove, find, keep the entry fields'() {
    const entry = { pageId: 'p', enabled: true, validFrom: null, validUntil: null, exclusive: false,
      windows: [{ start: '06:00', end: '09:00', days: ['MON'], refreshMinutes: null }] };
    const added = applyWindow(entry, -1, { start: '16:00', end: '24:00', days: ['SAT', 'SUN'], refreshMinutes: 5 }, { validFrom: '2026-12-20', exclusive: true });
    equal(added.windows.length, 2);
    equal(added.windows[1].end, '24:00');
    equal(added.validFrom, '2026-12-20');
    equal(added.validUntil, null);
    equal(added.exclusive, true);
    equal(entry.windows.length, 1, 'the input stays unchanged');
    equal(findWindow(added, { start: '16:00', end: '24:00', days: ['SAT', 'SUN'], refreshMinutes: 5 }), 1);
    equal(findWindow(added, { start: '16:00', end: '23:00', days: ['SAT', 'SUN'] }), -1);
    const replaced = applyWindow(added, 0, { start: '07:00', end: '08:00', days: ['TUE'], refreshMinutes: null });
    equal(replaced.windows[0].start, '07:00');
    const removed = applyWindow(added, 0, null, { remove: true });
    deepEqual(removed.windows.map((w) => w.start), ['16:00']);
  },

  'the wall time for the playlist check is the target zone, also across DST'() {
    equal(wallTime(new Date('2026-12-19T06:42:00Z'), 'Europe/Berlin'), '2026-12-19T07:42');
    equal(wallTime(new Date('2026-07-01T22:30:00Z'), 'Europe/Berlin'), '2026-07-02T00:30');
    equal(wallTime(new Date('2026-07-01T22:30:00Z'), 'Not/AZone'), '2026-07-01T22:30');
  },

  'kindle-dash paths, server URL rules and the editor link'() {
    equal(kindleDashPath('t 1', 'env.sh', ''), '/api/admin/targets/t%201/kindle-dash/env.sh');
    equal(kindleDashPath('t1', 'inkboard-kindle.zip', 'http://truenas:8080'), '/api/admin/targets/t1/kindle-dash/inkboard-kindle.zip?server=http%3A%2F%2Ftruenas%3A8080');
    let threw = false;
    try {
      kindleDashPath('t1', '../etc/passwd');
    } catch {
      threw = true;
    }
    ok(threw);
    equal(suggestedServerUrl('http://192.168.1.10:8080'), 'http://192.168.1.10:8080');
    equal(suggestedServerUrl('https://inkboard.example.org'), '');
    ok(validServerUrl(''));
    ok(validServerUrl('http://truenas:8080'));
    ok(validServerUrl('http://truenas:8080/'));
    ok(!validServerUrl('http://truenas:8080/inkboard'));
    ok(!validServerUrl('ftp://truenas'));
    ok(!validServerUrl('http://user:pw@truenas'));
    ok(!validServerUrl('truenas:8080?x'));
    equal(editorHref('t1', 'pg2', true), '../editor/index.html?target=t1&page=pg2&mock=1');
    equal(editorHref('t1', null), '../editor/index.html?target=t1');
  },

  'a 409 with pages names the pages that do not fit'() {
    deepEqual(unfitPages({ status: 409, current: { pages: [{ id: 'a', name: 'Morgen' }] } }), ['Morgen']);
    equal(unfitPages({ status: 409, current: { version: 3 } }), null);
    equal(unfitPages({ status: 400 }), null);
  },

  async 'mock: targets carry status, telemetry, token and refresh plan like the server'() {
    const { api } = await mockApi();
    const list = await api.request('GET', '/api/admin/targets');
    ok(list.length >= 3);
    const kitchen = list.find((t) => t.id === 't1');
    equal(kitchen.status.state, 'ONLINE');
    equal(kitchen.telemetry.modelName, 'Kindle Paperwhite 3');
    equal(kitchen.scriptExpected, 2);
    ok(kitchen.imagePath.includes('token='));
    equal(kitchen.pageCount, 2);
    equal(typeof kitchen.footerEnabled, 'boolean');
    const hall = list.find((t) => t.id === 't2');
    ok(hasProblem(hall));
    const never = list.find((t) => t.name === 'Kinderzimmer');
    equal(never.status.state, 'NEVER_SEEN');
    const history = await api.request('GET', '/api/admin/targets/t1/battery-history');
    ok(history.length > 10);
  },

  async 'mock: create, change (validated), new token, delete'() {
    const { api, mock } = await mockApi();
    const created = await api.request('POST', '/api/admin/targets', { body: { name: 'Bad', withDefaultPage: true } });
    equal(created.status.state, 'NEVER_SEEN');
    equal((await api.listPages(created.id)).length, 1);
    equal((await api.getPlaylist(created.id)).entries.length, 1);
    let err = null;
    try {
      await api.request('PUT', `/api/admin/targets/${created.id}`, { body: { name: ' ', latitude: 1, longitude: null } });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'validation');
    ok('name' in err.fields && 'latitude' in err.fields);
    const changed = await api.request('PUT', `/api/admin/targets/${created.id}`, { body: { name: 'Bad oben', rotation: 90, footerEnabled: false, quietHours: null } });
    equal(changed.name, 'Bad oben');
    equal(changed.footerEnabled, false);
    equal(changed.quietHours, null);
    // the editor backend sees the same target (grid from the nested footer)
    const viaEditor = await api.getTarget(created.id);
    equal(viaEditor.rotation, 90);
    equal(viaEditor.footer.enabled, false);
    const token = await api.request('POST', `/api/admin/targets/${created.id}/token`);
    ok(token.imagePath !== created.imagePath);
    await api.request('DELETE', `/api/admin/targets/${created.id}`);
    ok(!mock.state.devices.targets.some((t) => t.id === created.id));
  },

  async 'mock: the playlist API of the editor saves windows with 24:00 and answers 409 on a stale version'() {
    const { api } = await mockApi();
    const pl = await api.getPlaylist('t1');
    const next = { ...pl, entries: pl.entries.map((e, i) => (i === 0 ? applyWindow(e, -1, { start: '20:00', end: '24:00', days: ['FRI'], refreshMinutes: 2 }) : e)) };
    const saved = await api.savePlaylist('t1', next);
    equal(saved.version, pl.version + 1);
    equal(saved.entries[0].windows.at(-1).end, '24:00');
    equal(saved.entries[0].windows.at(-1).refreshMinutes, 2);
    let err = null;
    try {
      await api.savePlaylist('t1', next);
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'conflict');
    equal(err.current.version, saved.version);
  },

  async 'mock: kindle-dash downloads validate the server URL'() {
    const { mock } = await mockApi();
    const ok1 = await mock.fetch('/api/admin/targets/t1/kindle-dash/env.sh?server=http%3A%2F%2Ftruenas%3A8080');
    equal(ok1.status, 200);
    ok((await ok1.text()).includes('http://truenas:8080'));
    const bad = await mock.fetch('/api/admin/targets/t1/kindle-dash/env.sh?server=http%3A%2F%2Ftruenas%2Fx');
    equal(bad.status, 400);
  },

  async 'mock: ?fresh=1 is an installation without devices'() {
    const { api } = await mockApi('fresh=1');
    deepEqual(await api.request('GET', '/api/admin/targets'), []);
  },

  async 'DOM: the battery sparkline is an SVG with a text summary'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { sparkline } = await import('../sections/devices/state.js');
    const ctx = { now: () => new Date('2026-12-19T12:00:00Z'), t: (k, p) => `${k}:${JSON.stringify(p ?? {})}` };
    const el = sparkline(ctx, [{ time: '2026-12-15T12:00:00Z', level: 90 }, { time: '2026-12-19T11:00:00Z', level: 30, charging: false }]);
    ok(el.querySelector('svg polyline'));
    ok(el.querySelector('figcaption').textContent.includes('"min":30'));
    const none = sparkline(ctx, []);
    equal(none.tagName, 'P');
    ok(none.textContent.startsWith('devices.state.trendNone'));
    // verification round 2: after the first fetch there is one sample; it is named, not "no history yet"
    const one = sparkline(ctx, [{ time: '2026-12-19T11:00:00Z', level: 9 }]);
    equal(one.tagName, 'P');
    ok(one.textContent.startsWith('devices.state.trendOne') && one.textContent.includes('"level":9'), one.textContent);
  },

  'batterySamples: valid samples of the last 7 days, oldest first (verification round 2)'() {
    const now = new Date('2026-12-19T12:00:00Z');
    const s = batterySamples([{ time: '2026-12-19T11:00:00Z', level: 9 }, { time: 'x', level: 5 }, { time: '2026-12-01T00:00:00Z', level: 50 },
      { time: '2026-12-18T11:00:00Z', level: 'n/a' }], now);
    equal(s.length, 1);
    equal(s[0].level, 9);
  },
};
