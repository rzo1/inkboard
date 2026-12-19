// DOM tests for the playlist editor's syncPages three-way merge (browser only; skipped under node).
import { equal, ok, deepEqual, skip } from './assert.js';

const i18n = { lang: 'de', t: (k, p) => (p ? `${k} ${JSON.stringify(p)}` : k), pick: (x) => (typeof x === 'string' ? x : x?.de ?? '') };
const WIN = { start: '16:00', end: '20:00', days: ['MON'] };

async function setup() {
  if (typeof document === 'undefined') skip('needs a DOM');
  const { createPlaylistEditor } = await import('../playlist-editor.js');
  const env = {
    pages: [{ id: 'a', name: 'A' }, { id: 'b', name: 'B' }],
    server: { version: 1, entries: [{ pageId: 'a', enabled: true, windows: [] }, { pageId: 'b', enabled: true, windows: [] }] },
    sent: null,
  };
  const api = {
    getPlaylist: async () => JSON.parse(JSON.stringify(env.server)),
    savePlaylist: async (_t, pl) => {
      env.sent = JSON.parse(JSON.stringify(pl));
      if (pl.version !== env.server.version) {
        const { ApiError } = await import('../../lib/api.js');
        throw new ApiError({ kind: 'conflict', status: 409, current: env.server });
      }
      env.server = { ...pl, version: env.server.version + 1 };
      return env.server;
    },
  };
  const box = document.createElement('div');
  document.body.append(box);
  const ed = createPlaylistEditor(box, { i18n, api, getTarget: () => ({ id: 't', name: 'T', timezone: 'Europe/Berlin' }), getPages: () => env.pages });
  await ed.load();
  const toggle = (i) => {
    const cb = box.querySelectorAll('.playlist-entry input[type="checkbox"]')[i];
    cb.checked = !cb.checked;
    cb.dispatchEvent(new Event('change'));
  };
  return { env, ed, box, toggle };
}

export const tests = {
  async 'syncPages merges: local edit kept, server-only change and new page adopted, saves with the server version'() {
    const { env, ed, box, toggle } = await setup();
    try {
      toggle(1); // disable B locally
      env.server = { version: 3, entries: [{ pageId: 'a', enabled: true, windows: [WIN] }, { pageId: 'b', enabled: true, windows: [] }, { pageId: 'c', enabled: true, windows: [] }] };
      env.pages = [...env.pages, { id: 'c', name: 'C' }];
      await ed.syncPages();
      ok(ed.isDirty());
      ok(await ed.save(), 'saved without conflict');
      equal(env.sent.version, 3);
      deepEqual(env.sent.entries.map((e) => [e.pageId, e.enabled, e.windows.length]), [['a', true, 1], ['b', false, 0], ['c', true, 0]]);
    } finally {
      box.remove();
    }
  },
  async 'syncPages: the same entry changed on both sides keeps the old version, so save gets a 409'() {
    const { env, ed, box, toggle } = await setup();
    try {
      toggle(0); // disable A locally
      env.server = { version: 2, entries: [{ pageId: 'a', enabled: true, windows: [WIN] }, { pageId: 'b', enabled: true, windows: [] }] };
      await ed.syncPages();
      ok(/playlist\.mergeConflict/.test(box.textContent), 'user is told about the conflict');
      equal(await ed.save(), false);
      equal(env.sent.version, 1, 'sent with the base version');
      equal(env.server.entries[0].windows.length, 1, 'the other change was not overwritten');
      ok(/playlist\.conflict/.test(box.textContent), 'conflict dialog shown');
    } finally {
      box.remove();
    }
  },
  async 'merge conflict is sticky across further syncs until the user reloads'() {
    const { env, ed, box, toggle } = await setup();
    try {
      toggle(0);
      env.server = { version: 2, entries: [{ pageId: 'a', enabled: true, windows: [WIN] }, { pageId: 'b', enabled: true, windows: [] }] };
      await ed.syncPages();
      await ed.syncPages();
      env.pages = [...env.pages, { id: 'c', name: 'C' }];
      env.server = { ...env.server, version: 3, entries: [...env.server.entries, { pageId: 'c', enabled: true, windows: [] }] };
      await ed.syncPages();
      equal(await ed.save(), false, 'still 409');
      equal(env.sent.version, 1);
      await ed.load(); // user resolves: reload
      ok(!ed.isDirty());
      toggle(1);
      ok(await ed.save(), 'saves normally after the reload');
      equal(env.sent.version, 3);
    } finally {
      box.remove();
    }
  },
  async 'syncPages without local edits simply reloads'() {
    const { env, ed, box } = await setup();
    try {
      env.server = { version: 5, entries: [{ pageId: 'a', enabled: false, windows: [] }, { pageId: 'b', enabled: true, windows: [] }] };
      await ed.syncPages();
      ok(!ed.isDirty());
      ok(box.querySelectorAll('.playlist-entry input[type="checkbox"]')[0].checked === false, 'server state shown');
    } finally {
      box.remove();
    }
  },
};
