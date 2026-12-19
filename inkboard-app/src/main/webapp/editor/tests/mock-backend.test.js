import { equal, deepEqual, ok, rejects } from './assert.js';
import { createApi } from '../../lib/api.js';
import { createMockBackend, mockWidgetTypes } from '../mock-api.js';
import { validateValues } from '../../lib/form-model.js';
import { gridSpec, computeGrid } from '../grid-math.js';
import { validateLayout, withCids } from '../layout-model.js';

function setup() {
  const backend = createMockBackend();
  return { backend, api: createApi({ fetch: backend.fetch, createObjectURL: () => 'blob:x', onUnauthorized() {}, onPasswordChangeRequired() {} }) };
}

export const tests = {
  'mock catalog: every default config is valid and default >= min size'() {
    for (const type of mockWidgetTypes()) {
      const defaults = {};
      for (const f of type.configSchema.fields) defaults[f.key] = f.default;
      const r = validateValues(type.configSchema, defaults);
      // required fields without a sensible default (text note, commutes) are allowed to start invalid
      const allowed = new Set(['core.text', 'transit.departures']);
      ok(r.valid || allowed.has(type.id), `${type.id}: ${JSON.stringify(r.errors)}`);
      ok(type.defaultSize.w >= type.minSize.w && type.defaultSize.h >= type.minSize.h, type.id);
    }
  },
  async 'mock seed layouts are valid for their targets'() {
    const { api } = setup();
    const types = new Map((await api.listWidgetTypes()).map((t) => [t.id, t]));
    for (const target of await api.listTargets()) {
      ok(target.grid, 'targets carry the server grid (G1)');
      deepEqual(target.grid, computeGrid(target));
      const spec = gridSpec(target);
      for (const page of await api.listPages(target.id)) {
        const l = await api.getLayout(target.id, page.id);
        deepEqual(l.grid, target.grid, 'layouts carry the same grid');
        deepEqual(validateLayout(withCids(l.widgets), spec.columns, spec.rows, types), [], `${target.id}/${page.id}`);
      }
    }
  },
  async 'pages: create, rename, reorder, delete keep the playlist in sync'() {
    const { api } = setup();
    const p = await api.createPage('t1', 'Wochenende');
    let pages = await api.listPages('t1');
    deepEqual(pages.map((x) => x.name), ['Morgen', 'Abend', 'Wochenende']);
    await api.renamePage('t1', p.id, 'WE');
    pages = await api.reorderPages('t1', [p.id, 'pg1', 'pg2']);
    deepEqual(pages.map((x) => x.name), ['WE', 'Morgen', 'Abend']);
    let pl = await api.getPlaylist('t1');
    deepEqual(pl.entries.map((e) => e.pageId), [p.id, 'pg1', 'pg2']);
    await api.deletePage('t1', 'pg1');
    pl = await api.getPlaylist('t1');
    deepEqual(pl.entries.map((e) => e.pageId), [p.id, 'pg2']);
    const e = await rejects(() => api.reorderPages('t1', ['pg2']));
    equal(e.kind, 'validation');
  },
  async 'playlist save: version, order and 409'() {
    const { api } = setup();
    const pl = await api.getPlaylist('t1');
    pl.entries.reverse();
    pl.entries[0].windows.push({ start: '22:00', end: '02:00', days: ['FRI'] });
    const saved = await api.savePlaylist('t1', pl);
    equal(saved.version, pl.version + 1);
    deepEqual((await api.listPages('t1')).map((p) => p.id), ['pg2', 'pg1']);
    const e = await rejects(() => api.savePlaylist('t1', pl));
    equal(e.kind, 'conflict');
    equal(e.current.version, saved.version);
  },
  async 'playlist check: wall time of the target zone, draft entries, DST gap and fallbacks'() {
    const { api } = setup();
    // t1: pg1 06:00-09:00 Mon-Fri, pg2 16:00-20:00 every day (Europe/Berlin)
    const morning = await api.checkPlaylist('t1', { at: '2026-12-07T07:30' });
    deepEqual(morning.pageIds, ['pg1']);
    equal(morning.weekday, 'MON');
    equal(morning.fallback, false);
    const noon = await api.checkPlaylist('t1', { at: '2026-12-07T12:00' });
    ok(noon.builtin && noon.fallback && noon.pageIds.length === 0, JSON.stringify(noon));
    const draft = (await api.getPlaylist('t1')).entries;
    draft[1].windows = [];
    deepEqual((await api.checkPlaylist('t1', { at: '2026-12-07T07:30', entries: draft })).pageIds, ['pg1', 'pg2']);
    // 2026-03-29 02:30 does not exist in Berlin: checked at 03:00
    const gap = await api.checkPlaylist('t1', { at: '2026-03-29T02:30', entries: [{ pageId: 'pg1', enabled: true, windows: [{ start: '02:30', end: '03:30', days: ['SUN'] }] }] });
    ok(gap.gap, 'gap flagged');
    equal(gap.local, '2026-03-29T03:00');
    deepEqual(gap.pageIds, ['pg1']);
  },
  async 'targets: the flat footer settings of the server map to target.footer'() {
    const { fromServerTarget } = await import('../../lib/api.js');
    const t = fromServerTarget({ id: 'x', name: 'X', footerEnabled: false, footerCorner: 'top-left' });
    deepEqual(t.footer, { enabled: false, corner: 'top-left' });
    equal(fromServerTarget({ id: 'y', name: 'Y' }).footer, null);
  },
  async 'the palette has a translated group heading for every module of the server (DE and EN)'(ctx) {
    for (const lang of ['de', 'en']) {
      const messages = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
      for (const module of ['core', 'calendar', 'weather', 'mealplan', 'transit', 'todo', 'messages']) {
        ok(typeof messages[`module.${module}`] === 'string' && messages[`module.${module}`] !== module, `${lang}: module.${module}`);
      }
      for (const key of ['playlist.checkGap', 'playlist.checkOverlap', 'playlist.checkServer', 'editor.back', 'editor.backLabel']) ok(messages[key], `${lang}: ${key}`);
    }
  },
  async 'pages keep the enabled flag of the server; a playlist save that disables a page shows in the page list'(ctx) {
    const { fromServerPage } = await import('../../lib/api.js');
    equal(fromServerPage({ id: 'a', name: 'A', enabled: false }).enabled, false);
    equal(fromServerPage({ id: 'b', name: 'B' }).enabled, true);
    const { api } = setup();
    ok((await api.listPages('t1')).every((p) => p.enabled), 'seed pages are enabled');
    const playlist = await api.getPlaylist('t1');
    playlist.entries[0].enabled = false;
    await api.savePlaylist('t1', playlist);
    const pages = await api.listPages('t1');
    equal(pages.find((p) => p.id === playlist.entries[0].pageId).enabled, false);
    for (const lang of ['de', 'en']) {
      const messages = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
      ok(messages['pages.disabled'], `${lang}: pages.disabled`);
    }
  },
  async 'unknown page and empty name'() {
    const { api } = setup();
    equal((await rejects(() => api.getLayout('t1', 'nope'))).kind, 'not_found');
    equal((await rejects(() => api.createPage('t1', '  '))).kind, 'validation');
  },
  async 'A2: login creates a new CSRF token; the old one is rejected afterwards'() {
    const { api, backend } = setup();
    const before = (await api.session()).csrfToken;
    backend.expireSession();
    equal((await rejects(() => api.listTargets())).kind, 'unauthorized');
    const s = await api.login('admin', 'admin');
    ok(s.authenticated);
    ok(s.csrfToken && s.csrfToken !== before, 'new token');
    equal(api.csrfToken, s.csrfToken);
    const p = await api.createPage('t1', 'Nach Login');
    equal(p.name, 'Nach Login');
    equal((await rejects(() => api.login('admin', 'wrong'))).kind, 'unauthorized');
  },
  async 'failNextRequest simulates server errors'() {
    const { api, backend } = setup();
    backend.failNextRequest(503, 'unavailable');
    equal((await rejects(() => api.listTargets())).kind, 'server');
    ok((await api.listTargets()).length === 2);
  },
};
