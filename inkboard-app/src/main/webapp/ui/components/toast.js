// Toasts: short confirmations ("Gespeichert") in a polite live region above the tab bar / save bar, with an optional
// action such as "Rückgängig". Errors of a form stay inline; use kind 'error' only for errors without a form.

import { h, icon } from '../core/dom.js';
import { tr } from './base.js';

const liveRegion = () => h('div', { class: 'ui-toasts', role: 'status', 'aria-live': 'polite' });

/** The open modal dialog on top (showModal: everything outside it is inert and painted below it), or null. */
export function topModal(doc = document) {
  const open = [...doc.querySelectorAll('dialog[open]')].filter((d) => {
    try {
      return d.matches(':modal');
    } catch {
      return true; // no :modal support: every open ui dialog is shown with showModal()
    }
  });
  return open.at(-1) ?? null;
}

/**
 * The live region a toast goes to: the page's (body level), or, while a sheet or confirm dialog is open, the one
 * inside that dialog. A toast outside an open modal would be hidden from screen readers (inert) and painted under
 * the backdrop, e.g. the error of a failed "Löschen" in a sheet that stays open (WCAG 4.1.3 / 3.3.1).
 */
function region() {
  const modal = topModal();
  if (modal) {
    let el = modal.querySelector(':scope > .ui-toasts');
    if (!el) {
      el = liveRegion();
      el.classList.add('is-in-dialog');
      modal.append(el);
    }
    return el;
  }
  let el = document.querySelector('body > .ui-toasts');
  if (!el) {
    el = liveRegion();
    document.body.append(el);
  }
  return el;
}

/**
 * @param {string} message
 * @param {object} [o]
 * @param {{label: string, run: Function}} [o.action] e.g. undo
 * @param {boolean} [o.undo] shortcut: action labelled "Rückgängig" running `o.onUndo`
 * @param {Function} [o.onUndo]
 * @param {number} [o.timeout] ms (default 5000, 8000 with an action); hovering or focusing keeps it
 * @param {'info'|'success'|'error'} [o.kind]
 * @returns {() => void} closes the toast
 */
export function toast(message, o = {}) {
  const action = o.action ?? (o.undo || o.onUndo ? { label: tr('common.undo'), run: o.onUndo } : null);
  const kind = o.kind ?? 'info';
  const el = h('div', { class: ['ui-toast', `is-${kind}`] },
    kind === 'error' ? icon('exclamation-triangle-fill') : kind === 'success' ? icon('check-circle-fill') : null,
    h('span', { class: 'ui-toast-text', text: message }),
    action ? h('button', { type: 'button', class: 'ui-toast-action', text: action.label }) : null);
  let timer = null;
  const close = () => {
    clearTimeout(timer);
    el.remove();
  };
  const arm = () => {
    clearTimeout(timer);
    timer = setTimeout(close, o.timeout ?? (action ? 8000 : 5000));
  };
  if (action) {
    let done = false;
    el.querySelector('.ui-toast-action').addEventListener('click', async () => {
      if (done) return; // a double tap must not undo twice
      done = true;
      close();
      await action.run?.();
    });
  }
  el.addEventListener('pointerenter', () => clearTimeout(timer));
  el.addEventListener('pointerleave', arm);
  el.addEventListener('focusin', () => clearTimeout(timer));
  el.addEventListener('focusout', arm);
  const r = region();
  // at most three at a time
  while (r.children.length >= 3) r.firstElementChild.remove();
  r.append(el);
  // a toast shown in a sheet outlives the sheet (e.g. a confirmation right before it closes): on close it moves to
  // the page's region instead of disappearing with the dialog
  const dialog = r.closest('dialog');
  if (dialog) {
    dialog.addEventListener('close', () => {
      if (el.parentNode === r) region().append(el);
    }, { once: true, capture: true });
  }
  arm();
  return close;
}
