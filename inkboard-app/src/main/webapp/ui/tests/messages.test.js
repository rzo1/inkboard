// Unit tests of the section "Nachrichten" (messages). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/messages.js';
import {
  addTag, buildPayload, controlName, filterMessages, messageState, parseTags, previewBody, scheduleSummary,
  serverProblemKey, serverProblems, tagProblem, tagSuggestions, allTags, sortMessages, formatTags,
} from '../sections/messages/model.js';
import install, { activeAt } from '../mock/messages.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';
import { formatDate, formatWeekdays } from '../core/format.js';

const fmtDe = {
  date: (v, style) => formatDate(v, { lang: 'de', style }),
  weekdays: (codes) => formatWeekdays(codes, { lang: 'de', everyDay: 'täglich' }),
};
const tEcho = (key, p) => (p ? `${key}:${JSON.stringify(p)}` : key);
const doc = (text) => ({ version: 1, paragraphs: [{ runs: [{ text }] }] });
const persons = [{ id: 'p1', name: 'Anna' }, { id: 'p2', name: 'Ben' }];

const baseValues = () => ({
  title: '  Guten Morgen ', enabled: true, tags: 'Morgen, gruss', addressees: ['p2', 'gone'], scheduled: false,
  from: '', until: '', days: [], start: '', end: '', content: doc('Hallo'),
});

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
  const calls = { go: [], back: [], rerender: 0, titles: [] };
  const ctx = {
    view, signal: controller.signal, lang: 'de', t: tEcho, tn: tEcho, api, mock,
    timeZone: 'Europe/Berlin', now: () => mock.now(), query: new URLSearchParams(o.query ?? ''), params: o.params ?? {},
    section: { id: 'messages', titleKey: 'nav.messages', icon: 'chat-heart' },
    data: { persons: () => api.listPersons(), targets: () => api.listTargets() },
    fmt: { ...fmtDe, time: String, dateTime: String, relative: String, weekday: String, number: String, percent: String, today: () => '2026-12-19' },
    href: (id, ...sub) => `#/${[id, ...sub].join('/')}`,
    page: () => {
      const body = document.createElement('div');
      view.replaceChildren(body);
      return body;
    },
    setTitle: (x) => calls.titles.push(x),
    onCleanup: (fn) => cleanups.push(fn),
    guard: () => () => {},
    go: async (hh) => calls.go.push(hh),
    back: async (hh) => calls.back.push(hh),
    rerender: async () => {
      calls.rerender += 1;
    },
    current: () => ctx,
    handleError: (e) => {
      throw e;
    },
  };
  const dispose = () => {
    controller.abort();
    while (cleanups.length) cleanups.pop()();
    view.remove();
    for (const el of document.querySelectorAll('.ui-savebar, .ui-toasts')) el.remove();
  };
  return { ctx, calls, view, dispose };
}

const settle = (ms = 30) => new Promise((r) => setTimeout(r, ms));

export const tests = {
  'routes: the list, a new message and a detail page'() {
    equal(typeof routes[''], 'function');
    equal(typeof routes.new, 'function');
    equal(typeof routes[':id'], 'function');
  },

  'tags: parsed like the server stores them (trimmed, lower case, no duplicates) and checked'() {
    deepEqual(parseTags(' Morgen, gruss ,, morgen,  Guten   Tag '), ['morgen', 'gruss', 'guten tag']);
    equal(formatTags(['a', 'b']), 'a, b');
    equal(addTag('a, b', 'c'), 'a, b, c');
    equal(addTag('a, c', 'c'), 'a, c');
    equal(tagProblem(['ok', 'mit-strich', 'unter_strich', 'zahl 1']), null);
    equal(tagProblem(['#hash']).code, 'chars');
    equal(tagProblem(['x'.repeat(31)]).code, 'length');
    equal(tagProblem(Array.from({ length: 11 }, (_, i) => `t${i}`)).code, 'count');
    deepEqual(tagSuggestions(['abend', 'morgen', 'gruss'], ['morgen']), ['abend', 'gruss']);
  },

  'schedule summary: weekdays, time window with 24:00, date range, in the UI language'() {
    equal(scheduleSummary(null, { fmt: fmtDe, t: tEcho }), 'messages.schedule.always');
    equal(scheduleSummary({ days: [], start: null, end: null, from: null, until: null }, { fmt: fmtDe, t: tEcho }), 'messages.schedule.always');
    equal(scheduleSummary({ days: ['MON', 'TUE', 'WED', 'THU', 'FRI'], start: '20:00', end: '24:00', from: '2026-12-01', until: '2026-12-24' }, { fmt: fmtDe, t: tEcho }),
      'Mo–Fr · 20:00–24:00 · 01.12.2026 – 24.12.2026');
    equal(scheduleSummary({ days: [], from: '2026-12-24', until: null }, { fmt: fmtDe, t: tEcho }), 'messages.schedule.fromDate:{"date":"24.12.2026"}');
    equal(scheduleSummary({ days: [], from: null, until: '2026-12-24' }, { fmt: fmtDe, t: tEcho }), 'messages.schedule.untilDate:{"date":"24.12.2026"}');
    equal(scheduleSummary({ days: [], from: '2026-12-24', until: '2026-12-24' }, { fmt: fmtDe, t: tEcho }), '24.12.2026');
  },

  'payload: trimmed title, normalized tags, addressees of the household only, no schedule when switched off'() {
    const { body, problems } = buildPayload(baseValues(), persons, 3);
    deepEqual(problems, {});
    equal(body.title, 'Guten Morgen');
    deepEqual(body.tags, ['morgen', 'gruss']);
    deepEqual(body.addressees, ['p2']);
    equal(body.schedule, null);
    equal(body.version, 3);
    equal(body.content.paragraphs[0].runs[0].text, 'Hallo');
    equal(buildPayload(baseValues(), persons, null).body.version, undefined);
  },

  'payload: schedule with an overnight window ending at 24:00, and the cross-field problems'() {
    const v = { ...baseValues(), scheduled: true, days: ['FRI', 'SAT'], start: '20:00', end: '24:00' };
    const { body, problems } = buildPayload(v, persons, null);
    deepEqual(problems, {});
    deepEqual(body.schedule, { from: null, until: null, days: ['FRI', 'SAT'], start: '20:00', end: '24:00' });
    deepEqual(buildPayload({ ...v, end: '' }, persons, null).problems, { end: 'messages.schedule.problem.both' });
    deepEqual(buildPayload({ ...v, end: '20:00' }, persons, null).problems, { end: 'messages.schedule.problem.same' });
    deepEqual(buildPayload({ ...v, start: '', end: '', from: '2026-12-24', until: '2026-12-01' }, persons, null).problems, { until: 'messages.schedule.problem.order' });
    // switched on but nothing restricted: the message is shown always
    equal(buildPayload({ ...v, days: [], start: '', end: '' }, persons, null).body.schedule, null);
  },

  'payload: title, text and tag problems are found before the request'() {
    deepEqual(Object.keys(buildPayload({ ...baseValues(), title: ' ' }, persons, null).problems), ['title']);
    equal(buildPayload({ ...baseValues(), title: 'x'.repeat(101) }, persons, null).problems.title, 'messages.problem.titleTooLong');
    equal(buildPayload({ ...baseValues(), title: '🎉'.repeat(100) }, persons, null).problems.title, undefined, 'code points, not UTF-16 units');
    equal(buildPayload({ ...baseValues(), content: doc('   ') }, persons, null).problems.content, 'messages.problem.contentRequired');
    equal(buildPayload({ ...baseValues(), content: doc('x'.repeat(2001)) }, persons, null).problems.content, 'messages.problem.contentTooLong');
    equal(buildPayload({ ...baseValues(), tags: 'gut, #böse' }, persons, null).problems.tags, 'messages.problem.tags.chars');
  },

  'server problems: field paths map to the form controls and to explaining texts'() {
    equal(controlName('schedule.start'), 'start');
    equal(controlName('content.paragraphs[0]'), 'content');
    equal(controlName('schedule'), 'from');
    equal(controlName('version'), null);
    equal(serverProblemKey('title', 'at most 100 characters'), 'messages.problem.titleTooLong');
    equal(serverProblemKey('schedule.until', 'must not be before from'), 'messages.schedule.problem.order');
    equal(serverProblemKey('schedule.end', 'start and end only together'), 'messages.schedule.problem.both');
    equal(serverProblemKey('schedule.start', '24:00 is only allowed as an end'), 'messages.schedule.problem.time');
    equal(serverProblemKey('content', 'content: must contain visible text'), 'messages.problem.contentRequired');
    equal(serverProblemKey('version', 'required'), null);
    const list = serverProblems({ fields: { title: 'required', 'schedule.end': 'must differ from start', zzz: 'odd' } });
    deepEqual(list.map((x) => [x.name, x.key]), [['title', 'messages.problem.titleRequired'], ['end', 'messages.schedule.problem.same'], [null, null]]);
  },

  'preview body: preset sizes, or the full page of a target (12 columns, its rows, at most 40)'() {
    const content = doc('Hi');
    deepEqual(previewBody({ content, lang: 'en', addressees: ['p1'], size: 'small' }),
      { content: { version: 1, paragraphs: [{ runs: [{ text: 'Hi' }] }] }, locale: 'en-GB', addressees: ['p1'], w: 4, h: 2 });
    const targets = [{ id: 't1', grid: { rows: 16 } }, { id: 't2', grid: { rows: 90 } }];
    const b = previewBody({ content, lang: 'de', addressees: [], size: 'target:t1', targets });
    deepEqual([b.targetId, b.w, b.h, b.locale], ['t1', 12, 16, 'de-DE']);
    equal(previewBody({ content, lang: 'de', size: 'target:t2', targets }).h, 40);
    deepEqual([previewBody({ content, lang: 'de', size: 'target:gone', targets }).w], [6]);
  },

  'list helpers: state, filters by state and tag, sorted titles'() {
    const list = [
      { id: '1', title: 'b', enabled: true, activeNow: true, tags: ['x'] },
      { id: '2', title: 'A', enabled: true, activeNow: false, tags: [] },
      { id: '3', title: 'c', enabled: false, activeNow: false, tags: ['x', 'y'] },
    ];
    deepEqual(list.map(messageState), ['active', 'waiting', 'off']);
    deepEqual(filterMessages(list, 'active').map((m) => m.id), ['1']);
    deepEqual(filterMessages(list, 'off').map((m) => m.id), ['3']);
    deepEqual(filterMessages(list, 'tag:x').map((m) => m.id), ['1', '3']);
    deepEqual(filterMessages(list, 'all').map((m) => m.id), ['1', '2', '3']);
    deepEqual(sortMessages(list, 'de').map((m) => m.title), ['A', 'b', 'c']);
    deepEqual(allTags(list, 'de'), ['x', 'y']);
  },

  'mock schedule: time windows, 24:00 as end, overnight windows belong to their start day'() {
    const zone = 'Europe/Berlin';
    const at = (iso) => new Date(iso);
    const morning = { start: '06:00', end: '09:00', days: [] };
    ok(activeAt(morning, at('2026-12-19T07:42:00+01:00'), zone));
    ok(!activeAt(morning, at('2026-12-19T09:00:00+01:00'), zone));
    const night = { start: '20:00', end: '24:00', days: ['SAT'] };
    ok(activeAt(night, at('2026-12-19T23:59:00+01:00'), zone));
    ok(!activeAt(night, at('2026-12-20T00:00:00+01:00'), zone));
    const overnight = { start: '22:00', end: '06:00', days: ['FRI'] };
    ok(activeAt(overnight, at('2026-12-19T05:00:00+01:00'), zone), 'Saturday 05:00 belongs to the window of Friday');
    ok(!activeAt(overnight, at('2026-12-20T05:00:00+01:00'), zone));
    ok(!activeAt({ from: '2026-12-24', until: null, days: [] }, at('2026-12-19T12:00:00+01:00'), zone));
    ok(activeAt(null, at('2026-12-19T12:00:00+01:00'), zone));
  },

  async 'mock API: list, create, update with version, conflict, toggle, validation, delete'() {
    const { api, mock } = await mockApi();
    const list = await api.request('GET', '/api/admin/messages', { query: { zone: 'Europe/Berlin' } });
    equal(list.length, 5);
    ok(list.find((m) => m.title === 'Guten Morgen').activeNow, 'the morning message shows at 07:42');
    equal(mock.state.messages.items.length, 5);
    const created = await api.request('POST', '/api/admin/messages', { body: { title: 'Neu', enabled: true, tags: ['Test'], addressees: ['p1'], schedule: null, content: doc('Hallo') } });
    equal(created.version, 0);
    deepEqual(created.tags, ['test']);
    const updated = await api.request('PUT', `/api/admin/messages/${created.id}`, { body: { title: 'Neu 2', enabled: true, tags: created.tags, addressees: created.addressees, schedule: null, content: created.content, version: 0 } });
    equal(updated.version, 1);
    let err = null;
    try {
      await api.request('PUT', `/api/admin/messages/${created.id}`, { body: { title: 'x', content: doc('x'), version: 0 } });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'conflict');
    equal(err.current.title, 'Neu 2');
    try {
      await api.request('POST', '/api/admin/messages', { body: { title: '', content: doc(' '), schedule: { start: '08:00', end: null } } });
    } catch (e) {
      err = e;
    }
    equal(err.kind, 'validation');
    deepEqual(Object.keys(err.fields).sort(), ['content', 'schedule.end', 'title']);
    const toggled = await api.request('PATCH', `/api/admin/messages/${created.id}`, { body: { enabled: false } });
    equal(toggled.enabled, false);
    equal(toggled.activeNow, false);
    deepEqual(await api.request('GET', '/api/admin/messages/tags'), ['abend', 'feiertag', 'gruss', 'morgen', 'test']);
    await api.request('DELETE', `/api/admin/messages/${created.id}`);
    equal((await api.request('GET', '/api/admin/messages')).length, 5);
  },

  async 'mock API: an empty installation has no messages'() {
    const { api } = await mockApi('fresh=1');
    deepEqual(await api.request('GET', '/api/admin/messages'), []);
  },

  async 'DOM: the list shows every message with its schedule, state and a switch that saves at once'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const backend = await mockApi();
    const { ctx, view, dispose } = fakeCtx(backend);
    try {
      await routes[''](ctx);
      const items = [...view.querySelectorAll('.messages-item')];
      equal(items.length, 5);
      const titles = items.map((li) => li.querySelector('.messages-title').textContent);
      deepEqual(titles, ['Danke fürs Kochen', 'Gute Nacht', 'Guten Morgen', 'Viel Erfolg, Ben', 'Weihnachten']);
      const night = items[1];
      equal(night.querySelector('.messages-sub').textContent, 'Fr, Sa · 20:00–24:00');
      equal(night.querySelector('.messages-link').getAttribute('href'), '#/messages/m5');
      ok(night.querySelectorAll('.messages-person').length === 2, 'both addressees with their marker');
      const off = items[0];
      ok(off.classList.contains('is-off'));
      const sw = off.querySelector('input[role="switch"]');
      ok(!sw.checked);
      sw.checked = true;
      sw.dispatchEvent(new Event('change', { bubbles: true }));
      await settle();
      ok(backend.mock.state.messages.items.find((m) => m.id === 'm3').enabled, 'PATCH saved');
      const again = view.querySelector('li[data-id="m3"]');
      ok(!again.classList.contains('is-off'), 'the row shows the new state');
      // filter chips: only the messages showing now (the one just switched on has no schedule: it shows now)
      view.querySelector('.ui-chip.is-filter[data-value="active"]').click();
      const visible = [...view.querySelectorAll('.messages-item')].filter((li) => !li.hidden).map((li) => li.dataset.id);
      deepEqual(visible, ['m3', 'm1']);
      view.querySelector('.ui-chip.is-filter[data-value="tag:abend"]').click();
      deepEqual([...view.querySelectorAll('.messages-item')].filter((li) => !li.hidden).map((li) => li.dataset.id), ['m5']);
    } finally {
      dispose();
    }
  },

  async 'DOM: the detail keeps the existing rich editor (themed toolbar, 44 px buttons) and saves through the save bar'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const backend = await mockApi();
    const { ctx, view, calls, dispose } = fakeCtx(backend, { params: { id: 'm5' } });
    try {
      await routes[':id'](ctx);
      deepEqual(calls.titles, ['Gute Nacht']);
      const toolbar = view.querySelector('.rt-toolbar');
      ok(toolbar, 'the rich editor toolbar');
      equal(toolbar.getAttribute('role'), 'toolbar');
      ok(toolbar.querySelector('button[data-command="bold"] svg'), 'bold uses the sprite icon');
      equal(toolbar.querySelector('button[data-command="size"][data-value="XL"]').textContent, 'XL');
      equal(view.querySelector('.rt-area').textContent.trim().startsWith('Gute Nacht'), true);
      // schedule: switch on, the end shows 24:00 in the own time field
      const end = view.querySelector('input[name="end"]');
      equal(end.value, '24:00');
      ok(view.querySelector('input[name="scheduled"]').checked);
      // addressees: Anna and Ben checked
      deepEqual([...view.querySelectorAll('input[name="addressees"]:checked')].map((b) => b.value), ['p1', 'p2']);
      // change the title and save via the save bar
      const title = view.querySelector('input[name="title"]');
      title.value = 'Gute Nacht, ihr zwei';
      title.dispatchEvent(new Event('input', { bubbles: true }));
      const bar = document.querySelector('.ui-savebar');
      ok(bar.classList.contains('is-visible'), 'the save bar appears');
      bar.querySelector('.ui-btn.is-primary').click();
      await settle(50);
      const stored = backend.mock.state.messages.items.find((m) => m.id === 'm5');
      equal(stored.title, 'Gute Nacht, ihr zwei');
      equal(stored.version, 2);
      deepEqual(stored.schedule, { from: null, until: null, days: ['FRI', 'SAT'], start: '20:00', end: '24:00' });
      ok(!bar.classList.contains('is-visible'), 'clean after saving');
    } finally {
      dispose();
    }
  },

  async 'DOM: a new message without title and text shows the problems inline and sends nothing'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const backend = await mockApi();
    const { ctx, view, calls, dispose } = fakeCtx(backend);
    try {
      await routes.new(ctx);
      const tags = view.querySelector('input[name="tags"]');
      tags.value = 'probe';
      tags.dispatchEvent(new Event('input', { bubbles: true }));
      const before = backend.mock.log.length;
      document.querySelector('.ui-savebar .ui-btn.is-primary').click();
      await settle(30);
      equal(view.querySelector('input[name="title"]').getAttribute('aria-invalid'), 'true');
      equal(backend.mock.log.filter((r) => r.method === 'POST' && r.path === '/api/admin/messages').length, 0);
      ok(backend.mock.log.length >= before);
      // a title, still no text: the editor shows the problem
      const title = view.querySelector('input[name="title"]');
      title.value = 'Probe';
      title.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.ui-savebar .ui-btn.is-primary').click();
      await settle(30);
      equal(view.querySelector('.rt-area').getAttribute('aria-invalid'), 'true');
      ok(!view.querySelector('.messages-content-error').hidden);
      deepEqual(calls.back, []);
    } finally {
      dispose();
    }
  },

  async 'DOM: a new message has no danger zone and no stray "null" text (verification r1)'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const backend = await mockApi();
    const { ctx, view, dispose } = fakeCtx(backend);
    try {
      await routes.new(ctx);
      const texts = [];
      const walker = document.createTreeWalker(view, NodeFilter.SHOW_TEXT);
      while (walker.nextNode()) texts.push(walker.currentNode.textContent.trim());
      ok(!texts.includes('null'), 'a text node "null" in the new-message page');
      ok(!view.querySelector('.ui-danger-zone, [class*="danger-zone"]'), 'no danger zone for a message that does not exist yet');
    } finally {
      dispose();
    }
  },
};
