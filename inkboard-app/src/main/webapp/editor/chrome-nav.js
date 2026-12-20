// The layout editor's part of the admin UI chrome (ui/README.md "The layout editor"): the navigation of /ui/ as an
// icon rail (tablet and desktop), the breadcrumb "Geräte › <Gerät> › Layout|Zeitplan", the phone back link
// "‹ <Gerät>" to the device detail, the h1 and the document title. The header markup itself is static in
// editor/index.html (styled by ui/chrome.css and editor.css), so the editor's ids exist before editor.js runs.
//
// The rail is generated from the section registry (ui/sections/index.js, pure data) with the section titles of the
// admin UI's shared strings (ui/messages/common.<lang>.json), so it never drifts from the shell's sidebar.
// Links that leave the editor carry `data-leave`: editor.js asks before unsaved changes are dropped.

import { h, render } from '../lib/dom.js';
import { normalizeLang, STORAGE_KEY } from '../lib/i18n.js';
import { GROUPS, SECTIONS } from '../ui/sections/index.js';

const SVG_NS = 'http://www.w3.org/2000/svg';
const SPRITE = new URL('../vendor/bootstrap-icons/sprite.svg', import.meta.url).pathname;
const LOGO = new URL('../icons/icon.svg', import.meta.url).pathname;
const COMMON = (lang) => new URL(`../ui/messages/common.${lang}.json`, import.meta.url).href;

/**
 * Storage for the editor's i18n: the admin UI's language (localStorage 'inkboard.language', chosen on the Konto page),
 * with `?lang=de|en` overriding it for this visit only, like in /ui/ (links from the admin UI carry it). An explicit
 * choice is still written through to the real storage.
 */
export function visitLanguageStorage(lang, real) {
  const visit = normalizeLang(lang);
  if (!visit) return real ?? null;
  return {
    getItem: (k) => (k === STORAGE_KEY ? visit : real?.getItem(k) ?? null),
    setItem: (k, v) => real?.setItem(k, v),
    removeItem: (k) => real?.removeItem(k),
  };
}

/** URL flags of this visit that the admin UI understands as well (mock mode, theme, one-visit language). */
export const CARRIED_FLAGS = ['mock', 'theme', 'lang'];

/** `?mock=1&theme=dark` from the current query (only the carried flags, in a fixed order), or ''. */
export function carryQuery(search) {
  const from = new URLSearchParams(search ?? '');
  const out = new URLSearchParams();
  for (const k of CARRIED_FLAGS) if (from.get(k)) out.set(k, from.get(k));
  const s = out.toString();
  return s ? `?${s}` : '';
}

/** Link into the admin UI (served at /) from /editor/: `../<query>#/<route>[/<sub>]` (sub segments URI-encoded). */
export function uiHref(route, sub = [], search = '') {
  const path = [route, ...sub.map((s) => encodeURIComponent(String(s)))].join('/');
  return `../${carryQuery(search)}#/${path}`;
}

/** The device detail of a target (the "‹ <Gerät>" back link and the breadcrumb), or the device list without one. */
export function deviceHref(targetId, search = '') {
  return targetId ? uiHref('devices', [targetId], search) : uiHref('devices', [], search);
}

/**
 * What the header shows for an editor state: back link, breadcrumb, h1 and document title.
 * @param {{target: {id: string, name: string}|null, tab: string}} state
 * @param {(key: string, params?: object) => string} t the editor's strings
 * @param {string} [search] location.search (carried flags)
 */
export function headerModel(state, t, search = '') {
  const target = state?.target ?? null;
  const tabName = t(state?.tab === 'playlist' ? 'editor.tab.playlist' : 'editor.tab.layout');
  const name = target?.name || '';
  return {
    back: target
      ? { href: deviceHref(target.id, search), label: name, ariaLabel: t('editor.backTo', { name }) }
      : { href: deviceHref(null, search), label: t('editor.back'), ariaLabel: t('editor.backLabel') },
    crumbs: [
      { href: uiHref('devices', [], search), label: t('editor.crumb.devices') },
      ...(target ? [{ href: deviceHref(target.id, search), label: name }] : []),
      { label: tabName, current: true },
    ],
    title: target ? t('editor.titleFor', { name }) : t('editor.title'),
    documentTitle: target ? `${tabName} · ${name} – Inkboard` : `${t('editor.title')} – Inkboard`,
  };
}

/** The rail: [{id, href, icon, labelKey, current}] per IA group, in the order of the shell's sidebar. */
export function railModel(search = '', current = 'editor') {
  return GROUPS.map((g) => ({
    id: g.id,
    items: SECTIONS.filter((s) => s.group === g.id).map((s) => ({
      id: s.id, href: uiHref(s.route, [], search), icon: s.icon, labelKey: s.titleKey, current: s.id === current,
    })),
  })).filter((g) => g.items.length);
}

function svgIcon(name, cls = 'ed-icon') {
  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('class', cls);
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('focusable', 'false');
  const use = document.createElementNS(SVG_NS, 'use');
  use.setAttribute('href', `${SPRITE}#${name}`);
  svg.append(use);
  return svg;
}

/**
 * Wires the chrome of editor/index.html.
 * @param {object} o
 * @param {{t: Function, lang: string}} o.i18n the editor's i18n (lib/i18n.js)
 * @param {() => {target: object|null, tab: string}} o.getState
 * @param {Function} [o.fetch]
 * @param {Document} [o.document]
 * @param {string} [o.search] location.search
 */
export function createEditorChrome(o) {
  const doc = o.document ?? document;
  const doFetch = o.fetch ?? ((...a) => globalThis.fetch(...a));
  const search = o.search ?? (typeof location !== 'undefined' ? location.search : '');
  const t = (...a) => o.i18n.t(...a);
  const $ = (id) => doc.getElementById(id);
  /** Section titles of the admin UI per language (ui/messages/common.<lang>.json); German as the fallback. */
  const labels = {};

  async function loadLabels(lang) {
    for (const l of new Set(['de', lang])) {
      if (labels[l]) continue;
      try {
        const res = await doFetch(COMMON(l), { cache: 'no-cache' });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        labels[l] = await res.json();
      } catch (e) {
        console.warn(`editor: navigation labels ${l} not loaded`, e);
        labels[l] = {};
      }
    }
  }
  const navLabel = (key, fallback) => labels[o.i18n.lang]?.[key] ?? labels.de?.[key] ?? fallback;

  function renderRail() {
    const rail = $('ed-rail');
    if (!rail) return;
    rail.setAttribute('aria-label', t('editor.nav'));
    render(
      rail,
      h('a', { class: 'ed-rail-brand', href: uiHref('start', [], search), 'data-leave': true, 'aria-label': t('editor.navHome'), title: 'Inkboard' },
        h('img', { src: LOGO, alt: '', width: 32, height: 32 })),
      h('div', { class: 'ed-rail-scroll' },
        railModel(search).map((g) => h('div', { class: 'ed-rail-group' },
          g.items.map((it) => {
            const label = navLabel(it.labelKey, it.id);
            return h('a', { class: 'ed-rail-link', href: it.href, 'data-leave': true, 'aria-current': it.current ? 'page' : null, title: label, dataset: { nav: it.id } },
              svgIcon(it.icon), h('span', { class: 'visually-hidden', text: label }));
          })))),
    );
  }

  /** Back link, breadcrumb, h1 and document title from the editor's state (after a target or tab change). */
  function sync() {
    const m = headerModel(o.getState(), t, search);
    const back = $('back-link');
    if (back) {
      back.href = m.back.href;
      back.setAttribute('aria-label', m.back.ariaLabel);
      $('back-label').textContent = m.back.label;
    }
    const devices = $('crumb-devices');
    if (devices) {
      devices.href = m.crumbs[0].href;
      devices.textContent = m.crumbs[0].label;
      const device = $('crumb-device');
      const deviceCrumb = m.crumbs.length === 3 ? m.crumbs[1] : null;
      device.parentElement.hidden = !deviceCrumb;
      if (deviceCrumb) {
        device.href = deviceCrumb.href;
        device.textContent = deviceCrumb.label;
      }
      $('crumb-here').textContent = m.crumbs[m.crumbs.length - 1].label;
    }
    $('ed-crumbs')?.setAttribute('aria-label', t('editor.crumbs'));
    const title = $('ed-title');
    if (title) title.textContent = m.title;
    doc.title = m.documentTitle;
  }

  /** After a language change (and at start): labels of the new language, rail, header. */
  async function relabel() {
    await loadLabels(o.i18n.lang);
    renderRail();
    sync();
  }

  return { sync, relabel, renderRail };
}
