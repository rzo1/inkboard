// Device detail, section "Zustand": status, battery with the 7-day trend, warnings with fix links, telemetry (the
// device part of the old status page: last seen, next expected fetch, charging, Wi-Fi, firmware, model, uptime,
// script version, schedule, result of the previous fetch, extras).

import { h, icon, card, list, statusChip, battery, button } from '../../components/index.js';
import {
  BATTERY_LOW_PERCENT, LAST_RESULTS, batterySamples, batteryTrend, hasProblem, scriptLabel, stateOf, uptimeParts, warningsOf, wifiBars,
} from './model.js';

const SVG = 'http://www.w3.org/2000/svg';
const W = 280;
const H = 56;

function svg(tag, attrs) {
  const el = document.createElementNS(SVG, tag);
  for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
  return el;
}

const known = (v) => v !== null && v !== undefined && v !== '';

/** The battery trend as a sparkline (charging periods shaded, the 20 % line dashed) with a text summary. */
export function sparkline(ctx, history) {
  const trend = batteryTrend(history, ctx.now(), W, H);
  if (!trend) {
    // one report so far (the first fetch): say so instead of "no history", the trend starts with the second
    const one = batterySamples(history, ctx.now());
    const text = one.length === 1 ? ctx.t('devices.state.trendOne', { level: one[0].level }) : ctx.t('devices.state.trendNone');
    return h('p', { class: 'devices-trend-none ui-muted ui-small', text });
  }
  const summary = ctx.t('devices.state.trendRange', { min: trend.min, max: trend.max, last: trend.last });
  const chart = svg('svg', { viewBox: `0 0 ${W} ${H}`, class: 'devices-spark', preserveAspectRatio: 'none', 'aria-hidden': 'true', focusable: 'false' });
  for (const [x1, x2] of trend.charging) chart.append(svg('rect', { x: x1, y: 0, width: Math.max(1, x2 - x1), height: H, class: 'devices-spark-charging' }));
  chart.append(svg('line', { x1: 0, x2: W, y1: trend.lowY, y2: trend.lowY, class: 'devices-spark-low' }));
  chart.append(svg('path', { d: trend.area, class: 'devices-spark-area' }));
  chart.append(svg('polyline', { points: trend.points, class: 'devices-spark-line', fill: 'none' }));
  return h('figure', { class: 'devices-trend' },
    h('figcaption', { class: 'ui-muted ui-small' }, h('span', { text: ctx.t('devices.state.trend') }), ': ', h('span', { text: summary })),
    chart);
}

function wifiText(ctx, wifi) {
  const bars = wifiBars(wifi);
  if (bars === null) return '–';
  return ctx.t('devices.state.wifiValue', { percent: ctx.fmt.number(wifi), bars, quality: ctx.t(`devices.state.wifiQuality.${bars}`) });
}

function modelText(tm) {
  if (!tm.model) return '–';
  return tm.modelName ? `${tm.modelName} (${tm.model})` : tm.model;
}

function uptimeText(ctx, seconds) {
  const parts = uptimeParts(seconds);
  return parts.length ? parts.map(([n, unit]) => ctx.t(`devices.unit.${unit}`, { n })).join(' ') : '–';
}

function scriptText(ctx, script, expected) {
  const label = scriptLabel(script, expected);
  if (!label) return '–';
  return label.expected
    ? ctx.t('devices.state.scriptOld', { version: label.version, expected: label.expected })
    : ctx.t('devices.state.scriptVersion', { version: label.version });
}

function resultText(ctx, result) {
  if (!result) return '–';
  return LAST_RESULTS.includes(result) ? ctx.t(`devices.state.result.${result}`) : result;
}

function extrasText(ctx, tm) {
  const parts = [];
  if (known(tm.temperature)) parts.push(ctx.t('devices.state.temperature', { n: ctx.fmt.number(tm.temperature) }));
  if (known(tm.storageMiB)) parts.push(ctx.t('devices.state.storage', { n: ctx.fmt.number(tm.storageMiB) }));
  if (known(tm.memoryMiB)) parts.push(ctx.t('devices.state.memory', { n: ctx.fmt.number(tm.memoryMiB) }));
  return parts.length ? parts.join(' · ') : null;
}

/**
 * The problems of a device as rows with an explanation and (where something can be done here) a fix button.
 * @param {(what: 'setup') => void} onFix
 */
function problemRows(ctx, target, onFix) {
  const rows = [];
  const state = stateOf(target);
  const fix = (key) => button({ label: ctx.t(key), kind: 'secondary', small: true, onClick: () => onFix('setup'), class: 'devices-fix' });
  if (state === 'NEVER_SEEN') rows.push({ kind: 'never', fix: fix('devices.fix.setup') });
  if (state === 'LATE' || state === 'OFFLINE') rows.push({ kind: state.toLowerCase(), fix: fix('devices.fix.setup') });
  for (const w of warningsOf(target)) {
    rows.push({ kind: w, fix: w === 'batteryLow' ? null : fix('devices.fix.reinstall') });
  }
  return rows.map((r) => h('div', { class: ['devices-problem', r.kind !== 'never' && 'is-warn'], dataset: { problem: r.kind } },
    h('span', { class: ['ui-lead', r.kind === 'never' ? 'is-gray' : 'is-amber'], 'aria-hidden': 'true' },
      icon(r.kind === 'never' ? 'info-circle' : 'exclamation-triangle-fill')),
    h('span', { class: 'ui-row-main' },
      h('span', { class: 'ui-row-title', text: ctx.t(`devices.problem.${r.kind}.title`) }),
      h('span', { class: 'ui-row-sub', text: ctx.t(`devices.problem.${r.kind}.text`, { level: BATTERY_LOW_PERCENT }) })),
    r.fix));
}

/**
 * The "Zustand" card. `history`: battery samples (GET …/battery-history) or null while unknown.
 * @param {object} ctx
 * @param {object} target GET /api/admin/targets/{id}
 * @param {object[]|null} history
 * @param {(what: string) => void} onFix
 */
export function stateCard(ctx, target, history, onFix) {
  const tm = target.telemetry ?? {};
  const state = stateOf(target);
  const seen = target.lastSeen;
  const charging = tm.charging === true ? ctx.t('devices.state.charging') : tm.charging === false ? ctx.t('devices.state.notCharging') : null;
  const kv = (label, value, o = {}) => ({ title: label, value: value ?? '–', class: ['devices-kv', o.class], attrs: o.attrs });
  const extras = extrasText(ctx, tm);
  const failed = tm.lastResult && tm.lastResult !== 'ok';
  return card({
    title: ctx.t('devices.state.title'),
    warn: hasProblem(target),
    class: 'devices-state',
    id: 'devices-state',
    children: [
      h('div', { class: 'devices-hero' },
        h('div', { class: 'devices-hero-status' },
          statusChip(state),
          h('p', { class: 'ui-muted ui-small devices-seen', text: seen ? ctx.t('devices.seenAgo', { ago: ctx.fmt.relative(seen) }) : ctx.t('devices.neverSeen') })),
        h('div', { class: 'devices-hero-battery' },
          h('div', { class: 'devices-battery-big' }, battery({ level: tm.battery ?? target.battery, charging: tm.charging === true })),
          charging ? h('p', { class: 'ui-muted ui-small', text: charging }) : null),
        history === null ? null : sparkline(ctx, history)),
      problemRows(ctx, target, onFix),
      list([
        kv(ctx.t('devices.state.lastSeen'), seen ? ctx.fmt.dateTime(seen) : '–'),
        seen ? kv(ctx.t('devices.state.expectedNext'), target.expectedNext ? ctx.fmt.dateTime(target.expectedNext) : '–') : null,
        kv(ctx.t('devices.state.wifi'), wifiText(ctx, tm.wifi)),
        kv(ctx.t('devices.state.firmware'), tm.firmware || '–'),
        kv(ctx.t('devices.state.model'), modelText(tm)),
        kv(ctx.t('devices.state.uptime'), uptimeText(ctx, tm.uptimeSeconds)),
        kv(ctx.t('devices.state.script'), scriptText(ctx, tm.script, target.scriptExpected)),
        kv(ctx.t('devices.state.scheduled'), known(tm.scheduled) ? ctx.t(tm.scheduled ? 'devices.state.scheduledYes' : 'devices.state.scheduledNo') : '–'),
        kv(ctx.t('devices.state.lastResult'), resultText(ctx, tm.lastResult), { class: failed && 'is-failed' }),
        extras ? kv(ctx.t('devices.state.extras'), extras) : null,
      ], { class: 'devices-kvlist', label: ctx.t('devices.state.title') }),
    ],
  });
}
