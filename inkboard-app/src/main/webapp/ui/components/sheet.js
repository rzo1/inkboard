// Bottom sheets (phones) / centered dialogs (>= 768 px) on the native <dialog> element (showModal: the rest of the
// page is inert), with a focus trap, Escape, focus return to the opener, "Abbrechen" next to "Speichern", and
// confirm dialogs that name the consequence. No Bootstrap JS.

import { h, uid, icon } from '../core/dom.js';
import { tr } from './base.js';
import { applyServerErrors, validateForm, wireValidation, errorText, formAlert } from './fields.js';

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), select:not([disabled]), textarea:not([disabled]), summary, [tabindex]:not([tabindex="-1"])';

/** Visible, focusable elements inside `root` in tab order. */
export function focusables(root) {
  return [...root.querySelectorAll(FOCUSABLE)].filter((el) => !el.closest('[hidden], [inert]') && (el.offsetWidth > 0 || el.offsetHeight > 0 || el.getClientRects().length > 0));
}

/**
 * Keeps Tab / Shift+Tab inside `root` (wraps around). Returns a function that removes the trap.
 * showModal() already makes the page inert, but the browser would move focus to its own UI after the last
 * control; the trap cycles instead, as users of sheets expect.
 */
export function trapFocus(root) {
  const onKey = (e) => {
    if (e.key !== 'Tab') return;
    const items = focusables(root);
    if (!items.length) {
      e.preventDefault();
      return;
    }
    const first = items[0];
    const last = items[items.length - 1];
    const active = root.ownerDocument.activeElement;
    if (e.shiftKey && (active === first || !root.contains(active))) {
      e.preventDefault();
      last.focus();
    } else if (!e.shiftKey && (active === last || !root.contains(active))) {
      e.preventDefault();
      first.focus();
    }
  };
  root.addEventListener('keydown', onKey);
  return () => root.removeEventListener('keydown', onKey);
}

const esc = (v) => (globalThis.CSS?.escape ? globalThis.CSS.escape(String(v)) : String(v).replace(/[^\w-]/g, '\\$&'));

/**
 * A selector that finds the "same" control again after its list or card was redrawn while a sheet was open:
 * `data-focus-key` (preferred), else the id, else tag + first class + all data-* attributes (e.g. a meal row's
 * data-slot, a start tile's data-tile). Null when the element carries nothing that identifies it.
 */
export function focusSignature(el) {
  if (!el || el.nodeType !== 1 || el === el.ownerDocument.body) return null;
  if (el.dataset?.focusKey) return `[data-focus-key="${esc(el.dataset.focusKey)}"]`;
  if (el.id) return `#${esc(el.id)}`;
  const data = [...el.attributes].filter((a) => a.name.startsWith('data-'));
  if (!data.length) return null;
  const cls = el.classList[0] ? `.${esc(el.classList[0])}` : '';
  return el.tagName.toLowerCase() + cls + data.map((a) => `[${a.name}="${esc(a.value)}"]`).join('');
}

const lostFocus = (doc) => !doc.activeElement || doc.activeElement === doc.body || doc.activeElement === doc.documentElement;
const usable = (el) => el && el.isConnected && !el.closest('dialog:not([open]), [hidden], [inert]') && typeof el.focus === 'function'
  && !el.disabled && el.getClientRects().length > 0;

/**
 * Puts the focus back after a sheet or confirm dialog closed (WCAG 2.4.3). The opener when it is still in the page;
 * when its list was redrawn meanwhile, the redrawn control with the same signature ({@link focusSignature}); when
 * that is gone too (item deleted), the page's large title. Sections often redraw a moment later (after the reload
 * the save triggered): for a short while the focus follows that redraw when it would otherwise fall to <body>, or
 * when it still sits on the large-title fallback and the control reappears. Any focus move by the user ends it.
 */
export function restoreFocus(opener, doc = document, { followMs = 4000 } = {}) {
  if (!opener || opener === doc.body) return;
  const sig = focusSignature(opener);
  const find = () => {
    if (usable(opener)) return opener;
    if (!sig) return null;
    return [...doc.querySelectorAll(sig)].find(usable) ?? null;
  };
  const fallback = () => [...doc.querySelectorAll('#ui-view .ui-large-title, .ui-large-title')].find((el) => el.isConnected && !el.closest('dialog, [inert]')) ?? null;
  let target = find();
  let fb = null;
  if (!target) {
    fb = fallback();
    target = fb;
  }
  target?.focus({ preventScroll: true });
  if (!followMs || typeof MutationObserver === 'undefined') return;
  let done = false;
  const stop = () => {
    if (done) return;
    done = true;
    obs.disconnect();
    clearTimeout(timer);
    doc.removeEventListener('focusin', onFocusIn, true);
  };
  const onFocusIn = (e) => {
    if (doc.querySelector('dialog[open]')) return stop();
    if (e.target !== fb && e.target !== target) stop();
  };
  const obs = new MutationObserver(() => {
    if (doc.querySelector('dialog[open]')) return stop();
    const onFallback = fb && doc.activeElement === fb;
    if (!lostFocus(doc) && !onFallback) return;
    const again = find();
    if (again) {
      target = again;
      fb = null;
      again.focus({ preventScroll: true });
    } else if (lostFocus(doc)) {
      fb = fallback();
      fb?.focus({ preventScroll: true });
    }
  });
  obs.observe(doc.body, { childList: true, subtree: true });
  doc.addEventListener('focusin', onFocusIn, true);
  const timer = setTimeout(stop, followMs);
}

/**
 * How much of the layout viewport the on-screen keyboard covers (px): iOS Safari does not shrink the layout viewport
 * when the keyboard opens, only the visual viewport, so a sheet anchored at the bottom would hide its footer
 * (Abbrechen/Speichern) behind the keyboard. Pure, unit tested.
 * @param {{innerHeight: number, height: number, offsetTop: number}} v
 */
export function keyboardInset({ innerHeight, height, offsetTop }) {
  const inset = Math.round(innerHeight - height - offsetTop);
  return Number.isFinite(inset) && inset > 0 ? inset : 0;
}

/**
 * True when a sheet has too little height for a pinned footer with extra actions: the space above the keyboard is
 * below 520 px (phone landscape, 200 % page zoom, a keyboard on a short screen) or the page is narrower than 360 CSS
 * px (page zoom). Then the extra actions ("Aufgabe löschen", …) move to the end of the scrolling form and only
 * Abbrechen/Speichern stay pinned, in one row, so the field being typed into and Speichern both stay visible. Pure.
 * @param {{innerHeight: number, innerWidth: number, kb?: number}} v
 */
export function compactSheet({ innerHeight, innerWidth, kb = 0 }) {
  return innerHeight - kb < 520 || innerWidth < 360;
}

/**
 * Keeps the CSS variable --ui-kb of `dialog` at the keyboard inset while the visual viewport changes, and calls
 * `onChange(kb)` after every update (also on a window resize, e.g. rotation). Returns the function that stops it.
 * Without visualViewport (old browsers) --ui-kb stays unset and onChange sees 0.
 */
export function followKeyboard(dialog, win = window, onChange = null) {
  const vv = win.visualViewport;
  const update = () => {
    const kb = vv ? keyboardInset({ innerHeight: win.innerHeight, height: vv.height, offsetTop: vv.offsetTop }) : 0;
    if (vv) dialog.style.setProperty('--ui-kb', `${kb}px`);
    onChange?.(kb);
  };
  if (!vv && !onChange) return () => {};
  vv?.addEventListener('resize', update);
  vv?.addEventListener('scroll', update);
  if (onChange) win.addEventListener?.('resize', update);
  update();
  return () => {
    vv?.removeEventListener('resize', update);
    vv?.removeEventListener('scroll', update);
    if (onChange) win.removeEventListener?.('resize', update);
  };
}

/**
 * Opens a sheet with a form.
 *
 * @param {object} o
 * @param {string} o.title
 * @param {Node|Node[]|((form: HTMLFormElement) => Node|Node[])} o.content fields etc.
 * @param {(form: HTMLFormElement, ctl: {close: Function, dialog: HTMLDialogElement}) => any} [o.onSubmit]
 *        runs after the inline validation passed; return false to keep the sheet open; a thrown ApiError is shown
 *        inline (field errors) and keeps it open. Its return value resolves the promise.
 * @param {string} [o.submitLabel] default "Speichern"
 * @param {string} [o.cancelLabel] default "Abbrechen"
 * @param {Array<{label: string, kind?: string, icon?: string, closes?: boolean, run: Function}>} [o.extraActions] e.g.
 *        "Eintrag löschen"; while one runs the sheet is busy (no second tap, no cancel), like during onSubmit
 * @param {boolean} [o.dismissible] Escape/backdrop/Abbrechen close it (default true)
 * @param {boolean} [o.persistent] survives navigation (closeAllSheets with {navigation: true} skips it): the session
 *        re-login. Default false: a sheet belongs to the page that opened it.
 * @param {string} [o.size] 'wide' for a larger dialog on desktop
 * @param {(dialog: HTMLDialogElement, form: HTMLFormElement) => void} [o.onOpen]
 * @returns {Promise<any>} the submit result, or null when cancelled
 */
export function openSheet(o) {
  const doc = document;
  const opener = doc.activeElement;
  const titleId = uid('sheet-title');
  const form = h('form', { class: 'ui-sheet-form', method: 'dialog', novalidate: true });
  wireValidation(form);
  const content = typeof o.content === 'function' ? o.content(form) : o.content;
  const dismissible = o.dismissible !== false;
  const submitBtn = o.onSubmit ? h('button', { type: 'submit', class: 'ui-btn is-primary', text: o.submitLabel ?? tr('common.save') }) : null;
  const cancelBtn = dismissible ? h('button', { type: 'button', class: 'ui-btn is-secondary', 'data-cancel': '', text: o.onSubmit ? (o.cancelLabel ?? tr('common.cancel')) : tr('common.close') }) : null;
  const extras = (o.extraActions ?? []).map((a) => h('button', {
    type: 'button', class: ['ui-btn', `is-${a.kind ?? 'plain'}`, 'is-extra'],
    on: { click: async (e) => {
      // like Speichern: while an extra action runs (e.g. "Eintrag löschen" waiting for the server) a second tap, the
      // other buttons, Escape and the backdrop do nothing, so a cancelled sheet never gets a late result and a double
      // tap never sends the request twice
      if (busy) return;
      const btn = e.currentTarget;
      busy = true;
      btn.setAttribute('aria-busy', 'true');
      for (const b of form.querySelectorAll('.ui-sheet-foot .ui-btn, .ui-sheet-extras .ui-btn')) b.disabled = true;
      let r;
      try {
        r = await a.run({ close, form, dialog });
      } finally {
        busy = false;
        btn.removeAttribute('aria-busy');
        for (const b of form.querySelectorAll('.ui-sheet-foot .ui-btn, .ui-sheet-extras .ui-btn')) b.disabled = false;
      }
      if (r !== false && a.closes !== false) close(r ?? null);
    } },
  }, a.icon ? icon(a.icon) : null, h('span', { text: a.label })));
  const body = h('div', { class: 'ui-sheet-body' }, content);
  const spacer = h('span', { class: 'ui-sheet-spacer' });
  const foot = h('div', { class: 'ui-sheet-foot' }, extras, spacer, cancelBtn, submitBtn);
  const extrasBox = h('div', { class: 'ui-sheet-extras' });
  form.append(body, foot);
  const dialog = h('dialog', { class: ['ui-sheet', o.size === 'wide' && 'is-wide', o.class], 'aria-labelledby': titleId },
    h('div', { class: 'ui-sheet-grip', 'aria-hidden': 'true' }),
    h('div', { class: 'ui-sheet-head' },
      h('h2', { id: titleId, text: o.title }),
      dismissible ? h('button', { type: 'button', class: 'ui-btn is-plain is-icon ui-sheet-close', 'data-cancel': '', 'aria-label': tr('common.close'), title: tr('common.close') }, icon('x-lg')) : null),
    form,
    // the dialog's own live region for toasts while it is open (toast.js): created up front, a region inserted
    // together with its first message is not reliably announced
    h('div', { class: ['ui-toasts', 'is-in-dialog'], role: 'status', 'aria-live': 'polite' }));
  if (o.persistent) dialog.dataset.persistent = '';
  // typed input marks the sheet dirty: the router then asks before a navigation (Back, edge swipe) closes it
  form.addEventListener('input', () => {
    dialog.dataset.dirty = '';
  });
  form.addEventListener('change', () => {
    dialog.dataset.dirty = '';
  });
  doc.body.append(dialog);
  const untrap = trapFocus(dialog);
  // little height (landscape, page zoom, keyboard): extra actions scroll with the form, Abbrechen/Speichern stay
  // pinned in one row (compactSheet). The nodes move, so their listeners and the busy logic stay as they are.
  const placeExtras = (kb) => {
    const compact = compactSheet({ innerHeight: window.innerHeight, innerWidth: window.innerWidth, kb });
    dialog.classList.toggle('is-compact', compact);
    if (!extras.length) return;
    if (compact && extrasBox.parentNode !== body) {
      extrasBox.append(...extras);
      body.append(extrasBox);
    } else if (!compact && extrasBox.parentNode) {
      foot.insertBefore(spacer, foot.firstChild);
      for (const b of extras) foot.insertBefore(b, spacer);
      extrasBox.remove();
    }
  };
  const unfollow = followKeyboard(dialog, window, placeExtras);
  let result = null;
  let busy = false;

  function close(value = null) {
    result = value;
    if (dialog.open) dialog.close();
  }

  return new Promise((resolve) => {
    dialog.addEventListener('close', () => {
      untrap();
      unfollow();
      dialog.remove();
      if (!('navClose' in dialog.dataset)) restoreFocus(opener, doc);
      resolve(result);
    });
    // Escape: the native "cancel" event. Closed here (not by the browser's default), so the result is always null
    // and a cancel while saving or of a non-dismissible sheet is ignored.
    dialog.addEventListener('cancel', (e) => {
      e.preventDefault();
      if (!busy && dismissible) close(null);
    });
    dialog.addEventListener('click', (e) => {
      if (e.target === dialog && dismissible && !busy) close(null);
      if (e.target.closest?.('[data-cancel]') && !busy) close(null);
    });
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      if (!o.onSubmit || busy) return;
      if (!validateForm(form)) return;
      busy = true;
      submitBtn?.setAttribute('aria-busy', 'true');
      if (submitBtn) submitBtn.disabled = true;
      // while saving, the input is on its way to the server: an onSubmit that navigates (ctx.go to the new item)
      // must not be asked "Änderungen verwerfen?"; a failed save is dirty again
      const wasDirty = 'dirty' in dialog.dataset;
      delete dialog.dataset.dirty;
      try {
        const r = await o.onSubmit(form, { close, dialog });
        if (r !== false) close(r === undefined ? true : r);
      } catch (err) {
        if (wasDirty) dialog.dataset.dirty = '';
        if (err && err.kind) applyServerErrors(form, err);
        else {
          console.error(err);
          formAlert(form, errorText(err));
        }
      } finally {
        busy = false;
        submitBtn?.removeAttribute('aria-busy');
        if (submitBtn) submitBtn.disabled = false;
      }
    });
    dialog.showModal();
    o.onOpen?.(dialog, form);
    const first = dialog.querySelector('[autofocus]') ?? focusables(body)[0] ?? submitBtn ?? cancelBtn;
    first?.focus();
  });
}

/**
 * A confirm dialog (role=alertdialog) that names the object and the consequence.
 *
 * With `backLabel` it has a third, harmless way out (e.g. "Weiter bearbeiten" when both other choices drop
 * something): that button gets the focus, and it, Escape and closing from outside resolve `null`. Only an explicit
 * tap on the cancel button resolves `false` then.
 * @param {{title: string, message: string, confirmLabel: string, cancelLabel?: string, backLabel?: string, danger?: boolean}} o
 * @returns {Promise<boolean|null>}
 */
export function confirmDialog(o) {
  const opener = document.activeElement;
  const titleId = uid('confirm-title');
  const msgId = uid('confirm-msg');
  const cancel = h('button', { type: 'button', class: 'ui-btn is-secondary', 'data-choice': 'cancel', text: o.cancelLabel ?? tr('common.cancel') });
  const ok = h('button', { type: 'button', class: ['ui-btn', o.danger === false ? 'is-primary' : 'is-danger'], 'data-choice': 'confirm', text: o.confirmLabel });
  const back = o.backLabel ? h('button', { type: 'button', class: 'ui-btn is-plain is-extra', 'data-choice': 'back', text: o.backLabel }) : null;
  const dialog = h('dialog', { class: 'ui-sheet is-alert', role: 'alertdialog', 'aria-labelledby': titleId, 'aria-describedby': msgId },
    h('div', { class: 'ui-alert-body' },
      h('h2', { id: titleId, text: o.title }),
      h('p', { id: msgId, text: o.message })),
    h('div', { class: 'ui-sheet-foot is-alert' }, cancel, ok, back),
    h('div', { class: ['ui-toasts', 'is-in-dialog'], role: 'status', 'aria-live': 'polite' }));
  document.body.append(dialog);
  const untrap = trapFocus(dialog);
  // a dismissal (Escape, closeAllSheets) is the harmless way out
  let value = back ? null : false;
  return new Promise((resolve) => {
    dialog.addEventListener('close', () => {
      untrap();
      dialog.remove();
      if (!('navClose' in dialog.dataset)) restoreFocus(opener, document);
      resolve(value);
    });
    cancel.addEventListener('click', () => {
      value = false;
      dialog.close();
    });
    back?.addEventListener('click', () => {
      value = null;
      dialog.close();
    });
    dialog.addEventListener('cancel', (e) => {
      e.preventDefault();
      dialog.close();
    });
    ok.addEventListener('click', () => {
      value = true;
      dialog.close();
    });
    dialog.showModal();
    // the harmless choice has the focus: Enter does not destroy anything by accident
    (back ?? cancel).focus();
  });
}

/**
 * An action sheet: a list of actions (e.g. the "⋯" menu of a page). Resolves with the chosen action's run() result
 * or null.
 * @param {{title: string, actions: Array<{label: string, icon?: string, danger?: boolean, run: Function}>}} o
 */
export async function actionSheet(o) {
  let chosen = null;
  await openSheet({
    title: o.title,
    content: (form) => h('ul', { class: 'ui-list ui-actions' }, o.actions.map((a) => h('li', {},
      h('button', { type: 'button', class: ['ui-row', a.danger && 'is-danger-text'], on: { click: () => {
        chosen = a;
        form.closest('dialog').close();
      } } }, a.icon ? h('span', { class: 'ui-lead is-plain', 'aria-hidden': 'true' }, icon(a.icon)) : null, h('span', { class: 'ui-row-main ui-row-title', text: a.label }))))),
  });
  return chosen ? chosen.run() : null;
}

/**
 * Closes every open sheet and confirm dialog (their promises resolve as cancelled). Used when the app leaves the
 * shell (logout, session lost, forced password change), so no sheet of the left page stays over the login screen,
 * and (with `navigation: true`) when the user goes to another page: then persistent sheets (the re-login) stay.
 * @param {Document|HTMLElement} [root]
 * @param {{navigation?: boolean}} [o]
 */
export function closeAllSheets(root = document, { navigation = false } = {}) {
  for (const d of root.querySelectorAll('dialog.ui-sheet')) {
    if (navigation && d.dataset && 'persistent' in d.dataset) continue;
    // a navigation moves the focus to the new page's title itself: no focus return to the old page's opener
    if (navigation && d.dataset) d.dataset.navClose = '';
    if (d.open) d.close();
  }
}

/** True if an open, non-persistent sheet holds typed input that a navigation would drop (a leave guard). */
export function hasDirtySheet(root = document) {
  return !!root.querySelector('dialog.ui-sheet[open][data-dirty]:not([data-persistent])');
}
