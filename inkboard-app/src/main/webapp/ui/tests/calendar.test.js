// Unit tests of the section "Kalender" (calendar). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/calendar.js';
import {
  subscriptionState, failureText, insecureBasicAuth, effectiveTone, subscriptionBody, testBody, testOutcome, refreshKey,
  refreshKind, sortSubscriptions, ownerOf, nextEvents, FAILURE_CODES,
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
    const plain = testOutcome({ ok: false, code: 'NOT_CALDAV', httpStatus: 200 }, 'caldav');
    equal(plain.hintKey, 'calendar.hint.NOT_CALDAV');
    equal(plain.suggestIcs, false);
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
};
