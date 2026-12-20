// Unit tests of the section "Abfahrten" (transit). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes, renderPreview, personIdsOf } from '../sections/transit.js';
import {
  parseLines, linesProblem, windowProblem, isOvernight, windowLabel, sortWindows, normalizeWindow, commuteBody, commuteState,
  commutePersons, providerState, sameOrigin, hostOf, baseUrlProblem, headerProblem, providerProblems, providerBody, secretsAfter,
  leaveInfo, delayOf, platformOf, providerErrorKey, PROVIDER_ERROR_KINDS, serverMessages, serverNames, PRODUCTS, DEFAULT_WINDOW,
} from '../sections/transit/model.js';
import { createUiMock } from '../core/mock.js';
import installTransitMock from '../mock/transit.js';
import { createApi } from '../../lib/api.js';
import { configure } from '../components/base.js';
import * as fmt from '../core/format.js';

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const needDom = () => {
  if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
};
const until = async (fn, ms = 3000) => {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const v = fn();
    if (v) return v;
    await tick(20);
  }
  throw new Error('timed out waiting');
};

/** The mock backend with only the transit section installed, and a request helper that sends the CSRF header. */
async function transitMock(params = '') {
  const mock = await createUiMock({ loadExtensions: false, params: new URLSearchParams(params) });
  installTransitMock(mock);
  const call = async (method, path, body) => {
    const r = await mock.fetch(path, { method, headers: { 'X-CSRF-Token': mock.session.csrfToken, 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body) });
    const text = await r.text();
    return { status: r.status, json: text ? JSON.parse(text) : null };
  };
  return { mock, call };
}

/** A page context double over the real message files and the mock API (for the DOM tests). */
async function fakeCtx(env, { params = {}, mockParams = '' } = {}) {
  const de = JSON.parse(await env.readText('ui/messages/common.de.json'));
  Object.assign(de, JSON.parse(await env.readText('ui/messages/transit.de.json')));
  const t = (k, p = {}) => (de[k] ?? k).replace(/\{(\w+)\}/g, (_, n) => (p[n] ?? ''));
  const tn = (k, n, p = {}) => t(`${k}.${n === 1 ? 'one' : 'other'}`, { n, ...p });
  configure({ i18n: { t, tn, has: (k) => k in de, lang: 'de', locale: 'de-DE' }, now: () => new Date('2026-12-19T06:42:00Z') });
  const { mock } = await transitMock(mockParams);
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
  const view = document.createElement('div');
  view.dataset.section = 'transit';
  document.body.append(view);
  const cleanups = [];
  const controller = new AbortController();
  const o = { lang: 'de', timeZone: 'Europe/Berlin' };
  const calls = { go: [], rerender: 0, titles: [] };
  const ctx = {
    t, tn, lang: 'de', api, mock, params, signal: controller.signal, view, section: { id: 'transit', titleKey: 'nav.transit' },
    now: () => mock.now(), timeZone: 'Europe/Berlin',
    data: { persons: async () => mock.persons },
    fmt: {
      date: (v, style = 'short') => fmt.formatDate(v, { ...o, style }), time: (v) => fmt.formatTime(v, o), dateTime: (v) => fmt.formatDateTime(v, o),
      relative: (v) => fmt.formatRelative(v, mock.now(), o), number: (v) => fmt.formatNumber(v, { lang: 'de' }), today: () => fmt.isoDay(mock.now(), 'Europe/Berlin'),
      weekdays: (codes) => fmt.formatWeekdays(codes, { lang: 'de', everyDay: t('common.weekdays.daily') }),
    },
    page: (p) => {
      calls.titles.push(p.title);
      const body = document.createElement('div');
      view.replaceChildren(body);
      return body;
    },
    setTitle: (x) => calls.titles.push(x),
    href: (id, ...sub) => `#/${[id, ...sub].join('/')}`,
    go: async (hash) => calls.go.push(hash),
    rerender: async () => {
      calls.rerender += 1;
    },
    current: () => ctx,
    guard: () => () => false,
    onCleanup: (fn) => cleanups.push(fn),
    handleError: (e) => {
      throw e;
    },
  };
  const dispose = () => {
    controller.abort();
    cleanups.forEach((fn) => fn());
    view.remove();
    for (const d of document.querySelectorAll('dialog.ui-sheet')) d.remove();
    for (const b of document.querySelectorAll('.ui-savebar')) b.remove();
  };
  return { ctx, view, calls, mock, dispose };
}

const deWeekdays = (codes) => fmt.formatWeekdays(codes, { lang: 'de', everyDay: 'täglich' });

export const tests = {
  'the section has a list, a detail, the providers and a provider detail page'() {
    for (const p of ['', ':id', 'providers', 'providers/:providerId']) equal(typeof routes[p], 'function', p);
  },

  'parseLines: one value per line, commas kept, blanks and duplicates dropped'() {
    deepEqual(parseLines('Stuttgart, Hbf\n\n  RE1 \nRE1\r\nRB2'), ['Stuttgart, Hbf', 'RE1', 'RB2']);
    deepEqual(parseLines(''), []);
    deepEqual(parseLines(null), []);
    equal(linesProblem(Array.from({ length: 21 }, (_, i) => `L${i}`).join('\n')), 'tooMany');
    equal(linesProblem('x'.repeat(101)), 'tooLong');
    equal(linesProblem('RE1\nRB2'), null);
  },

  'windowProblem: days, times, 24:00 only as end, start != end; overnight allowed'() {
    equal(windowProblem({ days: [], start: '06:00', end: '07:00' }), 'days');
    equal(windowProblem({ days: ['MON'], start: '', end: '07:00' }), 'start');
    equal(windowProblem({ days: ['MON'], start: '24:00', end: '07:00' }), 'start24');
    equal(windowProblem({ days: ['MON'], start: '06:00', end: '25:00' }), 'end');
    equal(windowProblem({ days: ['MON'], start: '07:00', end: '07:00' }), 'same');
    equal(windowProblem({ days: ['MON'], start: '00:00', end: '00:00' }), null, '00:00 end = midnight after the start day');
    equal(windowProblem({ days: ['MON'], start: '22:00', end: '24:00' }), null);
    equal(windowProblem({ days: ['FRI'], start: '22:00', end: '01:00' }), null);
    ok(isOvernight({ days: ['FRI'], start: '22:00', end: '01:00' }));
    ok(!isOvernight({ days: ['FRI'], start: '22:00', end: '24:00' }));
    ok(!isOvernight({ days: ['FRI'], start: '22:00', end: '00:00' }));
    ok(!isOvernight({ days: ['FRI'], start: '06:30', end: '08:00' }));
  },

  'windowLabel and sorting use the UI weekdays'() {
    equal(windowLabel({ days: ['MON', 'TUE', 'WED', 'THU', 'FRI'], start: '06:30', end: '08:00' }, deWeekdays), 'Mo–Fr 06:30–08:00');
    equal(windowLabel({ days: ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'], start: '00:00', end: '24:00' }, deWeekdays), 'täglich 00:00–24:00');
    const sorted = sortWindows([{ days: ['SAT'], start: '07:30', end: '09:00' }, { days: ['MON'], start: '12:30', end: '13:30' }, { days: ['MON'], start: '06:30', end: '08:00' }]);
    deepEqual(sorted.map((w) => w.start), ['06:30', '12:30', '07:30']);
    deepEqual(normalizeWindow({ days: ['sun', 'MON'], start: '06:00', end: '07:00' }).days, ['MON', 'SUN']);
  },

  'commuteBody: lists per line, products in wire order, numbers, windows, version'() {
    const v = {
      name: ' Anna ', personIds: 'p2,p1', providerId: 'efa-bw', stopId: 'de:1', stopName: '', destinations: 'A\nB, C', via: '', lines: 'RE1\nRE1',
      platforms: '2', products: 'bus,regional', walkingMinutes: '8', maxRows: '5', leadMinutes: '10', refreshMinutes: '3', enabled: 'false',
    };
    const body = commuteBody(v, [{ days: ['FRI', 'MON'], start: '06:30', end: '24:00' }], { version: 4 });
    deepEqual(body, {
      name: 'Anna', personIds: ['p2', 'p1'], providerId: 'efa-bw', stopId: 'de:1', stopName: 'de:1', destinations: ['A', 'B, C'], via: [], lines: ['RE1'],
      platforms: ['2'], products: ['regional', 'bus'], walkingMinutes: 8, maxRows: 5, leadMinutes: 10, refreshMinutes: 3, enabled: false,
      windows: [{ days: ['MON', 'FRI'], start: '06:30', end: '24:00' }], version: 4,
    });
    // the add sheet only has some fields: the rest stays with the server defaults
    const small = commuteBody({ name: 'X', personIds: '', providerId: 'efa', stopId: 's', stopName: 'S', enabled: 'true' }, [DEFAULT_WINDOW]);
    ok(!('walkingMinutes' in small) && !('lines' in small) && !('version' in small));
    deepEqual(small.personIds, []);
    equal(small.enabled, true);
  },

  'commuteState and commutePersons'() {
    equal(commuteState({ enabled: false, windows: [{}] }), 'disabled');
    equal(commuteState({ enabled: true, windows: [] }), 'noWindows');
    equal(commuteState({ enabled: true, windows: [{}], active: true }), 'active');
    equal(commuteState({ enabled: true, windows: [{}], active: false }), 'idle');
    const persons = [{ id: '1', name: 'A' }, { id: '2', name: 'B' }, { id: '3', name: 'C' }];
    deepEqual(commutePersons({ personIds: ['3', '1', '9'] }, persons).map((p) => p.name), ['A', 'C']);
    deepEqual(commutePersons({ personIds: [2] }, persons).map((p) => p.name), ['B']);
  },

  'providerState, origin and URL checks'() {
    equal(providerState({ enabled: false, status: { failing: true } }), 'disabled');
    equal(providerState({ enabled: true, status: { failing: true, lastAttempt: 'x' } }), 'failing');
    equal(providerState({ enabled: true, status: {} }), 'never');
    equal(providerState({ enabled: true, status: { lastAttempt: 'x' } }), 'ok');
    ok(sameOrigin('https://a.example/x', 'https://A.example:443/y'));
    ok(!sameOrigin('https://a.example/x', 'http://a.example/x'));
    ok(!sameOrigin('https://a.example', 'https://b.example'));
    ok(!sameOrigin('nope', 'https://b.example'));
    equal(hostOf('https://www.efa-bw.de/nvbw'), 'www.efa-bw.de');
    equal(baseUrlProblem('', { required: true }), 'required');
    equal(baseUrlProblem(''), null);
    equal(baseUrlProblem('ftp://x.example'), 'url');
    equal(baseUrlProblem('https://u:p@x.example'), 'urlExtra');
    equal(baseUrlProblem('https://x.example/a?b=1'), 'urlExtra');
    equal(baseUrlProblem('https://x.example/nvbw'), null);
    equal(headerProblem('X-Api-Key'), null);
    equal(headerProblem('X Api'), 'header');
  },

  'providerProblems: EFA key and header together; a moved server needs the secrets again'() {
    const stored = { kind: 'efa', baseUrl: 'https://a.example/efa', hasApiKey: true, apiKeyHeader: 'X-Key' };
    deepEqual(providerProblems({ baseUrl: 'https://a.example/efa', apiKeyHeader: 'X-Key', apiKey: '' }, stored, 'efa'), {});
    deepEqual(providerProblems({ baseUrl: 'https://a.example/efa', apiKeyHeader: '', apiKey: '' }, stored, 'efa'), { apiKeyHeader: 'headerWithoutKey' });
    deepEqual(providerProblems({ baseUrl: 'https://b.example/efa', apiKeyHeader: 'X-Key', apiKey: '' }, stored, 'efa'), { apiKey: 'reenter' });
    deepEqual(providerProblems({ baseUrl: 'https://b.example/efa', apiKeyHeader: 'X-Key', apiKey: 'new' }, stored, 'efa'), {});
    deepEqual(providerProblems({ baseUrl: 'https://b.example/efa', apiKeyHeader: 'X-Key', apiKey: '', clearSecrets: 'true' }, stored, 'efa'), {});
    const none = { kind: 'efa', baseUrl: 'https://a.example', hasApiKey: false };
    deepEqual(providerProblems({ baseUrl: 'https://a.example', apiKeyHeader: 'X-Key', apiKey: '' }, none, 'efa'), { apiKey: 'keyWithoutHeader' });
    deepEqual(providerProblems({ baseUrl: 'https://a.example', apiKeyHeader: '', apiKey: 'k' }, none, 'efa'), { apiKeyHeader: 'headerWithoutKey' });
    const db = { kind: 'openboards', baseUrl: 'https://db.example/v1', hasApiKey: true, hasClientId: true };
    deepEqual(providerProblems({ baseUrl: 'https://other.example/v1', apiKey: 'k', clientId: '' }, db, 'openboards'), { clientId: 'reenter' });
    deepEqual(secretsAfter({ clearSecrets: 'true', apiKeyHeader: 'X' }, stored), { hasKey: false, hasClientId: false, header: null, originMoved: false });
  },

  'providerBody: secrets only when typed, null when removed, kind only on create'() {
    const p = { id: 'efa', kind: 'efa', baseUrl: 'https://a.example', hasApiKey: true, apiKeyHeader: 'X-Key' };
    deepEqual(providerBody({ name: ' VVS ', enabled: 'true', baseUrl: 'https://a.example', apiKeyHeader: 'X-Key', apiKey: '', clearSecrets: 'false' }, p),
      { name: 'VVS', enabled: true, baseUrl: 'https://a.example', apiKeyHeader: 'X-Key' });
    deepEqual(providerBody({ name: 'VVS', enabled: 'true', baseUrl: 'https://a.example', apiKeyHeader: 'X-Key', apiKey: 'new', clearSecrets: 'false' }, p).apiKey, 'new');
    const cleared = providerBody({ name: 'VVS', enabled: 'true', baseUrl: 'https://a.example', apiKeyHeader: 'X-Key', apiKey: '', clearSecrets: 'true' }, p);
    equal(cleared.apiKey, null);
    equal(cleared.clientId, null);
    equal(cleared.apiKeyHeader, null);
    const replaced = providerBody({ name: 'VVS', enabled: 'true', baseUrl: 'https://a.example', apiKeyHeader: 'X-New', apiKey: 'k2', clearSecrets: 'true' }, p);
    equal(replaced.apiKey, 'k2');
    equal(replaced.apiKeyHeader, 'X-New');
    deepEqual(providerBody({ name: 'DB', kind: 'openboards', baseUrl: '' }, null), { name: 'DB', kind: 'openboards', enabled: true });
    const db = { id: 'openboards', kind: 'openboards', baseUrl: 'https://db.example' };
    const dbBody = providerBody({ name: 'DB', enabled: 'true', baseUrl: 'https://db.example', apiKey: 'k', clientId: 'c' }, db);
    equal(dbBody.clientId, 'c');
    ok(!('apiKeyHeader' in dbBody), 'no header for OpenBoards');
    ok(!('clientId' in providerBody({ name: 'E', enabled: 'true', baseUrl: 'https://a.example', clientId: 'c' }, p)), 'no client id for EFA');
  },

  'leaveInfo, delay and platform of a departure'() {
    deepEqual(leaveInfo({ leave: 'LEAVE_IN', leaveMinutes: 7 }), { status: 'LEAVE_IN', key: 'transit.leave.in', params: { minutes: 7 } });
    equal(leaveInfo({ leave: 'LEAVE_IN', leaveMinutes: 0 }).key, 'transit.leave.now');
    equal(leaveInfo({ leave: 'MISSED', leaveMinutes: -2 }).key, 'transit.leave.missed');
    equal(leaveInfo({ leave: 'DEPARTED' }).key, 'transit.leave.departed');
    equal(leaveInfo({ leave: 'CANCELLED' }).key, 'transit.leave.cancelled');
    equal(leaveInfo({ leave: 'LEAVE_IN', cancelled: true }).key, 'transit.leave.cancelled');
    equal(delayOf({ delayMinutes: 3 }), 3);
    equal(delayOf({ delayMinutes: 0 }), null);
    equal(delayOf({ delayMinutes: null }), null);
    deepEqual(platformOf({ platform: '4', plannedPlatform: '2', platformChanged: true }), { text: '4', changed: true });
    deepEqual(platformOf({ plannedPlatform: '2' }), { text: '2', changed: false });
    equal(platformOf({}), null);
  },

  async 'every provider error kind, product and plural has a message in de and en'(env) {
    for (const lang of ['de', 'en']) {
      const m = JSON.parse(await env.readText(`ui/messages/transit.${lang}.json`));
      for (const kind of PROVIDER_ERROR_KINDS) ok(m[providerErrorKey(kind)], `${lang}: ${kind}`);
      ok(m[providerErrorKey('WHATEVER')], `${lang}: fallback`);
      for (const p of PRODUCTS) ok(m[`transit.product.${p}`], `${lang}: product ${p}`);
      for (const s of ['ok', 'never', 'failing', 'disabled']) ok(m[`transit.provider.state.${s}`], `${lang}: state ${s}`);
      for (const k of ['transit.alert.title', 'transit.stop.found', 'transit.filter.active', 'transit.providers.count', 'transit.provider.uses', 'transit.provider.delete.inUse']) {
        ok(m[`${k}.one`] && m[`${k}.other`], `${lang}: plural ${k}`);
      }
      for (const k of ['walkingMinutes', 'maxRows', 'leadMinutes', 'refreshMinutes']) ok(m[`transit.${k}.label`] && m[`transit.${k}.hint`], `${lang}: ${k}`);
      for (const code of ['tooMany', 'tooLong', 'urlExtra', 'header', 'reenter', 'keyWithoutHeader', 'headerWithoutKey']) ok(m[`transit.validation.${code}`], `${lang}: ${code}`);
    }
  },

  'server problems map to own messages and window fields to the windows input'() {
    const err = { fields: { apiKeyHeader: 'API key and header name must be set together', 'windows[1].start': 'must be a time HH:mm', name: 'is required' } };
    const m = serverMessages(err);
    equal(m['API key and header name must be set together'], 'transit.server.keyAndHeader');
    equal(m['is required'], 'common.validation.required');
    deepEqual(serverNames(err), { 'windows[1].start': 'windows' });
  },

  'fix round 1: unmapped server texts get a localized message, ranges keep their bounds'() {
    const err = { fields: {
      personIds: 'must be a list of person ids', walkingMinutes: 'must be a whole number from 0 to 180', version: 'required, a whole number from 0 to 2147483647',
      lines: 'at most 20 entries', via: 'entries must have at most 100 characters, no line breaks', name: 'something the UI has never heard of',
    } };
    const m = serverMessages(err, (k, p) => `${k}|${JSON.stringify(p ?? {})}`);
    equal(m['must be a list of person ids'], 'transit.server.persons');
    equal(m['must be a whole number from 0 to 180'], 'transit.server.range|{"min":"0","max":"180"}');
    equal(m['required, a whole number from 0 to 2147483647'], 'transit.server.version');
    equal(m['at most 20 entries'], 'transit.server.tooMany');
    equal(m['entries must have at most 100 characters, no line breaks'], 'transit.server.entryTooLong');
    equal(m['something the UI has never heard of'], 'common.validation.invalid');
    for (const v of Object.values(m)) ok(/^(transit|common)\./.test(v), `no raw server text: ${v}`);
  },

  'fix round 1: commuteBody takes person ids as a list and leaves them out when unknown'() {
    const base = { name: 'X', providerId: 'efa', stopId: 's', stopName: 'S' };
    deepEqual(commuteBody({ ...base, personIds: ['p1'] }, []).personIds, ['p1']);
    deepEqual(commuteBody({ ...base, personIds: [] }, []).personIds, []);
    ok(!('personIds' in commuteBody(base, [])), 'no personIds key = the server keeps the stored riders');
  },

  async 'mock: commutes list with active state, create, update with version, conflict, preview, delete'() {
    const { call, mock } = await transitMock();
    const list = await call('GET', '/api/admin/transit/commutes?zone=Europe/Berlin');
    equal(list.status, 200);
    equal(list.json.length, 4);
    ok(list.json.find((c) => c.id === '2').active, 'Ben rides on Saturday morning (07:30–09:00, clock 07:42)');
    ok(list.json.find((c) => c.id === '1').nextWindowStart, 'Anna waits for Monday');
    const created = await call('POST', '/api/admin/transit/commutes', { name: 'Neu', stopId: 'de:99001:100', stopName: 'Musterstadt, Bahnhof', personIds: ['p1'], windows: [DEFAULT_WINDOW] });
    equal(created.status, 201);
    equal(created.json.version, 0);
    const bad = await call('POST', '/api/admin/transit/commutes', { name: '', stopId: '', windows: [{ days: [], start: '7', end: '24:00' }] });
    equal(bad.status, 400);
    ok(bad.json.fields.name && bad.json.fields.stopId && bad.json.fields['windows[0].days']);
    const id = created.json.id;
    const up = await call('PUT', `/api/admin/transit/commutes/${id}`, { version: 0, name: 'Neu 2', windows: [{ days: ['MON'], start: '22:00', end: '00:00' }] });
    equal(up.status, 200);
    equal(up.json.version, 1);
    equal(up.json.windows[0].end, '24:00', '00:00 as end is stored as 24:00');
    const stale = await call('PUT', `/api/admin/transit/commutes/${id}`, { version: 0, name: 'Alt' });
    equal(stale.status, 409);
    equal(stale.json.current.name, 'Neu 2');
    const preview = await call('POST', '/api/admin/transit/commutes/1/preview');
    equal(preview.status, 200);
    ok(preview.json.departures.length > 0 && preview.json.attribution.full);
    ok(preview.json.departures.some((d) => d.leave === 'CANCELLED'));
    const failing = await call('POST', '/api/admin/transit/commutes/4/preview');
    equal(failing.json.error.kind, 'AUTH');
    equal((await call('DELETE', `/api/admin/transit/commutes/${id}`)).status, 204);
    equal((await call('GET', `/api/admin/transit/commutes/${id}`)).status, 404);
  },

  async 'mock: providers, secrets never answered, key + header rule, stop search, delete in use'() {
    const { call } = await transitMock();
    const list = await call('GET', '/api/admin/transit/providers');
    equal(list.json.length, 3);
    ok(list.json.every((p) => !('apiKey' in p) && !('clientId' in p)), 'no secret in the answer');
    const half = await call('POST', '/api/admin/transit/providers', { name: 'MobiData', kind: 'efa', apiKey: 'k' });
    equal(half.status, 400);
    ok(half.json.fields.apiKeyHeader);
    const created = await call('POST', '/api/admin/transit/providers', { name: 'MobiData', kind: 'efa', apiKey: 'k', apiKeyHeader: 'X-Key', baseUrl: 'https://mobidata.example/efa' });
    equal(created.status, 201);
    equal(created.json.id, 'efa-2');
    ok(created.json.hasApiKey);
    const moved = await call('PUT', '/api/admin/transit/providers/efa-2', { baseUrl: 'https://elsewhere.example/efa' });
    equal(moved.status, 400);
    ok(moved.json.fields.apiKey.includes('enter the key again'));
    const stops = await call('GET', '/api/admin/transit/providers/efa-bw/stops?q=Musterstadt');
    ok(stops.json.length >= 3 && stops.json[0].id.startsWith('de:'));
    equal((await call('GET', '/api/admin/transit/providers/efa-bw/stops?q=ab')).status, 400);
    equal((await call('GET', '/api/admin/transit/providers/openboards/stops?q=Beispielheim')).json.code, 'not_supported');
    const inUse = await call('DELETE', '/api/admin/transit/providers/efa-bw');
    equal(inUse.status, 409);
    equal(inUse.json.code, 'in_use');
    equal((await call('DELETE', '/api/admin/transit/providers/efa-2')).status, 204);
  },

  async 'mock: ?fresh=1 has no commutes and the seeded provider; mutations need the CSRF header'() {
    const { call, mock } = await transitMock('fresh=1');
    deepEqual((await call('GET', '/api/admin/transit/commutes')).json, []);
    deepEqual((await call('GET', '/api/admin/transit/providers')).json.map((p) => p.id), ['efa-bw']);
    const r = await mock.fetch('/api/admin/transit/commutes', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
    equal(r.status, 403);
  },

  async 'DOM: the list shows commutes with markers, window chips, state badges and the amber provider card'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env);
    try {
      await routes[''](ctx);
      const rows = view.querySelectorAll('.transit-row');
      equal(rows.length, 4);
      ok(view.querySelector('.transit-alert.is-warn'), 'amber card for the failing provider');
      ok(view.querySelector('.transit-row .ui-person'), 'person markers');
      const ben = view.querySelector('.transit-row[data-id="2"]');
      ok(ben.textContent.includes('jetzt aktiv'));
      ok(ben.textContent.includes('Sa 07:30–09:00'), ben.textContent);
      ok(ben.textContent.includes('Mo–Fr 06:30–08:00'));
      ok(view.querySelector('#transit-providers').getAttribute('href') === '#/transit/providers');
      ok(view.textContent.includes('NVBW'), 'attribution shown');
      ok(!/\bnull\b|undefined/.test(view.textContent), 'no "null" / "undefined" text');
      ok(view.querySelector('.transit-row[data-id="1"]').textContent.includes('06:15'), 'next window start is the window start');
    } finally {
      dispose();
    }
  },

  async 'DOM: user strings are text, never markup'(env) {
    needDom();
    const { ctx, view, mock, dispose } = await fakeCtx(env);
    try {
      mock.state.transit.commutes[0].name = '<img src=x onerror=alert(1)>';
      mock.state.transit.commutes[0].stopName = '<b>Halt</b>';
      await routes[''](ctx);
      ok(!view.querySelector('img'), 'no element from a name');
      ok(!view.querySelector('.transit-row b'));
      ok(view.textContent.includes('<img src=x onerror=alert(1)>'));
    } finally {
      dispose();
    }
  },

  async 'DOM: detail edits a window in the sheet, saves windows and fields with the version'(env) {
    needDom();
    const { ctx, view, mock, calls, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](ctx);
      equal(calls.titles.at(-1), 'Anna: Beispielheim');
      ok(!document.querySelector('.ui-savebar.is-visible'), 'clean after load');
      ok(!/\bnull\b|undefined/.test(view.textContent), 'no "null" / "undefined" text on the page');
      view.querySelector('[data-window-add]').click();
      const sheet = await until(() => document.querySelector('dialog.transit-window-sheet[open]'));
      sheet.querySelector('.ui-weekdays-presets button:nth-child(2)').click(); // Sa–So
      const set = (name, v) => {
        const c = sheet.querySelector(`input[name="${name}"]`);
        c.value = v;
        c.dispatchEvent(new Event('input', { bubbles: true }));
      };
      set('start', '2200');
      set('end', '1');
      ok(sheet.querySelector('.transit-window-summary').textContent.includes('über Mitternacht'), sheet.querySelector('.transit-window-summary').textContent);
      sheet.querySelector('button[type="submit"]').click();
      await until(() => !document.querySelector('dialog.transit-window-sheet'));
      equal(view.querySelectorAll('.transit-window-row').length, 2);
      ok(document.querySelector('.ui-savebar.is-visible'), 'window change is an unsaved change');
      const lines = view.querySelector('textarea[name="lines"]');
      lines.value = 'RE1\nRB2\nRE9';
      lines.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await until(() => !document.querySelector('.ui-savebar.is-visible'));
      const c = mock.state.transit.commutes.find((x) => x.id === '1');
      equal(c.version, 1);
      deepEqual(c.lines, ['RE1', 'RB2', 'RE9']);
      deepEqual(c.windows.at(-1), { days: ['SAT', 'SUN'], start: '22:00', end: '01:00' });
      const put = mock.log.filter((e) => e.method === 'PUT').at(-1);
      equal(put.body.version, 0);
    } finally {
      dispose();
    }
  },

  async 'DOM: the window sheet refuses no days and equal start and end'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env, { params: { id: '3' } });
    try {
      await routes[':id'](ctx);
      view.querySelector('.transit-window-row').click();
      const sheet = await until(() => document.querySelector('dialog.transit-window-sheet[open]'));
      for (const b of sheet.querySelectorAll('.ui-weekdays-days button[aria-pressed="true"]')) b.click();
      sheet.querySelector('button[type="submit"]').click();
      await tick(30);
      ok(sheet.open, 'stays open without days');
      ok(sheet.querySelector('.ui-form-alert').textContent.includes('mindestens einen Tag'));
      sheet.querySelector('.ui-weekdays-days button').click();
      const end = sheet.querySelector('input[name="end"]');
      end.value = '07:00';
      end.dispatchEvent(new Event('input', { bubbles: true }));
      sheet.querySelector('button[type="submit"]').click();
      await tick(30);
      ok(sheet.open, 'stays open with start = end');
      equal(end.getAttribute('aria-invalid'), 'true');
      sheet.querySelector('.ui-sheet-foot .is-extra').click(); // remove
      await until(() => !document.querySelector('dialog.transit-window-sheet'));
      ok(view.querySelector('.transit-windows-empty'), 'no windows left: warning row');
    } finally {
      dispose();
    }
  },

  async 'DOM: stop search picks a stop and sets name and id'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](ctx);
      const q = view.querySelector('input[name="stopName"]');
      q.value = 'Beispielheim';
      q.dispatchEvent(new Event('input', { bubbles: true }));
      q.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
      const option = await until(() => view.querySelector('.transit-stop-option'));
      option.click();
      equal(view.querySelector('input[name="stopId"]').value, 'de:99002:200');
      equal(q.value, 'Beispielheim, Hauptbahnhof');
      ok(view.querySelector('.transit-stop-results').hidden);
    } finally {
      dispose();
    }
  },

  async 'DOM: a stale version shows the conflict and keeps the input'(env) {
    needDom();
    const { ctx, view, mock, dispose } = await fakeCtx(env, { params: { id: '2' } });
    try {
      await routes[':id'](ctx);
      mock.state.transit.commutes.find((x) => x.id === '2').version = 7; // changed elsewhere
      const name = view.querySelector('input[name="name"]');
      name.value = 'Ben neu';
      name.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await until(() => view.querySelector('.ui-form-alert'));
      ok(document.querySelector('.ui-savebar.is-visible'), 'still dirty');
      equal(name.value, 'Ben neu');
    } finally {
      dispose();
    }
  },

  async 'DOM: preview shows departures, cancelled as text, the attribution and a provider error'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](ctx);
      view.querySelector('#transit-preview').click();
      await until(() => view.querySelector('.transit-dep'));
      ok(view.querySelector('.transit-dep.is-cancelled').textContent.includes('fällt aus'));
      ok(view.querySelector('.transit-attribution').textContent.includes('dl-de/by-2-0'));
      const nodes = renderPreview(ctx, { error: { kind: 'AUTH', message: '<b>401</b>' }, departures: [], total: 0 }, { stopName: 'X' });
      const box = document.createElement('div');
      box.append(...nodes);
      ok(box.textContent.includes('Zugangsdaten abgelehnt'));
      ok(!box.querySelector('b'));
    } finally {
      dispose();
    }
  },

  async 'DOM: provider detail never shows secrets, removes them on request and checks key + header'(env) {
    needDom();
    const { ctx, view, mock, dispose } = await fakeCtx(env, { params: { providerId: 'efa' } });
    try {
      await routes['providers/:providerId'](ctx);
      const key = view.querySelector('input[name="apiKey"]');
      equal(key.value, '');
      equal(key.placeholder, 'gespeichert');
      const header = view.querySelector('input[name="apiKeyHeader"]');
      header.value = '';
      header.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(30);
      equal(header.getAttribute('aria-invalid'), 'true', 'key without header refused before sending');
      const clear = view.querySelector('input[name="clearSecrets"]');
      clear.checked = true;
      clear.dispatchEvent(new Event('change', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await until(() => !document.querySelector('.ui-savebar.is-visible'));
      const p = mock.state.transit.providers.find((x) => x.id === 'efa');
      ok(!p.hasApiKey && !p.apiKeyHeader);
      const put = mock.log.filter((e) => e.method === 'PUT').at(-1);
      equal(put.body.apiKey, null);
      equal(put.body.apiKeyHeader, null);
      ok(view.querySelector('input[name="clearSecrets"]').closest('.ui-field').hidden, 'nothing stored any more');
    } finally {
      dispose();
    }
  },

  async 'DOM: providers page lists state chips, usage and the resolver guard'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env);
    try {
      await routes.providers(ctx);
      equal(view.querySelectorAll('.transit-provider-row').length, 3);
      ok(view.querySelector('.transit-provider-row[data-id="openboards"] .transit-state[data-state="failing"]'));
      ok(view.querySelector('.transit-provider-row[data-id="efa-bw"]').textContent.includes('3 Strecken'));
      ok(view.querySelector('#transit-guard').textContent.includes('aktiv'));
    } finally {
      dispose();
    }
  },

  async 'DOM: a missing commute shows a not-found state'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env, { params: { id: '999' } });
    try {
      await routes[':id'](ctx);
      ok(view.querySelector('.ui-empty a[href="#/transit"]'));
    } finally {
      dispose();
    }
  },
  async 'ADVERSARY DOM: with exactly one person the detail saves personIds as ids, not "true"'(env) {
    needDom();
    const { ctx, view, mock, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      mock.persons.splice(1); // a one-person household
      const only = String(mock.persons[0].id);
      const c0 = mock.state.transit.commutes.find((x) => x.id === '1');
      c0.personIds = [];
      await routes[':id'](ctx);
      const boxes = view.querySelectorAll('input[name="personIds"]');
      equal(boxes.length, 1, 'one person toggle');
      boxes[0].checked = true;
      boxes[0].dispatchEvent(new Event('change', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(300);
      const put = mock.log.filter((e) => e.method === 'PUT').at(-1);
      deepEqual(put.body.personIds, [only]);
    } finally {
      dispose();
    }
  },
  async 'ADVERSARY DOM: a failed persons load must not wipe the riders on save'(env) {
    needDom();
    const { ctx, view, mock, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      const before = [...mock.state.transit.commutes.find((x) => x.id === '1').personIds];
      ok(before.length > 0, 'fixture commute has riders');
      ctx.data.persons = async () => { const e = new Error('busy'); e.kind = 'busy'; throw e; };
      await routes[':id'](ctx);
      const lines = view.querySelector('textarea[name="lines"]');
      lines.value = 'RE9';
      lines.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(300);
      const put = mock.log.filter((e) => e.method === 'PUT').at(-1);
      ok(!put || !('personIds' in put.body) || put.body.personIds.length === before.length, `riders sent: ${JSON.stringify(put?.body?.personIds)}`);
      deepEqual(mock.state.transit.commutes.find((x) => x.id === '1').personIds, before);
    } finally {
      dispose();
    }
  },
  async 'fix round 1: with one person the add sheet posts the person id (and the zone), not "true"'(env) {
    needDom();
    const { ctx, view, mock, calls, dispose } = await fakeCtx(env);
    try {
      mock.persons.splice(1);
      const only = String(mock.persons[0].id);
      await routes[''](ctx);
      view.querySelector('#transit-add, .transit-add-row').click();
      const sheet = await until(() => document.querySelector('dialog.transit-sheet[open]'));
      const boxes = sheet.querySelectorAll('input[name="personIds"]');
      equal(boxes.length, 1);
      boxes[0].checked = true;
      const name = sheet.querySelector('input[name="name"]');
      name.value = 'Allein';
      name.dispatchEvent(new Event('input', { bubbles: true }));
      const id = sheet.querySelector('input[name="stopId"]');
      id.value = 'de:99001:100';
      id.dispatchEvent(new Event('input', { bubbles: true }));
      sheet.querySelector('button[type="submit"]').click();
      await until(() => calls.go.length || mock.log.some((e) => e.method === 'POST' && e.path.endsWith('/commutes')));
      const post = mock.log.filter((e) => e.method === 'POST' && e.path.endsWith('/commutes')).at(-1);
      deepEqual(post.body.personIds, [only]);
      equal(post.query.zone ?? new URLSearchParams(post.query).get('zone'), 'Europe/Berlin');
      await tick(50);
      const created = mock.state.transit.commutes.find((c) => c.name === 'Allein');
      deepEqual(created.personIds, [only]);
    } finally {
      dispose();
    }
  },
  async 'fix round 1: one person unticked saves [] and the detail GET and PUT carry the household zone'(env) {
    needDom();
    const { ctx, view, mock, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      mock.persons.splice(1);
      await routes[':id'](ctx);
      const get = mock.log.filter((e) => e.method === 'GET' && e.path.endsWith('/commutes/1')).at(-1);
      equal(get.query.zone ?? new URLSearchParams(get.query).get('zone'), 'Europe/Berlin');
      const box = view.querySelector('input[name="personIds"]');
      ok(box.checked, 'p1 rides commute 1');
      box.checked = false;
      box.dispatchEvent(new Event('change', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await until(() => mock.log.some((e) => e.method === 'PUT'));
      const put = mock.log.filter((e) => e.method === 'PUT').at(-1);
      deepEqual(put.body.personIds, []);
      equal(put.query.zone ?? new URLSearchParams(put.query).get('zone'), 'Europe/Berlin');
      ok(personIdsOf(view) !== null);
    } finally {
      dispose();
    }
  },
  async 'fix round 1: failed persons show a warning on detail and list, never "Haushalt" for riders'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      ctx.data.persons = async () => { const e = new Error('busy'); e.kind = 'busy'; throw e; };
      await routes[':id'](ctx);
      ok(view.querySelector('.transit-persons-failed'), 'warning in the persons field');
      equal(view.querySelectorAll('input[name="personIds"]').length, 0);
      equal(personIdsOf(view), null);
      ok(view.querySelector('.transit-summary').textContent.includes('Personen nicht geladen'), view.querySelector('.transit-summary').textContent);
      await routes[''](ctx);
      const row = view.querySelector('.transit-row[data-id="1"]');
      ok(row.textContent.includes('Personen nicht geladen'), row.textContent);
    } finally {
      dispose();
    }
  },
  async 'fix round 1: on a narrow viewport the live preview comes before the form groups'(env) {
    needDom();
    const { ctx, view, dispose } = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](ctx);
      const preview = view.querySelector('.transit-preview');
      const general = view.querySelector('input[name="name"]');
      const wide = window.matchMedia('(min-width: 1024px)').matches;
      const before = Boolean(preview.compareDocumentPosition(general) & Node.DOCUMENT_POSITION_FOLLOWING);
      equal(before, !wide, `preview before the general group on ${wide ? 'wide' : 'narrow'} viewports only`);
      ok(preview.closest(wide ? '.transit-preview-side' : '.transit-preview-top'));
    } finally {
      dispose();
    }
  },
};
