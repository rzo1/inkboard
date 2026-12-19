// Adversary review, round 2 (frontend pre-work after the fixes ec45c2f..1d091fa).
// BLOCKER/MAJOR tests fail by default. MINOR tests are skipped unless opted in:
//   node:    INKBOARD_ADVERSARY_MINOR=1 scripts/test-frontend.sh
//   browser: editor/tests.html?adversary=1
// DOM tests are skipped under node.
import { equal, ok, skip } from './assert.js';
import { safeNextPath } from '../../lib/api.js';

const MINOR_ENABLED =
  (typeof process !== 'undefined' && process.env && process.env.INKBOARD_ADVERSARY_MINOR === '1') ||
  (typeof location !== 'undefined' && new URLSearchParams(location.search).get('adversary') === '1');

function minor() {
  if (!MINOR_ENABLED) skip('MINOR adversary finding; opt in with INKBOARD_ADVERSARY_MINOR=1 (node) or ?adversary=1 (browser)');
}

function needDom() {
  if (typeof document === 'undefined') skip('needs a DOM');
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const i18n = { lang: 'de', t: (k, p) => (p ? `${k} ${JSON.stringify(p)}` : k), pick: (x) => (typeof x === 'string' ? x : x?.de ?? '') };

/** Fresh editor in its own iframe (mock mode). */
async function loadEditor(query = 'mock=1&latency=1', width = 1280, height = 900) {
  try {
    localStorage.removeItem('inkboard.editor.last');
  } catch {
    /* ignore */
  }
  const frame = document.createElement('iframe');
  frame.style.cssText = `width:${width}px;height:${height}px;border:0;position:absolute;left:-10000px;top:0`;
  frame.src = new URL(`../index.html?${query}`, import.meta.url).href;
  document.body.append(frame);
  const end = Date.now() + 20000;
  while (Date.now() < end) {
    const ready = frame.contentDocument?.body?.dataset.ready;
    if (ready === '1') break;
    if (ready === 'error') throw new Error('editor failed to boot in iframe');
    await sleep(100);
  }
  await sleep(300);
  return frame;
}

async function until(fn, timeout = 5000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    const v = fn();
    if (v) return v;
    await sleep(50);
  }
  return null;
}

export const tests = {
  // ------------------------------------------------------------------ MAJOR
  'MAJOR A1 safeNextPath: dot segments must not turn a path into a protocol-relative //host redirect'() {
    // new URL('/..//evil.com', base).pathname === '//evil.com'; the function checks value[1] BEFORE normalizing and
    // returns the normalized pathname, so the login page would location.assign('//evil.com') -> http://evil.com/.
    for (const v of ['/..//evil.example', '/.//evil.example', '/a/..//evil.example', '/%2e%2e//evil.example', '/%2e//evil.example']) {
      const r = safeNextPath(v);
      ok(!r.startsWith('//') && !r.startsWith('/\\'), `safeNextPath(${JSON.stringify(v)}) returned ${JSON.stringify(r)} (resolves to ${new URL(r, 'http://inkboard.local/').href})`);
      equal(new URL(r, 'http://inkboard.local/').origin, 'http://inkboard.local', `safeNextPath(${JSON.stringify(v)}) leaves the origin`);
    }
  },

  // ------------------------------------------------------------------ MINOR
  async 'MINOR re-login dialog: a double submit sends only one login request'() {
    needDom();
    const frame = await loadEditor('mock=1&latency=80');
    try {
      const win = frame.contentWindow;
      const doc = frame.contentDocument;
      const ed = win.inkboardEditor;
      ed.mock.expireSession();
      ed.reloadPage().catch(() => {});
      const dlg = await until(() => doc.querySelector('#relogin-dialog'));
      ok(dlg, 're-login dialog opened after a 401');
      dlg.querySelector('#relogin-pw').value = 'admin';
      const form = dlg.querySelector('form');
      const btn = dlg.querySelector('button[value="login"]');
      const before = ed.mock.log.filter((e) => e.path === '/api/admin/login').length;
      form.requestSubmit(btn); // user double-taps "Anmelden" (no busy state, button stays enabled)
      form.requestSubmit(btn);
      await sleep(600);
      const logins = ed.mock.log.filter((e) => e.path === '/api/admin/login').length - before;
      // each login rotates session + CSRF token (A2) and counts against the login rate limit
      equal(logins, 1, 'login requests for one double-tap');
    } finally {
      frame.remove();
    }
  },

  async 'MINOR drafts: a draft of an older layout version is not dropped silently'() {
    needDom();
    const frame = await loadEditor();
    try {
      const win = frame.contentWindow;
      const doc = frame.contentDocument;
      const ed = win.inkboardEditor;
      const w = ed.state.widgets[0];
      w.config = { ...w.config, adversaryMarker: 'unsaved work' };
      ed.changed();
      const keys = () => Object.keys(win.localStorage).filter((k) => k.startsWith('inkboard.editor.draft.'));
      ok(await until(() => keys().length > 0, 3000), 'draft stored after an edit');
      // e.g. the session expired on the phone, meanwhile the layout was saved from the desktop
      ed.mock.simulateConcurrentEdit(ed.state.pageId);
      await ed.reloadPage();
      await sleep(200);
      const banner = doc.querySelector('#banner');
      const told = banner && !banner.hidden && /draft|Entwurf/i.test(banner.textContent);
      ok(told || keys().length > 0, 'the unsaved draft was deleted without telling the user (takeDraft drops other versions)');
    } finally {
      try {
        for (const k of Object.keys(localStorage)) if (k.startsWith('inkboard.editor.draft.')) localStorage.removeItem(k);
      } catch {
        /* ignore */
      }
      frame.remove();
    }
  },

  async 'MINOR playlist: syncPages does not silently adopt a newer server version over local edits (lost update)'() {
    needDom();
    const { createPlaylistEditor } = await import('../playlist-editor.js');
    let pages = [{ id: 'a', name: 'A' }, { id: 'b', name: 'B' }];
    let server = { version: 1, entries: [{ pageId: 'a', enabled: true, windows: [] }, { pageId: 'b', enabled: true, windows: [] }] };
    let sent = null;
    const api = {
      getPlaylist: async () => JSON.parse(JSON.stringify(server)),
      savePlaylist: async (_t, pl) => {
        sent = JSON.parse(JSON.stringify(pl));
        if (pl.version !== server.version) throw Object.assign(new Error('conflict'), { kind: 'conflict' });
        server = { ...pl, version: server.version + 1 };
        return server;
      },
    };
    const box = document.createElement('div');
    document.body.append(box);
    try {
      const ed = createPlaylistEditor(box, { i18n, api, getTarget: () => ({ id: 't', name: 'T', timezone: 'Europe/Berlin' }), getPages: () => pages });
      await ed.load();
      // local edit: disable page B
      const cb = box.querySelectorAll('.playlist-entry input[type="checkbox"]')[1];
      cb.checked = false;
      cb.dispatchEvent(new Event('change'));
      ok(ed.isDirty(), 'local edit makes the playlist dirty');
      // meanwhile another device gave page A a time window (server v2), and this tab adds page C (server v3)
      server = { version: 3, entries: [{ pageId: 'a', enabled: true, windows: [{ start: '16:00', end: '20:00', days: ['MON'] }] }, { pageId: 'b', enabled: true, windows: [] }, { pageId: 'c', enabled: true, windows: [] }] };
      pages = [...pages, { id: 'c', name: 'C' }];
      await ed.syncPages();
      await ed.save();
      ok(sent, 'save request sent');
      const a = sent.entries.find((e) => e.pageId === 'a');
      ok(
        sent.version !== 3 || a.windows.length === 1,
        'save went through with the server version 3 but without the other device\'s window on page A: the concurrent change is overwritten without a 409',
      );
    } finally {
      box.remove();
    }
  },
};
