// Section "Layout-Editor" (editor): the entry point of the layout editor inside the admin UI. Per device it lists
// "Layout bearbeiten", every page (straight into the editor on that page) and "Zeitplan" (the editor's schedule
// tab). The editor itself stays its own document at /editor/ (gridstack, its DOM and behaviour unchanged; it gets
// the Inkboard chrome through ui/tokens.css, ui/chrome.css and editor/chrome-nav.js), see ui/README.md
// "The layout editor". Links carry the visit's mock/theme/lang flags, so ?mock=1 stays in mock mode.
import { h, group, list, emptyState, loadInto } from '../components/index.js';

/** URL flags of /ui/ that the editor understands as well. */
const CARRIED = ['mock', 'theme', 'lang'];

/**
 * Link from /ui/ into the layout editor.
 * @param {string} targetId
 * @param {{page?: string, tab?: 'playlist'}} [o] open that page, or the schedule tab
 * @param {string} [search] location.search of /ui/ (its mock/theme/lang flags are carried over)
 */
export function editorHref(targetId, o = {}, search = '') {
  const from = new URLSearchParams(search);
  const q = new URLSearchParams();
  for (const k of CARRIED) if (from.get(k)) q.set(k, from.get(k));
  if (targetId) q.set('target', targetId);
  if (o.page) q.set('page', o.page);
  if (o.tab === 'playlist') q.set('tab', 'playlist');
  const s = q.toString();
  return `../editor/${s ? `?${s}` : ''}`;
}

/** Second line of a page row: widget count, "aus" for a page that is switched off in the schedule. */
export function pageSub(ctx, page) {
  const parts = [];
  if (Number.isFinite(page.widgetCount)) parts.push(ctx.tn('editor.widgets', page.widgetCount));
  if (page.enabled === false) parts.push(ctx.t('editor.pageOff'));
  return parts.join(' · ');
}

/** The rows of one device: open the editor, its pages, the schedule. `pages` null = could not be loaded. */
export function deviceRows(ctx, target, pages, search = '') {
  const rows = [{
    title: ctx.t('editor.open'),
    sub: pages
      ? `${ctx.tn('editor.pages', pages.length)} · ${target.width}×${target.height}`
      : ctx.t('editor.pagesFailed'),
    icon: { name: 'columns-gap', tone: 'orange' },
    href: editorHref(target.id, {}, search),
    attrs: { dataset: { editorOpen: target.id }, 'aria-label': ctx.t('editor.openAria', { device: target.name }) },
  }];
  for (const p of pages ?? []) {
    rows.push({
      title: p.name || ctx.t('editor.unnamed'),
      sub: pageSub(ctx, p),
      icon: { name: 'window', tone: p.enabled === false ? 'gray' : 'accent' },
      href: editorHref(target.id, { page: p.id }, search),
      attrs: { dataset: { editorPage: p.id }, 'aria-label': ctx.t('editor.pageAria', { page: p.name || ctx.t('editor.unnamed'), device: target.name }) },
    });
  }
  rows.push({
    title: ctx.t('editor.schedule'),
    sub: ctx.t('editor.scheduleSub'),
    icon: { name: 'calendar-week', tone: 'blue' },
    href: editorHref(target.id, { tab: 'playlist' }, search),
    attrs: { dataset: { editorSchedule: target.id }, 'aria-label': ctx.t('editor.scheduleAria', { device: target.name }) },
  });
  return rows;
}

/** Targets with their pages (a target whose pages fail to load still shows, without pages). */
export async function loadDevices(ctx) {
  const targets = await ctx.data.targets();
  return Promise.all(targets.map(async (target) => {
    try {
      return { target, pages: await ctx.api.listPages(target.id) };
    } catch (err) {
      if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') throw err;
      return { target, pages: null };
    }
  }));
}

const search = () => (typeof location !== 'undefined' ? location.search : '');

export const routes = {
  '': async (ctx) => {
    const body = ctx.page({ title: ctx.t('nav.editor'), subtitle: ctx.t('editor.intro') });
    await loadInto(body, () => loadDevices(ctx), (devices) => {
      if (!devices.length) {
        body.append(emptyState({
          icon: 'tablet',
          title: ctx.t('editor.empty.title'),
          text: ctx.t('editor.empty.text'),
          action: { label: ctx.t('editor.empty.action'), href: ctx.href('devices'), icon: 'plus-lg' },
        }));
        return;
      }
      for (const { target, pages } of devices) {
        body.append(group({
          title: target.name,
          class: 'editor-device',
          action: { label: ctx.t('editor.deviceLink'), href: ctx.href('devices', target.id) },
          children: list(deviceRows(ctx, target, pages, search()), { lead: true }),
        }));
      }
      body.append(h('p', { class: 'editor-hint', text: ctx.t('editor.hint') }));
    }, { signal: ctx.signal, rows: 4 });
  },
};
