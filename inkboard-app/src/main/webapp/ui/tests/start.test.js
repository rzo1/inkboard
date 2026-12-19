// Unit tests of the section "Start" (start): the pure model (sections/start/model.js), the mock fallback
// (ui/mock/start.js) and, in the browser, the device strip and "Erste Schritte" DOM.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html).
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes, greetingKey, AREAS } from '../sections/start.js';
import {
  hourIn, dayDiff, warningKinds, deviceView, sortDevices, slotName, todayMeals, copyConflicts, copyUndoOps,
  dueTodos, dueKind, quickTodo, nextPickup, wasteIcon, firstSteps,
} from '../sections/start/model.js';
import { isoWeekOf, fallbackData } from '../mock/start.js';
import { createUiMock } from '../core/mock.js';

const TODAY = '2026-12-19';

export const tests = {
  'the section has a start page and its areas in phone order'() {
    ok(typeof routes[''] === 'function');
    deepEqual(AREAS, ['steps', 'devices', 'meals', 'todos', 'waste', 'quick']);
  },
  'greeting by the hour'() {
    equal(greetingKey(0), 'start.greeting.morning');
    equal(greetingKey(6), 'start.greeting.morning');
    equal(greetingKey(10), 'start.greeting.morning');
    equal(greetingKey(11), 'start.greeting.day');
    equal(greetingKey(17), 'start.greeting.day');
    equal(greetingKey(18), 'start.greeting.evening');
    equal(greetingKey(23), 'start.greeting.evening');
  },
  'hourIn uses the household zone, not the browser zone'() {
    const d = new Date('2026-12-19T06:42:00Z');
    equal(hourIn(d, 'Europe/Berlin'), 7);
    equal(hourIn(d, 'America/New_York'), 1);
    equal(hourIn(new Date('2026-12-19T23:30:00Z'), 'Europe/Berlin'), 0, 'midnight is 0, not 24');
  },
  'dayDiff counts calendar days across DST and year ends'() {
    equal(dayDiff('2026-12-19', '2026-12-22'), 3);
    equal(dayDiff('2026-12-31', '2027-01-01'), 1);
    equal(dayDiff('2026-03-28', '2026-03-30'), 2, 'DST change in between');
    equal(dayDiff('2026-12-19', '2026-12-18'), -1);
    ok(Number.isNaN(dayDiff('x', '2026-12-18')));
  },
  'devices: warnings, problems and the never-seen setup state'() {
    deepEqual(warningKinds(['BATTERY_LOW', 'SCRIPT_OUTDATED', 'RESOLUTION_MISMATCH', 'NEW_FLAG']), ['batteryLow', 'scriptOutdated', 'resolutionMismatch']);
    deepEqual(warningKinds(null), []);
    const online = deviceView({ id: 1, name: 'Küche', state: 'ONLINE', flags: [], battery: 73, lastSeen: 'x' });
    equal(online.id, '1');
    equal(online.problem, false);
    equal(online.battery, 73);
    const late = deviceView({ id: 't2', name: 'Flur', state: 'LATE', flags: [], battery: null });
    ok(late.problem, 'late is a problem');
    equal(late.battery, null);
    ok(deviceView({ id: 't3', name: 'X', state: 'ONLINE', flags: ['BATTERY_LOW'], battery: 9 }).problem, 'a warning is a problem');
    ok(deviceView({ id: 't4', name: 'Y', state: 'OFFLINE', flags: [] }).problem);
    const never = deviceView({ id: 't5', name: 'Z', state: 'NEVER_SEEN', flags: [], battery: '' });
    ok(!never.problem && never.setup, 'never seen is a setup step, not a problem');
    equal(never.battery, null);
    equal(deviceView({}).state, 'NEVER_SEEN');
    const sorted = sortDevices([online, never, late, deviceView({ id: 'a', name: 'Bad', state: 'OFFLINE' })]);
    deepEqual(sorted.map((d) => d.name), ['Bad', 'Flur', 'Z', 'Küche'], 'problems first, then setup, then the rest; by name');
  },
  'meals: slot names per language and today\'s rows in slot order without inactive slots'() {
    equal(slotName({ id: 'dinner', name: { de: 'Abendessen', en: 'Dinner' } }, 'en'), 'Dinner');
    equal(slotName({ id: 'dinner', name: { de: 'Abendessen', en: '' } }, 'en'), 'Abendessen', 'German fallback');
    equal(slotName({ id: 'x', name: 'Vesper' }, 'en'), 'Vesper');
    equal(slotName({ id: 'x' }, 'de'), 'x');
    const week = {
      today: TODAY,
      slots: [
        { id: 'dinner', name: { de: 'Abendessen' }, sortOrder: 2, active: true },
        { id: 'breakfast', name: { de: 'Frühstück' }, sortOrder: 0, active: true },
        { id: 'snack', name: { de: 'Vesper' }, sortOrder: 1, active: false },
      ],
      days: [{ date: '2026-12-18', entries: { dinner: { text: 'gestern' } } }, { date: TODAY, entries: { breakfast: { text: 'Pfannkuchen' } } }],
    };
    const t = todayMeals(week);
    equal(t.date, TODAY);
    deepEqual(t.rows.map((r) => r.slot.id), ['breakfast', 'dinner']);
    equal(t.rows[0].entry.text, 'Pfannkuchen');
    equal(t.rows[1].entry, null, 'yesterday\'s dinner is not today\'s');
    equal(todayMeals({ slots: [], days: [] }, TODAY).rows.length, 0);
  },
  'copy week: conflicts of the 409 and what undoes a copy'() {
    deepEqual(copyConflicts({ current: { conflicts: [1, 2] } }), [1, 2]);
    deepEqual(copyConflicts({ current: null }), []);
    deepEqual(copyConflicts(null), []);
    const ops = copyUndoOps({
      copied: [{ date: '2026-12-14', slotId: 'lunch', text: 'A' }],
      overwritten: [{ date: '2026-12-15', slotId: 'dinner', incoming: { text: 'B' }, existing: { date: '2026-12-15', slotId: 'dinner', text: 'Alt', notes: 'n' } }],
      skippedConflicts: [{ date: '2026-12-16', slotId: 'dinner' }],
    });
    deepEqual(ops, [
      { method: 'DELETE', date: '2026-12-14', slotId: 'lunch' },
      { method: 'PUT', date: '2026-12-15', slotId: 'dinner', body: { text: 'Alt', notes: 'n' } },
    ], 'copied entries are deleted, overwritten ones restored, skipped ones untouched');
    deepEqual(copyUndoOps(null), []);
  },
  'to-dos due today: overdue first, then timed, high priority, list order; done and later ones left out'() {
    const it = (id, date, o = {}) => ({ id, title: id, done: false, due: date ? { date, time: o.time ?? null } : null, priority: o.priority ?? 'normal', ...o.extra });
    const items = [
      it('today-a', TODAY),
      it('later', '2026-12-20'),
      it('none', null),
      it('old', '2026-12-10'),
      it('today-high', TODAY, { priority: 'high' }),
      it('today-time', TODAY, { time: '16:00' }),
      it('yesterday', '2026-12-18'),
      it('done', TODAY, { extra: { done: true } }),
      it('today-b', TODAY),
    ];
    deepEqual(dueTodos(items, TODAY).map((x) => x.id), ['old', 'yesterday', 'today-time', 'today-high', 'today-a', 'today-b']);
    deepEqual(dueTodos(null, TODAY), []);
    equal(dueKind(it('x', '2026-12-18'), TODAY), 'overdue');
    equal(dueKind(it('x', TODAY), TODAY), 'today');
    equal(dueKind(it('x', '2027-01-01'), TODAY), 'later');
    equal(dueKind(it('x', null), TODAY), null);
  },
  'quick add: trimmed title, due today, household when no person is chosen'() {
    deepEqual(quickTodo('  Brot kaufen ', '', TODAY), { title: 'Brot kaufen', personId: null, notes: null, priority: 'normal', due: { date: TODAY, time: null } });
    equal(quickTodo('x', 'p2', TODAY).personId, 'p2');
  },
  'waste: the next pickup day, "put it out tonight" only the evening before a kerbside pickup'() {
    const data = { today: TODAY, days: [
      { date: '2026-12-18', items: [{ type: 'paper', putOut: true }] },
      { date: '2026-12-21', items: [] },
      { date: '2026-12-22', items: [{ type: 'organic', label: 'Biomüll', putOut: true }] },
    ] };
    const n = nextPickup(data);
    equal(n.date, '2026-12-22');
    equal(n.days, 3);
    equal(n.putOutTonight, false);
    ok(nextPickup(data, '2026-12-21').putOutTonight, 'the evening before');
    equal(nextPickup({ today: TODAY, days: [{ date: '2026-12-20', items: [{ type: 'green', putOut: false }] }] }).putOutTonight, false, 'not kerbside');
    equal(nextPickup({ today: TODAY, days: [] }), null);
    equal(nextPickup(null), null);
    equal(wasteIcon('organic'), 'leaf');
    equal(wasteIcon('nope'), 'trash3');
  },
  'first steps: shown until a device with a page has fetched once'() {
    const fresh = firstSteps({ persons: 0, devices: 0, pages: 0, seen: 0 });
    ok(fresh.show && fresh.fresh);
    equal(fresh.done, 0);
    deepEqual(fresh.steps.map((s) => s.id), ['persons', 'device', 'page', 'kindle']);
    const half = firstSteps({ persons: 2, devices: 1, pages: 0, seen: 0 });
    ok(half.show && !half.fresh);
    equal(half.done, 2);
    ok(firstSteps({ persons: 2, devices: 1, pages: 1, seen: 0 }).show, 'no Kindle has fetched yet');
    const done = firstSteps({ persons: 0, devices: 1, pages: 1, seen: 1 });
    ok(!done.show, 'persons are optional: a running Kindle ends the card');
  },
  'mock: ISO weeks'() {
    deepEqual(isoWeekOf('2026-12-19'), { week: '2026-W51', monday: '2026-12-14' });
    deepEqual(isoWeekOf('2027-01-01'), { week: '2026-W53', monday: '2026-12-28' });
    deepEqual(isoWeekOf('2026-01-01'), { week: '2026-W01', monday: '2025-12-29' });
    equal(fallbackData({ fresh: true }).todos.length, 0);
  },
  async 'mock fallback: answers the start page\'s reads, keeps CSRF, and never shadows a registered route'() {
    const mock = await createUiMock();
    const csrf = mock.session.csrfToken;
    const call = async (method, path, body, headers = {}) => {
      const r = await mock.fetch(path, { method, headers: { 'Content-Type': 'application/json', ...headers }, body: body === undefined ? undefined : JSON.stringify(body) });
      return { status: r.status, json: r.status === 204 ? null : await r.json() };
    };
    const st = await call('GET', '/api/admin/status');
    equal(st.status, 200);
    deepEqual(st.json.targets.map((t) => t.state), ['ONLINE', 'LATE']);
    const week = await call('GET', '/api/admin/mealplan/weeks/current?zone=Europe/Berlin');
    equal(week.json.week, '2026-W51');
    equal(week.json.today, TODAY);
    const todos = await call('GET', '/api/admin/todos?status=open');
    ok(todos.json.length >= 6);
    // without the CSRF token a write is refused (by the editor backend before the fallback)
    equal((await call('PUT', '/api/admin/todos/sd1/done', { done: true, version: 1 })).status, 403);
    const done = await call('PUT', '/api/admin/todos/sd1/done', { done: true, version: 1 }, { 'X-CSRF-Token': csrf });
    equal(done.status, 200);
    equal(done.json.version, 2);
    equal((await call('PUT', '/api/admin/todos/sd1/done', { done: false, version: 1 }, { 'X-CSRF-Token': csrf })).status, 409, 'stale version');
    // copy last week: conflicts first, then fill only the empty slots
    const c1 = await call('POST', '/api/admin/mealplan/weeks/2026-W51/copy', { from: '2026-W50', policy: 'fail' }, { 'X-CSRF-Token': csrf });
    equal(c1.status, 409);
    ok(c1.json.current.conflicts.length > 0);
    const c2 = await call('POST', '/api/admin/mealplan/weeks/2026-W51/copy', { from: '2026-W50', policy: 'skip-existing' }, { 'X-CSRF-Token': csrf });
    equal(c2.status, 200);
    equal(c2.json.written, c2.json.copied.length);
    // unknown paths stay 404
    equal((await call('GET', '/api/admin/__nope__')).status, 404);
    // a route that a section registers wins, also when it answers 404 itself
    const owned = await createUiMock({ loadExtensions: false });
    owned.route('GET', '/api/admin/todos', () => owned.error(404, 'not_found'));
    const { default: install } = await import('../mock/start.js');
    install(owned);
    equal((await owned.fetch('/api/admin/todos', { method: 'GET', headers: {} })).status, 404);
    equal((await owned.fetch('/api/admin/status', { method: 'GET', headers: {} })).status, 200, 'unowned paths still fall back');
  },
  'DOM: device strip (problems first, amber card) and "Erste Schritte"'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    return (async () => {
      const { renderDevices, renderSteps } = await import('../sections/start/devices.js');
      const ctx = {
        t: (k, p) => (p ? `${k}:${JSON.stringify(p)}` : k), tn: (k, n) => `${k}:${n}`,
        href: (id, ...sub) => `#/${[id, ...sub].join('/')}`, fmt: { relative: () => 'vor 3 Min.' },
      };
      const area = document.createElement('div');
      renderDevices(ctx, area, [
        { id: 't1', name: 'Küche', state: 'ONLINE', flags: [], battery: 73, lastSeen: '2026-12-19T06:39:00Z' },
        { id: 't2', name: 'Flur', state: 'LATE', flags: ['BATTERY_LOW'], battery: 14, lastSeen: '2026-12-19T04:40:00Z' },
      ]);
      deepEqual([...area.querySelectorAll('.start-device')].map((a) => a.getAttribute('href')), ['#/devices/t2', '#/devices/t1']);
      equal(area.querySelectorAll('.start-device.is-warn').length, 1);
      ok(area.querySelector('.start-devices-summary.is-warn'), 'summary names the problem');
      renderDevices(ctx, area, []);
      ok(area.hidden, 'no devices: no strip');
      const steps = document.createElement('div');
      ok(renderSteps(ctx, steps, { persons: 1, devices: 0, pages: 0, seen: 0 }));
      equal(steps.querySelectorAll('.start-step').length, 4);
      equal(steps.querySelector('[aria-current=step]').getAttribute('href'), '#/devices');
      ok(!renderSteps(ctx, steps, { persons: 1, devices: 1, pages: 1, seen: 1 }));
      ok(steps.hidden);
    })();
  },
};
