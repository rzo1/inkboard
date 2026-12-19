import { equal, ok, rejects } from './assert.js';
import { interpolate, pickLocalized, normalizeLang, initialLang, createI18n, STORAGE_KEY } from '../../lib/i18n.js';

function memoryStorage(init = {}) {
  const m = new Map(Object.entries(init));
  return { getItem: (k) => (m.has(k) ? m.get(k) : null), setItem: (k, v) => m.set(k, String(v)), map: m };
}

function fakeFetch(bundles) {
  return async (url) => {
    const lang = url.match(/\/(\w+)\.json$/)[1];
    if (!bundles[lang]) return new Response('nope', { status: 404 });
    return new Response(JSON.stringify(bundles[lang]), { status: 200 });
  };
}

export const tests = {
  'interpolate replaces named placeholders'() {
    equal(interpolate('Hallo {name}, {n} neu', { name: 'Anna', n: 3 }), 'Hallo Anna, 3 neu');
    equal(interpolate('{missing} bleibt', {}), '{missing} bleibt');
    equal(interpolate('null {x}', { x: null }), 'null {x}');
    equal(interpolate('no params'), 'no params');
  },
  'pickLocalized: language, then de, en, any'() {
    equal(pickLocalized({ de: 'Uhr', en: 'Clock' }, 'en'), 'Clock');
    equal(pickLocalized({ de: 'Uhr', en: 'Clock' }, 'fr'), 'Uhr');
    equal(pickLocalized({ en: 'Clock' }, 'de'), 'Clock');
    equal(pickLocalized({ fr: 'Horloge' }, 'de'), 'Horloge');
    equal(pickLocalized('plain', 'de'), 'plain');
    equal(pickLocalized(null, 'de'), '');
  },
  'normalizeLang'() {
    equal(normalizeLang('en-US'), 'en');
    equal(normalizeLang('DE_at'), 'de');
    equal(normalizeLang('fr'), null);
    equal(normalizeLang(undefined), null);
  },
  'initial language: stored choice, else German'() {
    equal(initialLang(memoryStorage()), 'de');
    equal(initialLang(memoryStorage({ [STORAGE_KEY]: 'en' })), 'en');
    equal(initialLang(memoryStorage({ [STORAGE_KEY]: 'xx' })), 'de');
    equal(initialLang({ getItem() { throw new Error('private mode'); } }), 'de');
  },
  async 't(): current language, German fallback, key as last resort'() {
    const storage = memoryStorage({ [STORAGE_KEY]: 'en' });
    const i18n = createI18n({ baseUrl: '/m', fetch: fakeFetch({ de: { a: 'A-de', b: 'B-de {x}' }, en: { a: 'A-en' } }), storage, document: null });
    await i18n.init();
    equal(i18n.lang, 'en');
    equal(i18n.t('a'), 'A-en');
    equal(i18n.t('b', { x: 1 }), 'B-de 1');
    equal(i18n.t('zzz'), 'zzz');
  },
  async 'setLang stores the choice and notifies listeners'() {
    const storage = memoryStorage();
    const i18n = createI18n({ baseUrl: '/m', fetch: fakeFetch({ de: { a: 'A-de' }, en: { a: 'A-en' } }), storage, document: null });
    await i18n.init();
    equal(i18n.t('a'), 'A-de');
    let seen = null;
    i18n.onChange((l) => { seen = l; });
    await i18n.setLang('en');
    equal(seen, 'en');
    equal(storage.map.get(STORAGE_KEY), 'en');
    equal(i18n.t('a'), 'A-en');
    equal(i18n.pick({ de: 'x', en: 'y' }), 'y');
    await rejects(() => i18n.setLang('fr'));
    ok(i18n.lang === 'en');
  },
};
