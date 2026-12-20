// Adversary, mobile round 2: a sheet must stay usable while the on-screen keyboard is open (sheet.js followKeyboard
// sets --ui-kb on the dialog). The keyboard covers about 40 % of the layout viewport (iPhone portrait 380/956, phone
// landscape ~200/440, 200 % page zoom ~190/478). DOM only (browser runner); the result depends on the viewport, so
// the browser check runs it at Pixel 6a, iPhone 17 Pro Max, desktop, and the probe additionally at 220x478 and 956x440.
import { ok, skip } from './assert.js';
import { h } from '../core/dom.js';
import { openSheet, closeAllSheets } from '../components/sheet.js';
import { field } from '../components/fields.js';

const isDom = typeof document !== 'undefined' && typeof HTMLDialogElement !== 'undefined';

async function withKeyboardSheet(check) {
  const p = openSheet({
    title: 'Aufgabe bearbeiten',
    content: [
      field({ name: 'title', label: 'Aufgabe', required: true, value: 'Geschenk für Oma besorgen' }),
      field({ name: 'notes', label: 'Notizen', as: 'textarea' }),
      field({ name: 'due', label: 'Fällig', attrs: { type: 'date' } }),
    ],
    onSubmit: () => true,
    extraActions: [{ label: 'Aufgabe löschen', kind: 'danger', run: () => null }],
  });
  const dialog = document.querySelector('dialog.ui-sheet[open]');
  const kb = Math.round(innerHeight * 0.4);
  dialog.style.setProperty('--ui-kb', `${kb}px`);
  // after the 0.24 s open animation (its translateY would distort the rects)
  await new Promise((r) => setTimeout(r, 400));
  try {
    await check(dialog, innerHeight - kb);
  } finally {
    closeAllSheets(document);
    await p;
  }
}

export const tests = {
  async 'sheet + keyboard: the whole sheet (incl. Speichern) is above the keyboard'() {
    if (!isDom) return skip('DOM only');
    await withKeyboardSheet((dialog, kbTop) => {
      const save = [...dialog.querySelectorAll('button[type=submit]')][0].getBoundingClientRect();
      const d = dialog.getBoundingClientRect();
      ok(d.bottom <= kbTop + 1, `sheet bottom ${Math.round(d.bottom)} px is behind the keyboard (keyboard top ${kbTop} px, viewport ${innerWidth}x${innerHeight})`);
      ok(save.bottom <= Math.min(kbTop, d.bottom) + 1, `"Speichern" (bottom ${Math.round(save.bottom)} px) is hidden (keyboard top ${kbTop}, sheet bottom ${Math.round(d.bottom)}; viewport ${innerWidth}x${innerHeight})`);
    });
  },
  async 'sheet + keyboard: the focused 48 px field fits into the visible sheet body'() {
    if (!isDom) return skip('DOM only');
    await withKeyboardSheet((dialog) => {
      const body = dialog.querySelector('.ui-sheet-body');
      ok(body.clientHeight >= 72, `only ${body.clientHeight} px of the form are visible above the footer (viewport ${innerWidth}x${innerHeight}): the field being typed into is not visible`);
    });
  },
};
