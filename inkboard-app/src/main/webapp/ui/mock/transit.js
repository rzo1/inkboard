// Mock endpoints of the section "Abfahrten" (transit) for ?mock=1. Same shapes and validation rules as the transit
// module's admin API (web/TransitResource.java). Synthetic data only: invented stops ("Musterstadt", "Beispielheim"),
// invented lines, the editor mock's persons (Anna, Ben, …), no real credentials (secrets are never answered anyway).
//
// mock.state.transit = { providers, commutes } for other sections (e.g. the start page's next departures).

const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const PRODUCTS = ['long-distance', 'regional', 's-bahn', 'u-bahn', 'tram', 'bus', 'ferry', 'other'];
const KIND_URL = {
  efa: 'https://www.efa-bw.de/nvbw',
  openboards: 'https://apis.deutschebahn.com/db-api-marketplace/apis/open-boards/v1',
};

/** Invented stops of the stop search (EFA style global ids, not real ones). */
const STOPS = [
  { id: 'de:99001:100', name: 'Musterstadt, Bahnhof', place: 'Musterstadt', products: ['regional', 'bus'] },
  { id: 'de:99001:110', name: 'Musterstadt, Rathaus', place: 'Musterstadt', products: ['bus'] },
  { id: 'de:99001:120', name: 'Musterstadt, Schulzentrum', place: 'Musterstadt', products: ['bus'] },
  { id: 'de:99002:200', name: 'Beispielheim, Hauptbahnhof', place: 'Beispielheim', products: ['long-distance', 'regional', 's-bahn', 'tram', 'bus'] },
  { id: 'de:99002:210', name: 'Beispielheim, Marktplatz', place: 'Beispielheim', products: ['tram', 'bus'] },
  { id: 'de:99003:300', name: 'Talhausen, Bahnhof', place: 'Talhausen', products: ['regional'] },
];

const ATTRIBUTION = {
  efa: {
    short: 'NVBW / EFA-BW, dl-de/by-2-0',
    source: 'NVBW',
    full: 'Fahrplan- und Echtzeitdaten: NVBW – Nahverkehrsgesellschaft Baden-Württemberg mbH (EFA-BW, MobiData BW), Datenlizenz Deutschland – Namensnennung – Version 2.0 (www.govdata.de/dl-de/by-2-0)',
    license: 'dl-de/by-2-0',
    licenseUrl: 'https://www.govdata.de/dl-de/by-2-0',
  },
  openboards: {
    short: 'DB InfraGO AG',
    source: 'DB InfraGO AG',
    full: 'Abfahrtsdaten: DB InfraGO AG (OpenBoards, DB API Marketplace), Nutzungsbedingungen Web-Bahnhofstafel',
    license: 'Nutzungsbedingungen Web-Bahnhofstafel (DB InfraGO AG)',
  },
};

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const now = () => mock.now();
  const at = (minutes) => new Date(now().getTime() + minutes * 60000).toISOString();

  const providers = mock.fresh ? [
    provider({ id: 'efa-bw', name: 'EFA-BW (NVBW)', kind: 'efa', baseUrl: KIND_URL.efa }),
  ] : [
    provider({ id: 'efa-bw', name: 'EFA-BW (NVBW)', kind: 'efa', baseUrl: KIND_URL.efa,
      status: { failing: false, requests: 42, lastAttempt: at(-2), lastSuccess: at(-2) } }),
    provider({ id: 'efa', name: 'VVS', kind: 'efa', baseUrl: 'https://www3.vvs.de/mngvvs', hasApiKey: true, apiKeyHeader: 'X-Api-Key' }),
    provider({ id: 'openboards', name: 'DB OpenBoards', kind: 'openboards', baseUrl: KIND_URL.openboards, hasApiKey: true, hasClientId: true,
      status: { failing: true, requests: 3, lastAttempt: at(-6), lastSuccess: null, lastFailure: at(-6), lastError: 'HTTP 401 (credentials rejected)', lastErrorKind: 'AUTH',
        backoff: { failures: 3, until: at(3) } } }),
  ];

  const commutes = mock.fresh ? [] : [
    commute({ id: '1', name: 'Anna: Beispielheim', personIds: ['p1'], providerId: 'efa-bw', stopId: 'de:99001:100', stopName: 'Musterstadt, Bahnhof',
      destinations: ['Beispielheim'], lines: ['RE1', 'RB2'], platforms: ['2'], products: ['regional'], walkingMinutes: 8,
      windows: [{ days: DAYS.slice(0, 5), start: '06:15', end: '07:45' }] }),
    commute({ id: '2', name: 'Ben: Talhausen', personIds: ['p2'], providerId: 'efa-bw', stopId: 'de:99001:100', stopName: 'Musterstadt, Bahnhof',
      destinations: ['Talhausen'], lines: ['RE1'], platforms: ['3'], products: ['regional'], walkingMinutes: 8, maxRows: 4,
      windows: [{ days: DAYS.slice(0, 5), start: '06:30', end: '08:00' }, { days: DAYS.slice(0, 5), start: '12:30', end: '13:30' },
        { days: ['SAT'], start: '07:30', end: '09:00' }] }),
    commute({ id: '3', name: 'Bus zur Schule', personIds: ['p1', 'p3'], providerId: 'efa-bw', stopId: 'de:99001:110', stopName: 'Musterstadt, Rathaus',
      lines: ['601'], products: ['bus'], platforms: ['Hp2'], walkingMinutes: 4,
      windows: [{ days: DAYS.slice(0, 5), start: '07:00', end: '07:40' }] }),
    commute({ id: '4', name: 'Ausflug am Wochenende', personIds: [], providerId: 'openboards', stopId: '8099001', stopName: 'Beispielheim Hbf',
      enabled: false, walkingMinutes: 12, windows: [{ days: ['SAT', 'SUN'], start: '22:00', end: '24:00' }] }),
  ];
  mock.state.transit = { providers, commutes };
  let nextCommute = 100;

  function provider(o) {
    return {
      id: o.id, name: o.name, kind: o.kind, baseUrl: o.baseUrl, hasApiKey: !!o.hasApiKey, hasClientId: !!o.hasClientId, enabled: o.enabled !== false,
      ...(o.apiKeyHeader ? { apiKeyHeader: o.apiKeyHeader } : {}),
      status: { failing: false, requests: 0, backoff: null, ...(o.status ?? {}) },
    };
  }

  function commute(o) {
    return {
      id: o.id, name: o.name, personIds: o.personIds ?? [], providerId: o.providerId ?? 'efa-bw', stopId: o.stopId, stopName: o.stopName ?? o.stopId,
      destinations: o.destinations ?? [], via: o.via ?? [], lines: o.lines ?? [], products: o.products ?? [], platforms: o.platforms ?? [],
      walkingMinutes: o.walkingMinutes ?? 5, maxRows: o.maxRows ?? 5, leadMinutes: o.leadMinutes ?? 10, refreshMinutes: o.refreshMinutes ?? 3,
      enabled: o.enabled !== false, windows: o.windows ?? [], version: o.version ?? 0,
    };
  }

  // ---- window state in the household zone (active, next start), like CommuteWindows

  const formatters = new Map();
  function local(date, zone) {
    if (!formatters.has(zone)) {
      formatters.set(zone, new Intl.DateTimeFormat('en-GB', { timeZone: zone, weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }));
    }
    const parts = formatters.get(zone).formatToParts(date);
    const get = (t) => parts.find((p) => p.type === t)?.value;
    const day = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'].indexOf(get('weekday'));
    return { day, minute: Number(get('hour')) * 60 + Number(get('minute')) };
  }
  const minutes = (t) => (t === '24:00' ? 1440 : Number(t.slice(0, 2)) * 60 + Number(t.slice(3)));

  function inWindow(w, day, minute) {
    const s = minutes(w.start);
    let e = minutes(w.end);
    if (e === 0) e = 1440;
    const days = w.days.map((d) => DAYS.indexOf(d));
    if (e > s) return days.includes(day) && minute >= s && minute < e;
    // overnight: the days are the start days
    return (days.includes(day) && minute >= s) || (days.includes((day + 6) % 7) && minute < e);
  }

  function decorate(c, zone = mock.timeZone) {
    const t = now();
    const { day, minute } = local(t, zone);
    const active = c.enabled && c.windows.some((w) => inWindow(w, day, minute));
    let next = null;
    if (c.enabled && !active) {
      // the first window start after now (whole minutes in the zone; DST is ignored in the mock)
      let best = null;
      for (let d = 0; d <= 7; d++) {
        const wd = DAYS[(day + d) % 7];
        for (const w of c.windows) {
          if (!w.days.includes(wd)) continue;
          const offset = d * 1440 + minutes(w.start) - minute;
          if (offset > 0 && (best === null || offset < best)) best = offset;
        }
      }
      if (best !== null) {
        const start = new Date(t.getTime() + best * 60000);
        start.setSeconds(0, 0);
        next = start.toISOString();
      }
    }
    const fetching = c.enabled && (active || (next && new Date(next).getTime() - t.getTime() <= c.leadMinutes * 60000));
    return { ...structuredClone(c), personIds: [...c.personIds], active, fetching: Boolean(fetching), ...(next ? { nextWindowStart: next } : {}) };
  }

  // ---- validation (CommuteInput / ProviderInput, condensed)

  function textProblem(value, max) {
    if (typeof value !== 'string' || !value.trim()) return 'is required';
    if (value.trim().length > max) return `must have at most ${max} characters`;
    if (/[\u0000-\u001f\u007f]/.test(value)) return 'must not contain line breaks or control characters';
    return null;
  }

  function validateCommute(base, b) {
    const fields = {};
    const out = { ...(base ?? commute({ id: '', name: '', stopId: '', windows: [] })) };
    if (!base || 'name' in b) {
      const p = textProblem(b.name, 100);
      if (p) fields.name = p;
      else out.name = b.name.trim();
    }
    if ('personIds' in b) {
      const ids = Array.isArray(b.personIds) ? b.personIds.map(String) : null;
      if (!ids) fields.personIds = 'must be a list of person ids';
      else if (ids.some((id) => !mock.persons.some((p) => String(p.id) === id))) fields.personIds = `no person with id ${ids.find((id) => !mock.persons.some((p) => String(p.id) === id))}`;
      else out.personIds = [...new Set(ids)];
    }
    if ('providerId' in b) {
      if (!providers.some((p) => p.id === b.providerId)) fields.providerId = 'no such provider';
      else out.providerId = b.providerId;
    }
    if (!base || 'stopId' in b) {
      const p = textProblem(b.stopId, 100);
      if (p) fields.stopId = p;
      else out.stopId = b.stopId.trim();
    }
    if ('stopName' in b || !base) out.stopName = (typeof b.stopName === 'string' && b.stopName.trim()) ? b.stopName.trim().slice(0, 200) : out.stopId;
    for (const key of ['destinations', 'via', 'lines', 'platforms']) {
      if (!(key in b)) continue;
      const v = b[key];
      if (!Array.isArray(v) || v.some((x) => typeof x !== 'string')) fields[key] = 'must be a list of texts';
      else if (v.filter((x) => x.trim()).length > 20) fields[key] = 'at most 20 entries';
      else if (v.some((x) => x.trim().length > 100)) fields[key] = 'entries must have at most 100 characters, no line breaks';
      else out[key] = [...new Set(v.map((x) => x.trim()).filter(Boolean))];
    }
    if ('products' in b) {
      const bad = (b.products ?? []).find((x) => !PRODUCTS.includes(x));
      if (bad) fields.products = `unknown product '${bad}'`;
      else out.products = PRODUCTS.filter((p) => b.products.includes(p));
    }
    for (const [key, min, max] of [['walkingMinutes', 0, 180], ['maxRows', 1, 20], ['leadMinutes', 0, 120], ['refreshMinutes', 1, 30]]) {
      if (!(key in b) || b[key] === null) continue;
      if (!Number.isInteger(b[key]) || b[key] < min || b[key] > max) fields[key] = `must be a whole number from ${min} to ${max}`;
      else out[key] = b[key];
    }
    if ('enabled' in b && b.enabled !== null) {
      if (typeof b.enabled !== 'boolean') fields.enabled = 'must be true or false';
      else out.enabled = b.enabled;
    }
    if (!base || 'windows' in b) {
      const ws = b.windows ?? [];
      if (!Array.isArray(ws)) fields.windows = 'must be a list';
      else if (ws.length > 8) fields.windows = 'at most 8 windows';
      else {
        const list = [];
        ws.forEach((w, i) => {
          const key = `windows[${i}]`;
          const days = Array.isArray(w?.days) ? w.days.map((d) => String(d).toUpperCase()) : [];
          if (!days.length || days.some((d) => !DAYS.includes(d))) {
            fields[`${key}.days`] = 'at least one day (MON..SUN)';
            return;
          }
          const okStart = /^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(w.start ?? '');
          const okEnd = w.end === '24:00' || /^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(w.end ?? '');
          if (!okStart) fields[`${key}.start`] = 'must be a time HH:mm';
          if (!okEnd) fields[`${key}.end`] = 'must be a time HH:mm (24:00 allowed)';
          if (!okStart || !okEnd) return;
          const end = w.end === '00:00' ? '24:00' : w.end;
          if (minutes(w.start) === minutes(end)) {
            fields[key] = 'start and end must differ';
            return;
          }
          list.push({ days: DAYS.filter((d) => days.includes(d)), start: w.start, end });
        });
        out.windows = list;
      }
    }
    return { fields, value: out };
  }

  function sameOrigin(a, b) {
    try {
      const x = new URL(a);
      const y = new URL(b);
      const port = (u) => u.port || (u.protocol === 'https:' ? '443' : '80');
      return x.protocol === y.protocol && x.hostname === y.hostname && port(x) === port(y);
    } catch {
      return false;
    }
  }

  function validateProvider(base, b) {
    const fields = {};
    const out = base ? structuredClone(base) : provider({ id: '', name: '', kind: b.kind, baseUrl: KIND_URL[b.kind] ?? '' });
    if (!base || 'name' in b) {
      const p = textProblem(b.name, 100);
      if (p) fields.name = p;
      else out.name = b.name.trim();
    }
    if (!base && !['efa', 'openboards'].includes(b.kind)) fields.kind = 'must be efa or openboards';
    if (base && 'kind' in b && b.kind !== base.kind) fields.kind = 'cannot be changed; create a new provider';
    if ('baseUrl' in b && b.baseUrl !== null) {
      const s = String(b.baseUrl).trim().replace(/\/+$/, '');
      let ok = false;
      try {
        const u = new URL(s);
        ok = ['http:', 'https:'].includes(u.protocol) && !!u.hostname;
        if (ok && (u.username || u.search || u.hash)) fields.baseUrl = 'must not contain a user name, query or fragment';
      } catch {
        ok = false;
      }
      if (!ok) fields.baseUrl = 'must be an http or https URL with a host';
      else if (!fields.baseUrl) out.baseUrl = s;
    }
    if ('apiKeyHeader' in b) {
      const hdr = b.apiKeyHeader ? String(b.apiKeyHeader).trim() : '';
      if (hdr && !/^[A-Za-z0-9-]{1,64}$/.test(hdr)) fields.apiKeyHeader = "letters, digits and '-' only, at most 64 characters";
      if (hdr) out.apiKeyHeader = hdr;
      else delete out.apiKeyHeader;
    }
    const keyChange = 'apiKey' in b ? (b.apiKey && String(b.apiKey).trim() ? 'SET' : 'CLEAR') : 'KEEP';
    const clientChange = 'clientId' in b ? (b.clientId && String(b.clientId).trim() ? 'SET' : 'CLEAR') : 'KEEP';
    if (base && !sameOrigin(base.baseUrl, out.baseUrl)) {
      if (keyChange === 'KEEP' && base.hasApiKey) fields.apiKey = 'enter the key again (the server of the base URL changed)';
      if (clientChange === 'KEEP' && base.hasClientId) fields.clientId = 'enter the client id again (the server of the base URL changed)';
    }
    if (keyChange !== 'KEEP') out.hasApiKey = keyChange === 'SET';
    if (clientChange !== 'KEEP') out.hasClientId = clientChange === 'SET';
    if ('enabled' in b && b.enabled !== null) out.enabled = !!b.enabled;
    if (out.kind === 'efa') {
      if (!fields.apiKey && out.hasApiKey !== Boolean(out.apiKeyHeader)) fields.apiKeyHeader = 'API key and header name must be set together';
      if (clientChange === 'SET') fields.clientId = 'only for DB OpenBoards';
    } else delete out.apiKeyHeader;
    return { fields, value: out };
  }

  const invalid = (fields) => mock.error(400, 'validation_failed', { message: 'The request is not valid', fields });

  // ---- providers

  mock.route('GET', '/api/admin/transit/providers', () => providers.map((p) => structuredClone(p)));
  mock.route('POST', '/api/admin/transit/providers', ({ body }) => {
    const { fields, value } = validateProvider(null, body ?? {});
    if (Object.keys(fields).length) return invalid(fields);
    if (providers.length >= 20) return mock.error(409, 'limit_reached');
    let id = value.kind;
    for (let n = 2; providers.some((p) => p.id === id); n++) id = `${value.kind}-${n}`;
    const created = { ...value, id };
    providers.push(created);
    return mock.json(201, structuredClone(created));
  });
  mock.route('GET', '/api/admin/transit/providers/:id', ({ params }) => {
    const p = providers.find((x) => x.id === params.id);
    return p ? structuredClone(p) : mock.error(404, 'not_found');
  });
  mock.route('PUT', '/api/admin/transit/providers/:id', ({ params, body }) => {
    const i = providers.findIndex((x) => x.id === params.id);
    if (i < 0) return mock.error(404, 'not_found');
    const { fields, value } = validateProvider(providers[i], body ?? {});
    if (Object.keys(fields).length) return invalid(fields);
    providers[i] = value;
    return structuredClone(value);
  });
  mock.route('DELETE', '/api/admin/transit/providers/:id', ({ params }) => {
    const i = providers.findIndex((x) => x.id === params.id);
    if (i < 0) return mock.error(404, 'not_found');
    if (commutes.some((c) => c.providerId === params.id)) return mock.error(409, 'in_use', { message: 'The provider is used by a commute' });
    providers.splice(i, 1);
    return null;
  });
  mock.route('GET', '/api/admin/transit/providers/:id/stops', ({ params, query }) => {
    const q = String(query.q ?? '').trim();
    if (q.length < 3 || q.length > 100) return invalid({ q: '3 to 100 characters' });
    const p = providers.find((x) => x.id === params.id);
    if (!p) return mock.error(404, 'not_found');
    if (p.kind === 'openboards') return mock.error(400, 'not_supported', { message: 'This provider has no stop search; enter the stop id' });
    if (/fehler|error/i.test(q)) return mock.error(502, 'provider_error', { message: 'provider error' });
    const words = q.toLowerCase().split(/[\s,]+/).filter(Boolean);
    return STOPS.filter((s) => words.every((w) => s.name.toLowerCase().includes(w))).map((s) => structuredClone(s));
  });

  // ---- commutes

  mock.route('GET', '/api/admin/transit/commutes', ({ query }) => commutes.map((c) => decorate(c, query.zone || mock.timeZone)));
  mock.route('POST', '/api/admin/transit/commutes', ({ body, query }) => {
    const { fields, value } = validateCommute(null, body ?? {});
    if (!('providerId' in (body ?? {}))) value.providerId = 'efa-bw';
    if (Object.keys(fields).length) return invalid(fields);
    if (commutes.length >= 50) return mock.error(409, 'limit_reached');
    const created = { ...value, id: String(nextCommute++), version: 0 };
    commutes.push(created);
    return mock.json(201, decorate(created, query.zone || mock.timeZone));
  });
  mock.route('GET', '/api/admin/transit/commutes/:id', ({ params, query }) => {
    const c = commutes.find((x) => x.id === params.id);
    return c ? decorate(c, query.zone || mock.timeZone) : mock.error(404, 'not_found');
  });
  mock.route('PUT', '/api/admin/transit/commutes/:id', ({ params, body, query }) => {
    const i = commutes.findIndex((x) => x.id === params.id);
    if (i < 0) return mock.error(404, 'not_found');
    if (!Number.isInteger(body?.version) || body.version < 0) return invalid({ version: 'required, a whole number' });
    if (body.version !== commutes[i].version) return mock.error(409, 'conflict', { message: 'The commute was changed in the meantime', current: decorate(commutes[i], query.zone || mock.timeZone) });
    const { fields, value } = validateCommute(commutes[i], body);
    if (Object.keys(fields).length) return invalid(fields);
    commutes[i] = { ...value, version: commutes[i].version + 1 };
    return decorate(commutes[i], query.zone || mock.timeZone);
  });
  mock.route('DELETE', '/api/admin/transit/commutes/:id', ({ params }) => {
    const i = commutes.findIndex((x) => x.id === params.id);
    if (i < 0) return mock.error(404, 'not_found');
    commutes.splice(i, 1);
    return null;
  });
  mock.route('POST', '/api/admin/transit/commutes/:id/preview', ({ params }) => {
    const c = commutes.find((x) => x.id === params.id);
    if (!c) return mock.error(404, 'not_found');
    const p = providers.find((x) => x.id === c.providerId);
    const attribution = p ? (p.kind === 'openboards' ? ATTRIBUTION.openboards : ATTRIBUTION.efa) : null;
    if (p?.status?.failing) {
      return { commuteId: c.id, total: 0, stale: true, fetchedAt: null, error: { kind: p.status.lastErrorKind ?? 'NETWORK', message: p.status.lastError ?? '' }, departures: [], attribution };
    }
    const departures = demoDepartures(c);
    return { commuteId: c.id, total: departures.length + 6, stale: false, fetchedAt: now().toISOString(), error: null, departures: departures.slice(0, c.maxRows), attribution };
  });

  /** Departures relative to the mock clock: one delayed, one with a changed platform, one cancelled, one missed. */
  function demoDepartures(c) {
    const bus = c.products.includes('bus') && !c.products.includes('regional');
    const line = (i) => (c.lines.length ? c.lines[i % c.lines.length] : bus ? '601' : 'RE1');
    const dest = c.destinations[0] ?? (bus ? 'Musterstadt, Schulzentrum' : 'Beispielheim Hbf');
    const platform = c.platforms[0] ?? (bus ? 'Hp2' : '2');
    const rows = [
      { in: 4, delay: 0 },
      { in: 13, delay: 3, remark: 'Verspätung aus vorheriger Fahrt' },
      { in: 21, delay: 0, platform: bus ? 'Hp3' : '4' },
      { in: 34, cancelled: true, remark: 'Fahrt fällt aus' },
      { in: 43, delay: 0 },
      { in: 51, delay: 1 },
    ];
    return rows.map((r, i) => {
      const planned = new Date(now().getTime() + r.in * 60000);
      planned.setSeconds(0, 0);
      const effective = new Date(planned.getTime() + (r.delay ?? 0) * 60000);
      const leaveMinutes = Math.floor((effective.getTime() - now().getTime()) / 60000) - c.walkingMinutes;
      const leave = r.cancelled ? 'CANCELLED' : leaveMinutes < 0 ? 'MISSED' : 'LEAVE_IN';
      return {
        plannedTime: planned.toISOString(), estimatedTime: r.delay !== undefined && !r.cancelled ? effective.toISOString() : undefined,
        cancelled: !!r.cancelled, realtime: !r.cancelled, label: line(i), product: bus ? 'bus' : 'regional', platformChanged: Boolean(r.platform),
        leave, leaveMinutes, delayMinutes: r.cancelled ? null : (r.delay ?? null), destination: dest,
        platform: r.platform ?? platform, plannedPlatform: platform, remarks: r.remark ? [r.remark] : [],
      };
    });
  }

  // ---- status

  mock.route('GET', '/api/admin/transit/status', () => ({ resolverGuard: true, zones: [mock.timeZone], providers: providers.map((p) => structuredClone(p)) }));
}
