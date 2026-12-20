// Pure logic of the section "Geräte" (no DOM, no fetch; unit tested under node in ui/tests/devices.test.js):
// target JSON -> form values -> PUT body, refresh options, status helpers (flags, battery trend, Wi-Fi, uptime,
// script), playlist window texts, the wall time for the "what shows now" check, the kindle-dash download paths.
// The server validates every value (TargetData, Playlist); the form only offers sensible choices.

export const ROTATIONS = [0, 90, 180, 270];
export const FOOTER_CORNERS = ['bottom-right', 'bottom-left', 'top-right', 'top-left'];
/** Offered image languages; a stored tag outside this list stays selectable (the server accepts any de/en tag). */
export const LOCALES = ['de-DE', 'en-GB', 'en-US'];
/** Refresh hints in seconds (30 minutes is the default and the battery recommendation). */
export const REFRESH_OPTIONS = [300, 600, 900, 1200, 1800, 3600, 7200, 10800, 21600, 43200, 86400];
export const DEFAULT_REFRESH_SECONDS = 1800;
export const DEFAULT_QUIET_HOURS = { start: '23:00', end: '05:00' };
/** Per-window refresh override in minutes (server: 1..30, null = the device's normal schedule). */
export const WINDOW_REFRESH_OPTIONS = [1, 2, 3, 5, 10, 15, 20, 30];
/** Battery at or below this level and not charging: BATTERY_LOW (server: TelemetryPolicy.BATTERY_LOW_PERCENT). */
export const BATTERY_LOW_PERCENT = 20;
/** The kindle-dash files of a target (GET /api/admin/targets/{id}/kindle-dash/<file>). */
export const KINDLE_DASH_FILES = ['inkboard-kindle.zip', 'fetch-dashboard.sh', 'env.sh'];
/** Values of `lastResult` the fetch script reports (kindle/README.md "Telemetry sources"). */
export const LAST_RESULTS = ['ok', 'size', 'png', 'http4xx', 'http5xx', 'net', 'timeout'];

/** Refresh options for the select: the offered ones plus the current value if it is another one. */
export function refreshOptions(current) {
  const value = Number(current);
  return REFRESH_OPTIONS.includes(value) || !Number.isInteger(value) || value <= 0
    ? [...REFRESH_OPTIONS] : [...REFRESH_OPTIONS, value].sort((a, b) => a - b);
}

/** {unit: 'hours'|'minutes'|'seconds', amount} for the label of a refresh interval. */
export function refreshLabelParts(seconds) {
  const s = Number(seconds);
  if (s % 3600 === 0) return { unit: 'hours', amount: s / 3600 };
  if (s % 60 === 0) return { unit: 'minutes', amount: s / 60 };
  return { unit: 'seconds', amount: s };
}

/** Locale options for the select: the offered ones plus the current tag if it is another one. */
export function localeOptions(current) {
  return LOCALES.includes(current) || !current ? [...LOCALES] : [...LOCALES, current];
}

/** A stored coordinate as the form shows it: the decimal comma in German ("50,52"), full precision, no grouping. */
export function formatCoordinate(value, uiLang = 'de') {
  if (value === null || value === undefined || value === '' || !Number.isFinite(Number(value))) return '';
  const s = String(Number(value));
  return uiLang === 'de' ? s.replace('.', ',') : s;
}

/**
 * The editable values of a target (GET /api/admin/targets/{id}) as strings and booleans for the form controls.
 * `uiLang` formats the coordinates (parseCoordinate reads both forms back).
 */
export function formValues(target, uiLang = 'en') {
  return {
    name: target.name ?? '',
    rotation: String(target.rotation ?? 0),
    locale: target.locale ?? 'de-DE',
    timezone: target.timezone ?? 'Europe/Berlin',
    footerEnabled: target.footerEnabled !== false,
    footerCorner: target.footerCorner ?? 'bottom-right',
    footerBattery: !!target.footerBattery,
    latitude: formatCoordinate(target.latitude, uiLang),
    longitude: formatCoordinate(target.longitude, uiLang),
    refreshSeconds: String(target.refreshSeconds ?? DEFAULT_REFRESH_SECONDS),
    quietEnabled: !!target.quietHours,
    quietStart: target.quietHours?.start ?? DEFAULT_QUIET_HOURS.start,
    quietEnd: target.quietHours?.end ?? DEFAULT_QUIET_HOURS.end,
    width: String(target.width ?? 1072),
    height: String(target.height ?? 1448),
    grayLevels: String(target.grayLevels ?? 16),
  };
}

function integer(text) {
  const value = String(text ?? '').trim();
  // not a whole number: sent as text, so the server answers 400 naming the field (JSON null would mean "unchanged")
  return /^-?\d+$/.test(value) ? Number(value) : value;
}

/**
 * A coordinate typed by a user ("49,07" or "49.07"): a number, null when empty, NaN when not a number or outside
 * ±limit.
 */
export function parseCoordinate(text, limit) {
  const s = String(text ?? '').trim().replace(',', '.');
  if (s === '') return null;
  if (!/^[-+]?\d+(\.\d+)?$/.test(s)) return Number.NaN;
  const n = Number(s);
  return Math.abs(n) <= limit ? n : Number.NaN;
}

/** Problem of the location fields: 'both' (only one given), 'latitude'/'longitude' (invalid) or null. */
export function locationProblem(lat, lon) {
  const a = parseCoordinate(lat, 90);
  const b = parseCoordinate(lon, 180);
  if (Number.isNaN(a)) return 'latitude';
  if (Number.isNaN(b)) return 'longitude';
  if ((a === null) !== (b === null)) return 'both';
  return null;
}

/**
 * The PUT /api/admin/targets/{id} body of the device detail form (all fields of the form), with the settings
 * `version` the form is based on when given (a stale one answers 409 conflict instead of overwriting).
 */
export function updateBody(values, version) {
  return {
    ...(Number.isInteger(version) ? { version } : {}),
    name: String(values.name ?? '').trim(),
    rotation: integer(values.rotation),
    locale: values.locale,
    timezone: String(values.timezone ?? '').trim(),
    footerEnabled: !!values.footerEnabled,
    footerCorner: values.footerCorner,
    footerBattery: !!values.footerBattery,
    latitude: parseCoordinate(values.latitude, 90),
    longitude: parseCoordinate(values.longitude, 180),
    refreshSeconds: integer(values.refreshSeconds),
    quietHours: values.quietEnabled
      ? { start: String(values.quietStart ?? '').trim(), end: String(values.quietEnd ?? '').trim() } : null,
    width: integer(values.width),
    height: integer(values.height),
    grayLevels: integer(values.grayLevels),
  };
}

/**
 * Page names of a 409 "the widgets of some pages do not fit into the new grid" (body {code: conflict,
 * current: {pages: [{id, name}]}}); null for any other error.
 */
export function unfitPages(error) {
  if (!error || error.status !== 409 || !error.current || !Array.isArray(error.current.pages)) return null;
  return error.current.pages.map((page) => page.name);
}

// ------------------------------------------------------------------ status

/** Server flag -> warning chip kind of the components ('BATTERY_LOW' -> 'batteryLow'). */
export function flagKind(flag) {
  return String(flag).toLowerCase().replace(/_([a-z])/g, (_, c) => c.toUpperCase());
}

/** The state of a target (GET /api/admin/targets: status {state, flags}). */
export function stateOf(target) {
  return target?.status?.state ?? 'NEVER_SEEN';
}

/** Warning kinds of a target: ['batteryLow', 'scriptOutdated', 'resolutionMismatch'] in server order. */
export function warningsOf(target) {
  return (target?.status?.flags ?? []).map(flagKind);
}

/** True when a device needs attention: late, offline, or any warning. "Never seen" alone is no problem. */
export function hasProblem(target) {
  const state = stateOf(target);
  return state === 'LATE' || state === 'OFFLINE' || warningsOf(target).length > 0;
}

/** Uptime in seconds as [amount, unit] parts, largest first, at most two: 93784 -> [[1,'d'],[2,'h']]. */
export function uptimeParts(seconds) {
  if (seconds === null || seconds === undefined || !Number.isFinite(Number(seconds)) || Number(seconds) < 0) return [];
  const s = Math.floor(Number(seconds));
  const d = Math.floor(s / 86400);
  const h = Math.floor((s % 86400) / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (d) return h ? [[d, 'd'], [h, 'h']] : [[d, 'd']];
  if (h) return m ? [[h, 'h'], [m, 'min']] : [[h, 'h']];
  return [[m, 'min']];
}

/** Wi-Fi signal (0-100 %) as bars 0-4, or null when unknown. */
export function wifiBars(percent) {
  if (percent === null || percent === undefined || !Number.isFinite(Number(percent))) return null;
  const p = Math.max(0, Math.min(100, Number(percent)));
  return p === 0 ? 0 : Math.min(4, Math.ceil(p / 25));
}

/** {version, expected}: expected is set only when the reported version is older; null when none was reported. */
export function scriptLabel(script, expected) {
  if (script === null || script === undefined) return null;
  return Number.isFinite(Number(expected)) && Number(script) < Number(expected)
    ? { version: script, expected } : { version: script, expected: null };
}

/**
 * The battery trend of the last `days` days ending at `now` as SVG geometry in a width x height box (100 % at the
 * top): {points: 'x,y …', area: 'M… Z' (filled area under the line), charging: [[x1, x2]], first, last, min, max,
 * lowY} or null with fewer than 2 samples in the window.
 */
/** The valid battery samples of the last `days` days up to `now`, oldest first ({t, level, charging}). Pure. */
export function batterySamples(history, now, days = 7) {
  const end = new Date(now).getTime();
  const start = end - days * 86400 * 1000;
  return (history || [])
    .map((s) => ({ t: new Date(s.time).getTime(), level: Number(s.level), charging: s.charging === true }))
    .filter((s) => Number.isFinite(s.t) && s.t >= start && s.t <= end && Number.isFinite(s.level))
    .sort((a, b) => a.t - b.t);
}

export function batteryTrend(history, now, width = 280, height = 56, days = 7) {
  const end = new Date(now).getTime();
  const start = end - days * 86400 * 1000;
  const samples = batterySamples(history, now, days);
  if (samples.length < 2) return null;
  const round = (v) => Math.round(v * 10) / 10;
  const x = (t) => round(((t - start) / (end - start)) * width);
  const y = (level) => round(height - (Math.max(0, Math.min(100, level)) / 100) * height);
  const charging = [];
  for (let i = 0; i < samples.length - 1; i += 1) {
    if (samples[i].charging) charging.push([x(samples[i].t), x(samples[i + 1].t)]);
  }
  const pts = samples.map((s) => [x(s.t), y(s.level)]);
  const levels = samples.map((s) => s.level);
  return {
    points: pts.map(([px, py]) => `${px},${py}`).join(' '),
    area: `M${pts[0][0]},${height} ${pts.map(([px, py]) => `L${px},${py}`).join(' ')} L${pts[pts.length - 1][0]},${height} Z`,
    charging,
    first: levels[0],
    last: levels[levels.length - 1],
    min: Math.min(...levels),
    max: Math.max(...levels),
    lowY: y(BATTERY_LOW_PERCENT),
  };
}

// ------------------------------------------------------------------ playlist

/** "06:00–09:00" of a window. */
export function windowTimes(w) {
  return `${w.start}–${w.end}`;
}

/** Wall time of `date` in `timeZone` as 'YYYY-MM-DDTHH:mm' (the "at" of POST …/playlist/check). */
export function wallTime(date, timeZone) {
  let p;
  try {
    p = Object.fromEntries(new Intl.DateTimeFormat('en-GB', {
      timeZone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
    }).formatToParts(new Date(date)).map((x) => [x.type, x.value]));
  } catch {
    return wallTime(date, 'UTC');
  }
  return `${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}`;
}

/**
 * Applies the window sheet to a playlist entry (a copy is returned): replaces window `index` (or appends with -1, or
 * removes with `remove`) and sets the entry's date range and exclusive flag when given.
 */
export function applyWindow(entry, index, win, o = {}) {
  const windows = entry.windows.map((w) => ({ ...w, days: [...w.days] }));
  if (o.remove) {
    if (index >= 0 && index < windows.length) windows.splice(index, 1);
  } else if (win) {
    if (index >= 0 && index < windows.length) windows[index] = win;
    else windows.push(win);
  }
  const out = { ...entry, windows };
  if ('validFrom' in o) out.validFrom = o.validFrom || null;
  if ('validUntil' in o) out.validUntil = o.validUntil || null;
  if ('exclusive' in o) out.exclusive = o.exclusive === true;
  return out;
}

/** Finds the window in `entry` that equals `win` (start, end, days, refresh): its index, or -1. */
export function findWindow(entry, win) {
  const key = (w) => JSON.stringify([w.start, w.end, [...(w.days ?? [])], w.refreshMinutes ?? null]);
  const k = key(win);
  return entry.windows.findIndex((w) => key(w) === k);
}

// ------------------------------------------------------------------ Kindle setup

/**
 * The API path of one kindle-dash file of a target; `server` (the URL the Kindle reaches Inkboard at) is sent only
 * when given, otherwise the server uses the address of the request.
 */
export function kindleDashPath(targetId, file, server) {
  if (!KINDLE_DASH_FILES.includes(file)) throw new Error(`unknown kindle-dash file: ${file}`);
  const base = `/api/admin/targets/${encodeURIComponent(targetId)}/kindle-dash/${file}`;
  const value = String(server ?? '').trim();
  return value ? `${base}?server=${encodeURIComponent(value)}` : base;
}

/**
 * Suggested server URL for the Kindle: the page's origin when it is plain HTTP (the LAN address), else empty (an
 * HTTPS page is usually a reverse proxy the Kindle cannot use; the user enters the LAN address).
 */
export function suggestedServerUrl(origin) {
  return /^http:\/\//.test(String(origin ?? '')) ? String(origin) : '';
}

/** True for empty or http(s)://host[:port][/] (what the server accepts as `server`: no path, credentials, query). */
export function validServerUrl(text) {
  const s = String(text ?? '').trim();
  if (s === '') return true;
  try {
    const u = new URL(s);
    return (u.protocol === 'http:' || u.protocol === 'https:') && !!u.hostname && !u.username && !u.password && !u.search
      && !u.hash && (u.pathname === '' || u.pathname === '/') && !/[?#]/.test(s);
  } catch {
    return false;
  }
}

/** The editor URL of a page (relative to /ui/); `mock` keeps the editor in mock mode. */
export function editorHref(targetId, pageId, mock = false) {
  const q = new URLSearchParams({ target: targetId });
  if (pageId) q.set('page', pageId);
  if (mock) q.set('mock', '1');
  return `../editor/index.html?${q}`;
}
