// Browser check of the section "Einstellungen" (settings), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/settings/. Mock data (ui/mock/settings.js): 7 synthetic data sources (one failing calendar), the
// devices of the devices/editor mock, the fallback settings of other sections. API: scripts/ui-checks/README.md.

const ready = 'document.body.dataset.ready === "1"';
const js = (fn) => `(${fn})()`;
const h1 = "document.querySelector('#ui-view h1')?.textContent ?? ''";
const sheetOpen = "!!document.querySelector('dialog.ui-sheet[open]')";
const setValue = (sel, v) => js(`() => {
  const el = document.querySelector(${JSON.stringify(sel)});
  el.focus(); el.value = ${JSON.stringify(v)};
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
  return true;
}`);
const submitSheet = js(`() => { document.querySelector('dialog.ui-sheet[open] form').requestSubmit(); return true; }`);
const sheetButtons = js(`() => JSON.stringify([...document.querySelectorAll('dialog.ui-sheet[open] .ui-sheet-foot .ui-btn')].map((b) => b.textContent.trim()))`);

async function title(page, c, want) {
  const got = await page.evaluate(h1);
  if (got !== want) c.fail(`title "${got}", expected "${want}"`);
}

/** The sheet has "Abbrechen" next to "Speichern" (or the given submit label). */
async function cancelAndSave(page, c, submit = 'Speichern') {
  const buttons = JSON.parse(await page.evaluate(sheetButtons));
  if (!buttons.includes('Abbrechen') || !buttons.includes(submit)) c.fail(`sheet buttons ${buttons}`);
}

export default {
  id: 'settings',
  pages: [
    { label: 'index', hash: '#/settings', expect: async (page, c) => {
      await title(page, c, 'Einstellungen');
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        account: document.querySelector('#settings-account')?.getAttribute('href'),
        rows: ['settings-sources', 'settings-backup', 'settings-advanced', 'settings-about'].filter((id) => document.getElementById(id)),
      })`)));
      if (s.account !== '#/account') c.fail(`Konto row links to ${s.account}`);
      if (s.rows.length !== 4) c.fail(`index rows ${s.rows}`);
      if (c.mock) {
        await page.waitFor("document.querySelector('#settings-sources .settings-status-trail .ui-chip') !== null");
        const sub = await page.evaluate("document.querySelector('#settings-sources .ui-row-sub').textContent");
        if (!sub.includes('1 Datenquelle meldet einen Fehler')) c.fail(`status line "${sub}"`);
      }
    } },
    { label: 'index-en', hash: '#/settings', query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      await title(page, c, 'Settings');
    } },
    { label: 'sources', hash: '#/settings/sources', full: true, expect: async (page, c) => {
      await title(page, c, 'Datenquellen & Status');
      if (!c.mock) return;
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        sources: document.querySelectorAll('#ui-view [data-source]').length,
        failing: [...document.querySelectorAll('#ui-view [data-source][data-state="failing"]')].map((e) => e.dataset.source),
        devices: document.querySelectorAll('#ui-view [data-target]').length,
        summary: !!document.querySelector('#ui-view .settings-summary.is-warn'),
        groups: [...document.querySelectorAll('#ui-view section[id^="settings-sources-"] h2')].map((x) => x.textContent),
        next: document.querySelector('#ui-view [data-source="transit.provider-p1"]')?.textContent ?? '',
        error: document.querySelector('#ui-view [data-source="calendar.sub-2"] .is-error')?.textContent ?? '',
      })`)));
      if (s.sources !== 7) c.fail(`${s.sources} sources, expected 7`);
      if (s.failing.join() !== 'calendar.sub-2') c.fail(`failing ${s.failing}`);
      if (s.devices < 2) c.fail(`${s.devices} device rows`);
      if (!s.summary) c.fail('no amber summary card');
      if (s.groups.join('|') !== 'Kalender|Wetter|Unwetterwarnungen|Abfahrten|Müllabfuhr') c.fail(`groups ${s.groups}`);
      if (!s.next.includes('bei Bedarf')) c.fail(`transit next fetch: ${s.next}`);
      if (!s.error.includes('Server nicht verfügbar (HTTP 503')) c.fail(`error line: ${s.error}`);
    } },
    { label: 'sources-en', hash: '#/settings/sources', query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      await title(page, c, 'Data sources & status');
    } },
    { label: 'sources-empty', hash: '#/settings/sources', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#settings-sources-empty') && !!document.querySelector('#settings-devices .ui-empty a')"))) c.fail('no empty states');
    } },
    { label: 'sources-error', hash: '#/settings/sources', query: 'fail=503', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state button')"))) c.fail('no error state with retry');
    } },
    { label: 'backup', hash: '#/settings/backup', full: true, expect: async (page, c) => {
      await title(page, c, 'Sicherung');
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        button: !!document.querySelector('#settings-backup-download'),
        key: document.querySelector('#ui-view .settings-keynote')?.textContent ?? '',
        steps: document.querySelectorAll('#settings-restore .settings-steps li').length,
      })`)));
      if (!s.button) c.fail('no download button');
      if (!s.key.includes('secret.key')) c.fail('the key file hint is missing');
      if (s.steps !== 4) c.fail(`${s.steps} restore steps`);
    } },
    { label: 'backup-done', hash: '#/settings/backup', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      await page.send('Page.setDownloadBehavior', { behavior: 'deny' }).catch(() => {});
      await page.evaluate("document.querySelector('#settings-backup-download').click(), true");
      await page.waitFor("document.querySelector('#ui-view .settings-backup-status').textContent.includes('heruntergeladen')");
      const cmd = await page.evaluate("document.querySelector('#ui-view .settings-code').textContent");
      if (!cmd.includes('inkboard-backup-20261219-064200Z.sql.gz')) c.fail(`restore command not updated: ${cmd}`);
    } },
    { label: 'backup-busy', hash: '#/settings/backup', query: 'backup=busy', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      await page.evaluate("document.querySelector('#settings-backup-download').click(), true");
      await page.waitFor("!document.querySelector('#ui-view .settings-backup-error').hidden");
      const text = await page.evaluate("document.querySelector('#ui-view .settings-backup-error').textContent");
      if (!text.includes('schon eine Sicherung')) c.fail(`busy message: ${text}`);
    } },
    { label: 'advanced', hash: '#/settings/advanced', full: true, expect: async (page, c) => {
      await title(page, c, 'Erweitert');
      if (!c.mock) return;
      await page.waitFor("!!document.querySelector('#settings-zone-waste') && !!document.querySelector('#settings-warnings-interval') && !!document.querySelector('#settings-meal-slots') && !!document.querySelector('#settings-photo-upload')");
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        zone: document.querySelector('#settings-zone-calendar .ui-row-value')?.textContent,
        upload: document.querySelector('#settings-photo-upload .ui-row-value')?.textContent,
        warnings: document.querySelector('#settings-warnings-interval .ui-row-value')?.textContent,
        slots: document.querySelector('#settings-meal-slots .ui-row-sub')?.textContent,
        transit: document.querySelector('#settings-transit-providers')?.getAttribute('href'),
      })`)));
      if (s.zone !== 'Europe/Berlin') c.fail(`calendar zone ${s.zone}`);
      if (s.upload !== '25 MB') c.fail(`upload ${s.upload}`);
      if (s.warnings !== 'alle 10 Min.') c.fail(`warnings ${s.warnings}`);
      if (s.slots !== 'Frühstück, Mittagessen, Abendessen') c.fail(`slots ${s.slots}`);
      if (s.transit !== '#/transit/providers') c.fail(`transit link ${s.transit}`);
    } },
    { label: 'advanced-en', hash: '#/settings/advanced', query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      await title(page, c, 'Advanced');
    } },
    { label: 'zone-sheet', hash: '#/settings/advanced', mockOnly: true,
      expect: async (page, c) => {
        await page.waitFor("!!document.querySelector('#settings-zone-calendar')");
        await page.evaluate("document.querySelector('#settings-zone-calendar').click(), true");
        await page.waitFor(sheetOpen);
        await cancelAndSave(page, c);
        const list = await page.evaluate("document.querySelector('dialog.ui-sheet[open] input[name=timezone]').list?.options.length ?? 0");
        if (list < 5) c.fail(`${list} time zone suggestions`);
      } },
    { label: 'photo-sheet', hash: '#/settings/advanced', mockOnly: true,
      expect: async (page, c) => {
        await page.waitFor("!!document.querySelector('#settings-photo-upload')");
        await page.evaluate("document.querySelector('#settings-photo-upload').click(), true");
        await page.waitFor(sheetOpen);
        await cancelAndSave(page, c);
      } },
    { label: 'meal-slots', hash: '#/settings/advanced/meal-slots', expect: async (page, c) => {
      await title(page, c, 'Mahlzeiten');
      if (!c.mock) return;
      const n = await page.evaluate("document.querySelectorAll('#ui-view [data-slot]').length");
      if (n !== 4) c.fail(`${n} slots`);
      if (!(await page.evaluate("document.querySelector('[data-slot=coffee] .ui-badge')?.textContent === 'inaktiv'"))) c.fail('inactive badge missing');
    } },
    { label: 'slot-sheet', hash: '#/settings/advanced/meal-slots', mockOnly: true, wait: 600, act: "document.querySelector('[data-slot=lunch]').click(), true", expect: async (page, c) => {
      await page.waitFor(sheetOpen);
      await cancelAndSave(page, c);
      const buttons = JSON.parse(await page.evaluate(sheetButtons));
      for (const want of ['Nach oben', 'Nach unten', 'Löschen']) if (!buttons.includes(want)) c.fail(`slot sheet misses ${want}: ${buttons}`);
    } },
    { label: 'about', hash: '#/settings/about', full: true, expect: async (page, c) => {
      await title(page, c, 'Über');
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        version: document.querySelector('#settings-version .ui-row-value')?.textContent ?? '',
        docs: [...document.querySelectorAll('#ui-view [data-doc]')].map((e) => e.dataset.doc),
        logo: document.querySelector('#ui-view .settings-logo')?.getAttribute('src'),
      })`)));
      if (!s.version || s.version === '–') c.fail('no version');
      if (s.docs.join() !== 'third-party,license,notice') c.fail(`license documents ${s.docs}`);
      if (s.logo !== '../icons/icon.svg') c.fail(`logo ${s.logo}`);
    } },
    { label: 'about-en', hash: '#/settings/about', query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      await title(page, c, 'About');
    } },
    { label: 'license', hash: '#/settings/about/licenses/third-party', expect: async (page, c) => {
      await title(page, c, 'Komponenten von Drittanbietern');
      await page.waitFor("!!document.querySelector('#ui-view .settings-license')");
      const text = await page.evaluate("document.querySelector('#ui-view .settings-license').textContent");
      if (!text.includes('TwelveMonkeys')) c.fail('the third-party text is not shown');
    } },
  ],

  async check(page, c) {
    if (!c.mock) return;

    // 1. an invalid time zone is refused inline, a valid one is saved and shown in the row
    await page.send('Page.navigate', { url: c.url('#/settings/advanced') });
    await page.waitFor(`${ready} && !!document.querySelector('#settings-zone-waste')`);
    await page.evaluate("document.querySelector('#settings-zone-waste').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=timezone]', 'Mars/Olympus'));
    await page.evaluate(submitSheet);
    await page.waitFor("document.querySelector('dialog.ui-sheet[open] input[name=timezone]')?.getAttribute('aria-invalid') === 'true'");
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=timezone]', 'Europe/Vienna'));
    await page.evaluate(submitSheet);
    await page.waitFor(`!(${sheetOpen}) && document.querySelector('#settings-zone-waste .ui-row-value')?.textContent === 'Europe/Vienna'`);

    // 2. the warning interval outside its range is refused inline, inside it is saved
    await page.evaluate("document.querySelector('#settings-warnings-interval').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=intervalMinutes]', '5'));
    await page.evaluate(submitSheet);
    await page.waitFor("document.querySelector('dialog.ui-sheet[open] input[name=intervalMinutes]')?.getAttribute('aria-invalid') === 'true'");
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=intervalMinutes]', '30'));
    await page.evaluate(submitSheet);
    await page.waitFor(`!(${sheetOpen}) && document.querySelector('#settings-warnings-interval .ui-row-value')?.textContent === 'alle 30 Min.'`);

    // 3. meal slots: add one, move it up, delete a slot in use (refused with the explanation), delete the new one
    await page.send('Page.navigate', { url: c.url('#/settings/advanced/meal-slots') });
    await page.waitFor(`${ready} && !!document.querySelector('[data-slot]')`);
    await page.evaluate("document.querySelector('#settings-slot-add').click(), true");
    await page.waitFor(sheetOpen);
    await cancelAndSave(page, c, 'Hinzufügen');
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=nameDe]', 'Brotzeit'));
    await page.evaluate(submitSheet);
    await page.waitFor(`!(${sheetOpen}) && document.querySelectorAll('#ui-view [data-slot]').length === 5`);
    const added = await page.evaluate("[...document.querySelectorAll('#ui-view [data-slot]')].at(-1).dataset.slot");
    await page.evaluate(`document.querySelector('[data-slot="${added}"]').click(), true`);
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => { [...document.querySelectorAll('dialog.ui-sheet[open] .ui-sheet-foot .ui-btn')].find((b) => b.textContent.includes('Nach oben')).click(); return true; }`));
    await page.waitFor(`!(${sheetOpen}) && [...document.querySelectorAll('#ui-view [data-slot]')].at(-2)?.dataset.slot === ${JSON.stringify(added)}`);
    await page.evaluate("document.querySelector('[data-slot=lunch]').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => { [...document.querySelectorAll('dialog.ui-sheet[open] .ui-sheet-foot .ui-btn')].find((b) => b.textContent.includes('Löschen')).click(); return true; }`));
    await page.waitFor("[...document.querySelectorAll('dialog[open]')].length === 2");
    await page.evaluate(js(`() => { const d = [...document.querySelectorAll('dialog[open]')].at(-1); [...d.querySelectorAll('button')].find((b) => b.textContent.trim() === 'Löschen').click(); return true; }`));
    await page.waitFor("document.querySelector('dialog.ui-sheet[open] .ui-form-alert')?.textContent.includes('noch Einträge')");
    await page.evaluate("document.querySelector('dialog.ui-sheet[open] [data-cancel]').click(), true");
    await page.waitFor(`!(${sheetOpen})`);
    if ((await page.evaluate("document.querySelectorAll('#ui-view [data-slot]').length")) !== 5) c.fail('a slot in use was deleted');

    // 4. the reload action renders the status again without leaving the page
    await page.send('Page.navigate', { url: c.url('#/settings/sources') });
    await page.waitFor(`${ready} && !!document.querySelector('#ui-view [data-source]')`);
    await page.evaluate("document.querySelector('#settings-reload').click(), true");
    await page.waitFor("!!document.querySelector('#ui-view [data-source]') && location.hash === '#/settings/sources'");
  },
};
