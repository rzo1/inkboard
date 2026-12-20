// Browser check of the section "Layout-Editor" (editor), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro
// Max and desktop. Two parts:
//  1. the entry list in the admin UI (#/editor: device -> "Layout bearbeiten", its pages, "Zeitplan"), audited by
//     the runner like every page;
//  2. the layout editor page itself (/editor/, its own document with the Inkboard chrome), opened from here in DE and
//     EN, light and dark: the same audit (console, CSP, contrast, names, 44 px targets, overflow, safe areas, ids),
//     the header per viewport (phones: "‹ <Gerät>" back link and no tab bar; tablet/desktop: icon rail and the
//     breadcrumb "Geräte › <Gerät> › Layout"), the Layout / Zeitplan tabs, the Kindle canvas staying white in dark
//     mode, the leave guard on every link back into the admin UI, and the links from the entry list.
// Screenshots: target/ui-shots/editor/<viewport>-<scheme>-<label>.png. Mock data only (synthetic).
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { sleep } from '../lib/browser.mjs';

const OUT = path.join(path.dirname(fileURLToPath(import.meta.url)), '../../target/ui-shots/editor');
const js = (fn) => `(${fn})()`;

/**
 * The runner's audit (scripts/browser-check-ui.mjs) for the editor document. Two documented differences: controls
 * drawn on the Kindle canvas (grip, remove "×", resize corner) are exempt from the 44 px rule because each of their
 * functions has a full-size equivalent (inspector fields and "Entfernen", the Delete key, the widget list; WCAG 2.5.8
 * "equivalent" exception); a checkbox counts together with its label (the label is part of its hit area).
 */
const AUDIT = `(() => {
  const vis = (el) => { const r = el.getBoundingClientRect(); const s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' && !el.closest('[hidden],[inert],dialog:not([open])'); };
  const desc = (el) => (el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (el.className && typeof el.className === 'string' ? '.' + el.className.trim().split(/\\s+/).slice(0, 2).join('.') : '') + ' "' + (el.getAttribute('aria-label') || el.textContent || el.value || '').trim().replace(/\\s+/g, ' ').slice(0, 40) + '"');
  const name = (el) => {
    if (el.getAttribute('aria-label')) return el.getAttribute('aria-label');
    const lb = el.getAttribute('aria-labelledby');
    if (lb) return lb.split(' ').map((id) => document.getElementById(id)?.textContent ?? '').join(' ').trim();
    if (el.labels && el.labels.length) return [...el.labels].map((l) => l.textContent).join(' ').trim();
    const wrap = el.closest('label'); if (wrap) return wrap.textContent.trim();
    if (['BUTTON', 'A', 'SUMMARY'].includes(el.tagName) || el.getAttribute('role')) return (el.textContent || '').trim() || el.getAttribute('title') || '';
    return el.getAttribute('title') || '';
  };
  const scope = document.querySelector('dialog[open]') || document;
  const interactive = [...scope.querySelectorAll('a[href], button, input:not([type=hidden]), select, textarea, summary, [role=tab], [tabindex="0"]')];
  const out = { small: [], unlabeled: [], contrast: [], noAlt: [], dupIds: [], controls: 0 };
  for (const el of interactive) {
    if (el.matches('.skip-link') && !el.matches(':focus')) continue;
    if (!vis(el) || el.closest('.visually-hidden')) continue;
    out.controls++;
    if (!name(el)) out.unlabeled.push(desc(el));
    if (el.closest('.kindle-canvas')) continue;
    let r = el.getBoundingClientRect();
    if (el.matches('input[type=checkbox], input[type=radio]') && el.labels && el.labels.length) {
      const boxes = [r, ...[...el.labels].map((l) => l.getBoundingClientRect())];
      const left = Math.min(...boxes.map((b) => b.left)), right = Math.max(...boxes.map((b) => b.right));
      const top = Math.min(...boxes.map((b) => b.top)), bottom = Math.max(...boxes.map((b) => b.bottom));
      r = { width: right - left, height: bottom - top };
    }
    const inline = el.tagName === 'A' && getComputedStyle(el).display === 'inline' && el.parentElement.closest('p, li');
    if (!inline && (r.height < 43.5 || r.width < 43.5)) out.small.push(desc(el) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height));
  }
  for (const img of document.querySelectorAll('img')) if (vis(img) && !img.hasAttribute('alt')) out.noAlt.push(img.src.slice(0, 60));
  const ids = new Map(); for (const el of document.querySelectorAll('[id]')) ids.set(el.id, (ids.get(el.id) || 0) + 1);
  out.dupIds = [...ids].filter(([, n]) => n > 1).map(([id]) => id);
  const parse = (c) => { const m = c.match(/rgba?\\(([^)]+)\\)/); if (!m) return null; const p = m[1].split(/[ ,\\/]+/).filter(Boolean).map(Number); return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 }; };
  const lum = ({ r, g, b }) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
  const blend = (top, bot) => ({ r: top.r * top.a + bot.r * (1 - top.a), g: top.g * top.a + bot.g * (1 - top.a), b: top.b * top.a + bot.b * (1 - top.a), a: 1 });
  const pageBg = parse(getComputedStyle(document.body).backgroundColor) || { r: 255, g: 255, b: 255, a: 1 };
  const bgOf = (el) => { const layers = []; for (let e = el; e; e = e.parentElement) { const s = getComputedStyle(e);
      if (s.backgroundImage !== 'none') return null;
      const c = parse(s.backgroundColor); if (c && c.a > 0) { layers.push(c); if (c.a >= 1) break; } }
    let base = pageBg.a >= 1 ? pageBg : { r: 255, g: 255, b: 255, a: 1 };
    for (const l of layers.reverse()) base = blend(l, base); return base; };
  const seen = new Set();
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  for (let n = walker.nextNode(); n; n = walker.nextNode()) {
    if (!n.textContent.trim()) continue;
    const el = n.parentElement; if (!el || !vis(el) || el.closest('svg, .visually-hidden, [aria-hidden=true], .person-badge')) continue;
    const s = getComputedStyle(el); if (parseFloat(s.opacity) < 0.99) continue;
    let anc = el.parentElement, faded = false; while (anc) { if (parseFloat(getComputedStyle(anc).opacity) < 0.99) { faded = true; break; } anc = anc.parentElement; }
    if (faded) continue;
    let fg = parse(s.color); const bg = bgOf(el); if (!fg || !bg) continue;
    if (fg.a < 1) fg = blend(fg, bg);
    const L1 = lum(fg), L2 = lum(bg); const ratio = (Math.max(L1, L2) + 0.05) / (Math.min(L1, L2) + 0.05);
    const size = parseFloat(s.fontSize); const bold = Number(s.fontWeight) >= 700; const large = size >= 24 || (bold && size >= 18.66);
    const disabled = el.closest(':disabled, [aria-disabled=true]');
    if (!disabled && ratio < (large ? 3 : 4.5)) { const k = desc(el) + ' ' + ratio.toFixed(2); if (!seen.has(k)) { seen.add(k); out.contrast.push(k); } }
  }
  const probe = document.createElement('div');
  probe.style.setProperty('position', 'absolute');
  probe.style.setProperty('padding-top', 'env(safe-area-inset-top, 0px)');
  probe.style.setProperty('padding-bottom', 'env(safe-area-inset-bottom, 0px)');
  document.body.append(probe);
  const safeTop = parseFloat(getComputedStyle(probe).paddingTop) || 0, safeBottom = parseFloat(getComputedStyle(probe).paddingBottom) || 0;
  probe.remove();
  out.safe = [];
  const row = document.querySelector('.ed-chrome-row');
  if (scrollY === 0 && row && row.getBoundingClientRect().top < safeTop - 0.5) out.safe.push('header row inside the top safe area');
  const bar = document.querySelector('.bottom-bar');
  if (bar && vis(bar)) for (const b of bar.querySelectorAll('button')) if (b.getBoundingClientRect().bottom > innerHeight - safeBottom + 0.5) out.safe.push('bottom bar inside the bottom safe area');
  out.overflowX = document.documentElement.scrollWidth > innerWidth + 1;
  return out;
})()`;

/** Opens the editor page and waits until it is ready (and its header shows the device). */
async function openEditor(page, c, query) {
  const q = new URLSearchParams(query);
  if (c.mock) q.set('mock', '1');
  q.set('_', String(Date.now()));
  await page.send('Page.navigate', { url: `${c.base}/editor/?${q}` });
  await page.waitFor('document.readyState === "complete" && document.body.dataset.ready === "1"', 20000);
  await page.waitFor("document.querySelectorAll('#ed-rail .ed-rail-link').length > 0 && document.getElementById('back-label').textContent !== ''");
  await sleep(250);
}

/** Runs the audit and reports every finding under `where`. */
async function audit(page, c, where) {
  const fail = (m) => c.fail(`${where}: ${m}`);
  const problems = await page.evaluate('window.__uiProblems || []');
  for (const p of problems) if (!/favicon/.test(p.text)) fail(`${p.kind}: ${p.text.split('\n')[0]}`);
  const a = await page.evaluate(AUDIT);
  for (const x of a.small) fail(`target < 44 px: ${x}`);
  for (const x of a.unlabeled) fail(`no accessible name: ${x}`);
  for (const x of a.contrast) fail(`contrast: ${x}`);
  for (const x of a.noAlt) fail(`img without alt: ${x}`);
  for (const x of a.dupIds) fail(`duplicate id: ${x}`);
  for (const x of a.safe) fail(x);
  if (a.overflowX) fail('horizontal overflow');
}

const scheme = (page, s) => page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: s }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
const shot = (page, label) => page.shot(label, { dir: OUT, viewportOnly: true });

const HEADER = js(`() => {
  const vis = (el) => !!el && getComputedStyle(el).display !== 'none' && el.getBoundingClientRect().width > 0;
  const back = document.getElementById('back-link');
  return {
    back: vis(back) ? { text: back.textContent.trim(), href: back.getAttribute('href'), label: back.getAttribute('aria-label') } : null,
    rail: vis(document.getElementById('ed-rail')) ? [...document.querySelectorAll('#ed-rail .ed-rail-link')].map((a) => ({ nav: a.dataset.nav, current: a.getAttribute('aria-current'), href: a.getAttribute('href'), name: a.textContent.trim() })) : null,
    crumbs: vis(document.getElementById('ed-crumbs')) ? [...document.querySelectorAll('#ed-crumbs li')].filter((li) => !li.hidden).map((li) => li.textContent.trim()) : null,
    tabs: [...document.querySelectorAll('[role=tab]')].map((b) => b.textContent.trim()),
    tabbar: !!document.querySelector('.ui-tabbar, #ui-tabbar'),
    langSelect: vis(document.getElementById('lang-select')),
    h1: document.querySelector('h1').textContent.trim(),
    title: document.title,
    lang: document.documentElement.lang,
    theme: document.documentElement.getAttribute('data-bs-theme'),
    canvas: getComputedStyle(document.getElementById('kindle-canvas')).backgroundColor,
    body: getComputedStyle(document.body).backgroundColor,
    target: window.inkboardEditor.state.target && window.inkboardEditor.state.target.name,
    targetId: window.inkboardEditor.state.target && window.inkboardEditor.state.target.id,
  };
}`);

export default {
  id: 'editor',
  pages: [
    { label: 'index', mockData: true, hash: '#/editor', full: true, expect: async (page, c) => {
      // the device list loads after the page is ready (skeleton first): wait for it, slow when the whole suite runs
      await page.waitFor("document.querySelectorAll('#ui-view .editor-device').length > 0 || !!document.querySelector('#ui-view .ui-empty, #ui-view .ui-error-state')", 5000).catch(() => {});
      const r = await page.evaluate(js(`() => ({
        h1: document.querySelector('#ui-view h1')?.textContent ?? '',
        groups: document.querySelectorAll('#ui-view .editor-device').length,
        open: [...document.querySelectorAll('#ui-view [data-editor-open]')].map((a) => a.getAttribute('href')),
        pages: [...document.querySelectorAll('#ui-view [data-editor-page]')].map((a) => a.getAttribute('href')),
        schedule: [...document.querySelectorAll('#ui-view [data-editor-schedule]')].map((a) => a.getAttribute('href')),
      })`));
      if (!r.h1.trim()) c.fail('no page title');
      if (!r.groups) c.fail('no device in the entry list');
      if (r.open.length !== r.groups || r.schedule.length !== r.groups) c.fail(`per device one editor and one schedule link: ${JSON.stringify(r)}`);
      if (c.mock) {
        if (r.groups !== 3) c.fail(`mock: ${r.groups} devices, expected Küche, Flur and Kinderzimmer (ui/mock/devices.js)`);
        if (r.open[0] !== '../editor/?mock=1&target=t1') c.fail(`editor link ${r.open[0]}`);
        if (!r.pages.includes('../editor/?mock=1&target=t1&page=pg1')) c.fail(`page links ${r.pages.join(' ')}`);
        if (r.schedule[0] !== '../editor/?mock=1&target=t1&tab=playlist') c.fail(`schedule link ${r.schedule[0]}`);
      }
    } },
    { label: 'index-en', mockData: true, hash: '#/editor', query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      const r = await page.evaluate(js(`() => ({ h1: document.querySelector('#ui-view h1').textContent, open: document.querySelector('#ui-view [data-editor-open]')?.getAttribute('href') ?? '',
        row: document.querySelector('#ui-view [data-editor-schedule] .ui-row-title')?.textContent })`));
      if (r.row !== 'Schedule') c.fail(`English schedule row: ${r.row}`);
      if (!r.open.includes('lang=en')) c.fail(`the editor link does not carry the one-visit language: ${r.open}`);
    } },
  ],

  async check(page, c) {
    const phone = c.vp.mobile;
    if (!c.mock) {
      // a real server without any device has no editor to open (the flows need a device with a page)
      await page.send('Page.navigate', { url: c.url('#/devices') });
      await page.waitFor('document.body.dataset.ready === "1"');
      const n = await page.evaluate("fetch('/api/admin/targets', { headers: { Accept: 'application/json' } }).then((r) => r.json()).then((x) => (Array.isArray(x) ? x : x.items ?? []).length).catch(() => 0)");
      if (!n) return;
    }
    // ---- the editor page: DE and EN, light and dark, Layout and Zeitplan
    for (const s of ['light', 'dark']) {
      await scheme(page, s);
      for (const lang of ['de', 'en']) {
        const where = `editor/${s}/${lang}`;
        await openEditor(page, c, { lang, ...(c.mock ? { target: 't1', page: 'pg1' } : {}) });
        const hd = await page.evaluate(HEADER);
        if (hd.lang !== lang) c.fail(`${where}: document language ${hd.lang}`);
        if (hd.theme !== s) c.fail(`${where}: theme ${hd.theme}`);
        if (hd.canvas !== 'rgb(251, 251, 249)') c.fail(`${where}: the Kindle canvas is ${hd.canvas}, expected white paper in both themes`);
        if (s === 'dark' && hd.body === 'rgb(251, 251, 249)') c.fail(`${where}: no dark chrome`);
        if (hd.tabbar) c.fail(`${where}: a tab bar on the editor page`);
        if (hd.langSelect) c.fail(`${where}: the editor's own language select is visible`);
        const want = lang === 'de' ? ['Layout', 'Zeitplan'] : ['Layout', 'Schedule'];
        if (hd.tabs.join('|') !== want.join('|')) c.fail(`${where}: tabs ${hd.tabs.join('|')}`);
        if (!hd.title.includes(hd.target)) c.fail(`${where}: document title "${hd.title}" does not name the device`);
        const devicePath = `#/devices/${encodeURIComponent(hd.targetId)}`;
        if (phone) {
          if (!hd.back) c.fail(`${where}: no back link on the phone`);
          else {
            if (hd.back.text !== hd.target) c.fail(`${where}: back link "${hd.back.text}", expected the device name`);
            if (!/^\.\.\/[?#]/.test(hd.back.href) || !hd.back.href.endsWith(devicePath)) c.fail(`${where}: back link to ${hd.back.href}`);
            if (c.mock && !hd.back.href.includes('mock=1')) c.fail(`${where}: back link leaves mock mode: ${hd.back.href}`);
          }
          if (hd.rail) c.fail(`${where}: rail on the phone`);
          if (hd.crumbs) c.fail(`${where}: breadcrumb on the phone`);
        } else {
          if (hd.back) c.fail(`${where}: phone back link on the desktop`);
          if (!hd.rail || hd.rail.length !== 14) c.fail(`${where}: rail with ${hd.rail?.length} links, expected 14`);
          else {
            const cur = hd.rail.filter((x) => x.current === 'page').map((x) => x.nav);
            if (cur.join() !== 'editor') c.fail(`${where}: current rail item ${cur}`);
            if (hd.rail.some((x) => !x.name)) c.fail(`${where}: rail link without a name`);
            const devices = hd.rail.find((x) => x.nav === 'devices');
            if (devices.name !== (lang === 'de' ? 'Geräte' : 'Devices')) c.fail(`${where}: rail label ${devices.name}`);
          }
          const crumbs = [lang === 'de' ? 'Geräte' : 'Devices', hd.target, 'Layout'];
          if (JSON.stringify(hd.crumbs) !== JSON.stringify(crumbs)) c.fail(`${where}: breadcrumb ${JSON.stringify(hd.crumbs)}`);
        }
        if (c.mock) await page.waitFor("document.querySelector('.page-preview-img')?.naturalWidth > 0", 10000).catch(() => c.fail(`${where}: no preview`));
        await audit(page, c, `${where}/layout`);
        await shot(page, `${s}-${lang}-layout`);

        await page.evaluate("document.getElementById('tab-playlist').click(), true");
        await page.waitFor("document.querySelectorAll('.playlist-entry').length > 0");
        await sleep(200);
        const crumbHere = await page.evaluate("document.getElementById('crumb-here').textContent");
        if (crumbHere !== want[1]) c.fail(`${where}: breadcrumb says ${crumbHere} on the schedule tab`);
        await audit(page, c, `${where}/schedule`);
        await shot(page, `${s}-${lang}-schedule`);
      }
    }

    // ---- flows (light, German)
    await scheme(page, 'light');
    const where = 'editor/flow';
    // ?tab=playlist opens the schedule (the entry list's "Zeitplan" link)
    await openEditor(page, c, { lang: 'de', tab: 'playlist' });
    if (await page.evaluate("document.getElementById('tab-playlist').getAttribute('aria-selected')") !== 'true') c.fail(`${where}: ?tab=playlist does not open the schedule`);

    if (c.mock) {
      // phones: the palette sheet; desktop: a selected widget with its config form
      await openEditor(page, c, { lang: 'de', target: 't1', page: 'pg1' });
      if (phone) {
        await page.evaluate("document.getElementById('add-widget-btn').click(), true");
        await page.waitFor("document.getElementById('palette-sheet').open");
        await sleep(300);
        await audit(page, c, `${where}/palette-sheet`);
        await shot(page, 'light-de-palette-sheet');
        await page.evaluate("document.getElementById('palette-sheet').close(), true");
      } else {
        await page.evaluate(js(`() => { const w = inkboardEditor.state.widgets[0]; inkboardEditor.select(w.cid, { reveal: true }); return true; }`));
        await page.waitFor("!!document.querySelector('#inspector-body .config-form')");
        await sleep(300);
        await audit(page, c, `${where}/inspector`);
        await shot(page, 'light-de-inspector');
        await scheme(page, 'dark');
        await sleep(200);
        await shot(page, 'dark-de-inspector');
        await scheme(page, 'light');
      }

      // the leave guard: with unsaved changes every link back into the admin UI asks first
      await page.evaluate(js(`() => { const w = inkboardEditor.state.widgets[0]; w.config = { ...w.config, showDate: !w.config.showDate }; inkboardEditor.changed(); return true; }`));
      const link = phone ? '#back-link' : '#crumb-device';
      const before = await page.evaluate('location.href');
      await page.evaluate(`document.querySelector('${link}').click(), true`);
      await page.waitFor("!!document.querySelector('dialog.ib-dialog[open]')").catch(() => c.fail(`${where}: leaving with unsaved changes did not ask`));
      await sleep(200);
      await audit(page, c, `${where}/leave-dialog`);
      await shot(page, 'light-de-leave-dialog');
      // "Abbrechen" keeps the editor and the change
      await page.evaluate("[...document.querySelectorAll('dialog.ib-dialog[open] button')].find((b) => b.textContent === 'Abbrechen').click(), true");
      await sleep(300);
      if (await page.evaluate('location.href') !== before) c.fail(`${where}: cancel left the editor`);
      if (!(await page.evaluate('inkboardEditor.isDirty()'))) c.fail(`${where}: cancel dropped the change`);
      // "Verwerfen" goes to the device detail of the admin UI, still in mock mode
      await page.evaluate(`document.querySelector('${link}').click(), true`);
      await page.waitFor("!!document.querySelector('dialog.ib-dialog[open]')");
      await page.evaluate("[...document.querySelectorAll('dialog.ib-dialog[open] button')].find((b) => b.textContent === 'Verwerfen').click(), true");
      await page.waitFor("location.pathname === '/' && document.body.dataset.ready === '1'", 15000).catch(() => c.fail(`${where}: "Verwerfen" did not open the admin UI`));
      const at = await page.evaluate('location.search + location.hash');
      if (!/mock=1/.test(at) || !/#\/devices\/t1$/.test(at)) c.fail(`${where}: left to ${at}, expected the device detail in mock mode`);

      // from the entry list straight into the editor on a page ("Abend" of Küche)
      await page.send('Page.navigate', { url: c.url('#/editor') });
      await page.waitFor("document.body.dataset.ready === '1' && !!document.querySelector('#ui-view [data-editor-page=\"pg2\"]')");
      await page.evaluate("document.querySelector('#ui-view [data-editor-page=\"pg2\"]').click(), true");
      await page.waitFor("location.pathname === '/editor/' && document.body.dataset.ready === '1'", 20000);
      const opened = await page.evaluate('[inkboardEditor.state.target.id, inkboardEditor.state.pageId, document.getElementById("mock-badge").hidden]');
      if (opened[0] !== 't1' || opened[1] !== 'pg2' || opened[2] !== false) c.fail(`${where}: the page link opened ${JSON.stringify(opened)}`);

      await headerGeometry(page, c);
    }
  },
};

/** Is the centre of every button of `sel` hit by itself (not covered by the sticky header or anything else)? */
const COVERED = (sel) => js(`() => [...document.querySelectorAll('${sel}')].filter((b) => b.getBoundingClientRect().width > 0).map((b) => {
  const r = b.getBoundingClientRect(); const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
  return b.contains(hit) ? null : (b.textContent.trim() + ' covered by ' + (hit ? hit.tagName + '.' + hit.className : 'nothing') + ' at y=' + Math.round(r.top));
}).filter(Boolean)`);

/**
 * Regressions of the header in the editor (UI refresh, fix round 1):
 *  - a save conflict while scrolled down: the banner and its buttons land below the header, never under it (phones:
 *    the header scrolls away; tablet/desktop: scroll-padding-top = header height);
 *  - the inspector revealed in the single-column layout starts below the sticky header;
 *  - the icon rail does not squeeze the Kindle canvas: three columns only from 1000 px, at least as wide as before;
 *  - a long device name in the breadcrumb is cut with an ellipsis and never runs under the device select or the badge.
 */
async function headerGeometry(page, c) {
  const where = 'editor/header';
  await openEditor(page, c, { lang: 'de', target: 't1', page: 'pg1' });
  const conflict = await page.evaluate(js(`async () => {
    const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
    scrollTo(0, 1500); await sleep(100);
    inkboardEditor.mock.simulateConcurrentEdit(inkboardEditor.state.pageId);
    const w = inkboardEditor.state.widgets[0]; w.config = { ...w.config, showDate: !w.config.showDate }; inkboardEditor.changed();
    await inkboardEditor.save(); await sleep(400);
    return !document.getElementById('banner').hidden;
  }`));
  if (!conflict) c.fail(`${where}: no conflict banner`);
  for (const x of await page.evaluate(COVERED('#banner button'))) c.fail(`${where}: conflict banner button ${x}`);
  if (c.vp.mobile) return;

  const restore = { width: c.vp.width, height: c.vp.height, deviceScaleFactor: c.vp.dpr ?? 1, mobile: !!c.vp.mobile };
  const size = async (width, height) => {
    await page.send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
    await sleep(350);
  };
  // the same state as the old measurement: no banner, scrolled to the top (the desktop canvas is fitted to the height
  // left below the grid's top edge)
  await page.evaluate(js(`() => { [...document.querySelectorAll('#banner button')].pop()?.click(); scrollTo(0, 0); return true; }`));
  try {
    // the canvas before the rail (3 columns from 900 px, 260 + 360 px sides, 674 px chrome in total) was W - 674 wide
    for (const w of [900, 956, 1000, 1024, 1100]) {
      await size(w, 800);
      const cw = await page.evaluate("Math.round(document.getElementById('kindle-canvas').getBoundingClientRect().width)");
      const old = Math.min(w - 674, 483);
      if (cw < old) c.fail(`${where}: at ${w} px the Kindle canvas is ${cw} px wide, before the icon rail it was ${old} px`);
    }
    // single column with a sticky header: the revealed inspector and the banner start below the header
    await size(820, 1180);
    await page.evaluate(js(`() => { scrollTo(0, 0); const w = inkboardEditor.state.widgets[0]; inkboardEditor.select(w.cid, { reveal: true }); return true; }`));
    await sleep(900);
    const ins = await page.evaluate(js(`() => [Math.round(document.getElementById('inspector').getBoundingClientRect().top), Math.round(document.getElementById('ed-chrome').getBoundingClientRect().bottom)]`));
    if (ins[0] < ins[1]) c.fail(`${where}: at 820 px the revealed inspector starts at y=${ins[0]}, under the header (bottom ${ins[1]})`);
    await page.evaluate(js(`() => { scrollTo(0, document.body.scrollHeight); document.getElementById('banner').hidden = true; document.getElementById('banner').scrollIntoView({ block: 'nearest' }); return true; }`));
    await page.evaluate(js(`async () => { const w = inkboardEditor.state.widgets[0]; inkboardEditor.mock.simulateConcurrentEdit(inkboardEditor.state.pageId); w.config = { ...w.config, showDate: !w.config.showDate }; inkboardEditor.changed(); await inkboardEditor.save(); await new Promise((r) => setTimeout(r, 400)); return true; }`));
    for (const x of await page.evaluate(COVERED('#banner button'))) c.fail(`${where}: at 820 px conflict banner button ${x}`);
    // a long device name (no spaces) next to the device select and the mock badge
    for (const [w, h] of [[820, 1180], [956, 440], [1024, 768], [1280, 900]]) {
      await size(w, h);
      const r = await page.evaluate(js(`() => {
        document.getElementById('crumb-device').textContent = 'Schlafzimmerdisplay';
        const a = document.getElementById('crumb-device').getBoundingClientRect();
        const hit = (b) => b.width > 0 && a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
        const over = [...document.querySelectorAll('.ed-tools, #target-select, #mock-badge, #crumb-here')].filter((el) => hit(el.getBoundingClientRect())).map((el) => el.id || el.className);
        return { over, width: Math.round(a.width), height: Math.round(document.getElementById('ed-chrome').getBoundingClientRect().height),
          ellipsis: getComputedStyle(document.getElementById('crumb-device')).textOverflow };
      }`));
      if (r.over.length) c.fail(`${where}: at ${w} px the device crumb overlaps ${r.over.join(', ')}`);
      if (r.width < 44) c.fail(`${where}: at ${w} px the device crumb is ${r.width} px wide`);
      if (r.ellipsis !== 'ellipsis') c.fail(`${where}: the device crumb is not cut with an ellipsis`);
      if (r.height > 80) c.fail(`${where}: at ${w} px the header is ${r.height} px tall (breadcrumb wraps)`);
    }
  } finally {
    await page.send('Emulation.setDeviceMetricsOverride', restore);
    await sleep(200);
  }
}
