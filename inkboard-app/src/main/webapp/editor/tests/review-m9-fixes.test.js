// M9 final review fixes (web app): regression tests beyond the adversary's (adversary-m9-ui.test.js).
import { equal, ok, skip } from './assert.js';

const needsDom = () => {
  if (typeof document === 'undefined') skip('needs a DOM');
};

export const tests = {
  async 'insecure Basic auth: an http:// URL with a user name or password, never https or without credentials'() {
    const { insecureBasicAuth } = await import('../../js/calendars.js');
    equal(insecureBasicAuth('http://cal.example/a.ics', 'anna', false), true);
    equal(insecureBasicAuth(' HTTP://cal.example/a.ics', '', true), true);
    equal(insecureBasicAuth('http://cal.example/a.ics', '  ', false), false);
    equal(insecureBasicAuth('https://cal.example/a.ics', 'anna', true), false);
    equal(insecureBasicAuth('webcal://cal.example/a.ics', 'anna', true), false);
    equal(insecureBasicAuth('', 'anna', true), false);
  },

  async 'the two web app manifests are the same document'(ctx) {
    const root = await ctx.readText('manifest.webmanifest');
    const editor = await ctx.readText('pwa/manifest.webmanifest');
    equal(JSON.stringify(JSON.parse(editor)), JSON.stringify(JSON.parse(root)));
  },

  async 'h() style objects set custom properties and plain properties'() {
    needsDom();
    const { h } = await import('../../lib/dom.js');
    const node = h('span', { style: { '--badge-bg': 'rgb(1, 2, 3)', color: 'red' } });
    equal(node.style.getPropertyValue('--badge-bg'), 'rgb(1, 2, 3)');
    equal(node.style.color, 'red');
  },

  async 'rate limited: login text for auth forms, request text elsewhere, seconds only with Retry-After'() {
    needsDom();
    const { setLanguage } = await import('../../js/i18n.js');
    const { errorText } = await import('../../js/views.js');
    const stored = localStorage.getItem('inkboard.language');
    // js/i18n.js loads 'i18n/<lang>.json' relative to the shell; the test page lives in editor/
    const realFetch = window.fetch;
    window.fetch = (url, init) => realFetch(String(url).startsWith('i18n/') ? '../' + url : url, init);
    try {
      await setLanguage('de');
      const limited = (retryAfter) => ({ code: 'rate_limited', fields: {}, retryAfter });
      equal(errorText(limited(null)), 'Zu viele Anfragen. Bitte gleich noch einmal versuchen.');
      equal(errorText(limited('7')), 'Zu viele Anfragen. Bitte in 7 Sekunden erneut versuchen.');
      equal(errorText(limited('30'), { auth: true }), 'Zu viele Fehlversuche. Bitte in 30 Sekunden erneut versuchen.');
      equal(errorText(limited(null), { auth: true }), 'Zu viele Fehlversuche. Bitte später erneut versuchen.');
      await setLanguage('en');
      equal(errorText(limited(null)), 'Too many requests. Please try again in a moment.');
      equal(errorText(limited('5'), { auth: true }), 'Too many failed attempts. Please try again in 5 seconds.');
      ok(!errorText(limited(undefined)).includes('?'), 'no "?" placeholder');
    } finally {
      await setLanguage(stored || 'de');
      window.fetch = realFetch;
    }
  },

  async 'leave guard: a tracked form is dirty after input, clean again after it is re-tracked or removed'() {
    needsDom();
    const { el, formsDirty, trackForm } = await import('../../js/views.js');
    const root = document.createElement('div');
    const text = el('input', { type: 'text', value: 'Anna' });
    const box = el('input', { type: 'checkbox' });
    const select = el('select', {}, el('option', { value: 'a', text: 'a' }), el('option', { value: 'b', text: 'b' }));
    const node = trackForm(el('form', {}, text, box, select));
    root.append(node, el('form', {}, el('input', { type: 'text' }))); // untracked forms do not count
    equal(formsDirty(root), false);
    text.value = 'Anna B.';
    equal(formsDirty(root), true);
    text.value = 'Anna';
    box.checked = true;
    equal(formsDirty(root), true);
    box.checked = false;
    select.value = 'b';
    equal(formsDirty(root), true);
    trackForm(node);
    equal(formsDirty(root), false, 'saved');
    text.value = 'x';
    node.remove();
    equal(formsDirty(root), false, 'a removed form (cancel, re-render) has nothing to lose');
  },

  async 'leave guard: the target, person, calendar and transit views register it'(ctx) {
    for (const file of ['js/views.js', 'js/persons.js', 'js/calendars.js', 'js/transit.js']) {
      ok((await ctx.readText(file)).includes('setLeaveGuard(() => formsDirty(root))'), file);
    }
  },
};
