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
      // the mock's fixed clock is Sat 19.12.2026; a real server shows its own today
      if (c.mock ? !/19/.test(h1) : !/\d/.test(h1)) c.fail(`start title is not today's date: ${h1}`);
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
      if (c.mock ? !/Saturday/.test(h1) : !/(Mon|Tues|Wednes|Thurs|Fri|Satur|Sun)day/.test(h1)) c.fail(`English start title: ${h1}`);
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
        if (Math.round(w) !== 64) c.fail(`collapsed rail width ${w}`);
        const names = await page.evaluate("[...document.querySelectorAll('#ui-sidebar .ui-side-link')].every((a) => a.textContent.trim().length > 0)");
        if (!names) c.fail('rail links lost their names');
        await page.evaluate("document.querySelector('.ui-side-toggle').click(), true");
      } },
  ],

  /** Flows across documents. */
  async check(page, c) {
    if (c.mock) await authFlows(page, c);
    await navigationFlows(page, c);
    await probeVerificationR1(page, c);
    // the rest drives the mock's session (sign out, expired session, forced password change): mock only, a real
    // server's session is shared by the following check modules
    if (!c.mock) return;

    // sign out -> login screen
    await page.send('Page.navigate', { url: c.url('#/account') });
    await page.waitFor(ready);
    await page.evaluate("document.querySelector('#account-logout').click(), true");
    await page.waitFor("document.body.dataset.view === 'auth' && !!document.querySelector('#ui-auth input[type=password]')");

    await probeFlows(page, c);
    await probeFlowsRound2(page, c);
    await probeFlowsRound3(page, c);
  },
};

/** Login and the forced password change (the mock's auth flags). */
async function authFlows(page, c) {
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
}

/** Navigation, back link, focus, Escape in a sheet, the language switch (mock and real server). */
async function navigationFlows(page, c) {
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
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const typeInto = (sel, v) => js(`() => {
  const el = document.querySelector(${JSON.stringify(sel)});
  el.focus(); el.value = ${JSON.stringify(v)}; el.dispatchEvent(new Event('input', { bubbles: true })); el.blur(); return true;
}`);

/**
 * Attaches a probe form with a save bar (two fields with the same name) and a 100 ms page timer to the page on
 * screen through the page context, like a section would.
 */
const attachProbe = js(`async () => {
  const { h } = await import(new URL('/ui/core/dom.js', location.origin).href);
  const { saveBar, field } = await import(new URL('/ui/components/index.js', location.origin).href);
  const ctx = window.__inkboardUi.page;
  const form = h('form', { id: 'probe-form', novalidate: true },
    field({ name: 'slot', label: 'Slot 1', value: 'Frühstück', id: 'probe-slot1' }),
    field({ name: 'slot', label: 'Slot 2', value: 'Mittag', id: 'probe-slot2' }));
  ctx.view.append(form);
  window.__probeBar = saveBar({ form, ctx, onSave: async () => {} });
  window.__probeTicks = 0;
  const iv = setInterval(() => { window.__probeTicks += 1; }, 100);
  ctx.onCleanup(() => clearInterval(iv));
  return true;
}`);

/** Regression flows of the foundation's fix round 1 (save bar, Back + "Bleiben", sign out from a dirty page). */
async function probeFlows(page, c) {
  // 1. "Verwerfen" restores fields that share a name one by one
  await page.send('Page.navigate', { url: c.url('#/wifi') });
  await page.waitFor(ready);
  await page.evaluate(attachProbe);
  await page.evaluate(typeInto('#probe-slot1', 'Brunch'));
  await page.waitFor("document.querySelector('.ui-savebar').classList.contains('is-visible')");
  await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-plain').click(), true");
  const after = JSON.parse(await page.evaluate("JSON.stringify([document.querySelector('#probe-slot1').value, document.querySelector('#probe-slot2').value, window.__probeBar.isDirty()])"));
  if (after[0] !== 'Frühstück' || after[1] !== 'Mittag' || after[2]) c.fail(`discard of fields with the same name: ${JSON.stringify(after)}`);

  // 2. Back on a dirty page + "Bleiben" keeps the previous entry; the next Back + "Verwerfen" reaches it
  // in-document history [#/settings, #/more, #/wifi], so two Backs stay inside this document
  await page.send('Page.navigate', { url: c.url('#/settings') });
  await page.waitFor(ready);
  await page.evaluate("location.hash = '#/more', true");
  await page.waitFor("location.hash === '#/more' && document.body.dataset.ready === '1'");
  await page.evaluate("location.hash = '#/wifi', true");
  await page.waitFor("location.hash === '#/wifi' && document.body.dataset.ready === '1'");
  await page.evaluate(attachProbe);
  await page.evaluate(typeInto('#probe-slot1', 'X'));
  await page.evaluate('history.back(), true');
  await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
  await page.evaluate('history.back(), true'); // a second Back while the dialog is open: no second dialog
  await sleep(300);
  const dialogs = await page.evaluate("document.querySelectorAll('dialog.ui-sheet.is-alert[open]').length");
  if (dialogs !== 1) c.fail(`${dialogs} confirm dialogs open after two Backs`);
  await page.evaluate("document.querySelector('dialog.is-alert .ui-btn.is-secondary').click(), true");
  await page.waitFor("location.hash === '#/wifi'");
  await sleep(300);
  if ((await page.evaluate("document.querySelector('#probe-slot1')?.value")) !== 'X') c.fail('"Bleiben" lost the page or its input');
  await page.evaluate('history.back(), true');
  await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
  await page.evaluate("document.querySelector('dialog.is-alert .ui-btn.is-danger').click(), true");
  await sleep(500);
  const hash = await page.evaluate('location.hash');
  if (hash !== '#/more') c.fail(`after "Bleiben" and another Back the previous page is gone from history: ${hash}`);

  // 3. session lost on a dirty page, "Abmelden" in the re-login sheet: no save bar over the login form, timers stop,
  //    the login form is not re-rendered by later 401s
  await page.send('Page.navigate', { url: c.url('#/wifi') });
  await page.waitFor(ready);
  await page.evaluate(attachProbe);
  await page.evaluate(typeInto('#probe-slot1', 'Y'));
  await page.evaluate("window.__inkboardUi.app.mock.session.authenticated = false, window.__inkboardUi.app.data.persons({ refresh: true }).catch(() => {}), true");
  await page.waitFor("!!document.querySelector('dialog.ui-sheet[open] .ui-btn.is-extra')");
  await page.evaluate("document.querySelector('dialog.ui-sheet[open] .ui-btn.is-extra').click(), true");
  await page.waitFor("document.body.dataset.view === 'auth' && !!document.querySelector('#ui-auth input[type=password]')");
  await page.evaluate(js(`() => { const el = document.querySelector('#ui-auth input[type=password]'); el.value = 'halb'; el.dataset.probe = '1'; return true; }`));
  await sleep(300);
  const t1 = await page.evaluate('window.__probeTicks');
  await page.evaluate("window.__inkboardUi.app.data.persons({ refresh: true }).catch(() => {}), true"); // a late 401
  await sleep(500);
  const st = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
    bars: document.querySelectorAll('.ui-savebar').length,
    hasBarClass: document.body.classList.contains('ui-has-savebar'),
    sheets: document.querySelectorAll('dialog.ui-sheet[open]').length,
    ticks: window.__probeTicks,
    pw: document.querySelector('#ui-auth input[type=password]')?.value,
    same: document.querySelector('#ui-auth input[type=password]')?.dataset.probe === '1',
  })`)));
  if (st.bars || st.hasBarClass) c.fail(`save bar of the left page still there over the login screen: ${JSON.stringify(st)}`);
  if (st.sheets) c.fail('a sheet stayed open over the login screen');
  if (st.ticks > t1) c.fail(`page timers keep running after sign-out (${t1} -> ${st.ticks})`);
  if (!st.same || st.pw !== 'halb') c.fail('a later 401 re-rendered the login form and cleared the typed password');
}

/** Regression flows of the foundation's fix round 2 (adversary probes A, B, C). */
async function probeFlowsRound2(page, c) {
  // A. a sheet belongs to its page: Back closes it as cancelled, its onSubmit never runs on the next page
  await page.send('Page.navigate', { url: c.url('#/settings') });
  await page.waitFor(ready);
  await page.evaluate("location.hash = '#/wifi', true");
  await page.waitFor("location.hash === '#/wifi' && document.body.dataset.ready === '1'");
  await page.evaluate(js(`async () => {
    const { openSheet, field } = await import(new URL('/ui/components/index.js', location.origin).href);
    window.__probeSheet = { submitted: null, result: 'pending' };
    openSheet({ title: 'Probe', content: [field({ name: 'x', label: 'X', value: 'v' })],
      onSubmit: () => { window.__probeSheet.submitted = location.hash; return true; } })
      .then((r) => { window.__probeSheet.result = r; });
    return true;
  }`));
  await page.waitFor("!!document.querySelector('dialog.ui-sheet[open]')");
  await page.evaluate('history.back(), true');
  await page.waitFor("location.hash === '#/settings' && document.body.dataset.ready === '1'");
  await sleep(200);
  const sheetState = JSON.parse(await page.evaluate(js(`() => {
    const open = document.querySelectorAll('dialog.ui-sheet[open]').length;
    document.querySelector('dialog.ui-sheet form')?.requestSubmit();
    return JSON.stringify({ open, left: document.querySelectorAll('dialog.ui-sheet').length, ...window.__probeSheet });
  }`)));
  await sleep(100);
  const submitted = await page.evaluate('window.__probeSheet.submitted');
  if (sheetState.open || sheetState.left) c.fail(`a sheet stayed open after Back: ${JSON.stringify(sheetState)}`);
  if (sheetState.result !== null) c.fail(`the sheet's promise did not resolve as cancelled: ${JSON.stringify(sheetState.result)}`);
  if (submitted) c.fail(`the sheet of the left page submitted on ${submitted}`);

  // B. ctx.go() to the page on screen asks the leave guard; "Bleiben" keeps the input
  await page.send('Page.navigate', { url: c.url('#/wifi') });
  await page.waitFor(ready);
  await page.evaluate(attachProbe);
  await page.evaluate(typeInto('#probe-slot1', 'dirty'));
  await page.evaluate('window.__inkboardUi.page.go(location.hash), true');
  await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
  await page.evaluate("document.querySelector('dialog.is-alert .ui-btn.is-secondary').click(), true");
  await sleep(300);
  if ((await page.evaluate("document.querySelector('#probe-slot1')?.value")) !== 'dirty') c.fail('ctx.go() to the same hash dropped unsaved input');
  await page.evaluate('window.__probeBar.reset(), true');

  // C. a handler that finishes after the user left cannot draw over the next page (title, h1, app bar)
  await page.send('Page.navigate', { url: c.url('#/wifi') });
  await page.waitFor(ready);
  await page.evaluate('window.__staleCtx = window.__inkboardUi.page, true');
  await page.evaluate("location.hash = '#/account', true");
  await page.waitFor("location.hash === '#/account' && document.body.dataset.ready === '1'");
  const late = JSON.parse(await page.evaluate(js(`() => {
    let thrown = null;
    try { window.__staleCtx.page({ title: 'LATE' }); } catch (e) { thrown = e.name; }
    window.__staleCtx.setTitle('LATE');
    return JSON.stringify({ thrown, h1: document.querySelector('#ui-view h1')?.textContent,
      bar: document.querySelector('#ui-appbar .ui-appbar-title')?.textContent, section: document.querySelector('#ui-view').dataset.section });
  }`)));
  if (late.thrown !== 'AbortError') c.fail(`a stale ctx.page() did not throw AbortError: ${late.thrown}`);
  if (late.h1 === 'LATE' || late.bar === 'LATE' || late.section !== 'core-account') c.fail(`a late handler drew over the next page: ${JSON.stringify(late)}`);

  // the browser/status bar colour follows a manual theme choice, not only prefers-color-scheme
  await page.send('Page.navigate', { url: c.url('#/start', 'theme=dark') });
  await page.waitFor(ready);
  const colors = await page.evaluate("[...document.querySelectorAll('meta[name=theme-color]')].map((m) => m.content).join(',')");
  if (colors !== '#171614,#171614') c.fail(`theme-color metas with theme=dark: ${colors}`);
}

/** Regression flows of the foundation's fix round 3 (adversary findings: dead ctx, re-login, dirty sheet, load error). */
async function probeFlowsRound3(page, c) {
  const vp = c.vp.name;
  // 1. a sheet that stays open across ctx.rerender() saves and refreshes the page every time
  await page.send('Page.navigate', { url: c.url('#/wifi') });
  await page.waitFor(ready);
  await page.evaluate(js(`async () => {
    window.__renders = 0;
    document.addEventListener('ui-rendered', () => { window.__renders++; });
    const ctx = window.__inkboardUi.page;
    const { openSheet } = await import(new URL('/ui/components/sheet.js', location.origin).href);
    openSheet({ title: 'Probe', content: [], onSubmit: async () => { await ctx.rerender(); return false; } });
    return true;
  }`));
  await page.waitFor("!!document.querySelector('dialog.ui-sheet[open]')");
  for (let i = 1; i <= 3; i++) {
    await page.evaluate("document.querySelector('dialog.ui-sheet[open] form').requestSubmit(), true");
    await page.waitFor(`window.__renders >= ${i} && document.body.dataset.ready === '1'`).catch(() => {});
  }
  await sleep(200);
  const renders = await page.evaluate('window.__renders');
  if (renders !== 3) c.fail(`[${vp}] three saves in a sheet that stays open refreshed the page ${renders} time(s), expected 3`);
  await page.evaluate("document.querySelector('dialog.ui-sheet[open] [data-cancel]')?.click(), true");

  // 2. an expired session: Back does not close the re-login dialog, the shell is not usable without a session
  await page.send('Page.navigate', { url: c.url('#/more') });
  await page.waitFor(ready);
  await page.evaluate("location.hash = '#/account', true");
  await page.waitFor(`${ready} && document.body.dataset.route === 'account'`);
  await page.evaluate("(() => { const a = window.__inkboardUi.app; a.mock.session.authenticated = false; a.api.listPersons().catch(() => {}); return true; })()");
  await page.waitFor("!!document.querySelector('dialog.ui-sheet[open]')");
  await page.evaluate('history.back(), true');
  await sleep(600);
  const relog = JSON.parse(await page.evaluate("JSON.stringify({ route: document.body.dataset.route, dialog: !!document.querySelector('dialog.ui-sheet[data-persistent][open]'), view: document.body.dataset.view })"));
  if (relog.view === 'shell' && !relog.dialog) c.fail(`[${vp}] the re-login dialog was closed by Back; shell on #/${relog.route} without a session`);
  // closed anyway (the Android back gesture closes even a non-dismissible dialog): the login view takes over
  await page.evaluate("document.querySelector('dialog.ui-sheet[data-persistent][open]')?.close(), true");
  await sleep(300);
  if ((await page.evaluate('document.body.dataset.view')) !== 'auth') c.fail(`[${vp}] a closed re-login dialog left the shell usable without a session`);

  // 3. Back with typed input in a sheet asks first; "Bleiben" keeps page, sheet and input
  await page.send('Page.navigate', { url: c.url('#/more') });
  await page.waitFor(ready);
  await page.evaluate("location.hash = '#/account', true");
  await page.waitFor(`${ready} && document.body.dataset.route === 'account'`);
  await page.evaluate("document.querySelector('#account-password').click(), true");
  await page.waitFor("!!document.querySelector('dialog.ui-sheet[open] input[type=password]')");
  await page.evaluate("(() => { const i = document.querySelector('dialog.ui-sheet[open] input[type=password]'); i.value = 'half typed'; i.dispatchEvent(new Event('input', { bubbles: true })); return true; })()");
  await page.evaluate('history.back(), true');
  await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')").catch(() => {});
  const asked = await page.evaluate("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
  if (!asked) c.fail(`[${vp}] Back with typed input in a sheet did not ask`);
  else {
    await page.evaluate("document.querySelector('dialog.is-alert .ui-btn.is-secondary').click(), true");
    await sleep(400);
    const kept = JSON.parse(await page.evaluate("JSON.stringify({ hash: location.hash, value: document.querySelector('dialog.ui-sheet[open] input[type=password]')?.value })"));
    if (kept.hash !== '#/account' || kept.value !== 'half typed') c.fail(`[${vp}] "Bleiben" lost the sheet or its input: ${JSON.stringify(kept)}`);
    // "Verwerfen" leaves the page and closes the sheet
    await page.evaluate('history.back(), true');
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.is-alert .ui-btn:not(.is-secondary)').click(), true");
    // the hash is already '#/more' while the question is open (and ready is still '1' from #/account): wait for the
    // render of #/more itself
    await page.waitFor("document.body.dataset.route === 'more' && document.body.dataset.ready === '1'").catch(() => {});
    await page.waitFor("!document.querySelector('dialog.ui-sheet[open]')", 3000).catch(() => {});
    if (await page.evaluate("!!document.querySelector('dialog.ui-sheet[open]')")) c.fail(`[${vp}] "Verwerfen" left the sheet open`);
  }

  // 4. a section that fails to load: app bar and document title name that section, not the page before
  await page.send('Network.enable', {}).catch(() => {});
  await page.send('Network.setBlockedURLs', { urls: ['*/ui/sections/wifi.js*'] });
  try {
    await page.send('Page.navigate', { url: c.url('#/start') });
    await page.waitFor(ready);
    await page.evaluate("location.hash = '#/wifi', true");
    await page.waitFor(`${ready} && document.body.dataset.route === 'wifi'`);
    const st = JSON.parse(await page.evaluate(js(`async () => {
      const { SECTIONS } = await import(new URL('/ui/sections/index.js', location.origin).href);
      const want = window.__inkboardUi.app.i18n.t(SECTIONS.find((s) => s.id === 'wifi').titleKey);
      return JSON.stringify({ want, bar: document.querySelector('#ui-appbar .ui-appbar-title')?.textContent, doc: document.title,
        h1: document.querySelector('#ui-view h1')?.textContent, retry: !!document.querySelector('#ui-view .ui-error-state button') });
    }`)));
    if (st.bar !== st.want || !st.doc.startsWith(st.want) || st.h1 !== st.want) c.fail(`[${vp}] failed section load keeps the previous page's title: ${JSON.stringify(st)}`);
    if (!st.retry) c.fail(`[${vp}] failed section load shows no error state with retry (was the module blocked?)`);
  } finally {
    await page.send('Network.setBlockedURLs', { urls: [] });
  }
}

const key = async (page, k, code, vk, shift = false) => {
  const modifiers = shift ? 8 : 0;
  await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: k, code, windowsVirtualKeyCode: vk, modifiers });
  await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code, windowsVirtualKeyCode: vk, modifiers });
};

/** Regression flows of the verification findings, round 1 (admin UI refresh). Mock and real server. */
async function probeVerificationR1(page, c) {
  const vp = c.vp.name;

  // 1. the language segment keeps the keyboard focus when the arrow keys switch the language
  await page.send('Page.navigate', { url: c.url('#/account') });
  await page.waitFor(ready);
  await page.evaluate("document.querySelector('input[name=language][value=de]').focus(), true");
  await key(page, 'ArrowRight', 'ArrowRight', 39);
  await page.waitFor("document.documentElement.lang === 'en' && document.body.dataset.ready === '1'");
  await sleep(200);
  const lf = await page.evaluate("(() => { const a = document.activeElement; return a ? `${a.tagName}:${a.name || ''}:${a.value || ''}` : null; })()");
  if (lf !== 'INPUT:language:en') c.fail(`[${vp}] the language switch by arrow key moved the focus to ${lf}`);
  await page.evaluate("localStorage.removeItem('inkboard.language'), true");

  // 2. Tab / Shift+Tab never leave the focused control hidden under the fixed app bar or tab bar (WCAG 2.4.11)
  const obscured = js(`() => {
    const a = document.activeElement;
    if (!a || a === document.body || !document.getElementById('ui-view').contains(a)) return null;
    const r = a.getBoundingClientRect();
    if (!r.width || !r.height) return null;
    const x = r.left + r.width / 2;
    const y = Math.min(Math.max(r.top + r.height / 2, 0), innerHeight - 1);
    const hit = document.elementFromPoint(x, y);
    const bar = hit && hit.closest('#ui-tabbar, #ui-appbar, .ui-savebar, .todos-quickbar');
    return bar && !bar.contains(a) ? (a.textContent || a.name || a.tagName).trim().slice(0, 40) + ' under #' + (bar.id || bar.className) : null;
  }`);
  for (const hash of ['#/more', '#/settings']) {
    await page.send('Page.navigate', { url: c.url(hash) });
    await page.waitFor(ready);
    const hidden = new Set();
    for (const shift of [false, true]) {
      for (let i = 0; i < 30; i++) {
        await key(page, 'Tab', 'Tab', 9, shift);
        await sleep(30);
        const o = await page.evaluate(obscured);
        if (o) hidden.add(o);
      }
    }
    if (hidden.size) c.fail(`[${vp}] ${hash}: keyboard focus hidden under a fixed bar: ${[...hidden].slice(0, 3).join(' | ')}`);
  }

  // 3. a section stylesheet that failed to load once is loaded again by "Erneut versuchen" (no full reload needed),
  //    and the failure says "no connection", not "unexpected error"
  await page.send('Network.enable', {}).catch(() => {});
  await page.send('Network.setBlockedURLs', { urls: ['*/ui/sections/meals.css*'] });
  try {
    await page.send('Page.navigate', { url: c.url('#/start') });
    await page.waitFor(ready);
    await page.evaluate("location.hash = '#/meals', true");
    await page.waitFor(`${ready} && document.body.dataset.route === 'meals'`);
    const st = JSON.parse(await page.evaluate(js(`() => JSON.stringify({
      retry: !!document.querySelector('#ui-view .ui-error-state button'),
      text: document.querySelector('#ui-view .ui-error-state p')?.textContent,
      want: window.__inkboardUi.app.i18n.t('error.network'),
    })`)));
    if (!st.retry) c.fail(`[${vp}] a failed section stylesheet shows no error state with retry`);
    if (st.text !== st.want) c.fail(`[${vp}] a failed section load says "${st.text}", expected the network message`);
  } finally {
    await page.send('Network.setBlockedURLs', { urls: [] });
  }
  await page.evaluate("document.querySelector('#ui-view .ui-error-state button')?.click(), true");
  await page.waitFor(`${ready} && !document.querySelector('#ui-view .ui-error-state') && !!document.querySelector('#ui-view .meals-weekbar')`);
  const css = await page.evaluate(js(`() => ({
    sheets: [...document.querySelectorAll('link[data-section-css=meals]')].map((l) => !!l.sheet),
    display: getComputedStyle(document.querySelector('#ui-view .meals-weekbar')).display,
  })`));
  if (css.sheets.length !== 1 || !css.sheets[0] || css.display !== 'flex') c.fail(`[${vp}] after Retry the section stylesheet is still missing: ${JSON.stringify(css)}`);

  // 4. a new message shows no stray "null" (the danger zone exists only for saved messages)
  await page.send('Page.navigate', { url: c.url('#/messages/new') });
  await page.waitFor(ready);
  const stray = await page.evaluate(js(`() => {
    const w = document.createTreeWalker(document.getElementById('ui-view'), NodeFilter.SHOW_TEXT);
    while (w.nextNode()) if (w.currentNode.textContent.trim() === 'null') return true;
    return false;
  }`));
  if (stray) c.fail(`[${vp}] #/messages/new shows the text "null"`);

  // 5. German coordinates use the decimal comma (mock: the kitchen device has 50.5 / 10.0)
  if (c.mock) {
    await page.send('Page.navigate', { url: c.url('#/devices/t1') });
    await page.waitFor(`${ready} && !!document.querySelector('input[name=latitude]')`);
    const coords = await page.evaluate("[document.querySelector('input[name=latitude]').value, document.querySelector('input[name=longitude]').value].join(' / ')");
    if (coords !== '50,5 / 10') c.fail(`[${vp}] German device coordinates: ${coords}`);
  }

  // 6. 200 % page zoom on the phones (220 CSS px wide): every tab fits, the to-do quick add stays usable
  if (c.vp.mobile) {
    await page.send('Emulation.setDeviceMetricsOverride', { width: 220, height: 478, deviceScaleFactor: c.vp.dpr * 2, mobile: true });
    try {
      await page.send('Page.navigate', { url: c.url('#/todos') });
      await page.waitFor(ready);
      await sleep(200);
      const z = JSON.parse(await page.evaluate(js(`() => {
        const vw = document.documentElement.clientWidth;
        const tabs = [...document.querySelectorAll('#ui-tabbar .ui-tab')].map((t) => { const r = t.getBoundingClientRect(); return { right: r.right, left: r.left, w: r.width }; });
        const bar = document.querySelector('.todos-quickbar');
        const q = (s) => { const el = document.querySelector(s); if (!el || !bar || bar.hidden) return null; const r = el.getBoundingClientRect(); return { left: r.left, right: r.right, w: r.width }; };
        return JSON.stringify({ vw, tabs, input: q('#todos-quick-input'), add: q('#todos-quick-add') });
      }`)));
      const cut = z.tabs.filter((t) => t.right > z.vw + 0.5 || t.left < -0.5 || t.w < 40);
      if (z.tabs.length !== 5 || cut.length) c.fail(`[${vp}] 200 % zoom: tab bar does not fit ${z.vw}px: ${JSON.stringify(z.tabs)}`);
      if (z.input && z.input.w < 100) c.fail(`[${vp}] 200 % zoom: the quick-add title field is ${Math.round(z.input.w)}px wide`);
      if (z.add && z.add.right > z.vw + 0.5) c.fail(`[${vp}] 200 % zoom: the quick-add button is cut off (${Math.round(z.add.right)} > ${z.vw})`);
    } finally {
      await page.send('Emulation.setDeviceMetricsOverride', { width: c.vp.width, height: c.vp.height, deviceScaleFactor: c.vp.dpr, mobile: c.vp.mobile });
    }
  }
}
