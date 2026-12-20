// Browser check of the section "Wetter" (weather), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/weather/. API: scripts/ui-checks/README.md.

const js = (fn) => `(${fn})()`;
const text = (sel) => `document.querySelector(${JSON.stringify(sel)})?.textContent ?? ''`;

/** Opens a fresh document of the UI at `hash` and waits until it is ready. */
async function open(page, c, hash, query = '') {
  await page.send('Page.navigate', { url: c.url(hash, query) });
  await page.waitFor('document.readyState === "complete" && document.body.dataset.ready === "1"', 15000);
}

async function title(page) {
  return page.evaluate(text('#ui-view h1'));
}

/** Opens the station picker of the device page and waits for its hits. */
const openPicker = js(`() => { document.querySelector('#weather-choose').click(); return true; }`);

/**
 * Against a real server (--base): open the first device that has a location, pick the second-nearest station in the
 * picker, see it as "von Hand gewählt", and go back to the nearest. Needs a device with a location and a loaded
 * DWD station catalog; without them the flow is skipped (the page checks still run).
 */
async function serverFlow(page, c) {
  await open(page, c, '#/weather');
  await page.waitFor("!!document.querySelector('#ui-view .weather-stations, #ui-view .ui-empty, #ui-view .ui-error-state')");
  const href = await page.evaluate(js(`() => [...document.querySelectorAll('#ui-view .weather-stations [data-target-id]')]
    .find((a) => a.querySelector('.weather-row-line'))?.getAttribute('href') ?? null`));
  if (!href) return;
  await open(page, c, href);
  await page.waitFor("!!document.querySelector('#weather-choose')");
  const before = await page.evaluate("!!document.querySelector('#weather-use-nearest')");
  if (before) {
    await page.evaluate("document.querySelector('#weather-use-nearest').click(), true");
    await page.waitFor("!document.querySelector('#weather-use-nearest') && !!document.querySelector('#weather-choose')");
  }
  await page.evaluate(openPicker);
  await page.waitFor("document.querySelectorAll('dialog.weather-picker[open] .weather-pick').length > 1", 15000);
  const name = await page.evaluate(js(`() => {
    const b = document.querySelector('dialog.weather-picker[open] .weather-pick:not([aria-current])');
    const n = b.querySelector('.ui-row-title').textContent;
    b.click();
    return n;
  }`));
  await page.waitFor("!document.querySelector('dialog.weather-picker') && !!document.querySelector('#weather-use-nearest')", 15000);
  const shown = await page.evaluate(text('#weather-current-station'));
  if (!shown.includes(name)) c.fail(`server: picked ${name}, page shows ${shown}`);
  await page.evaluate("document.querySelector('#weather-use-nearest').click(), true");
  await page.waitFor("!document.querySelector('#weather-use-nearest') && !!document.querySelector('#weather-current-station')", 15000);
}

export default {
  id: 'weather',
  pages: [
    { label: 'overview', mockData: true, hash: '#/weather', full: true, expect: async (page, c) => {
      if ((await title(page)).trim() !== 'Wetter') c.fail(`title ${await title(page)}`);
      const s = await page.evaluate(js(`() => ({
        rows: document.querySelectorAll('#ui-view .weather-stations [data-target-id]').length,
        attribution: document.querySelector('#ui-view .weather-attribution')?.textContent,
        warn: !!document.querySelector('#ui-view .weather-attention'),
        warnings: document.querySelector('#weather-warnings-link')?.getAttribute('href'),
        refresh: !!document.querySelector('#weather-refresh'),
      })`));
      // ui/mock/devices.js: Küche, Flur and Kinderzimmer (the latter without a location)
      if (c.mock && s.rows !== 3) c.fail(`${s.rows} device rows, expected 3`);
      if (s.rows < 1 && c.mock) c.fail('no device rows');
      if (!/Deutscher Wetterdienst/.test(s.attribution ?? '')) c.fail(`attribution: ${s.attribution}`);
      if (c.mock && !s.warn) c.fail('the stale device is not in the amber card');
      if (s.warnings !== '#/weather/warnings') c.fail(`warnings link ${s.warnings}`);
      if (!s.refresh) c.fail('no refresh action');
    } },
    { label: 'overview-en', hash: '#/weather', query: 'lang=en', expect: async (page, c) => {
      if ((await title(page)).trim() !== 'Weather') c.fail(`title ${await title(page)}`);
      const a = await page.evaluate(text('#ui-view .weather-attribution'));
      if (a !== 'Source: Deutscher Wetterdienst') c.fail(`attribution ${a}`);
    } },
    // a fresh installation has no device yet: the page says so and leads to the devices
    { label: 'empty', hash: '#/weather', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({ text: document.querySelector('#ui-view .ui-empty')?.textContent ?? '',
        link: document.querySelector('#ui-view .ui-empty a')?.getAttribute('href') ?? '', catalog: !!document.querySelector('#ui-view .weather-catalog') })`));
      if (!/Noch kein Gerät/.test(s.text)) c.fail(`empty state: ${s.text}`);
      if (s.link !== '#/devices') c.fail(`empty state link: ${s.link}`);
      if (s.catalog) c.fail('catalog group without a device');
    } },
    // then the first device: the station catalog has not been loaded yet
    { label: 'empty-catalog', hash: '#/weather', query: 'fresh=1', mockOnly: true,
      act: "window.__inkboardUi.app.api.request('POST', '/api/admin/targets', { body: { name: 'Neu' } }).then(() => window.__inkboardUi.page.rerender()).then(() => true)",
      wait: 800, expect: async (page, c) => {
        const s = await page.evaluate(text('#ui-view .weather-catalog'));
        if (!/noch nicht geladen/.test(s)) c.fail(`catalog state: ${s}`);
      } },
    { label: 'device', hash: '#/weather/t2', mockOnly: true, full: true, expect: async (page, c) => {
      if ((await title(page)).trim() !== 'Flur (quer)') c.fail(`title ${await title(page)}`);
      const s = await page.evaluate(js(`() => ({
        loc: document.querySelector('#weather-edit-location')?.getAttribute('href'),
        nearest: !!document.querySelector('#weather-use-nearest'),
        err: document.querySelector('#ui-view .weather-forecast [data-error]')?.textContent ?? '',
        back: document.querySelector('#ui-appbar .ui-back')?.getAttribute('href'),
      })`));
      if (s.loc !== '#/devices/t2') c.fail(`location link ${s.loc}`);
      if (!s.nearest) c.fail('no "Nächstgelegene verwenden" for an override');
      if (!/503/.test(s.err)) c.fail(`last error: ${s.err}`);
      if (c.vp.mobile && s.back !== '#/weather') c.fail(`back link ${s.back}`);
    } },
    { label: 'device-en', hash: '#/weather/t1', query: 'lang=en', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      const s = await page.evaluate(text('#ui-view .weather-station'));
      if (!/automatic/.test(s)) c.fail(`station group: ${s}`);
    } },
    { label: 'device-no-location', hash: '#/weather/t3', mockOnly: true, expect: async (page, c) => {
      const warn = await page.evaluate(text('#ui-view .weather-attention'));
      if (!/Kein Standort/.test(warn)) c.fail(`amber card: ${warn}`);
    } },
    { label: 'picker', hash: '#/weather/t1', mockOnly: true, act: openPicker, wait: 700, expect: async (page, c) => {
      await page.waitFor("document.querySelectorAll('dialog.weather-picker[open] .weather-pick').length > 1");
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.weather-picker[open]');
        return { focus: d.contains(document.activeElement), current: !!d.querySelector('.weather-pick[aria-current="true"]'),
          status: d.querySelector('.weather-picker-status').textContent };
      }`));
      if (!s.focus) c.fail('focus not in the picker');
      if (!s.current) c.fail('current station not marked');
      if (!/Nächstgelegene/.test(s.status)) c.fail(`status ${s.status}`);
    } },
    { label: 'picker-search', hash: '#/weather/t1', mockOnly: true, schemes: ['light'],
      act: js(`() => {
        document.querySelector('#weather-choose').click();
        setTimeout(() => {
          const i = document.querySelector('dialog.weather-picker[open] input[type=search]');
          i.value = 'talaue';
          i.dispatchEvent(new Event('input', { bubbles: true }));
        }, 200);
        return true;
      }`), wait: 900, expect: async (page, c) => {
        await page.waitFor("document.querySelectorAll('dialog.weather-picker[open] .weather-pick').length === 3");
      } },
    { label: 'warnings', hash: '#/weather/warnings', full: true, expect: async (page, c) => {
      if ((await title(page)).trim() !== 'Wetterwarnungen') c.fail(`title ${await title(page)}`);
      const s = await page.evaluate(js(`() => ({
        areas: document.querySelectorAll('#ui-view .weather-area').length,
        warnings: document.querySelectorAll('#ui-view [data-warning]').length,
        interval: !!document.querySelector('#weather-interval'),
        attribution: document.querySelector('#ui-view .weather-attribution')?.textContent,
      })`));
      if (c.mock && (s.areas !== 1 || s.warnings !== 2)) c.fail(`areas ${s.areas}, warnings ${s.warnings}`);
      if (!s.interval) c.fail('no interval row');
      if (!/Deutscher Wetterdienst/.test(s.attribution ?? '')) c.fail(`attribution ${s.attribution}`);
    } },
    { label: 'warnings-empty', hash: '#/weather/warnings', query: 'fresh=1', mockOnly: true, schemes: ['light'] },
    // the polling interval is edited in one place (Einstellungen › Erweitert): the row links there
    { label: 'interval-link', hash: '#/weather/warnings', schemes: ['light'], expect: async (page, c) => {
      const href = await page.evaluate("document.querySelector('#weather-interval')?.getAttribute('href')");
      if (href !== '#/settings/advanced') c.fail(`interval row links to ${href}`);
    } },
    { label: 'error', hash: '#/weather', query: 'fail=500', mockOnly: true, schemes: ['light'], allowConsole: [/500/],
      expect: async (page, c) => {
        if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state')"))) c.fail('no error state');
      } },
  ],

  /** Flows: pick a station and go back to the nearest; the warnings interval (edited in Einstellungen) refuses 5, saves 25. */
  async check(page, c) {
    if (!c.mock) return serverFlow(page, c);
    await open(page, c, '#/weather/t1');
    await page.evaluate(openPicker);
    await page.waitFor("document.querySelectorAll('dialog.weather-picker[open] .weather-pick').length > 1");
    await page.evaluate(js(`() => { document.querySelector('dialog.weather-picker[open] .weather-pick[data-station-id="Q4720"]').click(); return true; }`));
    await page.waitFor("!document.querySelector('dialog.weather-picker') && !!document.querySelector('#weather-use-nearest')");
    const picked = await page.evaluate(text('#weather-current-station'));
    if (!/WEINBERG-HOEHE/.test(picked)) c.fail(`picked station not shown: ${picked}`);
    await page.evaluate("document.querySelector('#weather-use-nearest').click(), true");
    await page.waitFor("!document.querySelector('#weather-use-nearest') && /TALAUE-MITTE/.test(document.querySelector('#weather-current-station')?.textContent ?? '')");

    // the interval sheet of Einstellungen › Erweitert: an invalid value stays in the sheet, a valid one is saved and
    // shown on the warnings page
    await open(page, c, '#/settings/advanced');
    await page.waitFor("!!document.querySelector('#settings-warnings-interval')");
    await page.evaluate("document.querySelector('#settings-warnings-interval').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet[open] input[name=intervalMinutes]')");
    await page.evaluate(js(`() => {
      const i = document.querySelector('dialog.ui-sheet[open] input[name=intervalMinutes]');
      i.value = '5';
      i.dispatchEvent(new Event('input', { bubbles: true }));
      i.form.requestSubmit();
      return true;
    }`));
    await page.waitFor("document.querySelector('dialog.ui-sheet[open] input[name=intervalMinutes]')?.getAttribute('aria-invalid') === 'true'");
    await page.evaluate(js(`() => {
      const i = document.querySelector('dialog.ui-sheet[open] input[name=intervalMinutes]');
      i.value = '25';
      i.dispatchEvent(new Event('input', { bubbles: true }));
      i.form.requestSubmit();
      return true;
    }`));
    await page.waitFor("!document.querySelector('dialog.ui-sheet[open]') && /25/.test(document.querySelector('#settings-warnings-interval')?.textContent ?? '')");
    // same document (the mock keeps its state): in-app navigation to the warnings page
    await page.evaluate("location.hash = '#/weather/warnings', true");
    await page.waitFor("/25/.test(document.querySelector('#weather-interval')?.textContent ?? '')");
  },
};
