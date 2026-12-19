import { ok, equal, deepEqual } from './assert.js';
import { parseHash, buildHash, matchPattern, matchRoutes, resolve, parentHash, createHistoryStack, createGuards, createRouter } from '../core/router.js';
import { SECTIONS, CORE_ROUTES, DEFAULT_ROUTE, TABS } from '../sections/index.js';
import { currentTab } from '../core/shell.js';

const opts = { sections: SECTIONS, core: CORE_ROUTES, fallback: DEFAULT_ROUTE };

/** A window double for createRouter: location.hash, history.replaceState/back, events. */
function fakeWindow(hash = '') {
  const listeners = {};
  const win = {
    scrollY: 0,
    location: { hash },
    history: {
      state: null,
      replaced: [],
      backs: 0,
      replaceState(_s, _t, h) {
        this.replaced.push(h);
        win.location.hash = h;
      },
      back() {
        this.backs += 1;
      },
    },
    addEventListener(type, fn) {
      (listeners[type] ??= []).push(fn);
    },
    removeEventListener(type, fn) {
      listeners[type] = (listeners[type] ?? []).filter((f) => f !== fn);
    },
    /** Simulates the user following a link. */
    async go(h) {
      win.location.hash = h;
      for (const fn of listeners.hashchange ?? []) fn();
      await new Promise((r) => setTimeout(r, 0));
    },
  };
  return win;
}

export const tests = {
  'parseHash splits path, decodes segments and keeps the query'() {
    const r = parseHash('#/devices/t%201?tab=pages&x=1');
    deepEqual(r.segments, ['devices', 't 1']);
    equal(r.path, 'devices/t 1');
    equal(r.query.get('tab'), 'pages');
    deepEqual(parseHash('').segments, []);
    deepEqual(parseHash('#/').segments, []);
    deepEqual(parseHash('#//meals//').segments, ['meals']);
    // a broken escape does not throw
    deepEqual(parseHash('#/x/%E0%A4%A').segments, ['x', '%E0%A4%A']);
  },
  'buildHash encodes segments and drops empty query values'() {
    equal(buildHash(['devices', 'a/b']), '#/devices/a%2Fb');
    equal(buildHash(['meals'], { week: '2026-W51', empty: '' }), '#/meals?week=2026-W51');
    equal(buildHash(['start']), '#/start');
  },
  'matchPattern: static parts, params, length'() {
    deepEqual(matchPattern('', []), {});
    deepEqual(matchPattern(':id', ['t1']), { id: 't1' });
    deepEqual(matchPattern('subs/:subId', ['subs', 's9']), { subId: 's9' });
    equal(matchPattern('subs/:subId', ['rules', 's9']), null);
    equal(matchPattern(':id', []), null);
    equal(matchPattern('', ['x']), null);
  },
  'matchRoutes prefers static patterns over params'() {
    const routes = { '': 'list', ':id': 'detail', new: 'create', ':id/edit': 'edit' };
    equal(matchRoutes(routes, []).handler, 'list');
    equal(matchRoutes(routes, ['new']).handler, 'create');
    equal(matchRoutes(routes, ['p7']).handler, 'detail');
    deepEqual(matchRoutes(routes, ['p7']).params, { id: 'p7' });
    equal(matchRoutes(routes, ['p7', 'edit']).handler, 'edit');
    equal(matchRoutes(routes, ['p7', 'x']), null);
  },
  'resolve: empty hash goes to the default route'() {
    const r = resolve('', opts);
    equal(r.kind, 'section');
    equal(r.id, 'start');
  },
  'resolve: core pages, sections with sub path, unknown'() {
    equal(resolve('#/more', opts).kind, 'core');
    equal(resolve('#/account', opts).id, 'account');
    const d = resolve('#/devices/t1/pages', opts);
    equal(d.kind, 'section');
    equal(d.id, 'devices');
    deepEqual(d.sub, ['t1', 'pages']);
    equal(resolve('#/nope', opts).kind, 'unknown');
  },
  'every section route resolves to its section'() {
    for (const s of SECTIONS) equal(resolve(`#/${s.route}`, opts).id, s.id, s.route);
  },
  'parentHash'() {
    equal(parentHash('devices/t1'), '#/devices');
    equal(parentHash('waste/subs/s1'), '#/waste/subs');
    equal(parentHash('devices'), null);
  },
  'history stack: back to the previous entry is a back navigation'() {
    const h = createHistoryStack();
    h.visit('#/devices');
    h.visit('#/devices/t1');
    ok(h.canGoBackTo('#/devices'));
    ok(!h.canGoBackTo('#/start'));
    h.visit('#/devices'); // browser back
    deepEqual(h.entries, ['#/devices']);
    ok(!h.canGoBackTo('#/devices'));
  },
  'guards: any objecting guard blocks, removal works, throwing counts as blocking'() {
    const g = createGuards();
    ok(!g.blocked());
    let dirty = false;
    const off = g.add(() => dirty);
    ok(!g.blocked());
    dirty = true;
    ok(g.blocked());
    off();
    ok(!g.blocked());
    g.add(() => {
      throw new Error('x');
    });
    ok(g.blocked());
    g.clear();
    equal(g.size, 0);
  },
  'the tab bar has five tabs, the three daily sections, devices and more'() {
    deepEqual(TABS.map((t) => t.id), ['start', 'meals', 'todos', 'devices', 'more']);
    equal(currentTab('meals'), 'meals');
    equal(currentTab('photos'), 'more');
    equal(currentTab('settings'), 'more');
    equal(currentTab(null), null);
  },
  async 'router: renders on start and on every hash change'() {
    const win = fakeWindow('#/meals');
    const seen = [];
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (route) => seen.push(route.id), confirmLeave: async () => true });
    await r.start();
    await win.go('#/devices/t1');
    deepEqual(seen, ['meals', 'devices']);
    r.stop();
  },
  async 'router: a blocking guard asks; "stay" restores the previous hash without rendering'() {
    const win = fakeWindow('#/devices/t1');
    const seen = [];
    let asked = 0;
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (route) => seen.push(route.path), confirmLeave: async () => {
      asked += 1;
      return false;
    } });
    await r.start();
    r.guards.add(() => true);
    await win.go('#/start');
    equal(asked, 1);
    deepEqual(seen, ['devices/t1']);
    equal(win.location.hash, '#/devices/t1');
    deepEqual(win.history.replaced, ['#/devices/t1']);
    r.stop();
  },
  async 'router: "discard" navigates and clears the guards'() {
    const win = fakeWindow('#/devices/t1');
    const seen = [];
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (route) => seen.push(route.path), confirmLeave: async () => true });
    await r.start();
    r.guards.add(() => true);
    await win.go('#/start');
    deepEqual(seen, ['devices/t1', 'start']);
    equal(r.guards.size, 0);
    r.stop();
  },
  async 'router: back() uses history.back() for the previous entry, else navigates'() {
    const win = fakeWindow('#/devices');
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async () => {}, confirmLeave: async () => true });
    await r.start();
    await win.go('#/devices/t1');
    await r.back('#/devices');
    equal(win.history.backs, 1);
    await r.back('#/more');
    equal(win.location.hash, '#/more');
    r.stop();
  },
  async 'router: a newer navigation aborts the older render'() {
    const win = fakeWindow('#/start');
    const signals = [];
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (_route, { signal }) => signals.push(signal), confirmLeave: async () => true });
    await r.start();
    await win.go('#/meals');
    ok(signals[0].aborted);
    ok(!signals[1].aborted);
    r.stop();
  },
};
