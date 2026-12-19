// Section "Geräte" (devices, AUDIT S4): the list of Kindles (status chip, battery, last seen, warning chips; devices
// with problems first in an amber card) and the device detail (sections/devices/detail.js). "+" creates a device in a
// sheet (name only; the server adds a start page) and opens its detail with the Kindle setup highlighted.
// The access token / image URL is shown only in the detail's "Kindle einrichten", never on the list.
// API: /api/admin/targets (core). Strings: messages/devices.*.json. Mock: mock/devices.js.

import { h, group, list, row, card, emptyState, loadInto, openSheet, field, statusChip, warningChip, battery, button } from '../components/index.js';
import { hasProblem, stateOf, warningsOf } from './devices/model.js';
import { renderDetail } from './devices/detail.js';

/** The meta line of a device row: status chip, battery, "vor 3 Min.", warning chips. */
export function deviceMeta(ctx, target) {
  const tm = target.telemetry ?? {};
  const level = tm.battery ?? target.battery;
  return h('span', { class: 'devices-meta' },
    statusChip(stateOf(target)),
    level === null || level === undefined ? null : battery({ level, charging: tm.charging === true }),
    target.lastSeen ? h('span', { class: 'devices-ago', text: ctx.fmt.relative(target.lastSeen) }) : null,
    warningsOf(target).map((w) => warningChip(w)));
}

function deviceRow(ctx, target) {
  const problem = hasProblem(target);
  return row({
    title: target.name,
    sub: deviceMeta(ctx, target),
    href: ctx.href('devices', target.id),
    icon: { name: target.rotation % 180 ? 'tablet-landscape' : 'tablet', tone: problem ? 'amber' : 'accent' },
    class: ['devices-row', problem && 'is-problem'],
    attrs: { 'data-target-id': target.id },
  });
}

/** The create sheet: a name; the server adds a start page (clock, battery, note) to the new device. */
export function createDevice(ctx) {
  return openSheet({
    title: ctx.t('devices.create.title'),
    class: 'devices-sheet',
    submitLabel: ctx.t('devices.create.submit'),
    content: [
      field({ name: 'name', label: ctx.t('devices.form.name'), required: true, attrs: { maxlength: 100, autocomplete: 'off', placeholder: ctx.t('devices.create.placeholder'), autofocus: true } }),
      h('p', { class: 'ui-hint', text: ctx.t('devices.create.hint') }),
    ],
    onSubmit: async (form) => {
      const name = form.elements.name.value.trim();
      const created = await ctx.api.request('POST', '/api/admin/targets', { body: { name, withDefaultPage: true } });
      ctx.data.invalidate('targets');
      await ctx.go(`${ctx.href('devices', created.id)}?setup=1`);
      return created;
    },
  });
}

async function renderList(ctx) {
  const add = button({ label: ctx.t('devices.create.title'), icon: 'plus-lg', iconOnly: true, kind: 'plain', class: 'ui-bar-action', attrs: { id: 'devices-add' }, onClick: () => createDevice(ctx) });
  const body = ctx.page({ title: ctx.t('nav.devices'), actions: [add] });
  await loadInto(body, () => ctx.api.request('GET', '/api/admin/targets', { signal: ctx.signal }), (targets) => {
    if (!targets.length) {
      body.append(emptyState({
        icon: 'tablet', title: ctx.t('devices.empty.title'), text: ctx.t('devices.empty.text'),
        action: { label: ctx.t('devices.empty.action'), icon: 'plus-lg', onClick: () => createDevice(ctx) },
      }));
      return;
    }
    const problems = targets.filter(hasProblem);
    if (problems.length) {
      body.append(card({
        title: ctx.tn('devices.list.attention', problems.length),
        icon: 'exclamation-triangle-fill',
        warn: true,
        class: 'devices-attention',
        children: list(problems.map((t) => row({
          title: t.name,
          sub: [stateOf(t) === 'LATE' || stateOf(t) === 'OFFLINE' ? ctx.t(`devices.problem.${stateOf(t).toLowerCase()}.title`) : null,
            ...warningsOf(t).map((w) => ctx.t(`devices.problem.${w}.title`))].filter(Boolean).join(' · '),
          href: ctx.href('devices', t.id),
          class: 'devices-attention-row',
        }))),
      }));
    }
    body.append(group({
      title: ctx.t('devices.list.all'),
      footer: ctx.t('devices.list.foot'),
      children: list(targets.map((t) => deviceRow(ctx, t)), { lead: true, label: ctx.t('devices.list.all') }),
    }));
    body.append(h('div', { class: 'devices-list-actions' },
      button({ label: ctx.t('devices.create.title'), icon: 'plus-lg', kind: 'secondary', onClick: () => createDevice(ctx), attrs: { id: 'devices-add-inline' } })));
  }, { signal: ctx.signal });
}

export const routes = {
  '': renderList,
  ':id': renderDetail,
};
