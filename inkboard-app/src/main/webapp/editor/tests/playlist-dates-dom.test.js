// DOM tests of the playlist editor's date range, exclusive mode and refresh interval (browser only; skipped under node).
import { equal, ok, deepEqual, skip } from './assert.js';

const i18n = { lang: 'de', t: (k, p) => (p ? `${k} ${JSON.stringify(p)}` : k), pick: (x) => (typeof x === 'string' ? x : x?.de ?? '') };

async function setup(entries) {
  if (typeof document === 'undefined') skip('needs a DOM');
  const { createPlaylistEditor } = await import('../playlist-editor.js');
  const env = {
    pages: [{ id: 'a', name: 'Start' }, { id: 'b', name: 'Besuch' }, { id: 'c', name: 'Alt' }],
    server: {
      version: 1,
      entries: entries ?? [
        { pageId: 'a', enabled: true, windows: [{ start: '00:00', end: '24:00', days: ['SAT'] }] },
        { pageId: 'b', enabled: true, windows: [] },
        { pageId: 'c', enabled: true, validFrom: '2020-12-24', validUntil: '2020-12-26', exclusive: false, expired: true, windows: [] },
      ],
    },
    sent: null,
  };
  const api = {
    getPlaylist: async () => JSON.parse(JSON.stringify(env.server)),
    savePlaylist: async (_t, pl) => {
      env.sent = JSON.parse(JSON.stringify(pl));
      env.server = { ...env.sent, version: env.server.version + 1 };
      return env.server;
    },
  };
  const box = document.createElement('div');
  document.body.append(box);
  const ed = createPlaylistEditor(box, { i18n, api, getTarget: () => ({ id: 't', name: 'T', timezone: 'Europe/Berlin' }), getPages: () => env.pages });
  await ed.load();
  const set = (selector, value) => {
    const el = box.querySelector(selector);
    ok(el, `${selector} exists`);
    el.value = value;
    el.dispatchEvent(new Event('change'));
  };
  return { env, ed, box, set };
}

export const tests = {
  async 'an entry whose range is over is marked expired, not removed'() {
    const { box } = await setup();
    try {
      const items = box.querySelectorAll('.playlist-entry');
      equal(items.length, 3);
      ok(items[2].classList.contains('is-expired'), 'expired class');
      ok(items[2].querySelector('.badge-expired'), 'expired badge');
      ok(!items[0].classList.contains('is-expired'));
      equal(box.querySelector('#pl-2-validFrom').value, '2020-12-24');
      equal(box.querySelector('#pl-2-validUntil').value, '2020-12-26');
    } finally {
      box.remove();
    }
  },
  async 'date range, exclusive mode and refresh interval are edited and saved'() {
    const { env, ed, box, set } = await setup();
    try {
      set('#pl-1-validFrom', '2026-12-26');
      set('#pl-1-validUntil', '2026-12-26');
      set('#pl-1-mode', 'exclusive');
      box.querySelector('#pl-1-addwin').click();
      set('#pl-1-w0-refresh', '5');
      ok(ed.isDirty());
      ok(box.querySelectorAll('.playlist-entry')[1].querySelector('.badge-exclusive'), 'exclusive badge');
      ok(await ed.save(), 'saved');
      const b = env.sent.entries.find((e) => e.pageId === 'b');
      equal(b.validFrom, '2026-12-26');
      equal(b.validUntil, '2026-12-26');
      equal(b.exclusive, true);
      equal(b.windows[0].refreshMinutes, 5);
      equal(env.sent.entries.find((e) => e.pageId === 'a').windows[0].refreshMinutes, null);
      ok(!ed.isDirty(), 'clean after save');
      // clearing the dates again
      set('#pl-1-validUntil', '');
      ok(await ed.save());
      equal(env.sent.entries.find((e) => e.pageId === 'b').validUntil, null);
    } finally {
      box.remove();
    }
  },
  async 'an inverted range and an interval out of bounds block the save with field errors'() {
    const { env, ed, box, set } = await setup();
    try {
      set('#pl-1-validFrom', '2026-12-27');
      set('#pl-1-validUntil', '2026-12-26');
      box.querySelector('#pl-0-addwin').click();
      set('#pl-0-w1-refresh', '31');
      equal(await ed.save(), false);
      equal(env.sent, null, 'nothing sent');
      equal(box.querySelector('#pl-1-validUntil').getAttribute('aria-invalid'), 'true');
      ok(box.querySelector('#pl-1-validUntil-err').textContent.includes('playlist.error.rangeInverted'));
      equal(box.querySelector('#pl-0-w1-refresh').getAttribute('aria-invalid'), 'true');
      ok(box.querySelector('#pl-0-w1-refresh-err').textContent.includes('playlist.error.invalidRefresh'));
      set('#pl-1-validUntil', '2026-12-28');
      set('#pl-0-w1-refresh', '');
      ok(await ed.save(), 'saved after the fixes');
    } finally {
      box.remove();
    }
  },
  async 'the checker shows only the exclusive page on its date (local model)'() {
    const { box, set } = await setup([
      { pageId: 'a', enabled: true, windows: [{ start: '00:00', end: '24:00', days: ['SAT'] }] },
      { pageId: 'b', enabled: true, validFrom: '2026-12-26', validUntil: '2026-12-26', exclusive: true, windows: [] },
      { pageId: 'c', enabled: true, windows: [] },
    ]);
    try {
      set('#pl-check', '2026-12-26T10:00');
      const result = box.querySelector('.checker-result').textContent;
      ok(result.includes('Besuch') && !result.includes('Start'), result);
      ok([...box.querySelectorAll('.checker-note')].some((p) => p.textContent === 'playlist.checkExclusive'), 'exclusive note');
      set('#pl-check', '2026-12-19T10:00');
      const before = box.querySelector('.checker-result').textContent;
      ok(before.includes('Start') && before.includes('Alt') && !before.includes('Besuch'), before);
    } finally {
      box.remove();
    }
  },
  async 'a page with a date range keeps the enabled checkbox as the only checkbox of its head'() {
    const { box } = await setup();
    try {
      // the adversary tests address the enabled flag as the n-th checkbox of the list: the new controls add none
      const boxes = box.querySelectorAll('.playlist-entry')[1].querySelectorAll('input[type="checkbox"]');
      equal(boxes.length, 1);
      deepEqual([...box.querySelectorAll('.playlist-entry')[1].querySelectorAll('input[type="date"]')].map((e) => e.id), ['pl-1-validFrom', 'pl-1-validUntil']);
    } finally {
      box.remove();
    }
  },
  async 'a window ending at 24:00 shows 24:00 (own time field), typed times are normalized and saved'() {
    const { env, ed, box, set } = await setup([{ pageId: 'a', enabled: true, windows: [{ start: '18:00', end: '24:00', days: ['MON'] }] }]);
    try {
      const end = box.querySelector('#pl-0-w0-end');
      equal(end.type, 'text', 'no native time input (it cannot show 24:00)');
      equal(end.value, '24:00');
      equal(box.querySelector('#pl-0-w0-start').value, '18:00');
      set('#pl-0-w0-start', '7');
      equal(box.querySelector('#pl-0-w0-start').value, '07:00');
      ok(await ed.save(), 'saved');
      deepEqual(env.sent.entries[0].windows.map((w) => [w.start, w.end]), [['07:00', '24:00']]);
      set('#pl-0-w0-start', '24');
      equal(await ed.save(), false, '24:00 is no start time');
      ok(box.querySelector('#pl-0-w0-start').getAttribute('aria-invalid') === 'true' || box.querySelector('.field-error'), 'field error shown');
    } finally {
      box.remove();
    }
  },
};
