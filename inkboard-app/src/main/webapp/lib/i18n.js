// i18n: German (default) and English. Flat JSON message files `<base>/<lang>.json`
// ({"editor.save": "Speichern", "x.count": "{n} Widgets"}). The chosen language is stored
// in localStorage. Pure helpers are exported for tests; no DOM access at import time.

export const SUPPORTED_LANGS = ['de', 'en'];
export const DEFAULT_LANG = 'de';
/** One key for the shell (js/i18n.js) and the editor, so a language chosen in one is used by the other. */
export const STORAGE_KEY = 'inkboard.language';
/** The editor's key before 2026-12-07; still read so an earlier choice is not lost. */
export const LEGACY_STORAGE_KEY = 'inkboard.lang';

/** Replaces `{name}` placeholders. Unknown placeholders stay visible. */
export function interpolate(template, params) {
  if (!params) return template;
  return String(template).replace(/\{([A-Za-z0-9_]+)\}/g, (m, k) =>
    Object.prototype.hasOwnProperty.call(params, k) && params[k] !== undefined && params[k] !== null ? String(params[k]) : m,
  );
}

/**
 * Picks the text for `lang` from a LocalizedText ({de: …, en: …}); falls back to de, en, any.
 * Plain strings are returned as they are.
 */
export function pickLocalized(text, lang) {
  if (text === null || text === undefined) return '';
  if (typeof text === 'string') return text;
  if (typeof text !== 'object') return String(text);
  for (const l of [lang, DEFAULT_LANG, 'en']) {
    if (l && typeof text[l] === 'string' && text[l] !== '') return text[l];
  }
  const any = Object.values(text).find((v) => typeof v === 'string');
  return any ?? '';
}

/** Normalizes 'en-US' -> 'en'; unsupported -> null. */
export function normalizeLang(lang, supported = SUPPORTED_LANGS) {
  if (!lang || typeof lang !== 'string') return null;
  const short = lang.toLowerCase().split(/[-_]/)[0];
  return supported.includes(short) ? short : null;
}

/** Stored choice, else the default (German). The browser language is deliberately not used: DE is the product default. */
export function initialLang(storage, supported = SUPPORTED_LANGS, fallback = DEFAULT_LANG) {
  let stored = null;
  try {
    stored = storage ? (storage.getItem(STORAGE_KEY) ?? storage.getItem(LEGACY_STORAGE_KEY)) : null;
  } catch {
    stored = null;
  }
  return normalizeLang(stored, supported) ?? fallback;
}

/**
 * @param {object} opts
 * @param {string} opts.baseUrl directory of the message files, e.g. './messages'
 * @param {Function} [opts.fetch]
 * @param {Storage} [opts.storage] localStorage (or a fake)
 * @param {Document} [opts.document] for `apply()` and <html lang>
 */
export function createI18n(opts = {}) {
  const baseUrl = (opts.baseUrl ?? './messages').replace(/\/$/, '');
  const doFetch = opts.fetch ?? ((...a) => globalThis.fetch(...a));
  const storage = opts.storage ?? safeLocalStorage();
  const doc = opts.document ?? (typeof document !== 'undefined' ? document : null);
  const bundles = {};
  const listeners = new Set();
  const warned = new Set();
  let lang = initialLang(storage);

  async function loadBundle(l) {
    if (bundles[l]) return bundles[l];
    const res = await doFetch(`${baseUrl}/${l}.json`, { cache: 'no-cache' });
    if (!res.ok) throw new Error(`messages ${l}: HTTP ${res.status}`);
    bundles[l] = await res.json();
    return bundles[l];
  }

  function t(key, params) {
    const own = bundles[lang];
    let s = own && Object.prototype.hasOwnProperty.call(own, key) ? own[key] : undefined;
    if (s === undefined) {
      const de = bundles[DEFAULT_LANG];
      s = de && Object.prototype.hasOwnProperty.call(de, key) ? de[key] : undefined;
      if (!warned.has(`${lang}:${key}`)) {
        warned.add(`${lang}:${key}`);
        if (typeof console !== 'undefined') console.warn(`i18n: missing key '${key}' for '${lang}'`);
      }
    }
    return interpolate(s === undefined ? key : s, params);
  }

  /** Translates elements with data-i18n (text), data-i18n-attr="attr:key;attr2:key2". */
  function apply(root) {
    const r = root ?? doc;
    if (!r) return;
    for (const el of r.querySelectorAll('[data-i18n]')) el.textContent = t(el.dataset.i18n);
    for (const el of r.querySelectorAll('[data-i18n-attr]')) {
      for (const pair of el.dataset.i18nAttr.split(';')) {
        const [attr, key] = pair.split(':').map((s) => s.trim());
        if (attr && key) el.setAttribute(attr, t(key));
      }
    }
    if (doc && (!root || root === doc)) doc.documentElement.lang = lang;
  }

  return {
    t,
    apply,
    pick: (text) => pickLocalized(text, lang),
    get lang() {
      return lang;
    },
    supported: [...SUPPORTED_LANGS],
    /** Loads the current language (and German as fallback). */
    async init() {
      await loadBundle(DEFAULT_LANG);
      if (lang !== DEFAULT_LANG) await loadBundle(lang);
      return lang;
    },
    async setLang(next) {
      const l = normalizeLang(next);
      if (!l) throw new Error(`unsupported language: ${next}`);
      await loadBundle(l);
      lang = l;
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
    /** For tests: inject a bundle without fetching. */
    addBundle(l, messages) {
      bundles[l] = messages;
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
