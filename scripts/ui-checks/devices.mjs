// Browser check of the section "Geräte" (devices), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop, light and dark. Every page is opened in mock mode (or against a server with --base), audited (console
// errors, CSP, missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted into
// target/ui-shots/devices/. Mock data (ui/mock/devices.js): t1 Küche (online), t2 Flur (late, battery low, script
// outdated), t3 Kinderzimmer (never seen). API: scripts/ui-checks/README.md.

const ready = 'document.body.dataset.ready === "1"';
const js = (fn) => `(${fn})()`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const h1 = "document.querySelector('#ui-view h1')?.textContent ?? ''";
const sheetOpen = "!!document.querySelector('dialog.ui-sheet[open]')";
const clickText = (sel, text) => js(`() => {
  const el = [...document.querySelectorAll(${JSON.stringify(sel)})].find((x) => x.textContent.includes(${JSON.stringify(text)}));
  if (!el) return false;
  el.click();
  return true;
}`);
const setValue = (sel, v) => js(`() => {
  const el = document.querySelector(${JSON.stringify(sel)});
  el.focus(); el.value = ${JSON.stringify(v)};
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
  el.blur();
  return true;
}`);

export default {
  id: 'devices',
  pages: [
    { label: 'list', hash: '#/devices', full: true, expect: async (page, c) => {
      if ((await page.evaluate(h1)) !== 'Geräte') c.fail(`list title: ${await page.evaluate(h1)}`);
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        rows: document.querySelectorAll('#ui-view .devices-row').length,
        attention: !!document.querySelector('#ui-view .devices-attention.is-warn'),
        problemRows: document.querySelectorAll('#ui-view .devices-row.is-problem').length,
        token: /token=|mock-token/.test(document.querySelector('#ui-view').textContent),
        chips: [...document.querySelectorAll('#ui-view .devices-row .ui-status')].map((x) => x.textContent),
      })`)));
      if (!c.mock) return;
      if (s.rows !== 3) c.fail(`${s.rows} device rows, expected 3`);
      if (!s.attention) c.fail('no amber attention card for the late device');
      if (s.problemRows !== 1) c.fail(`${s.problemRows} problem rows, expected 1`);
      if (s.token) c.fail('the list shows an access token');
      for (const want of ['Online', 'Verspätet', 'Noch nie gesehen', 'Akku schwach', 'Skript veraltet']) {
        if (!s.chips.includes(want)) c.fail(`list misses the chip ${want}: ${s.chips}`);
      }
    } },
    // production bug 2026-12-20 (Safari ran a stale editor/playlist-model.js, the list showed "Unerwarteter Fehler"):
    // against a server every module of the page must have been loaded under its content-versioned URL (import map
    // of ModuleVersions.java); the mock's static server has no import map
    { label: 'list-modules', hash: '#/devices', schemes: ['light'], expect: async (page, c) => {
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        map: !!document.querySelector('script[type="importmap"]'),
        build: document.querySelector('meta[name="inkboard-build"]')?.content ?? null,
        modules: performance.getEntriesByType('resource').map((e) => new URL(e.name))
          .filter((u) => u.origin === location.origin && /[.]js$/.test(u.pathname) && !u.pathname.startsWith('/vendor/'))
          .map((u) => u.pathname + u.search),
        rows: document.querySelectorAll('#ui-view .devices-row').length,
      })`)));
      if (!s.rows) c.fail('no device rows');
      if (c.mock) return;
      if (!s.map || !s.build) c.fail(`no import map or build id: ${JSON.stringify(s)}`);
      const unversioned = s.modules.filter((m) => !/[?]v=[A-Za-z0-9_-]{12}$/.test(m) && m !== '/ui/theme-init.js');
      if (!s.modules.some((m) => m.startsWith('/ui/sections/devices.js?v='))) c.fail(`devices.js not loaded versioned: ${s.modules}`);
      if (!s.modules.some((m) => m.startsWith('/editor/playlist-model.js?v='))) c.fail(`playlist-model.js not loaded versioned: ${s.modules}`);
      if (unversioned.length) c.fail(`modules loaded without content version: ${unversioned}`);
      // a tab of an older release asks for a module version the server no longer has: 404, and with another build
      // served the page reports "new version, reload" (kind outdated) instead of "Unerwarteter Fehler"
      const stale = await page.evaluate(`(async () => {
        const { sectionLoadFailure } = await import('/ui/core/section-css.js');
        const { errorState } = await import('/ui/components/display.js');
        document.querySelector('meta[name="inkboard-build"]').setAttribute('content', 'OlderBuild01');
        try {
          await import('/ui/sections/todos.js?v=OldRelease01');
          return 'loaded';
        } catch (e) {
          const err = await sectionLoadFailure(e);
          const el = errorState({ error: err, reload: () => {} });
          return err.kind + '|' + el.textContent;
        }
      })()`);
      if (!/^outdated\|.*(neue Version|new version).*(Neu laden|Reload)/i.test(stale)) c.fail(`stale module version: ${stale}`);
    }, allowConsole: [/404/, /OldRelease01/, /Failed to load resource/, /module script/i] },
    { label: 'list-en', hash: '#/devices', query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      if ((await page.evaluate(h1)) !== 'Devices') c.fail(`English list title: ${await page.evaluate(h1)}`);
    } },
    { label: 'empty', hash: '#/devices', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty .ui-btn')"))) c.fail('no empty state with an action');
    } },
    { label: 'error', hash: '#/devices', query: 'fail=503', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state button')"))) c.fail('no error state with retry');
    } },
    { label: 'create-sheet', hash: '#/devices', mockOnly: true, act: "document.querySelector('#devices-add').click(), true", wait: 600, expect: async (page, c) => {
      const s = JSON.parse(await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet[open]');
        return JSON.stringify(d && { focus: document.activeElement?.name, buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent) });
      }`)));
      if (!s) return c.fail('no create sheet');
      if (s.focus !== 'name') c.fail(`focus in the create sheet: ${s.focus}`);
      if (!s.buttons.includes('Abbrechen') || !s.buttons.includes('Anlegen')) c.fail(`create sheet buttons: ${s.buttons}`);
    } },
    { mockOnly: true, label: 'detail', hash: '#/devices/t1', full: true, expect: async (page, c) => {
      await page.waitFor("!!document.querySelector('#ui-view .devices-preview-img[src]')");
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        title: document.querySelector('#ui-view h1').textContent,
        sections: ['#devices-state', '#devices-pages', '#devices-preview', '#devices-display', '#devices-location', '#devices-refresh', '#devices-setup', '#devices-advanced', '.ui-danger-zone']
          .filter((x) => !document.querySelector('#ui-view ' + x)),
        spark: !!document.querySelector('#ui-view .devices-spark polyline'),
        windows: [...document.querySelectorAll('#ui-view .devices-window')].map((x) => x.textContent),
        now: !!document.querySelector('#ui-view .devices-page .ui-badge.is-accent') || /Keine Seite aktiv/.test(document.querySelector('#ui-view .devices-pages-foot')?.textContent ?? ''),
        url: document.querySelector('#ui-view .devices-url-value')?.textContent ?? '',
        savebar: document.querySelector('.ui-savebar')?.classList.contains('is-visible'),
        alt: document.querySelector('#ui-view .devices-preview-img').alt,
      })`)));
      if (s.title !== 'Küche') c.fail(`detail title ${s.title}`);
      if (s.sections.length) c.fail(`missing detail sections: ${s.sections}`);
      if (!s.spark) c.fail('no battery sparkline');
      if (!s.windows.some((w) => w.includes('Mo–Fr 06:00–09:00'))) c.fail(`window chips: ${s.windows}`);
      // the mock clock is Saturday 07:42: no window fits and no page is without windows -> the built-in page
      if (!s.now) c.fail('neither a "Jetzt sichtbar" badge nor the "Keine Seite aktiv" note');
      if (!s.url.includes('token=')) c.fail('the setup section does not show the image URL');
      if (s.savebar) c.fail('save bar visible without a change');
      if (!s.alt.includes('Küche')) c.fail(`preview alt: ${s.alt}`);
    } },
    { mockOnly: true, label: 'detail-en', hash: '#/devices/t1', query: 'lang=en', schemes: ['light'], viewports: ['pixel-6a', 'desktop'] },
    { mockOnly: true, label: 'detail-problems', hash: '#/devices/t2', full: true, expect: async (page, c) => {
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        warn: !!document.querySelector('#ui-view #devices-state.is-warn'),
        problems: [...document.querySelectorAll('#ui-view .devices-problem')].map((x) => x.dataset.problem),
        fix: document.querySelectorAll('#ui-view .devices-fix').length,
        result: document.querySelector('#ui-view .devices-kv.is-failed')?.textContent ?? '',
      })`)));
      if (!s.warn) c.fail('the state card of a late device is not amber');
      for (const p of ['late', 'batteryLow', 'scriptOutdated']) if (!s.problems.includes(p)) c.fail(`problem ${p} not shown: ${s.problems}`);
      if (s.fix < 2) c.fail(`${s.fix} fix links`);
      if (!s.result.includes('Zeitüberschreitung')) c.fail(`last result: ${s.result}`);
    } },
    { label: 'detail-fix-link', hash: '#/devices/t2', mockOnly: true, schemes: ['light'], viewports: ['pixel-6a'],
      act: "document.querySelector('#ui-view .devices-fix').click(), true", wait: 500, expect: async (page, c) => {
        if (!(await page.evaluate("document.querySelector('#devices-steps').open && document.activeElement === document.querySelector('#devices-steps summary')"))) c.fail('the fix link does not open the setup steps');
      } },
    { mockOnly: true, label: 'detail-new', hash: '#/devices/t3', query: '', expect: async (page, c) => {
      const s = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
        steps: document.querySelector('#devices-steps')?.open,
        warn: !!document.querySelector('#ui-view #devices-state.is-warn'),
        never: !!document.querySelector('#ui-view [data-problem=never]'),
      })`)));
      if (!c.mock) return;
      if (!s.steps) c.fail('the setup steps of a never-seen device are collapsed');
      if (s.warn) c.fail('a never-seen device is shown as a problem');
      if (!s.never) c.fail('no "noch nie abgerufen" hint');
    } },
    // against a real server (--base) the ids are unknown: open the first device of the list
    { label: 'detail-first', mockData: true, hash: '#/devices', schemes: ['light', 'dark'],
      act: "document.querySelector('#ui-view .devices-row').click(), true", wait: 1500, expect: async (page, c) => {
        await page.waitFor("/^#\\/devices\\/[^/]+$/.test(location.hash) && !!document.querySelector('#ui-view #devices-state')");
        const missing = await page.evaluate("['#devices-state', '#devices-pages', '#devices-display', '#devices-location', '#devices-refresh', '#devices-setup', '#devices-advanced', '.ui-danger-zone'].filter((x) => !document.querySelector('#ui-view ' + x)).join()");
        if (missing) c.fail(`missing detail sections: ${missing}`);
      } },
    { label: 'window-sheet', hash: '#/devices/t1', mockOnly: true, act: "document.querySelector('#ui-view .devices-window').click(), true", wait: 600, expect: async (page, c) => {
      const s = JSON.parse(await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet[open]');
        return JSON.stringify(d && {
          start: d.querySelector('input[name=start]').value, end: d.querySelector('input[name=end]').value,
          days: [...d.querySelectorAll('.ui-weekdays-days [aria-pressed=true]')].length,
          presets: d.querySelectorAll('.ui-weekdays-presets .ui-chip').length,
          refresh: !!d.querySelector('select[name=refreshMinutes]'),
          range: !!d.querySelector('input[name=validFrom]') && !!d.querySelector('input[name=validUntil]'),
          exclusive: !!d.querySelector('input[name=exclusive]'),
          buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent),
          type: d.querySelector('input[name=end]').type,
        });
      }`)));
      if (!s) return c.fail('no window sheet');
      if (s.start !== '06:00' || s.end !== '09:00') c.fail(`window sheet times ${s.start}–${s.end}`);
      if (s.days !== 5 || s.presets !== 3) c.fail(`weekdays ${s.days}, presets ${s.presets}`);
      if (!s.refresh || !s.range || !s.exclusive) c.fail('window sheet misses refresh, date range or exclusive');
      if (s.type !== 'text') c.fail('the end time is not the own 24:00-capable field');
      for (const b of ['Abbrechen', 'Speichern', 'Zeitfenster löschen']) if (!s.buttons.includes(b)) c.fail(`window sheet buttons: ${s.buttons}`);
    } },
    { label: 'range-sheet', hash: '#/devices/t1', mockOnly: true, schemes: ['light'], act: "document.querySelector('#ui-view .devices-range').click(), true", wait: 600, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('dialog.ui-sheet[open] input[name=validFrom]')"))) c.fail('no range sheet');
    } },
    { label: 'move-menu', hash: '#/devices/t1', mockOnly: true, schemes: ['light'], viewports: ['iphone-17-pro-max'], act: "document.querySelector('#ui-view .devices-grip').click(), true", wait: 600, expect: async (page, c) => {
      const n = await page.evaluate("document.querySelectorAll('dialog.ui-sheet[open] .ui-actions button').length");
      if (n !== 2) c.fail(`move menu of the first page has ${n} actions, expected 2 (down, to the bottom)`);
    } },
    { label: 'token-confirm', hash: '#/devices/t1', mockOnly: true, schemes: ['light'], viewports: ['pixel-6a'], act: "document.querySelector('#ui-view .ui-danger-zone .ui-row').click(), true", wait: 500, expect: async (page, c) => {
      const s = JSON.parse(await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet.is-alert[open]');
        return JSON.stringify(d && { text: d.textContent, focus: document.activeElement?.textContent });
      }`)));
      if (!s) return c.fail('no confirm dialog for the new token');
      if (!s.text.includes('Küche') || !s.text.includes('neu installiert')) c.fail(`token dialog does not name device and consequence: ${s.text}`);
      if (s.focus !== 'Abbrechen') c.fail(`focus in the confirm dialog: ${s.focus}`);
    } },
    { label: 'not-found', hash: '#/devices/nope', mockOnly: true, schemes: ['light'], viewports: ['pixel-6a'], expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty a')"))) c.fail('unknown device: no empty state with a link back');
    } },
  ],

  /** Flows across several steps (mock only: they change data). */
  async check(page, c) {
    if (!c.mock) return;

    // 1. create a device -> its detail opens with the Kindle setup highlighted; the new device is in the list
    await page.send('Page.navigate', { url: c.url('#/devices') });
    await page.waitFor(ready);
    await page.evaluate("document.querySelector('#devices-add').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      const f = document.querySelector('dialog.ui-sheet[open] form');
      f.elements.name.value = 'Arbeitszimmer';
      f.elements.name.dispatchEvent(new Event('input', { bubbles: true }));
      f.requestSubmit();
      return true;
    }`));
    await page.waitFor(`/^#\\/devices\\/t\\d+\\?setup=1$/.test(location.hash) && ${ready} && document.querySelector('#ui-view h1')?.textContent === 'Arbeitszimmer'`);
    if (!(await page.evaluate("document.querySelector('#devices-setup').classList.contains('is-highlight') && document.querySelector('#devices-steps').open"))) c.fail('new device: setup not highlighted/open');
    if (await page.evaluate(sheetOpen)) c.fail('the create sheet stayed open');

    // 2. add a window that ends at 24:00 via the sheet; the chip shows it, the editor's API has it
    await page.send('Page.navigate', { url: c.url('#/devices/t1') });
    await page.waitFor(`${ready} && !!document.querySelector('#ui-view .devices-add-window')`);
    await page.evaluate("document.querySelector('#ui-view .devices-add-window').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=start]', '2030'));
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=end]', '24'));
    await page.evaluate(clickText('dialog.ui-sheet[open] .ui-weekdays-presets .ui-chip', 'Alle'));
    await page.evaluate(js(`() => {
      const d = document.querySelector('dialog.ui-sheet[open]');
      d.querySelector('select[name=refreshMinutes]').value = '5';
      d.querySelector('select[name=refreshMinutes]').dispatchEvent(new Event('change', { bubbles: true }));
      d.querySelector('form').requestSubmit();
      return true;
    }`));
    await page.waitFor(`!(${sheetOpen}) && [...document.querySelectorAll('#ui-view .devices-window')].some((x) => x.textContent.includes('20:30–24:00'))`);
    const pl = JSON.parse(await page.evaluate(js(`async () => {
      const r = await window.__inkboardUi.app.api.getPlaylist('t1');
      return JSON.stringify(r.entries[0].windows.at(-1));
    }`)));
    if (pl.start !== '20:30' || pl.end !== '24:00' || pl.days.length !== 7 || pl.refreshMinutes !== 5) c.fail(`saved window: ${JSON.stringify(pl)}`);

    // 3. invalid window: no weekday -> inline error, the sheet stays open; Abbrechen closes it
    await page.evaluate("document.querySelector('#ui-view .devices-add-window').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      const d = document.querySelector('dialog.ui-sheet[open]');
      for (const b of d.querySelectorAll('.ui-weekdays-days [aria-pressed=true]')) b.click();
      d.querySelector('form').requestSubmit();
      return true;
    }`));
    await sleep(300);
    if (!(await page.evaluate("!!document.querySelector('dialog.ui-sheet[open] .ui-weekdays .ui-error')"))) c.fail('no inline error for a window without weekdays');
    await page.evaluate("document.querySelector('dialog.ui-sheet[open] .ui-sheet-foot [data-cancel]').click(), true");
    await page.waitFor(`!(${sheetOpen})`);

    // 4. page switch saves at once
    await page.evaluate("document.querySelector('#ui-view .devices-page:nth-child(2) input[role=switch]').click(), true");
    await page.waitFor("!!document.querySelector('#ui-view .devices-page:nth-child(2).is-off')");
    const enabled = await page.evaluate("window.__inkboardUi.app.api.getPlaylist('t1').then((r) => r.entries[1].enabled)");
    if (enabled !== false) c.fail('the page switch did not save');

    // 5. keyboard reorder on the grip
    await page.evaluate("document.querySelector('#ui-view .devices-grip').focus(), true");
    await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: 'ArrowDown', code: 'ArrowDown', windowsVirtualKeyCode: 40 });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'ArrowDown', code: 'ArrowDown', windowsVirtualKeyCode: 40 });
    await page.waitFor("document.querySelector('#ui-view .devices-page')?.dataset.pageId === 'pg2'");
    if (!(await page.evaluate("document.activeElement?.classList.contains('devices-grip') && document.activeElement.dataset.index === '1'"))) c.fail('focus did not follow the moved page');

    // 6. settings: change the name -> save bar -> save -> title updates; invalid time zone stays inline
    await page.evaluate(setValue('#devices-form input[name=timezone]', 'Mars/Olympus'));
    await page.waitFor("document.querySelector('.ui-savebar').classList.contains('is-visible')");
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await sleep(300);
    if (!(await page.evaluate("document.querySelector('#devices-form input[name=timezone]').getAttribute('aria-invalid') === 'true'"))) c.fail('invalid time zone not shown inline');
    await page.evaluate(setValue('#devices-form input[name=timezone]', 'Europe/Berlin'));
    await page.evaluate(setValue('#devices-form input[name=name]', 'Küche groß'));
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await page.waitFor("document.querySelector('#ui-view h1').textContent === 'Küche groß' && !document.querySelector('.ui-savebar').classList.contains('is-visible')");

    // 7. location: only one value -> inline error
    await page.evaluate(setValue('#devices-form input[name=longitude]', ''));
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await sleep(300);
    if (!(await page.evaluate("document.querySelector('#devices-form input[name=longitude]').getAttribute('aria-invalid') === 'true'"))) c.fail('half a location not shown inline');
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-plain').click(), true");

    // 8. delete a device through the danger zone -> list without it
    await page.send('Page.navigate', { url: c.url('#/devices/t3') });
    await page.waitFor(`${ready} && !!document.querySelector('#ui-view .ui-danger-zone')`);
    await page.evaluate("document.querySelectorAll('#ui-view .ui-danger-zone .ui-row')[1].click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert[open] .ui-btn.is-danger').click(), true");
    await page.waitFor(`location.hash === '#/devices' && ${ready} && !!document.querySelector('#ui-view .devices-row')`);
    if (await page.evaluate("[...document.querySelectorAll('#ui-view .devices-row')].some((r) => r.textContent.includes('Kinderzimmer'))")) c.fail('the deleted device is still listed');

    // 9. Back on a dirty window sheet asks first (sheet with typed input is a leave guard)
    await page.send('Page.navigate', { url: c.url('#/devices') });
    await page.waitFor(ready);
    await page.evaluate("location.hash = '#/devices/t1', true");
    await page.waitFor(`location.hash === '#/devices/t1' && ${ready} && !!document.querySelector('#ui-view .devices-window')`);
    await page.evaluate("document.querySelector('#ui-view .devices-window').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=start]', '0700'));
    await page.evaluate('history.back(), true');
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate(clickText('dialog.ui-sheet.is-alert[open] .ui-btn', 'Weiter bearbeiten'));
    // the router restores the history entry first (asynchronous; slow when the whole check suite runs): wait for the
    // question to be gone instead of a fixed pause
    const kept = "!document.querySelector('dialog.ui-sheet.is-alert[open]') && document.querySelector('dialog.ui-sheet[open] input[name=start]')?.value === '07:00'";
    await page.waitFor(kept, 3000).catch(() => {});
    if (!(await page.evaluate(kept))) {
      const st = await page.evaluate("JSON.stringify({ hash: location.hash, open: [...document.querySelectorAll('dialog[open]')].map((d) => d.className), start: document.querySelector('dialog.ui-sheet[open] input[name=start]')?.value })");
      c.fail(`"Weiter bearbeiten" lost the typed time: ${st}`);
    }
  },
};
