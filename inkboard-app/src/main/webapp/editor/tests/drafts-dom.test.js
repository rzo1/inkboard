// DOM test for the draft housekeeping on editor load (browser only; skipped under node).
import { equal, ok, skip } from './assert.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const P = 'inkboard.editor.draft.';

function clear() {
  for (const k of Object.keys(localStorage)) if (k.startsWith(P)) localStorage.removeItem(k);
  localStorage.removeItem('inkboard.editor.last');
}

export const tests = {
  async 'editor load sweeps orphaned, old and excess drafts'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    clear();
    const now = Date.now();
    const put = (k, ageDays) => localStorage.setItem(P + k, JSON.stringify({ version: 1, savedAt: new Date(now - ageDays * 864e5).toISOString(), widgets: [] }));
    put('t1.gone.v1', 0); // page of the loaded target that no longer exists
    put('t1.pg2.v1', 1); // existing page: kept
    put('other.p.v1', 15); // older than 14 days
    for (let i = 0; i < 55; i += 1) put(`other.p${i}.v1`, 2 + i / 100); // 55 + 1 fresh -> cap 50
    const frame = document.createElement('iframe');
    frame.style.cssText = 'width:1280px;height:900px;border:0;position:absolute;left:-10000px;top:0';
    frame.src = new URL('../index.html?mock=1&latency=1', import.meta.url).href;
    document.body.append(frame);
    try {
      for (let i = 0; i < 200 && frame.contentDocument?.body?.dataset.ready !== '1'; i += 1) await sleep(100);
      const keys = Object.keys(localStorage).filter((k) => k.startsWith(P));
      ok(!keys.includes(`${P}t1.gone.v1`), 'orphan of a deleted page removed');
      ok(!keys.includes(`${P}other.p.v1`), 'draft older than 14 days removed');
      ok(keys.includes(`${P}t1.pg2.v1`), 'draft of an existing page kept (newest)');
      equal(keys.length, 50, 'capped at 50');
      ok(!keys.includes(`${P}other.p54.v1`), 'oldest removed first');
      ok(keys.includes(`${P}other.p0.v1`));
    } finally {
      clear();
      frame.remove();
    }
  },
};
