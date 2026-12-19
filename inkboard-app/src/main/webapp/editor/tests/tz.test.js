import { equal, deepEqual } from './assert.js';
import { instantToWall, wallParts, wallToInstant } from '../../lib/tz.js';

const iso = (d) => (d ? d.toISOString() : null);

export const tests = {
  'wallParts: weekday and minutes without time zone math'() {
    deepEqual(wallParts('2026-12-07T07:30'), { weekday: 'MON', minutes: 450 });
    deepEqual(wallParts('2026-12-06T23:59'), { weekday: 'SUN', minutes: 1439 });
    equal(wallParts('garbage'), null);
  },
  'instantToWall in the target zone'() {
    deepEqual(instantToWall(new Date('2026-12-06T23:30:00Z'), 'Europe/Berlin'), { wall: '2026-12-07T00:30', weekday: 'MON', minutes: 30 });
    deepEqual(instantToWall(new Date('2026-12-06T23:30:00Z'), 'UTC'), { wall: '2026-12-06T23:30', weekday: 'SUN', minutes: 1410 });
  },
  'P4 wallToInstant: normal times in winter and summer'() {
    equal(iso(wallToInstant('2026-12-07T07:30', 'Europe/Berlin')), '2026-12-07T06:30:00.000Z');
    equal(iso(wallToInstant('2026-07-07T07:30', 'Europe/Berlin')), '2026-07-07T05:30:00.000Z');
    equal(iso(wallToInstant('2026-12-07T07:30', 'Pacific/Kiritimati')), '2026-12-06T17:30:00.000Z');
    equal(iso(wallToInstant('2026-12-07T07:30', 'America/New_York')), '2026-12-07T12:30:00.000Z');
  },
  'P2 wallToInstant: skipped hour -> first instant after the gap'() {
    equal(iso(wallToInstant('2026-03-29T02:30', 'Europe/Berlin')), '2026-03-29T01:00:00.000Z'); // 03:00 CEST
  },
  'P2 wallToInstant: repeated hour -> first occurrence'() {
    equal(iso(wallToInstant('2026-10-25T02:30', 'Europe/Berlin')), '2026-10-25T00:30:00.000Z'); // 02:30 CEST
  },
  'wallToInstant rejects malformed input'() {
    equal(wallToInstant('', 'Europe/Berlin'), null);
  },
};
