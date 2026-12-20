// Browser check of the section "Müllabfuhr" (waste), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/waste/. API: scripts/ui-checks/README.md.

const titleOf = "document.querySelector('#ui-view h1')?.textContent ?? ''";
const loaded = "!document.querySelector('#ui-view .ui-skeleton')";
const sheetOpen = "!!document.querySelector('dialog.ui-sheet[open]')";
/** Clicks an element once the page has drawn it. */
const click = (sel) => `(async () => { for (let i = 0; i < 100 && !document.querySelector(${JSON.stringify(sel)}); i++) await new Promise((r) => setTimeout(r, 30)); document.querySelector(${JSON.stringify(sel)}).click(); return true; })()`;

async function current(page) {
  return page.evaluate("document.querySelector('.waste-tabs a[aria-current=\"page\"]')?.id ?? ''");
}

export default {
  id: 'waste',
  pages: [
    { label: 'dates', mockData: true, hash: '#/waste', full: true, expect: async (page, c) => {
      await page.waitFor(loaded);
      const h1 = await page.evaluate(titleOf);
      if (!h1.trim()) c.fail('no page title');
      if ((await current(page)) !== 'waste-tab-dates') c.fail('Termine is not the current tab');
      const weeks = await page.evaluate("document.querySelectorAll('.waste-week').length");
      // the mock has pickups over several weeks; a server has whatever data it has
      if (c.mock && weeks < 2) c.fail(`only ${weeks} week groups`);
      const manual = await page.evaluate("document.querySelectorAll('.waste-week .waste-item-action').length");
      if (manual < 1) c.fail('no one-off date with a delete button');
      const sub = await page.evaluate("document.querySelector('.waste-week .ui-row-sub')?.textContent ?? ''");
      if (/\d{4}-\d{2}-\d{2}/.test(sub)) c.fail(`ISO date shown: ${sub}`);
    } },
    { label: 'dates-en', hash: '#/waste', query: 'lang=en', mockOnly: true, viewports: ['pixel-6a', 'desktop'], expect: async (page, c) => {
      await page.waitFor(loaded);
      const heads = await page.evaluate("[...document.querySelectorAll('.waste-week h2')].map((x) => x.textContent).join('|')");
      if (!/Next week/.test(heads) || !/Week \d+/.test(heads)) c.fail(`English week titles: ${heads}`);
    } },
    { label: 'empty', hash: '#/waste', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      await page.waitFor(loaded);
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty')"))) c.fail('no empty state');
    } },
    { label: 'error', hash: '#/waste', query: 'fail=503', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      await page.waitFor("!!document.querySelector('.ui-error-state')");
    } },
    { label: 'entry-sheet', hash: '#/waste', mockOnly: true, act: click('#waste-add-inline'), wait: 600, expect: async (page, c) => {
      if (!(await page.evaluate(sheetOpen))) c.fail('one-off date sheet not open');
      const buttons = await page.evaluate("[...document.querySelectorAll('dialog.ui-sheet[open] .ui-sheet-foot button')].map((b) => b.textContent.trim()).join('|')");
      if (!/Abbrechen|Cancel/.test(buttons)) c.fail(`no cancel next to save: ${buttons}`);
    } },
    { label: 'entry-edit', hash: '#/waste', mockOnly: true, viewports: ['iphone-17-pro-max', 'desktop'], act: click('[data-key="e:11"]'), wait: 600, expect: async (page, c) => {
      if (!(await page.evaluate(sheetOpen))) c.fail('edit sheet not open');
      const note = await page.evaluate("document.querySelector('dialog.ui-sheet[open] input[name=\"note\"]')?.value");
      if (note !== 'Altes Regal und Matratze') c.fail(`note ${note}`);
    } },
    { label: 'past', hash: '#/waste', mockOnly: true, viewports: ['pixel-6a'], full: true, act: "(document.querySelector('.waste-past').open = true, true)" },
    { label: 'subscriptions', mockData: true, hash: '#/waste?tab=subscriptions', expect: async (page, c) => {
      await page.waitFor(loaded);
      if ((await current(page)) !== 'waste-tab-subscriptions') c.fail('Abo is not the current tab');
      const rows = await page.evaluate("document.querySelectorAll('.waste-sub-row').length");
      if (rows < 1) c.fail('no subscription rows');
    } },
    { label: 'subscriptions-empty', hash: '#/waste?tab=subscriptions', query: 'fresh=1', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      await page.waitFor(loaded);
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty')"))) c.fail('no empty state');
    } },
    { label: 'subscription', hash: '#/waste/subscriptions/1', mockOnly: true, full: true, expect: async (page, c) => {
      await page.waitFor(loaded);
      const title = await page.evaluate(titleOf);
      if (title !== 'Abfallkalender Musterstadt') c.fail(`title ${title}`);
      const back = await page.evaluate("document.querySelector('.ui-back')?.getAttribute('href') ?? ''");
      if (back !== '#/waste?tab=subscriptions') c.fail(`back link ${back}`);
      if (await page.evaluate("document.querySelector('details.waste-auth').open")) c.fail('sign-in not collapsed');
    } },
    { label: 'subscription-test', hash: '#/waste/subscriptions/1', mockOnly: true, act: click('#waste-test'), wait: 700, full: true, expect: async (page, c) => {
      await page.waitFor("!!document.querySelector('.waste-test-ok')");
      const n = await page.evaluate("document.querySelectorAll('.waste-test-out .ui-row').length");
      if (n !== 5) c.fail(`${n} sample pickups instead of 5`);
    } },
    { label: 'subscription-failing', hash: '#/waste/subscriptions/2', mockOnly: true, viewports: ['pixel-6a', 'desktop'], act: "(document.querySelector('details.waste-auth').open = true, true)", full: true, expect: async (page, c) => {
      await page.waitFor(loaded);
      const err = await page.evaluate("document.querySelector('.waste-error-row')?.textContent ?? ''");
      if (!/Server antwortet nicht|Server does not answer/.test(err)) c.fail(`error row: ${err}`);
    } },
    { label: 'subscription-new', hash: '#/waste/subscriptions/new', expect: async (page, c) => {
      const title = await page.evaluate(titleOf);
      if (!/Neuer Abfuhrkalender|New waste calendar/.test(title)) c.fail(`title ${title}`);
      if (await page.evaluate("/\\bnull\\b/.test(document.querySelector('#ui-view').textContent)")) c.fail('"null" shown');
    } },
    { label: 'rules', hash: '#/waste?tab=rules', full: true, expect: async (page, c) => {
      await page.waitFor(loaded);
      if ((await current(page)) !== 'waste-tab-rules') c.fail('Regeln is not the current tab');
      const switches = await page.evaluate("document.querySelectorAll('.waste-rules-form input[role=\"switch\"]').length");
      if (switches < 9) c.fail(`${switches} type switches`);
      const rules = await page.evaluate("document.querySelectorAll('[data-rule]').length");
      if (rules < 20) c.fail(`${rules} rules`);
    } },
    { label: 'rules-dirty', hash: '#/waste?tab=rules', mockOnly: true, viewports: ['pixel-6a', 'iphone-17-pro-max', 'desktop'],
      act: "(async () => { for (let i = 0; i < 100 && !document.querySelector('input[name=\"show:packaging\"]'); i++) await new Promise((r) => setTimeout(r, 30)); document.querySelector('input[name=\"show:packaging\"]').click(); return true; })()",
      expect: async (page, c) => {
        const bar = await page.evaluate("document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
        if (!bar) c.fail('save bar not visible');
      } },
    { label: 'rename-sheet', hash: '#/waste?tab=rules', mockOnly: true, viewports: ['pixel-6a', 'desktop'], act: click('[data-type="packaging"]'), wait: 600, expect: async (page, c) => {
      if (!(await page.evaluate(sheetOpen))) c.fail('rename sheet not open');
    } },
    { label: 'rule-sheet', hash: '#/waste?tab=rules', mockOnly: true, viewports: ['pixel-6a', 'desktop'], act: click('#waste-rule-add'), wait: 600, expect: async (page, c) => {
      if (!(await page.evaluate(sheetOpen))) c.fail('rule sheet not open');
    } },
  ],

  /** Tabs are links: switching tabs changes the URL, Back returns to the previous tab. */
  async check(page, c) {
    if (c.vp.name !== 'desktop') return;
    await page.send('Page.navigate', { url: c.url('#/waste') });
    await page.waitFor("document.body.dataset.ready === '1' && !!document.querySelector('#waste-tab-rules') && !document.querySelector('#ui-view .ui-skeleton')");
    await page.evaluate("document.querySelector('#waste-tab-rules').click(), true");
    await page.waitFor("location.hash === '#/waste?tab=rules' && !!document.querySelector('.waste-rules-form')");
    await page.evaluate('history.back(), true');
    await page.waitFor("location.hash === '#/waste' && !!document.querySelector('#waste-tab-dates[aria-current=\"page\"]')");
  },
};
