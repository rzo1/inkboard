// Adversary review, round 3 (frontend pre-work after the fixes 1f36462 and 64daf30).
// BLOCKER/MAJOR tests fail by default. MINOR tests are skipped unless opted in:
//   node:    INKBOARD_ADVERSARY_MINOR=1 scripts/test-frontend.sh
//   browser: editor/tests.html?adversary=1
// DOM tests are skipped under node. Tests without a severity prefix are regression guards and must pass.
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
const WIN = { start: '16:00', end: '20:00', days: ['MON'] };
const ORIGIN = 'http://inkboard.local';

async function until(fn, timeout = 5000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    const v = fn();
    if (v) return v;
    await sleep(50);
  }
  return null;
}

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

function clearDraftKeys() {
  try {
    localStorage.removeItem('inkboard.editor.last'); // the editor remembers the last page; do not leak it into later checks
    for (const k of Object.keys(localStorage)) if (k.startsWith('inkboard.editor.draft.')) localStorage.removeItem(k);
  } catch {
    /* ignore */
  }
}

async function playlistSetup() {
  const { createPlaylistEditor } = await import('../playlist-editor.js');
  const { ApiError } = await import('../../lib/api.js');
  const env = {
    pages: [{ id: 'a', name: 'A' }, { id: 'b', name: 'B' }],
    server: { version: 1, entries: [{ pageId: 'a', enabled: true, windows: [] }, { pageId: 'b', enabled: true, windows: [] }] },
    sent: [],
  };
  const api = {
    getPlaylist: async () => JSON.parse(JSON.stringify(env.server)),
    savePlaylist: async (_t, pl) => {
      env.sent.push(JSON.parse(JSON.stringify(pl)));
      if (pl.version !== env.server.version) throw new ApiError({ kind: 'conflict', status: 409, current: env.server });
      env.server = { ...JSON.parse(JSON.stringify(pl)), version: env.server.version + 1 };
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
  // ------------------------------------------------------------------ guards (must pass)
  'safeNextPath round 3: hostile inputs never leave the origin and are stable'() {
    const inputs = [
      '/%252e%252e/%252f%252fevil', '/%2e%2e%2f%2fevil', '/%2E%2e//evil', '/%2e%2E/%2fevil', '/;@evil', '/@evil', '/%00',
      '/a\r\n', '/\t/evil', '/%09/evil', '/%0d%0a/x', '/ä/ö', '/／/evil', '/．．//evil', '/。/evil',
      '/ ', '/ //evil', '/ //evil', '/​/evil', '/..;/evil', '/javascript:alert(1)', '/.%2e//evil',
      '/%2e./%2e%2e//evil', '/a/../..//evil', '/?//evil', '/#//evil', `/${'a'.repeat(5000)}`, '/x\n//evil', '/\u0000',
    ];
    for (const v of inputs) {
      const r = safeNextPath(v);
      ok(r[0] === '/' && !r.startsWith('//') && !r.includes('\\'), `${JSON.stringify(v)} -> ${JSON.stringify(r)}`);
      const u = new URL(r, ORIGIN);
      equal(u.origin, ORIGIN, `${JSON.stringify(v)} leaves the origin`);
      equal(u.pathname + u.search + u.hash, r, `${JSON.stringify(v)} is not stable`);
      ok(!/[\u0000-\u001f\u007f]/.test(r), `${JSON.stringify(v)} keeps control characters`);
    }
  },

  async 'stale draft banner renders HTML in the draft as text (no XSS through {time} or widget data)'() {
    needDom();
    clearDraftKeys();
    const frame = await loadEditor();
    try {
      const win = frame.contentWindow;
      const doc = frame.contentDocument;
      const ed = win.inkboardEditor;
      win.__pwned = false;
      const tid = encodeURIComponent(ed.state.target.id);
      const pid = encodeURIComponent(ed.state.pageId);
      const payload = '<img src=x onerror="window.__pwned=true">';
      win.localStorage.setItem(
        `inkboard.editor.draft.${tid}.${pid}.v-1`,
        JSON.stringify({ version: -1, savedAt: payload, widgets: [{ type: payload, x: 0, y: 0, w: 2, h: 2, config: { text: payload } }] }),
      );
      await ed.reloadPage();
      await sleep(300);
      const banner = doc.querySelector('#banner');
      ok(banner && !banner.hidden, 'stale draft offered');
      equal(banner.querySelector('img'), null, 'HTML from the draft was parsed into the banner');
      const restore = [...banner.querySelectorAll('button')].find((b) => /draft\.restore|Wiederherstellen|Restore/i.test(b.textContent));
      restore?.click();
      await sleep(500);
      equal(doc.querySelector('img[src="x"]'), null, 'HTML from the draft was parsed into the editor');
      equal(win.__pwned, false, 'script from the draft ran');
    } finally {
      clearDraftKeys();
      frame.remove();
    }
  },

  // ------------------------------------------------------------------ MINOR
  async 'MINOR playlist: a second syncPages after a merge conflict must not adopt the newer version (merge not idempotent)'() {
    needDom();
    const { env, ed, box, toggle } = await playlistSetup();
    try {
      toggle(0); // local: disable A
      // another device adds a window to A (same entry -> real conflict)
      env.server = { version: 2, entries: [{ pageId: 'a', enabled: true, windows: [WIN] }, { pageId: 'b', enabled: true, windows: [] }] };
      await ed.syncPages(); // e.g. after adding a page: conflict detected, old version kept
      await ed.syncPages(); // e.g. after reordering pages: nothing changed on the server since
      const saved = await ed.save();
      const last = env.sent[env.sent.length - 1];
      equal(last.version, 1, `after two syncs the save was sent with version ${last.version} (the conflict was forgotten)`);
      equal(saved, false, 'save must answer 409');
      equal(env.server.entries[0].windows.length, 1, "the other device's window on page A was silently overwritten (lost update)");
    } finally {
      box.remove();
    }
  },

  async 'MINOR drafts: deleting a page removes its drafts from localStorage (no orphans growing without bound)'() {
    needDom();
    clearDraftKeys();
    const frame = await loadEditor();
    try {
      const win = frame.contentWindow;
      const doc = frame.contentDocument;
      const ed = win.inkboardEditor;
      const tid = encodeURIComponent(ed.state.target.id);
      const pid = encodeURIComponent(ed.state.pageId);
      const prefix = `inkboard.editor.draft.${tid}.${pid}.`;
      const keys = () => Object.keys(win.localStorage).filter((k) => k.startsWith(prefix));
      // a draft left behind for this page (expired session in another tab, or an older version); the same happens for a
      // draft of a page that is NOT the current one: deletePage() never calls clearDrafts(tid, id) for it
      win.localStorage.setItem(`${prefix}v0`, JSON.stringify({ version: 0, savedAt: new Date().toISOString(), widgets: [] }));
      const w = ed.state.widgets[0];
      w.config = { ...w.config, adversaryMarker: 'x' };
      ed.changed();
      ok(await until(() => keys().length > 0, 3000), 'draft stored after an edit');
      const item = [...doc.querySelectorAll('#page-list .page-item')].find((li) => li.querySelector('[aria-current="true"], [aria-current="page"]')) ||
        doc.querySelectorAll('#page-list .page-item')[[...ed.state.pages].findIndex((p) => p.id === ed.state.pageId)];
      const del = item?.querySelector('.icon-btn.danger');
      ok(del, 'delete button of the current page found');
      del.click();
      const okBtn = await until(() => doc.querySelector('dialog[open] button[value="ok"]'), 3000);
      ok(okBtn, 'confirm dialog shown');
      okBtn.click();
      ok(await until(() => !ed.state.pages.some((p) => encodeURIComponent(p.id) === pid), 5000), 'page deleted');
      await sleep(800); // past the 400 ms draft debounce
      equal(keys().length, 0, `drafts of the deleted page stay in localStorage forever: ${JSON.stringify(keys())}`);
    } finally {
      clearDraftKeys();
      frame.remove();
    }
  },

  'MINOR safeNextPath: an encoded slash survives that becomes //host after one more decode (inconsistent with the /%5c rule)'() {
    // isSafeResult rejects /^\/%5c/i because a sink that decodes once more would see "/\host". The same reasoning applies
    // to %2f: "/%2f%2fevil.example" or "/%2e%2E/%2fevil.example" (-> "/%2fevil.example") become "//evil.example" or
    // "///evil.example" after one decodeURIComponent, i.e. a protocol-relative redirect to another host.
    for (const v of ['/%2f%2fevil.example', '/%2F/evil.example', '/%2e%2E/%2fevil.example']) {
      const r = safeNextPath(v);
      const once = decodeURIComponent(r);
      ok(!once.startsWith('//'), `safeNextPath(${JSON.stringify(v)}) = ${JSON.stringify(r)}, one decode later ${JSON.stringify(once)} -> ${new URL(once, ORIGIN).href}`);
    }
  },
};
