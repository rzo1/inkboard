// Unit tests of the section "Essensplan" (meals): the pure model (node), the mock API (node, through the real API
// client) and the pages in a real DOM (browser only: ui/tests/index.html, scripts/browser-check-ui.sh).
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/meals.js';
import * as M from '../sections/meals/model.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';
import * as fmt from '../core/format.js';
import { configure } from '../components/base.js';

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
/** Waits until `fn()` is truthy (polls; the mock answers asynchronously), returns its value or fails with `what`. */
async function until(fn, what, ms = 3000) {
  const end = Date.now() + ms;
  for (;;) {
    const v = fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`timeout: ${what}`);
    await tick(15);
  }
}

/** A week model like the server's (slots + 7 days from Monday). */
function weekModel(monday, slots, filled = {}) {
  return {
    week: M.isoWeekOf(monday), monday, slots,
    days: Array.from({ length: 7 }, (_, i) => {
      const date = fmt.addDays(monday, i);
      return { date, entries: { ...(filled[date] ?? {}) } };
    }),
  };
}

const SLOTS = [
  { id: 'breakfast', name: { de: 'Frühstück', en: 'Breakfast' }, active: true },
  { id: 'lunch', name: { de: 'Mittagessen', en: 'Lunch' }, active: true },
  { id: 'snack', name: { de: 'Kaffee und Kuchen', en: 'Snack' }, active: false },
  { id: 'dinner', name: { de: 'Abendessen', en: 'Dinner' }, active: true },
];

async function mockApi(query = '') {
  const mock = await createUiMock({ params: new URLSearchParams(query) });
  const api = createApi({ fetch: mock.fetch, onUnauthorized() {}, onPasswordChangeRequired() {} });
  return { mock, api };
}

async function rejects(promise) {
  try {
    await promise;
  } catch (e) {
    return e;
  }
  throw new Error('expected a rejection');
}

export const tests = {
  'the section has the week page and the slots page'() {
    ok(typeof routes[''] === 'function');
    ok(typeof routes.slots === 'function');
  },

  // ---------------------------------------------------------------- model
  'ISO weeks: ids, Mondays, shifts across the new year, invalid ids'() {
    equal(M.isoWeekOf('2026-12-19'), '2026-W51');
    equal(M.isoWeekOf('2027-01-01'), '2026-W53');
    equal(M.isoWeekOf('2021-01-03'), '2020-W53');
    equal(M.isoWeekOf('2026-02-30'), null);
    equal(M.mondayOf('2026-W51'), '2026-12-14');
    equal(M.mondayOf('2026-W53'), '2026-12-28');
    equal(M.mondayOf('2025-W53'), null, '2025 has 52 weeks');
    equal(M.mondayOf('2026-W00'), null);
    equal(M.mondayOf('x'), null);
    equal(M.shiftWeek('2026-W53', 1), '2027-W01');
    equal(M.shiftWeek('2027-W01', -1), '2026-W53');
    equal(M.parseWeek('2026-W51'), '2026-W51');
    equal(M.parseWeek('2026-W99'), null);
    equal(M.parseWeek(null), null);
  },
  'entry drafts: whitespace collapsed, empty text refused (delete is its own action), limits in code points'() {
    deepEqual(M.entryDraft('  Pizza   mit  Salat ', '  '), { ok: true, body: { text: 'Pizza mit Salat', notes: null }, error: null });
    deepEqual(M.entryDraft('Suppe', ' Brot kaufen\n').body, { text: 'Suppe', notes: 'Brot kaufen' });
    equal(M.entryDraft('   ', '').error, 'meals.error.textRequired');
    equal(M.entryDraft('😀'.repeat(200), '').ok, true, '200 emoji are 200 code points');
    equal(M.entryDraft('a'.repeat(201), '').error, 'meals.error.textTooLong');
    equal(M.entryDraft('a', 'n'.repeat(2001)).error, 'meals.error.notesTooLong');
    equal(M.entryDraft('a', 'n'.repeat(2001)).field, 'notes');
    ok(M.inputMaxLength(200) >= 400, 'room for surrogate pairs');
  },
  'draftChanged: a new cell always, else text or notes differ'() {
    ok(M.draftChanged(null, { text: 'x', notes: null }));
    ok(!M.draftChanged({ text: 'x', notes: null }, { text: 'x', notes: null }));
    ok(!M.draftChanged({ text: 'x' }, { text: 'x', notes: null }), 'missing notes = null');
    ok(M.draftChanged({ text: 'x', notes: 'a' }, { text: 'x', notes: null }));
    ok(M.draftChanged({ text: 'x', notes: null }, { text: 'y', notes: null }));
  },
  'slot names: German required, English falls back to German, 40 code points'() {
    deepEqual(M.slotNameDraft(' Brunch ', '').body, { name: { de: 'Brunch', en: 'Brunch' } });
    deepEqual(M.slotNameDraft('Vesper', 'Snack').body, { name: { de: 'Vesper', en: 'Snack' } });
    equal(M.slotNameDraft('  ', 'x').field, 'nameDe');
    equal(M.slotNameDraft('x'.repeat(41), '').error, 'meals.slots.error.nameTooLong');
    equal(M.slotNameDraft('x', 'y'.repeat(41)).field, 'nameEn');
    equal(M.slotName(SLOTS[0], 'en'), 'Breakfast');
    equal(M.slotName({ id: 'x', name: { de: 'Nur deutsch' } }, 'en'), 'Nur deutsch');
    equal(M.slotName({ id: 'x' }, 'de'), 'x');
  },
  'visible slots: active ones plus inactive ones with an entry in the week'() {
    const w = weekModel('2026-12-14', SLOTS);
    deepEqual(M.visibleSlots(w).map((s) => s.id), ['breakfast', 'lunch', 'dinner']);
    M.putEntry(w, '2026-12-16', 'snack', { text: 'Kuchen' });
    deepEqual(M.visibleSlots(w).map((s) => s.id), ['breakfast', 'lunch', 'snack', 'dinner']);
    equal(M.entryAt(w, '2026-12-16', 'snack').text, 'Kuchen');
    equal(M.entryAt(w, '2026-12-17', 'snack'), null);
    equal(M.filledCount(w), 1);
    M.putEntry(w, '2026-12-16', 'snack', null);
    equal(M.filledCount(w), 0);
  },
  'next free slot: reading order day by day, active slots only, wraps around, null when full'() {
    const w = weekModel('2026-12-14', SLOTS, {
      '2026-12-19': { breakfast: { text: 'a' } },
    });
    deepEqual(M.nextFreeSlot(w, '2026-12-19', 'breakfast'), { date: '2026-12-19', slotId: 'lunch' });
    deepEqual(M.nextFreeSlot(w, '2026-12-19', 'lunch'), { date: '2026-12-19', slotId: 'dinner' }, 'skips the inactive snack');
    deepEqual(M.nextFreeSlot(w, '2026-12-20', 'dinner'), { date: '2026-12-14', slotId: 'breakfast' }, 'wraps to Monday');
    const full = weekModel('2026-12-14', SLOTS);
    for (const d of full.days) for (const s of ['breakfast', 'lunch', 'dinner']) d.entries[s] = { text: 'x' };
    equal(M.nextFreeSlot(full, '2026-12-14', 'lunch'), null);
    full.days[0].entries.lunch = undefined;
    delete full.days[0].entries.lunch;
    equal(M.nextFreeSlot(full, '2026-12-14', 'lunch'), null, 'the cell itself does not count');
  },
  'suggestions: without the typed text, without duplicates, at most max'() {
    const list = [{ text: 'Pizza' }, { text: 'pizza' }, { text: 'Linsensuppe' }, 'Brotzeit', { text: '' }, null];
    deepEqual(M.suggestionTexts(list, ''), ['Pizza', 'Linsensuppe', 'Brotzeit']);
    deepEqual(M.suggestionTexts(list, ' PIZZA '), ['Linsensuppe', 'Brotzeit']);
    deepEqual(M.suggestionTexts(list, '', 1), ['Pizza']);
    deepEqual(M.suggestionTexts(undefined, 'x'), []);
  },
  'swipe: horizontal, fast and long enough'() {
    equal(M.swipeDirection(-120, 10, 300), -1);
    equal(M.swipeDirection(120, 10, 300), 1);
    equal(M.swipeDirection(40, 0, 100), 0, 'too short');
    equal(M.swipeDirection(-120, 80, 300), 0, 'too steep (scrolling)');
    equal(M.swipeDirection(-120, 0, 1200), 0, 'too slow');
  },
  'copy conflicts and slot order helpers'() {
    deepEqual(M.copyConflicts({ current: { conflicts: [{ date: 'd', slotId: 's', existing: { text: 'A' }, incoming: { text: 'B' } }] } }),
      [{ date: 'd', slotId: 's', existing: 'A', incoming: 'B', notesOnly: false }]);
    deepEqual(M.copyConflicts({}), []);
    deepEqual(M.movedOrder(SLOTS, 'lunch', -1), ['lunch', 'breakfast', 'snack', 'dinner']);
    equal(M.movedOrder(SLOTS, 'breakfast', -1), null);
    equal(M.movedOrder(SLOTS, 'dinner', 1), null);
    equal(M.movedOrder(SLOTS, 'nope', 1), null);
  },
  'debounce: only the last call runs; cancel drops it'() {
    const timers = [];
    const fake = { set: (f) => timers.push(f) - 1, clear: (i) => (timers[i] = null) };
    let calls = 0;
    const d = M.debounce(() => (calls += 1), 250, fake);
    const flush = () => timers.splice(0).filter(Boolean).forEach((f) => f());
    d();
    d();
    flush();
    equal(calls, 1);
    d();
    d.cancel();
    flush();
    equal(calls, 1);
  },

  // ---------------------------------------------------------------- mock API (same contract as MealPlanResource)
  async 'mock: the current week has seven days, today, the shown slots and synthetic meals'() {
    const { api, mock } = await mockApi();
    const w = await api.request('GET', '/api/admin/mealplan/weeks/current', { query: { zone: 'Europe/Berlin' } });
    equal(w.week, '2026-W51');
    equal(w.today, '2026-12-19');
    equal(w.monday, '2026-12-14');
    equal(w.previous, '2026-W50');
    equal(w.days.length, 7);
    deepEqual(w.slots.map((s) => s.id), ['breakfast', 'lunch', 'dinner'], 'the inactive snack has no entry this week');
    ok(M.filledCount(w) > 5);
    const before = await api.request('GET', '/api/admin/mealplan/weeks/2026-W50');
    ok(before.slots.some((s) => s.id === 'snack' && !s.active), 'an inactive slot with an entry is shown');
    const today = mock.state.meals.day('2026-12-19');
    deepEqual(today.map((d) => d.slot.id), ['breakfast', 'lunch', 'dinner']);
    equal(today[0].entry.text, 'Pfannkuchen');
    equal(today[1].entry, null);
    const err = await rejects(api.request('GET', '/api/admin/mealplan/weeks/2026-W99'));
    equal(err.kind, 'validation');
  },
  async 'mock: fresh installation has the default slots and no meals'() {
    const { api } = await mockApi('fresh=1');
    const w = await api.request('GET', '/api/admin/mealplan/weeks/current');
    equal(M.filledCount(w), 0);
    deepEqual(w.slots.map((s) => s.id), ['breakfast', 'lunch', 'dinner']);
    deepEqual(await api.request('GET', '/api/admin/mealplan/suggestions'), []);
  },
  async 'mock: createOnly never replaces a meal saved meanwhile; a plain PUT replaces; DELETE 404 when gone'() {
    const { api } = await mockApi();
    const path = '/api/admin/mealplan/entries/2026-12-19/lunch';
    const saved = await api.request('PUT', path, { body: { text: ' Nudeln  mit Pesto ', notes: '' }, query: { createOnly: 'true' } });
    deepEqual(saved, { date: '2026-12-19', slotId: 'lunch', text: 'Nudeln mit Pesto', notes: null });
    const conflict = await rejects(api.request('PUT', path, { body: { text: 'Reis' }, query: { createOnly: 'true' } }));
    equal(conflict.kind, 'conflict');
    equal(conflict.current.text, 'Nudeln mit Pesto');
    equal((await api.request('PUT', path, { body: { text: 'Reis' } })).text, 'Reis');
    const inactive = await rejects(api.request('PUT', '/api/admin/mealplan/entries/2026-12-19/snack', { body: { text: 'x' } }));
    deepEqual(inactive.fields, { slotId: 'inactive' });
    await api.request('DELETE', path);
    equal((await rejects(api.request('DELETE', path))).kind, 'not_found');
  },
  async 'mock: copy last week fails on conflicts, fills empty slots or overwrites'() {
    const { api } = await mockApi();
    const url = '/api/admin/mealplan/weeks/2026-W51/copy';
    const err = await rejects(api.request('POST', url, { body: { from: '2026-W50', policy: 'fail' } }));
    equal(err.kind, 'conflict');
    const conflicts = M.copyConflicts(err);
    ok(conflicts.length > 0);
    ok(conflicts.every((c) => c.existing && c.incoming && (c.existing !== c.incoming) === !c.notesOnly));
    ok(conflicts.some((c) => c.notesOnly), 'same text, other note: a conflict too (like the server)');
    const skip1 = await api.request('POST', url, { body: { from: '2026-W50', policy: 'skip-existing' } });
    ok(skip1.written > 0);
    equal(skip1.skippedConflicts.length, conflicts.length);
    equal(skip1.skippedInactive.length, 1, 'the inactive snack is not copied');
    const again = await api.request('POST', url, { body: { from: '2026-W50', policy: 'skip-existing' } });
    equal(again.written, 0, 'idempotent');
    const over = await api.request('POST', url, { body: { from: '2026-W50', policy: 'overwrite' } });
    equal(over.overwritten.length, conflicts.length);
    const w = await api.request('GET', '/api/admin/mealplan/weeks/2026-W51');
    const prev = await api.request('GET', '/api/admin/mealplan/weeks/2026-W50');
    for (let i = 0; i < 7; i++) {
      for (const [slot, e] of Object.entries(prev.days[i].entries)) {
        if (slot !== 'snack') equal(w.days[i].entries[slot]?.text, e.text);
      }
    }
  },
  async 'mock: suggestions rank prefix matches first, umlaut-insensitive'() {
    const { api } = await mockApi();
    const all = await api.request('GET', '/api/admin/mealplan/suggestions', { query: { limit: 3 } });
    equal(all.length, 3);
    ok(all[0].count >= all[1].count);
    const k = await api.request('GET', '/api/admin/mealplan/suggestions', { query: { q: 'kase' } });
    equal(k[0].text, 'Käsespätzle');
    const suppe = await api.request('GET', '/api/admin/mealplan/suggestions', { query: { q: 'suppe' } });
    ok(suppe.length >= 2 && suppe.every((s) => /suppe/i.test(s.text)));
  },
  async 'mock: slots are added, renamed, reordered, deactivated; a used slot cannot be deleted'() {
    const { api } = await mockApi();
    const base = '/api/admin/mealplan/slots';
    const created = await api.request('POST', base, { body: { name: { de: 'Spätes Frühstück', en: '' }, active: true } });
    equal(created.id, 'spaetes-fruehstueck');
    deepEqual(created.name, { de: 'Spätes Frühstück', en: 'Spätes Frühstück' });
    const dup = await rejects(api.request('POST', base, { body: { id: 'lunch', name: { de: 'x' } } }));
    equal(dup.code, 'slot_exists');
    const renamed = await api.request('PATCH', `${base}/${created.id}`, { body: { name: { de: 'Brunch', en: 'Brunch' }, active: false } });
    equal(renamed.active, false);
    const ids = (await api.request('GET', base)).map((s) => s.id);
    const order = await api.request('PUT', `${base}/order`, { body: { ids: [...ids].reverse() } });
    deepEqual(order.map((s) => s.id), [...ids].reverse());
    const inUse = await rejects(api.request('DELETE', `${base}/lunch`));
    equal(inUse.code, 'slot_in_use');
    await api.request('DELETE', `${base}/${created.id}`);
    ok(!(await api.request('GET', base)).some((s) => s.id === created.id));
  },

  // ---------------------------------------------------------------- pages (DOM)
  async 'DOM: the week page shows seven days, marks today, opens the sheet and saves through it'() {
    const env = await pageEnv();
    if (!env) return;
    const { ctx, view, mock, cleanup } = env;
    try {
      await routes[''](ctx);
      const days = view.querySelectorAll('.meals-day');
      equal(days.length, 7);
      const today = view.querySelector('.meals-day.is-today');
      equal(today.id, 'meals-day-2026-12-19');
      equal(today.getAttribute('aria-current'), 'date');
      equal(view.querySelector('#meals-more') === null, true, 'the ⋯ action lives in the app bar, not in the body');
      const row = today.querySelector('.meals-slot[data-slot="lunch"]');
      ok(row.classList.contains('is-empty'));
      ok(row.textContent.includes('meals.add'));
      row.click();
      const dialog = await until(() => document.querySelector('dialog.meals-sheet[open]'), 'sheet open');
      const input = dialog.querySelector('input[name="text"]');
      equal(document.activeElement, input, 'the text field has the focus');
      await until(() => dialog.querySelectorAll('.meals-chip').length > 0, 'suggestion chips from past meals');
      dialog.querySelector('.meals-chip').click();
      ok(input.value.length > 0, 'a chip fills the field');
      input.value = 'Gemüselasagne';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      dialog.querySelector('form').requestSubmit();
      await until(() => !dialog.isConnected, 'closed after saving');
      equal(mock.state.meals.entries.get('2026-12-19|lunch').text, 'Gemüselasagne');
      const updated = view.querySelector('.meals-slot[data-date="2026-12-19"][data-slot="lunch"]');
      ok(updated.textContent.includes('Gemüselasagne'), 'the row shows the new meal');
      equal(document.activeElement, updated, 'focus back on the row');
    } finally {
      cleanup();
    }
  },
  async 'DOM: "Nächster freier Platz" saves and opens the next empty slot; delete offers undo'() {
    const env = await pageEnv();
    if (!env) return;
    const { ctx, view, mock, cleanup } = env;
    try {
      await routes[''](ctx);
      view.querySelector('.meals-slot[data-date="2026-12-19"][data-slot="lunch"]').click();
      let dialog = await until(() => document.querySelector('dialog.meals-sheet[open]'), 'sheet open');
      dialog.querySelector('input[name="text"]').value = 'Bratkartoffeln';
      const next = [...dialog.querySelectorAll('.ui-sheet-foot button')].find((b) => b.textContent.includes('meals.sheet.next'));
      ok(next, 'next-free button');
      const first = dialog;
      next.click();
      dialog = await until(() => !first.isConnected && document.querySelector('dialog.meals-sheet[open]'), 'the next sheet is open');
      equal(mock.state.meals.entries.get('2026-12-19|lunch').text, 'Bratkartoffeln');
      ok(/So.*20\.12\..*Frühstück/.test(dialog.querySelector('h2').textContent), dialog.querySelector('h2').textContent);
      dialog.querySelector('[data-cancel]').click();
      await until(() => !dialog.isConnected, 'closed');
      // delete with undo
      view.querySelector('.meals-slot[data-date="2026-12-19"][data-slot="dinner"]').click();
      dialog = await until(() => document.querySelector('dialog.meals-sheet[open]'), 'sheet open');
      const del = [...dialog.querySelectorAll('.ui-sheet-foot button')].find((b) => b.textContent.includes('meals.sheet.delete'));
      del.click();
      await until(() => !mock.state.meals.entries.has('2026-12-19|dinner'), 'deleted');
      // the mock deletes before the client has the answer: wait for the page
      await until(() => view.querySelector('.meals-slot[data-date="2026-12-19"][data-slot="dinner"]').classList.contains('is-empty'), 'the row is empty');
      const undo = await until(() => [...document.querySelectorAll('.ui-toast-action')].pop(), 'undo offered');
      undo.click();
      await until(() => mock.state.meals.entries.get('2026-12-19|dinner')?.text === 'Käsespätzle', 'restored');
    } finally {
      cleanup();
    }
  },
  async 'DOM: a conflict (another phone filled the slot) is shown in the sheet with overwrite / keep'() {
    const env = await pageEnv();
    if (!env) return;
    const { ctx, view, mock, cleanup } = env;
    try {
      await routes[''](ctx);
      view.querySelector('.meals-slot[data-date="2026-12-20"][data-slot="dinner"]').click();
      const dialog = await until(() => document.querySelector('dialog.meals-sheet[open]'), 'sheet open');
      mock.state.meals.entries.set('2026-12-20|dinner', { date: '2026-12-20', slotId: 'dinner', text: 'Raclette', notes: null });
      dialog.querySelector('input[name="text"]').value = 'Fondue';
      dialog.querySelector('form').requestSubmit();
      const box = await until(() => !dialog.querySelector('.meals-conflict').hidden && dialog.querySelector('.meals-conflict'), 'conflict shown');
      ok(dialog.open, 'stays open');
      ok(!box.hidden && box.textContent.includes('meals.sheet.conflict'));
      equal(mock.state.meals.entries.get('2026-12-20|dinner').text, 'Raclette', 'not replaced');
      box.querySelector('.ui-btn.is-primary').click();
      await until(() => mock.state.meals.entries.get('2026-12-20|dinner').text === 'Fondue', 'overwritten after the choice');
    } finally {
      cleanup();
    }
  },
  async 'DOM: the slots page lists every slot with reorder buttons and marks inactive ones'() {
    const env = await pageEnv();
    if (!env) return;
    const { ctx, view, mock, cleanup } = env;
    try {
      await routes.slots(ctx);
      const rows = view.querySelectorAll('.meals-slotrow');
      equal(rows.length, 4);
      ok(rows[3].textContent.includes('meals.inactive'));
      ok(rows[0].querySelector('[data-move="up"]').disabled);
      rows[1].querySelector('[data-move="up"]').click();
      await until(() => view.querySelectorAll('.meals-slotrow')[0].dataset.slotId === 'lunch', 'reordered');
      equal([...mock.state.meals.slots].sort((a, b) => a.sortOrder - b.sortOrder)[0].id, 'lunch');
      equal(view.querySelectorAll('.meals-slotrow')[0].dataset.slotId, 'lunch');
    } finally {
      cleanup();
    }
  },
};

/** A page context for the DOM tests: the real mock backend and API client, a stub i18n that returns the keys. */
async function pageEnv() {
  if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
  const { mock, api } = await mockApi();
  const t = (k, p = {}) => `${k}${Object.keys(p).length ? ` ${Object.values(p).join(' ')}` : ''}`;
  configure({ i18n: { t, has: () => true, tn: (k, n) => `${k}:${n}`, lang: 'de', locale: 'de-DE' } });
  const view = document.createElement('div');
  view.dataset.section = 'meals';
  document.body.append(view);
  const controller = new AbortController();
  const cleanups = [];
  const fmtOpts = { lang: 'de', timeZone: 'Europe/Berlin' };
  const ctx = {
    id: 'meals', section: { id: 'meals' }, params: {}, sub: [], path: 'meals', query: new URLSearchParams(), view,
    signal: controller.signal, t, tn: (k, n) => `${k}:${n}`, lang: 'de', api, mock, now: mock.now, timeZone: 'Europe/Berlin',
    fmt: {
      date: (v, style = 'short') => fmt.formatDate(v, { ...fmtOpts, style }),
      time: (v) => fmt.formatTime(v, fmtOpts),
      today: () => fmt.isoDay(mock.now(), 'Europe/Berlin'),
    },
    page: () => {
      const body = document.createElement('div');
      view.replaceChildren(body);
      return body;
    },
    setTitle() {},
    href: (id, ...sub) => `#/${[id, ...sub].join('/')}`,
    go: async () => {},
    back: async () => {},
    rerender: async () => {},
    current: () => ctx,
    guard: () => () => false,
    onCleanup: (fn) => cleanups.push(fn),
    handleError: (e) => {
      throw e;
    },
  };
  return {
    ctx, view, mock,
    cleanup() {
      controller.abort();
      cleanups.forEach((fn) => fn());
      for (const d of document.querySelectorAll('dialog.ui-sheet')) d.close();
      document.querySelectorAll('.ui-toast').forEach((x) => x.remove());
      view.remove();
    },
  };
}
