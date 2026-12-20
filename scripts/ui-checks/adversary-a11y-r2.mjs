// ADVERSARY browser check, accessibility round 2 (WCAG 2.2 AA 2.4.3 Focus Order, 1.4.1 Use of Color).
// Mock only. Keyboard flows that must not drop the focus to <body> when a sheet closes, plus the tab bar's current
// state that must not be signalled by hue alone.

const ready = 'document.body.dataset.ready === "1"';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const KEY = { Enter: 13, Escape: 27, Tab: 9 };
async function press(page, k) {
  await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: k, code: k, windowsVirtualKeyCode: KEY[k] });
  if (k === 'Enter') await page.send('Input.dispatchKeyEvent', { type: 'char', text: '\r', key: k, code: k, windowsVirtualKeyCode: KEY[k] });
  await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code: k, windowsVirtualKeyCode: KEY[k] });
}
const active = `(() => { const el = document.activeElement; return !el || el === document.body ? 'BODY' : el.tagName.toLowerCase() + '.' + String(el.className).split(' ')[0]; })()`;
async function open(page, c, hash) {
  await page.send('Page.navigate', { url: c.url(hash) });
  await sleep(300);
  await page.waitFor(ready);
  await sleep(500);
}
/** Focus `selector` (the opener), Enter opens its sheet, focus the sheet's submit, Enter saves; focus must not be <body>. */
async function saveFlow(page, c, hash, selector, label) {
  await open(page, c, hash);
  await page.evaluate(`document.querySelector(${JSON.stringify(selector)}).focus(), true`);
  await press(page, 'Enter');
  await page.waitFor("!!document.querySelector('dialog[open]')");
  await sleep(300);
  await page.evaluate("[...document.querySelectorAll('dialog[open]')].at(-1).querySelector('.ui-sheet-foot [type=submit]').focus(), true");
  await press(page, 'Enter');
  await page.waitFor("!document.querySelector('dialog[open]')");
  await sleep(500);
  const where = await page.evaluate(active);
  if (where === 'BODY') c.fail(`${label}: after saving the sheet the focus is on <body> (expected back on the row / a stable control; WCAG 2.4.3)`);
}

export default {
  id: 'adversary-a11y-r2',
  pages: [],
  async check(page, c) {
    if (!c.mock) return;
    await saveFlow(page, c, '#/todos', '#ui-view .todos-open', 'todos: edit + Speichern');
    await saveFlow(page, c, '#/start', '#ui-view .start-meal', 'start: meal + Speichern');
    // cancelling an action sheet on Start ("Vorwoche übernehmen") must return to its tile
    await open(page, c, '#/start');
    await page.evaluate("document.querySelector('#ui-view [data-tile=\"copy-week\"]').focus(), true");
    await press(page, 'Enter');
    await page.waitFor("!!document.querySelector('dialog[open]')");
    await sleep(300);
    await press(page, 'Escape');
    await page.waitFor("!document.querySelector('dialog[open]')");
    await sleep(500);
    if ((await page.evaluate(active)) === 'BODY') c.fail('start: Escape on "Vorwoche übernehmen" drops the focus to <body> (WCAG 2.4.3)');
    // tab bar (phones): the current tab must differ by more than hue
    if (c.vp.mobile) {
      await open(page, c, '#/todos');
      const s = await page.evaluate(`(() => {
        const L = (c) => { const [r, g, b] = c.match(/[\\d.]+/g).slice(0, 3).map(Number).map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
        const cur = document.querySelector('#ui-tabbar .ui-tab[aria-current="page"]');
        const other = document.querySelector('#ui-tabbar .ui-tab:not([aria-current])');
        const a = getComputedStyle(cur), b = getComputedStyle(other);
        const ratio = (Math.max(L(a.color), L(b.color)) + 0.05) / (Math.min(L(a.color), L(b.color)) + 0.05);
        const cue = a.fontWeight !== b.fontWeight || a.backgroundColor !== b.backgroundColor || a.textDecorationLine !== b.textDecorationLine
          || a.boxShadow !== b.boxShadow || a.borderTopStyle + a.borderBottomStyle !== b.borderTopStyle + b.borderBottomStyle || getComputedStyle(cur, '::before').content !== getComputedStyle(other, '::before').content;
        return { ratio, cue };
      })()`);
      if (s.ratio < 3 && !s.cue) c.fail(`tab bar: the current tab differs from the others only by hue (luminance ratio ${s.ratio.toFixed(2)}:1, no other cue; WCAG 1.4.1)`);
    }
  },
};
