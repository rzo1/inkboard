// The page context handed to every route handler (sections and core pages). See ui/README.md "Page context".

import { h, icon } from './dom.js';
import * as fmt from './format.js';
import { buildHash, parentHash } from './router.js';
import { sectionById } from '../sections/index.js';
import { errorText } from '../components/fields.js';
import { toast } from '../components/toast.js';

/**
 * @param {object} o
 * @param {object} o.app app services: {i18n, api, mock, router, shell, data, session, now, timeZone}
 * @param {object} o.route resolved route ({kind, id, section, sub, path, query})
 * @param {object} [o.params] params of the matched pattern
 * @param {AbortSignal} o.signal aborted when this render is over (the user navigated away, or the page was rendered again)
 * @param {{left: boolean, live: object|null}} [o.lineage] shared by all renders of the same page (the same hash rendered
 *        again by rerender()): `left` turns true once the user goes to another page, `live` is the context on screen.
 *        Without it the context counts as left as soon as its signal is aborted.
 */
export function createPageContext({ app, route, params = {}, signal, lineage }) {
  const { i18n, router, shell } = app;
  const cleanups = [];
  const section = route.section ?? null;
  const view = shell.view;

  const t = (key, p) => i18n.t(key, p);
  const fmtOpts = () => ({ lang: i18n.lang, timeZone: app.timeZone });

  /** The default back link: parent path for sub pages; "Mehr" for top-level pages outside the tab bar on phones. */
  function defaultBack() {
    const parent = parentHash(route.path);
    if (parent) {
      const parentSection = section && route.sub.length === 1 ? section : null;
      return { href: parent, label: parentSection ? t(parentSection.titleKey) : t('common.back') };
    }
    const isTab = section ? section.tab : route.id === 'more';
    if (!isTab && shell.isPhone()) return { href: '#/more', label: t('nav.tab.more') };
    return null;
  }

  function backLink(b) {
    if (!b) return null;
    return { ...b, onClick: (e) => {
      if (e.metaKey || e.ctrlKey || e.shiftKey) return;
      e.preventDefault();
      router.back(b.href);
    } };
  }

  function actionNode(a) {
    if (a instanceof Node) return a;
    const cls = ['ui-btn', a.kind ? `is-${a.kind}` : 'is-plain', a.icon && !a.text ? 'is-icon' : null, 'ui-bar-action'];
    const content = [a.icon ? icon(a.icon) : null, a.text ? h('span', { text: a.text }) : null];
    const attrs = { class: cls, 'aria-label': a.text ? undefined : a.label, title: a.label, ...(a.attrs ?? {}) };
    return a.href ? h('a', { ...attrs, href: a.href }, content) : h('button', { ...attrs, type: 'button', on: { click: a.onClick } }, content);
  }

  // Two kinds of "stale": a context whose page was rendered again (rerender of the same hash: a sheet opened by the
  // old render may still be open and save again) keeps working through the live context of the same page; a context
  // whose page the user has left does nothing any more.
  const line = lineage ?? { get left() {
    return signal.aborted;
  }, live: null };
  const left = () => line.left;
  /** The live context of this page when this one was replaced by a rerender (null if this one is live or left). */
  const successor = () => (signal.aborted && !line.left && line.live && line.live !== ctx ? line.live : null);

  /** The error a stale page context throws: the user has left the page, nothing of it may reach the screen. */
  const aborted = () => new DOMException('The page was left', 'AbortError');

  let pageOpts = null;
  function applyBar() {
    if (!pageOpts || signal.aborted) return;
    const back = pageOpts.back === undefined ? defaultBack() : pageOpts.back;
    shell.setBar({ title: pageOpts.title, back: backLink(back), actions: (pageOpts.actions ?? []).map(actionNode), large: pageOpts.large !== false });
  }

  const ctx = {
    /** Section id (or core page id). */
    id: route.id,
    /** The registry entry of the section (null for core pages). */
    section,
    /** Params of the matched route pattern, e.g. {id: 't1'} for ':id'. */
    params,
    /** Sub path segments after the section route. */
    sub: route.sub,
    /** Full path without '#/', e.g. 'devices/t1'. */
    path: route.path,
    /** Query of the hash ('#/meals?week=2026-W51'). */
    query: route.query,
    /** The content element (the page renders into it; page() fills it). */
    view,
    /** Aborted when the user leaves the page: pass it to fetches, check it after awaits. */
    signal,
    i18n,
    t,
    tn: (key, n, p) => i18n.tn(key, n, p),
    get lang() {
      return i18n.lang;
    },
    api: app.api,
    /** The mock backend in ?mock=1, else null. */
    mock: app.mock,
    /** Current time (fixed in mock mode). */
    now: () => app.now(),
    /** IANA time zone used for display: the household's (the zone of most targets); the browser's if no target has one. */
    get timeZone() {
      return app.timeZone;
    },
    session: app.session,
    /** Cached shared data: persons(), targets(); invalidate('persons'). */
    data: app.data,
    /** Formatting in the UI language (Intl, never ISO). */
    fmt: {
      date: (v, style = 'short') => fmt.formatDate(v, { ...fmtOpts(), style }),
      time: (v) => fmt.formatTime(v, fmtOpts()),
      dateTime: (v) => fmt.formatDateTime(v, fmtOpts()),
      relative: (v) => fmt.formatRelative(v, app.now(), fmtOpts()),
      weekday: (code, width = 'short') => fmt.formatWeekday(code, { lang: i18n.lang, width }),
      weekdays: (codes) => fmt.formatWeekdays(codes, { lang: i18n.lang, everyDay: t('common.weekdays.daily') }),
      number: (v, options) => fmt.formatNumber(v, { lang: i18n.lang, options }),
      percent: (v) => fmt.formatPercent(v, { lang: i18n.lang }),
      today: () => fmt.isoDay(app.now(), app.timeZone),
    },

    /**
     * Starts the page: sets the app bar and renders the large title. Returns the body element to fill.
     * @param {object} p
     * @param {string} p.title page title (h1; the app bar shows it once the large title scrolled away)
     * @param {string} [p.subtitle] muted line under the title
     * @param {string} [p.eyebrow] muted line above the title (e.g. a greeting)
     * @param {{href: string, label: string}|null} [p.back] undefined = default (parent / "Mehr" on phones), null = none
     * @param {Array<object|Node>} [p.actions] app bar actions: {icon, label, href|onClick, text?, kind?} or nodes
     * @param {boolean} [p.large] false: no large title, the app bar shows the title (forms, sheets-as-pages)
     * @throws {DOMException} AbortError when the user has already left the page (ctx.signal aborted): a handler that
     *         awaited something first cannot draw over the next page. The router ignores this error.
     */
    page(p) {
      if (signal.aborted) throw aborted();
      pageOpts = p;
      applyBar();
      const h1 = h('h1', { class: ['ui-large-title', p.large === false && 'visually-hidden'], tabindex: '-1', text: p.title });
      const body = h('div', { class: 'ui-page-body' });
      view.replaceChildren(
        h('header', { class: ['ui-page-head', p.large === false && 'is-compact'] },
          p.eyebrow ? h('p', { class: 'ui-eyebrow', text: p.eyebrow }) : null,
          h1,
          p.subtitle ? h('p', { class: 'ui-subtitle', text: p.subtitle }) : null),
        body);
      return body;
    },
    /** Changes the title after page() (e.g. once the data is loaded). */
    setTitle(title) {
      if (signal.aborted) {
        // a sheet of the previous render of this page: the title belongs to the live render; a late load of a page
        // the user has left: the app bar belongs to the next page
        successor()?.setTitle(title);
        return;
      }
      if (pageOpts) pageOpts.title = title;
      applyBar();
      const h1 = view.querySelector('.ui-large-title');
      if (h1) h1.textContent = title;
    },

    /** Href of a section (by id) plus sub segments: href('devices', 't1') -> '#/devices/t1'. */
    href(id, ...sub) {
      const s = sectionById(id);
      return buildHash([s ? s.route : id, ...sub]);
    },
    // The navigation helpers of a page the user has left do nothing: a late save handler must not pull the user back
    // to its page or redraw the page that is on screen now. After a rerender of the same page they keep working (a
    // sheet that stays open across the refresh saves again and refreshes again).
    /** Navigates (asks the leave guards, also for the hash that is on screen). No-op once the page was left. */
    go: (hash) => (left() ? Promise.resolve() : router.navigate(hash)),
    /** Goes back to `hash` (history.back() when it is the previous page). No-op once the page was left. */
    back: (hash) => (left() ? Promise.resolve() : router.back(hash)),
    /** Renders the current route again (no guards; open sheets stay). No-op once the page was left. */
    rerender: () => (left() ? Promise.resolve() : router.rerender()),
    /** Registers a leave guard: () => true when leaving needs a confirmation. saveBar() does this itself. */
    guard: (fn) => (left() ? () => false : router.guards.add(fn)),
    /**
     * The context of this page that is on screen now: this one, or after rerender() the new one (its view, signal and
     * page body are current). null once the user has left the page. For sheets that stay open across a refresh.
     */
    current: () => (left() ? null : signal.aborted ? successor() : ctx),
    /** Runs when the page goes (navigation, re-render). */
    onCleanup: (fn) => cleanups.push(fn),
    /** Shows an error as a toast (ignores 401/403-password, which the shell handles). */
    handleError(err) {
      if (err?.name === 'AbortError' || left()) return;
      if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') return;
      if (!err?.kind) console.error(err);
      toast(errorText(err), { kind: 'error' });
    },
  };

  const offLayout = shell.onLayoutChange(applyBar);
  cleanups.push(offLayout);

  return {
    ctx,
    /** Runs the cleanups (in reverse order). */
    dispose() {
      while (cleanups.length) {
        const fn = cleanups.pop();
        try {
          fn();
        } catch (e) {
          console.error(e);
        }
      }
    },
  };
}
