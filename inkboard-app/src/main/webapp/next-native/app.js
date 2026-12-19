// Inkboard admin UI refresh, prototype "Native" (docs/ui-refresh/native/NOTES.md).
// App shell + hash router + start page, More, Settings. Runs on the existing API client (lib/api.js) against the
// in-memory mock (editor/mock-api.js, wrapped by mock-extra.js). Not wired to the real server.

import { createApi } from '../lib/api.js';
import { createI18n } from '../lib/i18n.js';
import { createNativeMock, demoNow } from './mock-extra.js';
import { renderShell, NAV } from './shell.js';
import { html, icon, setHtml, toast, raw, fmtDate, fmtAgo, addDays } from './ui.js';
import { openMealSheet, renderMeals } from './screens/meals.js';
import { renderTodos, todoRow, wireTodoRows, quickAddTodo } from './screens/todos.js';
import { renderPhotos, renderPhotoDetail } from './screens/photos.js';
import { renderWaste, renderWasteSub, wasteLabel, wasteIcon } from './screens/waste.js';
import { renderDevices, renderDevice, statusChip, batteryIcon } from './screens/devices.js';

const params = new URLSearchParams(location.search);
const i18n = createI18n({ baseUrl: new URL('./messages', import.meta.url).href });
const t = i18n.t;

/** The existing message files (i18n/<lang>.json of the current shell) plus the prototype's own keys. */
async function loadLang(lang) {
  const [base, own] = await Promise.all([
    fetch(new URL(`../i18n/${lang}.json`, import.meta.url), { cache: 'no-cache' }).then((r) => r.json()),
    fetch(new URL(`./messages/${lang}.json`, import.meta.url), { cache: 'no-cache' }).then((r) => r.json()),
  ]);
  i18n.addBundle(lang, { ...base, ...own });
}

const now = demoNow();
const mock = createNativeMock({ now, fresh: params.get('fresh') === '1' });
const api = createApi({ fetch: mock.fetch, acceptLanguage: () => i18n.lang });
const x = (method, path, o = {}) => api.request(method, '/api/admin/x' + path, o);

const view = document.getElementById('view');
const bar = document.querySelector('.nx-appbar');
let cleanup = null;
let guard = null;
let lastHash = location.hash;
let firstRender = true;
let persons = [];
let targets = [];

/** Context handed to every screen. */
function ctx(extra) {
  return {
    view, t, i18n, api, x, now, mock, persons, targets,
    get lang() {
      return i18n.lang;
    },
    go: (hash) => {
      location.hash = hash;
    },
    rerender: () => route(true),
    setGuard: (fn) => {
      guard = fn;
    },
    setBar,
    ...extra,
  };
}

/** App bar: back link (detail pages), small title (shown once the large title scrolls away), actions. */
function setBar({ title, back = null, actions = null, large = true }) {
  setHtml(bar.querySelector('.nx-appbar-start'), back
    ? html`<a class="btn btn-plain nx-back" href="${back.href}">${icon('chevron-left')}<span>${back.label}</span></a>`
    : '');
  bar.querySelector('.nx-appbar-title').textContent = title;
  setHtml(bar.querySelector('.nx-appbar-end'), actions ?? '');
  bar.classList.toggle('no-large', !large);
  document.title = `${title} – Inkboard`;
}

let titleObserver = null;
function observeLargeTitle() {
  titleObserver?.disconnect();
  bar.classList.remove('is-scrolled');
  const h1 = view.querySelector('.nx-large-title');
  if (!h1) return;
  titleObserver = new IntersectionObserver(([e]) => bar.classList.toggle('is-scrolled', !e.isIntersecting),
    { rootMargin: `-${bar.offsetHeight}px 0px 0px 0px`, threshold: 0 });
  titleObserver.observe(h1);
}

// ---------------------------------------------------------------- router

const ROUTES = [
  [/^start$/, 'start', renderStart],
  [/^more$/, 'more', renderMore],
  [/^meals$/, 'meals', renderMeals],
  [/^todos$/, 'todos', renderTodos],
  [/^photos$/, 'photos', renderPhotos],
  [/^photos\/([^/]+)$/, 'photos', renderPhotoDetail],
  [/^waste$/, 'waste', renderWaste],
  [/^waste\/subs\/([^/]+)$/, 'waste', renderWasteSub],
  [/^devices$/, 'devices', renderDevices],
  [/^devices\/([^/]+)$/, 'devices', renderDevice],
  [/^settings$/, 'settings', renderSettings],
  [/^settings\/account$/, 'settings', renderAccount],
  [/^settings\/(.+)$/, 'settings', renderPlaceholder],
  [/^(calendars|messages|persons|transit|weather|wifi)$/, null, renderPlaceholder],
];

function parseHash() {
  const raw0 = location.hash.replace(/^#\/?/, '') || 'start';
  const [path, qs] = raw0.split('?');
  return { path, query: new URLSearchParams(qs || '') };
}

async function route(force = false) {
  if (!force && guard && guard()) {
    const ok = await (await import('./ui.js')).confirmDialog({ t, title: t('nx.leave.title'), message: t('common.unsavedConfirm'), confirmLabel: t('nx.leave.discard') });
    if (!ok) {
      history.replaceState(null, '', lastHash || '#/start');
      return;
    }
  }
  lastHash = location.hash;
  guard = null;
  if (typeof cleanup === 'function') cleanup();
  cleanup = null;
  document.querySelectorAll('.nx-savebar').forEach((b) => b.remove());
  document.body.classList.remove('nx-has-savebar');
  const { path, query } = parseHash();
  let match = null;
  let key = null;
  let fn = renderPlaceholder;
  for (const [re, k, f] of ROUTES) {
    const m = path.match(re);
    if (m) {
      match = m;
      key = k ?? m[1];
      fn = f;
      break;
    }
  }
  if (!match) {
    key = 'start';
    fn = renderStart;
  }
  renderShell({ t, current: key });
  view.dataset.route = path;
  try {
    cleanup = await fn(ctx({ match, query, key }));
  } catch (e) {
    console.error(e);
    setHtml(view, html`<div class="nx-empty">${icon('exclamation-triangle-fill')}<p>${t('nx.error')}</p></div>`);
  }
  i18n.apply(document);
  observeLargeTitle();
  if (!force) {
    window.scrollTo(0, 0);
    if (!firstRender) view.querySelector('h1')?.focus({ preventScroll: true });
  }
  firstRender = false;
  document.body.dataset.ready = '1';
  view.dispatchEvent(new CustomEvent('nx-rendered'));
}

// ---------------------------------------------------------------- start page (S1)

const greeting = (d) => {
  const h = Number(new Intl.DateTimeFormat('en-GB', { timeZone: 'Europe/Berlin', hour: '2-digit', hourCycle: 'h23' }).format(d));
  return h < 11 ? 'nx.start.morning' : h < 18 ? 'nx.start.day' : 'nx.start.evening';
};

async function renderStart(c) {
  const demo = await x('GET', '/demo');
  c.setBar({
    title: t('nx.nav.start'),
    actions: html`<a class="btn btn-plain nx-iconbtn" href="#/settings/account" aria-label="${t('nx.account.title')}">${icon('person-circle')}</a>`,
  });
  if (demo.fresh) {
    setHtml(view, html`
      <h1 class="nx-large-title" tabindex="-1">${t('nx.start.welcome')}</h1>
      <p class="nx-subtitle">${t('nx.start.welcomeSub')}</p>
      <section class="nx-card" aria-labelledby="steps-h">
        <div class="nx-card-head"><h2 id="steps-h">${icon('list-ul')}${t('nx.start.firstSteps')}</h2></div>
        <ol class="nx-steps">
          <li><span><strong>${t('nx.start.step1')}</strong><br><span class="nx-muted nx-small">${t('nx.start.step1Sub')}</span></span></li>
          <li><span><strong>${t('nx.start.step2')}</strong><br><span class="nx-muted nx-small">${t('nx.start.step2Sub')}</span></span></li>
          <li><span><strong>${t('nx.start.step3')}</strong><br><span class="nx-muted nx-small">${t('nx.start.step3Sub')}</span></span></li>
        </ol>
        <a class="btn btn-primary w-100 mt-3" href="#/persons">${icon('plus-lg')}${t('nx.start.step1Action')}</a>
      </section>`);
    return null;
  }
  const today = demo.today;
  const [devices, meals, todos, waste] = await Promise.all([
    x('GET', '/devices'), x('GET', '/meals', { query: { from: today, to: today } }), x('GET', '/todos'), x('GET', '/waste'),
  ]);
  const byId = new Map(targets.map((tg) => [tg.id, tg]));
  const due = todos.filter((td) => !td.done && td.due && td.due <= today).slice(0, 5);
  const next = waste.pickups.filter((p) => p.date >= today);
  const nextDate = next[0]?.date;
  const nextGroup = next.filter((p) => p.date === nextDate);
  const draw = () => setHtml(view, html`
    <p class="nx-subtitle mb-0 mt-2">${t(greeting(now))}</p>
    <h1 class="nx-large-title" tabindex="-1">${fmtDate(i18n.lang, now, { weekday: 'long', day: 'numeric', month: 'long' })}</h1>
    <h2 class="visually-hidden">${t('nav.targets')}</h2>
    <div class="nx-device-strip mt-3">
      ${devices.map((d) => html`<a class="nx-device-card ${d.warnings.length || d.status !== 'ONLINE' ? 'is-warn' : ''}" href="#/devices/${d.id}">
        <span class="nx-dev-name">${icon('tablet')}${byId.get(d.id)?.name ?? d.id}</span>
        <span>${statusChip(t, d)}</span>
        <span class="nx-dev-meta"><span>${batteryIcon(d)} ${d.battery} %</span><span>${icon('clock')} ${fmtAgo(i18n.lang, new Date(d.lastSeen), now)}</span></span>
        ${d.warnings.length ? html`<span class="nx-small fw-semibold">${icon('exclamation-triangle-fill')} ${d.warnings.map((w) => t('status.' + w)).join(' · ')}</span>` : ''}
      </a>`)}
    </div>
    <div class="nx-start-grid">
      <section class="nx-card" data-area="meals" aria-labelledby="meals-h">
        <div class="nx-card-head"><h2 id="meals-h">${icon('cup-hot')}${t('nx.start.meals')}</h2><a href="#/meals" class="nx-small fw-semibold">${t('nx.start.week')}</a></div>
        <ul class="nx-list">${meals.slots.map((s) => {
          const e = meals.entries.find((m) => m.slot === s.id);
          return html`<li><button type="button" class="nx-row" data-slot="${s.id}" aria-label="${t('nx.meal.slot.' + s.id)}: ${e ? e.text : t('nx.meal.add')}">
            <span class="nx-slot-label">${t('nx.meal.slot.' + s.id)}</span>
            <span class="nx-row-main">${e ? html`<span class="nx-row-title">${e.text}</span>` : html`<span class="nx-slot-empty">${icon('plus-lg')} ${t('nx.meal.add')}</span>`}</span>
          </button></li>`;
        })}</ul>
      </section>
      <section class="nx-card" data-area="todos" aria-labelledby="todos-h">
        <div class="nx-card-head"><h2 id="todos-h">${icon('check2-square')}${t('nx.start.todos')}</h2><a href="#/todos" class="nx-small fw-semibold">${t('nx.start.allTodos')}</a></div>
        ${due.length ? html`<ul class="nx-list" id="start-todos">${due.map((td) => todoRow(c, td, today))}</ul>` : html`<p class="nx-muted">${t('nx.todo.noneDue')}</p>`}
        <form class="nx-quickadd" id="start-quick">
          <label class="visually-hidden" for="start-quick-input">${t('nx.todo.quickLabel')}</label>
          <input class="form-control" id="start-quick-input" name="title" autocomplete="off" placeholder="${t('nx.todo.quickPlaceholder')}">
          <button class="btn btn-primary nx-iconbtn" aria-label="${t('nx.todo.add')}">${icon('plus-lg')}</button>
        </form>
      </section>
      <section class="nx-card" data-area="waste" aria-labelledby="waste-h">
        <div class="nx-card-head"><h2 id="waste-h">${icon('recycle')}${t('nx.start.waste')}</h2><a href="#/waste" class="nx-small fw-semibold">${t('nx.start.allDates')}</a></div>
        <ul class="nx-list">${nextGroup.map((p) => html`<li><div class="nx-row">${wasteIcon(p.type)}<span class="nx-row-main"><span class="nx-row-title">${wasteLabel(t, waste.types, p.type)}</span>
          <span class="nx-row-sub">${fmtDate(i18n.lang, new Date(p.date + 'T12:00:00Z'), { weekday: 'long', day: 'numeric', month: 'long' })} · ${relDay(p.date, today)}</span></span></div></li>`)}</ul>
      </section>
      <section data-area="quick" aria-labelledby="quick-h">
        <h2 id="quick-h" class="nx-group-head">${t('nx.start.quick')}</h2>
        <div class="nx-tiles">
          <a class="nx-tile" href="#/photos?upload=1"><span class="nx-lead is-blue">${icon('camera')}</span>${t('nx.start.tilePhotos')}</a>
          <a class="nx-tile" href="#/messages"><span class="nx-lead is-purple">${icon('chat-heart')}</span>${t('nx.start.tileMessage')}</a>
          <a class="nx-tile" href="editor.html?mock=1&amp;target=t1"><span class="nx-lead is-orange">${icon('columns-gap')}</span>${t('nx.start.tileLayout')}</a>
          <button type="button" class="nx-tile" id="tile-copy"><span class="nx-lead is-green">${icon('arrow-clockwise')}</span>${t('nx.meal.copyWeek')}</button>
        </div>
      </section>
    </div>`);
  const relDay = (d, today0) => {
    const diff = Math.round((new Date(d + 'T12:00:00Z') - new Date(today0 + 'T12:00:00Z')) / 86400000);
    return new Intl.RelativeTimeFormat(i18n.lang === 'de' ? 'de-DE' : 'en-GB', { numeric: 'auto' }).format(diff, 'day');
  };
  draw();
  const wire = () => {
    view.querySelectorAll('[data-slot]').forEach((b) => b.addEventListener('click', () => {
      const slot = b.dataset.slot;
      openMealSheet(c, { date: today, slot, slots: meals.slots, entries: meals.entries, suggestions: meals.suggestions, onSaved: async () => {
        Object.assign(meals, await x('GET', '/meals', { query: { from: today, to: today } }));
        draw();
        wire();
      } });
    }));
    const list = view.querySelector('#start-todos');
    if (list) wireTodoRows(c, list, todos, () => {});
    view.querySelector('#start-quick').addEventListener('submit', async (e) => {
      e.preventDefault();
      const input = e.currentTarget.elements.title;
      const td = await quickAddTodo(c, input.value, null, today);
      if (td) {
        input.value = '';
        todos.unshift(td);
        due.unshift(td);
        draw();
        wire();
        view.querySelector('#start-quick-input').focus();
      }
    });
    view.querySelector('#tile-copy').addEventListener('click', async () => {
      const { copyLastWeek } = await import('./screens/meals.js');
      copyLastWeek(c, demo.monday);
    });
  };
  wire();
  return null;
}

// ---------------------------------------------------------------- Mehr (phones) / settings / placeholder

const LEAD = { start: 'is-gray', meals: 'is-orange', todos: 'is-blue', photos: 'is-purple', messages: 'is-red', calendars: 'is-red',
  devices: '', editor: 'is-orange', persons: 'is-blue', waste: 'is-green', transit: 'is-blue', weather: 'is-blue', wifi: 'is-blue', settings: 'is-gray' };

function navList(items, prefix = '') {
  return html`<ul class="nx-list nx-has-lead">${items.map((it) => html`<li><a class="nx-row" href="${it.page ? it.href : prefix + it.href}">
    <span class="nx-lead ${LEAD[it.key] ?? ''}">${icon(it.icon)}</span><span class="nx-row-main nx-row-title">${t(it.label)}</span>${icon('chevron-right', 'nx-chev')}</a></li>`)}</ul>`;
}

function renderMore(c) {
  c.setBar({ title: t('nx.tab.more') });
  setHtml(view, html`<h1 class="nx-large-title" tabindex="-1">${t('nx.tab.more')}</h1>
    ${NAV.filter((g) => g.group).map((g) => html`<section class="nx-group"><h2 class="nx-group-head">${t(g.group)}</h2>${navList(g.items)}</section>`)}
    <section class="nx-group"><h2 class="nx-group-head">${t('nav.settings')}</h2>${navList(SETTINGS)}</section>`);
}

const SETTINGS = [
  { key: 'account', icon: 'person-circle', label: 'nx.account.title', href: '#/settings/account' },
  { key: 'sources', icon: 'database', label: 'nx.settings.sources', href: '#/settings/sources' },
  { key: 'backup', icon: 'download', label: 'status.backup', href: '#/settings/backup' },
  { key: 'advanced', icon: 'sliders', label: 'nx.settings.advanced', href: '#/settings/advanced' },
  { key: 'about', icon: 'info-circle', label: 'nx.settings.about', href: '#/settings/about' },
];

function renderSettings(c) {
  c.setBar({ title: t('nav.settings'), back: matchMedia('(max-width: 767.98px)').matches ? { href: '#/more', label: t('nx.tab.more') } : null });
  setHtml(view, html`<h1 class="nx-large-title" tabindex="-1">${t('nav.settings')}</h1>
    <section class="nx-group">${navList(SETTINGS)}</section>
    <p class="nx-group-foot">${t('nx.settings.foot')}</p>`);
}

function renderAccount(c) {
  c.setBar({ title: t('nx.account.title'), back: { href: '#/settings', label: t('nav.settings') } });
  setHtml(view, html`<h1 class="nx-large-title" tabindex="-1">${t('nx.account.title')}</h1>
    <section class="nx-group" aria-labelledby="lang-h"><h2 class="nx-group-head" id="lang-h">${t('nx.account.language')}</h2>
      <div class="nx-segmented" role="radiogroup" aria-labelledby="lang-h">
        ${['de', 'en'].map((l) => html`<button type="button" role="radio" aria-checked="${String(i18n.lang === l)}" aria-selected="${String(i18n.lang === l)}" data-lang="${l}">${l === 'de' ? 'Deutsch' : 'English'}</button>`)}
      </div>
      <p class="nx-group-foot">${t('nx.account.languageHint')}</p></section>
    <section class="nx-group"><h2 class="nx-group-head">${t('nx.account.security')}</h2>
      <ul class="nx-list"><li><a class="nx-row" href="#/settings/password"><span class="nx-row-main nx-row-title">${t('password.title')}</span>${icon('chevron-right', 'nx-chev')}</a></li>
      <li><div class="nx-row"><span class="nx-row-main nx-row-title">${t('nx.account.user')}</span><span class="nx-row-value">admin</span></div></li></ul></section>
    <section class="nx-group"><ul class="nx-list"><li><button type="button" class="nx-row nx-row-danger" id="logout">${icon('box-arrow-right')} ${t('nav.logout')}</button></li></ul></section>`);
  view.querySelectorAll('[data-lang]').forEach((b) => b.addEventListener('click', async () => {
    await setLanguage(b.dataset.lang);
    c.rerender();
    toast(t('nx.account.languageSet'));
  }));
  view.querySelector('#logout').addEventListener('click', () => toast(t('nx.proto.notWired')));
}

function renderPlaceholder(c) {
  const all = [...NAV.flatMap((g) => g.items), ...SETTINGS];
  const item = all.find((it) => it.key === c.key || it.href === '#/' + c.match?.[0]) ?? { label: 'nx.proto.title', icon: 'info-circle' };
  const isSetting = c.match?.[0]?.startsWith('settings/');
  c.setBar({ title: t(item.label), back: isSetting ? { href: '#/settings', label: t('nav.settings') } : matchMedia('(max-width: 767.98px)').matches ? { href: '#/more', label: t('nx.tab.more') } : null });
  setHtml(view, html`<h1 class="nx-large-title" tabindex="-1">${t(item.label)}</h1>
    <div class="nx-card nx-empty">${icon(item.icon)}<p>${t('nx.proto.placeholder')}</p>
    <a class="btn btn-tinted" href="../">${t('nx.proto.openOld')}</a></div>`);
}

// ---------------------------------------------------------------- boot

async function setLanguage(lang) {
  await loadLang(lang);
  await i18n.setLang(lang);
}

async function boot() {
  const lang = params.get('lang') ?? i18n.lang;
  await loadLang('de');
  if (lang !== 'de') await loadLang(lang);
  if (lang !== i18n.lang) await i18n.setLang(lang);
  else document.documentElement.lang = lang;
  const session = await api.session();
  if (!session.authenticated) throw new Error('mock session');
  [persons, targets] = await Promise.all([api.listPersons(), api.listTargets()]);
  window.addEventListener('hashchange', () => route());
  if (!location.hash) history.replaceState(null, '', '#/start');
  await route(true);
}

// debug hook for the headless checks (scripts/proto-native-shots.mjs)
window.inkboardNext = { mock, api, t, get lang() { return i18n.lang; } };

boot().catch((e) => {
  console.error(e);
  document.body.dataset.ready = 'error';
});

export { raw, addDays };
