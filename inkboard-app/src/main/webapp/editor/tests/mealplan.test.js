import { equal, deepEqual, ok } from './assert.js';
import {
  conflictList, dayLabel, debounce, draftChanged, entryDraft, inputMaxLength, isoWeekOf, MAX_SLOT_NAME, mealsHash,
  mondayOf, shiftWeek, slotName, slotNameDraft, swipeDirection, todayIn, visibleSuggestions, weekFromHash
} from '../../js/mealplan-model.js';

const DE = { MON: 'Mo', TUE: 'Di', WED: 'Mi', THU: 'Do', FRI: 'Fr', SAT: 'Sa', SUN: 'So' };
const EN = { MON: 'Mon', TUE: 'Tue', WED: 'Wed', THU: 'Thu', FRI: 'Fri', SAT: 'Sat', SUN: 'Sun' };

export const tests = {
  'isoWeekOf: ISO 8601 weeks incl. year boundaries and W53'() {
    equal(isoWeekOf('2026-12-09'), '2026-W50');
    equal(isoWeekOf('2026-12-13'), '2026-W50'); // Sunday belongs to the week of its Monday
    equal(isoWeekOf('2026-12-14'), '2026-W51');
    equal(isoWeekOf('2026-12-31'), '2026-W53');
    equal(isoWeekOf('2027-01-03'), '2026-W53');
    equal(isoWeekOf('2027-01-04'), '2027-W01');
    equal(isoWeekOf('2024-12-30'), '2025-W01');
    equal(isoWeekOf('2026-02-30'), null);
    equal(isoWeekOf('garbage'), null);
  },
  'mondayOf and shiftWeek'() {
    equal(mondayOf('2026-W50'), '2026-12-07');
    equal(mondayOf('2026-W53'), '2026-12-28');
    equal(mondayOf('2025-W53'), null); // 2025 has 52 weeks
    equal(mondayOf('2026-W00'), null);
    equal(shiftWeek('2026-W53', 1), '2027-W01');
    equal(shiftWeek('2027-W01', -1), '2026-W53');
    equal(shiftWeek('2026-W13', 1), '2026-W14'); // across the DST change, pure date math
    equal(shiftWeek('nope', 1), null);
  },
  'todayIn: the date in the zone, Sunday->Monday at Berlin midnight'() {
    equal(todayIn('Europe/Berlin', new Date('2026-12-13T22:59:59Z')), '2026-12-13');
    equal(todayIn('Europe/Berlin', new Date('2026-12-13T23:00:00Z')), '2026-12-14');
    equal(todayIn('Europe/Berlin', new Date('2026-03-29T21:59:59Z')), '2026-03-29');
    equal(todayIn('Europe/Berlin', new Date('2026-03-29T22:00:00Z')), '2026-03-30');
    equal(todayIn('UTC', new Date('2026-12-13T23:00:00Z')), '2026-12-13');
    ok(/^\d{4}-\d{2}-\d{2}$/.test(todayIn('Not/AZone', new Date())), 'unknown zone falls back');
  },
  'dayLabel in German and English'() {
    equal(dayLabel('2026-12-09', 'de', DE), 'Mi 09.12.');
    equal(dayLabel('2026-12-13', 'en', EN), 'Sun 13/12');
    equal(dayLabel('bad', 'de', DE), '');
  },
  'swipeDirection: horizontal, long enough, quick'() {
    equal(swipeDirection(-120, 10, 300), -1);
    equal(swipeDirection(120, -20, 300), 1);
    equal(swipeDirection(40, 0, 100), 0); // too short
    equal(swipeDirection(100, 80, 200), 0); // mostly vertical: scrolling
    equal(swipeDirection(-200, 0, 2000), 0); // too slow
  },
  'entryDraft normalizes, validates and treats empty as delete'() {
    deepEqual(entryDraft('  Käse\n spätzle ', ' mit Salat '),
      { ok: true, remove: false, body: { text: 'Käse spätzle', notes: 'mit Salat' }, error: null });
    deepEqual(entryDraft('Pizza', '  ').body, { text: 'Pizza', notes: null });
    equal(entryDraft('   ', 'x').remove, true);
    equal(entryDraft('x'.repeat(201), '').error, 'meal.error.textTooLong');
    equal(entryDraft('x'.repeat(200), '').ok, true);
    equal(entryDraft('😀'.repeat(200), '').ok, true); // counted in code points like the server
    equal(entryDraft('😀'.repeat(201), '').error, 'meal.error.textTooLong');
    equal(entryDraft('a' + ' '.repeat(300) + 'b', '').ok, true); // whitespace collapsed first, like the server
    equal(entryDraft('x', 'y'.repeat(2001)).error, 'meal.error.notesTooLong');
    equal(entryDraft('x', 'y'.repeat(2000)).ok, true);
    // the input's maxlength (UTF-16 units) never cuts below the code-point limit
    ok(Number(inputMaxLength(200)) >= '😀'.repeat(200).length, 'maxlength leaves room for surrogate pairs');
  },
  'slotNameDraft: 40 code points, English falls back to German'() {
    equal(MAX_SLOT_NAME, 40);
    deepEqual(slotNameDraft('  Kaffee  &  Kuchen ', ''), { ok: true, body: { name: { de: 'Kaffee & Kuchen', en: 'Kaffee & Kuchen' } }, error: null });
    deepEqual(slotNameDraft('Vesper', 'Snack').body, { name: { de: 'Vesper', en: 'Snack' } });
    equal(slotNameDraft('   ', 'x').error, 'meal.slots.nameRequired');
    equal(slotNameDraft('x'.repeat(41), '').error, 'meal.error.slotNameTooLong');
    equal(slotNameDraft('ok', 'y'.repeat(41)).error, 'meal.error.slotNameTooLong');
    equal(slotNameDraft('🍰'.repeat(40), '').ok, true);
  },
  'week in the URL hash'() {
    equal(mealsHash('2026-W50'), '#/meals/2026-W50');
    equal(mealsHash(null), '#/meals');
    equal(mealsHash('2025-W53'), '#/meals'); // no such week
    equal(weekFromHash('#/meals/2026-W53'), '2026-W53');
    equal(weekFromHash('#/meals'), null);
    equal(weekFromHash('#/meals/2026-W99'), null);
    equal(weekFromHash('#/meals/2026-W50/x'), null);
    equal(weekFromHash('#/targets'), null);
  },
  async 'week navigation: only the newest load renders, the week survives route() (language switch)'(ctx) {
    const src = await ctx.readText('js/mealplan.js');
    ok(/const token = \+\+loadToken;/.test(src), 'renderMealPlan takes a request token');
    ok(/if \(token !== loadToken\)/.test(src), 'stale answers are dropped');
    const app = await ctx.readText('js/app.js');
    ok(app.includes('renderMealPlan(root, weekFromHash(location.hash))'), 'route() renders the week of the hash');
  },
  async 'a meal typed into an empty cell is saved create-only and a conflict is shown'(ctx) {
    const src = await ctx.readText('js/mealplan.js');
    ok(src.includes("{headers: {'If-None-Match': '*'}}"), 'create-only header');
    ok(src.includes("e.status === 409 && e.code === 'conflict'"), 'conflict handled');
  },
  'draftChanged'() {
    const entry = { text: 'Pizza', notes: null };
    equal(draftChanged(entry, entryDraft('Pizza', '')), false);
    equal(draftChanged(entry, entryDraft('Pizza', 'scharf')), true);
    equal(draftChanged(null, entryDraft('', '')), false);
    equal(draftChanged(entry, entryDraft('', '')), true);
    equal(draftChanged(null, entryDraft('Suppe', '')), true);
  },
  'visibleSuggestions hides the current text and short queries'() {
    const list = [{ text: 'Flammkuchen' }, { text: 'Flammkuchen mit Lauch' }];
    deepEqual(visibleSuggestions(list, 'flammkuchen'), ['Flammkuchen mit Lauch']);
    deepEqual(visibleSuggestions(list, 'f'), []);
    deepEqual(visibleSuggestions(null, 'flamm'), []);
  },
  'debounce runs once after quiet and can be cancelled'() {
    const pending = new Map();
    let next = 1;
    const timers = { set: (fn) => { pending.set(next, fn); return next++; }, clear: (h) => pending.delete(h) };
    const calls = [];
    const d = debounce((v) => calls.push(v), 250, timers);
    d('a');
    d('b');
    equal(pending.size, 1);
    [...pending.values()][0]();
    deepEqual(calls, ['b']);
    d('c');
    d.cancel();
    equal(pending.size, 1); // only the already fired handle object remains in the fake map
  },
  'debounce with the default timers never calls setTimeout as a method (Illegal invocation in browsers)'() {
    const original = { set: globalThis.setTimeout, clear: globalThis.clearTimeout };
    const receivers = [];
    try {
      // the originals are called with globalThis as receiver: original.set(...) would itself be an illegal invocation
      globalThis.setTimeout = function (fn, ms) { receivers.push(this); return original.set.call(globalThis, fn, ms); };
      globalThis.clearTimeout = function (h) { receivers.push(this); return original.clear.call(globalThis, h); };
      const d = debounce(() => {}, 5);
      d();
      d();
      d.cancel();
    } finally {
      globalThis.setTimeout = original.set;
      globalThis.clearTimeout = original.clear;
    }
    ok(receivers.length >= 3, 'timers used');
    for (const r of receivers) ok(r === undefined || r === globalThis, 'setTimeout/clearTimeout called on another object');
  },
  'conflictList reads the 409 body'() {
    const error = { current: { conflicts: [{ date: '2026-12-14', slotId: 'lunch',
      existing: { text: 'Pizza' }, incoming: { text: 'Gemüselasagne' } }] } };
    deepEqual(conflictList(error), [{ date: '2026-12-14', slotId: 'lunch', existing: 'Pizza', incoming: 'Gemüselasagne' }]);
    deepEqual(conflictList({}), []);
  },
  'slotName falls back sensibly'() {
    equal(slotName({ id: 'lunch', name: { de: 'Mittagessen', en: 'Lunch' } }, 'en'), 'Lunch');
    equal(slotName({ id: 'snack', name: { de: 'Snack' } }, 'en'), 'Snack');
    equal(slotName({ id: 'x' }, 'de'), 'x');
  },
  async 'app message files: same keys in DE and EN, every literal t() key of the meal plan exists'(ctx) {
    const de = JSON.parse(await ctx.readText('i18n/de.json'));
    const en = JSON.parse(await ctx.readText('i18n/en.json'));
    deepEqual(Object.keys(en).sort(), Object.keys(de).sort());
    const ph = (s) => (s.match(/\{\w+\}/g) || []).sort();
    for (const k of Object.keys(de)) deepEqual(ph(en[k]), ph(de[k]), k);
    const missing = [];
    for (const file of ['js/mealplan.js', 'js/app.js']) {
      const src = await ctx.readText(file);
      for (const m of src.matchAll(/\bt\(\s*'([a-zA-Z0-9_.]+)'\s*[,)]/g)) if (!(m[1] in de)) missing.push(`${file}: ${m[1]}`);
    }
    for (const day of Object.keys(DE)) if (!(`meal.day.${day}` in de)) missing.push(day);
    for (const key of ['meal.error.textTooLong', 'meal.error.notesTooLong', 'meal.error.slotNameTooLong',
      'meal.slots.nameRequired', 'nav.targets', 'nav.meals', 'meal.slots.activate', 'meal.slots.deactivate',
      'meal.add', 'meal.edit', 'error.not_found', 'error.conflict', 'error.too_large', 'error.validation_failed',
      'error.csrf_invalid', 'error.unauthorized']) if (!(key in de)) missing.push(key);
    deepEqual(missing, []);
  },
  async 'the meal plan view uses no secure-context APIs and never sets user data as HTML'(ctx) {
    for (const file of ['js/mealplan.js', 'js/mealplan-model.js']) {
      const src = await ctx.readText(file);
      for (const banned of ['randomUUID', 'crypto.subtle', 'navigator.clipboard', 'serviceWorker', 'innerHTML',
        'insertAdjacentHTML', 'outerHTML']) {
        ok(!src.includes(banned), `${file} uses ${banned}`);
      }
    }
  },
};
