// Adversary, mobile round 3: at 200 % page zoom on the target phones (Pixel 6a 206 CSS px, iPhone 17 Pro Max 220 CSS px)
// no text of a list row may be cut off by its card (WCAG 1.4.4: no loss of content at 200 %).
import { sleep } from '../lib/browser.mjs';

const PROBE = `(() => {
  const W = document.documentElement.clientWidth, out = [];
  const scroller = (el) => { for (let e = el.parentElement; e && e !== document.body; e = e.parentElement) if (/(auto|scroll)/.test(getComputedStyle(e).overflowX)) return true; return false; };
  for (const el of document.querySelectorAll('#ui-view *')) {
    if (el.closest('svg, [hidden], .ui-vh, .visually-hidden')) continue;
    if (![...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim())) continue;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height || getComputedStyle(el).visibility === 'hidden') continue;
    if (r.right > W + 0.5 && !scroller(el)) out.push('"' + el.textContent.trim().slice(0, 30) + '" right=' + Math.round(r.right));
  }
  return [...new Set(out)];
})()`;

export default {
  id: 'adversary-mobile-r3',
  pages: [],
  async check(page, c) {
    if (!c.vp.mobile) return;
    const [w, h] = c.vp.name === 'pixel-6a' ? [206, 457] : [220, 478];
    await page.send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: c.vp.dpr * 2, mobile: true });
    try {
      for (const hash of ['#/devices', '#/devices/t1', '#/messages', '#/transit', '#/weather']) {
        await page.send('Page.navigate', { url: c.url(hash) });
        await page.waitFor(`document.readyState === 'complete' && document.body.dataset.ready === '1'`);
        await sleep(400);
        const cut = await page.evaluate(PROBE);
        if (cut.length) c.fail(`[${c.vp.name}] 200 % zoom ${hash}: text beyond ${w}px: ${cut.slice(0, 4).join(' | ')}`);
      }
    } finally {
      await page.send('Emulation.setDeviceMetricsOverride', { width: c.vp.width, height: c.vp.height, deviceScaleFactor: c.vp.dpr, mobile: c.vp.mobile });
    }
  },
};
