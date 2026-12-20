// Display components: person marker (same gray/pattern semantics as on the Kindle), device status chip, warning
// chips, battery, empty state, skeleton/loading and error states, danger zone.

import { h, icon } from '../core/dom.js';
import { tr, lang } from './base.js';
import { formatPercent } from '../core/format.js';
import { confirmDialog } from './sheet.js';
import { errorText } from './fields.js';
import { toast } from './toast.js';

// ------------------------------------------------------------------ person marker

/** Marker styles of the server (dev.inkboard.spi.person.PersonMarker.Style, JSON: lower case with '-'). */
export const MARKER_STYLES = ['solid', 'outline', 'striped', 'dotted', 'square', 'diamond', 'square-ring', 'half'];

/** Gray of a marker tone (0 black … 15 white) as the Kindle renders it: round(tone * 255 / 15). */
export function toneColor(tone) {
  const t = Math.max(0, Math.min(15, Math.round(Number(tone) || 0)));
  const v = Math.round((t * 255) / 15);
  const hex = v.toString(16).padStart(2, '0');
  return `#${hex}${hex}${hex}`;
}

/** Text color on a filled marker, as the Kindle chooses it: white on tones 0–7, black on 8–15. */
export function toneText(style, tone) {
  return ['solid', 'square', 'diamond'].includes(style) && Number(tone) <= 7 ? '#ffffff' : '#000000';
}

/**
 * The marker of a person (badge with the short label in the person's gray tone and style), or the household marker
 * for `null`. Decorative by default (the name is shown next to it); `label: true` makes it an image with the name.
 * @param {{name?: string, shortLabel?: string, marker?: {tone: number, style: string}}|null} person
 * @param {{size?: 'sm'|'md'|'lg', label?: boolean}} [o]
 */
export function personMarker(person, o = {}) {
  const size = o.size ?? 'md';
  if (!person) {
    return h('span', { class: ['ui-person', 'is-shared', `is-${size}`], ...(o.label ? { role: 'img', 'aria-label': tr('common.person.shared') } : { 'aria-hidden': 'true' }) },
      icon('house'));
  }
  const marker = person.marker ?? { tone: 8, style: 'outline' };
  const style = MARKER_STYLES.includes(marker.style) ? marker.style : 'solid';
  const el = h('span', {
    class: ['ui-person', `is-${style}`, `is-${size}`],
    style: { '--tone': toneColor(marker.tone), '--tone-text': toneText(style, marker.tone) },
    ...(o.label ? { role: 'img', 'aria-label': person.name ?? person.shortLabel ?? '' } : { 'aria-hidden': 'true' }),
  }, h('span', { class: 'ui-person-label', text: [...String(person.shortLabel ?? '')].slice(0, 3).join('') }));
  return el;
}

// ------------------------------------------------------------------ device status

const STATE_TONE = { ONLINE: 'ok', LATE: 'warn', OFFLINE: 'danger', NEVER_SEEN: 'muted' };
const STATE_KEY = { ONLINE: 'online', LATE: 'late', OFFLINE: 'offline', NEVER_SEEN: 'never' };

/** Normalizes 'online' / 'ONLINE' / 'never_seen' / 'never' to the server's state names. */
export function normalizeState(state) {
  const s = String(state ?? '').toUpperCase().replace(/-/g, '_');
  if (s === 'NEVER') return 'NEVER_SEEN';
  return STATE_KEY[s] ? s : 'NEVER_SEEN';
}

/** Status chip of a device: dot + "Online" / "Spät" / "Offline" / "Nie gesehen". */
export function statusChip(state) {
  const s = normalizeState(state);
  return h('span', { class: ['ui-status', `is-${STATE_TONE[s]}`] },
    h('span', { class: 'ui-dot', 'aria-hidden': 'true' }), h('span', { text: tr(`common.status.${STATE_KEY[s]}`) }));
}

/** Warning chip: 'batteryLow' | 'scriptOutdated' | 'resolutionMismatch'. */
export function warningChip(kind) {
  return h('span', { class: ['ui-status', 'is-warn'] }, icon('exclamation-triangle-fill'), h('span', { text: tr(`common.status.${kind}`) }));
}

/**
 * Battery level with icon: "73 %" (+ charging bolt). Null level -> "–" with "unbekannt" as accessible name.
 * @param {{level?: number|null, charging?: boolean, low?: number}} o low: threshold for the warning style (20)
 */
export function battery(o = {}) {
  const level = o.level === null || o.level === undefined || !Number.isFinite(Number(o.level)) ? null : Math.max(0, Math.min(100, Number(o.level)));
  const low = level !== null && level <= (o.low ?? 20);
  const name = level === null ? 'battery' : o.charging ? 'battery-charging' : level >= 70 ? 'battery-full' : level > (o.low ?? 20) ? 'battery-half' : 'battery-low';
  const text = level === null ? '–' : formatPercent(level, { lang: lang() });
  const label = level === null ? tr('common.battery.unknown') : tr(o.charging ? 'common.battery.charging' : 'common.battery.level', { level: text });
  return h('span', { class: ['ui-battery', low && 'is-low', o.charging && 'is-charging'], role: 'img', 'aria-label': label },
    icon(name), h('span', { 'aria-hidden': 'true', text }));
}

// ------------------------------------------------------------------ states

/**
 * Empty state: what the feature does and one primary action.
 * @param {{icon?: string, title: string, text?: string, action?: {label: string, href?: string, onClick?: Function, icon?: string}}} o
 */
export function emptyState(o) {
  const action = o.action
    ? (o.action.href
      ? h('a', { class: 'ui-btn is-primary', href: o.action.href }, o.action.icon ? icon(o.action.icon) : null, h('span', { text: o.action.label }))
      : h('button', { type: 'button', class: 'ui-btn is-primary', on: { click: o.action.onClick } }, o.action.icon ? icon(o.action.icon) : null, h('span', { text: o.action.label })))
    : null;
  return h('div', { class: 'ui-empty' },
    o.icon ? h('span', { class: 'ui-empty-icon', 'aria-hidden': 'true' }, icon(o.icon)) : null,
    h('h2', { class: 'ui-empty-title', text: o.title }),
    o.text ? h('p', { text: o.text }) : null,
    action);
}

/** Placeholder rows while loading (aria-busy, with a hidden "Wird geladen…" for screen readers). */
export function skeleton(o = {}) {
  const rows = o.rows ?? 3;
  return h('div', { class: 'ui-skeleton', 'aria-busy': 'true' },
    h('span', { class: 'visually-hidden', text: tr('common.loading') }),
    Array.from({ length: rows }, (_, i) => h('div', { class: 'ui-skeleton-row', 'aria-hidden': 'true', dataset: { i } })));
}

/**
 * Error state with "Erneut versuchen". An error of kind `outdated` (a newer release is served, or the modules of the
 * page do not fit together: core/section-css.js sectionLoadFailure) says so and offers "Neu laden" instead: retrying
 * in the same document cannot help, only loading the page again does.
 * @param {{error?: object, message?: string, onRetry?: Function, reload?: Function}} o reload: for tests (default
 *        location.reload)
 */
export function errorState(o = {}) {
  if (o.error?.kind === 'outdated') {
    const reload = o.reload ?? (() => globalThis.location?.reload());
    return h('div', { class: 'ui-error-state is-outdated', role: 'alert' },
      icon('arrow-repeat'),
      h('p', { text: o.message ?? tr('error.outdated') }),
      h('button', { type: 'button', class: 'ui-btn is-primary', dataset: { action: 'reload' }, on: { click: () => reload() } }, icon('arrow-clockwise'), h('span', { text: tr('common.update.reload') })));
  }
  return h('div', { class: 'ui-error-state', role: 'alert' },
    icon('exclamation-triangle-fill'),
    h('p', { text: o.message ?? errorText(o.error) }),
    o.onRetry ? h('button', { type: 'button', class: 'ui-btn is-secondary', on: { click: o.onRetry } }, icon('arrow-clockwise'), h('span', { text: tr('common.retry') })) : null);
}

/**
 * Loads data into a container: skeleton while waiting, error state with retry on failure, `render(data)` on success.
 * Ignores the result when `signal` was aborted (the user navigated away).
 */
export async function loadInto(container, load, render, o = {}) {
  container.replaceChildren(skeleton({ rows: o.rows }));
  try {
    const data = await load();
    if (o.signal?.aborted) return;
    container.replaceChildren();
    await render(data);
  } catch (err) {
    if (o.signal?.aborted || err?.name === 'AbortError') return;
    if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') return;
    if (!err?.kind) console.error(err);
    container.replaceChildren(errorState({ error: err, onRetry: () => loadInto(container, load, render, o) }));
  }
}

// ------------------------------------------------------------------ danger zone

/**
 * "Gefahrenzone": destructive actions at the end of a detail page, each behind a confirm dialog that names the
 * consequence.
 * @param {{title?: string, actions: Array<{label: string, description?: string, confirm: {title: string, message: string, confirmLabel: string}, run: Function, icon?: string}>}} o
 */
export function dangerZone(o) {
  return h('section', { class: 'ui-group ui-danger-zone', 'aria-label': o.title ?? tr('common.danger.title') },
    h('div', { class: 'ui-group-head' }, h('h2', { text: o.title ?? tr('common.danger.title') })),
    h('ul', { class: 'ui-list' }, o.actions.map((a) => h('li', {},
      h('button', { type: 'button', class: 'ui-row is-danger-row', on: { click: async (e) => {
        const btn = e.currentTarget;
        if (!(await confirmDialog({ ...a.confirm, danger: true }))) return;
        btn.disabled = true;
        try {
          await a.run();
        } catch (err) {
          if (!err?.kind) console.error(err);
          toast(errorText(err), { kind: 'error' });
        } finally {
          if (btn.isConnected) btn.disabled = false;
        }
      } } },
      h('span', { class: 'ui-lead is-red', 'aria-hidden': 'true' }, icon(a.icon ?? 'trash3')),
      h('span', { class: 'ui-row-main' }, h('span', { class: 'ui-row-title', text: a.label }),
        a.description ? h('span', { class: 'ui-row-sub', text: a.description }) : null))))));
}
