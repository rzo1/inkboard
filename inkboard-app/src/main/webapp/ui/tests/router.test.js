import { ok, equal, deepEqual } from './assert.js';
import { parseHash, buildHash, matchPattern, matchRoutes, resolve, parentHash, createHistoryStack, createGuards, createRouter, legacyRedirect } from '../core/router.js';
import { SECTIONS, CORE_ROUTES, DEFAULT_ROUTE, TABS } from '../sections/index.js';
import { currentTab } from '../core/shell.js';

const opts = { sections: SECTIONS, core: CORE_ROUTES, fallback: DEFAULT_ROUTE };

const tick = () => new Promise((r) => setTimeout(r, 0));

/**
 * A window double for createRouter that behaves like a browser's session history: setting location.hash pushes an
 * entry (dropping forward entries) and fires hashchange; back/forward/go move through the entries and fire
 * hashchange when the hash differs; replaceState changes the current entry without an event.
 */
function fakeWindow(hash = '') {
  const listeners = {};
  const entries = [{ hash, state: null }];
  let idx = 0;
  const fire = () => {
    for (const fn of listeners.hashchange ?? []) fn();
  };
  const win = {
    scrollY: 0,
    location: {
      get hash() {
        return entries[idx].hash;
      },
      set hash(h) {
        if (h === entries[idx].hash) return;
        entries.splice(idx + 1);
        entries.push({ hash: h, state: null });
        idx += 1;
        setTimeout(fire, 0);
      },
    },
    history: {
      replaced: [],
      backs: 0,
      forwards: 0,
      get state() {
        return entries[idx].state;
      },
      get entries() {
        return entries.map((e) => e.hash);
      },
      get index() {
        return idx;
      },
      replaceState(st, _t, h) {
        if (h !== undefined) this.replaced.push(h);
        entries[idx] = { hash: h ?? entries[idx].hash, state: st };
      },
      go(d) {
        const n = idx + d;
        if (!d || n < 0 || n >= entries.length) return;
        const before = entries[idx].hash;
        idx = n;
        if (d < 0) this.backs += 1;
        else this.forwards += 1;
        if (entries[idx].hash !== before) setTimeout(fire, 0);
      },
      back() {
        this.go(-1);
      },
      forward() {
        this.go(1);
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
      await settle();
    },
    /** Simulates the browser's Back button. */
    async back() {
      win.history.back();
      await settle();
    },
  };
  const settle = async () => {
    for (let i = 0; i < 6; i++) await tick();
  };
  win.settle = settle;
  return win;
}

export const tests = {
  'legacyRedirect: deep links of the old admin app land on the new routes'() {
    const r = (hash) => legacyRedirect(hash, SECTIONS);
    equal(r('#/targets'), '#/devices');
    equal(r('#/calendars'), '#/calendar');
    equal(r('#/status'), '#/settings/sources');
    equal(r('#/meals/2026-W50'), '#/meals?week=2026-W50');
    equal(r('#/meals'), null);
    equal(r('#/todos'), null);
    equal(r('#/messages/12'), null, 'same route in both apps');
    equal(r('#/devices/t1'), null);
    equal(r(''), null);
    equal(r('#/nope'), null, 'unknown stays unknown (not found page)');
    equal(r('#/targets?mock=1'), '#/devices?mock=1');
    equal(r('#/login'), '#/start', 'the layout editor still sends signed-out users to /?next=…#/login');
    equal(r('#/change-password'), '#/start');
  },
  'createRouter: redirect replaces the entry before the render'() {
    const listeners = {};
    let hash = '#/targets';
    const replaced = [];
    const win = {
      location: { get hash() { return hash; } },
      history: { state: null, replaceState(st, _t, url) { this.state = st; if (url !== undefined) { hash = url; replaced.push(url); } }, back() {}, go() {} },
      scrollY: 0,
      addEventListener: (n, f) => { listeners[n] = f; },
      removeEventListener: () => {},
    };
    const seen = [];
    const router = createRouter({
      window: win, resolve: (h) => resolve(h, { sections: SECTIONS, core: CORE_ROUTES, fallback: DEFAULT_ROUTE }),
      render: async (route) => { seen.push(route.path); }, confirmLeave: async () => true,
      redirect: (h) => legacyRedirect(h, SECTIONS),
    });
    return router.start().then(() => {
      deepEqual(seen, ['devices']);
      equal(hash, '#/devices');
      ok(replaced.includes('#/devices'));
      router.stop();
    });
  },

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
  async 'router: a blocking guard asks; "stay" after a link returns to the page without rendering'() {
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
    deepEqual(win.history.replaced, [], 'no entry is overwritten');
    r.stop();
  },
  async 'router: Back on a dirty page + "stay" keeps the previous entry; the next Back reaches it'() {
    const win = fakeWindow('#/more');
    const seen = [];
    let answer = false;
    let asked = 0;
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (route) => seen.push(route.path), confirmLeave: async () => {
      asked += 1;
      return answer;
    } });
    await r.start();
    await win.go('#/wifi');
    r.guards.add(() => true);
    await win.back();
    equal(asked, 1);
    equal(win.location.hash, '#/wifi', 'stays on the page');
    deepEqual(win.history.entries, ['#/more', '#/wifi'], 'the previous entry is still #/more');
    equal(win.history.index, 1);
    deepEqual(seen, ['more', 'wifi']);
    // the user really wants to go back now
    answer = true;
    await win.back();
    equal(asked, 2);
    equal(win.location.hash, '#/more');
    deepEqual(seen, ['more', 'wifi', 'more']);
    r.stop();
  },
  async 'router: a second Back while the dialog is open does not stack a second dialog'() {
    const win = fakeWindow('#/start');
    let asked = 0;
    let answer;
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async () => {}, confirmLeave: () => {
      asked += 1;
      return new Promise((res) => {
        answer = res;
      });
    } });
    await r.start();
    await win.go('#/more');
    await win.go('#/wifi');
    r.guards.add(() => true);
    await win.back();
    await win.back();
    equal(asked, 1, 'one dialog');
    answer(false);
    await win.settle();
    equal(win.location.hash, '#/wifi');
    deepEqual(win.history.entries, ['#/start', '#/more', '#/wifi']);
    equal(win.history.index, 2);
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
  async 'router: navigate() to the hash on screen asks the guards before re-rendering (adversary probe B)'() {
    const win = fakeWindow('#/wifi');
    const seen = [];
    let asked = 0;
    let answer = false;
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (route) => seen.push(route.path), confirmLeave: async () => {
      asked += 1;
      return answer;
    } });
    await r.start();
    r.guards.add(() => true);
    await r.navigate('#/wifi');
    equal(asked, 1, 'the dirty page asks');
    deepEqual(seen, ['wifi'], '"stay" keeps the page and its input');
    equal(r.guards.size, 1, 'the guard is still registered');
    answer = true;
    await r.navigate('#/wifi');
    equal(asked, 2);
    deepEqual(seen, ['wifi', 'wifi'], '"discard" renders it again');
    // a clean page re-renders without a dialog; rerender() never asks
    await r.navigate('#/wifi');
    r.guards.add(() => true);
    await r.rerender();
    equal(asked, 2);
    deepEqual(seen, ['wifi', 'wifi', 'wifi', 'wifi']);
    r.stop();
  },
  async 'router: render() learns whether it is a reload of the same hash or a new page'() {
    const win = fakeWindow('#/start');
    const infos = [];
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (route, info) => infos.push([route.path, info.reload]), confirmLeave: async () => true });
    await r.start();
    await r.rerender();
    await win.go('#/wifi');
    await r.navigate('#/wifi');
    await win.back();
    deepEqual(infos, [['start', false], ['start', true], ['wifi', false], ['wifi', true], ['start', false]]);
    r.stop();
    await r.start();
    deepEqual(infos.at(-1), ['start', false], 'the first render after a restart is not a reload');
    r.stop();
  },
  async 'router: the extra `blocked` guard (a sheet with typed input) is asked on Back and survives navigations (fix round 3)'() {
    const win = fakeWindow('#/more');
    const seen = [];
    let asked = 0;
    let dirty = false;
    const r = createRouter({ window: win, resolve: (h) => resolve(h, opts), render: async (route) => seen.push(route.path), blocked: () => dirty, confirmLeave: async () => {
      asked += 1;
      return false;
    } });
    await r.start();
    await win.go('#/account');
    dirty = true;
    await win.back();
    equal(asked, 1, 'Back with a dirty sheet asks');
    deepEqual(seen, ['more', 'account'], '"stay" keeps the page with its sheet');
    equal(win.location.hash, '#/account');
    await r.rerender();
    equal(asked, 1, 'rerender() never asks');
    dirty = false;
    await win.back();
    deepEqual(seen, ['more', 'account', 'account', 'more'], 'a clean sheet does not block');
    r.stop();
  },
};
