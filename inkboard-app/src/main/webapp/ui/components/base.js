// Shared state of the component library: the i18n instance and the clock. The app configures it once at boot
// (ui/app.js); tests configure a stub. Components read strings only through `tr()`, so every visible string comes
// from the message files (ui/messages/common.*.json).

let i18n = null;
let clock = () => new Date();

/**
 * @param {{i18n?: object, now?: () => Date}} o
 */
export function configure(o = {}) {
  if (o.i18n) i18n = o.i18n;
  if (o.now) clock = o.now;
}

/** Translates through the configured i18n (the key itself before configure()). */
export function tr(key, params) {
  return i18n ? i18n.t(key, params) : key;
}

/** True if the configured i18n knows `key` (no missing-key warning). */
export function hasKey(key) {
  return i18n ? i18n.has(key) : false;
}

/** Plural form through the configured i18n. */
export function trn(key, n, params) {
  return i18n ? i18n.tn(key, n, params) : `${key}:${n}`;
}

/** Current UI language ('de' before configure()). */
export function lang() {
  return i18n ? i18n.lang : 'de';
}

/** The clock of the app (fixed in mock mode, so screenshots are reproducible). */
export function now() {
  return clock();
}

/** True when the user asked for reduced motion. */
export function reducedMotion() {
  return typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/** True on phone widths (bottom tab bar, bottom sheets): < 768 CSS px. */
export function isPhone() {
  return typeof matchMedia === 'function' && matchMedia('(max-width: 767.98px)').matches;
}
