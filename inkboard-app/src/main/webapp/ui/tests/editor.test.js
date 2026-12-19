// Unit tests of the section "Layout-Editor" (editor): the entry list (device -> editor links) and the editor page's
// chrome helpers (editor/chrome-nav.js: rail, breadcrumb, back link, one-visit language). Runs under node
// (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests skip without a DOM.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes, editorHref, pageSub, deviceRows, loadDevices } from '../sections/editor.js';
import { carryQuery, uiHref, deviceHref, headerModel, railModel, visitLanguageStorage } from '../../editor/chrome-nav.js';
import { SECTIONS } from '../sections/index.js';

const MSG = {
  'editor.open': 'Layout bearbeiten', 'editor.openAria': 'Layout bearbeiten – {device}', 'editor.pages.one': '{n} Seite',
  'editor.pages.other': '{n} Seiten', 'editor.widgets.one': '{n} Widget', 'editor.widgets.other': '{n} Widgets',
  'editor.pagesFailed': 'Seiten konnten nicht geladen werden', 'editor.pageOff': 'im Zeitplan aus', 'editor.unnamed': 'Ohne Namen',
  'editor.pageAria': '{page} – {device}', 'editor.schedule': 'Zeitplan', 'editor.scheduleSub': 'Wann welche Seite erscheint',
  'editor.scheduleAria': 'Zeitplan – {device}',
};
const fill = (s, p = {}) => s.replace(/\{(\w+)\}/g, (_, k) => String(p[k]));
const ctx = {
  t: (k, p) => fill(MSG[k] ?? k, p),
  tn: (k, n, p) => fill(MSG[`${k}.${n === 1 ? 'one' : 'other'}`], { n, ...p }),
};

// the editor's own strings (editor/messages/de.json) for the header model
const EDITOR_MSG = {
  'editor.tab.layout': 'Layout', 'editor.tab.playlist': 'Zeitplan', 'editor.back': 'Geräte', 'editor.backLabel': 'Zurück zu den Geräten',
  'editor.backTo': 'Zurück zu {name}', 'editor.crumb.devices': 'Geräte', 'editor.title': 'Layout-Editor', 'editor.titleFor': 'Layout-Editor: {name}',
};
const et = (k, p) => fill(EDITOR_MSG[k] ?? k, p);

export const tests = {
  'the section has a list page'() {
    ok(typeof routes[''] === 'function');
  },

  'editorHref: target, page or schedule tab, carrying only mock/theme/lang of /ui/'() {
    equal(editorHref('t1'), '../editor/?target=t1');
    equal(editorHref('t1', { page: 'pg2' }), '../editor/?target=t1&page=pg2');
    equal(editorHref('t1', { tab: 'playlist' }), '../editor/?target=t1&tab=playlist');
    equal(editorHref('t1', {}, '?mock=1&fresh=1&theme=dark&lang=en&now=x'), '../editor/?mock=1&theme=dark&lang=en&target=t1');
    equal(editorHref('a b&c', { page: 'x/y' }), '../editor/?target=a+b%26c&page=x%2Fy', 'ids are encoded');
  },

  'pageSub: widget count and "off in the schedule"'() {
    equal(pageSub(ctx, { widgetCount: 1, enabled: true }), '1 Widget');
    equal(pageSub(ctx, { widgetCount: 6, enabled: false }), '6 Widgets · im Zeitplan aus');
    equal(pageSub(ctx, { widgetCount: null, enabled: true }), '', 'unknown count: nothing');
  },

  'deviceRows: open, one row per page, schedule; a failed page load still offers the editor'() {
    const target = { id: 't1', name: 'Küche', width: 1072, height: 1448 };
    const rows = deviceRows(ctx, target, [{ id: 'pg1', name: 'Morgen', widgetCount: 6, enabled: true }, { id: 'pg2', name: '', widgetCount: 0, enabled: false }], '?mock=1');
    deepEqual(rows.map((r) => r.title), ['Layout bearbeiten', 'Morgen', 'Ohne Namen', 'Zeitplan']);
    deepEqual(rows.map((r) => r.href), ['../editor/?mock=1&target=t1', '../editor/?mock=1&target=t1&page=pg1', '../editor/?mock=1&target=t1&page=pg2', '../editor/?mock=1&target=t1&tab=playlist']);
    equal(rows[0].sub, '2 Seiten · 1072×1448');
    equal(rows[2].icon.tone, 'gray', 'a page switched off is grey');
    equal(rows[3].attrs['aria-label'], 'Zeitplan – Küche', 'the accessible name starts with the visible label');
    const failed = deviceRows(ctx, target, null);
    deepEqual(failed.map((r) => r.title), ['Layout bearbeiten', 'Zeitplan']);
    equal(failed[0].sub, 'Seiten konnten nicht geladen werden');
  },

  async 'loadDevices: pages per target; a failing target keeps the others, a lost session is not swallowed'() {
    const targets = [{ id: 't1', name: 'A' }, { id: 't2', name: 'B' }];
    const c = { data: { targets: async () => targets }, api: { listPages: async (id) => {
      if (id === 't2') throw Object.assign(new Error('x'), { kind: 'server' });
      return [{ id: 'p1' }];
    } } };
    const r = await loadDevices(c);
    deepEqual(r.map((d) => d.pages), [[{ id: 'p1' }], null]);
    c.api.listPages = async () => {
      throw Object.assign(new Error('x'), { kind: 'unauthorized' });
    };
    let thrown = null;
    try {
      await loadDevices(c);
    } catch (e) {
      thrown = e;
    }
    equal(thrown?.kind, 'unauthorized');
  },

  'chrome-nav: links back into the admin UI keep the mock/theme/lang flags'() {
    equal(carryQuery('?mock=1&target=t1&page=pg1&theme=dark&lang=en&latency=20'), '?mock=1&theme=dark&lang=en');
    equal(carryQuery(''), '');
    equal(uiHref('devices'), '../ui/#/devices');
    equal(deviceHref('t 1', '?mock=1'), '../ui/?mock=1#/devices/t%201');
    equal(deviceHref(null), '../ui/#/devices');
  },

  'chrome-nav: header model for the phone back link, breadcrumb and titles'() {
    const m = headerModel({ target: { id: 't1', name: 'Küche' }, tab: 'layout' }, et, '?mock=1');
    deepEqual(m.back, { href: '../ui/?mock=1#/devices/t1', label: 'Küche', ariaLabel: 'Zurück zu Küche' });
    deepEqual(m.crumbs.map((c) => c.label), ['Geräte', 'Küche', 'Layout']);
    equal(m.crumbs[2].current, true);
    equal(m.title, 'Layout-Editor: Küche');
    equal(m.documentTitle, 'Layout · Küche – Inkboard');
    const s = headerModel({ target: { id: 't1', name: 'Küche' }, tab: 'playlist' }, et);
    equal(s.crumbs[2].label, 'Zeitplan');
    const none = headerModel({ target: null, tab: 'layout' }, et);
    deepEqual(none.back, { href: '../ui/#/devices', label: 'Geräte', ariaLabel: 'Zurück zu den Geräten' });
    deepEqual(none.crumbs.map((c) => c.label), ['Geräte', 'Layout']);
  },

  'chrome-nav: the rail lists every section of the registry once, with the editor current'() {
    const groups = railModel('?mock=1');
    const items = groups.flatMap((g) => g.items);
    deepEqual(items.map((i) => i.id), SECTIONS.map((s) => s.id));
    deepEqual(items.filter((i) => i.current).map((i) => i.id), ['editor']);
    equal(items.find((i) => i.id === 'meals').href, '../ui/?mock=1#/meals');
    ok(items.every((i) => i.labelKey && i.icon));
  },

  'chrome-nav: ?lang= overrides the stored language for this visit only'() {
    const store = new Map([['inkboard.language', 'de'], ['other', 'x']]);
    const real = { getItem: (k) => store.get(k) ?? null, setItem: (k, v) => store.set(k, v), removeItem: (k) => store.delete(k) };
    const s = visitLanguageStorage('en', real);
    equal(s.getItem('inkboard.language'), 'en');
    equal(s.getItem('other'), 'x');
    equal(store.get('inkboard.language'), 'de', 'nothing stored by the visit');
    s.setItem('inkboard.language', 'en');
    equal(store.get('inkboard.language'), 'en', 'an explicit choice is written through');
    equal(visitLanguageStorage('fr', real), real, 'unsupported: the real storage');
    equal(visitLanguageStorage(null, real), real);
  },

  async 'the editor page: chrome without Bootstrap, no visible language select, every way out is guarded'(c) {
    const html = await c.readText('editor/index.html');
    for (const f of ['../ui/theme-init.js', '../ui/tokens.css', '../ui/chrome.css']) ok(html.includes(f), `editor/index.html loads ${f}`);
    ok(/<select id="lang-select" hidden aria-hidden="true" tabindex="-1">/.test(html), 'language select hidden (the shell language applies)');
    for (const id of ['back-link', 'crumb-devices', 'crumb-device']) ok(new RegExp(`id="${id}"[^>]*data-leave`).test(html), `#${id} is guarded`);
    ok(/<nav id="ed-rail"/.test(html), 'rail');
    const js = await c.readText('editor/chrome-nav.js');
    ok(/'data-leave': true/.test(js), 'rail links are guarded');
    const editor = await c.readText('editor/editor.js');
    ok(/closest\('a\[data-leave\]'\)[^]*?if \(!\(await confirmLeave\(\)\)\) return;/.test(editor), 'guarded links ask before leaving');
    ok(editor.includes("params.get('tab') === 'playlist'"), '?tab=playlist');
  },

  async 'the entry list renders one group per device (DOM)'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const body = document.createElement('div');
    const dctx = {
      ...ctx, href: (...p) => `#/${p.join('/')}`, signal: new AbortController().signal,
      page: () => body,
      t: (k, p) => fill(MSG[k] ?? k, p),
      data: { targets: async () => [{ id: 't1', name: 'Küche', width: 1072, height: 1448 }] },
      api: { listPages: async () => [{ id: 'pg1', name: 'Morgen', widgetCount: 2, enabled: true }] },
    };
    await routes[''](dctx);
    equal(body.querySelectorAll('.editor-device').length, 1);
    equal(body.querySelector('[data-editor-page="pg1"]').getAttribute('href').endsWith('target=t1&page=pg1'), true);
    equal(body.querySelector('.editor-device h2').textContent, 'Küche');
    dctx.data.targets = async () => [];
    await routes[''](dctx);
    ok(body.querySelector('.ui-empty'), 'empty state without devices');
    equal(body.querySelector('.ui-empty a').getAttribute('href'), '#/devices');
  },
};
