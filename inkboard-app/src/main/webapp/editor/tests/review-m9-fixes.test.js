// M9 final review fixes (web app): regression tests beyond the adversary's (adversary-m9-ui.test.js).
import { equal, ok, skip } from './assert.js';

const needsDom = () => {
  if (typeof document === 'undefined') skip('needs a DOM');
};

export const tests = {
  async 'insecure Basic auth: an http:// URL with a user name or password, never https or without credentials'() {
    const { insecureBasicAuth } = await import('../../ui/sections/calendar/model.js');
    equal(insecureBasicAuth('http://cal.example/a.ics', 'anna', false), true);
    equal(insecureBasicAuth(' HTTP://cal.example/a.ics', '', true), true);
    equal(insecureBasicAuth('http://cal.example/a.ics', '  ', false), false);
    equal(insecureBasicAuth('https://cal.example/a.ics', 'anna', true), false);
    equal(insecureBasicAuth('webcal://cal.example/a.ics', 'anna', true), false);
    equal(insecureBasicAuth('', 'anna', true), false);
  },

  async 'one web app manifest: no second copy under pwa/ that could drift'(ctx) {
    let second = null;
    try {
      second = await ctx.readText('pwa/manifest.webmanifest');
    } catch {
      second = null;
    }
    equal(second, null, 'pwa/manifest.webmanifest is gone');
    const root = JSON.parse(await ctx.readText('manifest.webmanifest'));
    equal(root.start_url, '/');
  },

  async 'h() style objects set custom properties and plain properties'() {
    needsDom();
    const { h } = await import('../../lib/dom.js');
    const node = h('span', { style: { '--badge-bg': 'rgb(1, 2, 3)', color: 'red' } });
    equal(node.style.getPropertyValue('--badge-bg'), 'rgb(1, 2, 3)');
    equal(node.style.color, 'red');
  },

  async 'rate limited: login text for auth forms, request text elsewhere, seconds only with Retry-After'(ctx) {
    // ported to the admin UI under ui/ (core/auth.js loginErrorText, components/fields.js errorText)
    const { configure } = await import('../../ui/components/base.js');
    const { errorText } = await import('../../ui/components/fields.js');
    const { loginErrorText } = await import('../../ui/core/auth.js');
    const limited = (retryAfter) => ({ kind: 'rate_limited', code: 'rate_limited', fields: {}, retryAfter });
    for (const lang of ['de', 'en']) {
      const strings = JSON.parse(await ctx.readText(`ui/messages/common.${lang}.json`));
      const t = (k, p = {}) => (strings[k] ?? `?${k}`).replace(/\{(\w+)\}/g, (_, n) => (p[n] ?? '?'));
      configure({ i18n: { t, has: (k) => k in strings, tn: (k, n) => `${n}`, lang, locale: lang } });
      equal(errorText(limited(null)), t('error.rate_limited'));
      ok(errorText(limited('7')).includes('7') && errorText(limited('7')).startsWith(t('error.rate_limited')), `${lang}: request text with seconds`);
      equal(loginErrorText(t, limited('30')), t('auth.login.rateLimitedFor', { s: '30' }));
      equal(loginErrorText(t, limited(null)), t('auth.login.rateLimited'));
      ok(loginErrorText(t, limited('30')) !== errorText(limited('30')), `${lang}: the login text is its own`);
      for (const text of [errorText(limited(null)), errorText(limited(undefined)), loginErrorText(t, limited(null)), errorText(limited('5'))]) {
        ok(!text.includes('?'), `${lang}: no "?" placeholder or missing key in "${text}"`);
      }
    }
  },

  // The old views' leave guard (js/views.js trackForm/formsDirty) went with the old admin app. The admin UI's guard
  // is the save bar's dirty tracker plus the router's guards: ui/tests/savebar.test.js and ui/tests/router.test.js.
};
