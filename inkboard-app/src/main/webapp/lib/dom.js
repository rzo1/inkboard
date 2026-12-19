// Small DOM helpers, no framework. Only `debounce` and `uid` are DOM-free.

/**
 * Creates an element.
 *   h('button', { class: 'btn', type: 'button', onclick: fn, dataset: { id: 1 }, 'aria-label': 'x' }, 'Text', child)
 * Props: `class`, `text`, `html` (avoid; only for trusted static markup), `dataset`, `style` (object; `--*` custom
 * properties via setProperty),
 * `on<event>` (listener), boolean `true`/`false` (attribute present/absent), others become attributes.
 * Properties that must be set as DOM properties (value, checked, selected, disabled, hidden) are set as such.
 */
export function h(tag, props = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v === undefined || v === null) continue;
    if (k === 'class') el.className = Array.isArray(v) ? v.filter(Boolean).join(' ') : v;
    else if (k === 'text') el.textContent = v;
    else if (k === 'html') el.innerHTML = v;
    else if (k === 'dataset') Object.assign(el.dataset, v);
    else if (k === 'style' && typeof v === 'object') setStyle(el, v);
    else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
    else if (k === 'value' || k === 'checked' || k === 'selected' || k === 'disabled' || k === 'hidden' || k === 'indeterminate') el[k] = v;
    else if (v === true) el.setAttribute(k, '');
    else if (v === false) continue;
    else el.setAttribute(k, String(v));
  }
  append(el, children);
  return el;
}

/**
 * Sets inline styles from an object. Custom properties (`--name`) need `style.setProperty`: assigning them as
 * properties of the CSSStyleDeclaration (Object.assign) is silently ignored by browsers.
 */
export function setStyle(el, styles) {
  for (const [name, value] of Object.entries(styles || {})) {
    if (value === undefined || value === null) continue;
    if (name.startsWith('--')) el.style.setProperty(name, String(value));
    else el.style[name] = value;
  }
  return el;
}

function append(el, children) {
  for (const c of children.flat(Infinity)) {
    if (c === null || c === undefined || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
}

export const $ = (sel, root = document) => root.querySelector(sel);
export const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

export function clear(el) {
  while (el.firstChild) el.removeChild(el.firstChild);
  return el;
}

/** Replaces the children of `el`. */
export function render(el, ...children) {
  clear(el);
  append(el, children);
  return el;
}

/** Debounce with cancel() and flush(). */
export function debounce(fn, ms) {
  let timer = null;
  let lastArgs = null;
  const d = (...args) => {
    lastArgs = args;
    clearTimeout(timer);
    timer = setTimeout(() => {
      timer = null;
      fn(...lastArgs);
    }, ms);
  };
  d.cancel = () => {
    clearTimeout(timer);
    timer = null;
  };
  d.flush = () => {
    if (timer !== null) {
      clearTimeout(timer);
      timer = null;
      fn(...lastArgs);
    }
  };
  d.pending = () => timer !== null;
  return d;
}

let uidCounter = 0;
export function uid(prefix = 'ib') {
  uidCounter += 1;
  return `${prefix}-${uidCounter}`;
}

/** Polite screen reader announcement through a shared, visually hidden live region. */
export function announce(message, { assertive = false } = {}) {
  const id = assertive ? 'ib-live-assertive' : 'ib-live-polite';
  let region = document.getElementById(id);
  if (!region) {
    region = h('div', { id, class: 'visually-hidden', 'aria-live': assertive ? 'assertive' : 'polite', 'aria-atomic': 'true' });
    document.body.append(region);
  }
  region.textContent = '';
  // next frame, so repeated identical messages are announced again
  setTimeout(() => {
    region.textContent = message;
  }, 30);
}

/** Matches phones / coarse pointers (used for tap-to-add and bigger handles). */
export function isCoarsePointer() {
  return typeof matchMedia === 'function' && matchMedia('(pointer: coarse)').matches;
}

/** Opens a <dialog> as modal; returns a promise resolved with its returnValue on close. */
export function showDialog(dialog) {
  return new Promise((resolve) => {
    const onClose = () => {
      dialog.removeEventListener('close', onClose);
      resolve(dialog.returnValue);
    };
    dialog.addEventListener('close', onClose);
    if (!dialog.open) dialog.showModal();
  });
}

/** Accessible confirm built on <dialog> (works in iOS standalone mode, unlike some native prompts). */
export function confirmDialog({ title, message, confirmLabel, cancelLabel, danger = false }) {
  const dlg = h(
    'dialog',
    { class: 'ib-dialog', 'aria-labelledby': 'ib-confirm-title' },
    h(
      'form',
      { method: 'dialog' },
      h('h2', { id: 'ib-confirm-title', text: title }),
      message ? h('p', { text: message }) : null,
      h(
        'div',
        { class: 'ib-dialog-actions' },
        h('button', { value: 'cancel', class: 'btn', text: cancelLabel }),
        h('button', { value: 'ok', class: danger ? 'btn btn-danger' : 'btn btn-primary', text: confirmLabel }),
      ),
    ),
  );
  document.body.append(dlg);
  return showDialog(dlg).then((v) => {
    dlg.remove();
    return v === 'ok';
  });
}

/**
 * Prompt for a single text value, `null` on cancel. Texts (`title`, `label`, button labels) may be strings or functions
 * returning the string, like `showBanner` in the editor; a function is called here, never shown as source text.
 */
export function promptDialog({ title, label, value = '', confirmLabel, cancelLabel, maxLength = 80 }) {
  const resolveText = (v) => (typeof v === 'function' ? v() : v);
  title = resolveText(title);
  label = resolveText(label);
  confirmLabel = resolveText(confirmLabel);
  cancelLabel = resolveText(cancelLabel);
  const inputId = uid('prompt');
  const input = h('input', { id: inputId, type: 'text', value, maxlength: maxLength, required: true, autocomplete: 'off' });
  const dlg = h(
    'dialog',
    { class: 'ib-dialog', 'aria-labelledby': `${inputId}-title` },
    h(
      'form',
      { method: 'dialog' },
      h('h2', { id: `${inputId}-title`, text: title }),
      h('label', { for: inputId, text: label }),
      input,
      h(
        'div',
        { class: 'ib-dialog-actions' },
        h('button', { value: 'cancel', class: 'btn', formnovalidate: true, text: cancelLabel }),
        h('button', { value: 'ok', class: 'btn btn-primary', text: confirmLabel }),
      ),
    ),
  );
  document.body.append(dlg);
  const p = showDialog(dlg).then((v) => {
    dlg.remove();
    const text = input.value.trim();
    return v === 'ok' && text ? text : null;
  });
  input.select();
  return p;
}
