// Einstellungen › Datenquellen & Status (replaces the old "Status" page): per data source the last success, the last
// error and the next fetch (calendars, weather, warnings, transit providers, waste, …), and per device the state,
// battery and last seen with a link to the device detail (which has the full telemetry). GET /api/admin/status.

import { h, group, list, card, emptyState, loadInto, statusChip, warningChip, battery, chip, icon } from '../../components/index.js';
import { groupSources, localized, nextFetch, sourceError, sourceState, statusSummary, warningKinds, deviceProblem } from './model.js';

/** GET /api/admin/status */
export const loadStatus = (ctx, signal) => ctx.api.request('GET', '/api/admin/status', { signal });

/** "07:42 (vor 12 Min.)" for an instant within a day, else the date and time. */
function when(ctx, value) {
  const d = new Date(value);
  const ageMs = Math.abs(ctx.now().getTime() - d.getTime());
  return ageMs < 20 * 3600 * 1000 ? `${ctx.fmt.time(d)} (${ctx.fmt.relative(d)})` : ctx.fmt.dateTime(d);
}

function line(cls, label, value) {
  return h('span', { class: ['settings-line', cls] }, h('span', { class: 'settings-line-label', text: `${label}: ` }), h('span', { text: value }));
}

/** One data source as a row: label, state chip, last success, next fetch, last error. */
export function sourceRow(ctx, source, sectionHref) {
  const state = sourceState(source);
  const next = nextFetch(source, ctx.now());
  const error = sourceError(source, ctx.lang);
  const nextText = next.kind === 'at' ? when(ctx, next.at)
    : next.kind === 'due' ? ctx.t('settings.sources.nextDue')
      : next.kind === 'onDemand' ? ctx.t('settings.sources.nextOnDemand') : null;
  const sub = h('span', { class: 'settings-lines' },
    line('is-success', ctx.t('settings.sources.lastSuccess'), source.lastSuccess ? when(ctx, source.lastSuccess) : ctx.t('settings.sources.never')),
    nextText ? line('is-next', ctx.t('settings.sources.next'), nextText) : null,
    source.lastFailure ? line(state === 'failing' ? 'is-error' : 'is-past-error', ctx.t('settings.sources.lastError'),
      `${when(ctx, source.lastFailure)}${error ? ` – ${error}` : ''}`) : null);
  const trailing = state === 'failing'
    ? chip({ text: ctx.t('settings.sources.failing'), icon: 'exclamation-triangle-fill', tone: 'danger' })
    : chip({ text: ctx.t('settings.sources.ok'), icon: 'check-circle-fill', tone: 'ok' });
  return {
    title: localized(source.label, ctx.lang, source.id),
    sub,
    trailing,
    href: sectionHref ?? undefined,
    class: 'settings-source',
    attrs: { dataset: { source: source.id, state } },
  };
}

/** One device as a row: name, state chip, battery, last seen and next expected fetch, warning chips. */
export function deviceRow(ctx, target) {
  const kinds = warningKinds(target.flags);
  const seen = target.lastSeen
    ? ctx.t('settings.devices.lastSeen', { when: ctx.fmt.relative(target.lastSeen) })
    : ctx.t('settings.devices.neverSeen');
  const expected = target.lastSeen && target.expectedNext
    ? ctx.t('settings.devices.expectedNext', { time: ctx.fmt.time(target.expectedNext) }) : null;
  return {
    title: target.name,
    sub: h('span', { class: 'settings-lines' },
      h('span', { class: 'settings-line', text: expected ? `${seen} · ${expected}` : seen }),
      kinds.length ? h('span', { class: 'settings-chips' }, kinds.map((k) => warningChip(k))) : null),
    trailing: h('span', { class: 'settings-device-meta' }, statusChip(target.state),
      target.battery !== null && target.battery !== undefined ? battery({ level: target.battery, charging: target.charging === true }) : null),
    href: ctx.href('devices', target.id),
    class: 'settings-device',
    attrs: { dataset: { target: target.id, problem: deviceProblem(target) ? '1' : '0' } },
  };
}

function summaryCard(ctx, status) {
  const s = statusSummary(status);
  if (!s.failing && !s.problems) return null;
  const parts = [];
  if (s.failing) parts.push(ctx.tn('settings.sources.summaryFailing', s.failing));
  if (s.problems) parts.push(ctx.tn('settings.sources.summaryDevices', s.problems));
  return card({ warn: true, class: 'settings-summary', title: ctx.t('settings.sources.attention'), icon: 'exclamation-triangle-fill',
    children: h('p', { class: 'settings-summary-text', text: parts.join(' · ') }) });
}

/** Renders the whole status into `body`. */
export function renderStatus(ctx, body, status) {
  const targets = status?.targets ?? [];
  const sources = status?.dataSources ?? [];
  const summary = summaryCard(ctx, status);
  const devices = group({
    title: ctx.t('settings.devices.title'),
    id: 'settings-devices',
    footer: targets.length ? ctx.t('settings.devices.footer') : null,
    children: targets.length
      ? list(targets.map((t) => deviceRow(ctx, t)), { label: ctx.t('settings.devices.title') })
      : emptyState({ icon: 'tablet', title: ctx.t('settings.devices.emptyTitle'), text: ctx.t('settings.devices.emptyText'),
        action: { label: ctx.t('settings.devices.add'), href: ctx.href('devices'), icon: 'plus-lg' } }),
  });
  const groups = groupSources(sources, ctx.lang).map(({ group: g, sources: items }) => group({
    title: ctx.t(`settings.sources.group.${g.id}`),
    class: 'settings-source-group',
    id: `settings-sources-${g.id}`,
    children: list(items.map((s) => sourceRow(ctx, s, g.section ? ctx.href(g.section) : null)), { label: ctx.t(`settings.sources.group.${g.id}`) }),
  }));
  const noSources = sources.length ? null : group({
    title: ctx.t('settings.sources.title'),
    id: 'settings-sources-empty',
    children: h('div', { class: 'settings-note' }, icon('info-circle'), h('p', { text: ctx.t('settings.sources.empty') })),
  });
  body.replaceChildren(...[summary, devices, ...groups, noSources,
    h('p', { class: 'settings-foot ui-muted', text: ctx.t('settings.sources.foot') })].filter(Boolean));
}

/** '#/settings/sources' */
export async function sourcesPage(ctx) {
  const body = ctx.page({
    title: ctx.t('settings.sources.pageTitle'),
    actions: [{ icon: 'arrow-clockwise', label: ctx.t('settings.sources.reload'), onClick: () => ctx.rerender(), attrs: { id: 'settings-reload' } }],
  });
  await loadInto(body, () => loadStatus(ctx, ctx.signal), (status) => renderStatus(ctx, body, status), { signal: ctx.signal, rows: 6 });
}
