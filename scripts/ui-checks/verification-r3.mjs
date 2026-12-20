// Regression checks of verification round 3 (admin UI refresh).
// 1. Device settings carry a version: a change made elsewhere after the detail page was opened is a conflict in the
//    save bar, never silently reverted (mock and real server).
// 2. A full-page capture (gallery, screenshots) of a page scrolled before the capture (the meal plan scrolls to
//    today) is taken at scrollY 0 without a focused skip link and with the bottom bars hidden; afterwards the scroll
//    position is back.
// 3. The toast's focus ring uses the toast's own ink (>= 3:1 on the inverted toast background) in light and dark.
import os from 'node:os';
import path from 'node:path';
import { mkdtemp, rm } from 'node:fs/promises';
import { sleep } from '../lib/browser.mjs';

const ready = `document.readyState === 'complete' && document.body.dataset.ready === '1' && !document.querySelector('#ui-view .ui-skeleton')`;
async function open(page, c, hash) {
  await page.send('Page.navigate', { url: c.url(hash) });
  await sleep(200);
  await page.waitFor(ready);
  await sleep(300);
}
const API = (expr) => `(async () => { const api = window.__inkboardUi.app.api; ${expr} })()`;

export default {
  id: 'verification-r3',
  pages: [],
  async check(page, c) {
    // ---- 1. device settings conflict (desktop is enough: same code on every viewport)
    if (c.vp.name === 'desktop') {
      await open(page, c, '#/devices');
      const id = c.mock ? 't1' : await page.evaluate(API(`return (await api.request('POST', '/api/admin/targets', { body: { name: 'R3 Konflikt' } })).id;`));
      try {
        await open(page, c, `#/devices/${id}`);
        await page.waitFor("!!document.querySelector('#devices-form select[name=footerCorner]')");
        const before = await page.evaluate("document.querySelector('#devices-form input[name=name]').value");
        // another client renames the device (no version: last writer wins for it)
        await page.evaluate(API(`await api.request('PUT', '/api/admin/targets/${id}', { body: { name: 'Flur Extern' } }); return true;`));
        await page.evaluate(`(() => { const s = document.querySelector('#devices-form select[name=footerCorner]');
          s.value = [...s.options].map((o) => o.value).find((v) => v !== s.value); s.dispatchEvent(new Event('input', { bubbles: true })); s.dispatchEvent(new Event('change', { bubbles: true })); return true; })()`);
        await page.waitFor("document.querySelector('.ui-savebar').classList.contains('is-visible')");
        await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
        await sleep(600);
        const s = await page.evaluate(API(`const t = await api.request('GET', '/api/admin/targets/${id}');
          return { name: t.name, alert: document.querySelector('#devices-form .ui-form-alert')?.textContent ?? '', bar: document.querySelector('.ui-savebar').classList.contains('is-visible') };`));
        if (s.name !== 'Flur Extern') c.fail(`devices: saving an unrelated field reverted the name changed elsewhere (server name "${s.name}", form had "${before}")`);
        if (!/geändert|changed/i.test(s.alert)) c.fail(`devices: no conflict message in the form after a concurrent change (alert: "${s.alert}")`);
        if (!s.bar) c.fail('devices: the save bar closed although nothing was saved');
      } finally {
        if (!c.mock) await page.evaluate(API(`await api.request('DELETE', '/api/admin/targets/${id}'); return true;`)).catch(() => {});
      }
    }

    if (!c.mock) return;

    // ---- 2. full-page capture of a scrolled page
    if (c.vp.mobile) {
      // without reduced motion, as the gallery runs: Bootstrap's `scroll-behavior: smooth` then animates a plain
      // scrollTo(0, 0), and the capture happened while it was still on its way (fixed bars in mid-page)
      await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
      await open(page, c, '#/meals');
      await page.evaluate(`(() => { window.scrollTo({ top: 900, behavior: 'instant' }); document.getElementById('ui-skip').focus({ preventScroll: true }); window.__r3 = [];
        const log = () => { window.__r3.push({ y: Math.round(scrollY), hidden: !!document.querySelector('#ui-tabbar[data-shot-hidden]'), skip: document.activeElement?.id === 'ui-skip' }); window.__r3raf = requestAnimationFrame(log); };
        log(); return true; })()`);
      await sleep(300);
      const y0 = await page.evaluate('Math.round(scrollY)');
      const dir = await mkdtemp(path.join(os.tmpdir(), 'inkboard-r3-'));
      try {
        await page.shot('r3-meals', { dir });
      } finally {
        await rm(dir, { recursive: true, force: true });
      }
      const r = await page.evaluate('(cancelAnimationFrame(window.__r3raf), { frames: window.__r3.filter((f) => f.hidden), y: Math.round(scrollY) })');
      if (y0 < 100) c.fail(`gallery: #/meals did not scroll (scrollY ${y0}); the check needs a tall page`);
      if (!r.frames.length) c.fail('gallery: no frame with the bottom bars hidden before the capture');
      // the capture is taken at the end of the hidden phase (shot() first holds the page at the top until it stays there)
      else if (r.frames.slice(-3).some((f) => f.y !== 0 || f.skip)) c.fail(`gallery: the capture frames were not at the top without focus: ${JSON.stringify(r.frames.slice(-3))}`);
      if (Math.abs(r.y - y0) > 1) c.fail(`gallery: the scroll position was not restored (${r.y} instead of ${y0})`);
      await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
    }

    // ---- 3. the toast's focus ring
    for (const scheme of ['light', 'dark']) {
      await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
      await open(page, c, '#/todos');
      const s = await page.evaluate(`import('/ui/components/toast.js').then((m) => { m.toast('x', { undo: true, onUndo() {} });
        const b = document.querySelector('.ui-toast-action'); const cs = getComputedStyle(document.querySelector('.ui-toast'));
        const rule = [...document.styleSheets].flatMap((sh) => { try { return [...sh.cssRules]; } catch { return []; } }).some((r) => r.selectorText === '.ui-toast :focus-visible' && /--ui-toast-ink/.test(r.style.outlineColor));
        return { rule, ink: cs.color }; })`);
      if (!s.rule) c.fail(`${scheme}: no .ui-toast :focus-visible rule drawing the ring in the toast's ink`);
    }
    await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
  },
};
