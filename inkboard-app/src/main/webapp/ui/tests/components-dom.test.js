// Component tests that need a real DOM (run in ui/tests/index.html and by scripts/browser-check-ui.mjs).
import { ok, equal, skip } from './assert.js';
import { h, icon } from '../core/dom.js';
import { configure } from '../components/base.js';
import { openSheet, confirmDialog } from '../components/sheet.js';
import { field } from '../components/fields.js';
import { personMarker, statusChip, battery, emptyState } from '../components/display.js';
import { segmented, weekdayPicker, filterChips } from '../components/choice.js';
import { toast } from '../components/toast.js';
import { row } from '../components/list.js';

const needDom = () => {
  if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
};
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const key = (el, k, opts = {}) => el.dispatchEvent(new KeyboardEvent('keydown', { key: k, bubbles: true, cancelable: true, ...opts }));

/** A tiny i18n stand-in so the components have their strings. */
function useStrings() {
  const strings = { 'common.save': 'Speichern', 'common.cancel': 'Abbrechen', 'common.close': 'Schließen', 'common.person.shared': 'Haushalt',
    'common.status.online': 'Online', 'common.battery.level': 'Akku {level}', 'common.weekdays.workdays': 'Mo–Fr',
    'common.weekdays.weekend': 'Sa–So', 'common.weekdays.all': 'Alle', 'common.validation.required': 'Bitte ausfüllen.' };
  configure({ i18n: { t: (k, p = {}) => (strings[k] ?? k).replace(/\{(\w+)\}/g, (_, n) => p[n] ?? ''), has: (k) => k in strings, tn: (k, n) => `${n}`, lang: 'de', locale: 'de-DE' } });
}

export const tests = {
  'h() builds safe DOM; text is never parsed as HTML'() {
    needDom();
    const el = h('p', { class: ['a', null, 'b'], text: '<b>x</b>', dataset: { id: '7' }, aria: { label: 'L' } });
    equal(el.className, 'a b');
    equal(el.textContent, '<b>x</b>');
    equal(el.children.length, 0);
    equal(el.dataset.id, '7');
    equal(el.getAttribute('aria-label'), 'L');
    let threw = false;
    try {
      h('div', { html: '<i>x</i>' });
    } catch {
      threw = true;
    }
    ok(threw, 'h() refuses an html prop');
    const i = icon('house');
    equal(i.getAttribute('aria-hidden'), 'true');
  },
  async 'sheet: focus goes in, Tab is trapped, Escape cancels, focus returns to the opener'() {
    needDom();
    useStrings();
    const opener = h('button', { type: 'button', text: 'open' });
    document.body.append(opener);
    opener.focus();
    const name = field({ name: 'name', label: 'Name', required: true });
    const p = openSheet({ title: 'Person', content: [name], onSubmit: async () => ({ ok: true }) });
    await tick(30);
    const dialog = document.querySelector('dialog.ui-sheet[open]');
    ok(dialog, 'sheet open');
    ok(dialog.contains(document.activeElement), 'focus inside the sheet');
    equal(document.activeElement, name.control, 'first field focused');
    const buttons = [...dialog.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent);
    ok(buttons.includes('Abbrechen') && buttons.includes('Speichern'), `Abbrechen next to Speichern: ${buttons}`);
    // Tab from the last focusable wraps to the first
    const focusables = [...dialog.querySelectorAll('button, input')].filter((e) => !e.disabled && e.offsetParent !== null);
    focusables.at(-1).focus();
    key(focusables.at(-1), 'Tab');
    ok(dialog.contains(document.activeElement), 'Tab stays in the sheet');
    focusables[0].focus();
    key(focusables[0], 'Tab', { shiftKey: true });
    ok(dialog.contains(document.activeElement), 'Shift+Tab stays in the sheet');
    dialog.dispatchEvent(new Event('cancel', { cancelable: true }));
    equal(await p, null);
    await tick(30);
    ok(!document.querySelector('dialog.ui-sheet[open]'), 'closed');
    equal(document.activeElement, opener, 'focus back on the opener');
    opener.remove();
  },
  async 'sheet: Speichern validates inline first and resolves with the onSubmit result'() {
    needDom();
    useStrings();
    const name = field({ name: 'name', label: 'Name', required: true });
    let calls = 0;
    const p = openSheet({ title: 'Person', content: [name], onSubmit: async (form) => {
      calls += 1;
      return { name: new FormData(form).get('name') };
    } });
    await tick(30);
    const dialog = document.querySelector('dialog.ui-sheet[open]');
    dialog.querySelector('form').requestSubmit();
    await tick(10);
    equal(calls, 0, 'invalid form not submitted');
    equal(name.control.getAttribute('aria-invalid'), 'true');
    name.control.value = 'Anna';
    dialog.querySelector('form').requestSubmit();
    const result = await p;
    equal(result.name, 'Anna');
  },
  async 'confirm dialog: names the consequence, focuses Abbrechen, resolves true/false'() {
    needDom();
    useStrings();
    const p = confirmDialog({ title: 'Person löschen?', message: 'Ihre Aufgaben werden dem Haushalt zugeordnet.', confirmLabel: 'Löschen', danger: true });
    await tick(30);
    const dialog = document.querySelector('dialog.ui-sheet.is-alert[open]');
    ok(dialog);
    equal(dialog.getAttribute('role'), 'alertdialog');
    ok(dialog.textContent.includes('Haushalt zugeordnet'));
    equal(document.activeElement.textContent, 'Abbrechen');
    [...dialog.querySelectorAll('button')].find((b) => b.textContent === 'Löschen').click();
    equal(await p, true);
  },
  async 'confirm dialog with backLabel: the back button has the focus; Escape and back resolve null, only the cancel button false'() {
    needDom();
    useStrings();
    const open = () => confirmDialog({ title: 'Inzwischen geändert', message: 'm', confirmLabel: 'Meine speichern', cancelLabel: 'Aktuellen übernehmen', backLabel: 'Weiter bearbeiten', danger: false });
    const current = () => document.querySelector('dialog.ui-sheet.is-alert[open]');
    let p = open();
    await tick(30);
    equal(document.activeElement.textContent, 'Weiter bearbeiten');
    // Escape fires the dialog's cancel event
    current().dispatchEvent(new Event('cancel', { cancelable: true }));
    equal(await p, null, 'Escape keeps the edits');
    p = open();
    await tick(30);
    current().querySelector('[data-choice=back]').click();
    equal(await p, null);
    p = open();
    await tick(30);
    current().querySelector('[data-choice=cancel]').click();
    equal(await p, false);
    p = open();
    await tick(30);
    current().querySelector('[data-choice=confirm]').click();
    equal(await p, true);
  },
  'person marker: tone and style like on the Kindle; null is the household'() {
    needDom();
    useStrings();
    // decorative by default (the name stands next to it); with label: true it is an image named after the person
    equal(personMarker({ name: 'Anna', shortLabel: 'AN', marker: { tone: 3 } }).getAttribute('aria-hidden'), 'true');
    const m = personMarker({ name: 'Anna', shortLabel: 'AN', marker: { tone: 3, style: 'striped' } }, { label: true });
    ok(m.classList.contains('is-striped'));
    equal(m.style.getPropertyValue('--tone'), '#333333'); // tone 3 of 15 = gray 51
    equal(m.getAttribute('role'), 'img');
    equal(m.getAttribute('aria-label'), 'Anna');
    const shared = personMarker(null);
    ok(shared.classList.contains('is-shared'));
  },
  'person marker: the short label is cut at 3 code points, so an emoji counts as one character (like the server)'() {
    needDom();
    useStrings();
    const label = (s) => personMarker({ name: 'X', shortLabel: s, marker: { tone: 3 } }).querySelector('.ui-person-label').textContent;
    equal(label('😀AB'), '😀AB');
    equal(label('A😀BC'), 'A😀B');
    equal(label('ABCD'), 'ABC');
    equal(label(undefined), '');
  },
  'status chip, battery, empty state'() {
    needDom();
    useStrings();
    const s = statusChip('ONLINE');
    ok(s.classList.contains('is-ok'));
    ok(s.textContent.includes('Online'));
    const b = battery({ level: 73 });
    ok(b.textContent.includes('73'));
    const e = emptyState({ icon: 'basket', title: 'Noch nichts geplant', text: 'Lege das erste Essen an.' });
    equal(e.querySelector('h2, h3, .ui-empty-title').textContent, 'Noch nichts geplant');
  },
  'segmented control and weekday picker are native radios/buttons with labels'() {
    needDom();
    useStrings();
    const seg = segmented({ name: 'view', label: 'Ansicht', options: [{ value: 'w', label: 'Woche' }, { value: 'd', label: 'Tag' }], value: 'w' });
    equal(seg.tagName, 'FIELDSET');
    equal(seg.querySelectorAll('input[type=radio]').length, 2);
    ok(seg.querySelector('input[value=w]').checked);
    const wd = weekdayPicker({ name: 'days', label: 'Tage', value: ['MON', 'TUE'] });
    document.body.append(wd);
    const hidden = wd.querySelector('input[type=hidden][name=days]');
    equal(hidden.value, 'MON,TUE');
    [...wd.querySelectorAll('button')].find((b) => b.textContent === 'Mo–Fr').click();
    equal(hidden.value, 'MON,TUE,WED,THU,FRI');
    const pressed = wd.querySelectorAll('.ui-weekdays-days [aria-pressed="true"]').length;
    equal(pressed, 5);
    wd.remove();
    const chips = filterChips({ label: 'Filter', options: [{ value: 'a', label: 'A' }, { value: 'b', label: 'B' }], value: 'a' });
    equal(chips.getValue(), 'a');
  },
  async 'toast with undo calls onUndo once'() {
    needDom();
    useStrings();
    let undone = 0;
    const close = toast('Gelöscht', { undo: true, onUndo: () => {
      undone += 1;
    } });
    equal(typeof close, 'function');
    const btn = [...document.querySelectorAll('.ui-toast')].at(-1).querySelector('button');
    ok(btn);
    btn.click();
    btn.click();
    equal(undone, 1);
    document.querySelectorAll('.ui-toast').forEach((x) => x.remove());
  },
  'rows: links for navigation, buttons for actions, chevron hidden from screen readers'() {
    needDom();
    useStrings();
    const r1 = row({ title: 'Küche', href: '#/devices/t1' });
    equal(r1.tagName, 'A');
    const chev = r1.querySelector('.ui-chev');
    ok(chev && chev.getAttribute('aria-hidden') === 'true');
    const r2 = row({ title: 'Löschen', onClick: () => {} });
    equal(r2.tagName, 'BUTTON');
    equal(r2.type, 'button');
  },
};
