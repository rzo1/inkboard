// Pure logic of the section "Wetter" (weather): no DOM, no fetch. Unit tested in ui/tests/weather.test.js.
//
// Data shapes are those of the weather module's admin API (inkboard-module-weather, WeatherResource and
// WarningsResource):
//   GET /api/admin/weather          {catalog, refreshIntervalMinutes, staleAfterMinutes, attribution, targets, stations}
//   GET /api/admin/weather/warnings {settings, attribution, locations, targetsWithoutLocation}

/** The forecast states of the server (ForecastSnapshot.Status). */
export const FORECAST_STATUS = ['FRESH', 'STALE', 'MISSING'];

/** Station ids as the server accepts them (DwdEndpoints.isValidStationId): 4-5 letters or digits. */
export const STATION_ID = /^[A-Za-z0-9]{4,5}$/;

/** Map station id -> station entry of the overview (with its forecast snapshot). */
export function stationsById(overview) {
  const map = new Map();
  for (const s of overview?.stations ?? []) map.set(s.id, s);
  return map;
}

/**
 * The state of one device's weather, for the list chip, the amber card and the detail page.
 * kind: 'fresh' | 'stale' | 'missing' | 'noLocation' | 'catalogMissing'
 * tone: chip tone ('ok' | 'warn' | 'muted')
 * problem: true when the device needs attention (no station, or the forecast is old)
 * @param {object} target an entry of overview.targets
 * @param {Map<string, object>} byId see stationsById
 */
export function weatherState(target, byId) {
  if (!target?.station) {
    const kind = target?.problem === 'CATALOG_MISSING' ? 'catalogMissing' : 'noLocation';
    return { kind, tone: kind === 'noLocation' ? 'warn' : 'muted', problem: true, forecast: null, refreshing: false };
  }
  const forecast = byId?.get(target.station.id)?.forecast ?? null;
  const status = FORECAST_STATUS.includes(forecast?.status) ? forecast.status : 'MISSING';
  const kind = status === 'FRESH' ? 'fresh' : status === 'STALE' ? 'stale' : 'missing';
  return {
    kind,
    tone: kind === 'fresh' ? 'ok' : kind === 'stale' ? 'warn' : 'muted',
    // "no data yet" right after a start is normal; it only needs attention once a fetch failed
    problem: kind === 'stale' || (kind === 'missing' && !!forecast?.lastError),
    forecast,
    refreshing: !!forecast?.refreshing,
  };
}

/** Icon of a state chip (shape plus text: never colour alone). */
export function stateIcon(kind) {
  return { fresh: 'check-circle', stale: 'exclamation-triangle-fill', missing: 'hourglass-split', noLocation: 'geo-alt', catalogMissing: 'hourglass-split' }[kind] ?? 'info-circle';
}

/** Targets whose weather needs attention, in list order. */
export function problemTargets(overview) {
  const byId = stationsById(overview);
  return (overview?.targets ?? []).filter((t) => weatherState(t, byId).problem);
}

/** Text of an API attribution object ({de, en}) in the UI language, German as the fallback. */
export function localized(text, lang) {
  if (!text) return '';
  if (typeof text === 'string') return text;
  return text[lang] || text.de || '';
}

/**
 * Checks the warnings interval as typed. Returns null when it is fine, else {key, params} of a message.
 * @param {string} value raw input
 * @param {{minIntervalMinutes: number, maxIntervalMinutes: number}} settings
 */
export function intervalProblem(value, settings) {
  const min = settings?.minIntervalMinutes ?? 10;
  const max = settings?.maxIntervalMinutes ?? 60;
  const text = String(value ?? '').trim();
  if (!text) return { key: 'common.validation.required', params: {} };
  if (!/^\d+$/.test(text)) return { key: 'weather.warnings.intervalInvalid', params: { min, max } };
  const n = Number(text);
  if (n < min || n > max) return { key: 'weather.warnings.intervalInvalid', params: { min, max } };
  return null;
}

/** Badge text of a warning: the rank (CAP level, at least 3 for a Vorabinformation) or '!' for a preliminary one. */
export function warningBadge(warning) {
  if (warning?.kind === 'PRELIMINARY') return '!';
  return String(warning?.rank ?? warning?.level ?? '');
}

/** Tone of a warning badge: levels 3+ (and preliminary ones) are severe. */
export function warningTone(warning) {
  const rank = Number(warning?.rank ?? warning?.level ?? 0);
  return warning?.kind === 'PRELIMINARY' || rank >= 3 ? 'danger' : 'warn';
}

/** Number of warnings over all locations. */
export function warningCount(warnings) {
  return (warnings?.locations ?? []).reduce((n, l) => n + (l.warnings?.length ?? 0), 0);
}

/**
 * Query of the station search (GET /api/admin/weather/stations): q when typed, the device's location when known
 * (nearest stations without q, distances with q). null when there is nothing to search.
 */
export function stationQuery(text, target, limit = 15) {
  const q = String(text ?? '').trim().slice(0, 100);
  const located = Number.isFinite(target?.latitude) && Number.isFinite(target?.longitude);
  if (!q && !located) return null;
  const query = { limit: String(limit) };
  if (q) query.q = q;
  if (located) {
    query.lat = String(target.latitude);
    query.lon = String(target.longitude);
  }
  return query;
}

/**
 * Wraps an async function so that only the result of the latest call is delivered: a slow answer to an older search
 * never replaces the hits of a newer one. `run(...args)` resolves `{stale: true}` for superseded calls, else
 * `{stale: false, value}`; errors of the latest call are thrown, errors of older calls are swallowed.
 */
export function latestOnly(fn) {
  let seq = 0;
  return async (...args) => {
    const mine = ++seq;
    try {
      const value = await fn(...args);
      return mine === seq ? { stale: false, value } : { stale: true };
    } catch (err) {
      if (mine !== seq) return { stale: true };
      throw err;
    }
  };
}

/** Haversine distance in km (the server's GeoMath; used by the mock). */
export function haversineKm(lat1, lon1, lat2, lon2) {
  const r = 6371.0088;
  const rad = (d) => (d * Math.PI) / 180;
  const dLat = rad(lat2 - lat1);
  const dLon = rad(lon2 - lon1);
  const a = Math.sin(dLat / 2) ** 2 + Math.cos(rad(lat1)) * Math.cos(rad(lat2)) * Math.sin(dLon / 2) ** 2;
  return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
}
