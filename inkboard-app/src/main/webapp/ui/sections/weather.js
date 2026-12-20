// Section "Wetter" (weather): which DWD MOSMIX station each device uses (the nearest to its location, or one chosen
// by hand in a searchable picker), how fresh its forecast is (last fetch, forecast run, last error), the DWD station
// catalog, and the DWD weather warnings (warning area per device location, polling interval, current warnings).
// The device location itself is edited in the device detail (section "devices"); this section links there.
//
// Routes:  '#/weather'            overview: problems (amber card), stations per device, warnings summary, catalog
//          '#/weather/warnings'   warnings: polling interval (edited under Einstellungen › Erweitert), per location area, devices and warnings
//          '#/weather/<targetId>' one device: location, station (pick / back to nearest), forecast state
// API: /api/admin/weather and /api/admin/weather/warnings (inkboard-module-weather). Data attribution as the DWD
// requires: "Quelle: Deutscher Wetterdienst" on every page.

import { h, group, list, card, chip, emptyState, loadInto, toast, button, busy } from '../components/index.js';
import { stationsById, weatherState, stateIcon, problemTargets, localized, warningBadge, warningTone, warningCount } from './weather/model.js';
import { stationPicker, stationLine } from './weather/sheets.js';

const WEATHER = '/api/admin/weather';
const WARNINGS = '/api/admin/weather/warnings';
/** The server refreshes in the background after "refresh now"; look again after this delay (as the old UI did). */
const REFRESH_DELAY_MS = 2500;

// ------------------------------------------------------------------ shared pieces

function stateChip(ctx, state) {
  const text = ctx.t(`weather.state.${state.kind}`) + (state.refreshing ? ` · ${ctx.t('weather.state.refreshing')}` : '');
  return chip({ text, tone: state.tone, icon: stateIcon(state.kind), class: 'weather-state' });
}

function attribution(ctx, text) {
  return h('p', { class: 'weather-attribution' }, h('span', { text: localized(text, ctx.lang) || ctx.t('weather.attribution') }));
}

function coordinates(ctx, lat, lon) {
  const n = (v) => ctx.fmt.number(v, { maximumFractionDigits: 4, minimumFractionDigits: 2 });
  return ctx.t('weather.location.value', { lat: n(lat), lon: n(lon) });
}

function hasLocation(t) {
  return Number.isFinite(t?.latitude) && Number.isFinite(t?.longitude);
}

/** "vor 38 Min. (Sa., 19.12., 07:04)" */
function when(ctx, iso) {
  if (!iso) return ctx.t('weather.never');
  return `${ctx.fmt.relative(iso)} (${ctx.fmt.dateTime(iso)})`;
}

/**
 * "Jetzt aktualisieren": asks the server to refresh in the background (202), then renders the page again a little
 * later. The timer is stopped when the user leaves the page.
 */
function refreshAction(ctx, path, startedKey) {
  let timer = null;
  ctx.onCleanup(() => clearTimeout(timer));
  return async (e) => {
    const btn = e?.currentTarget;
    const run = async () => {
      try {
        await ctx.api.request('POST', path, { body: {} });
        toast(ctx.t(startedKey), { kind: 'info' });
        await new Promise((resolve) => {
          timer = setTimeout(resolve, REFRESH_DELAY_MS);
        });
        ctx.rerender();
      } catch (err) {
        ctx.handleError(err);
      }
    };
    if (btn instanceof HTMLButtonElement) await busy(btn, run);
    else await run();
  };
}

function loadBoth(ctx) {
  return Promise.all([
    ctx.api.request('GET', WEATHER, { signal: ctx.signal }),
    ctx.api.request('GET', WARNINGS, { signal: ctx.signal }),
  ]);
}

// ------------------------------------------------------------------ overview

function problemCard(ctx, overview) {
  const byId = stationsById(overview);
  const rows = problemTargets(overview).map((t) => {
    const s = weatherState(t, byId);
    if (s.kind === 'noLocation') {
      return { title: t.name, sub: ctx.t('weather.problem.noLocation'), href: ctx.href('devices', t.targetId), attrs: { dataset: { problem: 'noLocation' } } };
    }
    if (s.kind === 'catalogMissing') {
      return { title: t.name, sub: ctx.t('weather.problem.catalogMissing'), href: ctx.href('weather', t.targetId), attrs: { dataset: { problem: 'catalogMissing' } } };
    }
    const sub = s.forecast?.lastError
      ? ctx.t('weather.problem.error', { error: s.forecast.lastError })
      : ctx.t('weather.problem.stale', { when: s.forecast?.fetchedAt ? ctx.fmt.relative(s.forecast.fetchedAt) : ctx.t('weather.never') });
    return { title: t.name, sub, href: ctx.href('weather', t.targetId), attrs: { dataset: { problem: s.kind } } };
  });
  if (!rows.length) return null;
  return card({ warn: true, title: ctx.tn('weather.attention.title', rows.length, { n: rows.length }), icon: 'exclamation-triangle-fill', class: 'weather-attention',
    children: list(rows) });
}

function stationsGroup(ctx, overview) {
  const byId = stationsById(overview);
  const rows = overview.targets.map((t) => {
    const s = weatherState(t, byId);
    const line = t.station
      ? [t.station.name, t.station.distanceKm !== undefined && t.station.distanceKm !== null
        ? ctx.t('weather.distance', { km: ctx.fmt.number(t.station.distanceKm, { maximumFractionDigits: 1 }) }) : null,
      ctx.t(`weather.source.${t.source === 'OVERRIDE' ? 'override' : 'nearest'}`)].filter(Boolean).join(' · ')
      : null;
    // the state chip sits under the station line (not at the right): on phones the line keeps its width
    const sub = h('span', { class: 'weather-row-sub' },
      line ? h('span', { class: 'weather-row-line', text: line }) : null,
      h('span', { class: 'weather-row-chip' }, stateChip(ctx, s)));
    return {
      title: t.name, sub, href: ctx.href('weather', t.targetId), icon: { name: 'tablet', tone: 'gray' },
      attrs: { dataset: { targetId: t.targetId } },
    };
  });
  return group({ title: ctx.t('weather.stations.title'), class: 'weather-stations', children: list(rows, { lead: true }),
    footer: ctx.t('weather.stations.foot') });
}

function warningsSummary(ctx, warnings) {
  const count = warningCount(warnings);
  const located = warnings.locations ?? [];
  const without = warnings.targetsWithoutLocation ?? [];
  const href = ctx.href('weather', 'warnings');
  let sub;
  if (!located.length && !without.length) sub = ctx.t('weather.warnings.noWidget');
  else if (located.some((l) => l.fetchedAt)) sub = ctx.tn('weather.warnings.count', count, { n: count });
  else sub = ctx.t('weather.warnings.notYet');
  const areas = located.map((l) => l.areaName).filter(Boolean);
  const rows = [
    {
      title: ctx.t('weather.warnings.listLabel'), sub: areas.length ? `${sub} · ${[...new Set(areas)].join(', ')}` : sub, href,
      icon: { name: 'exclamation-triangle', tone: count ? 'amber' : 'gray' },
      trailing: count ? chip({ text: ctx.fmt.number(count), tone: 'warn', class: 'weather-count' }) : null,
      attrs: { id: 'weather-warnings-link' },
    },
    {
      title: ctx.t('weather.warnings.interval'), icon: { name: 'clock-history', tone: 'gray' },
      value: ctx.t('weather.warnings.everyMinutes', { minutes: warnings.settings.intervalMinutes }),
      // the polling interval is edited in one place: Einstellungen › Erweitert (AUDIT: warning polling moves there)
      href: ctx.href('settings', 'advanced'), attrs: { id: 'weather-interval' },
    },
  ];
  return group({ title: ctx.t('weather.warnings.groupTitle'), class: 'weather-warnings-summary', children: list(rows, { lead: true }) });
}

function catalogGroup(ctx, overview) {
  const c = overview.catalog;
  const rows = [
    { title: ctx.t('weather.catalog.state'), value: c.available ? ctx.tn('weather.catalog.stations', c.stations, { n: ctx.fmt.number(c.stations) }) : ctx.t('weather.catalog.missing') },
    { title: ctx.t('weather.lastSuccess'), value: c.fetchedAt ? ctx.fmt.dateTime(c.fetchedAt) : ctx.t('weather.never') },
    c.lastError ? { title: ctx.t('weather.lastError'), sub: h('span', { class: 'weather-error', text: c.lastError }),
      value: c.lastAttempt ? ctx.fmt.dateTime(c.lastAttempt) : null } : null,
    { title: ctx.t('weather.catalog.forecastInterval'), value: ctx.t('weather.everyMinutes', { minutes: overview.refreshIntervalMinutes }) },
    { title: ctx.t('weather.catalog.staleAfter'), value: ctx.t('weather.afterHours', { hours: ctx.fmt.number(overview.staleAfterMinutes / 60, { maximumFractionDigits: 1 }) }) },
  ];
  return group({ title: ctx.t('weather.catalog.title'), class: 'weather-catalog', children: list(rows), footer: ctx.t('weather.catalog.foot') });
}

async function renderOverview(ctx) {
  const body = ctx.page({
    title: ctx.t('nav.weather'),
    actions: [{ icon: 'arrow-clockwise', label: ctx.t('weather.refresh'), onClick: refreshAction(ctx, `${WEATHER}/refresh`, 'weather.refresh.started'), attrs: { id: 'weather-refresh' } }],
  });
  body.classList.add('weather-page');
  await loadInto(body, () => loadBoth(ctx), ([overview, warnings]) => {
    if (!overview.targets.length) {
      body.append(emptyState({
        icon: 'cloud-sun', title: ctx.t('weather.empty.title'), text: ctx.t('weather.empty.text'),
        action: { label: ctx.t('weather.empty.action'), href: ctx.href('devices'), icon: 'tablet' },
      }), attribution(ctx, overview.attribution));
      return;
    }
    body.append(
      problemCard(ctx, overview) ?? '',
      stationsGroup(ctx, overview),
      warningsSummary(ctx, warnings),
      catalogGroup(ctx, overview),
      attribution(ctx, overview.attribution));
  }, { signal: ctx.signal, rows: 5 });
}

// ------------------------------------------------------------------ one device

async function chooseStation(ctx, target) {
  const saved = await stationPicker(ctx, target);
  if (!saved) return;
  toast(ctx.t('weather.station.saved', { name: saved.station?.name ?? '' }), { kind: 'success' });
  ctx.current()?.rerender();
}

async function useNearest(ctx, target, btn) {
  await busy(btn, async () => {
    try {
      const saved = await ctx.api.request('DELETE', `${WEATHER}/targets/${encodeURIComponent(target.targetId)}/station`);
      toast(saved?.station ? ctx.t('weather.station.nearestSaved', { name: saved.station.name }) : ctx.t('weather.station.nearestSavedNone'), { kind: 'success' });
      ctx.current()?.rerender();
    } catch (err) {
      ctx.handleError(err);
    }
  });
}

function locationGroup(ctx, t) {
  const located = hasLocation(t);
  const rows = [
    { title: ctx.t('weather.location.title'), value: located ? coordinates(ctx, t.latitude, t.longitude) : ctx.t('weather.location.none'), icon: { name: 'geo-alt', tone: located ? 'accent' : 'amber' } },
    { title: ctx.t('weather.location.edit'), href: ctx.href('devices', t.targetId), icon: { name: 'tablet', tone: 'gray' }, attrs: { id: 'weather-edit-location' } },
  ];
  return group({ title: ctx.t('weather.location.group'), class: 'weather-location', children: list(rows, { lead: true }), footer: ctx.t('weather.location.foot') });
}

function stationGroup(ctx, t, state) {
  const rows = [];
  if (t.station) {
    rows.push({
      title: t.station.name, sub: stationLine(ctx, t.station), icon: { name: 'cloud-sun', tone: 'blue' },
      badge: { text: ctx.t(`weather.source.${t.source === 'OVERRIDE' ? 'override' : 'nearest'}`), tone: t.source === 'OVERRIDE' ? 'accent' : undefined },
      attrs: { id: 'weather-current-station' },
    });
  } else {
    rows.push({ title: ctx.t('weather.station.none'), sub: ctx.t(`weather.problem.${state.kind}`), icon: { name: 'cloud', tone: 'amber' } });
  }
  rows.push({ title: ctx.t('weather.station.choose'), sub: ctx.t('weather.station.chooseSub'), icon: { name: 'search', tone: 'accent' },
    onClick: () => chooseStation(ctx, t), attrs: { id: 'weather-choose' } });
  if (t.source === 'OVERRIDE') {
    rows.push({ title: ctx.t('weather.station.useNearest'), sub: hasLocation(t) ? ctx.t('weather.station.useNearestSub') : ctx.t('weather.station.useNearestNoLocation'),
      icon: { name: 'geo-alt-fill', tone: 'gray' }, chevron: false,
      onClick: (e) => useNearest(ctx, t, e.currentTarget), attrs: { id: 'weather-use-nearest' } });
  }
  return group({ title: ctx.t('weather.station.group'), class: 'weather-station', children: list(rows, { lead: true }) });
}

function forecastGroup(ctx, state) {
  const f = state.forecast;
  const rows = [
    { title: ctx.t('weather.forecast.state'), trailing: stateChip(ctx, state) },
    { title: ctx.t('weather.lastSuccess'), value: f?.fetchedAt ? when(ctx, f.fetchedAt) : ctx.t('weather.never') },
    { title: ctx.t('weather.forecast.run'), value: f?.issueTime ? ctx.fmt.dateTime(f.issueTime) : '–' },
    f?.validUntil ? { title: ctx.t('weather.forecast.validUntil'), value: ctx.fmt.dateTime(f.validUntil) } : null,
    f?.lastError ? { title: ctx.t('weather.lastError'), sub: h('span', { class: 'weather-error', text: f.lastError }),
      value: f.lastAttempt ? ctx.fmt.dateTime(f.lastAttempt) : null, attrs: { dataset: { error: '' } } } : null,
  ];
  return group({ title: ctx.t('weather.forecast.group'), class: 'weather-forecast', children: list(rows),
    footer: ctx.t('weather.forecast.foot') });
}

async function renderTarget(ctx) {
  const id = ctx.params.id;
  const body = ctx.page({
    title: ctx.t('nav.weather'),
    actions: [{ icon: 'arrow-clockwise', label: ctx.t('weather.refresh'), onClick: refreshAction(ctx, `${WEATHER}/refresh`, 'weather.refresh.started'), attrs: { id: 'weather-refresh' } }],
  });
  body.classList.add('weather-page');
  await loadInto(body, () => ctx.api.request('GET', WEATHER, { signal: ctx.signal }), (overview) => {
    const t = overview.targets.find((x) => x.targetId === id);
    if (!t) {
      body.append(emptyState({ icon: 'tablet', title: ctx.t('weather.notFound.title'), text: ctx.t('weather.notFound.text'),
        action: { label: ctx.t('weather.notFound.action'), href: ctx.href('weather') } }));
      return;
    }
    ctx.setTitle(t.name);
    const state = weatherState(t, stationsById(overview));
    const warn = state.kind === 'noLocation'
      ? card({ warn: true, title: ctx.t('weather.problem.noLocationTitle'), icon: 'exclamation-triangle-fill', class: 'weather-attention',
        children: [h('p', { text: ctx.t('weather.problem.noLocationText') }),
          button({ label: ctx.t('weather.location.edit'), kind: 'secondary', href: ctx.href('devices', t.targetId), icon: 'tablet' })] })
      : state.kind === 'catalogMissing'
        ? card({ warn: true, title: ctx.t('weather.problem.catalogMissing'), icon: 'hourglass-split', class: 'weather-attention',
          children: h('p', { text: ctx.t('weather.problem.catalogMissingText') }) })
        : null;
    body.append(
      h('p', { class: 'weather-lead', text: ctx.t('weather.detail.lead') }),
      warn ?? '',
      locationGroup(ctx, t),
      stationGroup(ctx, t, state),
      t.station ? forecastGroup(ctx, state) : '',
      attribution(ctx, overview.attribution));
  }, { signal: ctx.signal, rows: 4 });
}

// ------------------------------------------------------------------ warnings

function warningRow(ctx, w) {
  const meta = [localized(w.levelText, ctx.lang), localized(w.period, ctx.lang), w.active ? null : ctx.t('weather.warnings.upcoming')].filter(Boolean).join(' · ');
  const badge = warningBadge(w);
  const lead = h('span', {
    class: ['weather-level', `is-${warningTone(w)}`], role: 'img',
    'aria-label': w.kind === 'PRELIMINARY' ? ctx.t('weather.warnings.preliminary') : ctx.t('weather.warnings.level', { level: badge }),
  }, h('span', { 'aria-hidden': 'true', text: badge }));
  return { title: localized(w.event, ctx.lang), sub: meta, lead, attrs: { dataset: { warning: w.id } } };
}

function locationWarnings(ctx, l) {
  const names = l.targets.map((t) => t.name).join(', ');
  const rows = l.warnings.length
    ? l.warnings.map((w) => warningRow(ctx, w))
    : [{ title: l.fetchedAt ? ctx.t('weather.warnings.none') : ctx.t('weather.warnings.notYet'), icon: { name: l.fetchedAt ? 'check-circle' : 'hourglass-split', tone: l.fetchedAt ? 'green' : 'gray' } }];
  const details = [
    { title: ctx.t('weather.warnings.devices'), value: names },
    { title: ctx.t('weather.location.title'), value: coordinates(ctx, l.latitude, l.longitude) },
    { title: ctx.t('weather.lastSuccess'), value: l.fetchedAt ? when(ctx, l.fetchedAt) : ctx.t('weather.never') },
    l.lastError ? { title: ctx.t('weather.lastError'), sub: h('span', { class: 'weather-error', text: l.lastError }),
      value: l.lastAttempt ? ctx.fmt.dateTime(l.lastAttempt) : null, attrs: { dataset: { error: '' } } } : null,
  ];
  return group({
    title: l.areaName || ctx.t('weather.warnings.areaPending'), class: 'weather-area',
    children: [list(rows, { lead: true, label: ctx.t('weather.warnings.listLabel') }), list(details, { class: 'weather-area-details' })],
  });
}

async function renderWarnings(ctx) {
  const body = ctx.page({
    title: ctx.t('weather.warnings.title'),
    actions: [{ icon: 'arrow-clockwise', label: ctx.t('weather.warnings.refresh'), onClick: refreshAction(ctx, `${WARNINGS}/refresh`, 'weather.warnings.refreshStarted'), attrs: { id: 'weather-warnings-refresh' } }],
  });
  body.classList.add('weather-page');
  await loadInto(body, () => ctx.api.request('GET', WARNINGS, { signal: ctx.signal }), (warnings) => {
    const s = warnings.settings;
    const settingsGroup = group({
      title: ctx.t('weather.warnings.settingsTitle'), class: 'weather-warnings-settings',
      children: list([{
        title: ctx.t('weather.warnings.interval'), value: ctx.t('weather.warnings.everyMinutes', { minutes: s.intervalMinutes }),
        icon: { name: 'clock-history', tone: 'gray' }, href: ctx.href('settings', 'advanced'), attrs: { id: 'weather-interval' },
      }], { lead: true }),
      footer: `${ctx.t('weather.warnings.staleAfterHint', { minutes: s.staleAfterMinutes })} ${ctx.t('weather.warnings.intervalWhere')}`,
    });
    const without = warnings.targetsWithoutLocation ?? [];
    const withoutCard = without.length
      ? card({ warn: true, title: ctx.t('weather.warnings.withoutTitle'), icon: 'geo-alt', class: 'weather-attention',
        children: [h('p', { text: ctx.t('weather.warnings.withoutText') }),
          list(without.map((t) => ({ title: t.name, sub: ctx.t('weather.location.edit'), href: ctx.href('devices', t.targetId) })))] })
      : null;
    const locations = warnings.locations ?? [];
    body.append(
      h('p', { class: 'weather-lead', text: ctx.t('weather.warnings.intro') }),
      withoutCard ?? '',
      ...(locations.length
        ? locations.map((l) => locationWarnings(ctx, l))
        : [emptyState({ icon: 'exclamation-triangle', title: ctx.t('weather.warnings.noWidget'), text: ctx.t('weather.warnings.noWidgetText'),
          action: { label: ctx.t('weather.warnings.openEditor'), href: ctx.href('editor'), icon: 'columns-gap' } })]),
      settingsGroup,
      attribution(ctx, warnings.attribution));
  }, { signal: ctx.signal, rows: 4 });
}

export const routes = {
  '': renderOverview,
  warnings: renderWarnings,
  ':id': renderTarget,
};
