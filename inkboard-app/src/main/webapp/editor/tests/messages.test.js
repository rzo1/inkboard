import { deepEqual, ok } from './assert.js';

// Every source file that calls t('literal.key').
const SOURCES = [
  'editor/editor.js',
  'editor/grid-view.js',
  'editor/inspector.js',
  'editor/page-list.js',
  'editor/palette.js',
  'editor/preview-pane.js',
  'editor/playlist-editor.js',
  'lib/forms.js',
  'pwa/install.js',
];

export const tests = {
  async 'DE and EN message files have the same keys'(ctx) {
    const de = JSON.parse(await ctx.readText('editor/messages/de.json'));
    const en = JSON.parse(await ctx.readText('editor/messages/en.json'));
    deepEqual(Object.keys(en).sort(), Object.keys(de).sort());
    for (const [k, v] of Object.entries(de)) ok(typeof v === 'string' && v.length > 0, `de ${k} empty`);
    for (const [k, v] of Object.entries(en)) ok(typeof v === 'string' && v.length > 0, `en ${k} empty`);
  },
  async 'placeholders match between DE and EN'(ctx) {
    const de = JSON.parse(await ctx.readText('editor/messages/de.json'));
    const en = JSON.parse(await ctx.readText('editor/messages/en.json'));
    const ph = (s) => (s.match(/\{\w+\}/g) || []).sort();
    for (const k of Object.keys(de)) deepEqual(ph(en[k] || ''), ph(de[k]), k);
  },
  async 'every literal t() key and data-i18n key exists'(ctx) {
    const de = JSON.parse(await ctx.readText('editor/messages/de.json'));
    const missing = [];
    for (const file of SOURCES) {
      const src = await ctx.readText(file);
      for (const m of src.matchAll(/\bt\(\s*'([a-zA-Z0-9_.]+)'/g)) if (!(m[1] in de)) missing.push(`${file}: ${m[1]}`);
    }
    const html = await ctx.readText('editor/index.html');
    for (const m of html.matchAll(/data-i18n="([^"]+)"/g)) if (!(m[1] in de)) missing.push(`index.html: ${m[1]}`);
    for (const m of html.matchAll(/data-i18n-attr="([^"]+)"/g)) {
      for (const pair of m[1].split(';')) {
        const key = pair.split(':')[1];
        if (!(key in de)) missing.push(`index.html: ${key}`);
      }
    }
    // dynamic keys built from enumerations
    for (const k of ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN']) {
      for (const p of ['weekday.short.', 'weekday.long.']) if (!(p + k in de)) missing.push(p + k);
    }
    for (const kind of ['network', 'unauthorized', 'password_change_required', 'csrf', 'forbidden', 'not_found', 'conflict', 'validation', 'rate_limited', 'server', 'unknown']) {
      if (!(`error.${kind}` in de)) missing.push(`error.${kind}`);
    }
    for (const code of ['required', 'notANumber', 'notInteger', 'min', 'max', 'minLength', 'maxLength', 'invalidOption', 'minItems', 'maxItems', 'unknownPerson']) {
      if (!(`form.error.${code}` in de)) missing.push(`form.error.${code}`);
    }
    for (const code of ['invalidTime', 'emptyWindow', 'noWeekdays', 'invalidWeekday', 'duplicateWeekday']) {
      if (!(`playlist.error.${code}` in de)) missing.push(`playlist.error.${code}`);
    }
    for (const code of ['unknownType', 'outOfBounds', 'belowMinSize', 'aboveMaxSize', 'overlap']) {
      if (!(`layout.problem.${code}` in de)) missing.push(`layout.problem.${code}`);
    }
    deepEqual(missing, []);
  },
};
