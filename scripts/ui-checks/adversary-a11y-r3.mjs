// ADVERSARY browser check, accessibility round 3 (WCAG 2.2 AA 1.4.11 / 2.4.7 focus indicator, 2.2.1 Timing
// Adjustable). Mock only.
//
// 1. The focus ring of the toast's action ("Rückgängig") must reach 3:1 against the toast it is drawn on, in light
//    and dark. Measured at ab0a336: 2.33:1 (light, #1f5f5b on #1c1b19) and 1.37:1 (dark, #9ad3cb on #ede8de); the
//    button has no other focus cue (only :hover changes its background).
// 2. Deleting a meal has no confirmation; the only way back is the toast's "Rückgängig", which disappears after 8 s.
//    A keyboard / screen reader user must be able to reach it in a few keystrokes (or the time limit must be
//    adjustable). Measured at ab0a336: 21 Tab presses on desktop, 26 on the Pixel 6a from where the focus lands.

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const KEY = { Enter: 13, Tab: 9 };
async function press(page, k, modifiers = 0) {
  await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: k, code: k, windowsVirtualKeyCode: KEY[k], modifiers });
  if (k === 'Enter') await page.send('Input.dispatchKeyEvent', { type: 'char', text: '\r', key: k, code: k, windowsVirtualKeyCode: 13 });
  await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code: k, windowsVirtualKeyCode: KEY[k], modifiers });
}
async function open(page, c, hash) {
  await page.send('Page.navigate', { url: c.url(hash) });
  await sleep(300);
  await page.waitFor('document.body.dataset.ready === "1"');
  await sleep(500);
}
/** Contrast of the focused element's focus indicator against the colour right outside it (outline) or, if the
 * element changes its own background on focus, that change; the best of both. */
const RING = `(() => {
  const el = document.activeElement;
  const parse = (c) => { const m = c.match(/rgba?\\(([^)]+)\\)/); if (!m) return null; const p = m[1].split(/[ ,\\/]+/).filter(Boolean).map(Number); return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 }; };
  const lum = ({ r, g, b }) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
  const blend = (t, b) => ({ r: t.r * t.a + b.r * (1 - t.a), g: t.g * t.a + b.g * (1 - t.a), b: t.b * t.a + b.b * (1 - t.a), a: 1 });
  const bgOf = (e0) => { const layers = []; for (let e = e0; e; e = e.parentElement) { const c = parse(getComputedStyle(e).backgroundColor); if (c && c.a > 0) { layers.push(c); if (c.a >= 1) break; } } let base = { r: 255, g: 255, b: 255, a: 1 }; for (const l of layers.reverse()) base = blend(l, base); return base; };
  const R = (a, b) => (Math.max(lum(a), lum(b)) + 0.05) / (Math.min(lum(a), lum(b)) + 0.05);
  const s = getComputedStyle(el);
  const around = bgOf(el.parentElement);
  const ring = s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) > 0 ? R(parse(s.outlineColor), around) : 1;
  const fill = R(bgOf(el), around);
  return { focused: el.className, ratio: Math.max(ring, fill) };
})()`;

export default {
  id: 'adversary-a11y-r3',
  pages: [],
  async check(page, c) {
    if (!c.mock) return;
    for (const scheme of ['light', 'dark']) {
      await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
      await open(page, c, '#/todos');
      await page.evaluate("import('/ui/components/toast.js').then((m) => m.toast('Erledigt', { undo: true, onUndo() {} })), true");
      await sleep(300);
      // keyboard focus (focus-visible): Tab from the last control before the toast
      await page.evaluate(`(() => { const b = document.querySelector('.ui-toast-action'); const all = [...document.querySelectorAll('a[href], button, input')].filter((x) => x.offsetParent && !b.contains(x) && (x.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING)); all.at(-1).focus(); return true; })()`);
      await press(page, 'Tab');
      await sleep(150);
      const r = await page.evaluate(RING);
      if (!/ui-toast-action/.test(r.focused)) c.fail(`${scheme}: Tab did not reach the toast action (focus on ${r.focused})`);
      else if (r.ratio < 3) c.fail(`${scheme}: focus indicator of the toast's "Rückgängig" has ${r.ratio.toFixed(2)}:1 against the toast (needs >= 3:1; WCAG 1.4.11 / 2.4.7)`);
    }

    await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
    await open(page, c, '#/meals');
    await page.evaluate("[...document.querySelectorAll('#ui-view button.meals-slot')].find((b) => /Müsli/.test(b.textContent)).focus(), true");
    await press(page, 'Enter');
    await page.waitFor("!!document.querySelector('dialog[open]')");
    await sleep(300);
    await page.evaluate("[...document.querySelectorAll('dialog[open] button')].find((x) => /löschen/i.test(x.textContent)).focus(), true");
    await press(page, 'Enter');
    await page.waitFor("!document.querySelector('dialog[open]') && !!document.querySelector('.ui-toast-action')");
    await sleep(600);
    const LIMIT = 3; // a few keystrokes (e.g. focus lands next to it, or a shortcut / Shift+Tab reaches it)
    let reached = false;
    for (const shift of [0, 8]) {
      for (let n = 0; n < LIMIT && !reached; n++) {
        await press(page, 'Tab', shift);
        reached = await page.evaluate("document.activeElement?.classList.contains('ui-toast-action') === true");
      }
    }
    if (!reached) c.fail(`meals: after "Eintrag löschen" (no confirmation) the only undo is a toast that closes after 8 s, and the keyboard cannot reach its "Rückgängig" within ${LIMIT} Tab or Shift+Tab presses (WCAG 2.2.1)`);
  },
};
