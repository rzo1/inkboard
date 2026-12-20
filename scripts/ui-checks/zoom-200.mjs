// Regression of verification round 3 (mobile): at 200 % zoom on the target phones (Pixel 6a 206 CSS px, iPhone 17
// Pro Max 220 CSS px) no text in the view may run past the right edge (WCAG 1.4.4), on every main route, not only the
// ones the adversary listed. Horizontal scrollers (filter chip rows) are exempt. Plus: the photo tile's "ausgeblendet"
// badge stays inside its tile at 320 px and 206 px.
import { sleep } from '../lib/browser.mjs';

const ROUTES = ['#/start', '#/meals', '#/todos', '#/devices', '#/devices/t1', '#/more', '#/persons', '#/settings',
  '#/calendar', '#/messages', '#/photos', '#/transit', '#/weather', '#/waste', '#/wifi', '#/account'];

const PROBE = `(() => {
  const W = document.documentElement.clientWidth, out = [];
  const scroller = (el) => { for (let e = el.parentElement; e && e !== document.body; e = e.parentElement) if (/(auto|scroll)/.test(getComputedStyle(e).overflowX)) return true; return false; };
  for (const el of document.querySelectorAll('#ui-view *')) {
    if (el.closest('svg, [hidden], .ui-vh, .visually-hidden, .photos-badge-text')) continue;
    if (![...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim())) continue;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height || getComputedStyle(el).visibility === 'hidden') continue;
    if (r.right > W + 0.5 && !scroller(el)) out.push('"' + el.textContent.trim().slice(0, 30) + '" right=' + Math.round(r.right));
  }
  return [...new Set(out)];
})()`;
const BADGE = `[...document.querySelectorAll('.photos-badge')].map((b) => { const t = b.closest('.photos-tile').getBoundingClientRect(), r = b.getBoundingClientRect(); return r.right - t.right; }).filter((d) => d > 0.5).length`;

async function load(page, c, hash) {
  await page.send('Page.navigate', { url: c.url(hash) });
  await page.waitFor(`document.readyState === 'complete' && document.body.dataset.ready === '1'`);
  await sleep(400);
}

export default {
  id: 'zoom-200',
  pages: [],
  async check(page, c) {
    if (!c.vp.mobile || !c.mock) return;
    const sizes = c.vp.name === 'pixel-6a' ? [[206, 457], [320, 700]] : [[220, 478]];
    try {
      for (const [w, h] of sizes) {
        await page.send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: c.vp.dpr * 2, mobile: true });
        for (const hash of w === 320 ? ['#/photos'] : ROUTES) {
          await load(page, c, hash);
          const cut = await page.evaluate(PROBE);
          if (cut.length) c.fail(`${w}px ${hash}: text beyond the right edge: ${cut.slice(0, 4).join(' | ')}`);
          if (hash === '#/photos') {
            const n = await page.evaluate(BADGE);
            if (n) c.fail(`${w}px #/photos: ${n} "ausgeblendet" badge(s) overflow their tile`);
          }
        }
      }
    } finally {
      await page.send('Emulation.setDeviceMetricsOverride', { width: c.vp.width, height: c.vp.height, deviceScaleFactor: c.vp.dpr, mobile: c.vp.mobile });
    }
  },
};
