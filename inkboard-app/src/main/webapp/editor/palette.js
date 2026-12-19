// Widget palette: grouped by module. Every item is a real <button> (tap / Enter adds the widget at the
// first free spot); on desktop the inline palette items can also be dragged into the grid (gridstack drag-in).

import { h, render } from '../lib/dom.js';

/**
 * @param {HTMLElement} container
 * @param {object} o
 * @param {object[]} o.types widget types (client model)
 * @param {object} o.i18n
 * @param {(typeId: string) => void} o.onAdd
 * @param {boolean} [o.draggable] mark items for gridstack drag-in
 */
export function renderPalette(container, { types, i18n, onAdd, draggable = false }) {
  const t = i18n.t;
  const groups = new Map();
  for (const type of types) {
    if (!groups.has(type.module)) groups.set(type.module, []);
    groups.get(type.module).push(type);
  }
  const sections = [];
  for (const [module, list] of groups) {
    const items = list
      .slice()
      .sort((a, b) => i18n.pick(a.name).localeCompare(i18n.pick(b.name), i18n.lang))
      .map((type) =>
        h(
          'li',
          {},
          h(
            'button',
            {
              type: 'button',
              class: draggable ? 'palette-item palette-draggable' : 'palette-item',
              dataset: { type: type.id },
              'gs-w': draggable ? type.defaultSize.w : null,
              'gs-h': draggable ? type.defaultSize.h : null,
              'aria-label': t('palette.addType', { name: i18n.pick(type.name) }),
              onclick: () => onAdd(type.id),
            },
            h('span', { class: 'palette-name', text: i18n.pick(type.name) }),
            h('span', { class: 'palette-size', 'aria-hidden': 'true', text: `${type.defaultSize.w}×${type.defaultSize.h}` }),
            type.description ? h('span', { class: 'palette-desc', text: i18n.pick(type.description) }) : null,
          ),
        ),
      );
    const headingText = t(`module.${module}`) === `module.${module}` ? module : t(`module.${module}`);
    sections.push(h('div', { class: 'palette-group' }, h('h3', { text: headingText }), h('ul', { class: 'palette-list' }, items)));
  }
  if (!sections.length) sections.push(h('p', { class: 'muted', text: t('palette.empty') }));
  render(container, sections);
}
