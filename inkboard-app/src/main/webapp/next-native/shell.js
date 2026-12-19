// Shared app shell of the "Native" prototype: sidebar / icon rail (>= 768 px) and bottom tab bar (< 768 px).
// Used by index.html (the admin app) and editor.html (the layout editor as a focus screen), so both look like one app.

import { html, icon, setHtml } from './ui.js';

/** The information architecture of docs/ui-refresh/AUDIT.md §5. `key` is the route id used for aria-current. */
export const NAV = [
  { group: null, items: [{ key: 'start', icon: 'house', label: 'nx.nav.start', href: '#/start' }] },
  { group: 'nx.group.content', items: [
    { key: 'meals', icon: 'cup-hot', label: 'nav.meals', href: '#/meals' },
    { key: 'todos', icon: 'check2-square', label: 'nav.todos', href: '#/todos' },
    { key: 'photos', icon: 'images', label: 'nx.nav.photos', href: '#/photos' },
    { key: 'messages', icon: 'chat-heart', label: 'nav.messages', href: '#/messages' },
    { key: 'calendars', icon: 'calendar3', label: 'nav.calendars', href: '#/calendars' },
  ] },
  { group: 'nx.group.display', items: [
    { key: 'devices', icon: 'tablet', label: 'nav.targets', href: '#/devices' },
    { key: 'editor', icon: 'columns-gap', label: 'nav.editor', href: 'editor.html?mock=1', page: true },
  ] },
  { group: 'nx.group.household', items: [
    { key: 'persons', icon: 'people', label: 'nav.persons', href: '#/persons' },
    { key: 'waste', icon: 'recycle', label: 'nx.nav.waste', href: '#/waste' },
    { key: 'transit', icon: 'bus-front', label: 'nav.transit', href: '#/transit' },
    { key: 'weather', icon: 'cloud-sun', label: 'nav.weather', href: '#/weather' },
    { key: 'wifi', icon: 'wifi', label: 'nx.nav.wifi', href: '#/wifi' },
  ] },
  { group: null, items: [{ key: 'settings', icon: 'gear', label: 'nav.settings', href: '#/settings' }] },
];

export const TABS = [
  { key: 'start', icon: 'house', label: 'nx.tab.start', href: '#/start' },
  { key: 'meals', icon: 'cup-hot', label: 'nx.tab.meals', href: '#/meals' },
  { key: 'todos', icon: 'check2-square', label: 'nx.tab.todos', href: '#/todos' },
  { key: 'devices', icon: 'tablet', label: 'nx.tab.devices', href: '#/devices' },
  { key: 'more', icon: 'grid', label: 'nx.tab.more', href: '#/more' },
];

const RAIL_KEY = 'inkboard.next.rail';

/**
 * Renders the sidebar and the tab bar.
 * @param {object} o
 * @param {Function} o.t i18n
 * @param {string} o.current route key (e.g. 'devices')
 * @param {string} [o.prefix] '' in index.html, 'index.html' in editor.html
 * @param {boolean} [o.forceRail] start as icon rail on desktop (editor)
 */
export function renderShell({ t, current, prefix = '', forceRail = false }) {
  const sidebar = document.querySelector('.nx-sidebar');
  const tabbar = document.querySelector('.nx-tabbar');
  const href = (it) => (it.page ? it.href : prefix + it.href);
  const cur = (k) => (k === current ? raw('aria-current="page"') : '');
  setHtml(sidebar, html`
    <a class="nx-brand" href="${prefix}#/start"><img src="../pwa/icons/icon.svg" alt="" width="32" height="32"><span>Inkboard</span></a>
    ${NAV.map((g) => html`
      ${g.group ? html`<div class="nx-side-group">${t(g.group)}</div>` : ''}
      ${g.items.map((it) => html`<a class="nx-side-link" href="${href(it)}" ${cur(it.key)} title="${t(it.label)}">${icon(it.icon)}<span class="nx-label">${t(it.label)}</span></a>`)}`)}
    <button type="button" class="btn nx-side-link nx-side-toggle" aria-pressed="false">${icon('layout-sidebar')}<span class="nx-label">${t('nx.nav.collapse')}</span></button>`);
  const moreKeys = new Set(NAV.flatMap((g) => g.items.map((i) => i.key)).filter((k) => !TABS.some((tb) => tb.key === k)));
  const tabCur = TABS.some((tb) => tb.key === current) ? current : moreKeys.has(current) || current === 'more' ? 'more' : '';
  if (tabbar) setHtml(tabbar, html`${TABS.map((it) => html`<a class="nx-tab" href="${prefix + it.href}" ${it.key === tabCur ? raw('aria-current="page"') : ''}>${icon(it.icon)}<span>${t(it.label)}</span></a>`)}`);

  let rail = forceRail;
  try {
    const s = localStorage.getItem(RAIL_KEY);
    if (!forceRail && s !== null) rail = s === '1';
  } catch {
    /* private mode */
  }
  const toggle = sidebar.querySelector('.nx-side-toggle');
  const apply = () => {
    document.body.classList.toggle('nx-rail', rail);
    toggle.setAttribute('aria-pressed', String(rail));
    toggle.title = t(rail ? 'nx.nav.expand' : 'nx.nav.collapse');
    toggle.setAttribute('aria-label', toggle.title);
  };
  toggle.addEventListener('click', () => {
    rail = !rail;
    try {
      if (!forceRail) localStorage.setItem(RAIL_KEY, rail ? '1' : '0');
    } catch {
      /* ignore */
    }
    apply();
  });
  apply();
}

function raw(s) {
  return html([s]);
}
