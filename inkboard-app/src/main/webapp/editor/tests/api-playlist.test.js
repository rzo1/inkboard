// The REAL lib/api.js playlist mapping (core V7: date ranges, exclusive pages, per-window refresh).
// Regression 2026-12-19: fromServerPlaylist/toServerPlaylist/fromServerPlaylistCheck dropped validFrom, validUntil,
// exclusive and windows[].refreshMinutes, so every save from the editor reset them on the real server. The editor tests
// only exercised playlist-model.js, so nothing went through these functions with the new fields. These tests use a fake
// fetch that answers with the server's JSON shape (PlaylistJson.json / TargetResource.checkPlaylist), not mock-api.js.
import { equal, deepEqual, ok } from './assert.js';
import { createApi, fromServerPlaylist, toServerPlaylist, fromServerPlaylistCheck } from '../../lib/api.js';
import { normalizePlaylist } from '../playlist-model.js';

/** Exactly what the server sends for GET /playlist (PlaylistJson.json with today): refreshMinutes only when set. */
const SERVER_PLAYLIST = {
  version: 4,
  entries: [
    { pageId: 'p-start', enabled: true, windows: [{ start: '06:00', end: '09:00', days: ['MON', 'TUE'], refreshMinutes: 5 }, { start: '17:00', end: '24:00', days: ['SAT'] }], validFrom: null, validUntil: null, exclusive: false, expired: false },
    { pageId: 'p-visit', enabled: true, windows: [], validFrom: '2026-12-26', validUntil: '2026-12-26', exclusive: true, expired: false },
    { pageId: 'p-old', enabled: false, windows: [], validFrom: '2026-11-01', validUntil: '2026-11-30', exclusive: false, expired: true },
    { pageId: 'p-open', enabled: true, windows: [], validFrom: '2027-01-01', validUntil: null, exclusive: false, expired: false },
  ],
};

/** What the server stores, i.e. the request body fields it reads (PlaylistJson.parse): no `expired`. */
function serverView(pl) {
  return {
    version: pl.version,
    entries: pl.entries.map((e) => ({
      pageId: e.pageId,
      enabled: e.enabled,
      validFrom: e.validFrom ?? null,
      validUntil: e.validUntil ?? null,
      exclusive: e.exclusive === true,
      windows: e.windows.map((w) => ({ start: w.start, end: w.end, days: w.days, refreshMinutes: w.refreshMinutes ?? null })),
    })),
  };
}

function fakeServer() {
  const state = { playlist: JSON.parse(JSON.stringify(SERVER_PLAYLIST)), puts: [], checks: [] };
  const respond = (status, body) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
  const fetch = async (url, init = {}) => {
    const path = String(url).split('?')[0];
    const body = init.body ? JSON.parse(init.body) : undefined;
    if (path === '/api/admin/session') return respond(200, { authenticated: true, username: 'admin', passwordChangeRequired: false, csrfToken: 'tok' });
    if (path === '/api/admin/targets/t1/playlist' && init.method === 'GET') return respond(200, state.playlist);
    if (path === '/api/admin/targets/t1/playlist' && init.method === 'PUT') {
      state.puts.push(body);
      // the server keeps only what it parses and answers with expired recomputed
      const stored = serverView(body);
      state.playlist = {
        version: state.playlist.version + 1,
        entries: stored.entries.map((e) => {
          const out = { pageId: e.pageId, enabled: e.enabled, windows: e.windows.map((w) => {
            const ww = { start: w.start, end: w.end, days: w.days };
            if (w.refreshMinutes !== null) ww.refreshMinutes = w.refreshMinutes;
            return ww;
          }), validFrom: e.validFrom, validUntil: e.validUntil, exclusive: e.exclusive };
          out.expired = e.validUntil !== null && e.validUntil < '2026-12-19';
          return out;
        }),
      };
      return respond(200, state.playlist);
    }
    if (path === '/api/admin/targets/t1/playlist/check' && init.method === 'POST') {
      state.checks.push(body);
      return respond(200, { at: '2026-12-26T10:00+01:00', local: '2026-12-26T10:00', weekday: 'SAT', timezone: 'Europe/Berlin', gap: false, overlap: false, pageIds: ['p-visit'], fallback: false, builtin: false, exclusive: true });
    }
    return respond(404, { code: 'not_found' });
  };
  return { state, fetch };
}

export const tests = {
  'fromServerPlaylist keeps date range, exclusive, expired and refreshMinutes (incl. nulls)'() {
    const pl = fromServerPlaylist(SERVER_PLAYLIST);
    equal(pl.version, 4);
    deepEqual(pl.entries[0], {
      pageId: 'p-start', enabled: true, validFrom: null, validUntil: null, exclusive: false, expired: false,
      windows: [{ start: '06:00', end: '09:00', days: ['MON', 'TUE'], refreshMinutes: 5 }, { start: '17:00', end: '24:00', days: ['SAT'], refreshMinutes: null }],
    });
    deepEqual(pl.entries[1], { pageId: 'p-visit', enabled: true, validFrom: '2026-12-26', validUntil: '2026-12-26', exclusive: true, expired: false, windows: [] });
    equal(pl.entries[2].expired, true);
    equal(pl.entries[2].enabled, false);
    equal(pl.entries[3].validFrom, '2027-01-01');
    equal(pl.entries[3].validUntil, null);
  },
  'toServerPlaylist sends every field the server parses and never the read-only expired flag'() {
    const body = toServerPlaylist(fromServerPlaylist(SERVER_PLAYLIST));
    deepEqual(body, serverView(SERVER_PLAYLIST));
    ok(body.entries.every((e) => !('expired' in e)), 'expired is computed by the server, not sent');
    // editor model with empty strings (cleared date inputs) and missing fields maps to explicit nulls/false
    const edited = toServerPlaylist({ version: 1, entries: [{ pageId: 'x', enabled: true, validFrom: '', validUntil: undefined, windows: [{ start: '07:00', end: '08:00', days: ['MON'] }] }] });
    deepEqual(edited.entries[0], { pageId: 'x', enabled: true, validFrom: null, validUntil: null, exclusive: false, windows: [{ start: '07:00', end: '08:00', days: ['MON'], refreshMinutes: null }] });
  },
  'round trip server -> editor model (normalizePlaylist) -> server preserves every field'() {
    const pages = SERVER_PLAYLIST.entries.map((e) => ({ id: e.pageId }));
    const model = normalizePlaylist(fromServerPlaylist(SERVER_PLAYLIST), pages);
    deepEqual(toServerPlaylist(model), serverView(SERVER_PLAYLIST));
  },
  'fromServerPlaylistCheck keeps exclusive and timezone'() {
    const r = fromServerPlaylistCheck({ at: 'a', local: 'l', weekday: 'SAT', timezone: 'Europe/Berlin', gap: false, overlap: true, pageIds: [7], fallback: false, builtin: false, exclusive: true });
    equal(r.exclusive, true);
    equal(r.timezone, 'Europe/Berlin');
    equal(r.overlap, true);
    deepEqual(r.pageIds, ['7']);
    equal(fromServerPlaylistCheck({ pageIds: [] }).exclusive, false);
  },
  async 'createApi: load, change an unrelated field, save keeps the dates, exclusive and refresh on the server'() {
    const server = fakeServer();
    const api = createApi({ fetch: server.fetch, createObjectURL: () => 'blob:x' });
    const pages = SERVER_PLAYLIST.entries.map((e) => ({ id: e.pageId }));
    const model = normalizePlaylist(await api.getPlaylist('t1'), pages);
    model.entries[3].enabled = false; // unrelated change
    const saved = await api.savePlaylist('t1', model);
    equal(server.state.puts.length, 1);
    const expected = serverView(SERVER_PLAYLIST);
    expected.entries[3].enabled = false;
    deepEqual(server.state.puts[0].entries, expected.entries, 'PUT body carries every field');
    equal(saved.entries[1].exclusive, true);
    equal(saved.entries[1].validFrom, '2026-12-26');
    equal(saved.entries[0].windows[0].refreshMinutes, 5);
    equal(saved.entries[2].expired, true);
  },
  async 'createApi: checkPlaylist sends the unsaved date range, exclusive flag and refresh and maps exclusive back'() {
    const server = fakeServer();
    const api = createApi({ fetch: server.fetch, createObjectURL: () => 'blob:x' });
    const entries = normalizePlaylist(fromServerPlaylist(SERVER_PLAYLIST), SERVER_PLAYLIST.entries.map((e) => ({ id: e.pageId }))).entries;
    const res = await api.checkPlaylist('t1', { at: '2026-12-26T10:00', entries });
    deepEqual(server.state.checks[0].entries, serverView(SERVER_PLAYLIST).entries);
    equal(res.exclusive, true);
    deepEqual(res.pageIds, ['p-visit']);
  },
};
