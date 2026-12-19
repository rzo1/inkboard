// Section navigation of the PWA shell (js/sections.js and the registry in js/app.js).
import { deepEqual, equal, ok } from './assert.js';
import { parseHash, resolveSection, sectionHref } from '../../js/sections.js';

/** The section names of the registry in js/app.js, in nav order (read from the source: app.js needs a DOM). */
async function registryNames(ctx) {
  const app = await ctx.readText('js/app.js');
  const block = /const SECTIONS = new Map\(\[\n([\s\S]*?)\n\]\);/.exec(app);
  ok(block, 'app.js declares the SECTIONS registry');
  return [...block[1].matchAll(/^\s*\['([a-z][a-z0-9-]*)',/gm)].map((m) => m[1]);
}

export const tests = {
  'parseHash splits section and sub path'() {
    deepEqual(parseHash('#/meals/2026-W50'), { name: 'meals', sub: '2026-W50' });
    deepEqual(parseHash('#/meals/'), { name: 'meals', sub: null });
    deepEqual(parseHash('#/meals'), { name: 'meals', sub: null });
    deepEqual(parseHash('#meals'), { name: 'meals', sub: null });
    deepEqual(parseHash('#/a/b/c'), { name: 'a', sub: 'b/c' });
    deepEqual(parseHash(''), { name: '', sub: null });
    deepEqual(parseHash('#'), { name: '', sub: null });
    deepEqual(parseHash(undefined), { name: '', sub: null });
  },
  'resolveSection falls back to the first section, without the sub path'() {
    const registry = new Map([['targets', 1], ['meals', 2], ['weather', 3]]);
    deepEqual(resolveSection(registry, '#/meals/2026-W50'), { name: 'meals', sub: '2026-W50' });
    deepEqual(resolveSection(registry, '#/weather'), { name: 'weather', sub: null });
    deepEqual(resolveSection(registry, ''), { name: 'targets', sub: null });
    deepEqual(resolveSection(registry, '#/nope/x'), { name: 'targets', sub: null });
    deepEqual(resolveSection(registry, '#/constructor'), { name: 'targets', sub: null });
    deepEqual(resolveSection(registry, '#/__proto__'), { name: 'targets', sub: null });
    equal(sectionHref('meals'), '#/meals');
  },
  async 'the registry lists every section once, and each has a nav label in DE and EN'(ctx) {
    const names = await registryNames(ctx);
    equal(names[0], 'targets', 'targets is the default section');
    for (const name of ['targets', 'persons', 'calendars', 'todos', 'meals', 'weather', 'messages', 'status', 'settings']) ok(names.includes(name), `section ${name} registered`);
    equal(new Set(names).size, names.length, 'no duplicate section');
    for (const lang of ['de', 'en']) {
      const messages = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      deepEqual(names.filter((n) => !(`nav.${n}` in messages)), [], `nav labels missing in ${lang}.json`);
    }
  },
  async 'one nav element, links generated from the registry, styled once'(ctx) {
    const html = await ctx.readText('index.html');
    equal((html.match(/<nav\b/g) || []).length, 1, 'exactly one <nav>');
    ok(/<nav id="nav" class="nav" hidden><\/nav>/.test(html), 'the nav starts hidden and empty');
    ok(!/data-route|data-section/.test(html), 'no per-section markup in index.html');
    const app = await ctx.readText('js/app.js');
    ok(app.includes('renderNav(session.authenticated && !session.passwordChangeRequired, section.name)'),
      'nav hidden while logged out and during the forced password change');
    const mealCss = await ctx.readText('css/mealplan.css');
    ok(!/(^|[\s,}])\.nav\b/m.test(mealCss), 'mealplan.css does not style .nav');
    const messagesCss = await ctx.readText('messages/messages.css');
    ok(!/(^|[\s,}])\.nav\b/m.test(messagesCss), 'messages.css does not style .nav');
    ok(/const PAGES = \[\['editor', 'editor\/index.html'\]\];/.test(app), 'the layout editor link follows the sections');
    const appCss = await ctx.readText('css/app.css');
    equal((appCss.match(/^\.nav \{/gm) || []).length, 1, 'one .nav rule in app.css');
    ok(/\.nav a \{[^}]*min-height: 44px/.test(appCss), '44 px touch targets');
    ok(/\.nav \{[^}]*flex-wrap: wrap/.test(appCss), 'the nav wraps');
  },
  async 'the service worker shell lists every module of the PWA'() {
    // one worker for shell and editor (/sw.js imports pwa/service-worker.js); its precache list is in sw-routes.js
    await import('../../pwa/sw-routes.js');
    const precache = globalThis.InkboardSwRoutes.PRECACHE;
    for (const file of ['/js/app.js', '/js/sections.js', '/js/views.js', '/js/mealplan.js', '/js/mealplan-model.js',
      '/js/weather.js', '/js/weather-warnings.js', '/js/persons.js', '/js/calendars.js', '/js/status.js', '/js/todos.js', '/js/transit.js',
      '/js/settings.js', '/js/target-model.js', '/js/text-limits.js', '/css/app.css', '/css/mealplan.css',
      '/messages/messages.css', '/messages/messages-view.js', '/messages/rich-editor.js', '/messages/rich-model.js',
      '/messages/schedule.js', '/messages/warnings.js', '/messages/addressees.js', '/i18n/de.json', '/i18n/en.json']) {
      ok(precache.includes(file), `the service worker precaches ${file}`);
    }
  },
};
