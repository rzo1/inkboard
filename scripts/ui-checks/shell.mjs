// Browser check of the shell and the core pages: login, forced password change, start, "Mehr", account, not found,
// navigation per viewport (tab bar < 768, rail 768–1023, sidebar >= 1024), back links, sheet focus handling.
// Run by scripts/browser-check-ui.mjs.

const ready = 'document.body.dataset.ready === "1"';
const js = (fn) => `(${fn})()`;

/** Types into the input and submits the form, like a user (input events, requestSubmit). */
const typeAndSubmit = (selector, value) => js(`() => {
  const el = document.querySelector(${JSON.stringify(selector)});
  el.focus();
  el.value = ${JSON.stringify(value)};
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.form.requestSubmit();
  return true;
}`);

export default {
  id: 'shell',
  pages: [
    { label: 'login', query: 'auth=0', hash: '#/start', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("document.body.dataset.view === 'auth' && !!document.querySelector('#ui-auth input[type=password]')"))) c.fail('no login form');
    } },
    { label: 'login-wrong', query: 'auth=0', hash: '#/start', mockOnly: true, schemes: ['light'],
      act: typeAndSubmit('#ui-auth input[name=password]', 'wrong-password'),
      expect: async (page, c) => {
        await page.waitFor("!!document.querySelector('#ui-auth .ui-form-alert, #ui-auth .ui-error')");
      } },
    { label: 'password-forced', query: 'pwchange=1', hash: '#/start', mockOnly: true, expect: async (page, c) => {
      const n = await page.evaluate("document.querySelectorAll('#ui-auth input[type=password]').length");
      if (n !== 3) c.fail(`forced password change shows ${n} password fields, expected 3`);
    } },
    { label: 'start', hash: '#/start', full: true, expect: async (page, c) => {
      const h1 = await page.evaluate("document.querySelector('#ui-view h1').textContent");
      if (!/19/.test(h1)) c.fail(`start title is not today's date: ${h1}`);
      const nav = await page.evaluate(js(`() => {
        const vis = (el) => !!el && getComputedStyle(el).display !== 'none';
        return { tabbar: vis(document.querySelector('#ui-tabbar')), sidebar: vis(document.querySelector('#ui-sidebar')),
          sideWidth: document.querySelector('#ui-sidebar').getBoundingClientRect().width,
          tabs: [...document.querySelectorAll('#ui-tabbar .ui-tab')].map((a) => a.textContent),
          current: document.querySelector('#ui-tabbar [aria-current=page]')?.dataset.tab };
      }`));
      if (c.vp.mobile) {
        if (!nav.tabbar || nav.sidebar) c.fail('phones: tab bar expected, no sidebar');
        if (nav.tabs.join('|') !== 'Start|Essen|Aufgaben|Geräte|Mehr') c.fail(`tabs: ${nav.tabs.join('|')}`);
        if (nav.current !== 'start') c.fail('start tab not current');
      } else {
        if (nav.tabbar || !nav.sidebar) c.fail('desktop: sidebar expected, no tab bar');
        if (Math.round(nav.sideWidth) !== 240) c.fail(`sidebar width ${nav.sideWidth}`);
      }
    } },
    { label: 'start-en', query: 'lang=en', hash: '#/start', schemes: ['light'], expect: async (page, c) => {
      const h1 = await page.evaluate("document.querySelector('#ui-view h1').textContent");
      if (!/Saturday/.test(h1)) c.fail(`English start title: ${h1}`);
    } },
    { label: 'start-scrolled', hash: '#/start', schemes: ['light'], viewports: ['iphone-17-pro-max'],
      act: 'window.scrollTo(0, 400), true', expect: async () => {} },
    { label: 'more', hash: '#/more', full: true, expect: async (page, c) => {
      const n = await page.evaluate("document.querySelectorAll('#ui-view [data-nav]').length");
      if (n !== 14) c.fail(`"Mehr" lists ${n} areas, expected 14`);
    } },
    { label: 'account', hash: '#/account', expect: async (page, c) => {
      const back = await page.evaluate("document.querySelector('#ui-appbar .ui-back')?.getAttribute('href')");
      if (back !== '#/settings') c.fail(`account back link: ${back}`);
    } },
    { label: 'account-password-sheet', hash: '#/account', act: "document.querySelector('#account-password').click(), true", wait: 600,
      expect: async (page, c) => {
        const s = await page.evaluate(js(`() => {
          const d = document.querySelector('dialog.ui-sheet[open]');
          return d && { inside: d.contains(document.activeElement), buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent) };
        }`));
        if (!s) return c.fail('no sheet');
        if (!s.inside) c.fail('focus not in the sheet');
        if (!s.buttons.includes('Abbrechen')) c.fail(`sheet buttons: ${s.buttons}`);
      } },
    { label: 'not-found', hash: '#/nope', schemes: ['light'], expect: async () => {} },
    { label: 'tablet-rail', hash: '#/start', schemes: ['light'], viewports: ['desktop'],
      act: "document.querySelector('.ui-side-toggle').click(), true", expect: async (page, c) => {
        const w = await page.evaluate("document.querySelector('#ui-sidebar').getBoundingClientRect().width");
        if (Math.round(w) !== 76) c.fail(`collapsed rail width ${w}`);
        const names = await page.evaluate("[...document.querySelectorAll('#ui-sidebar .ui-side-link')].every((a) => a.textContent.trim().length > 0)");
        if (!names) c.fail('rail links lost their names');
        await page.evaluate("document.querySelector('.ui-side-toggle').click(), true");
      } },
  ],

  /** Flows across documents. */
  async check(page, c) {
    // login -> shell
    await page.send('Page.navigate', { url: c.url('#/meals', 'auth=0') });
    await page.waitFor(ready);
    await page.evaluate(typeAndSubmit('#ui-auth input[name=password]', 'admin'));
    await page.waitFor("document.body.dataset.view === 'shell' && document.body.dataset.ready === '1'");
    if ((await page.evaluate('location.hash')) !== '#/meals') c.fail('after login the requested page is not shown');

    // forced password change -> shell
    await page.send('Page.navigate', { url: c.url('#/start', 'pwchange=1') });
    await page.waitFor(ready);
    await page.evaluate(js(`() => {
      const f = document.querySelector('#ui-auth form');
      const set = (n, v) => { f.elements[n].value = v; f.elements[n].dispatchEvent(new Event('input', { bubbles: true })); };
      set('currentPassword', 'bootstrap'); set('newPassword', 'kurz'); set('repeatPassword', 'kurz');
      f.requestSubmit(); return true;
    }`));
    await page.waitFor("document.querySelector('#ui-auth [aria-invalid=true]')");
    await page.evaluate(js(`() => {
      const f = document.querySelector('#ui-auth form');
      const set = (n, v) => { f.elements[n].value = v; f.elements[n].dispatchEvent(new Event('input', { bubbles: true })); };
      set('newPassword', 'ein-langes-passwort'); set('repeatPassword', 'ein-langes-passwort');
      f.requestSubmit(); return true;
    }`));
    await page.waitFor("document.body.dataset.view === 'shell' && document.body.dataset.ready === '1'");

    // navigation: list -> detail-like page -> back link -> previous page, focus on the new title
    await page.send('Page.navigate', { url: c.url('#/settings') });
    await page.waitFor(ready);
    await page.evaluate("document.querySelector('#settings-account').click(), true");
    await page.waitFor("location.hash === '#/account' && document.body.dataset.ready === '1'");
    const focused = await page.evaluate("document.activeElement && document.activeElement.tagName");
    if (focused !== 'H1') c.fail(`after navigation focus is on ${focused}, expected the page title`);
    await page.evaluate("document.querySelector('#ui-appbar .ui-back').click(), true");
    await page.waitFor("location.hash === '#/settings' && document.body.dataset.ready === '1'");

    // Escape closes a sheet and focus returns to the opener
    await page.send('Page.navigate', { url: c.url('#/account') });
    await page.waitFor(ready);
    await page.evaluate("document.querySelector('#account-password').focus(), document.querySelector('#account-password').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet[open]')");
    await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await page.waitFor("!document.querySelector('dialog.ui-sheet[open]')");
    await new Promise((r) => setTimeout(r, 100));
    if ((await page.evaluate('document.activeElement && document.activeElement.id')) !== 'account-password') c.fail('focus did not return to the opener');

    // language switch re-renders the shell in English
    await page.evaluate("document.querySelector('input[name=language][value=en]').click(), true");
    await page.waitFor("document.documentElement.lang === 'en' && document.querySelector('#ui-view h1').textContent === 'Account'");
    await page.evaluate("localStorage.removeItem('inkboard.language'), true");

    // sign out -> login screen
    await page.evaluate("document.querySelector('#account-logout').click(), true");
    await page.waitFor("document.body.dataset.view === 'auth' && !!document.querySelector('#ui-auth input[type=password]')");
  },
};
