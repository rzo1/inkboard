// Page list: select, add, rename, reorder (up/down buttons, keyboard friendly), delete. All actions are
// visible buttons (no hover-only UI).

import { h, render } from '../lib/dom.js';

/**
 * @param {HTMLElement} container
 * @param {object} o
 * @param {object[]} o.pages
 * @param {string|null} o.currentId
 * @param {object} o.i18n
 * @param {(id) => void} o.onSelect
 * @param {() => void} o.onAdd
 * @param {(id) => void} o.onRename
 * @param {(id, delta) => void} o.onMove
 * @param {(id) => void} o.onDelete
 */
export function renderPageList(container, o) {
  const t = o.i18n.t;
  const n = o.pages.length;
  const items = o.pages.map((p, i) =>
    h(
      'li',
      { class: p.id === o.currentId ? 'page-item is-current' : 'page-item' },
      h(
        'button',
        {
          type: 'button',
          class: 'page-select',
          'aria-current': p.id === o.currentId ? 'page' : null,
          onclick: () => o.onSelect(p.id),
        },
        h('span', { class: 'page-pos', 'aria-hidden': 'true', text: `${i + 1}.` }),
        ' ',
        h('span', { class: 'page-name', text: p.name }),
        p.enabled === false ? h('span', { class: 'page-disabled badge', text: t('pages.disabled') }) : null,
      ),
      h(
        'span',
        { class: 'page-actions' },
        iconBtn('✎', t('pages.renameNamed', { name: p.name }), () => o.onRename(p.id)),
        iconBtn('↑', t('pages.moveUpNamed', { name: p.name }), () => o.onMove(p.id, -1), i === 0),
        iconBtn('↓', t('pages.moveDownNamed', { name: p.name }), () => o.onMove(p.id, 1), i === n - 1),
        iconBtn('✕', t('pages.deleteNamed', { name: p.name }), () => o.onDelete(p.id), false, 'danger'),
      ),
    ),
  );
  render(
    container,
    n ? h('ol', { class: 'page-list' }, items) : h('p', { class: 'muted', text: t('pages.empty') }),
    h('button', { type: 'button', class: 'btn btn-block', text: t('pages.add'), onclick: o.onAdd }),
  );
}

function iconBtn(symbol, label, onclick, disabled = false, variant = '') {
  return h(
    'button',
    { type: 'button', class: `icon-btn ${variant}`, 'aria-label': label, title: label, disabled, onclick },
    h('span', { 'aria-hidden': 'true', text: symbol }),
  );
}
