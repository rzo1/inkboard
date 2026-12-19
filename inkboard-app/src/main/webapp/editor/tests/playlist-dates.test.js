// Playlist date ranges, exclusive pages and per-window refresh intervals (2026-12-19): the editor's model.
import { equal, deepEqual, ok } from './assert.js';
import {
  parseTime,
  validateEntry,
  validateWindow,
  validatePlaylist,
  isEntryEligible,
  eligiblePages,
  normalizePlaylist,
  isExpired,
  isOnDate,
  todayIn,
  dayNumber,
} from '../playlist-model.js';

const at = (date, hhmm) => {
  const day = new Date(`${date}T00:00:00Z`).getUTCDay();
  return { date, weekday: ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'][day], minutes: parseTime(hhmm, { allow24: true }) };
};
const ALL = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const CHRISTMAS = {
  entries: [
    { pageId: 'start', enabled: true, windows: [{ start: '00:00', end: '24:00', days: ['SAT'] }] },
    { pageId: 'news', enabled: true, windows: [] },
    { pageId: 'visit', enabled: true, validFrom: '2026-12-26', validUntil: '2026-12-26', exclusive: true, windows: [] },
  ],
};

export const tests = {
  'dayNumber accepts real dates only'() {
    equal(dayNumber('1970-01-02'), null, 'years 2000..2999 only');
    equal(dayNumber('2026-12-26') - dayNumber('2026-12-25'), 1);
    equal(dayNumber('2027-01-01') - dayNumber('2026-12-31'), 1);
    equal(dayNumber('2026-02-30'), null);
    equal(dayNumber('26.12.2026'), null);
    equal(dayNumber(null), null);
  },
  'validateEntry: inverted, too long and malformed ranges'() {
    deepEqual(validateEntry({ validFrom: null, validUntil: null }), []);
    deepEqual(validateEntry({ validFrom: '2026-12-26', validUntil: '' }), []);
    deepEqual(validateEntry({ validFrom: '2026-12-27', validUntil: '2026-12-26' }), [{ field: 'validUntil', code: 'rangeInverted' }]);
    deepEqual(validateEntry({ validFrom: '2026-01-01', validUntil: '2027-01-02' }), [{ field: 'validUntil', code: 'rangeTooLong' }]);
    deepEqual(validateEntry({ validFrom: '2028-01-01', validUntil: '2028-12-31' }), [], '366 days in a leap year');
    deepEqual(validateEntry({ validFrom: 'x', validUntil: '2026-02-30' }), [
      { field: 'validFrom', code: 'invalidDate' },
      { field: 'validUntil', code: 'invalidDate' },
    ]);
  },
  'validateWindow: refresh interval 1..30 minutes or empty'() {
    const w = (refreshMinutes) => ({ start: '07:00', end: '09:00', days: ['MON'], refreshMinutes });
    deepEqual(validateWindow(w(null)), []);
    deepEqual(validateWindow(w(1)), []);
    deepEqual(validateWindow(w(30)), []);
    for (const bad of [0, 31, 2.5, '5', -1]) deepEqual(validateWindow(w(bad)), [{ field: 'refreshMinutes', code: 'invalidRefresh' }], String(bad));
  },
  'validatePlaylist: an entry error makes the playlist invalid'() {
    const r = validatePlaylist({ entries: [{ pageId: 'a', enabled: true, validFrom: '2026-12-27', validUntil: '2026-12-26', windows: [] }] }, [{ id: 'a' }]);
    equal(r.valid, false);
    deepEqual(r.entries[0].errors, [{ field: 'validUntil', code: 'rangeInverted' }]);
  },
  'date range edges are local dates, New Year included'() {
    const e = { enabled: true, validFrom: '2026-12-31', validUntil: '2027-01-01', windows: [] };
    equal(isEntryEligible(e, at('2026-12-30', '23:59')), false);
    equal(isEntryEligible(e, at('2026-12-31', '00:00')), true);
    equal(isEntryEligible(e, at('2027-01-01', '23:59')), true);
    equal(isEntryEligible(e, at('2027-01-02', '00:00')), false);
    ok(isOnDate({ validFrom: '2026-12-26' }, '2030-01-01'), 'open end');
    ok(!isOnDate({ validUntil: '2026-12-26' }, '2026-12-27'));
  },
  'exclusive: on 26.12. only the visit page although the Saturday window matches'() {
    deepEqual(eligiblePages(CHRISTMAS, at('2026-12-26', '10:00')), { pageIds: ['visit'], fallback: false, builtin: false, exclusive: true });
    deepEqual(eligiblePages(CHRISTMAS, at('2026-12-19', '10:00')), { pageIds: ['start', 'news'], fallback: false, builtin: false });
    deepEqual(eligiblePages(CHRISTMAS, at('2027-12-25', '10:00')), { pageIds: ['start', 'news'], fallback: false, builtin: false });
    const notExclusive = { entries: CHRISTMAS.entries.map((e) => ({ ...e, exclusive: false })) };
    deepEqual(eligiblePages(notExclusive, at('2026-12-26', '10:00')).pageIds, ['start', 'news', 'visit']);
  },
  'a page outside its range is never the fallback'() {
    const pl = {
      entries: [
        { pageId: 'morning', enabled: true, windows: [{ start: '06:00', end: '09:00', days: ALL }] },
        { pageId: 'visit', enabled: true, validFrom: '2026-12-26', validUntil: '2026-12-26', exclusive: true, windows: [] },
      ],
    };
    deepEqual(eligiblePages(pl, at('2026-12-27', '12:00')), { pageIds: [], fallback: true, builtin: true });
    const v = validatePlaylist({ version: 1, ...pl }, [{ id: 'morning' }, { id: 'visit' }]);
    ok(v.global.some((g) => g.code === 'noFallbackPage'), 'a dated page does not count as fallback');
  },
  'expired: the range ends before today in the target zone'() {
    ok(isExpired({ validUntil: '2026-12-26' }, '2026-12-27'));
    ok(!isExpired({ validUntil: '2026-12-26' }, '2026-12-26'));
    ok(!isExpired({ validFrom: '2026-12-26' }, '2030-01-01'));
    // 2026-12-26T23:30Z is already the 27th in Berlin, still the 26th in New York
    equal(todayIn('Europe/Berlin', new Date('2026-12-26T23:30:00Z')), '2026-12-27');
    equal(todayIn('America/New_York', new Date('2026-12-26T23:30:00Z')), '2026-12-26');
  },
  'normalizePlaylist keeps the new fields and fills defaults'() {
    const n = normalizePlaylist(
      { version: 2, entries: [{ pageId: 'a', enabled: true, validFrom: '2026-12-26', validUntil: '2026-12-26', exclusive: true, expired: false, windows: [{ start: '00:00', end: '24:00', days: ['SAT'], refreshMinutes: 5 }, { start: '07:00', end: '08:00', days: ['MON'] }] }] },
      [{ id: 'a' }],
    );
    deepEqual(n.entries[0], {
      pageId: 'a',
      enabled: true,
      validFrom: '2026-12-26',
      validUntil: '2026-12-26',
      exclusive: true,
      windows: [
        { start: '00:00', end: '24:00', days: ['SAT'], refreshMinutes: 5 },
        { start: '07:00', end: '08:00', days: ['MON'], refreshMinutes: null },
      ],
    });
  },
};
