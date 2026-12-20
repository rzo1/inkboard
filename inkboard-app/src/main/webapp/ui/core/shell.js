// The app shell: sidebar (>= 1024 px, collapsible to an icon rail), icon rail (768–1023 px), bottom tab bar
// (< 768 px) and the top app bar (back link, small title that appears when the large title scrolls away, actions).
// Everything is generated from the section registry (ui/sections/index.js).

import { h, icon, replace, LOGO } from './dom.js';
import { GROUPS, SECTIONS, TABS } from '../sections/index.js';

const RAIL_KEY = 'inkboard.ui.rail';
const PHONE = '(max-width: 767.98px)';

/** Href of a route. */
export const routeHref = (route) => `#/${route}`;

/**
 * Which tab is current for a nav key: a tab section itself, 'more' for every other section and core page except
 * the account page (which belongs to Einstellungen, reached through Mehr).
 */
export function currentTab(navKey) {
  if (TABS.some((t) => t.id === navKey)) return navKey;
  return navKey ? 'more' : null;
}

/**
 * @param {object} o
 * @param {(key: string, params?: object) => string} o.t
 * @param {Document} [o.document]
 */
export function createShell(o) {
  const doc = o.document ?? document;
  const t = o.t;
  const sidebar = doc.getElementById('ui-sidebar');
  const tabbar = doc.getElementById('ui-tabbar');
  const appbar = doc.getElementById('ui-appbar');
  const view = doc.getElementById('ui-view');
  let navKey = null;
  let barConfig = null;
  let titleObserver = null;
  let rail = false;
  try {
    rail = localStorage.getItem(RAIL_KEY) === '1';
  } catch {
    rail = false;
  }

  function navLink(s) {
    return h('a', { class: 'ui-side-link', href: routeHref(s.route), 'aria-current': s.id === navKey ? 'page' : undefined, title: t(s.titleKey), dataset: { nav: s.id } },
      icon(s.icon), h('span', { class: 'ui-side-label', text: t(s.titleKey) }));
  }

  function renderNav() {
    sidebar.setAttribute('aria-label', t('nav.label'));
    const groups = GROUPS.map((g) => {
      const items = SECTIONS.filter((s) => s.group === g.id);
      return h('div', { class: ['ui-side-group', `is-${g.id}`] },
        g.titleKey ? h('div', { class: 'ui-side-heading', text: t(g.titleKey) }) : null,
        items.map(navLink));
    });
    // the label names the action it performs next (expand / collapse); no aria-pressed on top of that, or a screen
    // reader announces "ausklappen, gedrückt" (verification round 2)
    const toggle = h('button', { type: 'button', class: 'ui-side-link ui-side-toggle',
      'aria-label': t(rail ? 'nav.expand' : 'nav.collapse'), title: t(rail ? 'nav.expand' : 'nav.collapse'),
      on: { click: () => setRail(!rail) } },
    icon(rail ? 'layout-sidebar' : 'layout-sidebar-inset'), h('span', { class: 'ui-side-label', text: t(rail ? 'nav.expand' : 'nav.collapse') }));
    replace(sidebar,
      h('a', { class: 'ui-brand', href: routeHref('start'), 'aria-label': t('nav.home') },
        h('img', { src: LOGO, alt: '', width: 32, height: 32 }), h('span', { class: 'ui-brand-name', text: 'Inkboard' })),
      h('div', { class: 'ui-side-scroll' }, groups),
      toggle);

    tabbar.setAttribute('aria-label', t('nav.tabs'));
    const tab = currentTab(navKey);
    replace(tabbar, TABS.map((tb) => h('a', { class: 'ui-tab', href: routeHref(tb.route), 'aria-current': tb.id === tab ? 'page' : undefined, dataset: { tab: tb.id } },
      icon(tb.icon), h('span', { class: 'ui-tab-label', text: t(tb.labelKey) }))));
  }

  function setRail(on) {
    rail = on;
    try {
      localStorage.setItem(RAIL_KEY, on ? '1' : '0');
    } catch {
      /* private mode */
    }
    doc.body.classList.toggle('ui-rail', rail);
    renderNav();
    sidebar.querySelector('.ui-side-toggle')?.focus();
  }

  /**
   * The app bar of the current page.
   * @param {{title: string, back?: {href: string, label: string, onClick?: Function}|null, actions?: Node[], large?: boolean}} c
   */
  function setBar(c) {
    barConfig = c;
    const start = appbar.querySelector('.ui-appbar-start');
    const end = appbar.querySelector('.ui-appbar-end');
    const title = appbar.querySelector('.ui-appbar-title');
    replace(start, c.back ? h('a', { class: 'ui-back', href: c.back.href, on: c.back.onClick ? { click: c.back.onClick } : undefined },
      icon('chevron-left'), h('span', { class: 'ui-back-label', text: c.back.label })) : null);
    replace(end, ...(c.actions ?? []));
    title.textContent = c.title;
    const minimal = !c.back && !(c.actions && c.actions.length);
    appbar.classList.toggle('is-minimal', minimal);
    appbar.classList.toggle('no-large', c.large === false);
    doc.body.classList.toggle('ui-bar-minimal', minimal && c.large !== false);
    doc.title = c.title ? `${c.title} – Inkboard` : 'Inkboard';
  }

  /** Shows the small title in the app bar once the page's large title (h1) scrolled under the bar. */
  function observeTitle() {
    titleObserver?.disconnect();
    appbar.classList.remove('is-scrolled');
    const h1 = view.querySelector('.ui-large-title');
    if (!h1 || typeof IntersectionObserver === 'undefined') return;
    const top = appbar.getBoundingClientRect().height || 52;
    titleObserver = new IntersectionObserver(([e]) => appbar.classList.toggle('is-scrolled', !e.isIntersecting && e.boundingClientRect.top < top),
      { rootMargin: `-${Math.round(top)}px 0px 0px 0px`, threshold: 0 });
    titleObserver.observe(h1);
  }

  const phone = typeof matchMedia === 'function' ? matchMedia(PHONE) : null;
  const listeners = new Set();
  phone?.addEventListener?.('change', () => listeners.forEach((fn) => fn()));

  doc.body.classList.toggle('ui-rail', rail);

  return {
    view,
    appbar,
    /** Marks the current nav item and re-renders sidebar and tab bar (also after a language switch). */
    setCurrent(key) {
      navKey = key;
      renderNav();
    },
    setBar,
    get bar() {
      return barConfig;
    },
    observeTitle,
    /** True on phone widths. */
    isPhone: () => Boolean(phone?.matches),
    /** Called when the phone/tablet breakpoint flips (the default back link differs). */
    onLayoutChange(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
    /** A focus screen hides the tab bar (e.g. a full-screen editor on phones). */
    setFocusScreen(on) {
      doc.body.classList.toggle('ui-focus-screen', !!on);
    },
  };
}
