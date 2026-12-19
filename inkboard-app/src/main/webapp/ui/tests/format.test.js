import { equal, ok } from './assert.js';
import { formatDate, formatTime, formatDateTime, formatRelative, formatWeekday, formatWeekdays, formatPercent, formatNumber, isoDay, addDays, toDate, householdTimeZone, isTimeZone } from '../core/format.js';

const TZ = 'Europe/Berlin';
const AT = '2026-12-19T07:42:00+01:00';

export const tests = {
  'householdTimeZone: the zone most targets use, ties to the first, invalid and missing zones ignored'() {
    equal(householdTimeZone([{ timezone: 'Europe/Berlin' }, { timezone: 'America/New_York' }, { timezone: 'America/New_York' }]), 'America/New_York');
    equal(householdTimeZone([{ timezone: 'Europe/Berlin' }, { timezone: 'Asia/Tokyo' }]), 'Europe/Berlin');
    equal(householdTimeZone([{ timezone: 'Not/AZone' }, { timezone: '' }, {}, null]), undefined);
    equal(householdTimeZone([]), undefined);
    equal(householdTimeZone(undefined), undefined);
    ok(isTimeZone('Europe/Berlin'));
    ok(!isTimeZone('Mars/Olympus'));
  },
  'householdTimeZone decides "today": a phone in New York at 23:30 local is already the next day in Berlin'() {
    const instant = '2026-12-19T04:30:00Z'; // 23:30 on the 18th in New York, 05:30 on the 19th in Berlin
    equal(isoDay(instant, householdTimeZone([{ timezone: 'Europe/Berlin' }])), '2026-12-19');
    equal(isoDay(instant, 'America/New_York'), '2026-12-18');
  },
  'dates in the UI language, never ISO'() {
    equal(formatDate(AT, { lang: 'de', timeZone: TZ }), '19.12.2026');
    equal(formatDate(AT, { lang: 'en', timeZone: TZ }), '19/12/2026');
    equal(formatDate(AT, { lang: 'de', timeZone: TZ, style: 'dayLong' }), 'Samstag, 19. Dezember');
    ok(formatDate(AT, { lang: 'en', timeZone: TZ, style: 'dayLong' }).includes('Saturday'));
    ok(!/\d{4}-\d{2}-\d{2}/.test(formatDate(AT, { lang: 'de', timeZone: TZ, style: 'medium' })));
  },
  'a calendar date stays that day in every time zone'() {
    equal(formatDate('2026-12-19', { lang: 'de', timeZone: 'Pacific/Kiritimati' }), '19.12.2026');
    equal(formatDate('2026-12-19', { lang: 'de', timeZone: 'Pacific/Pago_Pago' }), '19.12.2026');
  },
  'times are 24 h in both languages'() {
    equal(formatTime('2026-12-19T18:05:00Z', { lang: 'de', timeZone: TZ }), '19:05');
    equal(formatTime('2026-12-19T18:05:00Z', { lang: 'en', timeZone: TZ }), '19:05');
    ok(formatDateTime(AT, { lang: 'de', timeZone: TZ }).includes('07:42'));
  },
  'relative times'() {
    const now = new Date(AT);
    const ago = (s) => new Date(now.getTime() - s * 1000);
    equal(formatRelative(ago(180), now, { lang: 'de' }), 'vor 3 Min.');
    equal(formatRelative(ago(180), now, { lang: 'en' }), '3 min ago');
    equal(formatRelative(ago(10), now, { lang: 'de' }), 'jetzt');
    equal(formatRelative(ago(2 * 86400), now, { lang: 'de' }), 'vorgestern');
  },
  'weekdays: names and compact ranges'() {
    equal(formatWeekday('MON', { lang: 'de' }), 'Mo');
    equal(formatWeekday('SUN', { lang: 'en' }), 'Sun');
    equal(formatWeekday('WED', { lang: 'de', width: 'long' }), 'Mittwoch');
    equal(formatWeekdays(['MON', 'TUE', 'WED', 'THU', 'FRI'], { lang: 'de' }), 'Mo–Fr');
    equal(formatWeekdays(['SAT', 'SUN'], { lang: 'de' }), 'Sa, So');
    equal(formatWeekdays(['MON', 'WED', 'FRI', 'SAT', 'SUN'], { lang: 'de' }), 'Mo, Mi, Fr–So');
    equal(formatWeekdays(['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'], { lang: 'de', everyDay: 'täglich' }), 'täglich');
    equal(formatWeekdays([], { lang: 'de' }), '');
  },
  'numbers and percent'() {
    equal(formatPercent(73, { lang: 'de' }).replace(/\s/g, ' '), '73 %'); // Intl uses a no-break space
    equal(formatPercent(73, { lang: 'en' }), '73%');
    equal(formatNumber(1234.5, { lang: 'de' }), '1.234,5');
    equal(formatPercent(null), '');
  },
  'isoDay and addDays (for API parameters)'() {
    equal(isoDay('2026-12-19T23:30:00Z', TZ), '2026-12-20');
    equal(addDays('2026-12-31', 1), '2027-01-01');
    equal(addDays('2026-03-29', -1), '2026-03-28');
    equal(toDate('nonsense'), null);
  },
};
