// Browser check of the section "Abfahrten" (transit), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop, light and dark. Every page is opened in mock mode (or against a server with --base), audited (console
// errors, CSP, missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted into
// target/ui-shots/transit/. API: scripts/ui-checks/README.md. Mock data (ui/mock/transit.js) is synthetic.

const text = (page, sel) => page.evaluate(`document.querySelector(${JSON.stringify(sel)})?.textContent ?? ''`);
const count = (page, sel) => page.evaluate(`document.querySelectorAll(${JSON.stringify(sel)}).length`);

/** In-page: waits for a selector (polling), as an expression usable in `act`. */
const waitIn = (sel, n = 100) => `for (let i = 0; i < ${n} && !document.querySelector(${JSON.stringify(sel)}); i++) await new Promise((r) => setTimeout(r, 30));`;

/** Opens the add sheet, types a stop query and waits for the results. */
const addSheetSearch = `(async () => {
  document.querySelector('#transit-add').click();
  ${waitIn('dialog.transit-sheet[open] input[name="stopName"]')}
  const d = document.querySelector('dialog.transit-sheet[open]');
  d.querySelector('input[name="name"]').value = 'Clara zur Schule';
  const q = d.querySelector('input[name="stopName"]');
  q.value = 'Musterstadt';
  q.dispatchEvent(new Event('input', { bubbles: true }));
  ${waitIn('dialog.transit-sheet[open] .transit-stop-option')}
  return true;
})()`;

/** Opens the window sheet of the first window of the detail page. */
const openWindow = `(async () => {
  ${waitIn('.transit-window-row')}
  document.querySelector('.transit-window-row').click();
  ${waitIn('dialog.transit-window-sheet[open]')}
  return true;
})()`;

/**
 * Against a running server (--base): add a commute through the sheet (stop id typed, so no provider is asked), edit a
 * window to end at 24:00, save, fetch the preview (whatever the provider answers is shown inline), check the providers
 * page and delete the commute again. Touches only its own commute.
 */
async function realFlow(page, c) {
  await page.send('Page.navigate', { url: c.url('#/transit') });
  await page.waitFor("document.body.dataset.ready === '1' && document.querySelector('#transit-add')");
  await page.evaluate(`(async () => {
    document.querySelector('#transit-add').click();
    ${waitIn('dialog.transit-sheet[open] input[name="stopId"]')}
    const d = document.querySelector('dialog.transit-sheet[open]');
    const set = (n, v) => { const e = d.querySelector('input[name="' + n + '"]'); e.value = v; e.dispatchEvent(new Event('input', { bubbles: true })); };
    set('name', 'UI-Check Strecke');
    set('stopName', 'UI-Check Halt');
    set('stopId', 'de:00000:1');
    d.querySelector('button[type=submit]').click();
    return true;
  })()`);
  await page.waitFor("/^#\\/transit\\/\\d+$/.test(location.hash) && document.querySelector('#ui-view h1')?.textContent === 'UI-Check Strecke' && document.querySelector('.transit-window-row')", 20000);
  await page.evaluate(`(async () => {
    document.querySelector('.transit-window-row').click();
    ${waitIn('dialog.transit-window-sheet[open]')}
    const d = document.querySelector('dialog.transit-window-sheet[open]');
    const e = d.querySelector('input[name="end"]'); e.value = '24:00'; e.dispatchEvent(new Event('input', { bubbles: true }));
    d.querySelector('button[type=submit]').click();
    return true;
  })()`);
  await page.waitFor("document.querySelector('.ui-savebar.is-visible')");
  await page.evaluate("document.querySelector('.ui-savebar.is-visible .is-primary').click(), true");
  await page.waitFor("!document.querySelector('.ui-savebar.is-visible') && document.querySelector('.transit-window-row .ui-row-value')?.textContent.includes('24:00')", 20000);
  await page.evaluate("document.querySelector('#transit-preview').click(), true");
  await page.waitFor("document.querySelector('.transit-preview-slot .transit-dep, .transit-preview-slot .transit-preview-error, .transit-preview-slot .transit-preview-empty, .transit-preview-slot .ui-error-state')", 30000);
  await page.evaluate("document.querySelector('.ui-danger-zone button').click(), true");
  await page.waitFor("document.querySelector('dialog.is-alert[open]')");
  await page.evaluate("document.querySelector('dialog.is-alert[open] .is-danger').click(), true");
  await page.waitFor("location.hash === '#/transit' && document.querySelector('#transit-add')", 20000);
  const names = await page.evaluate("[...document.querySelectorAll('.transit-row .ui-row-title')].map((e) => e.textContent).join('|')");
  if (names.includes('UI-Check')) c.fail(`deleted commute still listed: ${names}`);
  await page.send('Page.navigate', { url: c.url('#/transit/providers') });
  await page.waitFor("document.body.dataset.ready === '1' && document.querySelector('.transit-provider-row')", 20000);
  if (!(await count(page, '.transit-provider-row'))) c.fail('no provider rows on the real server');
}

export default {
  id: 'transit',
  pages: [
    { label: 'list', hash: '#/transit', full: true, expect: async (page, c) => {
      const h1 = await text(page, '#ui-view h1');
      if (h1 !== 'Abfahrten') c.fail(`title ${h1}`);
      if (!c.mock) return;
      if ((await count(page, '.transit-row')) !== 4) c.fail('expected 4 commute rows');
      if (!(await count(page, '.transit-alert.is-warn'))) c.fail('no amber card for the failing provider');
      if (!(await count(page, '.transit-row .ui-person'))) c.fail('no person markers');
      if (!(await text(page, '.transit-row[data-id="2"]')).includes('jetzt aktiv')) c.fail('active badge missing');
      if (!(await text(page, '.transit-providers-link')).includes('NVBW')) c.fail('attribution missing');
    } },
    { label: 'list-en', hash: '#/transit', query: 'lang=en', expect: async (page, c) => {
      const h1 = await text(page, '#ui-view h1');
      if (h1 !== 'Departures') c.fail(`english title ${h1}`);
      if (!(await text(page, '#transit-providers')).includes('Providers')) c.fail('english providers row missing');
    } },
    { label: 'empty', hash: '#/transit', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      if (!(await count(page, '.ui-empty .ui-btn'))) c.fail('empty state without action');
    } },
    { label: 'detail', hash: '#/transit/2', full: true, mockOnly: true, expect: async (page, c) => {
      if ((await text(page, '#ui-view h1')) !== 'Ben: Talhausen') c.fail('detail title');
      if ((await count(page, '.transit-window-row')) !== 3) c.fail('expected three windows');
      if (!(await page.evaluate("document.querySelector('input[name=personIds][value=\"p2\"]').checked"))) c.fail('Ben not selected');
      if (!(await count(page, '.transit-summary .ui-status.is-ok'))) c.fail('active state missing');
      if (await count(page, '.ui-savebar.is-visible')) c.fail('save bar visible without a change');
    } },
    { label: 'detail-en', hash: '#/transit/2', query: 'lang=en', mockOnly: true, schemes: ['light'] },
    { label: 'detail-filters', hash: '#/transit/1', mockOnly: true, full: true, schemes: ['light'],
      act: "(document.querySelector('details.transit-filters').open = true, true)",
      expect: async (page, c) => {
        const lines = await page.evaluate("document.querySelector('textarea[name=lines]').value");
        if (lines !== 'RE1\nRB2') c.fail(`lines ${JSON.stringify(lines)}`);
        if (!(await text(page, '.transit-filter-sub')).includes('Filter aktiv')) c.fail('filter summary');
      } },
    { label: 'detail-disabled', hash: '#/transit/4', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      if (!(await count(page, '.transit-summary.is-warn'))) c.fail('failing provider should make the state card amber');
      if (!(await text(page, '.transit-summary')).includes('ausgeschaltet')) c.fail('disabled state missing');
    } },
    { label: 'preview', hash: '#/transit/1', mockOnly: true, act: "(async () => { document.querySelector('#transit-preview').click(); " + waitIn('.transit-dep') + " return true; })()", wait: 200,
      expect: async (page, c) => {
        if ((await count(page, '.transit-dep')) < 3) c.fail('departures missing');
        if (!(await text(page, '.transit-dep.is-cancelled')).includes('fällt aus')) c.fail('cancelled not as text');
        if (!(await text(page, '.transit-preview .transit-attribution')).includes('dl-de/by-2-0')) c.fail('attribution missing');
      } },
    { label: 'preview-en', hash: '#/transit/1', query: 'lang=en', mockOnly: true, schemes: ['dark'], act: "(async () => { document.querySelector('#transit-preview').click(); " + waitIn('.transit-dep') + " return true; })()", wait: 200 },
    { label: 'preview-error', hash: '#/transit/4', mockOnly: true, schemes: ['light'], act: "(async () => { document.querySelector('#transit-preview').click(); " + waitIn('.transit-preview-error') + " return true; })()", wait: 200,
      expect: async (page, c) => {
        if (!(await text(page, '.transit-preview-error')).includes('Zugangsdaten abgelehnt')) c.fail('provider error text');
      } },
    { label: 'window-sheet', hash: '#/transit/2', mockOnly: true, act: openWindow, wait: 300, expect: async (page, c) => {
      const labels = await page.evaluate("[...document.querySelectorAll('dialog.transit-window-sheet[open] .ui-sheet-foot .ui-btn')].map((b) => b.textContent).join('|')");
      if (!labels.includes('Abbrechen') || !labels.includes('Speichern')) c.fail(`sheet buttons ${labels}`);
      if (!labels.includes('Zeitfenster entfernen')) c.fail('remove action missing');
      if (!(await count(page, 'dialog[open] input.ui-time[name=end]'))) c.fail('own time field missing');
    } },
    { label: 'window-sheet-24', hash: '#/transit/4', mockOnly: true, schemes: ['light'], act: openWindow, wait: 300, expect: async (page, c) => {
      const end = await page.evaluate("document.querySelector('dialog[open] input[name=end]').value");
      if (end !== '24:00') c.fail(`24:00 not shown: ${end}`);
    } },
    { label: 'detail-dirty', hash: '#/transit/1', mockOnly: true, schemes: ['light'],
      act: "(() => { const n = document.querySelector('input[name=walkingMinutes]'); n.value = '9'; n.dispatchEvent(new Event('input', { bubbles: true })); return true; })()",
      expect: async (page, c) => {
        if (!(await count(page, '.ui-savebar.is-visible'))) c.fail('save bar not visible after an edit');
      } },
    { label: 'add-sheet', hash: '#/transit', mockOnly: true, act: addSheetSearch, wait: 300, expect: async (page, c) => {
      const labels = await page.evaluate("[...document.querySelectorAll('dialog.transit-sheet[open] .ui-sheet-foot .ui-btn')].map((b) => b.textContent).join('|')");
      if (!labels.includes('Abbrechen') || !labels.includes('Hinzufügen')) c.fail(`sheet buttons ${labels}`);
      if ((await count(page, 'dialog[open] .transit-stop-option')) < 3) c.fail('stop results missing');
    } },
    { label: 'add-sheet-en', hash: '#/transit', query: 'lang=en', mockOnly: true, schemes: ['dark'], act: addSheetSearch, wait: 300 },
    { label: 'providers', hash: '#/transit/providers', full: true, expect: async (page, c) => {
      if ((await text(page, '#ui-view h1')) !== 'Anbieter') c.fail('providers title');
      if (!(await count(page, '.transit-provider-row'))) c.fail('no provider rows');
      if (!(await count(page, '#transit-guard'))) c.fail('resolver guard row missing');
      if (c.mock && !(await count(page, '.transit-provider-row .transit-state[data-state="failing"]'))) c.fail('failing chip missing');
    } },
    { label: 'providers-en', hash: '#/transit/providers', query: 'lang=en', mockOnly: true, schemes: ['light'] },
    { label: 'provider-efa', hash: '#/transit/providers/efa', mockOnly: true, full: true, expect: async (page, c) => {
      if ((await page.evaluate("document.querySelector('input[name=apiKey]').placeholder")) !== 'gespeichert') c.fail('stored key placeholder');
      if (await page.evaluate("document.querySelector('input[name=apiKey]').value !== ''")) c.fail('key must never be shown');
      if ((await page.evaluate("document.querySelector('input[name=apiKeyHeader]').value")) !== 'X-Api-Key') c.fail('header name');
    } },
    { label: 'provider-db-failing', hash: '#/transit/providers/openboards', mockOnly: true, expect: async (page, c) => {
      if (!(await count(page, '.transit-status.is-warn'))) c.fail('failing status card not amber');
      if (!(await text(page, '.transit-status')).includes('Pause bis')) c.fail('backoff missing');
      if (!(await count(page, 'input[name=clientId]'))) c.fail('client id field missing');
    } },
    { label: 'provider-add-sheet', hash: '#/transit/providers', mockOnly: true, schemes: ['light'],
      act: `(async () => { document.querySelector('#transit-provider-add').click(); ${waitIn('dialog.transit-sheet[open]')} return true; })()`, wait: 300,
      expect: async (page, c) => {
        if (!(await count(page, 'dialog[open] input[name=kind][value=openboards]'))) c.fail('kind choice missing');
      } },
    { label: 'not-found', hash: '#/transit/999', mockOnly: true, schemes: ['light'], viewports: ['pixel-6a'] },
  ],

  async check(page, c) {
    if (!c.mock) {
      await realFlow(page, c);
      return;
    }
    // mock flow: add a commute through the sheet with a picked stop, land on its detail page, delete it again
    await page.send('Page.navigate', { url: c.url('#/transit') });
    await page.waitFor("document.body.dataset.ready === '1' && document.querySelector('#transit-add')");
    await page.evaluate(addSheetSearch);
    await page.evaluate("document.querySelector('dialog[open] .transit-stop-option').click(), document.querySelector('dialog[open] button[type=submit]').click(), true");
    await page.waitFor("/^#\\/transit\\/\\d+$/.test(location.hash) && document.querySelector('#ui-view h1')?.textContent === 'Clara zur Schule'", 10000);
    const stop = await page.evaluate("document.querySelector('input[name=stopId]').value");
    if (!stop.startsWith('de:99001')) c.fail(`picked stop id not stored: ${stop}`);
    await page.evaluate("document.querySelector('.ui-danger-zone button').click(), true");
    await page.waitFor("document.querySelector('dialog.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.is-alert[open] .is-danger').click(), true");
    await page.waitFor("location.hash === '#/transit' && document.querySelectorAll('.transit-row').length === 4", 10000);
  },
};
