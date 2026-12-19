// DOM helpers shared by the tabs of the section "Müllabfuhr" (waste).
import { h, icon } from '../../components/index.js';
import { typeLook } from './model.js';

/** The icon tile of a waste type (decorative: the type's name is next to it). */
export function typeTile(typeId) {
  const look = typeLook(typeId);
  return h('span', { class: ['ui-lead', `is-${look.tone}`, 'waste-tile'], 'aria-hidden': 'true' }, icon(look.icon));
}

/**
 * A list item with a main action and an optional trailing icon button, side by side (a row cannot contain a second
 * button). Promotion candidate for the component library ("row with trailing action").
 * @param {object} o
 * @param {Node} [o.lead]
 * @param {string} o.title
 * @param {Node|string} [o.badge]
 * @param {string|Node} [o.sub]
 * @param {Function} [o.onClick] main action (the row is a button)
 * @param {string} [o.href] main action as a link
 * @param {{icon: string, label: string, onClick: Function, danger?: boolean}} [o.action]
 * @param {string} [o.srHint] extra text for screen readers (e.g. "Bearbeiten")
 * @param {object} [o.attrs] attributes of the main element
 */
export function actionItem(o) {
  const main = [
    o.lead ?? null,
    h('span', { class: 'ui-row-main' },
      h('span', { class: 'ui-row-title' }, h('span', { text: o.title }), o.badge ? ' ' : null, o.badge ?? null),
      o.sub ? h('span', { class: 'ui-row-sub' }, o.sub) : null,
      o.srHint ? h('span', { class: 'visually-hidden', text: o.srHint }) : null),
  ];
  let el;
  if (o.href) el = h('a', { class: 'ui-row waste-item-main', href: o.href, ...(o.attrs ?? {}) }, main, icon('chevron-right', { class: 'ui-chev' }));
  else if (o.onClick) el = h('button', { type: 'button', class: 'ui-row waste-item-main', on: { click: o.onClick }, ...(o.attrs ?? {}) }, main);
  else el = h('div', { class: 'ui-row is-static waste-item-main', ...(o.attrs ?? {}) }, main);
  const action = o.action
    ? h('button', {
      type: 'button', class: ['ui-btn', o.action.danger ? 'is-danger-plain' : 'is-plain', 'is-icon', 'waste-item-action'],
      'aria-label': o.action.label, title: o.action.label, on: { click: o.action.onClick },
    }, icon(o.action.icon))
    : null;
  return h('div', { class: 'waste-item' }, el, action);
}

/** A list (ul.ui-list) of nodes. */
export function itemList(nodes, o = {}) {
  return h('ul', { class: ['ui-list', 'waste-list', o.lead !== false && 'has-lead', o.class], 'aria-label': o.label }, nodes.map((n) => h('li', {}, n)));
}

/** A muted badge (e.g. "ausgeblendet"). */
export function badge(text, tone) {
  return h('span', { class: ['ui-badge', tone && `is-${tone}`], text });
}
