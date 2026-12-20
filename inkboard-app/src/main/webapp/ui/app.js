// Entry point of the admin UI (served at /, index.html): i18n, API client (real server, or the mock with ?mock=1), session (login,
// forced password change, expiry), shell and router. Sections live in ui/sections/ and are loaded on demand.

import { createApi, safeNextPath } from '../lib/api.js';
import { createUiI18n } from './core/i18n.js';
import { createRouter, resolve, matchRoutes, legacyRedirect, nextTarget } from './core/router.js';
import { createShell } from './core/shell.js';
import { createPageContext } from './core/page.js';
import { renderLogin, renderPasswordChange, renderStarting, reloginDialog } from './core/auth.js';
import { renderMore, renderAccount, renderNotFound } from './core/pages.js';
import { configure } from './components/base.js';
import { errorState } from './components/display.js';
import { toast } from './components/toast.js';
import { closeAllSheets, hasDirtySheet } from './components/sheet.js';
import { householdTimeZone } from './core/format.js';
import { SECTIONS, CORE_ROUTES, DEFAULT_ROUTE } from './sections/index.js';
import { h } from './core/dom.js';

const params = new URLSearchParams(location.search);
const MOCK = params.get('mock') === '1';
/**
 * '?next=' of a page outside the shell that sent a signed-out user here (the layout editor: lib/api.js
 * defaultLoginRedirect): after the login it gets the user back. Same-origin paths only (safeNextPath).
 */
const NEXT = nextTarget(location.search, safeNextPath);

/** Leaves for `next` once signed in; true when the page is being left. */
function followNext() {
  if (!NEXT) return false;
  location.replace(NEXT);
  return true;
}
const doc = document;
const authRoot = doc.getElementById('ui-auth');
const shellRoot = doc.getElementById('ui-shell');
const bootRoot = doc.getElementById('ui-boot');

const i18n = createUiI18n({ lang: params.get('lang') ?? undefined });

const app = {
  i18n,
  mock: null,
  api: null,
  router: null,
  shell: null,
  session: null,
  timeZone: undefined,
  now: () => new Date(),
  data: null,
};

/** Debug/test hook (browser checks read readiness, missing keys and the mock from here). */
window.__inkboardUi = {
  app,
  get missingKeys() {
    return i18n.missing;
  },
  /** The context of the page on screen (null in the auth view); browser checks attach probe forms to it. */
  get page() {
    return currentCtx;
  },
};

// ------------------------------------------------------------------ shared data cache

function createDataCache() {
  const cache = new Map();
  const loaders = {
    persons: () => app.api.listPersons(),
    targets: () => app.api.listTargets().then((targets) => {
      // dates and "today" follow the household (the targets' zone), like the Kindle, not the phone's zone
      if (!app.mock) app.timeZone = householdTimeZone(targets);
      return targets;
    }),
  };
  const get = (key, { refresh = false } = {}) => {
    if (refresh || !cache.has(key)) {
      const p = loaders[key]();
      cache.set(key, p);
      p.catch(() => cache.delete(key));
    }
    return cache.get(key);
  };
  return {
    persons: (o) => get('persons', o),
    targets: (o) => get('targets', o),
    invalidate: (key) => (key ? cache.delete(key) : cache.clear()),
  };
}

// ------------------------------------------------------------------ session

let relogin = null;
let shellShown = false;
/** What the auth view shows: 'login' | 'password' | null. */
let authMode = null;

function show(which) {
  bootRoot.hidden = true;
  authRoot.hidden = which !== 'auth';
  shellRoot.hidden = which !== 'shell';
  doc.body.dataset.view = which;
}

async function onUnauthorized() {
  if (!shellShown) {
    // already on the login form: do not render it again (that would clear a half-typed password)
    if (authMode !== 'login') showLogin();
    return;
  }
  if (relogin) return;
  relogin = reloginDialog({
    i18n,
    onLogin: async (password) => {
      const s = await app.api.login('admin', password);
      app.session = s;
      if (s.passwordChangeRequired) showPasswordChange();
    },
    onLogout: () => logout(),
  }).then((r) => {
    relogin = null;
    if (r === 'ok') toast(i18n.t('auth.relogin.done'), { kind: 'success' });
    // closed without a login (e.g. the Android back gesture closes even a non-dismissible dialog): the session is
    // still gone, so the shell must not stay usable; the login view says the session expired
    else if (r === null && shellShown) showLogin(true);
  });
}

function onPasswordChangeRequired() {
  showPasswordChange();
}

/**
 * Leaves the shell for the auth view: stops the router, disposes the current page (its cleanups remove the save bar
 * and stop its timers and pollers), closes open sheets and empties the view.
 */
function leaveShell() {
  shellShown = false;
  if (lineage) lineage.left = true;
  lineage = null;
  app.router?.stop();
  disposePage?.();
  disposePage = null;
  closeAllSheets(doc);
  doc.body.classList.remove('ui-has-savebar');
  for (const bar of doc.querySelectorAll('.ui-savebar')) bar.remove();
  app.shell?.view.replaceChildren();
}

function showLogin(expired = false) {
  leaveShell();
  authMode = 'login';
  doc.body.dataset.ready = '1';
  renderLogin(authRoot, {
    i18n,
    expired,
    onLogin: async (password) => {
      const s = await app.api.login('admin', password);
      app.session = s;
      if (s.passwordChangeRequired) showPasswordChange();
      else if (!followNext()) await showShell();
    },
  });
  show('auth');
  doc.title = `${i18n.t('auth.login.title')} – Inkboard`;
}

function showPasswordChange() {
  leaveShell();
  authMode = 'password';
  doc.body.dataset.ready = '1';
  renderPasswordChange(authRoot, {
    i18n,
    onChange: async (current, next) => {
      app.session = await app.api.request('POST', '/api/admin/password', { body: { currentPassword: current, newPassword: next } });
      if (followNext()) return;
      await showShell();
      toast(i18n.t('auth.password.changed'), { kind: 'success' });
    },
    onLogout: () => logout(),
  });
  show('auth');
  doc.title = `${i18n.t('auth.password.forcedTitle')} – Inkboard`;
}

async function logout() {
  try {
    await app.api.logout();
  } catch {
    /* signed out anyway */
  }
  app.data.invalidate();
  showLogin();
}

// ------------------------------------------------------------------ routing

const cssLoaded = new Map();
function loadSectionCss(id) {
  if (!cssLoaded.has(id)) {
    cssLoaded.set(id, new Promise((resolveCss) => {
      const link = h('link', { rel: 'stylesheet', href: new URL(`./sections/${id}.css`, import.meta.url).pathname, dataset: { sectionCss: id } });
      const done = () => resolveCss();
      link.addEventListener('load', done);
      link.addEventListener('error', () => {
        console.error(`section css ${id} failed to load`);
        done();
      });
      setTimeout(done, 3000);
      doc.head.append(link);
    }));
  }
  return cssLoaded.get(id);
}

let disposePage = null;
let currentCtx = null;
let firstRender = true;
/** Shared by the renders of one page (see createPageContext): a rerender keeps it, going to another page replaces it. */
let lineage = null;

/** The title of a route before its page drew anything (for the app bar of a page that failed to load). */
function routeTitle(route) {
  if (route.kind === 'section') return i18n.t(route.section.titleKey);
  if (route.id === 'more') return i18n.t('nav.tab.more');
  if (route.id === 'account') return i18n.t('account.title');
  return i18n.t('common.notFound.title');
}

async function render(route, { signal, back, scrollY, reload }) {
  disposePage?.();
  disposePage = null;
  // A sheet belongs to the page that opened it: leaving the page (link, Back, edge swipe, Alt+Left) closes it as
  // cancelled, so its onSubmit can never run against the next page. A rerender of the same page keeps it open (a
  // sheet's onSubmit may refresh the page behind it).
  // The re-login dialog is persistent: an expired session cannot be navigated away.
  if (!reload || !lineage) {
    closeAllSheets(doc, { navigation: true });
    if (lineage) lineage.left = true;
    lineage = { left: false, live: null };
  }
  const line = lineage;
  doc.body.dataset.ready = '0';
  doc.body.dataset.route = route.path;
  app.shell.setFocusScreen(false);
  const navKey = route.kind === 'core' ? (route.id === 'account' ? 'settings' : route.id) : route.kind === 'section' ? route.id : null;
  app.shell.setCurrent(navKey);
  const view = app.shell.view;
  view.dataset.section = route.kind === 'section' ? route.id : `core-${route.id}`;
  let page = null;
  try {
    if (route.kind === 'core') {
      page = createPageContext({ app, route, signal, lineage: line });
      if (route.id === 'more') renderMore(page.ctx);
      else if (route.id === 'account') renderAccount(page.ctx, accountActions);
    } else if (route.kind === 'section') {
      await Promise.all([i18n.load(route.id), loadSectionCss(route.id)]);
      const mod = await import(new URL(`./sections/${route.id}.js`, import.meta.url).href);
      if (signal.aborted) return;
      const routes = mod.routes ?? (typeof mod.default === 'function' ? { '': mod.default } : {});
      const m = matchRoutes(routes, route.sub);
      page = createPageContext({ app, route, params: m?.params ?? {}, signal, lineage: line });
      if (!m) renderNotFound(page.ctx);
      else {
        const cleanup = await m.handler(page.ctx);
        if (typeof cleanup === 'function') page.ctx.onCleanup(cleanup);
      }
    } else {
      page = createPageContext({ app, route, signal, lineage: line });
      renderNotFound(page.ctx);
    }
  } catch (err) {
    if (signal.aborted) {
      // includes the AbortError of ctx.page() in a handler that finished after the user had left
      page?.dispose();
      return;
    }
    console.error(err);
    page ??= createPageContext({ app, route, signal, lineage: line });
    // the app bar and the document title name the page that failed (not the page before), with its default back link
    const body = page.ctx.page({ title: routeTitle(route) });
    body.append(errorState({ error: err, onRetry: () => app.router.rerender() }));
  }
  if (signal.aborted) {
    page?.dispose();
    return;
  }
  disposePage = () => {
    currentCtx = null;
    page?.dispose();
  };
  currentCtx = page?.ctx ?? null;
  line.live = currentCtx;
  app.shell.observeTitle();
  if (back && scrollY) window.scrollTo(0, scrollY);
  else window.scrollTo(0, 0);
  if (!firstRender) view.querySelector('h1')?.focus({ preventScroll: true });
  firstRender = false;
  doc.body.dataset.ready = '1';
  view.dispatchEvent(new CustomEvent('ui-rendered', { bubbles: true, detail: { path: route.path } }));
}

const accountActions = {
  async setLanguage(l) {
    await i18n.setLang(l);
    await app.router.rerender();
  },
  async changePassword(current, next) {
    app.session = await app.api.request('POST', '/api/admin/password', { body: { currentPassword: current, newPassword: next } });
  },
  logout,
};

async function showShell() {
  authMode = null;
  app.shell ??= createShell({ t: i18n.t });
  if (!app.mock) {
    // the household's time zone before the first page renders; bounded, the browser's zone is the fallback
    await Promise.race([app.data.targets().catch(() => null), new Promise((r) => setTimeout(r, 1500))]);
  }
  if (!app.router) {
    app.router = createRouter({
      resolve: (hash) => resolve(hash, { sections: SECTIONS, core: CORE_ROUTES, fallback: DEFAULT_ROUTE }),
      render,
      // bookmarks and home-screen clips of the old admin app (#/targets, #/status, #/meals/<week>, …)
      redirect: (hash) => legacyRedirect(hash, SECTIONS),
      // a sheet with typed input counts as unsaved changes: Back / the edge swipe asks before it drops them
      blocked: () => hasDirtySheet(doc),
      confirmLeave: async () => {
        const { confirmDialog } = await import('./components/sheet.js');
        return confirmDialog({ title: i18n.t('common.unsaved.title'), message: i18n.t('common.unsaved.message'), confirmLabel: i18n.t('common.unsaved.discard'), cancelLabel: i18n.t('common.unsaved.stay') });
      },
    });
  }
  shellShown = true;
  show('shell');
  if (!location.hash || location.hash === '#' || location.hash === '#/') history.replaceState(history.state, '', `#/${DEFAULT_ROUTE}`);
  await app.router.start();
}

// ------------------------------------------------------------------ boot

async function boot() {
  await i18n.load('common');
  i18n.apply(doc);
  configure({ i18n, now: () => app.now() });
  if (MOCK) {
    let createUiMock;
    try {
      ({ createUiMock } = await import('./core/mock.js'));
    } catch {
      // the production WAR does not ship the mock (inkboard.war.excludes in inkboard-app/pom.xml)
      authRoot.replaceChildren(h('div', { class: 'ui-auth-card', role: 'alert' }, h('p', { text: i18n.t('common.mockUnavailable') })));
      show('auth');
      doc.body.dataset.ready = '1';
      return;
    }
    app.mock = await createUiMock({ params });
    app.now = app.mock.now;
    app.timeZone = app.mock.timeZone;
  }
  app.api = createApi({
    fetch: app.mock ? app.mock.fetch : undefined,
    acceptLanguage: () => i18n.lang,
    onUnauthorized,
    onPasswordChangeRequired,
  });
  app.data = createDataCache();
  // offline shell and updates: only in a secure context (HTTPS behind a proxy, localhost); over plain HTTP on the LAN
  // registerServiceWorker returns without doing anything
  if (!app.mock) {
    import('../pwa/install.js').then(({ registerServiceWorker }) => registerServiceWorker('/sw.js', '/', {
      onUpdateAvailable: (apply) => toast(i18n.t('common.update.available'), { action: { label: i18n.t('common.update.reload'), run: apply } }),
    })).catch(() => {});
  }
  doc.getElementById('ui-skip').addEventListener('click', () => doc.getElementById('ui-main').focus());
  i18n.onChange(() => i18n.apply(doc));

  let session;
  try {
    session = await app.api.session();
  } catch (err) {
    renderStarting(authRoot, { i18n, err, onRetry: () => location.reload() });
    show('auth');
    doc.body.dataset.ready = '1';
    if (['starting', 'database_unavailable', 'database_timeout', 'network', 'server'].includes(err?.kind)) setTimeout(() => location.reload(), 5000);
    return;
  }
  app.session = session;
  if (!session.authenticated) showLogin();
  else if (session.passwordChangeRequired) showPasswordChange();
  else if (!followNext()) await showShell();
}

boot().catch((e) => {
  console.error(e);
  doc.body.dataset.ready = 'error';
});
