// Buttons and links styled as buttons (44 px targets). Kinds: 'primary' (one per screen area), 'secondary' (tinted),
// 'plain' (text only), 'danger' (filled red, only inside confirm dialogs), 'danger-plain' (red text).

import { h, icon } from '../core/dom.js';
import { restoreFocus } from './sheet.js';

/**
 * @param {object} o
 * @param {string} o.label visible text (or the accessible name of an icon-only button)
 * @param {'primary'|'secondary'|'plain'|'danger'|'danger-plain'} [o.kind]
 * @param {string} [o.icon] sprite icon before the label
 * @param {boolean} [o.iconOnly] show only the icon (label becomes aria-label)
 * @param {string} [o.href] renders an <a>
 * @param {Function} [o.onClick]
 * @param {'button'|'submit'} [o.type]
 * @param {boolean} [o.block] full width
 * @param {boolean} [o.small] compact (still 44 px high on touch)
 * @param {object} [o.attrs] extra attributes (id, name, data-*, aria-*)
 */
export function button(o) {
  const cls = ['ui-btn', `is-${o.kind ?? 'secondary'}`, o.iconOnly && 'is-icon', o.block && 'is-block', o.small && 'is-small', o.class];
  const content = [o.icon ? icon(o.icon) : null, o.iconOnly ? null : h('span', { text: o.label })];
  const common = { class: cls, ...(o.attrs ?? {}) };
  if (o.iconOnly) {
    common['aria-label'] = o.label;
    common.title = o.label;
  }
  if (o.href) return h('a', { ...common, href: o.href, on: o.onClick ? { click: o.onClick } : undefined }, content);
  return h('button', { ...common, type: o.type ?? 'button', disabled: o.disabled, on: o.onClick ? { click: o.onClick } : undefined }, content);
}

/** Sets a button busy (disabled, aria-busy) while `fn` runs; returns fn's result. */
export async function busy(btn, fn) {
  // disabling the focused button drops the focus to <body> (and a sheet fn opens then has no opener to return to):
  // when the button had the focus, it gets it back afterwards, or its redrawn twin (WCAG 2.4.3)
  const doc = btn.ownerDocument;
  const hadFocus = !!doc && doc.activeElement === btn;
  btn.disabled = true;
  btn.setAttribute('aria-busy', 'true');
  try {
    return await fn();
  } finally {
    btn.disabled = false;
    btn.removeAttribute('aria-busy');
    if (hadFocus && (!doc.activeElement || doc.activeElement === doc.body) && !doc.querySelector('dialog[open]')) restoreFocus(btn, doc);
  }
}
