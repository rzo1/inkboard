// M7 adversary round 4: the grid conflict offers only "reload". After clicking it, the editor must hold the new grid
// and its next save must succeed (for a page that was moved by the rotation and for one that was not).
import { equal, ok, skip } from './assert.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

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

async function reloadThenSave(ctx, atBottom) {
  if (typeof document === 'undefined') skip('needs a DOM');
  const messages = {};
  for (const lang of ['de', 'en']) messages[lang] = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
  const frame = await loadEditor();
  try {
    const doc = frame.contentDocument;
    const ed = frame.contentWindow.inkboardEditor;
    ed.state.widgets.splice(1);
    const w = ed.state.widgets[0];
    w.y = atBottom ? ed.state.spec.rows - w.h : 0;
    ed.changed();
    ok(await ed.save(), 'first save');
    const rowsBefore = ed.state.spec.rows;
    ed.mock.simulateRotation('t1');
    ed.state.widgets[0].x = ed.state.widgets[0].x === 0 ? 1 : 0;
    ed.changed();
    equal(await ed.save(), false, 'stale save is a conflict');
    const banner = doc.querySelector('#banner');
    const reload = await until(() => [...banner.querySelectorAll('button')]
      .find((b) => b.textContent === messages.de['conflict.reload'] || b.textContent === messages.en['conflict.reload']));
    ok(reload, 'reload button');
    reload.click();
    ok(await until(() => ed.state.spec.rows !== rowsBefore, 5000), `editor holds the new grid (rows ${ed.state.spec.rows})`);
    ok(!ed.isDirty(), 'clean after reload');
    // a change on the new grid saves
    ed.state.widgets[0].x = ed.state.widgets[0].x === 0 ? 1 : 0;
    ed.changed();
    equal(await ed.save(), true, 'save after reload succeeds');
    equal(await ed.save(), true, 'and the next one too');
  } finally {
    try {
      for (const k of Object.keys(localStorage)) if (k.startsWith('inkboard.editor.draft.')) localStorage.removeItem(k);
    } catch {
      /* ignore */
    }
    frame.remove();
  }
}

export const tests = {
  async 'editor: after a grid conflict on a moved page, reload and save works'(ctx) {
    await reloadThenSave(ctx, true);
  },
  async 'editor: after a grid conflict on an unmoved page, reload and save works'(ctx) {
    await reloadThenSave(ctx, false);
  },
};
