// Wall time <-> instant in an IANA time zone, via Intl only (no secure-context APIs, no libraries). Pure, tested.
// Used for P4: times the user enters (preview "Zeitpunkt", playlist checker) are wall times of the TARGET's zone.

const WEEKDAY = { Mon: 'MON', Tue: 'TUE', Wed: 'WED', Thu: 'THU', Fri: 'FRI', Sat: 'SAT', Sun: 'SUN' };
const fmtCache = new Map();

function formatter(timeZone) {
  if (!fmtCache.has(timeZone)) {
    fmtCache.set(
      timeZone,
      new Intl.DateTimeFormat('en-US', {
        timeZone,
        hourCycle: 'h23',
        year: 'numeric',
        month: '2-digit',
        day: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
        second: '2-digit',
        weekday: 'short',
      }),
    );
  }
  return fmtCache.get(timeZone);
}

/** Local wall time of an instant: { wall: 'YYYY-MM-DDTHH:mm', weekday: 'MON'…, minutes } */
export function instantToWall(date, timeZone) {
  const p = Object.fromEntries(formatter(timeZone).formatToParts(date).map((x) => [x.type, x.value]));
  const hour = p.hour === '24' ? '00' : p.hour;
  return {
    wall: `${p.year}-${p.month}-${p.day}T${hour}:${p.minute}`,
    weekday: WEEKDAY[p.weekday],
    minutes: Number(hour) * 60 + Number(p.minute),
  };
}

/** Parses 'YYYY-MM-DDTHH:mm' (datetime-local value) -> {weekday, minutes} without any time zone math. */
export function wallParts(wall) {
  const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/.exec(String(wall || ''));
  if (!m) return null;
  const [, y, mo, d, hh, mm] = m.map(Number);
  const day = new Date(Date.UTC(y, mo - 1, d)).getUTCDay(); // 0 = Sunday
  return { weekday: ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'][day], minutes: hh * 60 + mm };
}

function wallToUtcGuess(wall) {
  const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/.exec(wall);
  if (!m) return NaN;
  const [, y, mo, d, hh, mm] = m.map(Number);
  return Date.UTC(y, mo - 1, d, hh, mm);
}

/**
 * Wall time in `timeZone` -> Date (P2 semantics):
 *  - normal: the unique instant;
 *  - repeated hour (DST end): the first occurrence;
 *  - skipped hour (DST start): the first valid instant after the gap.
 * Returns null for malformed input.
 */
export function wallToInstant(wall, timeZone) {
  const guess = wallToUtcGuess(wall);
  if (Number.isNaN(guess)) return null;
  const target = wall.slice(0, 16);
  const offsetAt = (t) => wallToUtcGuess(instantToWall(new Date(t), timeZone).wall) - t; // local - UTC in ms
  const offsets = [...new Set([offsetAt(guess - 86400000), offsetAt(guess), offsetAt(guess + 86400000)])];
  const exact = offsets
    .map((o) => guess - o)
    .filter((t) => instantToWall(new Date(t), timeZone).wall === target)
    .sort((a, b) => a - b);
  if (exact.length) return new Date(exact[0]);
  // gap: first instant whose wall time is >= the requested one
  let t = Math.min(...offsets.map((o) => guess - o));
  for (let i = 0; i < 24 * 60; i += 1, t += 60000) {
    if (instantToWall(new Date(t), timeZone).wall >= target) return new Date(t);
  }
  return null;
}
