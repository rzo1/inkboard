// Regression tests of the verification findings, round 2 (admin UI refresh). Node-safe parts run everywhere,
// DOM parts only in the browser runner (which also runs them at Pixel 6a, iPhone 17 Pro Max and desktop;
// scripts/ui-checks/verification-r2.mjs adds phone landscape and 200 % page zoom).
import { ok, equal, skip } from './assert.js';
import { createUiI18n } from '../core/i18n.js';
import { sectionLoadError } from '../core/section-css.js';
import { compactSheet, focusSignature, openSheet, closeAllSheets, restoreFocus } from '../components/sheet.js';
import { h } from '../core/dom.js';
import { busy } from '../components/button.js';

const isDom = typeof document !== 'undefined' && typeof HTMLDialogElement !== 'undefined';
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

export const tests = {
  async 'a message file that answers 503 is shown like a failed module load (network), not "Unerwarteter Fehler"'() {
    const i18n = createUiI18n({ lang: 'de', storage: null, document: null, fetch: async () => ({ ok: false, status: 503, json: async () => ({}) }) });
    let err = null;
    try {
      await i18n.load('weather');
    } catch (e) {
      err = e;
    }
    ok(err, 'load rejects');
    equal(err.status, 503);
    equal(sectionLoadError(err).kind, 'network');
    // a programming error stays what it is
    const other = new Error('boom');
    ok(sectionLoadError(other) === other);
  },

  'compactSheet: little height (landscape, 200 % zoom, keyboard) or a narrow page'() {
    equal(compactSheet({ innerHeight: 915, innerWidth: 412 }), false, 'Pixel 6a portrait');
    equal(compactSheet({ innerHeight: 956, innerWidth: 440, kb: 380 }), false, 'iPhone portrait with keyboard (576 px left)');
    equal(compactSheet({ innerHeight: 440, innerWidth: 956 }), true, 'iPhone landscape');
    equal(compactSheet({ innerHeight: 412, innerWidth: 915 }), true, 'Pixel landscape');
    equal(compactSheet({ innerHeight: 478, innerWidth: 220 }), true, '200 % zoom');
    equal(compactSheet({ innerHeight: 900, innerWidth: 1280, kb: 360 }), false, 'desktop with a 360 px keyboard');
    equal(compactSheet({ innerHeight: 700, innerWidth: 340 }), true, 'narrow page');
  },

  'focusSignature: focus key, id, else tag + class + data attributes'() {
    if (!isDom) return skip('DOM only');
    equal(focusSignature(h('button', { class: 'todos-open', dataset: { focusKey: 'open:t1' } })), '[data-focus-key="open\\:t1"]');
    equal(focusSignature(h('button', { id: 'todos-add' })), '#todos-add');
    equal(focusSignature(h('button', { class: ['ui-row', 'start-meal'], dataset: { slot: 's2' } })), 'button.ui-row[data-slot="s2"]');
    equal(focusSignature(h('button', { class: 'plain' })), null);
    equal(focusSignature(document.body), null);
  },

  async 'DOM: the opener is redrawn while the sheet is open → focus returns to the redrawn control, not <body>'() {
    if (!isDom) return skip('DOM only');
    const host = h('div', { id: 'r2-host' });
    document.body.append(host);
    const row = () => h('button', { type: 'button', class: 'start-meal', dataset: { slot: 'dinner' }, text: 'Abendessen' });
    host.append(row());
    host.firstChild.focus();
    try {
      const p = openSheet({ title: 'x', content: h('input', { name: 'a', 'aria-label': 'a' }), onSubmit: () => true });
      host.replaceChildren(row()); // the card redraws behind the sheet
      document.querySelector('dialog.ui-sheet[open] [type=submit]').click();
      await p;
      await tick();
      ok(document.activeElement === host.firstChild, `focus on ${document.activeElement?.outerHTML?.slice(0, 80)}`);
    } finally {
      closeAllSheets(document);
      host.remove();
    }
  },

  async 'DOM: a redraw right after the sheet closed (reload) still lands on the redrawn control'() {
    if (!isDom) return skip('DOM only');
    const host = h('div', { id: 'r2-host2' });
    document.body.append(host);
    const row = () => h('button', { type: 'button', class: 'todos-open', dataset: { focusKey: 'open:t9' }, text: 'Milch' });
    host.append(row());
    host.firstChild.focus();
    try {
      const p = openSheet({ title: 'x', content: h('input', { name: 'a', 'aria-label': 'a' }), onSubmit: () => true });
      document.querySelector('dialog.ui-sheet[open] [type=submit]').click();
      await p;
      ok(document.activeElement === host.firstChild, 'back on the opener');
      await tick(20);
      host.replaceChildren(row()); // the reload finished
      await tick(20);
      ok(document.activeElement === host.firstChild, `after the redraw: ${document.activeElement?.outerHTML?.slice(0, 80)}`);
    } finally {
      host.remove();
    }
  },

  async 'DOM: the opener is gone for good (deleted) → the large title, never <body>'() {
    if (!isDom) return skip('DOM only');
    const host = h('div', { id: 'r2-host3' }, h('h1', { class: 'ui-large-title', tabindex: '-1', text: 'Aufgaben' }),
      h('button', { type: 'button', dataset: { focusKey: 'open:gone' }, text: 'weg' }));
    document.body.append(host);
    host.querySelector('button').focus();
    try {
      const opener = document.activeElement;
      opener.remove();
      restoreFocus(opener, document, { followMs: 0 });
      ok(document.activeElement !== document.body, 'not <body>');
      ok(document.activeElement.classList.contains('ui-large-title'), document.activeElement.outerHTML.slice(0, 80));
    } finally {
      host.remove();
    }
  },

  async 'DOM: busy() gives the focus back to the button it disabled (Start "Vorwoche übernehmen")'() {
    if (!isDom) return skip('DOM only');
    const btn = h('button', { type: 'button', dataset: { tile: 'r2-copy' }, text: 'Vorwoche' });
    document.body.append(btn);
    btn.focus();
    try {
      await busy(btn, async () => {
        await tick(10);
      });
      ok(document.activeElement === btn, `focus on ${document.activeElement?.outerHTML?.slice(0, 60)}`);
    } finally {
      btn.remove();
    }
  },
};
