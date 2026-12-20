// Mock endpoints of the section "Einstellungen" (settings) for ?mock=1. Synthetic data only.
//
// Owned routes (rule 7): GET /api/admin/status (devices + data sources), GET /api/admin/backup, GET /api/admin/about,
// GET /api/admin/about/licenses/:id. The device part of the status comes from mock.state.devices (the devices
// section's targets with state and telemetry) when it is there, else from the editor mock's targets.
//
// The "Erweitert" page also edits settings whose endpoints other sections own and mock (calendar and waste time
// zones, photo limits, warning polling, meal slots): those come from ui/mock/calendar.js, waste.js, photos.js,
// weather.js and meals.js.
//
// Flags: ?fresh=1 (no sources, no devices), ?fail=<status>, ?backup=busy (the backup answers 409 like a second
// concurrent backup), ?backup=fail (500 backup_failed).

const MIN = 60 * 1000;
const HOUR = 60 * MIN;

/** The data sources as GET /api/admin/status sends them, anchored at `now` (synthetic names only). */
export function demoSources(now) {
  const t = (ms) => new Date(now.getTime() + ms).toISOString();
  const label = (de, en = de) => ({ de, en });
  return [
    { id: 'calendar.sub-1', label: label('Familie'), lastSuccess: t(-12 * MIN), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(18 * MIN) },
    { id: 'calendar.sub-2', label: label('Schule'), lastSuccess: t(-14 * HOUR), lastFailure: t(-7 * MIN), lastError: 'HTTP 503 from the server',
      lastErrorText: label('Server nicht verfügbar', 'Server not available'), nextAttempt: t(13 * MIN) },
    { id: 'weather.catalog', label: label('DWD-Stationsliste', 'DWD station list'), lastSuccess: t(-3 * 24 * HOUR), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(4 * 24 * HOUR) },
    { id: 'weather.station.X999', label: label('Wetter Musterstadt', 'Weather Musterstadt'), lastSuccess: t(-30 * MIN), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(30 * MIN) },
    { id: 'weather.warnings.49.1_9.2', label: label('Wetterwarnungen Küche, Flur', 'Weather warnings Küche, Flur'), lastSuccess: t(-4 * MIN), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(6 * MIN) },
    { id: 'transit.provider-p1', label: label('Abfahrten: EFA-BW', 'Departures: EFA-BW'), lastSuccess: t(-1 * MIN), lastFailure: t(-26 * HOUR), lastError: 'timeout after 10 s', lastErrorText: null, nextAttempt: null },
    { id: 'waste.sub-1', label: label('Abfuhrkalender Musterstadt', 'Waste calendar Musterstadt'), lastSuccess: t(-5 * HOUR), lastFailure: null, lastError: null, lastErrorText: null, nextAttempt: t(-1 * MIN) },
  ];
}

/** A target of the devices mock (status + telemetry) or the editor mock as GET /api/admin/status sends it. */
export function statusTarget(t, i, now) {
  const at = (ms) => new Date(now.getTime() + ms).toISOString();
  const base = { id: t.id, name: t.name, refreshSeconds: t.refreshSeconds ?? 1800, quietHours: t.quietHours ?? null, scriptExpected: t.scriptExpected ?? 2, batteryHistory: [] };
  if (t.status && t.telemetry) {
    const tm = t.telemetry;
    return {
      ...base, state: t.status.state, flags: [...(t.status.flags ?? [])], lastSeen: t.lastSeen ?? null, expectedNext: t.expectedNext ?? null,
      battery: tm.battery, charging: tm.charging, wifi: tm.wifi, firmware: tm.firmware, model: tm.model, modelName: tm.modelName,
      uptimeSeconds: tm.uptimeSeconds, script: tm.script, scheduled: tm.scheduled, lastResult: tm.lastResult,
      temperature: tm.temperature, storageMiB: tm.storageMiB, memoryMiB: tm.memoryMiB,
    };
  }
  const empty = { charging: null, wifi: null, firmware: null, model: null, modelName: null, uptimeSeconds: null, script: null, scheduled: null, lastResult: null, temperature: null, storageMiB: null, memoryMiB: null };
  if (i === 0) return { ...base, ...empty, state: 'ONLINE', flags: [], battery: 73, charging: false, lastSeen: at(-3 * MIN), expectedNext: at(27 * MIN), firmware: '5.16.2.1.1', script: 2, lastResult: 'ok' };
  if (i === 1) return { ...base, ...empty, state: 'LATE', flags: ['BATTERY_LOW', 'SCRIPT_OUTDATED'], battery: 15, charging: false, lastSeen: at(-78 * MIN), expectedNext: at(-48 * MIN), script: 1, lastResult: 'timeout' };
  return { ...base, ...empty, state: 'NEVER_SEEN', flags: [], battery: null, lastSeen: null, expectedNext: null };
}

const LICENSES = {
  'third-party': 'Third-party components (mock text)\n\n| Component | License |\n|---|---|\n| TwelveMonkeys ImageIO | BSD-3-Clause |\n| Bootstrap 5.3.8 (CSS) | MIT |\n| Bootstrap Icons | MIT |\n| gridstack.js | MIT |\n| Atkinson Hyperlegible | OFL-1.1 |\n',
  license: '                                 Apache License\n                           Version 2.0, January 2004\n                        http://www.apache.org/licenses/\n\n(mock text)\n',
  notice: 'Inkboard\nCopyright 2026 (mock text)\n\nThis product includes software developed at The Apache Software Foundation.\n',
};

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const now = mock.now();
  const sources = mock.fresh ? [] : demoSources(now);
  const backupMode = mock.params.get('backup');
  mock.state.settings = { sources, backupBusy: backupMode === 'busy', backupFail: backupMode === 'fail', backups: 0 };
  const st = mock.state.settings;

  const targets = () => {
    const decorated = mock.state.devices?.targets;
    // the devices mock (status + telemetry) when it is there; ?fresh=1 is an installation without devices
    const list = Array.isArray(decorated) && decorated.every((t) => t.status) ? decorated : mock.fresh ? [] : mock.targets;
    return (list ?? []).map((t, i) => statusTarget(t, i, mock.now()));
  };

  mock.route('GET', '/api/admin/status', () => ({ targets: targets(), dataSources: st.sources.map((s) => ({ ...s })) }));

  mock.route('GET', '/api/admin/backup', () => {
    if (st.backupBusy) return mock.json(409, { code: 'conflict', message: 'A backup is being created right now, try again in a moment' });
    if (st.backupFail) return mock.json(500, { code: 'backup_failed', message: 'The backup could not be created (see the server log)' });
    st.backups += 1;
    // a tiny gzip member (empty payload): synthetic, only the file type matters
    const bytes = new Uint8Array([0x1f, 0x8b, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x03, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00]);
    return new Response(bytes, { status: 200, headers: {
      'Content-Type': 'application/gzip',
      'Content-Disposition': 'attachment; filename="inkboard-backup-20261219-064200Z.sql.gz"',
      'Cache-Control': 'no-store',
    } });
  });

  mock.route('GET', '/api/admin/about', () => ({
    version: '0.1.0-mock', java: '25.0.1+8', server: 'Apache Tomcat (TomEE 11.0.0-M2, mock)',
    modules: ['core', 'calendar', 'mealplan', 'messages', 'photo', 'todo', 'transit', 'waste', 'weather', 'wifi'],
    licenses: Object.keys(LICENSES).sort(),
  }));

  mock.route('GET', '/api/admin/about/licenses/:id', ({ params }) => (LICENSES[params.id]
    ? new Response(LICENSES[params.id], { status: 200, headers: { 'Content-Type': 'text/plain; charset=UTF-8' } })
    : mock.error(404, 'not_found')));
}
