// Toasts: short confirmations ("Gespeichert") in a polite live region above the tab bar / save bar, with an optional
// action such as "Rückgängig". Errors of a form stay inline; use kind 'error' only for errors without a form.

import { h, icon } from '../core/dom.js';
import { tr } from './base.js';

function region() {
  let el = document.querySelector('.ui-toasts');
  if (!el) {
    el = h('div', { class: 'ui-toasts', role: 'status', 'aria-live': 'polite' });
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
  arm();
  return close;
}
