// Pure logic of the target settings form (no DOM, no fetch): target JSON -> form values -> PUT body,
// and the pages named by a "does not fit" 409. Tested by editor/tests/review-fe.test.js.
// The server (TargetData) validates every value; the form only offers sensible choices.

export const ROTATIONS = [0, 90, 180, 270];
export const FOOTER_CORNERS = ['bottom-right', 'bottom-left', 'top-right', 'top-left'];
/** Offered image languages; a stored tag outside this list stays selectable (the server accepts any de/en tag). */
export const LOCALES = ['de-DE', 'en-GB', 'en-US'];

/**
 * Refresh hints offered in the form, in seconds (M9 battery review: 30 minutes is the default and the recommendation;
 * module refresh windows such as departure times are denser on their own). A stored other value stays selectable.
 */
export const REFRESH_OPTIONS = [300, 600, 900, 1200, 1800, 3600, 7200, 10800, 21600, 43200, 86400];
export const DEFAULT_REFRESH_SECONDS = 1800;
export const DEFAULT_QUIET_HOURS = {start: '23:00', end: '05:00'};

/** Refresh options for the select: the offered ones plus the current value if it is another one. */
export function refreshOptions(current) {
  const value = Number(current);
  return REFRESH_OPTIONS.includes(value) || !Number.isInteger(value) || value <= 0
    ? [...REFRESH_OPTIONS] : [...REFRESH_OPTIONS, value].sort((a, b) => a - b);
}

/** {minutes: n} or {hours: n} or {seconds: n} for the label of a refresh option. */
export function refreshLabelParts(seconds) {
  if (seconds % 3600 === 0) return {unit: 'hours', amount: seconds / 3600};
  if (seconds % 60 === 0) return {unit: 'minutes', amount: seconds / 60};
  return {unit: 'seconds', amount: seconds};
}

/** The editable values of a target (GET /api/admin/targets/{id}) as strings and booleans for the form controls. */
export function targetFormValues(target) {
  return {
    name: target.name ?? '',
    width: String(target.width ?? 1072),
    height: String(target.height ?? 1448),
    rotation: String(target.rotation ?? 0),
    grayLevels: String(target.grayLevels ?? 16),
    locale: target.locale ?? 'de-DE',
    timezone: target.timezone ?? 'Europe/Berlin',
    refreshSeconds: String(target.refreshSeconds ?? DEFAULT_REFRESH_SECONDS),
    quietEnabled: !!target.quietHours,
    quietStart: target.quietHours?.start ?? DEFAULT_QUIET_HOURS.start,
    quietEnd: target.quietHours?.end ?? DEFAULT_QUIET_HOURS.end,
    footerEnabled: target.footerEnabled !== false,
    footerCorner: target.footerCorner ?? 'bottom-right',
    footerBattery: !!target.footerBattery,
  };
}

/** Locale options for the select: the offered ones plus the current tag if it is another one. */
export function localeOptions(current) {
  return LOCALES.includes(current) || !current ? [...LOCALES] : [...LOCALES, current];
}

function integer(text) {
  const value = String(text ?? '').trim();
  // not a whole number: sent as text, so the server answers 400 naming the field (JSON null would mean "unchanged")
  return /^-?\d+$/.test(value) ? Number(value) : value;
}

/** The PUT /api/admin/targets/{id} body for form values (only the fields of this form; lat/lon are kept). */
export function targetUpdateBody(values) {
  return {
    name: String(values.name ?? '').trim(),
    width: integer(values.width),
    height: integer(values.height),
    rotation: integer(values.rotation),
    grayLevels: integer(values.grayLevels),
    locale: values.locale,
    timezone: String(values.timezone ?? '').trim(),
    refreshSeconds: integer(values.refreshSeconds),
    footerEnabled: !!values.footerEnabled,
    footerCorner: values.footerCorner,
    footerBattery: !!values.footerBattery,
    // the server validates the times (400 naming quietHours); a time input always gives HH:MM
    quietHours: values.quietEnabled ? {start: String(values.quietStart ?? '').trim(), end: String(values.quietEnd ?? '').trim()}
      : null,
  };
}

/**
 * The battery plan of a target (GET /api/admin/targets: refreshPlan {schedule, wakesPerDay, awakeSecondsPerWake,
 * batteryDays}) as numbers for the text, or null if the server sent none.
 */
export function refreshPlanParts(plan) {
  if (!plan || typeof plan.wakesPerDay !== 'number' || typeof plan.batteryDays !== 'number') {
    return null;
  }
  return {wakes: Math.round(plan.wakesPerDay), days: plan.batteryDays, weeks: Math.floor(plan.batteryDays / 7)};
}

/**
 * Page names of a 409 "the widgets of some pages do not fit into the new grid" (body {code: conflict,
 * current: {pages: [{id, name}]}}); null for any other error.
 */
export function unfitPages(error) {
  if (!error || error.status !== 409 || !error.current || !Array.isArray(error.current.pages)) {
    return null;
  }
  return error.current.pages.map((page) => page.name);
}

/** The kindle-dash files of a target (GET /api/admin/targets/{id}/kindle-dash/<file>, see kindle/README.md). */
export const KINDLE_DASH_FILES = ['inkboard-kindle.zip', 'fetch-dashboard.sh', 'env.sh'];

/**
 * The API path of one kindle-dash file of a target; `server` (the URL the Kindle reaches Inkboard at) is sent only
 * when given, otherwise the server uses the address of the request.
 */
export function kindleDashPath(targetId, file, server) {
  if (!KINDLE_DASH_FILES.includes(file)) {
    throw new Error('unknown kindle-dash file: ' + file);
  }
  const base = '/admin/targets/' + encodeURIComponent(targetId) + '/kindle-dash/' + file;
  const value = String(server ?? '').trim();
  return value ? base + '?server=' + encodeURIComponent(value) : base;
}

/**
 * Suggested server URL for the Kindle: the page's origin when it is plain HTTP (the LAN address), else empty (an
 * HTTPS page is usually a reverse proxy the Kindle cannot use; the user enters the LAN address).
 */
export function suggestedServerUrl(origin) {
  return /^http:\/\//.test(String(origin ?? '')) ? String(origin) : '';
}
