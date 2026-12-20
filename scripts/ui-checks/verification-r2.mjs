// Regression checks of the verification findings, round 2 (admin UI refresh). Mock only.
// - Sheets with the on-screen keyboard open (--ui-kb as sheet.js followKeyboard sets it) at the viewports the standard
//   runs do not cover: phone landscape (both target phones are wider than 768 px there) and 200 % page zoom. Runs the
//   DOM tests of ui/tests/adversary-mobile-r2.test.js at each of them.
// - 200 % zoom: the back link shows the chevron only instead of "G…" (its label stays the accessible name).
// - Desktop: the sidebar toggle has no aria-pressed next to its changing label.
// - Phones: the current tab differs from the others by more than hue (also in adversary-a11y-r2.mjs).
// - Phones: full-page captures (gallery, lib/browser.mjs shot) hide the bottom-anchored fixed bars (tab bar, quick
//   add) and show them again afterwards; the app bar stays.

import { HIDE_BOTTOM_FIXED, UNHIDE_BOTTOM_FIXED } from '../lib/browser.mjs';

const ready = 'document.body.dataset.ready === "1"';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const EXTRA = [
  { name: 'iphone-landscape', width: 956, height: 440, dpr: 3, mobile: true },
  { name: 'pixel-landscape', width: 915, height: 412, dpr: 2.625, mobile: true },
  { name: 'iphone-200pct', width: 220, height: 478, dpr: 6, mobile: true },
  { name: 'pixel-200pct', width: 206, height: 457, dpr: 5.25, mobile: true },
  { name: 'desktop', width: 1280, height: 900, dpr: 1, mobile: false },
];

async function open(page, c, hash) {
  await page.send('Page.navigate', { url: c.url(hash) });
  await sleep(300);
  await page.waitFor(ready);
  await sleep(300);
}

export default {
  id: 'verification-r2',
  pages: [],
  async check(page, c) {
    if (!c.mock) return;
    if (c.vp.name === 'desktop') {
      // sidebar toggle: label names the action, no contradicting aria-pressed
      await open(page, c, '#/start');
      const t = await page.evaluate(`(() => { const b = document.querySelector('.ui-side-toggle'); return b && { pressed: b.getAttribute('aria-pressed'), label: b.getAttribute('aria-label') }; })()`);
      if (!t) c.fail('sidebar toggle not found');
      else if (t.pressed !== null) c.fail(`sidebar toggle has aria-pressed="${t.pressed}" next to its label "${t.label}"`);

      // the extra viewports, one after the other in this tab
      for (const vp of EXTRA) {
        await page.send('Emulation.setDeviceMetricsOverride', { width: vp.width, height: vp.height, deviceScaleFactor: vp.dpr, mobile: vp.mobile });
        await open(page, c, '#/start');
        const res = await page.evaluate(`(async () => {
          const m = await import('/ui/tests/adversary-mobile-r2.test.js?_=' + Math.random());
          const out = [];
          for (const [n, f] of Object.entries(m.tests)) {
            try { await f(); } catch (e) { if (e.name !== 'SkipError') out.push(n + ': ' + e.message); }
          }
          return out;
        })()`);
        for (const r of res) c.fail(`${vp.name}: ${r}`);
        if (vp.width < 300) {
          await open(page, c, '#/devices/t1');
          const b = await page.evaluate(`(() => {
            const a = document.querySelector('#ui-appbar .ui-back'); if (!a) return null;
            const l = a.querySelector('.ui-back-label');
            return { labelWidth: l.getBoundingClientRect().width, text: l.textContent, clipped: l.scrollWidth > l.clientWidth + 1, w: a.getBoundingClientRect().width };
          })()`);
          if (!b) c.fail(`${vp.name}: no back link on #/devices/t1`);
          else if (b.labelWidth > 2 && b.clipped) c.fail(`${vp.name}: the back link label "${b.text}" is cut off (${Math.round(b.labelWidth)} px visible)`);
          else if (b.w < 43.5) c.fail(`${vp.name}: the back link is ${Math.round(b.w)} px wide (< 44 px)`);
        }
      }
      await page.send('Emulation.setDeviceMetricsOverride', { width: c.vp.width, height: c.vp.height, deviceScaleFactor: c.vp.dpr, mobile: c.vp.mobile });
    }
    if (c.vp.mobile) {
      await open(page, c, '#/todos');
      const s = await page.evaluate(`(() => {
        const cur = document.querySelector('#ui-tabbar .ui-tab[aria-current="page"]');
        const other = document.querySelector('#ui-tabbar .ui-tab:not([aria-current])');
        const a = getComputedStyle(cur), b = getComputedStyle(other);
        const ia = getComputedStyle(cur.querySelector('.ui-icon')), ib = getComputedStyle(other.querySelector('.ui-icon'));
        return { weight: a.fontWeight !== b.fontWeight, pill: ia.backgroundColor !== ib.backgroundColor };
      })()`);
      if (!s.weight || !s.pill) c.fail(`tab bar: current tab needs a bolder label and a pill behind its icon (weight differs: ${s.weight}, pill: ${s.pill})`);

      const vis = `[...document.querySelectorAll('#ui-tabbar, .todos-quickbar, #ui-appbar')].map((e) => e.id || e.className.split(' ')[0]) + '=' + [...document.querySelectorAll('#ui-tabbar, .todos-quickbar, #ui-appbar')].map((e) => getComputedStyle(e).visibility)`;
      await page.evaluate(HIDE_BOTTOM_FIXED);
      const hidden = await page.evaluate(`({ tab: getComputedStyle(document.querySelector('#ui-tabbar')).visibility, quick: document.querySelector('.todos-quickbar:not([hidden])') ? getComputedStyle(document.querySelector('.todos-quickbar')).visibility : 'hidden', bar: getComputedStyle(document.querySelector('#ui-appbar')).visibility })`);
      await page.evaluate(UNHIDE_BOTTOM_FIXED);
      const back = await page.evaluate(`getComputedStyle(document.querySelector('#ui-tabbar')).visibility`);
      if (hidden.tab !== 'hidden' || hidden.quick !== 'hidden') c.fail(`full-page capture: bottom bars not hidden (${JSON.stringify(hidden)}; ${await page.evaluate(vis)})`);
      if (hidden.bar === 'hidden') c.fail('full-page capture: the app bar at the top was hidden too');
      if (back !== 'visible') c.fail(`full-page capture: the tab bar stays hidden afterwards (${back})`);
    }
  },
};
