// Unit tests of the section "Aufgaben" (todos): the pure model (sections/todos/model.js), the mock API (versions,
// conflicts, reorder; it mirrors dev.inkboard.todo.web.TodoApi) and, in a browser, the drag reorder.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html).
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/todos.js';
import * as M from '../sections/todos/model.js';
import { enableDragReorder, edgeScrollStep } from '../sections/todos/drag.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';

const persons = [
  { id: 'p1', name: 'Anna', shortLabel: 'AN', sortOrder: 1, active: true },
  { id: 'p2', name: 'Ben', shortLabel: 'BE', sortOrder: 2, active: true },
  { id: 'p3', name: 'Clara', shortLabel: 'CL', sortOrder: 3, active: true },
  { id: 'p4', name: 'Opa Karl', shortLabel: 'OK', sortOrder: 4, active: false },
];
const todo = (id, personId, o = {}) => ({ id, personId, title: id, notes: null, due: null, priority: 'normal', done: false, doneAt: null, version: 0, ...o });

async function mockApi(query = '') {
  const mock = await createUiMock({ params: new URLSearchParams(query) });
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
  return { mock, api };
}

async function error(promise) {
  try {
    await promise;
  } catch (e) {
    return e;
  }
  throw new Error('expected an API error');
}

export const tests = {
  'the section has a list page'() {
    ok(typeof routes[''] === 'function');
  },

  'wallClock: day and time in the household zone'() {
    const now = new Date('2026-12-19T23:30:00Z');
    deepEqual(M.wallClock(now, 'Europe/Berlin'), { day: '2026-12-20', time: '00:30' });
    deepEqual(M.wallClock(now, 'UTC'), { day: '2026-12-19', time: '23:30' });
  },

  'dueState: past days and passed times today are overdue, like on the Kindle'() {
    const clock = { day: '2026-12-19', time: '07:42' };
    equal(M.dueState(null, clock), null);
    equal(M.dueState({ date: '2026-12-18', time: null }, clock), 'overdue');
    equal(M.dueState({ date: '2026-12-19', time: null }, clock), 'today');
    equal(M.dueState({ date: '2026-12-19', time: '07:42' }, clock), 'overdue', 'due now counts as overdue');
    equal(M.dueState({ date: '2026-12-19', time: '18:00' }, clock), 'today');
    equal(M.dueState({ date: '2026-12-20', time: '00:00' }, clock), 'upcoming');
  },

  'dayOffset across a DST change and a year boundary'() {
    equal(M.dayOffset('2026-03-30', '2026-03-28'), 2);
    equal(M.dayOffset('2027-01-01', '2026-12-31'), 1);
    equal(M.dayOffset('2026-12-18', '2026-12-19'), -1);
  },

  'buildOwners: active persons in sort order, inactive and unknown only with items, the household last'() {
    const lists = [
      { personId: 'p2', items: [todo('a', 'p2')] },
      { personId: 'p1', items: [] },
      { personId: 'p3', items: [] },
      { personId: 'p4', items: [] },
      { personId: 'p9', items: [todo('x', 'p9', { done: true })] },
      { personId: null, items: [todo('s', null), todo('t', null, { done: true })] },
    ];
    const owners = M.buildOwners(lists, [...persons].reverse());
    deepEqual(owners.map((o) => o.key), ['p1', 'p2', 'p3', 'p9', 'shared']);
    equal(owners[3].person, null, 'unknown person');
    deepEqual([owners[4].open, owners[4].done], [1, 1]);
    const withKarl = M.buildOwners([{ personId: 'p4', items: [todo('k', 'p4')] }], persons);
    ok(withKarl.some((o) => o.key === 'p4'), 'inactive person with items keeps the list');
  },

  'normalizeFilter falls back to all; visibleOwners'() {
    const owners = M.buildOwners([], persons);
    equal(M.normalizeFilter('p2', owners), 'p2');
    equal(M.normalizeFilter('shared', owners), 'shared');
    equal(M.normalizeFilter('p4', owners), 'all', 'inactive without items has no list');
    equal(M.normalizeFilter('nope', owners), 'all');
    equal(M.visibleOwners(owners, 'all').length, owners.length);
    deepEqual(M.visibleOwners(owners, 'p3').map((o) => o.key), ['p3']);
  },

  'doneItems: newest first, recent = the last 7 days'() {
    const now = new Date('2026-12-19T07:42:00Z');
    const owners = M.buildOwners([
      { personId: 'p1', items: [todo('old', 'p1', { done: true, doneAt: '2026-12-01T10:00:00Z' }), todo('new', 'p1', { done: true, doneAt: '2026-12-19T07:00:00Z' })] },
      { personId: null, items: [todo('mid', null, { done: true, doneAt: '2026-12-15T10:00:00Z' }), todo('open', null)] },
    ], persons);
    const { recent, all } = M.doneItems(owners, now);
    deepEqual(all.map((x) => x.item.id), ['new', 'mid', 'old']);
    deepEqual(recent.map((x) => x.item.id), ['new', 'mid']);
    equal(all[1].owner.key, 'shared');
  },

  'dropRequest: after the new predecessor, before the second when moved to the top, null if unchanged'() {
    deepEqual(M.dropRequest(['b', 'a', 'c'], ['a', 'b', 'c'], 'a'), { move: 'after', anchorId: 'b' });
    deepEqual(M.dropRequest(['c', 'a', 'b'], ['a', 'b', 'c'], 'c'), { move: 'before', anchorId: 'a' });
    deepEqual(M.dropRequest(['a', 'c', 'b'], ['a', 'b', 'c'], 'c'), { move: 'after', anchorId: 'a' });
    equal(M.dropRequest(['a', 'b'], ['a', 'b'], 'a'), null);
  },

  'stepRequest: up = before the previous, down = after the next, null at the ends'() {
    const open = [todo('a', null), todo('b', null), todo('c', null)];
    deepEqual(M.stepRequest(open, 'b', -1), { move: 'before', anchorId: 'a' });
    deepEqual(M.stepRequest(open, 'b', 1), { move: 'after', anchorId: 'c' });
    equal(M.stepRequest(open, 'a', -1), null);
    equal(M.stepRequest(open, 'c', 1), null);
    equal(M.stepRequest(open, 'x', 1), null);
  },

  'titleProblem / notesProblem count code points after collapsing whitespace (never stricter than the server)'() {
    equal(M.titleProblem('  '), 'required');
    equal(M.titleProblem('😀'.repeat(200)), null, '200 emoji are 400 UTF-16 units but 200 code points');
    equal(M.titleProblem('😀'.repeat(201)), 'tooLong');
    equal(M.titleProblem(`${'a'.repeat(100)}     ${'b'.repeat(99)}`), null, 'runs of spaces count once');
    equal(M.notesProblem('x'.repeat(2000)), null);
    equal(M.notesProblem('x'.repeat(2001)), 'tooLong');
  },

  'itemBody: due date with optional time, personId only when the owner changes, the version of the edited item'() {
    const item = todo('a', 'p1', { version: 3 });
    const v = { title: ' Fahrrad ', notes: '', date: '2026-12-20', time: '', priority: 'high', owner: 'p1' };
    deepEqual(M.itemBody(v, item), { title: 'Fahrrad', notes: null, due: { date: '2026-12-20', time: null }, priority: 'high', version: 3 });
    deepEqual(M.itemBody({ ...v, owner: 'shared', date: '' }, item).personId, null, 'moved to the household');
    ok('personId' in M.itemBody({ ...v, owner: 'shared' }, item));
    deepEqual(M.itemBody({ ...v, time: '18:00' }, null), { title: 'Fahrrad', notes: null, due: { date: '2026-12-20', time: '18:00' }, priority: 'high', personId: 'p1' });
  },

  'itemBody normalizes a time that was not blurred yet (Enter in the time field): never "730" to the server'() {
    const v = { title: 'Arzt', notes: '', date: '2026-12-22', time: '730', priority: 'normal', owner: 'shared' };
    equal(M.itemBody(v, null).due.time, '07:30');
    equal(M.itemBody({ ...v, time: ' 18.00 ' }, null).due.time, '18:00');
    equal(M.itemBody({ ...v, time: '7' }, null).due.time, '07:00');
    equal(M.itemBody({ ...v, time: '  ' }, null).due.time, null);
    equal(M.dueTime(''), null);
    equal(M.dueTime('9:5x'), '9:5x', 'unparseable stays as typed (the form validation refused it already)');
  },

  'edgeScrollStep: scrolls up near the top edge, down near the bottom edge (above the quick-add bar), not in between'() {
    const edges = { top: 100, bottom: 700 };
    equal(edgeScrollStep(400, edges), 0);
    ok(edgeScrollStep(110, edges) < 0, 'near the app bar');
    ok(edgeScrollStep(690, edges) > 0, 'near the quick-add bar');
    ok(edgeScrollStep(760, edges) >= edgeScrollStep(690, edges), 'beyond the edge at least as fast');
    equal(edgeScrollStep(900, edges), 18, 'capped');
    equal(edgeScrollStep(-50, edges), -18);
    equal(edgeScrollStep(400, { top: 0, bottom: 0 }), 0, 'no visible area');
    equal(edgeScrollStep(Number.NaN, edges), 0);
  },

  'drag reorder: holding a row at the bottom edge scrolls the page, and the row still lands past rows that scrolled in'() {
    if (typeof document === 'undefined' || typeof PointerEvent === 'undefined' || typeof requestAnimationFrame === 'undefined') skip('needs a DOM');
    return (async () => {
      const ul = document.createElement('ul');
      ul.style.cssText = 'margin:0;padding:0;list-style:none;width:200px';
      const ids = Array.from({ length: 30 }, (_, i) => `r${i}`);
      for (const id of ids) {
        const li = document.createElement('li');
        li.dataset.id = id;
        li.style.cssText = 'height:60px;display:flex';
        const grip = document.createElement('span');
        grip.dataset.grip = '';
        grip.style.cssText = 'width:30px;height:60px';
        li.append(grip);
        ul.append(li);
      }
      const spacer = document.createElement('div');
      spacer.style.height = '2000px';
      document.body.prepend(ul);
      document.body.append(spacer);
      const y0 = scrollY;
      scrollTo(0, 0);
      let dropped = null;
      const detach = enableDragReorder(ul, { edges: () => ({ top: 0, bottom: 300 }), onDrop: (n, o, id) => (dropped = { n, o, id }) });
      try {
        const top = ul.getBoundingClientRect().top;
        const grip = ul.children[0].firstChild;
        const ev = (type, y) => new PointerEvent(type, { bubbles: true, cancelable: true, pointerId: 9, clientY: y, clientX: 10, button: 0, pointerType: 'touch' });
        grip.dispatchEvent(ev('pointerdown', top + 30));
        grip.dispatchEvent(ev('pointermove', 290));
        await new Promise((r) => setTimeout(r, 400));
        ok(scrollY > 0, `the page scrolled during the drag (scrollY ${scrollY})`);
        grip.dispatchEvent(ev('pointermove', 150));
        grip.dispatchEvent(ev('pointerup', 150));
        ok(dropped, 'dropped');
        const pos = dropped.n.indexOf('r0');
        ok(pos > 4, `r0 moved past rows that were below the screen (index ${pos})`);
        equal(ul.querySelector('[data-id=r0]').style.transform, '');
      } finally {
        detach();
        ul.remove();
        spacer.remove();
        scrollTo(0, y0);
      }
    })();
  },

  'replaceItem keeps the place in the list; a new owner gets it at the end; removeItem'() {
    const owners = M.buildOwners([{ personId: 'p1', items: [todo('a', 'p1'), todo('b', 'p1')] }, { personId: null, items: [todo('s', null)] }], persons);
    M.replaceItem(owners, todo('a', 'p1', { title: 'A2' }));
    deepEqual(owners[0].items.map((i) => i.title), ['A2', 'b']);
    M.replaceItem(owners, todo('a', null));
    deepEqual(owners[0].items.map((i) => i.id), ['b']);
    deepEqual(owners.at(-1).items.map((i) => i.id), ['s', 'a']);
    equal(owners.at(-1).open, 2);
    M.replaceItem(owners, todo('new', 'p2'));
    deepEqual(owners[1].items.map((i) => i.id), ['new']);
    M.removeItem(owners, 'b');
    equal(owners[0].open, 0);
  },

  async 'mock: lists per person and household with counts; fresh install is empty'() {
    const { api } = await mockApi();
    const lists = await api.request('GET', '/api/admin/todos/lists', { query: { status: 'all' } });
    deepEqual(lists.map((l) => l.personId), ['p1', 'p2', 'p3', 'p4', null]);
    ok(lists[0].open >= 1 && lists[0].done >= 1);
    const open = await api.request('GET', '/api/admin/todos', { query: { status: 'open', person: 'shared' } });
    ok(open.length > 0 && open.every((i) => i.personId === null && !i.done));
    const fresh = await mockApi('fresh=1');
    const empty = await fresh.api.request('GET', '/api/admin/todos/lists');
    ok(empty.every((l) => l.items.length === 0));
  },

  async 'mock: versions like the server (428 without, 409 with the current item when stale)'() {
    const { api } = await mockApi();
    const created = await api.request('POST', '/api/admin/todos', { body: { title: 'Kerzen kaufen', personId: 'p2' } });
    equal(created.version, 0);
    equal((await error(api.request('PUT', `/api/admin/todos/${created.id}/done`, { body: { done: true } }))).status, 428);
    const done = await api.request('PUT', `/api/admin/todos/${created.id}/done`, { body: { done: true, version: 0 } });
    ok(done.done && done.doneAt && done.version === 1);
    const stale = await error(api.request('PUT', `/api/admin/todos/${created.id}`, { body: { title: 'x', version: 0 } }));
    equal(stale.kind, 'conflict');
    equal(stale.current.version, 1);
    equal((await error(api.request('DELETE', `/api/admin/todos/${created.id}`, { query: { version: 0 } }))).kind, 'conflict');
    equal(await api.request('DELETE', `/api/admin/todos/${created.id}`, { query: { version: 1 } }), null);
    equal(await api.request('DELETE', `/api/admin/todos/${created.id}`, { query: { version: 1 } }), null, 'already gone: 204');
    const invalid = await error(api.request('POST', '/api/admin/todos', { body: { title: ' ' } }));
    equal(invalid.kind, 'validation');
    equal(invalid.fields.title, 'required');
  },

  async 'mock: reorder within the owner list and reassignment to the end of the new list'() {
    const { api, mock } = await mockApi();
    const anna = () => mock.state.todos.items.filter((i) => i.personId === 'p1' && !i.done).map((i) => i.id);
    const before = anna();
    const last = before.at(-1);
    const r = await api.request('PUT', `/api/admin/todos/${last}/position`, { body: { move: 'before', anchorId: before[0], version: mock.state.todos.items.find((i) => i.id === last).version } });
    deepEqual(anna(), [last, ...before.slice(0, -1)]);
    deepEqual(r.items.filter((i) => !i.done).map((i) => i.id), anna());
    const item = mock.state.todos.items.find((i) => i.id === before[0]);
    const moved = await api.request('PUT', `/api/admin/todos/${item.id}`, { body: { title: item.title, personId: null, version: item.version } });
    equal(moved.personId, null);
    equal(mock.state.todos.items.filter((i) => i.personId === null).at(-1).id, item.id);
  },

  'drag reorder: moving the handle past the next row swaps them and reports the new order'() {
    if (typeof document === 'undefined' || typeof PointerEvent === 'undefined') skip('needs a DOM');
    const ul = document.createElement('ul');
    ul.style.cssText = 'position:fixed;left:0;top:0;width:200px;margin:0;padding:0;list-style:none';
    for (const id of ['a', 'b', 'c']) {
      const li = document.createElement('li');
      li.dataset.id = id;
      li.style.cssText = 'height:50px;display:flex';
      const grip = document.createElement('span');
      grip.dataset.grip = '';
      grip.style.cssText = 'width:30px;height:50px';
      li.append(grip);
      ul.append(li);
    }
    document.body.append(ul);
    let dropped = null;
    // the list is position:fixed (it does not move with the page): no edge scrolling in this test
    const detach = enableDragReorder(ul, { edges: () => ({ top: -1e4, bottom: 1e4 }), onDrop: (n, o, id) => (dropped = { n, o, id }) });
    try {
      const grip = ul.children[0].firstChild;
      const ev = (type, y) => new PointerEvent(type, { bubbles: true, cancelable: true, pointerId: 7, clientY: y, clientX: 10, button: 0, pointerType: 'touch' });
      grip.dispatchEvent(ev('pointerdown', 25));
      grip.dispatchEvent(ev('pointermove', 60));
      grip.dispatchEvent(ev('pointermove', 85));
      grip.dispatchEvent(ev('pointerup', 85));
      deepEqual([...ul.children].map((li) => li.dataset.id), ['b', 'a', 'c']);
      deepEqual(dropped, { n: ['b', 'a', 'c'], o: ['a', 'b', 'c'], id: 'a' });
      equal(ul.children[1].style.transform, '', 'transform cleared');
      // pointercancel restores the order
      dropped = null;
      const g2 = ul.children[2].firstChild;
      g2.dispatchEvent(ev('pointerdown', 125));
      g2.dispatchEvent(ev('pointermove', 20));
      g2.dispatchEvent(ev('pointercancel', 20));
      deepEqual([...ul.children].map((li) => li.dataset.id), ['b', 'a', 'c']);
      equal(dropped, null);
    } finally {
      detach();
      ul.remove();
    }
  },
};
