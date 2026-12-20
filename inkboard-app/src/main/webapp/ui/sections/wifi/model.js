// Pure logic of the section "WLAN für Gäste" (wifi): the same rules as the server's WifiInput / WifiSecurity
// (inkboard-module-wifi), the request bodies and the mapping of the server's validation texts to message keys.
// No DOM, so it runs under node.
//
// The password is write-only: the server never sends it back (`hasPassword` only). An empty password field keeps the
// stored one; choosing "open" (nopass) removes it.

/** The security types in display order (wire names of the QR code's T: field). */
export const SECURITY = ['WPA', 'SAE', 'WEP', 'nopass'];

export const MAX_NAME = 100;
export const MAX_SSID_BYTES = 32;
export const MAX_PASSWORD = 64;
/** WifiNetworkService.MAX_NETWORKS */
export const MAX_NETWORKS = 20;

/** UTF-8 length of a text (an SSID has at most 32 bytes; umlauts count twice). */
export function utf8Length(text) {
  return new TextEncoder().encode(String(text ?? '')).length;
}

/** C0 and C1 control characters and DEL (WifiInput.hasControl). */
export function hasControl(text) {
  return /[\u0000-\u001f\u007f-\u009f]/.test(String(text ?? ''));
}

/** A lone surrogate cannot be encoded in UTF-8 (the server answers "contains invalid characters"). */
function hasLoneSurrogate(text) {
  return /[\ud800-\udbff](?![\udc00-\udfff])|(?<![\ud800-\udbff])[\udc00-\udfff]/.test(text);
}

/**
 * Whether Android would read a value differently from the code: it strips double quotes around a value (AOSP
 * addQuotationIfNeeded). Only a warning; the value is saved and encoded as typed.
 */
export function androidStripsQuotes(value) {
  const text = String(value ?? '');
  return text.length >= 2 && text.startsWith('"') && text.endsWith('"');
}

/** Problem code of a name ('required' | 'tooLong' | 'control') or null. Trimmed like the server. */
export function nameProblem(value) {
  const name = String(value ?? '').trim();
  if (!name) return 'required';
  if (name.length > MAX_NAME) return 'tooLong';
  if (hasControl(name)) return 'control';
  return null;
}

/** Problem code of an SSID ('required' | 'control' | 'encoding' | 'tooLong') or null. Not trimmed: spaces count. */
export function ssidProblem(value) {
  const ssid = String(value ?? '');
  if (!ssid.trim()) return 'required';
  if (hasControl(ssid)) return 'control';
  if (hasLoneSurrogate(ssid)) return 'encoding';
  if (utf8Length(ssid) > MAX_SSID_BYTES) return 'tooLong';
  return null;
}

const isHex = (s) => /^[0-9a-fA-F]*$/.test(s);
const printableAscii = (s) => /^[\x20-\x7e]*$/.test(s);

/**
 * Problem code of a password for a security type (WifiSecurity.passwordProblem), or null.
 *
 * @param {string} security WPA | SAE | WEP | nopass
 * @param {string} typed the typed password ('' = none typed)
 * @param {{hasStored?: boolean}} [o] whether a stored password exists (an empty field keeps it)
 * @returns {null|'required'|'tooLongInput'|'wpaLength'|'wpaHex'|'wpaAscii'|'saeLength'|'saeAscii'|'wep'}
 */
export function passwordProblem(security, typed, o = {}) {
  const password = String(typed ?? '');
  if (security === 'nopass') return null; // the field is hidden; an open network sends no password
  if (!password) return o.hasStored ? null : 'required';
  if (password.length > MAX_PASSWORD) return 'tooLongInput';
  if (security === 'SAE') {
    if (password.length < 8 || password.length > 63) return 'saeLength';
    return printableAscii(password) ? null : 'saeAscii';
  }
  if (security === 'WPA') {
    if (password.length === 64) return isHex(password) ? null : 'wpaHex';
    if (password.length < 8 || password.length > 63) return 'wpaLength';
    return printableAscii(password) ? null : 'wpaAscii';
  }
  // WEP
  const n = password.length;
  if ((n === 10 || n === 26) && isHex(password)) return null;
  if ((n === 5 || n === 13) && printableAscii(password)) return null;
  return 'wep';
}

/**
 * The request body of the network form (POST or PUT without the version). A typed password is sent (set); an empty
 * field is left out, which keeps the stored one (a new network sends null, the server then asks for one). An open
 * network sends null to remove a stored password. The SSID is sent exactly as typed (spaces are part of a name).
 *
 * @param {{name: string, ssid: string, security: string, password: string, hidden: boolean}} values
 * @param {object|null} existing the stored network (null when creating)
 */
export function networkBody(values, existing) {
  const data = { name: String(values.name ?? '').trim(), ssid: String(values.ssid ?? ''), security: values.security, hidden: !!values.hidden };
  if (values.security === 'nopass') {
    if (existing && existing.hasPassword) data.password = null;
  } else if (values.password) {
    data.password = values.password;
  } else if (!existing) {
    data.password = null;
  }
  return data;
}

/** The network the form continues from after a failed save: on a 409 edit conflict the server's current state. */
export function afterConflict(network, error) {
  return error && error.kind === 'conflict' && error.current && typeof error.current === 'object' ? error.current : network;
}

/** Networks sorted by name like the server (case-insensitive, then by id). */
export function sortNetworks(networks) {
  return [...(networks ?? [])].sort((a, b) => String(a.name).localeCompare(String(b.name), 'de', { sensitivity: 'base' })
    || String(a.id).localeCompare(String(b.id)));
}

/** Path of the server-rendered QR widget of a stored network (the version makes a changed network a new URL). */
export function previewPath(network) {
  return `/api/admin/wifi/networks/${encodeURIComponent(network.id)}/preview.png`;
}

/** Query of the preview: 6×5 cells like the old view, the UI language, the version. */
export function previewQuery(network, lang) {
  return { w: 6, h: 5, lang: lang === 'en' ? 'en' : 'de', v: String(network.version ?? 0) };
}

/** Message key (without the 'wifi.' prefix) of a field problem code. */
export const PROBLEM_KEYS = {
  name: { required: 'error.nameRequired', tooLong: 'error.nameLong', control: 'error.control' },
  ssid: { required: 'error.ssidRequired', tooLong: 'error.ssidLong', control: 'error.control', encoding: 'error.ssidEncoding' },
  password: {
    required: 'error.passwordRequired', tooLongInput: 'error.passwordTooLong', wpaLength: 'error.wpaLength',
    wpaHex: 'error.wpaHex', wpaAscii: 'error.ascii', saeLength: 'error.saeLength', saeAscii: 'error.ascii',
    wep: 'error.wep', open: 'error.openPassword', reenter: 'error.reenter',
  },
  security: { invalid: 'error.security' },
  hidden: { invalid: 'error.invalid' },
};

/**
 * The server's validation texts (`fields: {password: 'a WPA passphrase has 8 to 63 characters …'}`, English
 * sentences of WifiInput / WifiSecurity / WifiNetworkService) as problem codes per field. Unknown texts become
 * 'invalid' (shown as the generic message), so a changed server text never shows English in the German UI.
 *
 * @returns {Record<string, string>} field -> problem code
 */
export function serverProblems(fields) {
  const out = {};
  for (const [field, raw] of Object.entries(fields ?? {})) {
    const text = String(raw ?? '');
    out[field] = classify(field, text);
  }
  return out;
}

function classify(field, text) {
  if (field === 'name') {
    if (/required/.test(text)) return 'required';
    if (/at most/.test(text)) return 'tooLong';
    if (/control/.test(text)) return 'control';
  } else if (field === 'ssid') {
    if (/required/.test(text)) return 'required';
    if (/bytes/.test(text)) return 'tooLong';
    if (/control/.test(text)) return 'control';
    if (/invalid characters/.test(text)) return 'encoding';
  } else if (field === 'password') {
    if (/cannot be read|does not suit/.test(text)) return 'reenter';
    if (/open network/.test(text)) return 'open';
    if (/required/.test(text)) return 'required';
    if (/at most/.test(text)) return 'tooLongInput';
    if (/WEP/.test(text)) return 'wep';
    if (/SAE/.test(text)) return /ASCII/.test(text) ? 'saeAscii' : 'saeLength';
    if (/hex digits \(a raw WPA key\)/.test(text)) return 'wpaHex';
    if (/ASCII/.test(text)) return 'wpaAscii';
    if (/8 to 63/.test(text)) return 'wpaLength';
  } else if (field === 'security') {
    return 'invalid';
  }
  return 'invalid';
}

/** The i18n key ('wifi.…') of a field problem code; generic for unknown ones. */
export function problemKey(field, code) {
  const key = PROBLEM_KEYS[field]?.[code];
  return key ? `wifi.${key}` : 'common.validation.invalid';
}
