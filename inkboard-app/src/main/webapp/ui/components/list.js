// Grouped inset lists (settings-app style): a group = optional header (h2), a rounded list of rows, optional
// footer text. A row is one 52 px+ target: a link (chevron), a button, a switch (the whole row toggles) or static.

import { h, icon, uid } from '../core/dom.js';

/**
 * A group with header and footer.
 * @param {object} o
 * @param {string} [o.title] header text (rendered as h2 unless `level` says otherwise)
 * @param {number} [o.level] heading level (2)
 * @param {{label: string, href?: string, onClick?: Function}} [o.action] small link/button at the right of the header
 * @param {string|Node} [o.footer] muted text under the list
 * @param {Node|Node[]} [o.children] usually one {@link list}
 * @param {string} [o.id]
 * @param {string} [o.class]
 */
export function group(o) {
  const headId = o.title ? uid('grp') : null;
  const head = o.title
    ? h('div', { class: 'ui-group-head' },
      h(`h${o.level ?? 2}`, { id: headId, text: o.title }),
      o.action ? (o.action.href
        ? h('a', { href: o.action.href, text: o.action.label, on: o.action.onClick ? { click: o.action.onClick } : undefined })
        : h('button', { type: 'button', class: 'ui-linkbtn', text: o.action.label, on: { click: o.action.onClick } })) : null)
    : null;
  return h('section', { class: ['ui-group', o.class], id: o.id, 'aria-labelledby': headId ?? undefined },
    head, o.children ?? null,
    o.footer ? h('p', { class: 'ui-group-foot' }, o.footer) : null);
}

/** A section header on its own (h2 with optional action), e.g. above cards. */
export function sectionHeader(title, action) {
  return group({ title, action }).querySelector('.ui-group-head');
}

/**
 * A list of rows.
 * @param {Array<Node|object>} rows nodes or {@link row} options
 * @param {{lead?: boolean, class?: string, label?: string}} [o] lead: rows have a leading icon tile (separator indent)
 */
export function list(rows, o = {}) {
  return h('ul', { class: ['ui-list', o.lead && 'has-lead', o.class], 'aria-label': o.label },
    rows.filter(Boolean).map((r) => h('li', {}, r instanceof Node ? r : row(r))));
}

/**
 * One row.
 * @param {object} o
 * @param {string} o.title
 * @param {string|Node} [o.sub] second line (muted)
 * @param {string|Node} [o.value] right-aligned value (muted)
 * @param {string} [o.href] the row is a link (chevron shown)
 * @param {Function} [o.onClick] the row is a button (chevron shown unless chevron: false)
 * @param {boolean} [o.chevron]
 * @param {{name: string, tone?: 'accent'|'gray'|'orange'|'blue'|'green'|'red'|'purple'|'amber'}} [o.icon] leading icon tile
 * @param {Node} [o.lead] any leading node (e.g. a person marker)
 * @param {Node} [o.trailing] any trailing node (e.g. a status chip)
 * @param {string|{text: string, tone?: string}} [o.badge] small pill after the title
 * @param {{checked: boolean, name?: string, onChange?: Function, disabled?: boolean}} [o.switch] row with a switch
 * @param {boolean} [o.danger] destructive action (red, centered)
 * @param {boolean} [o.current] aria-current="page"
 * @param {object} [o.attrs]
 */
export function row(o) {
  const lead = o.icon
    ? h('span', { class: ['ui-lead', `is-${o.icon.tone ?? 'accent'}`], 'aria-hidden': 'true' }, icon(o.icon.name))
    : o.lead ?? null;
  const badge = o.badge
    ? h('span', { class: ['ui-badge', typeof o.badge === 'object' && o.badge.tone ? `is-${o.badge.tone}` : null], text: typeof o.badge === 'object' ? o.badge.text : o.badge })
    : null;
  const main = h('span', { class: 'ui-row-main' },
    h('span', { class: 'ui-row-title' }, o.title, badge ? ' ' : null, badge),
    o.sub ? h('span', { class: 'ui-row-sub' }, o.sub) : null);
  const value = o.value !== undefined && o.value !== null && o.value !== '' ? h('span', { class: 'ui-row-value' }, o.value) : null;
  const cls = ['ui-row', o.danger && 'is-danger', o.class];

  if (o.switch) {
    const input = h('input', {
      type: 'checkbox', role: 'switch', class: 'ui-switch', name: o.switch.name, checked: !!o.switch.checked, disabled: o.switch.disabled,
      on: o.switch.onChange ? { change: (e) => o.switch.onChange(e.currentTarget.checked, e) } : undefined,
    });
    return h('label', { class: [...cls, 'is-switch'], ...(o.attrs ?? {}) }, lead, main, value, o.trailing ?? null, input);
  }
  const showChevron = o.chevron ?? Boolean(o.href || o.onClick);
  const chev = showChevron && !o.danger ? icon('chevron-right', { class: 'ui-chev' }) : null;
  const content = [lead, main, value, o.trailing ?? null, chev];
  if (o.href) return h('a', { class: cls, href: o.href, 'aria-current': o.current ? 'page' : undefined, ...(o.attrs ?? {}) }, content);
  if (o.onClick) return h('button', { class: cls, type: 'button', on: { click: o.onClick }, ...(o.attrs ?? {}) }, content);
  return h('div', { class: [...cls, 'is-static'], ...(o.attrs ?? {}) }, content);
}

/** A white card (rounded surface) with optional heading. */
export function card(o = {}) {
  const headId = o.title ? uid('card') : null;
  return h('section', { class: ['ui-card', o.warn && 'is-warn', o.class], 'aria-labelledby': headId ?? undefined, id: o.id },
    o.title ? h('div', { class: 'ui-card-head' },
      h(`h${o.level ?? 2}`, { id: headId }, o.icon ? icon(o.icon) : null, o.title),
      o.action ? (o.action.href ? h('a', { href: o.action.href, text: o.action.label }) : h('button', { type: 'button', class: 'ui-linkbtn', text: o.action.label, on: { click: o.action.onClick } })) : null) : null,
    o.children ?? null);
}
