// Browser check of the section "Aufgaben" (todos), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop, light and dark. Every page is opened in mock mode (or against a server with --base), audited (console
// errors, CSP, missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted into
// target/ui-shots/todos/. The flows in check() cover check-off + undo, quick add, the item sheet (edit, move, delete),
// a stale version (409) and the leave guard. API: scripts/ui-checks/README.md.

const ready = 'document.body.dataset.ready === "1"';
const js = (fn) => `(${fn})()`;
const sheetOpen = "!!document.querySelector('dialog.todos-sheet[open]')";
const clickOpen = (title) => js(`() => {
  const b = [...document.querySelectorAll('#ui-view .todos-open')].find((x) => x.querySelector('.todos-title-text').textContent === ${JSON.stringify(title)});
  b.click(); return true;
}`);
const clickChip = (value) => `document.querySelector('#ui-view .todos-filter [data-value="${value}"]').click(), true`;
const titles = (sel = '#ui-view .todos-group:not(.todos-done) .todos-title-text') => `[...document.querySelectorAll(${JSON.stringify(sel)})].map((x) => x.textContent)`;

export default {
  id: 'todos',
  pages: [
    // the start page's "+n weitere fällige Aufgaben" link: only what is due today or overdue, of everyone
    { label: 'due', hash: '#/todos?show=due', expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({
        view: !!document.querySelector('#ui-view .todos-due-view'),
        rows: document.querySelectorAll('#ui-view .todos-due-view .todos-item').length,
        notDue: document.querySelectorAll('#ui-view .todos-due-view .todos-item:not(.is-overdue) .todos-due:not(.is-today)').length,
        done: !!document.querySelector('#ui-view .todos-done'),
        all: document.querySelector('#todos-due-all')?.getAttribute('href'),
        empty: !!document.querySelector('#ui-view .ui-empty'),
      })`));
      // a household without any to-do shows the page's empty state (with quick add) instead
      if (!s.view && !(s.empty && !c.mock)) c.fail('no due view for ?show=due');
      if (!s.view) return;
      if (c.mock && !s.rows) c.fail('the due view lists nothing in the mock');
      if (s.notDue) c.fail(`${s.notDue} rows that are not due`);
      if (s.done) c.fail('the due view shows the done group');
      if (s.all !== '#/todos') c.fail(`"show all" links to ${s.all}`);
    } },
    { label: 'list', hash: '#/todos?person=all', expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({
        h1: document.querySelector('#ui-view h1')?.textContent,
        chips: [...document.querySelectorAll('#ui-view .todos-filter button')].map((b) => b.dataset.value),
        groups: document.querySelectorAll('#ui-view .todos-group:not(.todos-done)').length,
        overdue: [...document.querySelectorAll('#ui-view .todos-item.is-overdue .todos-due')].map((x) => x.textContent),
        quick: (() => { const r = document.querySelector('.todos-quickbar')?.getBoundingClientRect(); return r && { bottom: r.bottom, h: innerHeight }; })(),
        tabbar: document.querySelector('#ui-tabbar')?.getBoundingClientRect().top ?? null,
        done: document.querySelectorAll('#ui-view .todos-done .todos-item').length,
        // what a screen reader gets besides the name (aria-label replaces the button's content)
        described: [...document.querySelectorAll('#ui-view .todos-item')].map((li) => {
          const desc = (el) => (el.getAttribute('aria-describedby') || '').split(' ').filter(Boolean).map((id) => document.getElementById(id)?.textContent ?? '#missing').join(' ');
          return { overdue: li.classList.contains('is-overdue'), high: !!li.querySelector('.todos-prio'), done: li.classList.contains('is-done'),
            notes: li.querySelector('.todos-note')?.textContent ?? '', open: desc(li.querySelector('.todos-open')), check: desc(li.querySelector('.todos-check')) };
        }),
        kb: document.querySelector('.todos-quickbar')?.style.getPropertyValue('--ui-kb'),
      })`));
      if (!['Aufgaben', 'To-dos'].includes(s.h1)) c.fail(`title ${s.h1}`);
      if (c.mock) {
        if (s.chips.join() !== 'all,p1,p2,p3,p4,shared') c.fail(`chips ${s.chips.join()}`);
        if (s.groups !== 5) c.fail(`"Alle" shows ${s.groups} owner groups, expected 5`);
        if (!s.overdue.length || !s.overdue.every((x) => /überfällig/.test(x))) c.fail(`overdue labels: ${s.overdue.join(' | ')}`);
        if (s.done < 2) c.fail(`recently done: ${s.done}`);
        const od = s.described.filter((d) => d.overdue);
        if (!od.length || !od.every((d) => /überfällig/.test(d.open) && /überfällig/.test(d.check))) c.fail(`overdue not in the accessible description: ${JSON.stringify(od)}`);
        const hi = s.described.filter((d) => d.high);
        if (!hi.length || !hi.every((d) => /wichtig/.test(d.open))) c.fail(`priority not in the accessible description: ${JSON.stringify(hi)}`);
        const withNotes = s.described.filter((d) => d.notes && !d.done);
        if (!withNotes.length || !withNotes.every((d) => d.open.includes(d.notes))) c.fail('notes not in the accessible description');
        const done = s.described.filter((d) => d.done);
        if (!done.length || !done.every((d) => /erledigt/.test(d.open))) c.fail(`done time not in the accessible description: ${JSON.stringify(done)}`);
        if (s.described.some((d) => /#missing/.test(d.open + d.check))) c.fail('aria-describedby points at a missing id');
      }
      // the quick-add bar follows the on-screen keyboard (--ui-kb, as the sheets do)
      if (s.kb !== '0px') c.fail(`quick-add bar has no keyboard inset (--ui-kb ${JSON.stringify(s.kb)})`);
      if (c.vp.mobile) {
        const kb = await page.evaluate(js(`async () => {
          const f = document.querySelector('.todos-quickbar'); const old = f.style.getPropertyValue('--ui-kb');
          f.style.setProperty('--ui-kb', '320px');
          // every property transitions (theme.css reduced motion sets a 0.01ms duration): let it end
          await new Promise((r) => setTimeout(r, 60));
          f.getAnimations().forEach((a) => a.finish());
          const r = f.getBoundingClientRect(); f.style.setProperty('--ui-kb', old);
          return { gap: innerHeight - r.bottom };
        }`));
        if (Math.abs(kb.gap - 328) > 1) c.fail(`with a 320px keyboard the bar sits ${kb.gap}px above the bottom, expected 328`);
      }
      if (!s.quick) return c.fail('no quick-add bar');
      if (c.vp.mobile && s.tabbar !== null && s.quick.bottom > s.tabbar + 0.5) c.fail('quick-add bar overlaps the tab bar');
      if (s.quick.bottom > s.quick.h) c.fail('quick-add bar outside the viewport');
    } },
    { label: 'person', hash: '#/todos?person=all', act: "document.querySelectorAll('#ui-view .todos-filter button')[1].click(), true", expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({
        pressed: document.querySelector('#ui-view .todos-filter [aria-pressed=true]')?.dataset.value,
        placeholder: document.querySelector('#todos-quick-input').placeholder,
        ownerHidden: document.querySelector('#todos-quick-owner').hidden,
        grips: document.querySelectorAll('#ui-view .todos-grip').length,
      })`));
      if (!s.pressed || s.pressed === 'all') c.fail(`pressed chip ${s.pressed}`);
      if (c.mock && !/Anna/.test(s.placeholder)) c.fail(`placeholder ${s.placeholder}`);
      if (!s.ownerHidden) c.fail('owner select shown in a person filter');
      if (c.mock && s.grips < 2) c.fail('no drag handles');
    } },
    // the quick-add bar is fixed (thumb reach), so a stitched full-page capture would paint it mid-page: scroll instead
    { label: 'scrolled', hash: '#/todos?person=all', act: 'window.scrollTo(0, document.body.scrollHeight), true', viewports: ['pixel-6a', 'iphone-17-pro-max'],
      expect: async (page, c) => {
        // the last row stays above the quick-add bar
        const gap = await page.evaluate("(() => { const bar = document.querySelector('.todos-quickbar').getBoundingClientRect(); if (!bar.height) return 999; const el = [...document.querySelectorAll('#ui-view .ui-list, #ui-view .todos-done-foot, #ui-view .ui-empty')].at(-1); if (!el) return null; const last = el.getBoundingClientRect(); return bar.top - last.bottom; })()");
        if (gap === null) return c.fail('nothing on the to-do page');
        if (gap < 0) c.fail(`the last row is hidden behind the quick-add bar (${gap}px)`);
      } },
    { label: 'household', hash: '#/todos?person=all', act: clickChip('shared'), schemes: ['light'], expect: async () => {} },
    { label: 'done-all', hash: '#/todos?person=all', act: "document.querySelector('#ui-view [data-focus-key=done-toggle]').click(), true", mockOnly: true, schemes: ['light'],
      expect: async (page, c) => {
        const n = await page.evaluate("document.querySelectorAll('#ui-view .todos-done .todos-item').length");
        if (n < 3) c.fail(`all done shows ${n}`);
      } },
    { label: 'sheet', hash: '#/todos?person=all', act: clickOpen('Weihnachtskarten schreiben'), wait: 600, mockOnly: true, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.todos-sheet[open]');
        if (!d) return null;
        return { title: d.querySelector('[name=title]').value, date: d.querySelector('[name="due.date"]').value, notes: d.querySelector('[name=notes]').value,
          buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent.trim()), move: d.querySelectorAll('[data-move]').length,
          inside: d.contains(document.activeElement), owner: d.querySelector('[name=owner]').value };
      }`));
      if (!s) return c.fail('no sheet');
      if (s.title !== 'Weihnachtskarten schreiben' || !s.date || !s.notes) c.fail(`sheet values ${JSON.stringify(s)}`);
      if (!s.buttons.includes('Abbrechen') || !s.buttons.includes('Speichern') || !s.buttons.some((b) => /löschen/.test(b))) c.fail(`buttons ${s.buttons}`);
      if (s.move !== 2) c.fail('no up/down buttons');
      if (s.owner !== 'p1') c.fail(`owner ${s.owner}`);
      if (!s.inside) c.fail('focus outside the sheet');
    } },
    { label: 'new-sheet', hash: '#/todos?person=all', act: "document.querySelector('#todos-new').click(), true", wait: 600, expect: async (page, c) => {
      if (!(await page.evaluate(sheetOpen))) c.fail('no new sheet');
      const focus = await page.evaluate("document.activeElement?.name");
      if (focus !== 'title') c.fail(`focus on ${focus}, expected the title`);
    } },
    { label: 'en', hash: '#/todos?person=all', query: 'lang=en', expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({ h1: document.querySelector('#ui-view h1').textContent, ph: document.querySelector('#todos-quick-input').placeholder,
        due: [...document.querySelectorAll('#ui-view .todos-due')].map((x) => x.textContent).join('|') })`));
      if (s.h1 !== 'To-dos' || !/New to-do/.test(s.ph)) c.fail(`English: ${JSON.stringify(s)}`);
      if (c.mock && !/overdue/.test(s.due)) c.fail(`English due labels: ${s.due}`);
    } },
    { label: 'en-sheet', hash: '#/todos?person=all', query: 'lang=en', act: clickOpen('Fahrrad aufpumpen'), wait: 600, mockOnly: true, schemes: ['dark'], expect: async (page, c) => {
      const time = await page.evaluate("document.querySelector('dialog.todos-sheet[open] [name=\"due.time\"]')?.value");
      if (time !== '18:00') c.fail(`due time ${time}`);
    } },
    { label: 'empty', hash: '#/todos?person=all', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({ empty: !!document.querySelector('#ui-view .ui-empty'), quick: !!document.querySelector('.todos-quickbar:not([hidden])') })`));
      if (!s.empty || !s.quick) c.fail(`empty state ${JSON.stringify(s)}`);
    } },
    { label: 'error', hash: '#/todos?person=all', query: 'fail=503', mockOnly: true, schemes: ['light'], allowConsole: ['503', 'Failed to load'], expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state')"))) c.fail('no error state');
    } },
  ],

  async check(page, c) {
    const diag = "JSON.stringify({ dialogs: [...document.querySelectorAll('dialog[open]')].map((d) => d.className + ':' + d.textContent.slice(0, 80)), alert: document.querySelector('dialog .ui-form-alert')?.textContent, invalid: [...document.querySelectorAll('dialog [aria-invalid]')].map((x) => x.name), toasts: [...document.querySelectorAll('.ui-toast')].map((t) => t.textContent), hash: location.hash, vals: [...document.querySelectorAll('dialog[open] [name]')].map((x) => x.name + '=' + x.value), uv: document.querySelector('dialog[open] input[type=date]')?.uiValidate?.() })";
    const origWait = page.waitFor;
    const origEval = page.evaluate;
    page = { ...page, evaluate: async (expr) => {
      try {
        return await origEval(expr);
      } catch (e) {
        throw new Error(`${e.message.split('\n')[0]} in ${String(expr).slice(0, 120)}`);
      }
    }, waitFor: async (expr, ms) => {
      try {
        return await origWait(expr, ms);
      } catch (e) {
        throw new Error(`${e.message} | ${await page.evaluate(diag).catch(() => '?')}`);
      }
    } };
    const go = async (q = '') => {
      await page.send('Page.navigate', { url: c.url('#/todos?person=all', q) });
      await page.waitFor(ready);
    };

    if (!c.mock) {
      // against a real server: quick add to the household, reorder, check off + undo, delete (the version goes in the
      // query of DELETE), leaving the server's data as it was. Works on an empty household and on one with data: two
      // own items are added, so a move is always possible, and positions are measured inside their own group.
      await go();
      const stamp = Date.now() % 100000;
      const title = `UI-Check ${c.vp.name} ${stamp}`;
      const other = `UI-Check ${c.vp.name} ${stamp} B`;
      const quickAdd = (t) => js(`() => {
        const s = document.querySelector('#todos-quick-owner'); s.value = 'shared'; s.dispatchEvent(new Event('change', { bubbles: true }));
        const i = document.querySelector('#todos-quick-input'); i.value = ${JSON.stringify(t)};
        i.dispatchEvent(new Event('input', { bubbles: true })); i.form.requestSubmit(); return true;
      }`);
      for (const t of [title, other]) {
        await page.evaluate(quickAdd(t));
        await page.waitFor(`${titles()}.includes(${JSON.stringify(t)})`);
      }
      // the open titles of the group that holds `title`
      const groupTitles = js(`() => {
        const g = [...document.querySelectorAll('#ui-view .todos-group:not(.todos-done)')].find((x) => [...x.querySelectorAll('.todos-title-text')].some((e) => e.textContent === ${JSON.stringify(title)}));
        return g ? [...g.querySelectorAll('.todos-title-text')].map((e) => e.textContent) : [];
      }`);
      const before = await page.evaluate(groupTitles);
      const idx = before.indexOf(title);
      const dir = idx > 0 ? 'up' : 'down';
      const want = idx > 0 ? idx - 1 : idx + 1;
      await page.evaluate(clickOpen(title));
      await page.waitFor(sheetOpen);
      await page.evaluate(`document.querySelector('dialog.todos-sheet[open] [data-move=${dir}]').click(), true`);
      await page.waitFor(`(${groupTitles}).indexOf(${JSON.stringify(title)}) === ${want}`);
      await page.evaluate("document.querySelector('dialog.todos-sheet[open] [data-cancel]').click(), true");
      await page.waitFor(`!(${sheetOpen})`);
      await page.evaluate(js(`() => {
        const li = [...document.querySelectorAll('#ui-view .todos-group:not(.todos-done) .todos-item')].find((x) => x.querySelector('.todos-title-text').textContent === ${JSON.stringify(title)});
        li.querySelector('.todos-check').click(); return true;
      }`));
      await page.waitFor(`[...document.querySelectorAll('#ui-view .todos-done .todos-title-text')].some((x) => x.textContent === ${JSON.stringify(title)})`);
      const undoToast = `[...document.querySelectorAll('.ui-toast')].find((t) => t.textContent.includes(${JSON.stringify(title)}) && t.querySelector('.ui-toast-action'))`;
      await page.waitFor(`!!${undoToast}`);
      await page.evaluate(`${undoToast}.querySelector('.ui-toast-action').click(), true`);
      await page.waitFor(`${titles()}.includes(${JSON.stringify(title)})`);
      for (const t of [title, other]) {
        await page.evaluate(clickOpen(t));
        await page.waitFor(sheetOpen);
        await page.evaluate("[...document.querySelectorAll('dialog.todos-sheet[open] .ui-sheet-foot button')].find((b) => /löschen|Delete/.test(b.textContent)).click(), true");
        await page.waitFor("!!document.querySelector('dialog[role=alertdialog][open]')");
        await page.evaluate("document.querySelector('dialog[role=alertdialog][open] .ui-btn.is-danger').click(), true");
        await page.waitFor(`!(${sheetOpen}) && !${titles('#ui-view .todos-title-text')}.includes(${JSON.stringify(t)})`);
      }
      await go();
      const left = await page.evaluate(titles('#ui-view .todos-title-text'));
      if (left.includes(title) || left.includes(other)) c.fail('deleted to-do is back after a reload');
      return;
    }

    // 1-tap check-off with undo; focus stays on the item's checkbox
    await go();
    await page.evaluate(js(`() => {
      const li = [...document.querySelectorAll('#ui-view .todos-item')].find((x) => x.querySelector('.todos-title-text').textContent === 'Batterien kaufen');
      li.querySelector('.todos-check').focus(); li.querySelector('.todos-check').click(); return true;
    }`));
    await page.waitFor("[...document.querySelectorAll('.ui-toast')].some((t) => /Batterien kaufen/.test(t.textContent))");
    const afterCheck = await page.evaluate(js(`() => {
      const li = [...document.querySelectorAll('#ui-view .todos-done .todos-item')].find((x) => x.querySelector('.todos-title-text').textContent === 'Batterien kaufen');
      return { inDone: !!li, focus: document.activeElement?.closest('.todos-item') === li && li !== undefined };
    }`));
    if (!afterCheck.inDone) c.fail('checked item not in "Zuletzt erledigt"');
    if (!afterCheck.focus) c.fail('focus lost after check-off');
    await page.evaluate("[...document.querySelectorAll('.ui-toast')].find((t) => /Batterien kaufen/.test(t.textContent)).querySelector('.ui-toast-action').click(), true");
    await page.waitFor(`${titles()}.includes('Batterien kaufen')`);

    // quick add for a person
    await page.evaluate(clickChip('p2'));
    await page.evaluate(js(`() => {
      const i = document.querySelector('#todos-quick-input'); i.focus(); i.value = 'Schlitten aus dem Keller holen';
      i.dispatchEvent(new Event('input', { bubbles: true })); i.form.requestSubmit(); return true;
    }`));
    await page.waitFor(`${titles()}.includes('Schlitten aus dem Keller holen')`);
    const added = await page.evaluate("window.__inkboardUi?.app?.mock?.state?.todos?.items?.find((i) => i.title === 'Schlitten aus dem Keller holen')?.personId ?? null");
    if (added !== null && added !== 'p2') c.fail(`quick add went to ${added}`);
    if ((await page.evaluate("document.querySelector('#todos-quick-input').value")) !== '') c.fail('quick input not cleared');

    // the sheet: "Nach oben" saves at once and keeps the sheet; edit + save; Cancel next to Save
    await page.evaluate(clickOpen('Schlitten aus dem Keller holen'));
    await page.waitFor(sheetOpen);
    await page.evaluate("document.querySelector('dialog.todos-sheet[open] [data-move=up]').click(), true");
    await page.waitFor(`${titles()}.indexOf('Schlitten aus dem Keller holen') === 1`);
    if (!(await page.evaluate(sheetOpen))) c.fail('sheet closed after "Nach oben"');
    await page.evaluate(js(`() => {
      const d = document.querySelector('dialog.todos-sheet[open]');
      const set = (n, v) => { const el = d.querySelector('[name="' + n + '"]'); el.value = v; el.dispatchEvent(new Event('input', { bubbles: true })); };
      set('due.date', '2026-12-18'); set('due.time', '1730');
      d.querySelector('[name="due.time"]').dispatchEvent(new Event('blur'));
      d.querySelector('input[name=priority][value=high]').click();
      d.querySelector('form').requestSubmit(); return true;
    }`));
    await page.waitFor(`!(${sheetOpen})`);
    const row = await page.evaluate(js(`() => {
      const li = [...document.querySelectorAll('#ui-view .todos-item')].find((x) => x.querySelector('.todos-title-text').textContent === 'Schlitten aus dem Keller holen');
      return li && { overdue: li.classList.contains('is-overdue'), prio: !!li.querySelector('.todos-prio'), due: li.querySelector('.todos-due')?.textContent };
    }`));
    if (!row || !row.overdue || !row.prio || !/17:30/.test(row.due ?? '')) c.fail(`edited row ${JSON.stringify(row)}`);

    // Enter in the time field before it was blurred: "730" goes out as 07:30, not as typed (server: 400)
    await page.evaluate("document.querySelector('#todos-new').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      const d = document.querySelector('dialog.todos-sheet[open]');
      const set = (n, v) => { const el = d.querySelector('[name="' + n + '"]'); el.value = v; el.dispatchEvent(new Event('input', { bubbles: true })); };
      set('title', 'Zahnarzt anrufen'); set('due.date', '2026-12-22'); set('due.time', '730');
      d.querySelector('[name="due.time"]').focus(); return true;
    }`));
    await page.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, text: '\r' });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
    await page.waitFor(`!(${sheetOpen}) && ${titles()}.includes('Zahnarzt anrufen')`);
    const enterTime = await page.evaluate("window.__inkboardUi?.app?.mock?.state?.todos?.items?.find((i) => i.title === 'Zahnarzt anrufen')?.due?.time ?? null");
    if (enterTime !== null && enterTime !== '07:30') c.fail(`time sent as ${enterTime}`);

    // a time without a date is refused inline
    await page.evaluate("document.querySelector('#todos-new').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      const d = document.querySelector('dialog.todos-sheet[open]');
      const set = (n, v) => { const el = d.querySelector('[name="' + n + '"]'); el.value = v; el.dispatchEvent(new Event('input', { bubbles: true })); };
      set('title', 'Nur Uhrzeit'); set('due.time', '08:00'); d.querySelector('form').requestSubmit(); return true;
    }`));
    await page.waitFor("document.querySelector('dialog.todos-sheet[open] [name=\"due.date\"]')?.getAttribute('aria-invalid') === 'true'");

    // typed input in the sheet is a leave guard: leaving asks first ("Weiter bearbeiten" keeps everything)
    await page.evaluate("location.hash = '#/start', true");
    await page.waitFor("[...document.querySelectorAll('dialog[open]')].length === 2");
    await page.evaluate("[...document.querySelectorAll('dialog[open] button')].find((b) => /Weiter bearbeiten/.test(b.textContent)).click(), true");
    await page.waitFor("[...document.querySelectorAll('dialog[open]')].length === 1");
    if ((await page.evaluate("document.querySelector('dialog.todos-sheet[open] [name=title]').value")) !== 'Nur Uhrzeit') c.fail('typed title lost');
    await page.evaluate("document.querySelector('dialog.todos-sheet[open] [data-cancel]').click(), true");
    await page.waitFor(`!(${sheetOpen})`);

    // another phone changed the item meanwhile (stale version): the sheet asks, "Aktuellen Stand übernehmen" keeps theirs
    await page.evaluate(clickChip('all'));
    await page.evaluate(clickOpen('Flöte üben'));
    await page.waitFor(sheetOpen);
    await page.evaluate("(() => { const i = window.__inkboardUi.app.mock.state.todos.items.find((x) => x.title === 'Flöte üben'); i.title = 'Flöte üben (20 Min.)'; i.version += 1; return true; })()");
    await page.evaluate(js(`() => {
      const el = document.querySelector('dialog.todos-sheet[open] [name=title]'); el.value = 'Flöte üben, Stück 3'; el.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('dialog.todos-sheet[open] form').requestSubmit(); return true;
    }`));
    await page.waitFor("[...document.querySelectorAll('dialog[open]')].some((d) => /Inzwischen geändert/.test(d.textContent))");
    // Escape (and the focused default button "Weiter bearbeiten") go back to the sheet with the edits intact
    if ((await page.evaluate("document.activeElement?.dataset.choice ?? null")) !== 'back') c.fail('conflict dialog: focus not on "Weiter bearbeiten"');
    await page.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    // the open attribute goes at once, the close event (and the end of the save) a task later: wait for the sheet
    await page.waitFor(`${sheetOpen} && !document.querySelector('dialog[role=alertdialog]') && !document.querySelector('dialog.todos-sheet [aria-busy]')`);
    if ((await page.evaluate("document.querySelector('dialog.todos-sheet[open] [name=title]').value")) !== 'Flöte üben, Stück 3') c.fail('Escape in the conflict dialog dropped the edits');
    await page.evaluate("document.querySelector('dialog.todos-sheet[open] form').requestSubmit(), true");
    await page.waitFor("[...document.querySelectorAll('dialog[open]')].some((d) => /Inzwischen geändert/.test(d.textContent))");
    await page.evaluate("[...document.querySelectorAll('dialog[open] button')].find((b) => /Aktuellen Stand/.test(b.textContent)).click(), true");
    await page.waitFor(`!(${sheetOpen}) && ${titles('#ui-view .todos-title-text')}.includes('Flöte üben (20 Min.)')`);

    // delete with a confirmation that names the item
    await page.evaluate(clickOpen('Flöte üben (20 Min.)'));
    await page.waitFor(sheetOpen);
    await page.evaluate("[...document.querySelectorAll('dialog.todos-sheet[open] .ui-sheet-foot button')].find((b) => /löschen/.test(b.textContent)).click(), true");
    await page.waitFor("[...document.querySelectorAll('dialog[open]')].some((d) => d.getAttribute('role') === 'alertdialog' && /Flöte üben/.test(d.textContent))");
    await page.evaluate("[...document.querySelectorAll('dialog[role=alertdialog][open] button')].find((b) => b.textContent === 'Löschen').click(), true");
    await page.waitFor(`!(${sheetOpen}) && !${titles('#ui-view .todos-title-text')}.includes('Flöte üben (20 Min.)')`);

    // a typed quick-add title is a leave guard
    await page.evaluate(js(`() => { const i = document.querySelector('#todos-quick-input'); i.value = 'Halb getippt'; i.dispatchEvent(new Event('input', { bubbles: true })); return true; }`));
    await page.evaluate("location.hash = '#/start', true");
    await page.waitFor("[...document.querySelectorAll('dialog[open]')].some((d) => /verwerfen/i.test(d.textContent))");
    await page.evaluate("[...document.querySelectorAll('dialog[open] button')].find((b) => /Weiter bearbeiten/.test(b.textContent)).click(), true");
    await page.waitFor("location.hash === '#/todos?person=all' && document.querySelector('#todos-quick-input').value === 'Halb getippt'");
  },
};
