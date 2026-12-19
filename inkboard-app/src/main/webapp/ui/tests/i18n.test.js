import { ok, equal, deepEqual, rejects } from './assert.js';
import { createUiI18n, STORAGE_KEY } from '../core/i18n.js';

function memoryStorage(init = {}) {
  const m = new Map(Object.entries(init));
  return { getItem: (k) => (m.has(k) ? m.get(k) : null), setItem: (k, v) => m.set(k, String(v)), map: m };
}

/** fetch double serving `files` = {'common.de': {...}} and counting requests. */
function fakeFetch(files) {
  const calls = [];
  const fn = async (url) => {
    calls.push(url);
    const m = String(url).match(/\/([a-z0-9-]+)\.(de|en)\.json$/);
    const data = m && files[`${m[1]}.${m[2]}`];
    if (!data) return new Response('nope', { status: 404 });
    return new Response(JSON.stringify(data), { status: 200 });
  };
  fn.calls = calls;
  return fn;
}

const FILES = {
  'common.de': { 'common.save': 'Speichern', 'common.n.one': '{n} Eintrag', 'common.n.other': '{n} Einträge', 'only.de': 'nur deutsch' },
  'common.en': { 'common.save': 'Save', 'common.n.one': '{n} entry', 'common.n.other': '{n} entries' },
  'meals.de': { 'meals.title': 'Essensplan', 'meals.slot': 'Mahlzeit {name}' },
  'meals.en': { 'meals.title': 'Meal plan', 'meals.slot': 'Meal {name}' },
};

const silence = async (fn) => {
  const warn = console.warn;
  console.warn = () => {};
  try {
    return await fn();
  } finally {
    console.warn = warn;
  }
};

export const tests = {
  async 'loads namespaces per language and merges them'() {
    const fetch = fakeFetch(FILES);
    const i18n = createUiI18n({ baseUrl: 'http://x/messages', fetch, storage: memoryStorage(), document: null });
    equal(i18n.lang, 'de');
    await i18n.load('common');
    await i18n.load('meals');
    equal(i18n.t('common.save'), 'Speichern');
    equal(i18n.t('meals.slot', { name: 'Abend' }), 'Mahlzeit Abend');
    deepEqual(i18n.namespaces, ['common', 'meals']);
    // German only: one request per namespace
    equal(fetch.calls.length, 2);
    ok(fetch.calls[0].endsWith('/messages/common.de.json'), fetch.calls[0]);
  },
  async 'loading twice fetches once (also when concurrent)'() {
    const fetch = fakeFetch(FILES);
    const i18n = createUiI18n({ baseUrl: 'http://x/messages/', fetch, storage: memoryStorage(), document: null });
    await Promise.all([i18n.load('meals'), i18n.load('meals')]);
    await i18n.load('meals');
    equal(fetch.calls.length, 1);
  },
  async 'English loads German as fallback; a key missing in English falls back and is recorded'() {
    const fetch = fakeFetch(FILES);
    const i18n = createUiI18n({ baseUrl: 'http://x/messages', fetch, storage: memoryStorage({ [STORAGE_KEY]: 'en' }), document: null });
    equal(i18n.lang, 'en');
    await i18n.load('common');
    equal(i18n.t('common.save'), 'Save');
    await silence(() => equal(i18n.t('only.de'), 'nur deutsch'));
    deepEqual(i18n.missing, ['en:only.de']);
    await silence(() => equal(i18n.t('no.such.key'), 'no.such.key'));
    ok(i18n.missing.includes('en:no.such.key'));
  },
  async 'setLang loads every loaded namespace in the new language and stores the choice'() {
    const fetch = fakeFetch(FILES);
    const storage = memoryStorage();
    const i18n = createUiI18n({ baseUrl: 'http://x/messages', fetch, storage, document: null });
    await i18n.load('common');
    await i18n.load('meals');
    let changed = null;
    i18n.onChange((l) => {
      changed = l;
    });
    await i18n.setLang('en');
    equal(i18n.t('meals.title'), 'Meal plan');
    equal(storage.map.get(STORAGE_KEY), 'en');
    equal(changed, 'en');
    equal(i18n.locale, 'en-GB');
    await rejects(() => i18n.setLang('fr'));
  },
  async 'a missing message file rejects (a section without its files is a bug)'() {
    const i18n = createUiI18n({ baseUrl: 'http://x/messages', fetch: fakeFetch(FILES), storage: memoryStorage(), document: null });
    await rejects(() => i18n.load('nosuch'));
    await rejects(() => i18n.load('../evil'));
  },
  async 'plural forms through Intl.PluralRules'() {
    const i18n = createUiI18n({ baseUrl: 'http://x/messages', fetch: fakeFetch(FILES), storage: memoryStorage(), document: null });
    await i18n.load('common');
    equal(i18n.tn('common.n', 1), '1 Eintrag');
    equal(i18n.tn('common.n', 3), '3 Einträge');
    equal(i18n.tn('common.n', 1234), '1.234 Einträge');
    await i18n.setLang('en');
    equal(i18n.tn('common.n', 1), '1 entry');
  },
  async 'the ?lang start language overrides the stored one'() {
    const i18n = createUiI18n({ baseUrl: 'http://x/messages', fetch: fakeFetch(FILES), storage: memoryStorage({ [STORAGE_KEY]: 'de' }), document: null, lang: 'en' });
    equal(i18n.lang, 'en');
  },
};
