// Adversary tests, accessibility round 1 (WCAG 2.2 AA). Browser only (needs <dialog>, CSS and the top layer).
import { ok, skip } from './assert.js';
import { openSheet, closeAllSheets } from '../components/sheet.js';
import { toast } from '../components/toast.js';
import { segmented } from '../components/choice.js';

const lum = (rgb) => {
  const [r, g, b] = rgb.match(/\d+(\.\d+)?/g).slice(0, 3).map(Number).map((v) => {
    const c = v / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
const ratio = (a, b) => {
  const x = lum(a);
  const y = lum(b);
  return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
};

export const tests = {
  'ADVERSARY a11y: a toast raised while a sheet is open is perceivable (not behind the modal, not inert)'() {
    if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
    return (async () => {
      const done = openSheet({ title: 'Probe', content: [], onSubmit: () => true });
      try {
        const close = toast('Löschen fehlgeschlagen', { kind: 'error' });
        const el = [...document.querySelectorAll('.ui-toast')].find((t) => t.textContent.includes('Löschen fehlgeschlagen'));
        ok(el, 'toast rendered');
        // showModal() makes everything outside the dialog inert (removed from the accessibility tree, not
        // clickable) and paints it below the top layer: the error must live inside the open dialog or in the top layer
        const inDialog = !!el.closest('dialog[open]');
        const region = el.closest('.ui-toasts');
        let topLayer = false;
        try {
          topLayer = !!region && (region.matches(':popover-open') || region.matches(':modal'));
        } catch {
          topLayer = false;
        }
        close();
        ok(inDialog || topLayer, 'the toast sits outside the modal dialog: screen readers do not announce it and it is painted under the backdrop (WCAG 4.1.3 / 3.3.1)');
      } finally {
        closeAllSheets();
        await done;
      }
    })();
  },
  'ADVERSARY a11y: the selected segment of a segmented control differs by >= 3:1 from the unselected ones (light and dark)'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const html = document.documentElement;
    const before = html.getAttribute('data-bs-theme');
    const host = document.getElementById('fixture') ?? document.body;
    const problems = [];
    try {
      for (const theme of ['light', 'dark']) {
        html.setAttribute('data-bs-theme', theme);
        const seg = segmented({ name: `adv-seg-${theme}`, label: 'Sprache', value: 'de', options: [{ value: 'de', label: 'Deutsch' }, { value: 'en', label: 'English' }] });
        host.append(seg);
        const [on, off] = seg.querySelectorAll('.ui-segment label');
        const track = getComputedStyle(seg.querySelector('.ui-segmented-track')).backgroundColor;
        const so = getComputedStyle(on);
        const sf = getComputedStyle(off);
        const onBg = so.backgroundColor.startsWith('rgba(0, 0, 0, 0)') ? track : so.backgroundColor;
        const offBg = sf.backgroundColor.startsWith('rgba(0, 0, 0, 0)') ? track : sf.backgroundColor;
        const indicator = ratio(onBg, offBg);
        const text = ratio(so.color, sf.color);
        const weight = Number(so.fontWeight) - Number(sf.fontWeight);
        // a state indicator needs 3:1 (WCAG 1.4.11) -- either the pill against the track, or a non-colour cue
        if (indicator < 3 && text < 3 && weight < 200) problems.push(`${theme}: pill ${indicator.toFixed(2)}:1, label colour ${text.toFixed(2)}:1, same weight`);
        seg.remove();
      }
    } finally {
      if (before === null) html.removeAttribute('data-bs-theme');
      else html.setAttribute('data-bs-theme', before);
    }
    ok(!problems.length, `selected segment is not distinguishable: ${problems.join('; ')}`);
  },
  async 'ADVERSARY a11y: keyboard focus cannot end up hidden under the fixed app bar / tab bar (scroll-padding, WCAG 2.4.11)'(ctx) {
    if (!ctx?.readText) skip('needs the files');
    const css = (await ctx.readText('ui/shell.css')) + (await ctx.readText('ui/theme.css')) + (await ctx.readText('ui/components.css'));
    // the document scrolls under position:fixed bars (app bar on top, tab bar / save bar at the bottom); without
    // scroll-padding on the scroller the browser scrolls a newly focused row to the very edge, under the bar
    ok(/html[^{]*\{[^}]*scroll-padding(-top|-block)?\s*:/.test(css) || /:root[^{]*\{[^}]*scroll-padding/.test(css),
      'no scroll-padding on the root scroller: Tab/Shift+Tab leaves the focused row completely under the fixed bars');
  },
};
