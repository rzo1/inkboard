// M9 battery review: refresh options, quiet hours and the battery estimate in the target form and card
// (js/target-model.js, js/views.js), and the device values (Wi-Fi, firmware) in the target card. Pure logic and the
// i18n keys run under node; the DOM test runs in the browser (editor/tests.html, scripts/browser-check-frontend.sh).
import { deepEqual, equal, ok, skip } from './assert.js';
import { DEFAULT_REFRESH_SECONDS, REFRESH_OPTIONS, refreshLabelParts, refreshOptions, refreshPlanParts,
  targetFormValues, targetUpdateBody } from '../../js/target-model.js';

const jsonResponse = (status, body) => new Response(body === null ? null : JSON.stringify(body),
  { status, headers: { 'Content-Type': 'application/json' } });

export const tests = {
  'refresh options: 30 minutes is the default, a stored other value stays selectable'() {
    equal(DEFAULT_REFRESH_SECONDS, 1800);
    ok(REFRESH_OPTIONS.includes(1800) && REFRESH_OPTIONS.includes(3600) && REFRESH_OPTIONS.includes(300));
    deepEqual(refreshOptions('1800'), REFRESH_OPTIONS);
    deepEqual(refreshOptions('450').filter((s) => s < 600), [300, 450]);
    deepEqual(refreshLabelParts(1800), { unit: 'minutes', amount: 30 });
    deepEqual(refreshLabelParts(7200), { unit: 'hours', amount: 2 });
    deepEqual(refreshLabelParts(45), { unit: 'seconds', amount: 45 });
    equal(targetFormValues({}).refreshSeconds, '1800', 'a new target defaults to 30 minutes');
  },

  'quiet hours: form values and the PUT body (null turns them off)'() {
    const on = targetFormValues({ quietHours: { start: '22:30', end: '06:00' } });
    equal(on.quietEnabled, true);
    equal(on.quietStart, '22:30');
    equal(on.quietEnd, '06:00');
    deepEqual(targetUpdateBody(on).quietHours, { start: '22:30', end: '06:00' });
    const off = targetFormValues({ quietHours: null });
    equal(off.quietEnabled, false);
    equal(off.quietStart, '23:00', 'switching them on proposes 23:00-05:00');
    equal(off.quietEnd, '05:00');
    equal(targetUpdateBody(off).quietHours, null);
    deepEqual(targetUpdateBody({ ...off, quietEnabled: true }).quietHours, { start: '23:00', end: '05:00' });
  },

  'battery plan: rounded wake-ups and days, nothing without a plan'() {
    deepEqual(refreshPlanParts({ wakesPerDay: 58.1, batteryDays: 24, awakeSecondsPerWake: 12, schedule: 'x' }),
      { wakes: 58, days: 24, weeks: 3 });
    equal(refreshPlanParts(null), null);
    equal(refreshPlanParts({}), null);
  },

  async 'the texts exist in German and English'(ctx) {
    const keys = ['targets.refresh', 'targets.refreshEvery.seconds', 'targets.refreshEvery.minutes',
      'targets.refreshEvery.hours', 'targets.refreshHint', 'targets.quietEnabled', 'targets.quietStart',
      'targets.quietEnd', 'targets.quietHint', 'targets.quietSummary', 'targets.quietNone', 'targets.planSummary',
      'targets.refreshPlan', 'targets.device', 'targets.wifi', 'targets.firmware'];
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      deepEqual(keys.filter((k) => !(k in bundle)), [], `missing in i18n/${lang}.json`);
    }
    const de = JSON.parse(await ctx.readText('i18n/de.json'));
    ok(de['targets.quietEnabled'].includes('Nachtruhe'));
  },

  async 'DOM: quiet hours are edited in the target form, the card shows Wi-Fi, firmware and the battery estimate'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const target = { id: 't9', name: 'Küche', width: 1072, height: 1448, rotation: 0, grayLevels: 16, locale: 'de-DE',
      timezone: 'Europe/Berlin', refreshSeconds: 1800, footerEnabled: true, footerCorner: 'bottom-right',
      footerBattery: true, quietHours: { start: '23:00', end: '05:00' },
      refreshPlan: { schedule: '*/30 5-22 * * *', wakesPerDay: 36, awakeSecondsPerWake: 12, batteryDays: 30 },
      imagePath: '/api/targets/t9/image.png?token=x', pageCount: 1, lastSeen: '2026-12-07T08:00:00Z',
      telemetry: { battery: 57, charging: false, wifi: 80, firmware: '5.16.2.1.1' },
      status: { state: 'ONLINE', flags: [] } };
    const requests = [];
    const realFetch = window.fetch;
    const webapp = new URL('../../', import.meta.url);
    window.fetch = async (input, init = {}) => {
      const url = new URL(typeof input === 'string' ? input : input.url, location.href);
      const bundle = url.pathname.match(/i18n\/(de|en)\.json$/);
      if (bundle) return realFetch(new URL(`i18n/${bundle[1]}.json`, webapp), init);
      const method = init.method || 'GET';
      requests.push({ method, path: url.pathname, body: init.body ? JSON.parse(init.body) : null });
      if (method === 'GET' && url.pathname === '/api/admin/targets') return jsonResponse(200, [target]);
      if (method === 'PUT' && url.pathname === '/api/admin/targets/t9') {
        Object.assign(target, JSON.parse(init.body));
        return jsonResponse(200, { ...target, adjustedPages: [] });
      }
      return jsonResponse(404, { code: 'not_found', message: 'no mock' });
    };
    const { setLanguage } = await import('../../js/i18n.js');
    const { setCsrfToken } = await import('../../js/api.js');
    const { renderTargets } = await import('../../js/views.js');
    const stored = localStorage.getItem('inkboard.language');
    const root = document.createElement('main');
    document.body.append(root);
    const until = async (cond, what) => {
      for (let i = 0; i < 150; i += 1) {
        const v = cond();
        if (v) return v;
        await new Promise((r) => setTimeout(r, 20));
      }
      throw new Error('timed out waiting for ' + what);
    };
    try {
      await setLanguage('de');
      setCsrfToken('test-csrf');
      await renderTargets(root);
      const card = await until(() => root.querySelector('li.target'), 'the target card');
      ok(card.textContent.includes('WLAN 80 %'), 'Wi-Fi in the card');
      ok(card.textContent.includes('FW 5.16.2.1.1'), 'firmware in the card');
      ok(card.querySelector('.refresh-plan').textContent.includes('Nachtruhe 23:00–05:00'), 'quiet hours in the card');
      ok(card.querySelector('.refresh-plan').textContent.includes('30 Tage'), 'battery estimate in the card');
      [...root.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click();
      const form = await until(() => root.querySelector('form.target-edit'), 'the edit form');
      const refresh = form.querySelector('select[id$="-refresh"]');
      equal(refresh.value, '1800');
      ok([...refresh.options].some((o) => o.textContent === 'alle 30 Minuten'), 'readable refresh options');
      const quiet = form.querySelector('input[id$="-quiet"]');
      const start = form.querySelector('input[id$="-quiet-start"]');
      equal(quiet.checked, true);
      equal(start.value, '23:00');
      ok(!start.closest('.field-row').hidden, 'times visible while quiet hours are on');
      start.value = '22:00';
      refresh.value = '3600';
      form.requestSubmit();
      await until(() => !root.querySelector('form.target-edit'), 'the saved state');
      let put = requests.filter((r) => r.method === 'PUT').pop();
      deepEqual(put.body.quietHours, { start: '22:00', end: '05:00' });
      equal(put.body.refreshSeconds, 3600);
      // off
      [...root.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click();
      const again = await until(() => root.querySelector('form.target-edit'), 'the edit form again');
      const box = again.querySelector('input[id$="-quiet"]');
      box.checked = false;
      box.dispatchEvent(new Event('change'));
      ok(again.querySelector('input[id$="-quiet-start"]').closest('.field-row').hidden, 'times hidden when off');
      again.requestSubmit();
      await until(() => !root.querySelector('form.target-edit'), 'the saved state again');
      put = requests.filter((r) => r.method === 'PUT').pop();
      equal(put.body.quietHours, null);
    } finally {
      root.remove();
      setCsrfToken(null);
      window.fetch = realFetch;
      if (stored === null) localStorage.removeItem('inkboard.language');
      else localStorage.setItem('inkboard.language', stored);
    }
  },
};
