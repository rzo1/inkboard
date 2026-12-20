// Unit tests of the section "Kalender" (calendar). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/calendar.js';
import {
  subscriptionState, failureText, insecureBasicAuth, effectiveTone, subscriptionBody, testBody, testOutcome, refreshKey,
  refreshKind, sortSubscriptions, ownerOf, nextEvents, FAILURE_CODES, originOf, sameOrigin, needsPasswordAgain, urlHasCredentials,
  serverFieldMessage,
} from '../sections/calendar/model.js';
import { createUiMock } from '../core/mock.js';
import installCalendarMock from '../mock/calendar.js';
import { createApi } from '../../lib/api.js';
import { configure } from '../components/base.js';
import * as fmt from '../core/format.js';

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const needDom = () => {
  if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
};

/** The mock backend with only the calendar section installed, and a request helper that sends the CSRF header. */
async function calendarMock(params = '') {
  const mock = await createUiMock({ loadExtensions: false, params: new URLSearchParams(params) });
  installCalendarMock(mock);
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
  Object.assign(de, JSON.parse(await env.readText('ui/messages/calendar.de.json')));
  const t = (k, p = {}) => (de[k] ?? k).replace(/\{(\w+)\}/g, (_, n) => (p[n] ?? ''));
  const tn = (k, n, p = {}) => t(`${k}.${n === 1 ? 'one' : 'other'}`, { n, ...p });
  configure({ i18n: { t, tn, has: (k) => k in de, lang: 'de', locale: 'de-DE' }, now: () => new Date('2026-12-19T06:42:00Z') });
  const { mock } = await calendarMock(mockParams);
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
  const view = document.createElement('div');
  view.dataset.section = 'calendar';
  document.body.append(view);
  const cleanups = [];
  const controller = new AbortController();
  const o = { lang: 'de', timeZone: 'Europe/Berlin' };
  const calls = { go: [], rerender: 0, titles: [] };
  const ctx = {
    t, tn, lang: 'de', api, mock, params, signal: controller.signal, view, section: { id: 'calendar', titleKey: 'nav.calendar' },
    now: () => mock.now(), timeZone: 'Europe/Berlin',
    data: { persons: async () => mock.persons },
    fmt: {
      date: (v, style = 'short') => fmt.formatDate(v, { ...o, style }), time: (v) => fmt.formatTime(v, o), dateTime: (v) => fmt.formatDateTime(v, o),
      relative: (v) => fmt.formatRelative(v, mock.now(), o), number: (v) => fmt.formatNumber(v, { lang: 'de' }), today: () => fmt.isoDay(mock.now(), 'Europe/Berlin'),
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
  };
  return { ctx, view, calls, mock, dispose };
}

const sub = (o = {}) => ({ id: '1', name: 'X', kind: 'ics', enabled: true, status: { lastAttempt: '2026-12-19T06:00:00Z', failing: false, problemCount: 0 }, ...o });

export const tests = {
  // adversary round 2 (calendar), carried over at integration: the hint must not say that LAN servers are blocked
  // (UrlGuardPolicy.DEFAULT allows private IPv4), and the time zone refusal of PUT /settings has a localized reason
  async 'adversary r2: BLOCKED_URL hint does not claim LAN addresses are blocked; time zone refusal is mapped'() {
    const load = async (lang) => {
      const url = new URL(`../messages/calendar.${lang}.json`, import.meta.url);
      if (typeof window === 'undefined') {
        const { readFile } = await import('node:fs/promises');
        return JSON.parse(await readFile(url, 'utf8'));
      }
      return (await fetch(url)).json();
    };
    const [de, en] = await Promise.all([load('de'), load('en')]);
    ok(!/eigenen Netz/.test(de['calendar.hint.BLOCKED_URL']), de['calendar.hint.BLOCKED_URL']);
    ok(!/local network/i.test(en['calendar.hint.BLOCKED_URL']), en['calendar.hint.BLOCKED_URL']);
    ok(serverFieldMessage('must be a time zone id such as Europe/Berlin'));
  },

  'the section has a list and a detail page'() {
    equal(typeof routes[''], 'function');
    equal(typeof routes[':id'], 'function');
  },

  'subscriptionState: disabled, never, failing, problems, ok'() {
    equal(subscriptionState(sub({ enabled: false })), 'disabled');
    equal(subscriptionState(sub({ status: {} })), 'never');
    equal(subscriptionState(sub({ status: { lastAttempt: 'x', failing: true } })), 'failing');
    equal(subscriptionState(sub({ status: { lastAttempt: 'x', problemCount: 2 } })), 'problems');
    equal(subscriptionState(sub()), 'ok');
    equal(subscriptionState(null), 'disabled');
  },

  'failureText: server text in the UI language, then the code, then the technical message'() {
    const t = (k) => `T:${k}`;
    equal(failureText({ lastErrorText: { de: 'Weg', en: 'Gone' }, lastErrorCode: 'NOT_FOUND' }, 'en', t), 'Gone');
    equal(failureText({ lastErrorText: { de: 'Weg' } }, 'en', t), 'Weg');
    equal(failureText({ lastErrorCode: 'TIMEOUT' }, 'de', t), 'T:calendar.failure.TIMEOUT');
    equal(failureText({ lastErrorCode: 'WHAT', lastError: 'boom' }, 'de', t), 'boom');
    equal(failureText({}, 'de', t), 'T:calendar.failure.INTERNAL');
  },

  'insecureBasicAuth: only http:// together with a user or a password'() {
    ok(insecureBasicAuth('http://x.org/a.ics', 'anna', false));
    ok(insecureBasicAuth(' HTTP://x.org/a.ics', '', true));
    ok(!insecureBasicAuth('http://x.org/a.ics', '', false));
    ok(!insecureBasicAuth('https://x.org/a.ics', 'anna', true));
    ok(!insecureBasicAuth('webcal://x.org/a.ics', 'anna', true), 'webcal becomes https');
  },

  'effectiveTone mirrors the server: explicit tone, color luminance capped at 11, default 5'() {
    equal(effectiveTone(3, '#ffffff'), 3);
    equal(effectiveTone(0, null), 0);
    equal(effectiveTone(null, null), 5);
    equal(effectiveTone(null, '#000000'), 0);
    equal(effectiveTone(null, '#ffffff'), 11);
    equal(effectiveTone(null, '#8a8a8a'), 8);
    equal(effectiveTone('', 'nope'), 5);
  },

  'subscriptionBody: password only when typed, null on create or when removing'() {
    const base = { name: ' Fam ', kind: 'caldav', url: ' https://x.org/c/ ', username: ' ', ownerPersonId: '', grayTone: '', refreshMinutes: '45', enabled: 'true', password: '', clearPassword: 'false' };
    const update = subscriptionBody(base);
    deepEqual(update, { name: 'Fam', kind: 'caldav', url: 'https://x.org/c/', username: null, ownerPersonId: null, grayTone: null, refreshMinutes: 45, enabled: true });
    ok(!('password' in update), 'an empty password keeps the stored one');
    equal(subscriptionBody({ ...base, clearPassword: 'true' }).password, null);
    equal(subscriptionBody({ ...base, password: 'geheim' }).password, 'geheim');
    equal(subscriptionBody({ ...base, password: 'geheim', clearPassword: 'true' }).password, 'geheim', 'a typed password wins');
    equal(subscriptionBody({ name: 'a', kind: 'ics', url: 'u' }, { create: true }).password, null);
    equal(subscriptionBody({ ...base, grayTone: '0', ownerPersonId: '7', enabled: 'false' }).grayTone, 0);
    equal(subscriptionBody({ ...base, ownerPersonId: '7' }).ownerPersonId, '7');
    equal(subscriptionBody({ ...base, enabled: 'false' }).enabled, false);
    equal(subscriptionBody({ ...base, refreshMinutes: '' }).refreshMinutes, 30);
    deepEqual(Object.keys(subscriptionBody({ name: 'a' })), ['name'], 'only the given keys');
  },

  'testBody: typed password, else the stored one by id unless removal is ticked'() {
    const v = { kind: 'caldav', url: ' https://x.org/c/ ', username: 'anna', password: '', clearPassword: 'false' };
    deepEqual(testBody(v, { id: '4', hasPassword: true }), { kind: 'caldav', url: 'https://x.org/c/', username: 'anna', subscriptionId: '4' });
    deepEqual(testBody({ ...v, password: 'pw' }, { id: '4', hasPassword: true }), { kind: 'caldav', url: 'https://x.org/c/', username: 'anna', password: 'pw' });
    ok(!('subscriptionId' in testBody({ ...v, clearPassword: 'true' }, { id: '4', hasPassword: true })));
    ok(!('subscriptionId' in testBody(v, { id: '4', hasPassword: false })));
    ok(!('subscriptionId' in testBody(v, null)));
    equal(testBody({ ...v, username: '  ' }, null).username, null);
  },

  'testOutcome: ok, the HTTP 501/405 hint with "use as ICS", and per-code hints'() {
    const okR = testOutcome({ ok: true, code: 'OK', eventCount: 17, problemCount: 0 }, 'ics');
    equal(okR.ok, true);
    equal(okR.params.count, 17);
    equal(okR.hintKey, null);
    equal(testOutcome({ ok: true, eventCount: 3, problemCount: 2 }, 'ics').hintKey, 'calendar.test.okProblems');
    const r501 = testOutcome({ ok: false, code: 'NOT_CALDAV', httpStatus: 501, message: 'REPORT refused' }, 'caldav');
    equal(r501.textKey, 'calendar.failure.NOT_CALDAV');
    equal(r501.hintKey, 'calendar.hint.notCaldavStatus');
    equal(r501.params.status, 501);
    equal(r501.suggestIcs, true);
    equal(r501.detail, 'REPORT refused');
    equal(testOutcome({ ok: false, code: 'NOT_CALDAV', httpStatus: 405 }, 'caldav').suggestIcs, true);
    equal(testOutcome({ ok: false, code: 'NOT_CALDAV', httpStatus: 501 }, 'ics').suggestIcs, false);
    // round 1: a REPORT answered with a plain file (HTTP 200, CalDavClient) is the ".ics entered as CalDAV" case too;
    // 200 is no error status and is not shown
    const plain = testOutcome({ ok: false, code: 'NOT_CALDAV', httpStatus: 200 }, 'caldav');
    equal(plain.hintKey, 'calendar.hint.notCaldavFile');
    equal(plain.suggestIcs, true);
    equal(plain.params.status, 0);
    equal(testOutcome({ ok: false, code: 'NOT_CALDAV', httpStatus: 200 }, 'ics').suggestIcs, false);
    equal(testOutcome({ ok: false, code: 'NOT_CALDAV', httpStatus: null }, 'caldav').hintKey, 'calendar.hint.NOT_CALDAV');
    equal(testOutcome({ ok: false, code: 'UNAUTHORIZED', httpStatus: 401 }, 'caldav').hintKey, 'calendar.hint.UNAUTHORIZED');
    const unknown = testOutcome({ ok: false, code: 'SOMETHING' }, 'ics');
    equal(unknown.textKey, 'calendar.failure.INTERNAL');
    equal(unknown.hintKey, null);
    equal(testOutcome({ ok: false, code: 'INTERNAL' }, 'ics').hintKey, null);
  },

  async 'every failure code and every hint has a message in de and en'(env) {
    for (const lang of ['de', 'en']) {
      const m = JSON.parse(await env.readText(`ui/messages/calendar.${lang}.json`));
      for (const code of FAILURE_CODES) {
        ok(m[`calendar.failure.${code}`], `${lang}: calendar.failure.${code}`);
        if (code !== 'INTERNAL' && code !== 'INTERRUPTED') ok(m[`calendar.hint.${code}`], `${lang}: calendar.hint.${code}`);
      }
      ok(m['calendar.hint.notCaldavStatus'].includes('{status}'), `${lang}: 501 hint names the status`);
      for (const s of ['ok', 'problems', 'failing', 'never', 'disabled']) ok(m[`calendar.state.${s}`], `${lang}: state ${s}`);
      for (const r of ['updated', 'unchanged', 'failed', 'busy', 'skipped']) ok(m[refreshKey(r)], `${lang}: ${refreshKey(r)}`);
    }
  },

  'origin rule: like Subscription.sameOrigin, a URL on another server needs the password typed again'() {
    equal(originOf('webcal://Cal.Example.org/a.ics'), 'https://cal.example.org:443');
    equal(originOf('http://x.org:8080/a'), 'http://x.org:8080');
    equal(originOf('nope'), null);
    equal(originOf('ftp://x.org/a'), null);
    ok(sameOrigin('https://x.org/a', 'https://X.org:443/b'));
    ok(!sameOrigin('https://x.org/a', 'http://x.org/a'), 'scheme counts');
    ok(!sameOrigin('https://x.org/a', 'https://y.org/a'));
    ok(!sameOrigin('https://x.org/a', 'https://x.org:8443/a'), 'port counts');
    const stored = { url: 'https://mail.example.org/SOGo/dav/anna/Calendar/personal/', hasPassword: true };
    const v = { url: 'https://cal.example.org/team/basic.ics', password: '', clearPassword: 'false' };
    ok(needsPasswordAgain(stored, v));
    ok(!needsPasswordAgain(stored, { ...v, password: 'neu' }), 'typed again');
    ok(!needsPasswordAgain(stored, { ...v, clearPassword: 'true' }), 'removed');
    ok(!needsPasswordAgain(stored, { ...v, url: 'https://mail.example.org/other/' }), 'same server');
    ok(!needsPasswordAgain({ ...stored, hasPassword: false }, v), 'nothing stored');
    ok(!needsPasswordAgain(null, v), 'new calendar');
    ok(!needsPasswordAgain(stored, { ...v, url: 'kaputt' }), 'an unreadable URL is left to the URL check');
  },

  'URLs with user:password@ are recognized'() {
    ok(urlHasCredentials('https://anna:secret@calendar.example.org/a.ics'));
    ok(urlHasCredentials(' webcal://anna@calendar.example.org/a.ics'));
    ok(!urlHasCredentials('https://calendar.example.org/a.ics?mail=anna@example.org'), 'an @ in the query is fine');
    ok(!urlHasCredentials('https://calendar.example.org/u/anna@example.org/a.ics'), 'an @ in the path is fine');
    ok(!urlHasCredentials(''));
  },

  async 'every field sentence of the calendar API maps to a message in de and en'(env) {
    const sentences = [
      'enter the password again (the server of the URL changed)', 'must not contain a user name or password; use the credential fields',
      'must be an http, https or webcal URL', 'not a valid URL', 'has no valid host name', 'must not contain control characters',
      'must not contain control characters or line breaks', 'contains an invalid character', 'must not contain bidirectional control characters',
      "must not contain ':'", 'must be caldav or ics', 'no such person', 'must be a person id or null', 'unknown_person', 'must be a whole number',
      'must be a number', 'must be a string', 'required', 'must have at most 2048 characters', 'must have at most 200 characters and must not contain \':\'',
      'must be between 5 and 1440',
    ];
    for (const lang of ['de', 'en']) {
      const m = JSON.parse(await env.readText(`ui/messages/calendar.${lang}.json`));
      for (const text of sentences) {
        const r = serverFieldMessage(text);
        ok(r, `mapped: ${text}`);
        ok(m[r.key], `${lang}: ${r.key}`);
        for (const p of Object.keys(r.params ?? {})) ok(m[r.key].includes(`{${p}}`), `${lang}: ${r.key} uses {${p}}`);
      }
      ok(m['calendar.test.ok.one'] && m['calendar.test.ok.other'] && !m['calendar.test.ok'], `${lang}: test result has plural forms`);
      ok(m['calendar.hint.notCaldavFile'], `${lang}: hint for a file answered to a REPORT`);
    }
    deepEqual(serverFieldMessage('must be between 5 and 1440'), { key: 'calendar.error.range', params: { min: 5, max: 1440 } });
    deepEqual(serverFieldMessage('must have at most 100 characters'), { key: 'calendar.error.tooLong', params: { max: 100 } });
    equal(serverFieldMessage('something new'), null);
  },

  async 'mock: the origin rule, user:pw@ URLs, the derived tone and the HTTP 200 NOT_CALDAV case match the server'() {
    const { call } = await calendarMock();
    let r = await call('PUT', '/api/admin/calendar/subscriptions/2', { url: 'https://cal.example.org/team/basic.ics' });
    equal(r.status, 400);
    equal(r.json.fields.password, 'enter the password again (the server of the URL changed)');
    r = await call('PUT', '/api/admin/calendar/subscriptions/2', { url: 'https://mail.example.org/SOGo/dav/anna/Calendar/other/' });
    equal(r.status, 200, 'same server keeps the password');
    r = await call('PUT', '/api/admin/calendar/subscriptions/2', { url: 'https://cal.example.org/team/basic.ics', password: 'neu' });
    equal(r.status, 200, 'typed again');
    r = await call('PUT', '/api/admin/calendar/subscriptions/1', { url: 'https://anna:secret@calendar.example.org/a.ics' });
    equal(r.status, 400);
    equal(r.json.fields.url, 'must not contain a user name or password; use the credential fields');
    r = await call('PUT', '/api/admin/calendar/subscriptions/1', { color: '#ffffff', grayTone: null });
    equal(r.json.tone, effectiveTone(null, '#ffffff'));
    equal(r.json.tone, 11);
    r = await call('POST', '/api/admin/calendar/subscriptions', { name: 'N', kind: 'ics', url: 'https://x.org/a.ics', ownerPersonId: 'p1', password: null });
    equal(r.status, 201);
    r = await call('POST', '/api/admin/calendar/test', { kind: 'caldav', url: 'https://cal.example.org/export/plan.ical' });
    equal(r.json.code, 'NOT_CALDAV');
    equal(r.json.httpStatus, 200);
  },

  'refresh results map to messages and toast kinds'() {
    equal(refreshKey('FAILED'), 'calendar.refresh.failed');
    equal(refreshKey('weird'), 'calendar.refresh.updated');
    equal(refreshKind('failed'), 'error');
    equal(refreshKind('busy'), 'info');
    equal(refreshKind('updated'), 'success');
  },

  'sorting, owner lookup and next events'() {
    deepEqual(sortSubscriptions([{ name: 'c' }, { name: 'Ä' }, { name: 'b' }], 'de').map((s) => s.name), ['Ä', 'b', 'c']);
    const persons = [{ id: '1', name: 'Anna' }];
    equal(ownerOf({ ownerPersonId: '1' }, persons).name, 'Anna');
    equal(ownerOf({ ownerPersonId: null }, persons), null);
    equal(ownerOf({ ownerPersonId: '9' }, persons), null);
    const ev = nextEvents([
      { title: 'b', allDay: false, start: '2026-12-20T09:00:00+01:00' },
      { title: 'a', allDay: true, start: '2026-12-20' },
      { title: 'c', allDay: false, start: '2026-12-19T18:00:00+01:00' },
      { title: 'd', allDay: false, start: '2026-12-20T08:00:00+01:00' },
    ], 3);
    deepEqual(ev.map((e) => e.title), ['c', 'a', 'd']);
  },

  async 'mock: list, create, update keeps the password unless changed, test 501, refresh, delete, settings'() {
    const { call } = await calendarMock();
    let r = await call('GET', '/api/admin/calendar/subscriptions');
    equal(r.status, 200);
    equal(r.json.length, 4);
    ok(r.json.every((s) => !('password' in s)), 'no password in the list');
    r = await call('POST', '/api/admin/calendar/subscriptions', { name: '', kind: 'ics', url: 'nope' });
    equal(r.status, 400);
    ok(r.json.fields.name && r.json.fields.url);
    r = await call('POST', '/api/admin/calendar/subscriptions', { name: 'Neu', kind: 'ics', url: 'webcal://cal.example.org/a.ics', password: null, ownerPersonId: 'p2' });
    equal(r.status, 201);
    equal(r.json.url, 'https://cal.example.org/a.ics');
    const id = r.json.id;
    r = await call('PUT', `/api/admin/calendar/subscriptions/2`, { name: 'Anna Büro' });
    equal(r.json.hasPassword, true, 'PUT without password keeps it');
    r = await call('PUT', `/api/admin/calendar/subscriptions/2`, { password: null });
    equal(r.json.hasPassword, false);
    r = await call('POST', '/api/admin/calendar/test', { kind: 'caldav', url: 'https://cal.example.org/x/basic.ics' });
    equal(r.json.code, 'NOT_CALDAV');
    equal(r.json.httpStatus, 501);
    r = await call('POST', '/api/admin/calendar/test', { kind: 'ics', url: 'https://cal.example.org/x/basic.ics' });
    equal(r.json.ok, true);
    r = await call('POST', '/api/admin/calendar/subscriptions/3/refresh');
    equal(r.json.result, 'failed');
    r = await call('POST', '/api/admin/calendar/subscriptions/4/refresh');
    equal(r.json.result, 'skipped');
    r = await call('POST', `/api/admin/calendar/subscriptions/${id}/refresh`);
    equal(r.json.result, 'updated');
    ok(r.json.subscription.status.lastSuccess);
    r = await call('GET', '/api/admin/calendar/events?days=14&subscriptions=1');
    ok(r.json.events.length > 0 && r.json.events.every((e) => e.subscriptionId === '1'));
    r = await call('PUT', '/api/admin/calendar/settings', { timezone: 'Mars/Base' });
    equal(r.status, 400);
    r = await call('PUT', '/api/admin/calendar/settings', { timezone: 'Europe/Vienna' });
    equal(r.json.timezone, 'Europe/Vienna');
    r = await call('DELETE', `/api/admin/calendar/subscriptions/${id}`);
    equal(r.status, 204);
    r = await call('GET', `/api/admin/calendar/subscriptions/${id}`);
    equal(r.status, 404);
  },

  async 'mock: ?fresh=1 is empty; mutations need the CSRF header'() {
    const { mock, call } = await calendarMock('fresh=1');
    equal((await call('GET', '/api/admin/calendar/subscriptions')).json.length, 0);
    const r = await mock.fetch('/api/admin/calendar/subscriptions', { method: 'POST', headers: {}, body: JSON.stringify({ name: 'a', kind: 'ics', url: 'https://x.org/a.ics' }) });
    equal(r.status, 403);
  },

  async 'DOM: the list shows every calendar with owner marker, state chip and the amber card'(env) {
    needDom();
    const f = await fakeCtx(env);
    try {
      await routes[''](f.ctx);
      const rows = [...f.view.querySelectorAll('.calendar-row')];
      equal(rows.length, 4);
      equal(rows[0].querySelector('.ui-row-title').textContent, 'Anna Arbeit');
      ok(rows[0].querySelector('.ui-person'), 'person marker');
      equal(rows[0].getAttribute('href'), '#/calendar/2');
      equal(f.view.querySelector('[data-id="3"] .calendar-state').dataset.state, 'failing');
      ok(f.view.querySelector('.calendar-alert').textContent.includes('Ben Schule'));
      ok(f.view.querySelector('#calendar-timezone').textContent.includes('Europe/Berlin'));
    } finally {
      f.dispose();
    }
  },

  async 'DOM: user strings are text, never markup'(env) {
    needDom();
    const f = await fakeCtx(env);
    try {
      f.mock.state.calendar.subscriptions[0].name = '<img src=x onerror=alert(1)>';
      await routes[''](f.ctx);
      ok(!f.view.querySelector('img'), 'no element from a name');
      ok(f.view.textContent.includes('<img src=x onerror=alert(1)>'));
    } finally {
      f.dispose();
    }
  },

  async 'DOM: detail saves only the changed form, keeps the password and shows the test result inline'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '2' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const form = f.view.querySelector('form.calendar-form');
      ok(form, 'form rendered');
      equal(form.querySelector('input[name=password]').value, '');
      equal(form.querySelector('input[name=ownerPersonId]:checked').value, 'p1');
      equal(form.querySelector('input[name=grayTone]:checked').value, '2');
      // test with the stored password: the request names the subscription, never a password
      form.querySelector('[data-test]').click();
      await tick(30);
      ok(form.querySelector('.calendar-test-ok'), 'ok result inline');
      const testReq = f.mock.log.filter((e) => e.path === '/api/admin/calendar/test').pop();
      equal(testReq.body.subscriptionId, '2');
      ok(!('password' in testReq.body));
      // change the name and save through the save bar
      const name = form.querySelector('input[name=name]');
      name.value = 'Anna Büro';
      name.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(30);
      const put = f.mock.log.filter((e) => e.method === 'PUT').pop();
      equal(put.body.name, 'Anna Büro');
      ok(!('password' in put.body), 'the stored password is kept');
      equal(put.body.ownerPersonId, 'p1');
      equal(f.mock.state.calendar.subscriptions.find((s) => s.id === '2').hasPassword, true);
      ok(!document.querySelector('.ui-savebar.is-visible'), 'clean after save');
      equal(f.calls.titles.pop(), 'Anna Büro');
    } finally {
      f.dispose();
    }
  },

  async 'DOM: a CalDAV test answered with HTTP 501 shows the hint and switches to ICS'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '2' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const form = f.view.querySelector('form.calendar-form');
      const url = form.querySelector('input[name=url]');
      url.value = 'https://cal.example.org/team/basic.ics';
      url.dispatchEvent(new Event('input', { bubbles: true }));
      form.querySelector('[data-test]').click();
      await tick(30);
      const fail = form.querySelector('.calendar-test-fail');
      ok(fail && fail.textContent.includes('HTTP 501'), fail?.textContent);
      const testReq = f.mock.log.filter((e) => e.path === '/api/admin/calendar/test').pop();
      ok(testReq.body.subscriptionId === '2', 'same id; the server only uses the stored password for the same origin');
      form.querySelector('[data-use-ics]').click();
      equal(form.querySelector('input[name=kind]:checked').value, 'ics');
      ok(document.querySelector('.ui-savebar.is-visible'), 'the kind change is an unsaved change');
    } finally {
      f.dispose();
    }
  },

  async 'DOM: removing the stored password sends null; the http:// warning follows the fields'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '2' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const form = f.view.querySelector('form.calendar-form');
      const warn = form.querySelector('.calendar-insecure');
      equal(warn.hidden, true);
      const url = form.querySelector('input[name=url]');
      url.value = 'http://mail.example.org/SOGo/dav/anna/Calendar/personal/';
      url.dispatchEvent(new Event('input', { bubbles: true }));
      equal(warn.hidden, false, 'user + stored password over http');
      const clear = form.querySelector('input[name=clearPassword]');
      clear.checked = true;
      clear.dispatchEvent(new Event('change', { bubbles: true }));
      const user = form.querySelector('input[name=username]');
      user.value = '';
      user.dispatchEvent(new Event('input', { bubbles: true }));
      equal(warn.hidden, true, 'no credentials left');
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(30);
      const put = f.mock.log.filter((e) => e.method === 'PUT').pop();
      equal(put.body.password, null);
      equal(put.body.username, null);
    } finally {
      f.dispose();
    }
  },

  async 'DOM: a missing subscription shows a not-found state'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '999' } });
    try {
      await routes[':id'](f.ctx);
      ok(f.view.querySelector('.ui-empty'), 'not found state');
    } finally {
      f.dispose();
    }
  },
  // ---- adversary (round 1): the server's field problems must reach the user, not only "Dieser Wert ist ungültig."
  async 'DOM adversary: a URL to another server without re-typing the stored password tells the user to type it again'(env) {
    needDom();
    const { ApiError } = await import('../../lib/api.js');
    const f = await fakeCtx(env, { params: { id: '2' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const real = f.ctx.api.request.bind(f.ctx.api);
      // what the real server (SubscriptionService.update) answers when the origin changes and the password is kept
      f.ctx.api.request = async (method, path, o) => {
        if (method === 'PUT' && path.includes('/subscriptions/')) {
          throw new ApiError({ kind: 'validation', status: 400, code: 'validation_failed', message: 'The request is not valid',
            fields: { password: 'enter the password again (the server of the URL changed)' } });
        }
        return real(method, path, o);
      };
      const form = f.view.querySelector('form.calendar-form');
      const url = form.querySelector('input[name=url]');
      url.value = 'https://cal.example.org/team/basic.ics';
      url.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(40);
      const err = form.querySelector('.ui-error');
      ok(err, 'an error is shown');
      ok(!/Dieser Wert ist ungültig/.test(err.textContent), `only the generic text is shown: "${err.textContent}"`);
    } finally {
      f.dispose();
    }
  },

  async 'DOM adversary: a URL with user:password@ says why it is refused'(env) {
    needDom();
    const { ApiError } = await import('../../lib/api.js');
    const f = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const real = f.ctx.api.request.bind(f.ctx.api);
      f.ctx.api.request = async (method, path, o) => {
        if (method === 'PUT' && path.includes('/subscriptions/')) {
          throw new ApiError({ kind: 'validation', status: 400, code: 'validation_failed', message: 'The request is not valid',
            fields: { url: 'must not contain a user name or password; use the credential fields' } });
        }
        return real(method, path, o);
      };
      const form = f.view.querySelector('form.calendar-form');
      const url = form.querySelector('input[name=url]');
      url.value = 'https://anna:secret@calendar.example.org/family/basic.ics';
      url.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(40);
      const err = form.querySelector('.ui-error');
      ok(err, 'an error is shown');
      ok(!/Dieser Wert ist ungültig/.test(err.textContent), `only the generic text is shown: "${err.textContent}"`);
    } finally {
      f.dispose();
    }
  },

  // ---- round 1 fixes
  async 'DOM: a server field sentence that the client does not check itself is shown in German, not as the generic text'(env) {
    needDom();
    const { ApiError } = await import('../../lib/api.js');
    const f = await fakeCtx(env, { params: { id: '2' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const real = f.ctx.api.request.bind(f.ctx.api);
      f.ctx.api.request = async (method, path, o) => {
        if (method === 'PUT') {
          throw new ApiError({ kind: 'validation', status: 400, code: 'validation_failed', message: 'The request is not valid',
            fields: { password: 'enter the password again (the server of the URL changed)', refreshMinutes: 'must be between 5 and 1440' } });
        }
        return real(method, path, o);
      };
      const form = f.view.querySelector('form.calendar-form');
      const name = form.querySelector('input[name=name]');
      name.value = 'Anna Büro';
      name.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(40);
      const pw = form.querySelector('input[name=password]');
      equal(pw.getAttribute('aria-invalid'), 'true');
      const err = pw.closest('.ui-field').querySelector('.ui-error');
      ok(err.textContent.includes('erneut eingeben'), err.textContent);
      ok(form.querySelector('details.calendar-auth').open, 'the collapsed sign-in opens');
      equal(document.activeElement, pw, 'focus on the password');
      const ref = form.querySelector('input[name=refreshMinutes]').closest('.ui-field').querySelector('.ui-error');
      ok(ref.textContent.includes('5 bis 1440'), ref.textContent);
      ok(document.querySelector('.ui-savebar.is-visible'), 'still unsaved');
    } finally {
      f.dispose();
    }
  },

  async 'DOM: against the mock, a URL on another server is refused with the reason (client check) and saves once the password is typed'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '2' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const form = f.view.querySelector('form.calendar-form');
      const url = form.querySelector('input[name=url]');
      url.value = 'https://cal.example.org/team/plan.ics';
      url.dispatchEvent(new Event('input', { bubbles: true }));
      const puts = () => f.mock.log.filter((e) => e.method === 'PUT').length;
      const before = puts();
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(40);
      equal(puts(), before, 'not sent: the reason is known before');
      ok(form.querySelector('details.calendar-auth').open);
      const pw = form.querySelector('input[name=password]');
      ok(pw.closest('.ui-field').querySelector('.ui-error').textContent.includes('anderen Server'));
      pw.value = 'app-passwort';
      pw.dispatchEvent(new Event('input', { bubbles: true }));
      ok(!pw.closest('.ui-field').querySelector('.ui-error'), 'the error goes once typed');
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(40);
      equal(puts(), before + 1);
      equal(f.mock.state.calendar.subscriptions.find((s) => s.id === '2').url, 'https://cal.example.org/team/plan.ics');
    } finally {
      f.dispose();
    }
  },

  async 'DOM: the add sheet stays open and shows the server reason under the field'(env) {
    needDom();
    const { ApiError } = await import('../../lib/api.js');
    const f = await fakeCtx(env);
    try {
      await routes[''](f.ctx);
      const real = f.ctx.api.request.bind(f.ctx.api);
      f.ctx.api.request = async (method, path, o) => {
        if (method === 'POST' && path.endsWith('/subscriptions')) {
          throw new ApiError({ kind: 'validation', status: 400, code: 'validation_failed', message: 'The request is not valid',
            fields: { url: 'has no valid host name' } });
        }
        return real(method, path, o);
      };
      f.view.querySelector('.calendar-add-row').click();
      await tick(30);
      const dialog = document.querySelector('dialog.ui-sheet[open]');
      ok(dialog, 'sheet open');
      const form = dialog.querySelector('form');
      form.querySelector('input[name=url]').value = 'https://calendar.example.org/a.ics';
      form.querySelector('input[name=name]').value = 'Neu';
      form.requestSubmit();
      await tick(40);
      ok(dialog.open, 'still open');
      const err = form.querySelector('input[name=url]').closest('.ui-field').querySelector('.ui-error');
      ok(err && err.textContent.includes('Servernamen'), err?.textContent);
      // and the user:pw@ address is explained before anything is sent
      form.querySelector('input[name=url]').value = 'https://anna:pw@calendar.example.org/a.ics';
      form.requestSubmit();
      await tick(20);
      ok(form.querySelector('input[name=url]').closest('.ui-field').querySelector('.ui-error').textContent.includes('Anmeldung'));
    } finally {
      f.dispose();
    }
  },

  async 'DOM: "Gespeichertes Passwort entfernen" appears after the first password is saved'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const form = f.view.querySelector('form.calendar-form');
      const clear = () => form.querySelector('input[name=clearPassword]');
      ok(!clear() || clear().closest('[hidden]'), 'nothing stored: no remove box');
      const pw = form.querySelector('input[name=password]');
      pw.value = 'geheim';
      pw.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(40);
      equal(f.mock.state.calendar.subscriptions.find((s) => s.id === '1').hasPassword, true);
      ok(clear() && !clear().closest('[hidden]'), 'the remove box is offered now');
      clear().checked = true;
      clear().dispatchEvent(new Event('change', { bubbles: true }));
      document.querySelector('.ui-savebar.is-visible .is-primary').click();
      await tick(40);
      equal(f.mock.state.calendar.subscriptions.find((s) => s.id === '1').hasPassword, false);
      ok(clear().closest('[hidden]'), 'hidden again');
    } finally {
      f.dispose();
    }
  },

  async 'DOM: focus stays on "Jetzt abrufen" after the status card is replaced'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const btn = f.view.querySelector('#calendar-refresh');
      btn.focus();
      btn.click();
      await tick(60);
      const now = f.view.querySelector('#calendar-refresh');
      ok(now && now !== btn, 'the card was rendered again');
      equal(document.activeElement, now);
    } finally {
      f.dispose();
    }
  },

  async 'DOM: the connection test result is pluralized; a file answered to a REPORT offers ICS without "(HTTP 200)"'(env) {
    needDom();
    const f = await fakeCtx(env, { params: { id: '1' } });
    try {
      await routes[':id'](f.ctx);
      await tick(20);
      const real = f.ctx.api.request.bind(f.ctx.api);
      let answer = { ok: true, code: 'OK', eventCount: 1, problemCount: 0, httpStatus: 200, message: null, problems: [] };
      f.ctx.api.request = async (method, path, o) => (path.endsWith('/test') ? answer : real(method, path, o));
      const form = f.view.querySelector('form.calendar-form');
      form.querySelector('[data-test]').click();
      await tick(30);
      equal(form.querySelector('.calendar-test-title').textContent, 'Verbindung in Ordnung: 1 Termin im Zeitraum.');
      answer = { ok: false, code: 'NOT_CALDAV', eventCount: 0, problemCount: 0, httpStatus: 200, message: 'HTTP 200 but no multistatus', problems: [] };
      const caldav = form.querySelector('input[name=kind][value=caldav]');
      caldav.checked = true;
      caldav.dispatchEvent(new Event('change', { bubbles: true }));
      form.querySelector('[data-test]').click();
      await tick(30);
      const fail = form.querySelector('.calendar-test-fail');
      ok(fail, 'failure shown');
      ok(!fail.querySelector('.calendar-test-title').textContent.includes('HTTP 200'), fail.textContent);
      ok(fail.querySelector('[data-use-ics]'), 'offers "Als ICS-Adresse verwenden"');
    } finally {
      f.dispose();
    }
  },
};
