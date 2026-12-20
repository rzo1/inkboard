// Unit tests of the section "Müllabfuhr" (waste). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes, tabOf } from '../sections/waste.js';
import {
  buildAgenda, groupByWeek, isoWeek, mondayOf, relativeDay, typeLabel, shortName, typeOptions, subscriptionState,
  insecureBasicAuth, urlProblem, intervalChoices, subscriptionBody, testBody, keywordProblem, duplicateRule, cleanRules,
  changedTypes, samplePickups, errorLabel, localized,
} from '../sections/waste/model.js';
import install, { classify, DEFAULT_RULES } from '../mock/waste.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';
import { formatDate } from '../core/format.js';

const tEcho = (key, p) => (p ? `${key}:${JSON.stringify(p)}` : key);
const types = [
  { id: 'residual', name: { de: 'Restmüll', en: 'Residual waste' }, shortName: { de: 'Rest', en: 'Residual' }, hidden: false, customLabel: null },
  { id: 'paper', name: { de: 'Papier', en: 'Paper' }, shortName: { de: 'Papier', en: 'Paper' }, hidden: false, customLabel: 'Blaue Tonne' },
  { id: 'glass', name: { de: 'Glas', en: 'Glass' }, shortName: { de: 'Glas', en: 'Glass' }, hidden: true, customLabel: null },
  { id: 'bulky', name: { de: 'Sperrmüll', en: 'Bulky waste' }, shortName: { de: 'Sperr', en: 'Bulky' }, hidden: false, customLabel: null },
  { id: 'other', name: { de: 'Sonstiges', en: 'Other' }, shortName: { de: 'Sonst.', en: 'Other' }, hidden: false, customLabel: null },
];

/** A mock backend with only this section's endpoints, and the shared API client on top of it. */
async function mockApi(params = '') {
  const mock = await createUiMock({ loadExtensions: false, params: new URLSearchParams(params) });
  install(mock);
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {}, createObjectURL: () => 'blob:x' });
  return { mock, api };
}

/** A page context double for DOM tests: renders into a detached view, records navigation. */
function fakeCtx({ mock, api }, o = {}) {
  const view = document.createElement('div');
  document.body.append(view);
  const controller = new AbortController();
  const cleanups = [];
  const guards = [];
  const calls = { go: [], back: [], rerender: 0, titles: [], errors: [] };
  const ctx = {
    view, signal: controller.signal, lang: o.lang ?? 'de', t: tEcho, tn: (key, n, p) => tEcho(key, { n, ...(p ?? {}) }), api, mock,
    timeZone: 'Europe/Berlin', now: () => mock.now(), query: new URLSearchParams(o.query ?? ''), params: o.params ?? {},
    section: { id: 'waste', titleKey: 'nav.waste', icon: 'recycle' },
    data: { persons: () => api.listPersons(), targets: () => api.listTargets() },
    fmt: {
      date: (v, style) => formatDate(v, { lang: 'de', style }), time: String, dateTime: String, relative: String, weekday: String,
      weekdays: String, number: String, percent: String, today: () => '2026-12-19',
    },
    href: (id, ...sub) => `#/${[id, ...sub].join('/')}`,
    page: () => {
      const body = document.createElement('div');
      view.replaceChildren(body);
      return body;
    },
    setTitle: (x) => calls.titles.push(x),
    onCleanup: (fn) => cleanups.push(fn),
    guard: (fn) => {
      guards.push(fn);
      return () => {};
    },
    go: async (hh) => calls.go.push(hh),
    back: async (hh) => calls.back.push(hh),
    rerender: async () => {
      calls.rerender += 1;
    },
    current: () => ctx,
    handleError: (e) => calls.errors.push(e),
  };
  const dispose = () => {
    controller.abort();
    while (cleanups.length) cleanups.pop()();
    view.remove();
    for (const el of document.querySelectorAll('.ui-savebar, .ui-toasts, dialog.ui-sheet')) el.remove();
  };
  return { ctx, calls, view, dispose, dirty: () => guards.some((g) => g()) };
}

const settle = (ms = 40) => new Promise((r) => setTimeout(r, ms));
async function waitFor(fn, ms = 2000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const v = fn();
    if (v) return v;
    await settle(20);
  }
  throw new Error('timed out waiting');
}
const input = (el, value) => {
  el.value = value;
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
};
const openDialog = () => document.querySelector('dialog.ui-sheet[open]');

export const tests = {
  'routes: tabs page, the subscriptions alias, a new and an existing subscription'() {
    for (const p of ['', 'subscriptions', 'subscriptions/new', 'subscriptions/:id']) equal(typeof routes[p], 'function', p);
    equal(tabOf(new URLSearchParams('')), 'dates');
    equal(tabOf(new URLSearchParams('tab=rules')), 'rules');
    equal(tabOf(new URLSearchParams('tab=subscriptions')), 'subscriptions');
    equal(tabOf(new URLSearchParams('tab=x')), 'dates');
    equal(tabOf(new URLSearchParams(''), ['subscriptions']), 'subscriptions');
  },

  'type names: own label first, built-in name in the UI language, short form for narrow widgets'() {
    equal(typeLabel(types, 'paper', 'de'), 'Blaue Tonne');
    equal(typeLabel(types, 'residual', 'en'), 'Residual waste');
    equal(typeLabel(types, 'unknown', 'de'), 'unknown');
    equal(shortName(types[0], 'de'), 'Rest');
    equal(shortName(types[1], 'de'), 'Blaue Tonne');
    equal(localized({ de: 'Glas' }, 'en'), 'Glas');
    deepEqual(typeOptions(types, 'de', { withOther: false }).map((o) => o.value), ['residual', 'paper', 'glass', 'bulky']);
    equal(typeOptions(types, 'de').find((o) => o.value === 'glass').hidden, true);
  },

  'agenda: upcoming items become one-off dates when an entry explains them; the rest stays, past ones apart'() {
    const upcoming = { today: '2026-12-19', days: [
      { date: '2026-12-22', items: [{ type: 'residual', label: 'Restmüll' }, { type: 'bulky', label: 'Sperrmüll' }] },
      { date: '2026-12-30', items: [{ type: 'other', label: 'Wertstoffhof' }, { type: 'other', label: 'Elektroschrott' }] },
    ] };
    const entries = [
      { id: '1', date: '2026-12-22', type: 'bulky', note: 'Regal' },
      { id: '2', date: '2026-12-30', type: 'other', note: 'Elektroschrott' },
      { id: '3', date: '2027-01-05', type: 'glass', note: null },
      { id: '4', date: '2026-11-01', type: 'bulky', note: 'Sofa' },
      { id: '5', date: '2027-06-01', type: 'bulky', note: null },
    ];
    const { items, past } = buildAgenda({ upcoming, entries, types, today: '2026-12-19', lang: 'de' });
    deepEqual(items.map((i) => `${i.date} ${i.label} ${i.source}${i.entry ? `#${i.entry.id}` : ''}${i.hidden ? ' hidden' : ''}`), [
      '2026-12-22 Restmüll subscription',
      '2026-12-22 Sperrmüll manual#1',
      '2026-12-30 Elektroschrott manual#2',
      '2026-12-30 Wertstoffhof subscription',
      '2027-01-05 Glas manual#3 hidden',
      '2027-06-01 Sperrmüll manual#5',
    ]);
    deepEqual(past.map((i) => i.entry.id), ['4']);
  },

  'weeks: ISO weeks Monday to Sunday, this/next week, week numbers across the new year'() {
    equal(mondayOf('2026-12-19'), '2026-12-14');
    equal(mondayOf('2026-12-21'), '2026-12-21');
    equal(isoWeek('2026-12-28'), 53);
    equal(isoWeek('2027-01-04'), 1);
    equal(isoWeek('2021-01-03'), 53);
    const items = ['2026-12-19', '2026-12-22', '2026-12-29', '2027-01-04'].map((date) => ({ date }));
    const weeks = groupByWeek(items, '2026-12-19');
    deepEqual(weeks.map((w) => `${w.kind} ${w.week} ${w.monday}-${w.sunday} ${w.items.length}`), [
      'this 51 2026-12-14-2026-12-20 1', 'next 52 2026-12-21-2026-12-27 1', 'later 53 2026-12-28-2027-01-03 1', 'later 1 2027-01-04-2027-01-10 1',
    ]);
    equal(relativeDay('2026-12-19', '2026-12-19'), 'today');
    equal(relativeDay('2026-12-20', '2026-12-19'), 'tomorrow');
    equal(relativeDay('2026-12-21', '2026-12-19'), null);
  },

  'subscriptions: state, error text, insecure sign-in, URL schemes, interval choices'() {
    equal(subscriptionState({ enabled: false, status: { failing: true } }), 'off');
    equal(subscriptionState({ enabled: true, status: {} }), 'pending');
    equal(subscriptionState({ enabled: true, status: { lastAttempt: 'x', failing: true } }), 'failing');
    equal(subscriptionState({ enabled: true, status: { lastAttempt: 'x', failing: false } }), 'ok');
    equal(errorLabel({ lastErrorText: { de: 'Server antwortet nicht' }, lastErrorCode: 'TIMEOUT' }, 'en'), 'Server antwortet nicht');
    equal(errorLabel({ lastErrorCode: 'TIMEOUT' }, 'de'), 'TIMEOUT');
    ok(insecureBasicAuth('http://x', 'u', false));
    ok(insecureBasicAuth('HTTP://x', '', true));
    ok(!insecureBasicAuth('https://x', 'u', true));
    ok(!insecureBasicAuth('http://x', ' ', false));
    equal(urlProblem(''), 'required');
    equal(urlProblem('ftp://x'), 'scheme');
    equal(urlProblem('webcal://abfall.example/a.ics'), null);
    equal(urlProblem('https://a b'), 'scheme');
    deepEqual(intervalChoices(24), [1, 3, 6, 12, 24, 48, 72, 168]);
    deepEqual(intervalChoices(5), [1, 3, 5, 6, 12, 24, 48, 72, 168]);
  },

  'subscription payloads: password only when typed, null to remove; the test uses the stored one by id'() {
    const v = { name: ' Kalender ', url: ' https://a.example/x.ics ', username: ' ', password: '', refreshHours: '12', enabled: true };
    deepEqual(subscriptionBody(v, false), { name: 'Kalender', url: 'https://a.example/x.ics', username: null, refreshHours: 12, enabled: true });
    equal(subscriptionBody(v, true).password, null);
    equal(subscriptionBody({ ...v, password: 'pw' }, false).password, 'pw');
    equal(subscriptionBody({ ...v, clearPassword: true }, false).password, null);
    const stored = { id: 7, hasPassword: true };
    deepEqual(testBody({ url: 'https://a', username: 'u', password: '' }, stored), { url: 'https://a', username: 'u', subscriptionId: '7' });
    deepEqual(testBody({ url: 'https://a', username: 'u', password: '', clearPassword: true }, stored), { url: 'https://a', username: 'u' });
    deepEqual(testBody({ url: 'https://a', username: '', password: 'x' }, stored), { url: 'https://a', username: null, password: 'x' });
    equal(samplePickups({ next: [1, 2, 3, 4, 5, 6, 7] }).length, 5);
  },

  'rules: keyword checks like the server, duplicates, cleaning, changed type settings'() {
    equal(keywordProblem(''), 'required');
    equal(keywordProblem('–!'), 'noLetter');
    equal(keywordProblem('a\nb'), 'lineBreak');
    equal(keywordProblem('x'.repeat(61)), 'tooLong');
    equal(keywordProblem('Bio'), null);
    const rules = [{ keyword: 'Bio', type: 'organic' }, { keyword: 'Rest', type: 'residual' }];
    ok(duplicateRule(rules, ' bio ', 'organic'));
    ok(!duplicateRule(rules, 'bio', 'paper'));
    ok(!duplicateRule(rules, 'Bio', 'organic', 0));
    deepEqual(cleanRules([{ keyword: ' Glas ', type: 'glass' }, { keyword: '  ', type: 'paper' }]), [{ keyword: 'Glas', type: 'glass' }]);
    deepEqual(changedTypes(types, {
      residual: { label: '', hidden: false }, paper: { label: 'Blaue Tonne', hidden: true }, glass: { label: ' Flaschen ', hidden: true },
    }), [{ id: 'paper', label: 'Blaue Tonne', hidden: true }, { id: 'glass', label: 'Flaschen', hidden: true }]);
  },

  async 'mock: same shapes as the server, classification by keyword, one owner per endpoint, fresh is empty'() {
    const { mock, api } = await mockApi();
    equal(mock.ownerOf('GET', '/api/admin/waste/upcoming'), undefined, 'no owner outside the section loader');
    deepEqual(classify('Rest- und Biomüll', DEFAULT_RULES), ['residual', 'organic']);
    deepEqual(classify('Wertstoffhof geöffnet', DEFAULT_RULES), ['other']);
    const up = await api.request('GET', '/api/admin/waste/upcoming', { query: { days: 30, locale: 'en' } });
    equal(up.today, '2026-12-19');
    ok(up.days.length > 3);
    ok(up.days.every((d) => d.items.every((i) => i.type !== 'glass')), 'hidden types left out');
    ok(up.days.some((d) => d.items.some((i) => i.label === 'Blaue Tonne')), 'own label');
    const subs = await api.request('GET', '/api/admin/waste/subscriptions');
    equal(subs.length, 2);
    ok(subs.every((s) => !('password' in s)));
    ok(subs[0].nextRefresh);
    const e = await api.request('POST', '/api/admin/waste/entries', { body: { date: '2026-12-31', type: 'other', note: null } }).catch((x) => x);
    equal(e.kind, 'validation');
    ok('note' in e.fields);
    const fresh = await mockApi('fresh=1');
    deepEqual(await fresh.api.request('GET', '/api/admin/waste/subscriptions'), []);
    deepEqual(await fresh.api.request('GET', '/api/admin/waste/entries'), []);
    const all = await createUiMock({ params: new URLSearchParams() });
    equal(all.ownerOf('GET', '/api/admin/waste/upcoming'), 'waste');
    equal(all.ownerOf('PUT', '/api/admin/waste/rules'), 'waste');
    // the endpoint belongs to the waste module (edited in Einstellungen › Erweitert, one owner per endpoint)
    equal(all.ownerOf('GET', '/api/admin/waste/settings'), 'waste');
  },

  async 'DOM: Termine groups by week, one-off dates edit and delete with undo, past dates collapsed'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const m = await mockApi();
    const f = fakeCtx(m);
    try {
      await routes[''](f.ctx);
      const view = f.view;
      ok(view.querySelector('.waste-tabs a[aria-current="page"]#waste-tab-dates'), 'Termine tab current');
      const weeks = [...view.querySelectorAll('.waste-week h2')].map((x) => x.textContent);
      equal(weeks[0], 'waste.week.next');
      ok(weeks.some((w) => w.startsWith('waste.week.range')), weeks.join('|'));
      const manual = view.querySelector('[data-key="e:11"]');
      ok(manual, 'one-off date in the list');
      ok(manual.textContent.includes('waste.source.manual'));
      equal(view.querySelectorAll('.waste-past .waste-item').length, 1);
      ok(view.textContent.includes('Europe/Berlin'), 'time zone shown');
      // delete with undo
      manual.parentElement.querySelector('.waste-item-action').click();
      await waitFor(() => !view.querySelector('[data-key="e:11"]'));
      equal(m.mock.state.waste.entries.some((e) => e.id === '11'), false);
      const undo = await waitFor(() => document.querySelector('.ui-toast .ui-toast-action'));
      undo.click();
      await waitFor(() => m.mock.state.waste.entries.some((e) => e.note === 'Altes Regal und Matratze'));
      await waitFor(() => [...view.querySelectorAll('.waste-item')].some((x) => x.textContent.includes('Altes Regal')));
    } finally {
      f.dispose();
    }
  },

  async 'DOM: the one-off date sheet adds a date; "other" needs a name'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const m = await mockApi();
    const f = fakeCtx(m);
    try {
      await routes[''](f.ctx);
      f.view.querySelector('#waste-add-inline').click();
      const dialog = await waitFor(openDialog);
      ok(dialog.classList.contains('waste-sheet'));
      const form = dialog.querySelector('form');
      input(form.elements.date, '2027-01-15');
      input(form.elements.type, 'other');
      input(form.elements.note, '');
      form.requestSubmit();
      await settle();
      ok(openDialog(), 'stays open');
      equal(form.elements.note.getAttribute('aria-invalid'), 'true');
      input(form.elements.note, 'Laubsammlung');
      form.requestSubmit();
      await waitFor(() => !openDialog());
      ok(m.mock.state.waste.entries.some((e) => e.date === '2027-01-15' && e.note === 'Laubsammlung'));
    } finally {
      f.dispose();
    }
  },

  async 'DOM: Abo lists the subscriptions with state; the detail tests the address and shows the first 5 pickups'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const m = await mockApi();
    const f = fakeCtx(m, { query: 'tab=subscriptions' });
    try {
      await routes[''](f.ctx);
      const rows = [...f.view.querySelectorAll('.waste-sub-row')];
      equal(rows.length, 2);
      equal(rows[0].getAttribute('href'), '#/waste/subscriptions/1');
      ok(rows[1].textContent.includes('waste.sub.state.failing'));
      f.dispose();

      const g = fakeCtx(m, { params: { id: '1' } });
      await routes['subscriptions/:id'](g.ctx);
      deepEqual(g.calls.titles, ['Abfallkalender Musterstadt']);
      const form = g.view.querySelector('form.waste-sub-form');
      equal(form.elements.url.value, 'https://abfall.example/ical/musterstadt.ics?bezirk=7');
      equal(form.elements.refreshHours.value, '24');
      ok(!g.view.querySelector('details.waste-auth').open, 'sign-in collapsed');
      g.view.querySelector('#waste-test').click();
      await waitFor(() => g.view.querySelector('.waste-test-ok'));
      equal(g.view.querySelectorAll('.waste-test-out .ui-row').length, 5);
      ok(!/\bnull\b/.test(g.view.textContent), 'no "null" text from an empty slot');
      // http:// with a user name warns
      input(form.elements.url, 'http://abfall.example/x.ics');
      input(form.elements.username, 'haushalt');
      ok(!g.view.querySelector('.waste-warn').hidden);
      g.dispose();
    } finally {
      f.dispose();
    }
  },

  async 'DOM: a failing test names the reason; saving a new subscription posts it and goes back to the list'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const m = await mockApi();
    const f = fakeCtx(m);
    try {
      await routes['subscriptions/new'](f.ctx);
      ok(!/\bnull\b/.test(f.view.textContent), 'no "null" text on the new page');
      const form = f.view.querySelector('form.waste-sub-form');
      input(form.elements.name, 'Testkalender');
      input(form.elements.url, 'https://gruen.example/timeout.ics');
      f.view.querySelector('#waste-test').click();
      const fail = await waitFor(() => f.view.querySelector('.waste-test-out .waste-test-fail'));
      ok(fail.textContent.includes('Server antwortet nicht'));
      ok(f.dirty(), 'the save bar guards the input');
      document.querySelector('.ui-savebar .is-primary').click();
      await waitFor(() => f.calls.back.length);
      equal(f.calls.back[0], '#/waste?tab=subscriptions');
      ok(m.mock.state.waste.subscriptions.some((s) => s.name === 'Testkalender'));
    } finally {
      f.dispose();
    }
  },

  async 'DOM: Regeln: hide a type and remove a rule, one save; a concurrent change loads the current rules'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const m = await mockApi();
    const f = fakeCtx(m, { query: 'tab=rules' });
    try {
      await routes[''](f.ctx);
      const form = f.view.querySelector('form.waste-rules-form');
      const show = form.elements['show:residual'];
      ok(show.checked);
      show.click();
      ok(f.dirty());
      const before = m.mock.state.waste.rules.rules.length;
      f.view.querySelector('[data-rule="0"]').parentElement.querySelector('.waste-item-action').click();
      equal(JSON.parse(form.elements.rules.value).length, before - 1);
      document.querySelector('.ui-savebar .is-primary').click();
      await waitFor(() => !f.dirty());
      equal(m.mock.state.waste.types.find((t) => t.id === 'residual').hidden, true);
      equal(m.mock.state.waste.rules.rules.length, before - 1);

      // another window saves meanwhile: the save shows the current version and a message
      await m.api.request('PUT', '/api/admin/waste/rules', { body: { revision: m.mock.state.waste.rules.revision, rules: [{ keyword: 'Tonne', type: 'residual' }] } });
      f.view.querySelector('[data-rule="0"]').parentElement.querySelector('.waste-item-action').click();
      document.querySelector('.ui-savebar .is-primary').click();
      await waitFor(() => form.querySelector('.ui-form-alert'));
      deepEqual(JSON.parse(form.elements.rules.value), [{ keyword: 'Tonne', type: 'residual' }]);
      ok(!f.dirty());
    } finally {
      f.dispose();
    }
  },

  async 'DOM: rename a type in a sheet; discarding restores the name'() {
    if (typeof document === 'undefined') return skip('needs a DOM');
    const m = await mockApi();
    const f = fakeCtx(m, { query: 'tab=rules' });
    try {
      await routes[''](f.ctx);
      const btn = f.view.querySelector('[data-type="packaging"]');
      btn.click();
      const dialog = await waitFor(openDialog);
      input(dialog.querySelector('input[name="label"]'), 'Gelbe Tonne');
      dialog.querySelector('form').requestSubmit();
      await waitFor(() => !openDialog());
      ok(btn.textContent.includes('Gelbe Tonne'));
      ok(f.dirty());
      document.querySelector('.ui-savebar .is-plain').click();
      ok(!btn.textContent.includes('Gelbe Tonne'));
      ok(btn.textContent.includes('Gelber Sack'));
      ok(!f.dirty());
    } finally {
      f.dispose();
    }
  },
};
