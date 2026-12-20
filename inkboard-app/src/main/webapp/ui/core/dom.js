// Safe DOM building for the admin UI. There is deliberately no way to set innerHTML: every string becomes a text node
// or an attribute value, so user data can never be interpreted as markup. No DOM access at import time.

const SVG_NS = 'http://www.w3.org/2000/svg';

/** URL path of the vendored icon sprite (Bootstrap Icons subset, see vendor/bootstrap-icons/). */
export const SPRITE = new URL('../../vendor/bootstrap-icons/sprite.svg', import.meta.url).pathname;
/** The app logo (iB monogram). */
export const LOGO = new URL('../../icons/icon.svg', import.meta.url).pathname;

const PROPS = new Set(['value', 'checked', 'selected', 'disabled', 'hidden', 'indeterminate', 'open', 'multiple', 'required', 'readOnly']);

/**
 * Creates an element.
 *
 *   h('button', { class: ['ui-btn', primary && 'is-primary'], type: 'button', on: { click: fn } }, 'Speichern')
 *
 * Props: `class` (string or array, falsy entries dropped), `text` (textContent), `dataset` (object), `style` (object;
 * `--custom` properties allowed; CSSOM, so the CSP needs no 'unsafe-inline'), `on` (object event -> listener) or
 * `onclick`-style function props, `aria` (object, `aria-<key>`), DOM properties (value, checked, disabled, hidden,
 * …) set as properties; `true` -> empty attribute, `false`/`null`/`undefined` -> omitted; everything else becomes an
 * attribute. Children: nodes, strings/numbers (text nodes), arrays (flattened), null/false/undefined (skipped).
 */
export function h(tag, props = {}, ...children) {
  const el = document.createElement(tag);
  applyProps(el, props);
  append(el, children);
  return el;
}

function applyProps(el, props) {
  for (const [k, v] of Object.entries(props || {})) {
    if (v === undefined || v === null) continue;
    if (k === 'class') {
      const cls = Array.isArray(v) ? v.flat(Infinity).filter(Boolean).join(' ') : v;
      if (cls) el.setAttribute('class', cls);
    } else if (k === 'text') el.textContent = String(v);
    else if (k === 'dataset') {
      for (const [dk, dv] of Object.entries(v)) if (dv !== undefined && dv !== null) el.dataset[dk] = String(dv);
    } else if (k === 'style' && typeof v === 'object') setStyle(el, v);
    else if (k === 'on' && typeof v === 'object') {
      for (const [ev, fn] of Object.entries(v)) if (typeof fn === 'function') el.addEventListener(ev, fn);
    } else if (k === 'aria' && typeof v === 'object') {
      for (const [ak, av] of Object.entries(v)) if (av !== undefined && av !== null && av !== false) el.setAttribute(`aria-${ak}`, String(av));
    } else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === 'html' || k === 'innerHTML') throw new Error('h(): innerHTML is not supported (use text or child nodes)');
    else if (PROPS.has(k)) el[k] = v;
    else if (v === true) el.setAttribute(k, '');
    else if (v === false) continue;
    else el.setAttribute(k, String(v));
  }
}

/** Sets inline styles through the CSSOM (allowed by the CSP, unlike style attributes in markup). */
export function setStyle(el, styles) {
  for (const [name, value] of Object.entries(styles || {})) {
    if (value === undefined || value === null) continue;
    if (name.startsWith('--')) el.style.setProperty(name, String(value));
    else el.style[name] = value;
  }
  return el;
}

/** Appends children (see {@link h}). */
export function append(el, ...children) {
  for (const c of children.flat(Infinity)) {
    if (c === null || c === undefined || c === false || c === true) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

/** Replaces all children. */
export function replace(el, ...children) {
  el.replaceChildren();
  return append(el, ...children);
}

/** A document fragment of the children. */
export function frag(...children) {
  const f = document.createDocumentFragment();
  return append(f, ...children);
}

/**
 * An icon of the sprite. Decorative (aria-hidden) unless `label` is given, then it is an image with that name.
 * @param {string} name symbol id, e.g. 'house' (see vendor/bootstrap-icons/sprite.svg and scripts/build-icon-sprite.mjs)
 * @param {{class?: string, label?: string}} [o]
 */
export function icon(name, o = {}) {
  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('class', ['ui-icon', o.class].filter(Boolean).join(' '));
  svg.setAttribute('focusable', 'false');
  if (o.label) {
    svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', o.label);
  } else {
    svg.setAttribute('aria-hidden', 'true');
  }
  const use = document.createElementNS(SVG_NS, 'use');
  use.setAttribute('href', `${SPRITE}#${name}`);
  svg.append(use);
  return svg;
}

let uidCounter = 0;
/** A document-unique id with a prefix (for label/aria wiring). */
export function uid(prefix = 'ui') {
  uidCounter += 1;
  return `${prefix}-${uidCounter}`;
}

/** First element matching `sel` (default root: document). */
export const $ = (sel, root = document) => root.querySelector(sel);
/** All elements matching `sel` as an array. */
export const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
