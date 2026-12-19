// The parallel-work contract (ui/README.md): every section of the registry has all its files, its message keys
// carry its prefix, German and English have the same keys, and no UI code writes HTML strings into the DOM.
import { ok, equal, deepEqual } from './assert.js';
import { SECTIONS, GROUPS, TABS, CORE_ROUTES } from '../sections/index.js';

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
