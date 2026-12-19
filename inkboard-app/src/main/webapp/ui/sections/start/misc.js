// Start page: "Nächste Abholung" (waste) and the quick actions (Fotos hochladen, Nachricht schreiben, Layout
// bearbeiten, Vorwoche übernehmen).

import { h, icon, busy } from '../../components/index.js';
import { localeOf } from '../../core/format.js';
import { cardFrame, loadCard } from './card.js';
import { nextPickup, wasteIcon } from './model.js';
import { copyLastWeek } from './meals.js';
import * as api from './api.js';

/** "heute", "morgen", "in 3 Tagen" in the UI language. */
export function relativeDay(days, lang) {
  return new Intl.RelativeTimeFormat(localeOf(lang), { numeric: 'auto' }).format(days, 'day');
}

/** Mounts "Nächste Abholung" into `area`. */
export function mountWaste(ctx, area) {
  const { section, body } = cardFrame({ id: 'start-waste', title: ctx.t('start.waste.title'), icon: 'recycle', class: 'start-waste',
    link: { href: ctx.href('waste'), label: ctx.t('start.waste.all'), ariaLabel: ctx.t('start.waste.allLabel') } });
  area.replaceChildren(section);
  const refresh = (quiet = true) => loadCard(ctx, body, () => api.upcomingWaste(ctx.api, ctx.lang, ctx.signal),
    (data) => drawWaste(ctx, body, data), { rows: 1, quiet, onMissing: () => { area.hidden = true; } });
  area.refresh = refresh;
  return refresh(false);
}

function drawWaste(ctx, body, data) {
  const next = nextPickup(data, data?.today ?? ctx.fmt.today());
  if (!next) {
    body.replaceChildren(h('p', { class: 'start-muted', text: ctx.t('start.waste.none') }));
    return;
  }
  const when = `${ctx.fmt.date(next.date, 'dayLong')} · ${relativeDay(next.days, ctx.lang)}`;
  body.replaceChildren(...[
    h('p', { class: 'start-waste-when', text: when }),
    h('ul', { class: 'start-waste-items' }, next.items.map((item) => h('li', { class: 'start-waste-item' },
      h('span', { class: 'ui-lead is-green', 'aria-hidden': 'true' }, icon(wasteIcon(item.type))),
      h('span', { text: item.label || item.type })))),
    next.putOutTonight ? h('p', { class: 'start-waste-putout' }, icon('moon-stars'), h('span', { text: ctx.t('start.waste.putOut') })) : null,
  ].filter(Boolean));
}

/**
 * The quick actions: links to the photo upload and a new message (the target sections open the picker or the editor
 * from the query), the layout editor, and "Vorwoche übernehmen" (runs here).
 * @param {{onCopied?: Function}} [o]
 */
export function renderQuick(ctx, area, o = {}) {
  const headId = 'start-quick-title';
  const tile = (key, iconName, tone, attrs) => {
    const content = [h('span', { class: ['ui-lead', `is-${tone}`], 'aria-hidden': 'true' }, icon(iconName)), h('span', { class: 'start-tile-label', text: ctx.t(key) })];
    return attrs.href
      ? h('a', { class: 'start-tile', href: attrs.href, dataset: { tile: attrs.id } }, content)
      : h('button', { type: 'button', class: 'start-tile', dataset: { tile: attrs.id }, on: { click: attrs.onClick } }, content);
  };
  area.replaceChildren(h('section', { class: 'start-quick', 'aria-labelledby': headId },
    h('div', { class: 'ui-group-head start-head' }, h('h2', { id: headId, text: ctx.t('start.quick.title') })),
    h('ul', { class: 'start-tiles', role: 'list' },
      h('li', {}, tile('start.quick.photos', 'camera', 'purple', { id: 'photos', href: `${ctx.href('photos')}?upload=1` })),
      h('li', {}, tile('start.quick.message', 'chat-heart', 'red', { id: 'message', href: `${ctx.href('messages')}?new=1` })),
      h('li', {}, tile('start.quick.layout', 'columns-gap', 'orange', { id: 'layout', href: ctx.href('editor') })),
      h('li', {}, tile('start.quick.copyWeek', 'arrow-repeat', 'green', { id: 'copy-week', onClick: (e) => busy(e.currentTarget, () => copyLastWeek(ctx, o.onCopied)) })))));
}
