import { equal, deepEqual, ok } from './assert.js';
import {
  parseTime,
  normalizeTimeInput,
  validateWindow,
  validatePlaylist,
  isWindowActive,
  isEntryEligible,
  eligiblePages,
  localTimeParts,
  normalizePlaylist,
  moveItem,
  windowsOverlap,
  isOvernight,
  isAllDay,
} from '../playlist-model.js';

const at = (weekday, hhmm) => ({ weekday, minutes: parseTime(hhmm, { allow24: true }) });
const MF = ['MON', 'TUE', 'WED', 'THU', 'FRI'];

export const tests = {
  'parseTime'() {
    equal(parseTime('00:00'), 0);
    equal(parseTime('16:30'), 990);
    equal(parseTime('23:59'), 1439);
    equal(parseTime('24:00'), null);
    equal(parseTime('24:00', { allow24: true }), 1440);
    equal(parseTime('24:30', { allow24: true }), null);
    equal(parseTime('7:00'), null);
    equal(parseTime('12:60'), null);
    equal(parseTime(null), null);
  },
  'validateWindow: valid, empty, bad time, no weekdays'() {
    deepEqual(validateWindow({ start: '16:00', end: '20:00', days: ['MON'] }), []);
    deepEqual(validateWindow({ start: '00:00', end: '24:00', days: ['MON'] }), []);
    deepEqual(validateWindow({ start: '22:00', end: '02:00', days: ['FRI'] }), []);
    deepEqual(validateWindow({ start: '08:00', end: '08:00', days: ['MON'] }), [{ field: 'end', code: 'emptyWindow' }]);
    deepEqual(validateWindow({ start: '24:00', end: '08:00', days: ['MON'] }), [{ field: 'start', code: 'invalidTime' }]);
    deepEqual(validateWindow({ start: '08:00', end: '', days: ['MON'] }), [{ field: 'end', code: 'invalidTime' }]);
    deepEqual(validateWindow({ start: '08:00', end: '09:00', days: [] }), [{ field: 'days', code: 'noWeekdays' }]);
    deepEqual(validateWindow({ start: '08:00', end: '09:00', days: ['MO'] }), [{ field: 'days', code: 'invalidWeekday' }]);
    deepEqual(validateWindow({ start: '08:00', end: '09:00', days: ['MON', 'MON'] }), [{ field: 'days', code: 'duplicateWeekday' }]);
  },
  'meal plan only 16:00-20:00: start inclusive, end exclusive'() {
    const w = { start: '16:00', end: '20:00', days: ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'] };
    ok(!isWindowActive(w, at('MON', '15:59')));
    ok(isWindowActive(w, at('MON', '16:00')));
    ok(isWindowActive(w, at('SUN', '19:59')));
    ok(!isWindowActive(w, at('SUN', '20:00')));
  },
  'weekday filter'() {
    const w = { start: '06:00', end: '09:00', days: MF };
    ok(isWindowActive(w, at('FRI', '07:00')));
    ok(!isWindowActive(w, at('SAT', '07:00')));
  },
  'overnight window: days refer to the start day'() {
    const w = { start: '22:00', end: '02:00', days: ['FRI'] };
    ok(isOvernight(w));
    ok(isWindowActive(w, at('FRI', '22:00')));
    ok(isWindowActive(w, at('FRI', '23:59')));
    ok(isWindowActive(w, at('SAT', '01:59')));
    ok(!isWindowActive(w, at('SAT', '02:00')));
    ok(!isWindowActive(w, at('FRI', '01:00')), 'Friday early morning belongs to a Thursday window');
    ok(!isWindowActive(w, at('SAT', '22:30')));
    const sunday = { start: '23:00', end: '01:00', days: ['SUN'] };
    ok(isWindowActive(sunday, at('MON', '00:30')), 'wraps from Sunday to Monday');
  },
  '22:00-00:00 behaves like 22:00-24:00'() {
    const a = { start: '22:00', end: '00:00', days: ['MON'] };
    const b = { start: '22:00', end: '24:00', days: ['MON'] };
    for (const t of ['21:59', '22:00', '23:59']) equal(isWindowActive(a, at('MON', t)), isWindowActive(b, at('MON', t)), t);
    ok(!isWindowActive(a, at('TUE', '00:00')));
  },
  'invalid windows are never active'() {
    ok(!isWindowActive({ start: '08:00', end: '08:00', days: ['MON'] }, at('MON', '08:00')));
    ok(!isWindowActive({ start: '08:00', end: '09:00', days: [] }, at('MON', '08:30')));
  },
  'entry eligibility: disabled, no windows, multiple windows'() {
    ok(!isEntryEligible({ enabled: false, windows: [] }, at('MON', '08:00')));
    ok(isEntryEligible({ enabled: true, windows: [] }, at('MON', '08:00')));
    const e = { enabled: true, windows: [{ start: '06:30', end: '08:00', days: MF }, { start: '12:30', end: '13:30', days: MF }] };
    ok(isEntryEligible(e, at('TUE', '12:45')));
    ok(!isEntryEligible(e, at('TUE', '10:00')));
  },
  'eligiblePages keeps order and falls back to the first enabled page'() {
    const pl = {
      version: 1,
      entries: [
        { pageId: 'off', enabled: false, windows: [] },
        { pageId: 'morning', enabled: true, windows: [{ start: '06:00', end: '09:00', days: MF }] },
        { pageId: 'evening', enabled: true, windows: [{ start: '16:00', end: '20:00', days: MF }] },
        { pageId: 'always', enabled: true, windows: [] },
      ],
    };
    deepEqual(eligiblePages(pl, at('MON', '07:00')), { pageIds: ['morning', 'always'], fallback: false, builtin: false });
    deepEqual(eligiblePages(pl, at('SAT', '07:00')), { pageIds: ['always'], fallback: false, builtin: false });
    // P1: only windowed pages and none active -> the built-in "no active page" page
    const onlyWindows = { version: 1, entries: pl.entries.slice(0, 3) };
    deepEqual(eligiblePages(onlyWindows, at('SAT', '07:00')), { pageIds: [], fallback: true, builtin: true });
    // P1: all disabled -> built-in page
    deepEqual(eligiblePages({ entries: [{ pageId: 'x', enabled: false, windows: [] }] }, at('SAT', '07:00')), { pageIds: [], fallback: true, builtin: true });
    deepEqual(eligiblePages({ entries: [] }, at('SAT', '07:00')), { pageIds: [], fallback: true, builtin: true });
  },
  'localTimeParts uses the target time zone (incl. DST)'() {
    // 2026-03-29 is the DST switch in Europe/Berlin (02:00 -> 03:00 CEST)
    deepEqual(localTimeParts(new Date('2026-03-29T00:30:00Z'), 'Europe/Berlin'), { weekday: 'SUN', minutes: 90 });
    deepEqual(localTimeParts(new Date('2026-03-29T01:30:00Z'), 'Europe/Berlin'), { weekday: 'SUN', minutes: 210 });
    deepEqual(localTimeParts(new Date('2026-12-06T23:30:00Z'), 'Europe/Berlin'), { weekday: 'MON', minutes: 30 });
    deepEqual(localTimeParts(new Date('2026-12-06T23:30:00Z'), 'UTC'), { weekday: 'SUN', minutes: 1410 });
  },
  'validatePlaylist: missing, unknown and duplicate pages, window errors'() {
    const pages = [{ id: 'a' }, { id: 'b' }];
    const ok1 = validatePlaylist({ entries: [{ pageId: 'a', enabled: true, windows: [] }, { pageId: 'b', enabled: true, windows: [] }] }, pages);
    ok(ok1.valid);
    const bad = validatePlaylist({ entries: [{ pageId: 'a', enabled: true, windows: [{ start: '9:00', end: '10:00', days: ['MON'] }] }, { pageId: 'a', enabled: true, windows: [] }, { pageId: 'x', enabled: true, windows: [] }] }, pages);
    ok(!bad.valid);
    deepEqual(bad.global.map((g) => g.code).sort(), ['duplicatePage', 'missingPage', 'unknownPage']);
    deepEqual(bad.entries[0].windows[0], [{ field: 'start', code: 'invalidTime' }]);
  },
  'P1 validatePlaylist: no enabled page is a warning, not an error'() {
    const r = validatePlaylist({ entries: [{ pageId: 'a', enabled: false, windows: [] }] }, [{ id: 'a' }]);
    ok(r.valid);
    deepEqual(r.global, [{ code: 'noEnabledPage' }]);
  },
  'P1 validatePlaylist: only windowed pages enabled warns about the built-in page'() {
    const r = validatePlaylist({ entries: [{ pageId: 'a', enabled: true, windows: [{ start: '06:00', end: '09:00', days: ['MON'] }] }, { pageId: 'b', enabled: false, windows: [] }] }, [{ id: 'a' }, { id: 'b' }]);
    ok(r.valid);
    deepEqual(r.global, [{ code: 'noFallbackPage' }]);
  },
  'P3 all-day window 00:00-24:00'() {
    const w = { start: '00:00', end: '24:00', days: ['SAT'] };
    deepEqual(validateWindow(w), []);
    ok(isAllDay(w));
    ok(isWindowActive(w, at('SAT', '00:00')));
    ok(isWindowActive(w, at('SAT', '23:59')));
    ok(!isWindowActive(w, at('SUN', '00:00')));
  },
  'P2 DST: evaluated on wall time (Europe/Berlin)'() {
    const tz = 'Europe/Berlin';
    // spring forward 2026-03-29: 02:00-03:00 does not exist; a window starting at 02:30 starts at 03:00 (first instant after the gap)
    const w = { start: '02:30', end: '04:00', days: ['SUN'] };
    ok(!isWindowActive(w, localTimeParts(new Date('2026-03-29T00:59:00Z'), tz)), '01:59 CET');
    ok(isWindowActive(w, localTimeParts(new Date('2026-03-29T01:00:00Z'), tz)), '03:00 CEST');
    // a window ending at 02:30 ends at the gap
    const e = { start: '01:00', end: '02:30', days: ['SUN'] };
    ok(isWindowActive(e, localTimeParts(new Date('2026-03-29T00:59:00Z'), tz)));
    ok(!isWindowActive(e, localTimeParts(new Date('2026-03-29T01:00:00Z'), tz)));
    // fall back 2026-10-25: 02:00-03:00 happens twice; a 02:00-02:30 window is active in both occurrences
    const r = { start: '02:00', end: '02:30', days: ['SUN'] };
    ok(isWindowActive(r, localTimeParts(new Date('2026-10-25T00:10:00Z'), tz)), 'first 02:10 (CEST)');
    ok(isWindowActive(r, localTimeParts(new Date('2026-10-25T01:10:00Z'), tz)), 'second 02:10 (CET)');
    ok(!isWindowActive(r, localTimeParts(new Date('2026-10-25T01:40:00Z'), tz)));
  },
  'overlapping windows are a warning'() {
    ok(windowsOverlap({ start: '06:00', end: '09:00', days: ['MON'] }, { start: '08:00', end: '10:00', days: ['MON'] }));
    ok(!windowsOverlap({ start: '06:00', end: '09:00', days: ['MON'] }, { start: '09:00', end: '10:00', days: ['MON'] }));
    ok(!windowsOverlap({ start: '06:00', end: '09:00', days: ['MON'] }, { start: '06:00', end: '09:00', days: ['TUE'] }));
    ok(windowsOverlap({ start: '23:00', end: '01:00', days: ['SUN'] }, { start: '00:00', end: '02:00', days: ['MON'] }), 'overnight wrap');
    const r = validatePlaylist({ entries: [{ pageId: 'a', enabled: true, windows: [{ start: '06:00', end: '09:00', days: ['MON'] }, { start: '08:00', end: '10:00', days: ['MON'] }] }] }, [{ id: 'a' }]);
    ok(r.valid);
    deepEqual(r.entries[0].warnings, [{ code: 'overlap', a: 0, b: 1 }]);
  },
  'normalizePlaylist adds new pages, drops removed and duplicate ones'() {
    const n = normalizePlaylist({ version: 4, entries: [{ pageId: 'b', enabled: false, windows: [] }, { pageId: 'gone', enabled: true, windows: [] }, { pageId: 'b', enabled: true, windows: [] }] }, [{ id: 'a' }, { id: 'b' }]);
    const plain = { validFrom: null, validUntil: null, exclusive: false };
    deepEqual(n, { version: 4, entries: [{ pageId: 'b', enabled: false, ...plain, windows: [] }, { pageId: 'a', enabled: true, ...plain, windows: [] }] });
  },
  'moveItem'() {
    deepEqual(moveItem([1, 2, 3], 0, 2), [2, 3, 1]);
    deepEqual(moveItem([1, 2, 3], 2, 0), [3, 1, 2]);
    deepEqual(moveItem([1, 2, 3], 0, 5), [1, 2, 3]);
  },
  'the schedule time field normalizes typed times and keeps 24:00 for end times only'() {
    equal(normalizeTimeInput('7'), '07:00');
    equal(normalizeTimeInput('730'), '07:30');
    equal(normalizeTimeInput('7:30'), '07:30');
    equal(normalizeTimeInput(' 07.30 '), '07:30');
    equal(normalizeTimeInput('1830'), '18:30');
    equal(normalizeTimeInput('24', { allow24: true }), '24:00');
    equal(normalizeTimeInput('24:00', { allow24: true }), '24:00');
    equal(normalizeTimeInput('24:00'), null, 'not as a start time');
    equal(normalizeTimeInput('24:30', { allow24: true }), null);
    equal(normalizeTimeInput('25:00'), null);
    equal(normalizeTimeInput('7:60'), null);
    equal(normalizeTimeInput(''), null);
    equal(normalizeTimeInput('abc'), null);
  },
};
