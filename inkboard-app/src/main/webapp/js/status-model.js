// Pure helpers of the status page (js/status.js): no DOM, unit tested under node (editor/tests/status.test.js).

/** Values of `lastResult` the fetch script reports (kindle/README.md "Telemetry sources"). */
export const LAST_RESULTS = ['ok', 'size', 'png', 'http4xx', 'http5xx', 'net', 'timeout'];

/** Uptime in seconds as [amount, unit] parts, largest first, at most two: 93784 -> [[1,'d'],[2,'h']]; 59 -> [[0,'min']]. */
export function uptimeParts(seconds) {
  if (seconds === null || seconds === undefined || !Number.isFinite(seconds) || seconds < 0) {
    return [];
  }
  const s = Math.floor(seconds);
  const d = Math.floor(s / 86400);
  const h = Math.floor((s % 86400) / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (d) {
    return h ? [[d, 'd'], [h, 'h']] : [[d, 'd']];
  }
  if (h) {
    return m ? [[h, 'h'], [m, 'min']] : [[h, 'h']];
  }
  return [[m, 'min']];
}

/** Wi-Fi signal (0-100 %) as bars 0-4, or null when unknown. */
export function wifiBars(percent) {
  if (percent === null || percent === undefined || !Number.isFinite(percent)) {
    return null;
  }
  const p = Math.max(0, Math.min(100, percent));
  return p === 0 ? 0 : Math.min(4, Math.ceil(p / 25));
}

/**
 * The battery trend as SVG polyline points in a width x height box: x by time over the last `days` days ending
 * at `now`, y by level (100 % at the top). Samples outside the window are dropped. Returns
 * {points: 'x,y x,y …', charging: [[x1, x2], …], first, last, min, max} or null when there are fewer than 2 samples.
 */
export function batteryTrend(history, now, width = 240, height = 48, days = 7) {
  const end = new Date(now).getTime();
  const start = end - days * 86400 * 1000;
  const samples = (history || [])
    .map((s) => ({t: new Date(s.time).getTime(), level: s.level, charging: s.charging === true}))
    .filter((s) => Number.isFinite(s.t) && s.t >= start && s.t <= end && Number.isFinite(s.level))
    .sort((a, b) => a.t - b.t);
  if (samples.length < 2) {
    return null;
  }
  const x = (t) => round(((t - start) / (end - start)) * width);
  const y = (level) => round(height - (Math.max(0, Math.min(100, level)) / 100) * height);
  const charging = [];
  for (let i = 0; i < samples.length - 1; i += 1) {
    if (samples[i].charging) {
      charging.push([x(samples[i].t), x(samples[i + 1].t)]);
    }
  }
  const levels = samples.map((s) => s.level);
  return {
    points: samples.map((s) => `${x(s.t)},${y(s.level)}`).join(' '),
    charging,
    first: samples[0].level,
    last: samples[samples.length - 1].level,
    min: Math.min(...levels),
    max: Math.max(...levels),
  };
}

function round(value) {
  return Math.round(value * 10) / 10;
}

/** {version, expected}: expected is set only when the reported version is older; null when none was reported. */
export function scriptLabel(script, expected) {
  if (script === null || script === undefined) {
    return null;
  }
  return script < expected ? {version: script, expected} : {version: script, expected: null};
}
