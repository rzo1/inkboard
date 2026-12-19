// The waste collection section (js/waste.js): registry, precache, translations, leave guard.
import { deepEqual, ok } from './assert.js';

export const tests = {
  async 'the waste section is registered, precached and has a nav label'(ctx) {
    const app = await ctx.readText('js/app.js');
    ok(app.includes("['waste', (root) => renderWaste(root)],"), 'section registered');
    ok(app.includes("import {renderWaste} from './waste.js';"), 'module imported');
    await import('../../pwa/sw-routes.js');
    ok(globalThis.InkboardSwRoutes.PRECACHE.includes('/js/waste.js'), 'precached');
  },
  async 'every waste.* key used in waste.js exists in German and English'(ctx) {
    const source = await ctx.readText('js/waste.js');
    const used = new Set([...source.matchAll(/t\('(waste\.[A-Za-z0-9_.]+)'/g)].map((m) => m[1]).filter((key) => !key.endsWith('.')));
    // keys built at run time
    used.add('waste.refreshResult.failed');
    used.add('waste.refreshResult.busy');
    ok(used.size > 30, 'keys found');
    for (const lang of ['de', 'en']) {
      const messages = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      deepEqual([...used].filter((key) => !(key in messages)), [], `missing in ${lang}.json`);
    }
    const de = Object.keys(JSON.parse(await ctx.readText('i18n/de.json'))).filter((k) => k.startsWith('waste.'));
    const en = Object.keys(JSON.parse(await ctx.readText('i18n/en.json'))).filter((k) => k.startsWith('waste.'));
    deepEqual(de.sort(), en.sort(), 'same waste keys in both languages');
  },
  async 'the view guards unsaved input and never shows a stored password'(ctx) {
    const source = await ctx.readText('js/waste.js');
    ok(source.includes('setLeaveGuard(() => formsDirty(root))'), 'leave guard');
    ok(!/hasPassword\s*\?\s*s\.password/.test(source) && !source.includes('.password,'), 'no password echo');
    ok(!/innerHTML/.test(source), 'no innerHTML');
  },
  async 'a rules conflict shows the current rules instead of keeping the stale revision'(ctx) {
    const source = await ctx.readText('js/waste.js');
    ok(!source.includes("throw new Error(t('waste.rulesConflict'))"), 'no message-only conflict');
    ok(/async function reloadRules\(\)[\s\S]*?api\('GET', '\/admin\/waste\/rules'\)[\s\S]*?t\('waste\.rulesConflict'\)/
      .test(source), 'reloads the rules with the conflict message');
    ok(source.includes('ruleSet.revision !== shownRulesRevision || !formsDirty(rulesSlot)'),
      'unsaved rule edits survive saving another form of the section');
  },
};
