// i18n: German (default) and English; all strings live in /i18n/<lang>.json.
// The chosen language is stored under the same key as in the layout editor (lib/i18n.js).
import {STORAGE_KEY, initialLang} from '../lib/i18n.js';

const SUPPORTED = ['de', 'en'];
let messages = {};
let language = 'de';

export function currentLanguage() {
  return language;
}

export function initialLanguage() {
  return initialLang(localStorage);
}

export async function setLanguage(lang) {
  language = SUPPORTED.includes(lang) ? lang : 'de';
  const response = await fetch(`i18n/${language}.json`, {cache: 'no-cache'});
  messages = await response.json();
  localStorage.setItem(STORAGE_KEY, language);
  document.documentElement.lang = language;
}

/** The message for a key; {name} placeholders are replaced by params.name. Unknown keys show as ??key??. */
export function t(key, params = {}) {
  const text = messages[key];
  if (text === undefined) {
    return `??${key}??`;
  }
  return text.replace(/\{(\w+)\}/g, (match, name) => (name in params ? String(params[name]) : match));
}

/** A date/time in the current language. */
export function formatDateTime(iso) {
  if (!iso) {
    return t('common.never');
  }
  return new Intl.DateTimeFormat(language === 'de' ? 'de-DE' : 'en-GB',
    {dateStyle: 'short', timeStyle: 'short'}).format(new Date(iso));
}
