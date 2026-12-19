// Schedule of a message ({from, until, days, start, end}, the server's JSON) for the form and the
// list's one-line summary. Pure functions; the server validates and evaluates (target time zone,
// 24:00 as an end, overnight windows belong to their start day, DST).

export const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

/** True if a schedule restricts anything. */
export function isRestricted(schedule) {
  return Boolean(schedule && (schedule.from || schedule.until || (schedule.days && schedule.days.length)
    || schedule.start || schedule.end));
}

/** Weekdays as ranges: MON..FRI -> "Mo–Fr", MON,WED -> "Mo, Mi". dayName(code) gives the short name. */
export function formatDays(days, dayName) {
  const set = new Set(days || []);
  if (set.size === 0 || set.size === 7) return '';
  const parts = [];
  let i = 0;
  while (i < 7) {
    if (!set.has(DAYS[i])) {
      i += 1;
      continue;
    }
    let j = i;
    while (j + 1 < 7 && set.has(DAYS[j + 1])) j += 1;
    if (j - i >= 2) parts.push(`${dayName(DAYS[i])}–${dayName(DAYS[j])}`);
    else for (let k = i; k <= j; k += 1) parts.push(dayName(DAYS[k]));
    i = j + 1;
  }
  return parts.join(', ');
}

function formatDate(iso, language) {
  const [y, m, d] = iso.split('-');
  return language === 'de' ? `${d}.${m}.${y}` : `${d}/${m}/${y}`;
}

/**
 * One line: "Mo–Fr · 06:00–09:00 · 01.12.2026 – 24.12.2026", or always (empty schedule).
 * labels: {always, from, until, dayName(code)}.
 */
export function summary(schedule, labels, language = 'de') {
  if (!isRestricted(schedule)) return labels.always;
  const parts = [];
  const days = formatDays(schedule.days, labels.dayName);
  if (days) parts.push(days);
  if (schedule.start && schedule.end) parts.push(`${schedule.start}–${schedule.end}`);
  if (schedule.from && schedule.until) {
    parts.push(`${formatDate(schedule.from, language)} – ${formatDate(schedule.until, language)}`);
  } else if (schedule.from) {
    parts.push(`${labels.from} ${formatDate(schedule.from, language)}`);
  } else if (schedule.until) {
    parts.push(`${labels.until} ${formatDate(schedule.until, language)}`);
  }
  return parts.join(' · ');
}

/**
 * The schedule JSON from the form's values ({enabled, from, until, days[], start, end}) or null,
 * plus client-side problems (keys as the server's: schedule.start ...). The server checks again.
 */
export function scheduleFromForm(values) {
  const problems = {};
  if (!values.enabled) return { schedule: null, problems };
  const start = (values.start || '').trim();
  const end = (values.end || '').trim();
  if (start && !TIME.test(start)) problems['schedule.start'] = 'time';
  if (end && !TIME.test(end) && end !== '24:00') problems['schedule.end'] = 'time';
  if ((start === '') !== (end === '')) problems['schedule.end'] = 'both';
  else if (start && start === end) problems['schedule.end'] = 'same';
  if (values.from && values.until && values.until < values.from) problems['schedule.until'] = 'order';
  const schedule = {
    from: values.from || null,
    until: values.until || null,
    days: DAYS.filter((day) => (values.days || []).includes(day)),
    start: start || null,
    end: end || null,
  };
  return { schedule: isRestricted(schedule) ? schedule : null, problems };
}
