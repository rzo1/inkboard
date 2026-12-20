// Choice controls: segmented control (one of few, native radios: arrow keys work), filter chips (toggle buttons),
// static chips, and the weekday picker (Mo–So toggles with presets).

import { h, icon, uid } from '../core/dom.js';
import { tr, lang } from './base.js';
import { WEEKDAYS, formatWeekday } from '../core/format.js';

/**
 * Segmented control (2–4 options) as a radio group.
 * @param {object} o
 * @param {string} o.name radio name (tracked by the save bar)
 * @param {string} o.label accessible name of the group (shown when `showLabel`)
 * @param {Array<{value: string, label: string, icon?: string, lang?: string}>} o.options `lang`: language of the label
 *   when it differs from the UI (e.g. "Deutsch" / "English", WCAG 3.1.2)
 * @param {string} [o.value]
 * @param {(value: string) => void} [o.onChange]
 * @param {boolean} [o.showLabel]
 */
export function segmented(o) {
  const legendId = uid('seg');
  const el = h('fieldset', { class: ['ui-segmented', o.class] },
    h('legend', { id: legendId, class: o.showLabel ? 'ui-label' : 'visually-hidden', text: o.label }),
    h('div', { class: 'ui-segmented-track' }, o.options.map((opt) => {
      const id = uid(`seg-${o.name}`);
      return h('span', { class: 'ui-segment' },
        h('input', { type: 'radio', class: 'visually-hidden', id, name: o.name, value: opt.value, checked: String(opt.value) === String(o.value),
          on: { change: (e) => e.currentTarget.checked && o.onChange?.(opt.value) } }),
        h('label', { for: id }, opt.icon ? icon(opt.icon) : null, h('span', { text: opt.label, lang: opt.lang })));
    })));
  return el;
}

/**
 * Filter chips (toggle buttons with aria-pressed). Single (default) or multiple selection.
 * @param {object} o
 * @param {string} o.label accessible name of the group
 * @param {Array<{value: string, label: string, icon?: string, lead?: Node, count?: number}>} o.options
 * @param {string|string[]} [o.value]
 * @param {boolean} [o.multiple]
 * @param {boolean} [o.scroll] one horizontally scrolling row (phones)
 * @param {(value: string|string[]) => void} [o.onChange]
 */
export function filterChips(o) {
  let value = o.multiple ? [...(o.value ?? [])] : o.value ?? null;
  const buttons = o.options.map((opt) => h('button', {
    type: 'button', class: 'ui-chip is-filter', 'aria-pressed': String(o.multiple ? value.includes(opt.value) : value === opt.value), dataset: { value: opt.value },
    on: { click: () => {
      if (o.multiple) value = value.includes(opt.value) ? value.filter((v) => v !== opt.value) : [...value, opt.value];
      else value = opt.value;
      sync();
      o.onChange?.(o.multiple ? [...value] : value);
    } },
  }, opt.lead ?? null, opt.icon ? icon(opt.icon) : null, h('span', { text: opt.label }),
  opt.count !== undefined ? h('span', { class: 'ui-chip-count', text: String(opt.count) }) : null));
  const sync = () => buttons.forEach((b) => b.setAttribute('aria-pressed', String(o.multiple ? value.includes(b.dataset.value) : value === b.dataset.value)));
  const el = h('div', { class: ['ui-chips', o.scroll && 'is-scroll', o.class], role: 'group', 'aria-label': o.label }, buttons);
  el.getValue = () => (o.multiple ? [...value] : value);
  el.setValue = (v) => {
    value = o.multiple ? [...(v ?? [])] : v;
    sync();
  };
  return el;
}

/**
 * A static chip (label, e.g. a time window "Mo–Fr 06:00–09:00"); with `onClick`/`href` it is a 44 px button/link.
 * @param {{text: string, icon?: string, tone?: 'accent'|'warn'|'danger'|'ok'|'muted', onClick?: Function, href?: string, label?: string}} o
 */
export function chip(o) {
  const cls = ['ui-chip', o.tone && `is-${o.tone}`, (o.onClick || o.href) && 'is-action', o.class];
  const content = [o.icon ? icon(o.icon) : null, h('span', { text: o.text })];
  if (o.href) return h('a', { class: cls, href: o.href, 'aria-label': o.label }, content);
  if (o.onClick) return h('button', { type: 'button', class: cls, 'aria-label': o.label, on: { click: o.onClick } }, content);
  return h('span', { class: cls }, content);
}

/**
 * Weekday picker: seven toggle buttons (Mo … So in the UI language) plus presets (Mo–Fr, Sa–So, Alle). The value is
 * kept in a hidden input `name` as 'MON,TUE,…' (so the save bar tracks it); `change` bubbles from it.
 * @param {{name: string, label: string, value?: string[], onChange?: (codes: string[]) => void, presets?: boolean}} o
 */
export function weekdayPicker(o) {
  let value = WEEKDAYS.filter((d) => (o.value ?? []).includes(d));
  const hidden = h('input', { type: 'hidden', name: o.name, value: value.join(',') });
  const legendId = uid('wd');
  const days = WEEKDAYS.map((code) => h('button', {
    type: 'button', class: 'ui-chip is-day', dataset: { day: code }, 'aria-pressed': String(value.includes(code)),
    'aria-label': formatWeekday(code, { lang: lang(), width: 'long' }),
    on: { click: () => set(value.includes(code) ? value.filter((d) => d !== code) : [...value, code]) },
  }, formatWeekday(code, { lang: lang(), width: 'short' })));
  const preset = (key, codes) => h('button', { type: 'button', class: 'ui-chip is-preset', on: { click: () => set(codes) } }, tr(key));
  function set(codes) {
    value = WEEKDAYS.filter((d) => codes.includes(d));
    hidden.value = value.join(',');
    days.forEach((b) => b.setAttribute('aria-pressed', String(value.includes(b.dataset.day))));
    hidden.dispatchEvent(new Event('input', { bubbles: true }));
    hidden.dispatchEvent(new Event('change', { bubbles: true }));
    o.onChange?.([...value]);
  }
  hidden.addEventListener('ui-reset', () => {
    value = hidden.value ? hidden.value.split(',') : [];
    days.forEach((b) => b.setAttribute('aria-pressed', String(value.includes(b.dataset.day))));
  });
  const el = h('fieldset', { class: 'ui-weekdays', 'aria-labelledby': legendId },
    h('legend', { class: 'ui-label', id: legendId, text: o.label }),
    h('div', { class: 'ui-weekdays-days' }, days),
    o.presets === false ? null : h('div', { class: 'ui-weekdays-presets' },
      preset('common.weekdays.workdays', WEEKDAYS.slice(0, 5)),
      preset('common.weekdays.weekend', WEEKDAYS.slice(5)),
      preset('common.weekdays.all', WEEKDAYS)),
    hidden);
  el.getValue = () => [...value];
  el.setValue = (codes) => set(codes ?? []);
  el.control = hidden;
  return el;
}
