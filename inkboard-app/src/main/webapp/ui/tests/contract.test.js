// The parallel-work contract (ui/README.md): every section of the registry has all its files, its message keys
// carry its prefix, German and English have the same keys, and no UI code writes HTML strings into the DOM.
import { ok, equal, deepEqual } from './assert.js';
import { SECTIONS, GROUPS, TABS, CORE_ROUTES } from '../sections/index.js';
import { themeColor } from '../core/theme.js';

const readJson = async (ctx, rel) => JSON.parse(await ctx.readText(rel));
const keysOf = (o) => Object.keys(o).sort();

/** Node only: all .js files below ui/ (the browser cannot list directories). */
async function uiSources() {
  const { readdir } = await import('node:fs/promises');
  const root = new URL('../', import.meta.url);
  const out = [];
  async function walk(dir, rel) {
    for (const e of await readdir(dir, { withFileTypes: true })) {
      if (e.isDirectory()) await walk(new URL(`${e.name}/`, dir), `${rel}${e.name}/`);
      else if (e.name.endsWith('.js')) out.push(`ui/${rel}${e.name}`);
    }
  }
  await walk(root, '');
  return out;
}

/**
 * The selectors of a section stylesheet that are not scoped to the section (README rule 3). A selector is scoped
 * when it contains `[data-section="<id>"]` or a class `.<id>-…` outside `:not()`/`:is()`/`:where()` (those can match
 * elements of other sections). Rules inside @media/@supports/@container/@layer are checked too; @keyframes bodies
 * are not selectors. Any other at-rule with a block (@font-face, @page, @property) and `:root`/global custom
 * properties are rejected: they apply to the whole app. Exported for its own test.
 */
export function unscopedSelectors(css, id) {
  const scopeAttr = new RegExp(`\\[data-section=(["']?)${id}\\1\\]`);
  const scopeClass = new RegExp(`\\.${id}-[A-Za-z0-9_-]`);
  return selectorsFailing(css, (plain) => scopeAttr.test(plain) || scopeClass.test(plain));
}

/** The selectors (and block at-rules) of `css` for which `isScoped(selectorWithoutNegations)` is false. */
export function selectorsFailing(css, isScoped) {
  const text = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const bad = [];
  const strip = (sel) => {
    // drop the arguments of negating / forgiving pseudo-classes (repeat for nesting)
    let out = sel;
    for (let i = 0; i < 5; i++) out = out.replace(/:(not|is|where)\(([^()]*)\)/g, '');
    return out;
  };
  let i = 0;
  function block(depth) {
    let prelude = '';
    while (i < text.length) {
      const ch = text[i];
      if (ch === '{') {
        i += 1;
        const head = prelude.trim();
        prelude = '';
        if (head.startsWith('@')) {
          const name = head.slice(1).split(/[\s(]/)[0].toLowerCase();
          if (['media', 'supports', 'container', 'layer'].includes(name)) block(depth + 1);
          else if (name.endsWith('keyframes')) skipBlock();
          else {
            bad.push(head);
            skipBlock();
          }
        } else {
          for (const sel of head.split(',').map((x) => x.trim()).filter(Boolean)) {
            const plain = strip(sel);
            if (!isScoped(plain)) bad.push(sel);
          }
          skipBlock();
        }
      } else if (ch === '}') {
        i += 1;
        if (depth > 0) return;
      } else if (ch === ';') {
        i += 1;
        prelude = ''; // @import / @charset / stray declarations at top level
      } else {
        prelude += ch;
        i += 1;
      }
    }
  }
  function skipBlock() {
    let d = 1;
    while (i < text.length && d > 0) {
      if (text[i] === '{') d += 1;
      else if (text[i] === '}') d -= 1;
      i += 1;
    }
  }
  block(0);
  if (/@import\b/.test(text)) bad.push('@import');
  return bad;
}

export const tests = {
  'registry: unique ids and routes, known groups, ids usable as file names and prefixes'() {
    const ids = SECTIONS.map((s) => s.id);
    equal(new Set(ids).size, ids.length);
    equal(new Set(SECTIONS.map((s) => s.route)).size, SECTIONS.length);
    for (const s of SECTIONS) {
      ok(/^[a-z][a-z0-9-]*$/.test(s.id), s.id);
      ok(GROUPS.some((g) => g.id === s.group), `${s.id}: group ${s.group}`);
      ok(!CORE_ROUTES.includes(s.route), `${s.id}: route clashes with a core page`);
      ok(s.icon && s.titleKey, s.id);
    }
    deepEqual(ids, ['start', 'meals', 'todos', 'photos', 'messages', 'calendar', 'devices', 'editor', 'persons', 'waste', 'transit', 'weather', 'wifi', 'settings']);
    equal(TABS.length, 5);
  },
  async 'every section has its module, stylesheet, messages, mock and test'(ctx) {
    for (const s of SECTIONS) {
      const mod = await import(`../sections/${s.id}.js`);
      ok(mod.routes || typeof mod.default === 'function', `${s.id}.js exports routes`);
      if (mod.routes) ok(typeof mod.routes[''] === 'function', `${s.id}.js has a '' route`);
      await ctx.readText(`ui/sections/${s.id}.css`);
      const mock = await import(`../mock/${s.id}.js`);
      equal(typeof mock.default, 'function', `mock/${s.id}.js exports a default install(mock)`);
      const test = await import(`./${s.id}.test.js`);
      ok(test.tests && typeof test.tests === 'object', `tests/${s.id}.test.js exports tests`);
    }
  },
  'unscopedSelectors: accepts section-scoped rules, rejects everything that leaks into other sections'() {
    const good = `/* c */ [data-section="wifi"] h2 { color: red }
      .wifi-card, .wifi-card > .ui-row:hover { margin: 0 }
      @media (min-width: 768px) { .wifi-grid { display: grid } [data-section='wifi'] .ui-row { padding: 0 } }
      @keyframes wifi-pulse { from { opacity: 0 } to { opacity: 1 } }
      .ui-sheet.wifi-sheet .ui-sheet-body { gap: 4px }`;
    deepEqual(unscopedSelectors(good, 'wifi'), []);
    const bad = `.ui-row { color: red }
      h2 { margin: 0 }
      .wifi-card, .ui-group { gap: 1px }
      @media (max-width: 767px) { body { padding: 0 } }
      :root { --ui-accent: red }
      .ui-row:not(.wifi-x) { color: blue }
      [data-section="meals"] .x { color: green }
      .wifiextra { color: red }
      @font-face { font-family: X; src: url(x.woff2) }
      @import url(other.css);`;
    deepEqual(unscopedSelectors(bad, 'wifi'), ['.ui-row', 'h2', '.ui-group', 'body', ':root', '.ui-row:not(.wifi-x)', '[data-section="meals"] .x', '.wifiextra', '@font-face', '@import']);
  },
  async 'section stylesheets are scoped to their section (README rule 3)'(ctx) {
    for (const s of SECTIONS) {
      const css = await ctx.readText(`ui/sections/${s.id}.css`);
      deepEqual(unscopedSelectors(css, s.id), [], `ui/sections/${s.id}.css has unscoped selectors`);
    }
  },
  async 'tokens.css only defines tokens: custom properties and color-scheme on :root / [data-bs-theme]'(ctx) {
    const css = (await ctx.readText('ui/tokens.css')).replace(/\/\*[\s\S]*?\*\//g, '');
    const allowed = new Set([':root', '[data-bs-theme="light"]', '[data-bs-theme="dark"]']);
    const rules = [...css.matchAll(/([^{}]+)\{([^{}]*)\}/g)];
    ok(rules.length >= 3, 'token rules found');
    for (const [, sel, body] of rules) {
      for (const one of sel.split(',').map((x) => x.trim())) ok(allowed.has(one), `tokens.css selector '${one}'`);
      for (const decl of body.split(';').map((x) => x.trim()).filter(Boolean)) {
        const prop = decl.split(':')[0].trim();
        ok(prop.startsWith('--') || prop === 'color-scheme', `tokens.css declares '${prop}' (tokens only)`);
      }
    }
  },
  async 'the theme-color metas follow the chosen theme with the paper colours of tokens.css'(ctx) {
    const tokens = await ctx.readText('ui/tokens.css');
    const papers = [...tokens.matchAll(/--ui-paper:\s*(#[0-9a-f]{6})/gi)].map((m) => m[1].toLowerCase());
    deepEqual(papers, [themeColor(false), themeColor(true)]);
    const init = await ctx.readText('ui/theme-init.js');
    ok(init.includes(`dark ? '${themeColor(true)}' : '${themeColor(false)}'`), 'theme-init.js sets the same colours');
    ok(init.includes('meta[name="theme-color"]'));
  },
  async 'chrome.css (the header outside the shell) is scoped to .ui-chrome'(ctx) {
    const css = await ctx.readText('ui/chrome.css');
    deepEqual(selectorsFailing(css, (sel) => /^\.ui-chrome(?![\w-])/.test(sel)), []);
    deepEqual(selectorsFailing('.ui-chrome .x { } .btn { } .ui-chromex { }', (sel) => /^\.ui-chrome(?![\w-])/.test(sel)), ['.btn', '.ui-chromex']);
  },
  async 'the layout editor never loads Bootstrap or the shell CSS, and /ui/ never loads the editor CSS'(ctx) {
    const editor = await ctx.readText('editor/index.html');
    const links = [...editor.matchAll(/<(?:link|script)\b[^>]*(?:href|src)="([^"]+)"/g)].map((m) => m[1]);
    for (const l of links) {
      ok(!/bootstrap(?:\.min)?\.(?:css|js)/.test(l), `editor/index.html loads ${l}`);
      ok(!/ui\/(?:theme|shell|components)\.css$/.test(l), `editor/index.html loads ${l} (only ui/tokens.css and ui/chrome.css are allowed)`);
    }
    for (const f of ['ui/index.html', 'ui/app.js', 'ui/theme.css', 'ui/shell.css', 'ui/components.css']) {
      ok(!(await ctx.readText(f)).includes('editor.css'), `${f} references editor.css`);
    }
  },
  async 'section messages: same keys in de and en, all prefixed with the section id'(ctx) {
    for (const s of SECTIONS) {
      const de = await readJson(ctx, `ui/messages/${s.id}.de.json`);
      const en = await readJson(ctx, `ui/messages/${s.id}.en.json`);
      deepEqual(keysOf(en), keysOf(de), `${s.id}: en keys = de keys`);
      for (const k of Object.keys(de)) ok(k.startsWith(`${s.id}.`), `${s.id}.de.json: key '${k}' must start with '${s.id}.'`);
      for (const [k, v] of Object.entries(de)) ok(typeof v === 'string' && v.trim() !== '', `${s.id}.de.json: ${k} empty`);
      for (const [k, v] of Object.entries(en)) ok(typeof v === 'string' && v.trim() !== '', `${s.id}.en.json: ${k} empty`);
    }
  },
  async 'common messages: same keys in de and en; no section prefix; registry titles present'(ctx) {
    const de = await readJson(ctx, 'ui/messages/common.de.json');
    const en = await readJson(ctx, 'ui/messages/common.en.json');
    deepEqual(keysOf(en), keysOf(de));
    const prefixes = SECTIONS.map((s) => `${s.id}.`);
    for (const k of Object.keys(de)) ok(!prefixes.some((p) => k.startsWith(p)), `common key '${k}' uses a section prefix`);
    for (const s of SECTIONS) {
      ok(de[s.titleKey] && en[s.titleKey], `${s.titleKey}`);
      if (s.tab) ok(de[s.tabKey] && en[s.tabKey], `${s.tabKey}`);
    }
    for (const g of GROUPS) if (g.titleKey) ok(de[g.titleKey] && en[g.titleKey], g.titleKey);
    for (const tb of TABS) ok(de[tb.labelKey] && en[tb.labelKey], tb.labelKey);
    // German tab labels fit the tab bar (AUDIT: at most 9 characters)
    for (const tb of TABS) ok([...de[tb.labelKey]].length <= 9, `tab label '${de[tb.labelKey]}' too long`);
  },
  async 'every section has a browser check module (node only)'(ctx) {
    if (ctx.env !== 'node') return;
    for (const s of SECTIONS) {
      const text = await ctx.readText(`../../../../scripts/ui-checks/${s.id}.mjs`);
      ok(text.includes(`id: '${s.id}'`), `scripts/ui-checks/${s.id}.mjs declares id '${s.id}'`);
    }
  },
  async 'the service worker precaches every shared module of the UI (node only)'(ctx) {
    if (ctx.env !== 'node') return;
    const { readdir } = await import('node:fs/promises');
    await import('../../pwa/sw-routes.js');
    const precache = globalThis.InkboardSwRoutes.PRECACHE;
    for (const dir of ['core', 'components']) {
      for (const f of await readdir(new URL(`../${dir}/`, import.meta.url))) {
        if (!f.endsWith('.js') || f === 'mock.js') continue;
        ok(precache.includes(`/ui/${dir}/${f}`), `pwa/sw-routes.js PRECACHE lacks /ui/${dir}/${f}`);
      }
    }
  },
  async 'no UI code writes HTML strings into the DOM (node only)'(ctx) {
    if (ctx.env !== 'node') return;
    const bad = /\.(innerHTML|outerHTML)\s*=|insertAdjacentHTML\s*\(|document\.write\s*\(|createContextualFragment\s*\(/;
    for (const file of await uiSources()) {
      if (file.startsWith('ui/tests/')) continue;
      const text = await ctx.readText(file);
      const lines = text.split('\n').filter((l) => bad.test(l) && !l.trim().startsWith('//') && !l.trim().startsWith('*'));
      deepEqual(lines, [], `${file} writes HTML`);
    }
  },
};
