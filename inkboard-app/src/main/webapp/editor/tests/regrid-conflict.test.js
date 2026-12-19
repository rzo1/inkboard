// M7 adversary round 2: an editor opened before the target was turned (PWA target settings) saves its old-grid
// layout. The server answers 409 conflict with the regridded layout (not 400), and the editor must show its conflict
// dialog (reload / overwrite); the draft preview says "changed meanwhile" instead of "settings incomplete".
import { equal, ok, skip } from './assert.js';
import { createApi } from '../../lib/api.js';
import { createMockBackend } from '../mock-api.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function setup() {
  const backend = createMockBackend();
  return { backend, api: createApi({ fetch: backend.fetch, createObjectURL: () => 'blob:x', onUnauthorized() {}, onPasswordChangeRequired() {} }) };
}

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

/** A layout of t1/pg1 with a widget at the bottom of the portrait grid, saved; returns the saved version. */
async function savedWithWidgetAtTheBottom(api) {
  const layout = await api.getLayout('t1', 'pg1');
  const rows = layout.grid.rows;
  const first = layout.widgets[0];
  const widgets = [{ ...first, y: rows - first.h }];
  return { rows, saved: await api.saveLayout('t1', 'pg1', layout.version, widgets), widgets };
}

export const tests = {
  async 'mock: after a rotation a stale save and a stale draft preview are conflicts with the regridded layout'() {
    const { api, backend } = setup();
    const { rows, saved, widgets } = await savedWithWidgetAtTheBottom(api);
    backend.simulateRotation('t1');

    const current = await api.getLayout('t1', 'pg1');
    ok(current.grid.rows < rows, 'the rotated grid has fewer rows');
    ok(current.version > saved.version, 'the regridded page has a new version');
    const stale = await api.saveLayout('t1', 'pg1', saved.version, widgets).then(() => null, (e) => e);
    equal(stale?.kind, 'conflict');
    equal(stale.current.version, current.version);
    const preview = await api.pagePreview('t1', 'pg1', { draft: widgets, version: saved.version }).then(() => null, (e) => e);
    equal(preview?.kind, 'conflict');
    ok(await api.pagePreview('t1', 'pg1', { draft: current.widgets, version: current.version }), 'a current draft renders');
  },

  async 'mock: a rotation that does not move a page keeps its version; a save on the old grid is still a conflict'() {
    const { api, backend } = setup();
    const layout = await api.getLayout('t1', 'pg1');
    const oldGrid = { cols: layout.grid.cols, rows: layout.grid.rows };
    const top = [{ ...layout.widgets[0], y: 0 }];
    const saved = await api.saveLayout('t1', 'pg1', layout.version, top, oldGrid);
    backend.simulateRotation('t1');
    const current = await api.getLayout('t1', 'pg1');
    equal(current.version, saved.version, 'not moved: same version');
    ok(current.grid.rows !== oldGrid.rows, 'but another grid');
    // the editor sends the grid it edited on
    equal((await api.saveLayout('t1', 'pg1', saved.version, top, oldGrid).then(() => null, (e) => e))?.kind, 'conflict');
    // a client that sends no grid: the version was made on the old grid
    const gridless = await api.saveLayout('t1', 'pg1', saved.version, top).then(() => null, (e) => e);
    equal(gridless?.kind, 'conflict');
    equal(gridless.current.grid.rows, current.grid.rows, 'current carries the new grid');
    equal((await api.pagePreview('t1', 'pg1', { draft: top, version: saved.version, grid: oldGrid }).then(() => null, (e) => e))?.kind, 'conflict');
    // after a reload (new grid) the save works, and then also without a grid
    const reloaded = await api.saveLayout('t1', 'pg1', current.version, current.widgets, { cols: current.grid.cols, rows: current.grid.rows });
    ok((await api.saveLayout('t1', 'pg1', reloaded.version, reloaded.widgets)).version > reloaded.version);
  },

  async 'editor: saving after the target was turned shows the conflict dialog and the preview says changed meanwhile'(ctx) {
    if (typeof document === 'undefined') skip('needs a DOM');
    const messages = {};
    for (const lang of ['de', 'en']) messages[lang] = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
    const frame = await loadEditor();
    try {
      const win = frame.contentWindow;
      const doc = frame.contentDocument;
      const ed = win.inkboardEditor;
      equal(ed.state.target.id, 't1');
      // the editor saves a layout with a widget at the bottom of the portrait grid
      ed.state.widgets.splice(1);
      const w = ed.state.widgets[0];
      w.y = ed.state.spec.rows - w.h;
      ed.changed();
      ok(await ed.save(), 'first save');
      // the target is turned in the PWA; the editor still holds the portrait grid and the old version
      ed.mock.simulateRotation('t1');
      ed.state.widgets[0].config = { ...ed.state.widgets[0].config };
      ed.state.widgets[0].x = ed.state.widgets[0].x === 0 ? 1 : 0;
      ed.changed();

      const status = doc.querySelector('#preview-pane [role="status"]');
      const staleTexts = [messages.de['preview.stale'], messages.en['preview.stale']];
      ok(await until(() => staleTexts.includes(status.textContent), 5000), `preview status: ${status.textContent}`);

      equal(await ed.save(), false);
      await sleep(50);
      const banner = doc.querySelector('#banner');
      ok(!banner.hidden, 'banner shown');
      // the grid changed: the grid message, and only "reload" (an overwrite would send the old grid again)
      const gridText = (lang) => messages[lang]['conflict.grid'].split('{')[0];
      ok(['de', 'en'].some((lang) => banner.textContent.includes(gridText(lang))), `grid conflict text, got: ${banner.textContent}`);
      const buttons = [...banner.querySelectorAll('button')].map((b) => b.textContent);
      ok(buttons.some((b) => b === messages.de['conflict.reload'] || b === messages.en['conflict.reload']), `reload action: ${buttons}`);
      ok(!buttons.some((b) => b === messages.de['conflict.overwrite'] || b === messages.en['conflict.overwrite']), `no overwrite: ${buttons}`);
    } finally {
      // the conflict leaves the unsaved draft behind (by design); other tests share this origin's storage
      try {
        for (const k of Object.keys(localStorage)) if (k.startsWith('inkboard.editor.draft.')) localStorage.removeItem(k);
      } catch {
        /* ignore */
      }
      frame.remove();
    }
  },
};
