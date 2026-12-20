// Start page: the device strip (status, battery, last seen, warnings; amber card on problems) and the
// "Erste Schritte" card of a new installation.

import { h, icon, statusChip, warningChip, battery, card } from '../../components/index.js';
import { deviceView, sortDevices, firstSteps } from './model.js';

/**
 * The devices of GET /api/admin/status as a strip of cards, each a link to the device detail.
 * @param {object} ctx page context
 * @param {HTMLElement} area
 * @param {Array<object>} targets status.targets
 */
export function renderDevices(ctx, area, targets) {
  const devices = sortDevices((targets ?? []).map(deviceView));
  if (!devices.length) {
    area.hidden = true;
    area.replaceChildren();
    return;
  }
  area.hidden = false;
  const problems = devices.filter((d) => d.problem).length;
  const summary = problems
    ? h('p', { class: 'start-devices-summary is-warn' }, icon('exclamation-triangle-fill'), h('span', { text: ctx.tn('start.devices.attention', problems, { n: problems }) }))
    : h('p', { class: 'start-devices-summary' }, icon('check-circle-fill'), h('span', { text: ctx.t(devices.every((d) => d.setup) ? 'start.devices.notSeen' : 'start.devices.ok') }));
  const headId = 'start-devices-title';
  area.replaceChildren(h('section', { class: 'start-devices', 'aria-labelledby': headId },
    h('div', { class: 'ui-group-head start-head' },
      h('h2', { id: headId, text: ctx.t('start.devices.title') }),
      h('a', { href: ctx.href('devices'), text: ctx.t('start.devices.all') })),
    summary,
    h('ul', { class: 'start-device-strip', role: 'list' }, devices.map((d) => h('li', {}, deviceCard(ctx, d))))));
}

function deviceCard(ctx, d) {
  const seen = d.lastSeen
    ? h('span', { class: 'start-device-seen' }, icon('clock'), h('span', { text: ctx.t('start.devices.seen', { when: ctx.fmt.relative(d.lastSeen) }) }))
    : h('span', { class: 'start-device-seen' }, icon('clock'), h('span', { text: ctx.t('start.devices.never') }));
  return h('a', { class: ['start-device', d.problem && 'is-warn', d.setup && 'is-setup'], href: ctx.href('devices', d.id), dataset: { device: d.id } },
    h('span', { class: 'start-device-name' }, icon('tablet'), h('span', { text: d.name })),
    h('span', { class: 'start-device-state' }, statusChip(d.state)),
    h('span', { class: 'start-device-meta' },
      d.setup ? null : battery({ level: d.battery, charging: d.charging, low: d.warnings.includes('batteryLow') ? 100 : 20 }),
      seen),
    d.warnings.length ? h('span', { class: 'start-device-warnings' }, d.warnings.map((w) => warningChip(w))) : null,
    d.setup ? h('span', { class: 'start-device-hint' }, h('span', { text: ctx.t('start.devices.setup') }), icon('chevron-right')) : null);
}

const STEP_HREF = { persons: ['persons'], device: ['devices'], page: ['editor'], kindle: ['devices'] };

/**
 * "Erste Schritte": persons, first device, first page, Kindle set up. Shown while the installation is not yet
 * showing anything on a Kindle (see firstSteps()).
 * @param {{persons: number, devices: number, pages: number, seen: number}} counts
 * @returns {boolean} whether the card is shown
 */
export function renderSteps(ctx, area, counts) {
  const progress = firstSteps(counts);
  if (!progress.show) {
    area.hidden = true;
    area.replaceChildren();
    return false;
  }
  area.hidden = false;
  const next = progress.steps.find((s) => !s.done);
  const items = progress.steps.map((s, i) => {
    const sectionId = STEP_HREF[s.id][0];
    const isNext = s === next;
    return h('li', {},
      h('a', { class: ['ui-row', 'start-step', s.done && 'is-done', isNext && 'is-next'], href: ctx.href(sectionId), 'aria-current': isNext ? 'step' : undefined },
        h('span', { class: 'start-step-badge', 'aria-hidden': 'true' }, s.done ? icon('check-lg') : String(i + 1)),
        h('span', { class: 'ui-row-main' },
          h('span', { class: 'ui-row-title', text: ctx.t(`start.steps.${s.id}`) }),
          h('span', { class: 'ui-row-sub', text: s.done ? ctx.t('start.steps.done') : ctx.t(`start.steps.${s.id}Sub`) })),
        icon('chevron-right', { class: 'ui-chev' })));
  });
  area.replaceChildren(card({
    title: ctx.t('start.steps.title'),
    icon: 'list-check',
    class: 'start-steps-card',
    children: [
      h('p', { class: 'start-steps-intro', text: ctx.t(progress.fresh ? 'start.steps.introFresh' : 'start.steps.intro') }),
      h('p', { class: 'start-steps-progress', text: ctx.t('start.steps.progress', { done: progress.done, total: progress.steps.length }) }),
      h('ol', { class: 'ui-list start-steps' }, items),
    ],
  }));
  return true;
}
