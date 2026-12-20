// i18n of the admin UI: German (default) and English, one flat JSON file per namespace and language:
// ui/messages/<namespace>.<lang>.json. `common` holds the shared strings (shell, components, auth, errors); every
// section has its own namespace (= section id) whose keys all start with `<id>.`. The loader merges all loaded
// namespaces into one bundle per language. German is always loaded as the fallback.
//
// Pure module apart from the injected fetch/storage/document: unit tested under node (ui/tests/i18n.test.js).

import { interpolate, normalizeLang, initialLang, pickLocalized, STORAGE_KEY, DEFAULT_LANG, SUPPORTED_LANGS } from '../../lib/i18n.js';

export { STORAGE_KEY, DEFAULT_LANG, SUPPORTED_LANGS };

/** Locale used for Intl formatting per UI language. */
export const LOCALES = { de: 'de-DE', en: 'en-GB' };

/**
 * @param {object} [o]
 * @param {string} [o.baseUrl] directory of the message files (default: ui/messages next to this module)
 * @param {Function} [o.fetch]
 * @param {Storage|null} [o.storage]
 * @param {Document|null} [o.document]
 * @param {string} [o.lang] start language (overrides the stored choice)
 */
export function createUiI18n(o = {}) {
  const baseUrl = String(o.baseUrl ?? new URL('../messages/', import.meta.url).href).replace(/\/?$/, '/');
  const doFetch = o.fetch ?? ((...a) => globalThis.fetch(...a));
  const storage = o.storage !== undefined ? o.storage : safeLocalStorage();
  const doc = o.document !== undefined ? o.document : (typeof document !== 'undefined' ? document : null);
  /** lang -> namespace -> messages */
  const files = { de: new Map(), en: new Map() };
  /** lang -> merged messages */
  const merged = { de: {}, en: {} };
  const namespaces = [];
  const pending = new Map();
  const listeners = new Set();
  const missing = new Set();
  let lang = normalizeLang(o.lang) ?? initialLang(storage);

  function remerge(l) {
    const out = {};
    for (const ns of namespaces) Object.assign(out, files[l].get(ns) ?? {});
    merged[l] = out;
  }

  async function loadFile(ns, l) {
    if (files[l].has(ns)) return;
    const key = `${ns}.${l}`;
    if (!pending.has(key)) {
      pending.set(key, (async () => {
        const res = await doFetch(`${baseUrl}${ns}.${l}.json`, { cache: 'no-cache' });
        // loadFailure: the file could not be fetched (5xx, proxy error, 404 of a stale deploy); a section shows it like
        // a failed module import ("Keine Verbindung zum Server", core/section-css.js sectionLoadError)
        if (!res.ok) throw Object.assign(new Error(`messages ${ns}.${l}: HTTP ${res.status}`), { status: res.status, loadFailure: true });
        const data = await res.json();
        if (!data || typeof data !== 'object' || Array.isArray(data)) throw new Error(`messages ${ns}.${l}: not an object`);
        files[l].set(ns, data);
      })().finally(() => pending.delete(key)));
    }
    await pending.get(key);
  }

  /** Loads a namespace for German and the current language (idempotent). */
  async function load(ns) {
    if (!/^[a-z][a-z0-9-]*$/.test(ns)) throw new Error(`bad namespace: ${ns}`);
    await Promise.all([loadFile(ns, DEFAULT_LANG), lang !== DEFAULT_LANG ? loadFile(ns, lang) : null]);
    if (!namespaces.includes(ns)) namespaces.push(ns);
    remerge(DEFAULT_LANG);
    if (lang !== DEFAULT_LANG) remerge(lang);
  }

  function lookup(key) {
    const own = merged[lang];
    if (Object.prototype.hasOwnProperty.call(own, key)) return own[key];
    const de = merged[DEFAULT_LANG];
    if (!missing.has(`${lang}:${key}`)) {
      missing.add(`${lang}:${key}`);
      if (typeof console !== 'undefined') console.warn(`i18n: missing key '${key}' for '${lang}'`);
    }
    return Object.prototype.hasOwnProperty.call(de, key) ? de[key] : undefined;
  }

  /** Message for `key` with `{name}` placeholders; the key itself if it is unknown (and recorded in `missing`). */
  function t(key, params) {
    const s = lookup(key);
    return interpolate(s === undefined ? key : s, params);
  }

  /**
   * Plural form: picks `<key>.one` / `<key>.other` (Intl.PluralRules of the language; `.zero` if present and n = 0)
   * and passes `n` (formatted) plus `params`.
   */
  function tn(key, n, params = {}) {
    const rules = new Intl.PluralRules(LOCALES[lang] ?? lang);
    let form = rules.select(n);
    if (n === 0 && has(`${key}.zero`)) form = 'zero';
    if (!has(`${key}.${form}`)) form = 'other';
    return t(`${key}.${form}`, { n: new Intl.NumberFormat(LOCALES[lang] ?? lang).format(n), ...params });
  }

  function has(key) {
    return Object.prototype.hasOwnProperty.call(merged[lang], key) || Object.prototype.hasOwnProperty.call(merged[DEFAULT_LANG], key);
  }

  /** Translates `[data-i18n]` (text) and `[data-i18n-attr="attr:key;attr2:key2"]` below `root`. */
  function apply(root) {
    const r = root ?? doc;
    if (!r) return;
    for (const el of r.querySelectorAll('[data-i18n]')) el.textContent = t(el.dataset.i18n);
    for (const el of r.querySelectorAll('[data-i18n-attr]')) {
      for (const pair of el.dataset.i18nAttr.split(';')) {
        const [attr, k] = pair.split(':').map((s) => s.trim());
        if (attr && k) el.setAttribute(attr, t(k));
      }
    }
    if (doc && (!root || root === doc)) doc.documentElement.lang = lang;
  }

  return {
    t,
    tn,
    has,
    apply,
    load,
    pick: (text) => pickLocalized(text, lang),
    get lang() {
      return lang;
    },
    /** Intl locale of the current language ('de-DE' / 'en-GB'). */
    get locale() {
      return LOCALES[lang] ?? lang;
    },
    /** Loaded namespaces in load order. */
    get namespaces() {
      return [...namespaces];
    },
    /** Keys looked up but not found, as 'lang:key' (the browser checks fail on any). */
    get missing() {
      return [...missing];
    },
    supported: [...SUPPORTED_LANGS],
    /** Switches the language: loads every namespace loaded so far in the new language, stores the choice. */
    async setLang(next) {
      const l = normalizeLang(next);
      if (!l) throw new Error(`unsupported language: ${next}`);
      await Promise.all(namespaces.map((ns) => loadFile(ns, l)));
      lang = l;
      remerge(l);
      try {
        storage?.setItem(STORAGE_KEY, l);
      } catch {
        /* private mode: keep in memory */
      }
      if (doc) doc.documentElement.lang = l;
      for (const fn of listeners) fn(l);
      return l;
    },
    onChange(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
    /** For tests: inject a namespace without fetching. */
    addNamespace(ns, l, messages) {
      files[l].set(ns, messages);
      if (!namespaces.includes(ns)) namespaces.push(ns);
      remerge(l);
    },
  };
}

function safeLocalStorage() {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}
