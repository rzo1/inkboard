// Unit tests of the section "Einstellungen" (settings). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes, statusLine } from '../sections/settings.js';
import {
  sourceGroup, sourceState, sourceError, nextFetch, groupSources, localized, statusSummary, deviceProblem, warningKinds,
  backupFileName, isTimeZone, wholeNumber, LICENSE_DOCUMENTS,
} from '../sections/settings/model.js';
import { restoreCommand, backupError } from '../sections/settings/backup.js';
import { renderStatus, sourceRow, deviceRow } from '../sections/settings/sources.js';
import { fetchRaw } from '../components/download.js';
import { demoSources, statusTarget } from '../mock/settings.js';
import { createUiMock, DEMO_NOW } from '../core/mock.js';
import { createApi } from '../../lib/api.js';

const NOW = new Date(DEMO_NOW);

async function mockApi(query = '') {
  const mock = await createUiMock({ params: new URLSearchParams(query) });
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
  return { mock, api };
}

/** A page context for the render functions: echoes keys (with params), formats like the app (de). */
function fakeCtx(o = {}) {
  const t = (key, p) => (p ? `${key}${JSON.stringify(p)}` : key);
  return {
    lang: 'de',
    t,
    tn: (key, n) => `${key}:${n}`,
    now: () => NOW,
    fmt: {
      time: (v) => new Date(v).toISOString().slice(11, 16),
      dateTime: (v) => new Date(v).toISOString(),
      relative: (v) => `rel(${new Date(v).toISOString()})`,
      number: (n) => String(n),
    },
    href: (id, ...sub) => `#/${[id, ...sub].join('/')}`,
    signal: new AbortController().signal,
    mock: null,
    api: { request: async () => null },
    ...o,
  };
}

export const tests = {
  'the section has the overview and every sub page'() {
    for (const r of ['', 'sources', 'backup', 'advanced', 'about', 'about/licenses/:doc']) {
      ok(typeof routes[r] === 'function', `route '${r}'`);
    }
  },

  'data sources are grouped by the id prefix the modules use'() {
    equal(sourceGroup('calendar.sub-12'), 'calendar');
    equal(sourceGroup('weather.station.10513'), 'weather');
    equal(sourceGroup('weather.catalog'), 'weather');
    equal(sourceGroup('weather.warnings.49.1_9.2'), 'warnings');
    equal(sourceGroup('transit.provider-p1'), 'transit');
    equal(sourceGroup('waste.sub-3'), 'waste');
    equal(sourceGroup('wastebasket'), 'other', 'a prefix needs its dot');
    equal(sourceGroup('something.else'), 'other');
    equal(sourceGroup(null), 'other');
  },

  'a source fails when its last failure is newer than its last success'() {
    equal(sourceState({ lastSuccess: '2026-12-19T06:00:00Z', lastFailure: null }), 'ok');
    equal(sourceState({ lastSuccess: '2026-12-19T06:00:00Z', lastFailure: '2026-12-19T06:30:00Z' }), 'failing');
    equal(sourceState({ lastSuccess: '2026-12-19T07:00:00Z', lastFailure: '2026-12-19T06:30:00Z' }), 'ok');
    equal(sourceState({ lastSuccess: null, lastFailure: '2026-12-19T06:30:00Z' }), 'failing');
    equal(sourceState({}), 'pending');
  },

  'the error text is the localized category plus the technical detail'() {
    const s = { lastFailure: '2026-12-19T06:30:00Z', lastError: 'HTTP 503', lastErrorText: { de: 'Server nicht verfügbar', en: 'Server not available' } };
    equal(sourceError(s, 'de'), 'Server nicht verfügbar (HTTP 503)');
    equal(sourceError(s, 'en'), 'Server not available (HTTP 503)');
    equal(sourceError({ ...s, lastErrorText: null }, 'de'), 'HTTP 503');
    equal(sourceError({ ...s, lastError: 'Server nicht verfügbar' }, 'de'), 'Server nicht verfügbar');
    equal(sourceError({ lastFailure: null, lastError: 'old' }, 'de'), null);
    equal(localized({ de: 'A', en: '' }, 'en'), 'A', 'German is the fallback');
    equal(localized(null, 'de', 'x'), 'x');
  },

  'the next fetch is a time, due, on demand (transit) or unknown'() {
    deepEqual(nextFetch({ id: 'calendar.sub-1', nextAttempt: '2026-12-19T07:00:00Z' }, NOW), { kind: 'at', at: new Date('2026-12-19T07:00:00Z') });
    equal(nextFetch({ id: 'calendar.sub-1', nextAttempt: '2026-12-19T06:00:00Z' }, NOW).kind, 'due');
    equal(nextFetch({ id: 'transit.provider-p1', nextAttempt: null }, NOW).kind, 'onDemand');
    equal(nextFetch({ id: 'calendar.sub-1' }, NOW).kind, 'unknown', 'an older server without nextAttempt');
  },

  'groups follow the display order, failing sources first, then by label'() {
    const groups = groupSources([
      { id: 'waste.sub-1', label: { de: 'Abfuhr' }, lastSuccess: '2026-12-19T06:00:00Z' },
      { id: 'calendar.sub-1', label: { de: 'Zeta' }, lastSuccess: '2026-12-19T06:00:00Z' },
      { id: 'calendar.sub-2', label: { de: 'Alpha' }, lastSuccess: '2026-12-19T06:00:00Z' },
      { id: 'calendar.sub-3', label: { de: 'Mitte' }, lastSuccess: null, lastFailure: '2026-12-19T06:00:00Z' },
      { id: 'x.y', label: { de: 'Sonst' }, lastSuccess: '2026-12-19T06:00:00Z' },
    ], 'de');
    deepEqual(groups.map((g) => g.group.id), ['calendar', 'waste', 'other']);
    deepEqual(groups[0].sources.map((s) => s.id), ['calendar.sub-3', 'calendar.sub-2', 'calendar.sub-1']);
  },

  'devices need attention when late, offline or flagged'() {
    ok(!deviceProblem({ state: 'ONLINE', flags: [] }));
    ok(!deviceProblem({ state: 'NEVER_SEEN', flags: [] }));
    ok(deviceProblem({ state: 'LATE', flags: [] }));
    ok(deviceProblem({ state: 'offline' }));
    ok(deviceProblem({ state: 'ONLINE', flags: ['BATTERY_LOW'] }));
    deepEqual(warningKinds(['BATTERY_LOW', 'SCRIPT_OUTDATED', 'RESOLUTION_MISMATCH', 'NEW_FLAG']), ['batteryLow', 'scriptOutdated', 'resolutionMismatch']);
    const summary = statusSummary({ dataSources: demoSources(NOW), targets: [{ state: 'ONLINE', flags: [] }, { state: 'LATE', flags: [] }] });
    deepEqual(summary, { sources: 7, failing: 1, devices: 2, problems: 1 });
    deepEqual(statusSummary(null), { sources: 0, failing: 0, devices: 0, problems: 0 });
    const ctx = fakeCtx();
    equal(statusLine(ctx, summary), 'settings.sources.summaryFailing:1 · settings.sources.summaryDevices:1');
    equal(statusLine(ctx, { failing: 0, problems: 0 }), null);
  },

  'the backup file name comes from Content-Disposition and is never a path'() {
    equal(backupFileName('attachment; filename="inkboard-backup-20261219-064200Z.sql.gz"'), 'inkboard-backup-20261219-064200Z.sql.gz');
    equal(backupFileName("attachment; filename*=UTF-8''inkboard-backup-1.sql.gz"), 'inkboard-backup-1.sql.gz');
    equal(backupFileName('attachment; filename="../../etc/passwd"'), 'inkboard-backup.sql.gz');
    equal(backupFileName('attachment; filename=".hidden"'), 'inkboard-backup.sql.gz');
    equal(backupFileName(null), 'inkboard-backup.sql.gz');
    ok(restoreCommand('inkboard-backup-1.sql.gz').startsWith('gunzip -c inkboard-backup-1.sql.gz'));
    ok(restoreCommand('x').includes('psql -v ON_ERROR_STOP=1'));
  },

  'backup errors: a running backup, a failed one, anything else'() {
    const ctx = fakeCtx();
    equal(backupError(ctx, { kind: 'busy', status: 409 }), 'settings.backup.busy');
    equal(backupError(ctx, { kind: 'server', status: 500, code: 'backup_failed' }), 'settings.backup.failed');
    // anything else: the shared error text (the key under the echoing ctx, a sentence once the app's i18n is configured)
    const other = backupError(ctx, { kind: 'network', status: 0 });
    ok(other && other !== 'settings.backup.busy' && other !== 'settings.backup.failed', other);
  },

  'time zones are checked against the browser'() {
    ok(isTimeZone('Europe/Berlin'));
    ok(isTimeZone(' UTC '));
    ok(!isTimeZone('Europe/Atlantis'));
    ok(!isTimeZone('europe/berlin'), 'the server compares the case');
    ok(!isTimeZone(''));
    ok(!isTimeZone('Europe/Berlin; DROP'));
  },

  'limits accept whole numbers in range only'() {
    equal(wholeNumber('25', 1, 100), 25);
    equal(wholeNumber(' 7 ', 1, 100), 7);
    equal(wholeNumber('0', 1, 100), null);
    equal(wholeNumber('101', 1, 100), null);
    equal(wholeNumber('2.5', 1, 100), null);
    equal(wholeNumber('1e2', 1, 100), null);
    deepEqual(LICENSE_DOCUMENTS, ['third-party', 'license', 'notice']);
  },

  async 'mock: the status has the devices and the synthetic sources, empty with fresh=1'() {
    const { mock, api } = await mockApi();
    equal(mock.ownerOf('GET', '/api/admin/status'), 'settings');
    equal(mock.ownerOf('GET', '/api/admin/backup'), 'settings');
    equal(mock.ownerOf('GET', '/api/admin/about'), 'settings');
    const status = await api.request('GET', '/api/admin/status');
    ok(status.targets.length >= 2);
    equal(status.dataSources.length, 7);
    ok(status.dataSources.every((s) => 'nextAttempt' in s));
    const fresh = await mockApi('fresh=1');
    deepEqual((await fresh.api.request('GET', '/api/admin/status')).dataSources, []);
  },

  'mock: a target of the devices mock keeps its state and telemetry'() {
    const t = statusTarget({ id: 't1', name: 'Küche', status: { state: 'LATE', flags: ['BATTERY_LOW'] }, lastSeen: '2026-12-19T05:00:00Z',
      telemetry: { battery: 12, charging: true, firmware: '5.16' } }, 0, NOW);
    equal(t.state, 'LATE');
    deepEqual(t.flags, ['BATTERY_LOW']);
    equal(t.battery, 12);
    equal(t.charging, true);
    equal(statusTarget({ id: 't3', name: 'X' }, 2, NOW).state, 'NEVER_SEEN');
  },

  async 'mock: the backup is a gzip download; busy and failed answer like the server'() {
    const { mock } = await mockApi();
    const ctx = fakeCtx({ mock, api: { request: async () => null } });
    const res = await fetchRaw(ctx, 'GET', '/api/admin/backup', { accept: 'application/gzip' });
    equal(backupFileName(res.headers.get('Content-Disposition')), 'inkboard-backup-20261219-064200Z.sql.gz');
    const bytes = new Uint8Array(await (await res.blob()).arrayBuffer());
    deepEqual([bytes[0], bytes[1]], [0x1f, 0x8b]);
    mock.state.settings.backupBusy = true;
    let err = null;
    try {
      await fetchRaw(ctx, 'GET', '/api/admin/backup', { accept: 'application/gzip' });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'busy');
    equal(backupError(ctx, err), 'settings.backup.busy');
    const failing = await mockApi('backup=fail');
    try {
      await fetchRaw(fakeCtx({ mock: failing.mock }), 'GET', '/api/admin/backup', { accept: 'application/gzip' });
    } catch (e) {
      err = e;
    }
    equal(err?.code, 'backup_failed');
  },

  async 'fetchRaw hands a lost session to the JSON client (re-login) and still throws'() {
    const { mock } = await mockApi('auth=0');
    const calls = [];
    const ctx = fakeCtx({ mock, api: { request: async (...a) => calls.push(a) } });
    let err = null;
    try {
      await fetchRaw(ctx, 'GET', '/api/admin/about/licenses/notice', { accept: 'text/plain' });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'unauthorized');
    equal(calls.length, 1);
  },

  async 'mock: about and the license texts'() {
    const { mock, api } = await mockApi();
    const about = await api.request('GET', '/api/admin/about');
    deepEqual(about.licenses, ['license', 'notice', 'third-party']);
    ok(about.version);
    const res = await fetchRaw(fakeCtx({ mock }), 'GET', '/api/admin/about/licenses/third-party', { accept: 'text/plain' });
    ok((await res.text()).includes('TwelveMonkeys'));
    let err = null;
    try {
      await fetchRaw(fakeCtx({ mock }), 'GET', '/api/admin/about/licenses/pom.xml', { accept: 'text/plain' });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'not_found');
  },

  async 'mock: the settings edited under Erweitert come from the sections that own the endpoints'() {
    const { mock, api } = await mockApi();
    const owners = {
      '/api/admin/calendar/settings': 'calendar',
      '/api/admin/waste/settings': 'waste',
      '/api/admin/photo/settings': 'photos',
      '/api/admin/weather/warnings': 'weather',
      '/api/admin/mealplan/slots': 'meals',
    };
    for (const [path, owner] of Object.entries(owners)) equal(mock.ownerOf('GET', path), owner, path);
    deepEqual(await api.request('PUT', '/api/admin/waste/settings', { body: { timezone: 'Europe/Vienna' } }), { timezone: 'Europe/Vienna' });
    let err = null;
    try {
      await api.request('PUT', '/api/admin/waste/settings', { body: { timezone: 'Mars/Olympus' } });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'validation');
    ok(err.fields?.timezone, 'field error on timezone');
    // CSRF: a mutating request without the token is refused
    equal((await mock.fetch('/api/admin/waste/settings', { method: 'PUT', headers: {}, body: '{"timezone":"UTC"}' })).status, 403);
    const signedOut = await mockApi('auth=0');
    equal((await signedOut.mock.fetch('/api/admin/waste/settings', { method: 'GET', headers: {} })).status, 401);
  },

  'a source row: state, last success, next fetch and the error line'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const ctx = fakeCtx();
    const [, failing] = demoSources(NOW);
    const r = sourceRow(ctx, failing, '#/calendar');
    equal(r.attrs.dataset.state, 'failing');
    equal(r.href, '#/calendar');
    const text = r.sub.textContent;
    ok(text.includes('settings.sources.lastSuccess'));
    ok(text.includes('settings.sources.next'));
    ok(text.includes('Server nicht verfügbar (HTTP 503 from the server)'));
    ok(r.sub.querySelector('.settings-line.is-error'));
    const transit = sourceRow(ctx, demoSources(NOW)[5], '#/transit');
    ok(transit.sub.textContent.includes('settings.sources.nextOnDemand'));
    ok(transit.sub.querySelector('.is-past-error'), 'an older error is shown but not as the current state');
  },

  'the status page: devices first, then the source groups, a warn card when something fails'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const ctx = fakeCtx();
    const body = document.createElement('div');
    renderStatus(ctx, body, { targets: [statusTarget({ id: 't1', name: 'Küche' }, 0, NOW), statusTarget({ id: 't2', name: 'Flur' }, 1, NOW)], dataSources: demoSources(NOW) });
    ok(body.querySelector('.settings-summary.is-warn'));
    const ids = [...body.querySelectorAll('section[id]')].map((s) => s.id);
    deepEqual(ids, ['settings-devices', 'settings-sources-calendar', 'settings-sources-weather', 'settings-sources-warnings', 'settings-sources-transit', 'settings-sources-waste']);
    const hall = body.querySelector('[data-target="t2"]');
    equal(hall.getAttribute('href'), '#/devices/t2');
    equal(hall.dataset.problem, '1');
    equal(body.querySelectorAll('[data-source]').length, 7);
    const empty = document.createElement('div');
    renderStatus(ctx, empty, { targets: [], dataSources: [] });
    ok(!empty.querySelector('.settings-summary'));
    ok(empty.querySelector('#settings-sources-empty'));
    ok(empty.querySelector('.ui-empty a[href="#/devices"]'));
  },

  'a device row shows the warnings as chips and never-seen devices without a next fetch'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const ctx = fakeCtx();
    const late = deviceRow(ctx, statusTarget({ id: 't2', name: 'Flur' }, 1, NOW));
    equal(late.sub.querySelectorAll('.ui-status.is-warn').length, 2);
    const never = deviceRow(ctx, statusTarget({ id: 't3', name: 'X' }, 2, NOW));
    equal(never.sub.textContent, 'settings.devices.neverSeen');
  },
};
