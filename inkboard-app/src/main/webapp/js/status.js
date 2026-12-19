// Status page: per device its state (never seen / online / late / offline, battery low, script outdated, ...), last
// seen, the next expected fetch, battery and charging with the trend of the last 7 days, Wi-Fi, firmware, model,
// uptime, script version and the result of the previous fetch; per data source last success and last error.
import {api} from './api.js';
import {t, formatDateTime, currentLanguage} from './i18n.js';
import {el, errorText, refreshSummary, statusBadge} from './views.js';
import {LAST_RESULTS, batteryTrend, scriptLabel, uptimeParts, wifiBars} from './status-model.js';

const SVG = 'http://www.w3.org/2000/svg';
const TREND_WIDTH = 240;
const TREND_HEIGHT = 48;

function svg(tag, attributes) {
  const node = document.createElementNS(SVG, tag);
  for (const [key, value] of Object.entries(attributes)) {
    node.setAttribute(key, String(value));
  }
  return node;
}

const known = (value) => value !== null && value !== undefined;

/** The battery trend as a small line chart (charging periods shaded), with a text summary for screen readers. */
function trendNode(target) {
  const trend = batteryTrend(target.batteryHistory, new Date(), TREND_WIDTH, TREND_HEIGHT);
  if (!trend) {
    return el('span', {class: 'hint', text: t('status.batteryTrendNone')});
  }
  const summary = t('status.batteryTrendRange', {min: trend.min, max: trend.max, last: trend.last});
  const chart = svg('svg', {viewBox: `0 0 ${TREND_WIDTH} ${TREND_HEIGHT}`, class: 'trend', role: 'img',
    'aria-label': t('status.batteryTrend') + ': ' + summary, preserveAspectRatio: 'none'});
  for (const [x1, x2] of trend.charging) {
    chart.append(svg('rect', {x: x1, y: 0, width: Math.max(0.5, x2 - x1), height: TREND_HEIGHT, class: 'trend-charging'}));
  }
  // the low-battery line (20 %, TelemetryPolicy.BATTERY_LOW_PERCENT)
  chart.append(svg('line', {x1: 0, x2: TREND_WIDTH, y1: TREND_HEIGHT * 0.8, y2: TREND_HEIGHT * 0.8, class: 'trend-low'}));
  chart.append(svg('polyline', {points: trend.points, class: 'trend-line', fill: 'none'}));
  return el('div', {class: 'trend-box'}, chart, el('small', {class: 'hint', text: summary}));
}

function batteryText(target) {
  if (!known(target.battery)) {
    return t('targets.batteryUnknown');
  }
  const charging = target.charging === true ? t('targets.charging')
    : target.charging === false ? t('status.notCharging') : null;
  return target.battery + ' %' + (charging ? ' · ' + charging : '');
}

function wifiText(target) {
  const bars = wifiBars(target.wifi);
  if (bars === null) {
    return '–';
  }
  return '▮'.repeat(bars) + '▯'.repeat(4 - bars) + ' ' + target.wifi + ' %';
}

function modelText(target) {
  if (!target.model) {
    return '–';
  }
  return target.modelName ? `${target.modelName} (${target.model})` : target.model;
}

function uptimeText(target) {
  const parts = uptimeParts(target.uptimeSeconds);
  return parts.length ? parts.map(([amount, unit]) => amount + ' ' + t('status.unit.' + unit)).join(' ') : '–';
}

function scriptText(target) {
  const label = scriptLabel(target.script, target.scriptExpected);
  if (!label) {
    return '–';
  }
  return label.expected ? t('status.scriptOutdatedVersion', {version: label.version, expected: label.expected})
    : t('status.scriptVersion', {version: label.version});
}

function resultText(target) {
  if (!target.lastResult) {
    return '–';
  }
  return LAST_RESULTS.includes(target.lastResult) ? t('status.lastResult.' + target.lastResult) : target.lastResult;
}

function scheduleText(target) {
  if (!known(target.scheduled)) {
    return '–';
  }
  return target.scheduled ? t('status.scheduledYes') : t('status.scheduledNo');
}

function extrasText(target) {
  const parts = [];
  if (known(target.temperature)) parts.push(target.temperature + ' °C');
  if (known(target.storageMiB)) parts.push(t('status.storageFree', {mib: target.storageMiB}));
  if (known(target.memoryMiB)) parts.push(t('status.memoryFree', {mib: target.memoryMiB}));
  return parts.length ? parts.join(' · ') : null;
}

function row(label, value, extra = {}) {
  return [el('dt', {text: label}), el('dd', extra, value)];
}

function targetItem(target) {
  const extras = extrasText(target);
  const failed = target.lastResult && target.lastResult !== 'ok';
  return el('li', {class: 'card status-device', 'data-target': target.id},
    el('div', {class: 'target-head'}, el('h2', {text: target.name}),
      statusBadge({state: target.state, flags: target.flags})),
    el('dl', {},
      row(t('targets.lastSeen'), formatDateTime(target.lastSeen)),
      known(target.lastSeen) ? row(t('status.expectedNext'), formatDateTime(target.expectedNext)) : null,
      row(t('targets.battery'), batteryText(target)),
      row(t('status.batteryTrend'), trendNode(target)),
      row(t('status.wifi'), wifiText(target)),
      row(t('status.firmware'), target.firmware || '–'),
      row(t('status.model'), modelText(target)),
      row(t('status.uptime'), uptimeText(target)),
      row(t('status.script'), scriptText(target)),
      row(t('status.schedule'), scheduleText(target)),
      row(t('targets.refreshPlan'), refreshSummary(target)),
      row(t('status.lastResult'), resultText(target), failed ? {class: 'error-text'} : {}),
      extras ? row(t('status.extras'), extras) : null));
}

function sourceItem(source) {
  const label = source.label[currentLanguage()] || source.label.de || source.id;
  const failing = source.lastFailure && (!source.lastSuccess || source.lastFailure > source.lastSuccess);
  const lang = currentLanguage();
  const localized = source.lastErrorText ? (source.lastErrorText[lang] || source.lastErrorText.de) : null;
  const error = localized ? localized + (source.lastError ? ' (' + source.lastError + ')' : '') : source.lastError;
  return el('li', {class: 'card'},
    el('div', {class: 'target-head'}, el('h2', {text: label}),
      el('span', {class: 'badge ' + (failing ? 'badge-offline' : 'badge-online'),
        text: failing ? t('status.sourceFailing') : t('status.sourceOk')})),
    el('dl', {},
      el('dt', {text: t('status.lastSuccess')}), el('dd', {text: formatDateTime(source.lastSuccess)}),
      el('dt', {text: t('status.lastFailure')}), el('dd', {text: source.lastFailure
        ? formatDateTime(source.lastFailure) + (error ? ': ' + error : '') : '–'})));
}

export async function renderStatus(root) {
  const message = el('p', {class: 'message', role: 'alert'});
  const targets = el('ul', {class: 'targets'});
  const sources = el('ul', {class: 'targets'});
  const reload = el('button', {type: 'button', class: 'link', text: t('status.reload')});
  root.replaceChildren(el('section', {}, el('div', {class: 'section-head'}, el('h1', {text: t('status.title')}), reload),
    message,
    el('h2', {class: 'section-title', text: t('status.devices')}), targets,
    el('h2', {class: 'section-title', text: t('status.sources')}), sources));
  const load = async () => {
    message.textContent = '';
    reload.disabled = true;
    try {
      const status = await api('GET', '/admin/status');
      targets.replaceChildren(...(status.targets.length ? status.targets.map(targetItem)
        : [el('li', {class: 'empty', text: t('targets.none')})]));
      sources.replaceChildren(...(status.dataSources.length ? status.dataSources.map(sourceItem)
        : [el('li', {class: 'empty', text: t('status.noSources')})]));
    } catch (error) {
      message.textContent = errorText(error);
    } finally {
      reload.disabled = false;
    }
  };
  reload.addEventListener('click', load);
  await load();
}
