// Browser check of the section "WLAN für Gäste" (wifi), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/wifi/. The flow in check() works on a network it creates itself (also against a real server) and
// deletes it again: add through the sheet (client-side password check first), the QR preview, edit and save with
// the password kept, an edit conflict (the other change is made through the API), switch to "open", delete.
// API: scripts/ui-checks/README.md.

const ready = 'document.body.dataset.ready === "1"';
const js = (fn) => `(${fn})()`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const api = (method, path, body) => `window.__inkboardUi.app.api.request(${JSON.stringify(method)}, ${JSON.stringify(path)}${body ? `, { body: ${JSON.stringify(body)} }` : ''})`;
const h1Is = (text) => async (page, c) => {
  const h1 = await page.evaluate("document.querySelector('#ui-view h1')?.textContent ?? ''");
  if (h1 !== text) c.fail(`title "${h1}", expected "${text}"`);
};
/** Waits until the QR image of the detail page has loaded (a decoded PNG with a size). */
const qrLoaded = "(() => { const i = document.querySelector('#ui-view .wifi-qr-img'); return !!i && i.complete && i.naturalWidth > 1; })()";

export default {
  id: 'wifi',
  pages: [
    { label: 'list', hash: '#/wifi', full: true, expect: async (page, c) => {
      await h1Is('WLAN für Gäste')(page, c);
      const s = await page.evaluate(js(`() => ({
        rows: [...document.querySelectorAll('#ui-view .wifi-row')].map((r) => ({ href: r.getAttribute('href'), text: r.textContent })),
        add: !!document.querySelector('#wifi-add'),
        editor: document.querySelector('#ui-view .wifi-editor-link')?.getAttribute('href'),
      })`));
      if (!s.add) c.fail('no "+" action');
      if (s.editor !== '#/editor') c.fail(`editor link ${s.editor}`);
      if (c.mock) {
        if (s.rows.length !== 3) c.fail(`${s.rows.length} networks listed, expected 3`);
        const werk = s.rows.find((r) => r.text.includes('Werkstatt'));
        if (!werk || !werk.text.includes('versteckt') || !werk.text.includes('offen') || !werk.text.includes('ohne Passwort')) c.fail(`row Werkstatt: ${werk?.text}`);
        if (!s.rows.some((r) => r.href === '#/wifi/1' && r.text.includes('Sonnenblume-Gast · WPA · Passwort gespeichert'))) c.fail('row Gäste-WLAN lacks its summary');
        if (s.rows.some((r) => /Kaktus|Regentonne/.test(r.text))) c.fail('a password is shown');
      }
    } },
    { label: 'list-en', hash: '#/wifi', query: 'lang=en', expect: h1Is('Guest Wi-Fi') },
    { label: 'empty', hash: '#/wifi', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty .ui-btn.is-primary')"))) c.fail('no empty state with an action');
    } },
    { label: 'error', hash: '#/wifi', query: 'fail=503', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state button')"))) c.fail('no error state with retry');
    } },
    { label: 'add-sheet', hash: '#/wifi', act: "document.querySelector('#wifi-add').click(), true", wait: 700, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet.wifi-sheet[open]');
        return d && { names: [...d.querySelectorAll('input[name], select[name]')].map((i) => i.name),
          focus: document.activeElement?.name, pwType: d.querySelector('input[name=password]').type,
          reveal: d.querySelector('.wifi-reveal')?.getAttribute('aria-label'),
          buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent) };
      }`));
      if (!s) return c.fail('add sheet not open');
      if (s.names.join(',') !== 'name,ssid,hidden,security,password') c.fail(`fields ${s.names.join(',')}`);
      if (s.focus !== 'name') c.fail(`focus on ${s.focus}, expected the name`);
      if (s.pwType !== 'password') c.fail('the password is visible by default');
      if (s.reveal !== 'Eingabe anzeigen') c.fail(`reveal toggle ${s.reveal}`);
      if (s.buttons.join('|') !== 'Abbrechen|Anlegen') c.fail(`sheet buttons ${s.buttons.join('|')}`);
    } },
    { label: 'add-sheet-invalid', hash: '#/wifi', mockOnly: true,
      act: js(`() => {
        document.querySelector('#wifi-add').click();
        setTimeout(() => {
          const d = document.querySelector('dialog.wifi-sheet[open]');
          const set = (n, v) => { const i = d.querySelector('[name=' + n + ']'); i.value = v; i.dispatchEvent(new Event('input', { bubbles: true })); };
          set('name', 'Gast');
          set('ssid', '"Gäste-Netz-mit-sehr-langem-Namen"');
          set('password', 'kurz');
          d.querySelector('button[type=submit]').click();
        }, 300);
        return true;
      }`),
      wait: 900,
      expect: async (page, c) => {
        const s = await page.evaluate(js(`() => {
          const d = document.querySelector('dialog.wifi-sheet[open]');
          return d && { errors: [...d.querySelectorAll('.ui-error')].map((e) => e.textContent), focus: document.activeElement?.name,
            quotes: !d.querySelector('.wifi-warn').hidden, over: !!d.querySelector('.ui-hint.wifi-over') };
        }`));
        if (!s) return c.fail('the sheet closed with invalid input');
        if (!s.errors.some((e) => e.includes('32 Bytes'))) c.fail(`no SSID length error: ${s.errors.join(' | ')}`);
        if (!s.errors.some((e) => e.includes('8 bis 63'))) c.fail(`no password error: ${s.errors.join(' | ')}`);
        if (s.focus !== 'ssid') c.fail(`focus on ${s.focus}, expected the first invalid field`);
        if (!s.quotes) c.fail('no Android quote warning');
        if (!s.over) c.fail('byte counter not marked');
      } },
    { label: 'detail', hash: '#/wifi/1', full: true, mockOnly: true, expect: async (page, c) => {
      await h1Is('Gäste-WLAN')(page, c);
      await page.waitFor(qrLoaded, 5000);
      const s = await page.evaluate(js(`() => ({
        alt: document.querySelector('#ui-view .wifi-qr-img')?.alt,
        ssid: document.querySelector('#ui-view input[name=ssid]')?.value,
        security: document.querySelector('#ui-view select[name=security]')?.value,
        pw: document.querySelector('#ui-view input[name=password]')?.value,
        placeholder: document.querySelector('#ui-view input[name=password]')?.placeholder,
        bar: document.querySelector('.ui-savebar')?.classList.contains('is-visible'),
        draft: document.querySelector('#ui-view .wifi-draft')?.hidden,
        danger: !!document.querySelector('#ui-view .ui-danger-zone #wifi-delete'),
      })`));
      if (s.alt !== 'QR-Code für Gäste-WLAN') c.fail(`alt ${s.alt}`);
      if (s.ssid !== 'Sonnenblume-Gast' || s.security !== 'WPA') c.fail(`form ${s.ssid} ${s.security}`);
      if (s.pw !== '') c.fail('the password field is not empty');
      if (s.placeholder !== 'gespeichert') c.fail(`placeholder ${s.placeholder}`);
      if (s.bar) c.fail('save bar visible before any change');
      if (!s.draft) c.fail('draft note visible before any change');
      if (!s.danger) c.fail('no delete action');
    } },
    { label: 'detail-en', hash: '#/wifi/3', query: 'lang=en', mockOnly: true, viewports: ['desktop', 'pixel-6a'], expect: async (page, c) => {
      await h1Is('Gartenhaus')(page, c);
      await page.waitFor(qrLoaded, 5000);
    } },
    { label: 'detail-dirty', hash: '#/wifi/1', mockOnly: true,
      act: js(`() => {
        const p = document.querySelector('#ui-view input[name=password]');
        p.value = '"neu-und-geheim"';
        p.dispatchEvent(new Event('input', { bubbles: true }));
        document.querySelector('#ui-view .wifi-reveal').click();
        return true;
      }`),
      expect: async (page, c) => {
        const s = await page.evaluate(js(`() => ({
          bar: document.querySelector('.ui-savebar')?.classList.contains('is-visible'),
          type: document.querySelector('#ui-view input[name=password]').type,
          pressed: document.querySelector('#ui-view .wifi-reveal').getAttribute('aria-pressed'),
          draft: document.querySelector('#ui-view .wifi-draft').hidden,
          quotes: [...document.querySelectorAll('#ui-view .wifi-warn')].filter((w) => !w.hidden).length,
        })`));
        if (!s.bar) c.fail('save bar not shown after a change');
        if (s.type !== 'text' || s.pressed !== 'true') c.fail(`reveal: ${s.type} ${s.pressed}`);
        if (s.draft) c.fail('no note that the code shows the saved state');
        if (s.quotes !== 1) c.fail(`${s.quotes} quote warnings, expected 1 (password)`);
      } },
    { label: 'detail-open', hash: '#/wifi/1', mockOnly: true, viewports: ['pixel-6a', 'desktop'],
      act: js(`() => {
        const s = document.querySelector('#ui-view select[name=security]');
        s.value = 'nopass';
        s.dispatchEvent(new Event('change', { bubbles: true }));
        return true;
      }`),
      expect: async (page, c) => {
        const s = await page.evaluate(js(`() => ({
          pw: document.querySelector('#ui-view .wifi-password').hidden,
          hint: document.querySelector('#ui-view .wifi-open-hint').hidden,
        })`));
        if (!s.pw) c.fail('password field shown for an open network');
        if (s.hint) c.fail('no hint that saving removes the stored password');
      } },
    { label: 'delete-confirm', hash: '#/wifi/2', mockOnly: true, act: "document.querySelector('#wifi-delete').click(), true", wait: 700, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet.is-alert[open]');
        return d && { text: d.textContent, focus: document.activeElement?.textContent, danger: !!d.querySelector('.ui-btn.is-danger') };
      }`));
      if (!s) return c.fail('no confirmation');
      if (!s.text.includes('„Werkstatt“')) c.fail('the confirmation does not name the network');
      if (s.focus !== 'Abbrechen') c.fail(`focus on ${s.focus}, expected "Abbrechen"`);
      if (!s.danger) c.fail('the delete button is not styled as destructive');
    } },
    { label: 'not-found', hash: '#/wifi/nope', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty a[href=\"#/wifi\"]')"))) c.fail('no way back from a missing network');
    } },
    { label: 'preview-error', hash: '#/wifi/1', query: 'fail=500', mockOnly: true, viewports: ['pixel-6a'], schemes: ['light'], expect: async (page, c) => {
      // fail= hits the detail request first: the page shows its error state with retry
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state button')"))) c.fail('no error state with retry');
    } },
  ],

  async check(page, c) {
    const fail = (m) => c.fail(`${c.vp.name}: ${m}`);
    const list = () => page.evaluate(`${api('GET', '/api/admin/wifi/networks')}`);
    let first = true;
    const open = async (hash) => {
      if (first) {
        first = false;
        await page.send('Page.navigate', { url: c.url(hash) });
      } else {
        await page.evaluate(js(`() => {
          document.querySelector('#ui-view > *')?.setAttribute('data-probe-stale', '');
          if (location.hash === ${JSON.stringify(hash)}) window.__inkboardUi.page.rerender();
          else location.hash = ${JSON.stringify(hash)};
          return true;
        }`));
      }
      await page.waitFor(`${ready} && location.hash === ${JSON.stringify(hash)} && !document.querySelector('#ui-view [data-probe-stale], #ui-view .ui-skeleton')`);
      await sleep(150);
    };
    const fill = (scope, values) => page.evaluate(js(`() => {
      const root = document.querySelector(${JSON.stringify(scope)});
      for (const [n, v] of Object.entries(${JSON.stringify(values)})) {
        const i = root.querySelector('[name=' + n + ']');
        if (i.type === 'checkbox') i.checked = v; else i.value = v;
        i.dispatchEvent(new Event(i.tagName === 'SELECT' || i.type === 'checkbox' ? 'change' : 'input', { bubbles: true }));
      }
      return true;
    }`));
    const tag = `${Date.now() % 100000}`;
    const name = `Probe WLAN ${tag}`;

    // 1. add through the sheet: a too short password is refused in the browser, then a valid one is saved
    await open('#/wifi');
    await page.evaluate("document.querySelector('#wifi-add').click(), true");
    await page.waitFor("!!document.querySelector('dialog.wifi-sheet[open] input[name=name]')");
    await fill('dialog.wifi-sheet[open]', { name, ssid: `Probe-${tag}`, password: 'kurz' });
    await page.evaluate("document.querySelector('dialog.wifi-sheet[open] button[type=submit]').click(), true");
    await sleep(300);
    if (!(await page.evaluate("!!document.querySelector('dialog.wifi-sheet[open] input[name=password][aria-invalid=true]')"))) fail('a too short password was not refused');
    await fill('dialog.wifi-sheet[open]', { password: 'probe-geheim-1' });
    await page.evaluate("document.querySelector('dialog.wifi-sheet[open] button[type=submit]').click(), true");
    await page.waitFor(`!document.querySelector('dialog.ui-sheet[open]') && /^#\\/wifi\\/[^/]+$/.test(location.hash) && ${ready} && !document.querySelector('#ui-view .ui-skeleton')`);
    const created = (await list()).find((n) => n.name === name);
    if (!created) return fail('the new network is not on the server');
    if (!created.hasPassword || created.security !== 'WPA') fail(`created ${JSON.stringify(created)}`);
    if (await page.evaluate("location.hash") !== `#/wifi/${created.id}`) fail('did not open the new network');

    // 2. the QR code is the server-rendered widget
    await page.waitFor(qrLoaded, 8000);

    // 3. edit the SSID and the hidden flag; the password stays
    await fill('#ui-view', { ssid: `Probe-${tag}-neu`, hidden: true });
    await page.waitFor("document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await page.waitFor("!document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
    let stored = (await list()).find((n) => n.id === created.id);
    if (stored?.ssid !== `Probe-${tag}-neu` || !stored.hidden || !stored.hasPassword) fail(`after save: ${JSON.stringify(stored)}`);

    // 4. an edit conflict: another client renames it; saving shows what is stored, saving again applies ours
    await page.evaluate(`${api('PUT', `/api/admin/wifi/networks/${created.id}`, { name: `${name} (anders)`, version: stored.version })}.then(() => true)`);
    await fill('#ui-view', { name: `${name} B` });
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await page.waitFor("!!document.querySelector('#ui-view .wifi-conflict:not([hidden])')");
    const conflictText = await page.evaluate("document.querySelector('#ui-view .wifi-conflict').textContent");
    if (!conflictText.includes('(anders)')) fail(`conflict box: ${conflictText}`);
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await page.waitFor("!document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
    stored = (await list()).find((n) => n.id === created.id);
    if (stored?.name !== `${name} B`) fail(`conflict resolution: ${stored?.name}`);

    // 5. "open" removes the stored password
    await fill('#ui-view', { security: 'nopass' });
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await page.waitFor("!document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
    stored = (await list()).find((n) => n.id === created.id);
    if (stored?.security !== 'nopass' || stored.hasPassword) fail(`open: ${JSON.stringify(stored)}`);

    // 6. delete through the danger zone
    await page.evaluate("document.querySelector('#wifi-delete').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open] .ui-btn.is-danger')");
    await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert[open] .ui-btn.is-danger').click(), true");
    await page.waitFor(`location.hash === '#/wifi' && ${ready} && !document.querySelector('dialog.ui-sheet[open]')`);
    if ((await list()).some((n) => n.id === created.id)) {
      fail('deleted network still on the server');
      await page.evaluate(`${api('DELETE', `/api/admin/wifi/networks/${created.id}`)}.then(() => true)`);
    }
  },
};
