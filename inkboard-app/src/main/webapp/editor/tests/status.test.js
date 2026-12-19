// M8: the status page (js/status.js, js/status-model.js) and the kindle-dash setup of a target card (js/views.js,
// js/target-model.js). Pure logic and the i18n keys run under node; the DOM tests run in the browser
// (editor/tests.html, driven by scripts/browser-check-frontend.sh at Pixel 6a, iPhone 17 Pro Max and desktop).
import { deepEqual, equal, ok, skip } from './assert.js';
import { batteryTrend, scriptLabel, uptimeParts, wifiBars, LAST_RESULTS } from '../../js/status-model.js';
import { kindleDashPath, suggestedServerUrl, KINDLE_DASH_FILES } from '../../js/target-model.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function until(condition, what, timeoutMs = 3000) {
  for (let i = 0; i < timeoutMs / 20; i += 1) {
    const value = condition();
    if (value) return value;
    await sleep(20);
  }
  throw new Error(`timed out waiting for ${what}`);
}

const NOW = '2026-12-07T12:00:00Z';
const hoursAgo = (h) => new Date(new Date(NOW).getTime() - h * 3600 * 1000).toISOString();

function statusBody() {
  // relative to the real clock: the page draws the last 7 days before now
  const ago = (h) => new Date(Date.now() - h * 3600 * 1000).toISOString();
  return {
    targets: [
      { id: 't-flur', name: 'Flur <i>EG</i>', state: 'ONLINE', flags: ['BATTERY_LOW', 'SCRIPT_OUTDATED'], refreshSeconds: 300,
        lastSeen: ago(0.05), expectedNext: ago(-0.05), battery: 18, charging: false, wifi: 60,
        firmware: '5.16.2.1.1', model: '0G1', modelName: 'Kindle Paperwhite 3', uptimeSeconds: 93784, script: 0,
        scriptExpected: 1, scheduled: true, lastResult: 'timeout', temperature: 24, storageMiB: 2048, memoryMiB: 51,
        batteryHistory: [
          { time: ago(48), level: 60, charging: false }, { time: ago(24), level: 40, charging: true },
          { time: ago(12), level: 80, charging: false }, { time: ago(1), level: 18, charging: false },
        ] },
      { id: 't-neu', name: 'Neu', state: 'NEVER_SEEN', flags: [], refreshSeconds: 1800, lastSeen: null, expectedNext: null,
        battery: null, charging: null, wifi: null, firmware: null, model: null, modelName: null, uptimeSeconds: null,
        script: null, scriptExpected: 1, scheduled: null, lastResult: null, temperature: null, storageMiB: null,
        memoryMiB: null, batteryHistory: [] },
    ],
    dataSources: [
      { id: 'weather.station.Q246', label: { de: 'Wetter Q246', en: 'Weather Q246' }, lastSuccess: ago(2),
        lastFailure: ago(1), lastError: 'HTTP 503', lastErrorText: { de: 'Server antwortet nicht', en: 'Server error' } },
    ],
  };
}

async function mount(render, handle, lang = 'de') {
  const realFetch = window.fetch;
  const webapp = new URL('../../', import.meta.url);
  const requests = [];
  window.fetch = async (input, init = {}) => {
    const url = new URL(typeof input === 'string' ? input : input.url, location.href);
    const i18n = url.pathname.match(/i18n\/(de|en)\.json$/);
    if (i18n) return realFetch(new URL(`i18n/${i18n[1]}.json`, webapp), init);
    requests.push(`${init.method || 'GET'} ${url.pathname}${url.search}`);
    return handle(init.method || 'GET', url);
  };
  const { setLanguage } = await import('../../js/i18n.js');
  const { setCsrfToken } = await import('../../js/api.js');
  const storedLanguage = localStorage.getItem('inkboard.language');
  await setLanguage(lang);
  setCsrfToken('test-csrf');
  // the shell's stylesheet, as on the real page (the overflow checks depend on it); removed again afterwards
  const css = document.createElement('link');
  css.rel = 'stylesheet';
  css.href = new URL('css/app.css', webapp).href;
  await new Promise((resolve) => {
    css.addEventListener('load', resolve, { once: true });
    css.addEventListener('error', resolve, { once: true });
    document.head.append(css);
  });
  const root = document.createElement('main');
  root.style.cssText = 'width:100%;max-width:44rem';
  document.body.append(root);
  await render(root);
  return {
    root, requests,
    async restore() {
      root.remove();
      css.remove();
      setCsrfToken(null);
      await setLanguage('de');
      window.fetch = realFetch;
      if (storedLanguage === null) localStorage.removeItem('inkboard.language');
      else localStorage.setItem('inkboard.language', storedLanguage);
    },
  };
}

const json = (status, body) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

export const tests = {
  'uptime is shown with its two largest units'() {
    deepEqual(uptimeParts(93784), [[1, 'd'], [2, 'h']]);
    deepEqual(uptimeParts(86400), [[1, 'd']]);
    deepEqual(uptimeParts(3720), [[1, 'h'], [2, 'min']]);
    deepEqual(uptimeParts(59), [[0, 'min']]);
    deepEqual(uptimeParts(null), []);
    deepEqual(uptimeParts(-1), []);
  },

  'wifi percent maps to four bars'() {
    equal(wifiBars(null), null);
    equal(wifiBars(0), 0);
    equal(wifiBars(1), 1);
    equal(wifiBars(25), 1);
    equal(wifiBars(26), 2);
    equal(wifiBars(100), 4);
    equal(wifiBars(150), 4);
  },

  'the battery trend scales 7 days and 0-100 % into the box and marks charging'() {
    const trend = batteryTrend([
      { time: hoursAgo(168), level: 100, charging: false },
      { time: hoursAgo(84), level: 50, charging: true },
      { time: NOW, level: 0, charging: false },
      { time: hoursAgo(200), level: 77 }, // outside the window
    ], NOW, 240, 48);
    equal(trend.points, '0,0 120,24 240,48');
    deepEqual(trend.charging, [[120, 240]]);
    equal(trend.min, 0);
    equal(trend.max, 100);
    equal(trend.last, 0);
    equal(batteryTrend([{ time: NOW, level: 5 }], NOW), null, 'one sample is no trend');
    equal(batteryTrend(undefined, NOW), null);
  },

  'script versions older than the expected one are marked'() {
    equal(scriptLabel(null, 1), null);
    deepEqual(scriptLabel(1, 1), { version: 1, expected: null });
    deepEqual(scriptLabel(0, 1), { version: 0, expected: 1 });
  },

  'kindle-dash paths encode the target and the server URL'() {
    deepEqual(KINDLE_DASH_FILES, ['inkboard-kindle.zip', 'fetch-dashboard.sh', 'env.sh']);
    equal(kindleDashPath('a b', 'env.sh', ''), '/admin/targets/a%20b/kindle-dash/env.sh');
    equal(kindleDashPath('t1', 'inkboard-kindle.zip', ' http://truenas:8080 '),
      '/admin/targets/t1/kindle-dash/inkboard-kindle.zip?server=http%3A%2F%2Ftruenas%3A8080');
    let thrown = false;
    try { kindleDashPath('t1', '../x', ''); } catch { thrown = true; }
    ok(thrown, 'unknown files are refused');
    equal(suggestedServerUrl('http://192.168.1.20:8080'), 'http://192.168.1.20:8080');
    equal(suggestedServerUrl('https://inkboard.example'), '', 'an HTTPS origin is a proxy the Kindle cannot use');
  },

  async 'every i18n key of the status page and the kindle setup exists in German and English'(ctx) {
    const keys = new Set();
    for (const file of ['js/status.js', 'js/views.js']) {
      const source = await ctx.readText(file);
      for (const m of source.matchAll(/\bt\('([a-zA-Z0-9_.]+)'/g)) {
        if (!m[1].endsWith('.')) keys.add(m[1]);
      }
    }
    for (const r of LAST_RESULTS) keys.add(`status.lastResult.${r}`);
    for (const u of ['d', 'h', 'min']) keys.add(`status.unit.${u}`);
    for (const s of ['NEVER_SEEN', 'ONLINE', 'LATE', 'OFFLINE', 'BATTERY_LOW', 'SCRIPT_OUTDATED', 'RESOLUTION_MISMATCH']) {
      keys.add(`status.${s}`);
    }
    ok(keys.has('kindle.zip') && keys.has('status.batteryTrend'), 'found the new keys');
    for (const lang of ['de', 'en']) {
      const messages = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      const missing = [...keys].filter((k) => !(k in messages));
      equal(missing.join(', '), '', `missing in ${lang}.json`);
    }
  },

  async 'the status page shows state, telemetry, trend and data sources'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { renderStatus } = await import('../../js/status.js');
    const view = await mount(renderStatus, async (method, url) =>
      url.pathname === '/api/admin/status' ? json(200, statusBody()) : json(404, { code: 'not_found', message: '' }));
    try {
      const { root } = view;
      const [flur, neu] = [...root.querySelectorAll('li.status-device')];
      equal(flur.querySelector('h2').textContent, 'Flur <i>EG</i>', 'names are text');
      equal(flur.querySelector('h2 i'), null);
      const text = flur.textContent;
      ok(text.includes('online') && text.includes('Akku schwach') && text.includes('Skript veraltet'), 'state and flags');
      ok(text.includes('18 % · lädt nicht'), 'battery and charging');
      ok(text.includes('▮▮▮▯ 60 %'), 'wifi bars');
      ok(text.includes('5.16.2.1.1'), 'firmware');
      ok(text.includes('Kindle Paperwhite 3 (0G1)'), 'model');
      ok(text.includes('1 T. 2 Std.'), 'uptime');
      ok(text.includes('Version 0 (aktuell: 1'), 'script version');
      ok(text.includes('wird befolgt'), 'schedule');
      ok(text.includes('Zeitüberschreitung'), 'last result');
      ok(text.includes('24 °C') && text.includes('2048 MiB Speicher frei'), 'extras');
      const line = flur.querySelector('svg.trend polyline');
      ok(line && line.getAttribute('points').split(' ').length === 4, 'trend line with 4 samples');
      ok(flur.querySelector('svg.trend rect.trend-charging'), 'charging period shaded');
      ok(neu.textContent.includes('noch nie gesehen') && neu.textContent.includes('noch zu wenige Messwerte'));
      ok(!neu.textContent.includes('Nächster Abruf erwartet'), 'no expectation for a device never seen');
      ok(root.textContent.includes('Wetter Q246') && root.textContent.includes('Server antwortet nicht (HTTP 503)'));
      ok(root.scrollWidth <= document.documentElement.clientWidth, `no horizontal overflow (${root.scrollWidth} px)`);
    } finally {
      await view.restore();
    }
  },

  async 'the kindle setup downloads the package with the entered server URL and shows errors'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { renderTargets } = await import('../../js/views.js');
    const target = { id: 't1', name: 'Flur', width: 1072, height: 1448, rotation: 0, grayLevels: 16, pageCount: 1,
      lastSeen: null, telemetry: {}, status: { state: 'NEVER_SEEN', flags: [] }, tokenUnreadable: false,
      imagePath: '/api/targets/t1/image.png?token=x' };
    let fail = false;
    const view = await mount(renderTargets, async (method, url) => {
      if (url.pathname === '/api/admin/targets') return json(200, [target]);
      if (url.pathname.startsWith('/api/admin/targets/t1/kindle-dash/')) {
        if (fail) return json(400, { code: 'validation_failed', message: 'bad', fields: { server: 'must be http(s)://host[:port]' } });
        return new Response(new Blob(['PK']), { status: 200, headers: { 'Content-Type': 'application/zip' } });
      }
      return json(404, { code: 'not_found', message: '' });
    });
    const realClick = HTMLAnchorElement.prototype.click;
    const saved = [];
    HTMLAnchorElement.prototype.click = function click() { saved.push(this.getAttribute('download')); };
    try {
      const { root } = view;
      const button = (text) => [...root.querySelectorAll('button')].find((b) => b.textContent === text);
      button('Kindle einrichten').click();
      const field = await until(() => root.querySelector('.kindle-dash input[type=url]'), 'the setup panel');
      field.value = 'http://truenas:8080';
      button('Paket herunterladen (.zip)').click();
      await until(() => saved.length === 1, 'the download');
      equal(saved[0], 'inkboard-kindle-t1.zip');
      ok(view.requests.includes('GET /api/admin/targets/t1/kindle-dash/inkboard-kindle.zip?server=http%3A%2F%2Ftruenas%3A8080'),
        view.requests.join(', '));
      fail = true;
      button('env.sh').click();
      await until(() => root.querySelector('.kindle-dash .message').textContent, 'the error');
      equal(saved.length, 1, 'an error is not saved as a file');
      ok(root.querySelector('.kindle-dash').textContent.includes('install.sh /mnt/us/dashboard'), 'install steps');
      ok(root.scrollWidth <= document.documentElement.clientWidth, `no horizontal overflow (${root.scrollWidth} px)`);
      button('Schließen').click();
      await until(() => !root.querySelector('.kindle-dash'), 'closed');
    } finally {
      HTMLAnchorElement.prototype.click = realClick;
      await view.restore();
    }
  },
};
