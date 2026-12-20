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
 * Keyboard reach of an undo (WCAG 2.2.1): the toast sits at the end of <body>, after the whole page, and closes after
 * 8 s, so a keyboard or screen reader user could never reach its "Rückgängig" in time. While an action toast of the
 * page is open, the FIRST Tab moves to its action (the timer stops while it has focus); from there Shift+Tab goes back
 * to where the focus was and Tab continues with the control after it, as if the toast sat right behind it.
 */
const reach = { toast: null, anchor: null };
const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), select:not([disabled]), textarea:not([disabled]), summary, [tabindex]:not([tabindex="-1"])';
function nextAfter(anchor) {
  const all = [...document.querySelectorAll(FOCUSABLE)].filter((e) => !e.closest('.ui-toasts, [inert], [hidden]')
    && e.getClientRects().length > 0);
  return all.find((e) => anchor.compareDocumentPosition(e) & Node.DOCUMENT_POSITION_FOLLOWING && !anchor.contains(e)) ?? null;
}
function onTab(ev) {
  if (ev.key !== 'Tab' || ev.altKey || ev.ctrlKey || ev.metaKey) return;
  const t = reach.toast;
  if (!t?.isConnected || topModal()) return;
  const btn = t.querySelector('.ui-toast-action');
  if (!btn) return;
  const active = document.activeElement;
  if (active === btn) {
    const anchor = reach.anchor?.isConnected ? reach.anchor : null;
    const target = ev.shiftKey ? anchor : anchor && nextAfter(anchor);
    if (target) {
      ev.preventDefault();
      target.focus();
    }
    return;
  }
  if (ev.shiftKey || reach.anchor !== null) return; // offered once per toast
  reach.anchor = active && active !== document.body ? active : document.body;
  ev.preventDefault();
  btn.focus();
}
let listening = false;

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
    const btn = el.querySelector('.ui-toast-action');
    btn.addEventListener('click', async () => {
      if (done) return; // a double tap must not undo twice
      done = true;
      const back = document.activeElement === btn && reach.toast === el ? reach.anchor : null;
      close();
      if (back?.isConnected && back !== document.body) back.focus();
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
  if (action && !dialog) {
    reach.toast = el;
    reach.anchor = null;
    if (!listening) {
      listening = true;
      document.addEventListener('keydown', onTab, true);
    }
  }
  if (action && dialog) {
    // moved to the page's region when the sheet closes: then it becomes the toast the first Tab reaches
    dialog.addEventListener('close', () => {
      reach.toast = el;
      reach.anchor = null;
      if (!listening) {
        listening = true;
        document.addEventListener('keydown', onTab, true);
      }
    }, { once: true });
  }
  arm();
  return close;
}
