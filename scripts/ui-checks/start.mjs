// Browser check of the section "Start" (start), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop, light and dark. In mock mode the start page reads the meal plan, to-dos, waste and device endpoints
// from their sections' mocks (ui/mock/meals.js, todos.js, waste.js, devices.js: Küche online, Flur late with a low
// battery, Kinderzimmer never seen; four open to-dos due today or earlier). Screenshots: target/ui-shots/start/.

const js = (fn) => `(${fn})()`;
const q = (s) => JSON.stringify(s);
const clickSel = (sel) => `document.querySelector(${q(sel)}).click(), true`;
const sheetOpen = "!!document.querySelector('dialog.ui-sheet[open]')";

/** Checks shared by the start page variants. */
async function checkStart(page, c, { fresh = false } = {}) {
  const s = await page.evaluate(js(`() => {
    const v = document.querySelector('#ui-view');
    const area = (id) => v.querySelector('[data-area=' + id + ']');
    const shown = (id) => !!area(id) && !area(id).hidden;
    return {
      h1: v.querySelector('h1')?.textContent ?? '',
      eyebrow: v.querySelector('.ui-eyebrow')?.textContent ?? '',
      steps: shown('steps'), devices: shown('devices'),
      deviceLinks: [...v.querySelectorAll('.start-device')].map((a) => a.getAttribute('href')),
      warnCards: v.querySelectorAll('.start-device.is-warn').length,
      meals: v.querySelectorAll('.start-meal').length,
      emptyMeals: v.querySelectorAll('.start-meal.is-empty').length,
      todos: v.querySelectorAll('.start-todo').length,
      more: v.querySelector('.start-todo-more')?.textContent ?? '',
      quick: !!v.querySelector('#start-todo-quick'),
      waste: v.querySelector('.start-waste-when')?.textContent ?? v.querySelector('.start-waste .start-muted')?.textContent ?? '',
      tiles: v.querySelectorAll('.start-tile').length,
      errors: v.querySelectorAll('.ui-error-state').length,
      busy: v.querySelectorAll('[aria-busy=true]').length,
      stray: /\\b(null|undefined|NaN)\\b/.test(v.innerText),
      cols: getComputedStyle(v.querySelector('.start-grid')).gridTemplateColumns.split(' ').length,
    };
  }`));
  if (!/19/.test(s.h1)) c.fail(`title is not today's date: ${s.h1}`);
  if (!s.eyebrow.trim()) c.fail('no greeting');
  if (s.stray) c.fail('the page shows "null", "undefined" or "NaN"');
  if (s.errors) c.fail(`${s.errors} card(s) show an error`);
  if (s.busy) c.fail('a card is still loading');
  if (s.tiles !== 4) c.fail(`quick tiles: ${s.tiles}`);
  if (s.meals !== 3) c.fail(`meal rows: ${s.meals}`);
  if (!s.quick) c.fail('no quick add for to-dos');
  if (!s.waste) c.fail('no waste line');
  const wide = c.vp.name === 'desktop';
  if (wide && s.cols !== 2) c.fail(`desktop: ${s.cols} columns, expected 2`);
  if (!wide && s.cols !== 1) c.fail(`phone: ${s.cols} columns, expected 1`);
  if (fresh) {
    if (!s.steps) c.fail('fresh install without "Erste Schritte"');
    if (s.devices) c.fail('fresh install shows a device strip');
    if (s.todos) c.fail(`fresh install shows ${s.todos} to-dos`);
    if (s.emptyMeals !== 3) c.fail('fresh install: meal slots should be empty');
  } else {
    if (s.steps) c.fail('"Erste Schritte" on a set-up installation');
    // the late Flur first (amber), then Kinderzimmer (never seen: needs its setup), then the online Küche
    if (s.deviceLinks.join('|') !== '#/devices/t2|#/devices/t3|#/devices/t1') c.fail(`device links (problems first): ${s.deviceLinks.join('|')}`);
    if (s.warnCards !== 1) c.fail(`amber device cards: ${s.warnCards}, expected 1`);
    if (s.todos !== 4) c.fail(`to-dos shown: ${s.todos}, expected 4 (all due)`);
    if (s.more) c.fail(`"more" link with only 4 due to-dos: ${s.more}`);
    if (s.emptyMeals !== 1) c.fail(`empty meal slots: ${s.emptyMeals}, expected 1`);
  }
}

export default {
  id: 'start',
  pages: [
    // any data (mock or a real server): every card loaded without errors, the structure is complete
    { label: 'live', hash: '#/start', full: true, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const v = document.querySelector('#ui-view');
        return { h1: v.querySelector('h1')?.textContent ?? '', errors: v.querySelectorAll('.ui-error-state').length,
          busy: v.querySelectorAll('[aria-busy=true]').length, tiles: v.querySelectorAll('.start-tile').length,
          meals: !!v.querySelector('#start-meals'), todos: !!v.querySelector('#start-todo-quick'), waste: !!v.querySelector('#start-waste'),
          devices: !v.querySelector('[data-area=devices]').hidden || !v.querySelector('[data-area=steps]').hidden,
          stray: /\\b(null|undefined|NaN)\\b/.test(v.innerText) };
      }`));
      if (!s.h1.trim()) c.fail('no title');
      if (s.errors) c.fail(`${s.errors} card(s) show an error`);
      if (s.busy) c.fail('a card is still loading');
      if (s.tiles !== 4) c.fail(`quick tiles: ${s.tiles}`);
      if (!s.meals || !s.todos || !s.waste) c.fail(`cards missing: ${JSON.stringify(s)}`);
      if (!s.devices) c.fail('neither devices nor "Erste Schritte"');
      if (s.stray) c.fail('the page shows "null", "undefined" or "NaN"');
    } },
    { label: 'index', mockOnly: true, hash: '#/start', full: true, expect: (page, c) => checkStart(page, c) },
    { label: 'en', mockOnly: true, hash: '#/start', query: 'lang=en', full: true, expect: async (page, c) => {
      await checkStart(page, c);
      const t = await page.evaluate("document.querySelector('#start-todos-title').textContent");
      if (t !== 'To-dos today') c.fail(`English card title: ${t}`);
      const h1 = await page.evaluate("document.querySelector('#ui-view h1').textContent");
      if (!/Saturday/.test(h1)) c.fail(`English date: ${h1}`);
    } },
    { label: 'fresh', mockOnly: true, hash: '#/start', query: 'fresh=1', full: true, expect: async (page, c) => {
      await checkStart(page, c, { fresh: true });
      const steps = await page.evaluate("[...document.querySelectorAll('.start-step')].map((a) => a.getAttribute('href') + (a.classList.contains('is-done') ? '+' : '')).join('|')");
      // a fresh installation has nobody in the household yet (persons mock with ?fresh=1): nothing is done
      if (steps !== '#/persons|#/devices|#/editor|#/devices') c.fail(`steps: ${steps}`);
    } },
    { label: 'evening-putout', mockOnly: true, hash: '#/start', query: 'now=2026-12-21T18:30:00%2B01:00', schemes: ['light'], expect: async (page, c) => {
      const s = await page.evaluate("({ eyebrow: document.querySelector('.ui-eyebrow').textContent, putOut: !!document.querySelector('.start-waste-putout') })");
      if (s.eyebrow !== 'Guten Abend') c.fail(`evening greeting: ${s.eyebrow}`);
      if (!s.putOut) c.fail('no "Heute Abend rausstellen" the evening before the pickup');
    } },
    { label: 'meal-sheet', mockOnly: true, hash: '#/start', act: clickSel('.start-meal.is-empty'), wait: 800, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet[open]');
        return d && { title: d.querySelector('h2').textContent, focus: document.activeElement?.name,
          buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent),
          chips: d.querySelectorAll('.start-meal-suggest .ui-chip').length };
      }`));
      if (!s) return c.fail('no meal sheet');
      // today's empty slot in the meals mock is lunch
      if (!/Mittagessen/.test(s.title)) c.fail(`sheet title: ${s.title}`);
      if (s.focus !== 'text') c.fail(`focus in the sheet: ${s.focus}`);
      if (!s.buttons.includes('Abbrechen') || !s.buttons.includes('Speichern')) c.fail(`sheet buttons: ${s.buttons}`);
      if (s.buttons.includes('Eintrag löschen')) c.fail('delete offered for an empty slot');
      if (!s.chips) c.fail('no suggestions');
    } },
    { label: 'copy-week-conflict', mockOnly: true, hash: '#/start', act: clickSel('[data-tile=copy-week]'), wait: 900, expect: async (page, c) => {
      const t = await page.evaluate("document.querySelector('dialog.ui-sheet[open] h2')?.textContent ?? ''");
      if (!/schon belegt/.test(t)) c.fail(`no conflict choice after "Vorwoche übernehmen": ${t}`);
    } },
    { label: 'error', mockOnly: true, hash: '#/start', query: 'fail=503', schemes: ['light'], viewports: ['pixel-6a'], expect: async (page, c) => {
      const n = await page.evaluate("document.querySelectorAll('#ui-view .start-card .ui-error-state').length");
      if (n < 3) c.fail(`a failing backend shows ${n} card errors, expected one per card`);
      const tiles = await page.evaluate("document.querySelectorAll('.start-tile').length");
      if (tiles !== 4) c.fail('quick actions must stay usable when the data fails');
    } },
  ],

  /** Flows: meal saved from the sheet, to-do checked off with undo, quick add, copy last week (fill empty). */
  async check(page, c) {
    if (c.vp.name !== 'pixel-6a' || !c.mock) return; // the flows change data: mock only, once
    const ready = 'document.body.dataset.ready === "1"';
    await page.send('Page.navigate', { url: c.url('#/start') });
    await page.waitFor(ready);

    // meal: fill the empty dinner slot through the sheet. Meanwhile "another phone" saves the same slot: the
    // create-only save (If-None-Match: *) is refused, the sheet names that meal, "Überschreiben" replaces it
    await page.evaluate(clickSel('.start-meal.is-empty'));
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`async () => {
      const api = window.__inkboardUi.app.api;
      const slot = document.querySelector('.start-meal.is-empty').dataset.slot;
      const week = await api.request('GET', '/api/admin/mealplan/weeks/current');
      await api.request('PUT', '/api/admin/mealplan/entries/' + week.today + '/' + slot, { body: { text: 'Pfannkuchen', notes: null } });
      const i = document.querySelector('dialog.ui-sheet[open] input[name=text]');
      i.value = 'Gemüselasagne';
      i.dispatchEvent(new Event('input', { bubbles: true }));
      i.form.requestSubmit();
      return true;
    }`));
    await page.waitFor("!!document.querySelector('dialog.ui-sheet[open] .start-meal-conflict:not([hidden])')");
    const conflict = await page.evaluate(js(`() => ({
      text: document.querySelector('.start-meal-conflict').textContent,
      focus: document.activeElement?.className ?? '',
      card: [...document.querySelectorAll('.start-meal .ui-row-title')].map((e) => e.textContent),
    })`));
    if (!/Pfannkuchen/.test(conflict.text)) c.fail(`create-only conflict does not name the meal saved meanwhile: ${conflict.text}`);
    if (!/start-meal-overwrite/.test(conflict.focus)) c.fail(`focus after the conflict: ${conflict.focus}`);
    await page.waitFor("[...document.querySelectorAll('.start-meal .ui-row-title')].some((e) => e.textContent === 'Pfannkuchen')");
    await page.evaluate(clickSel('dialog.ui-sheet[open] .start-meal-overwrite'));
    await page.waitFor("!document.querySelector('dialog.ui-sheet[open]') && [...document.querySelectorAll('.start-meal .ui-row-title')].some((e) => e.textContent === 'Gemüselasagne')");

    // to-do: check off the first one, it leaves the list; undo brings it back
    const first = await page.evaluate("document.querySelector('.start-todo .ui-row-title').textContent");
    await page.evaluate("document.querySelector('.start-todo input[type=checkbox]').click(), true");
    await page.waitFor(`![...document.querySelectorAll('.start-todo .ui-row-title')].some((e) => e.textContent === ${q(first)}) && !document.querySelector('.start-todos [aria-busy=true]')`);
    const undo = await page.evaluate("!!document.querySelector('.ui-toast .ui-toast-action')");
    if (!undo) c.fail('no undo after checking off a to-do');
    await page.evaluate("document.querySelector('.ui-toast .ui-toast-action').click(), true");
    await page.waitFor(`[...document.querySelectorAll('.start-todo .ui-row-title')].some((e) => e.textContent === ${q(first)})`);

    // quick add for Ben: an empty title is refused inline, a real one shows up (due today)
    await page.evaluate("document.querySelector('.start-todo-form').requestSubmit(), true");
    const invalid = await page.evaluate("document.querySelector('#start-todo-quick').getAttribute('aria-invalid')");
    if (invalid !== 'true') c.fail('empty quick add not refused inline');
    await page.evaluate(js(`() => {
      [...document.querySelectorAll('.start-todo-owner .ui-chip')].find((b) => b.textContent.includes('Ben')).click();
      const i = document.querySelector('#start-todo-quick');
      i.value = 'Milch holen';
      i.dispatchEvent(new Event('input', { bubbles: true }));
      i.form.requestSubmit();
    }`));
    await page.waitFor("[...document.querySelectorAll('.ui-toast')].some((t) => t.textContent.includes('Milch holen')) && !document.querySelector('.start-todos [aria-busy=true]')");
    const focus = await page.evaluate('document.activeElement?.id');
    if (focus !== 'start-todo-quick') c.fail(`focus after quick add: ${focus}`);
    // five due now (the card's maximum): all shown; a sixth makes a "1 weitere" link to the due-today view
    const shownAfter = await page.evaluate("document.querySelectorAll('.start-todo').length");
    if (shownAfter !== 5) c.fail(`after a quick add for today the card shows ${shownAfter} to-dos, expected 5`);
    await page.evaluate(js(`() => {
      const i = document.querySelector('#start-todo-quick');
      i.value = 'Brot backen';
      i.dispatchEvent(new Event('input', { bubbles: true }));
      i.form.requestSubmit();
    }`));
    await page.waitFor("[...document.querySelectorAll('.ui-toast')].some((t) => t.textContent.includes('Brot backen')) && !document.querySelector('.start-todos [aria-busy=true]')");
    const more = await page.evaluate("({ text: document.querySelector('.start-todo-more')?.textContent ?? '', href: document.querySelector('.start-todo-more')?.getAttribute('href') ?? '' })");
    if (!/1 weitere/.test(more.text)) c.fail(`after a second quick add the card counts "${more.text || 'no'}" more due to-dos, expected 1`);
    if (more.href !== '#/todos?show=due') c.fail(`"more" link: ${more.href}`);

    // copy last week: conflicts → "Nur leere Plätze füllen" → toast with undo
    await page.evaluate(clickSel('[data-tile=copy-week]'));
    await page.waitFor(sheetOpen);
    await page.evaluate("document.querySelector('dialog.ui-sheet[open] .ui-actions button').click(), true");
    await page.waitFor("[...document.querySelectorAll('.ui-toast')].some((t) => /übernommen/.test(t.textContent))");
  },
};
