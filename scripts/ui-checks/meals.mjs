// Browser check of the section "Essensplan" (meals), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop, light and dark, German and English. Mock mode (synthetic data, Sat 19.12.2026 07:42) or a server
// (--base; pages that expect the mock's data are mockOnly, the flows too). Screenshots: target/ui-shots/meals/. API: scripts/ui-checks/README.md.

const js = (fn) => `(${fn})()`;
const ready = 'document.body.dataset.ready === "1"';
const sheetOpen = "!!document.querySelector('dialog.ui-sheet[open]')";

/** Clicks the slot row of a day (mock data: today is 2026-12-19). */
const openRow = (date, slot) => `document.querySelector('.meals-slot[data-date="${date}"][data-slot="${slot}"]').click(), true`;
/** Opens the ⋯ menu and picks its n-th action after the action sheet is open. */
const menuAction = (n) => js(`() => {
  document.querySelector('#meals-more').click();
  setTimeout(() => document.querySelectorAll('dialog.ui-sheet[open] .ui-actions .ui-row')[${n}].click(), 350);
  return true;
}`);

async function expectWeek(page, c, { today = true } = {}) {
  const s = await page.evaluate(js(`() => {
    const days = [...document.querySelectorAll('#ui-view .meals-day')];
    const rows = [...document.querySelectorAll('#ui-view .meals-slot')];
    const bar = document.querySelector('#ui-view .meals-weekbar');
    const today = document.querySelector('#ui-view .meals-day.is-today');
    const appbar = document.querySelector('#ui-appbar').getBoundingClientRect();
    return {
      days: days.length,
      minRow: Math.min(...rows.map((r) => r.getBoundingClientRect().height)),
      barSticky: bar && getComputedStyle(bar).position === 'sticky',
      todayTop: today ? today.getBoundingClientRect().top : null,
      todayCurrent: today ? today.getAttribute('aria-current') : null,
      appbarBottom: appbar.bottom,
      scrollY: window.scrollY,
      innerHeight: window.innerHeight,
      more: !!document.querySelector('#ui-appbar #meals-more'),
    };
  }`));
  if (s.days !== 7) c.fail(`${s.days} days, expected 7`);
  if (!(s.minRow >= 48)) c.fail(`a slot row is ${s.minRow}px high (>= 48 expected)`);
  if (!s.barSticky) c.fail('the week bar is not sticky');
  if (!s.more) c.fail('no ⋯ action in the app bar');
  if (today) {
    if (s.todayCurrent !== 'date') c.fail('today is not marked with aria-current=date');
    // opened scrolled to today: on phones the Saturday card is on screen below the bars, not three screens down
    // (Saturday is near the end of the page, so it cannot always reach the top)
    if (c.vp.mobile && (s.todayTop === null || s.todayTop > s.innerHeight - 220 || s.todayTop < s.appbarBottom)) c.fail(`today is not scrolled into view (top ${s.todayTop}, scrollY ${s.scrollY})`);
  }
}

async function expectSheet(page, c, { focusName = 'text', cancel = true } = {}) {
  await page.waitFor(sheetOpen);
  const s = await page.evaluate(js(`() => {
    const d = document.querySelector('dialog.ui-sheet[open]');
    return { focus: document.activeElement && document.activeElement.name, inside: d.contains(document.activeElement),
      buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent.trim()) };
  }`));
  if (!s.inside) c.fail('focus is not in the sheet');
  if (focusName && s.focus !== focusName) c.fail(`focus on ${s.focus}, expected the field ${focusName}`);
  const en = /lang=en/.test(await page.evaluate('location.search'));
  // "Abbrechen" next to "Speichern"; a sheet without a form to save (an inactive slot's entry) has "Schließen"
  const want = cancel ? (en ? 'Cancel' : 'Abbrechen') : (en ? 'Close' : 'Schließen');
  if (!s.buttons.includes(want)) c.fail(`sheet buttons: ${s.buttons.join(' | ')}`);
}

export default {
  id: 'meals',
  pages: [
    { label: 'week', hash: '#/meals', expect: (page, c) => expectWeek(page, c) },
    { label: 'week-en', hash: '#/meals', query: 'lang=en', expect: async (page, c) => {
      await expectWeek(page, c);
      const label = await page.evaluate("document.querySelector('.meals-weeklabel strong').textContent");
      if (label !== 'Week 51') c.fail(`week label ${label}`);
    } },
    { label: 'week-full', hash: '#/meals', full: true, schemes: ['light'], act: 'window.scrollTo(0, 0), true', expect: async () => {} },
    { label: 'week-other', mockOnly: true, hash: '#/meals?week=2026-W50', expect: async (page, c) => {
      await expectWeek(page, c, { today: false });
      const s = await page.evaluate(js(`() => ({
        today: !!document.querySelector('[data-week-nav=today]'),
        inactive: !!document.querySelector('.meals-slot[data-slot=snack] .meals-inactive'),
      })`));
      if (!s.today) c.fail('no "Heute" button in another week');
      if (!s.inactive) c.fail('the inactive slot with an entry is not shown as inactive');
    } },
    { label: 'empty', mockOnly: true, hash: '#/meals', query: 'fresh=1', expect: async (page, c) => {
      const n = await page.evaluate("document.querySelectorAll('.meals-slot.is-empty').length");
      if (n !== 21) c.fail(`fresh week: ${n} empty rows, expected 21`);
    } },
    { label: 'sheet', mockData: true, hash: '#/meals', act: openRow('2026-12-19', 'lunch'), wait: 700, expect: async (page, c) => {
      await expectSheet(page, c);
      const chips = await page.evaluate("document.querySelectorAll('dialog[open] .meals-chip').length");
      if (chips < 3) c.fail(`only ${chips} suggestion chips`);
    } },
    { label: 'sheet-en', hash: '#/meals', query: 'lang=en', act: openRow('2026-12-19', 'lunch'), wait: 700, expect: (page, c) => expectSheet(page, c) },
    { label: 'sheet-filled', mockOnly: true, hash: '#/meals', act: openRow('2026-12-17', 'dinner'), wait: 700, expect: async (page, c) => {
      await expectSheet(page, c);
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet[open]');
        return { value: d.querySelector('input[name=text]').value, buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent.trim()) };
      }`));
      if (s.value !== 'Gemüsepfanne') c.fail(`text ${s.value}`);
      if (!s.buttons.includes('Eintrag löschen')) c.fail('no delete action');
      if (!s.buttons.some((b) => b.startsWith('Nächster freier Platz'))) c.fail('no "Nächster freier Platz"');
    } },
    { label: 'sheet-note', mockOnly: true, hash: '#/meals', schemes: ['light'], act: openRow('2026-12-18', 'dinner'), wait: 700, expect: async (page, c) => {
      const open = await page.evaluate("document.querySelector('dialog[open] details.meals-note').open");
      if (!open) c.fail('the note of an entry with a note is not expanded');
    } },
    { label: 'sheet-inactive', mockOnly: true, hash: '#/meals?week=2026-W50', schemes: ['light'], act: openRow('2026-12-13', 'snack'), wait: 700,
      expect: (page, c) => expectSheet(page, c, { focusName: null, cancel: false }) },
    { label: 'menu', hash: '#/meals', act: "document.querySelector('#meals-more').click(), true", wait: 600, expect: async (page, c) => {
      const n = await page.evaluate("document.querySelectorAll('dialog[open] .ui-actions .ui-row').length");
      if (n !== 2) c.fail(`menu has ${n} actions, expected 2`);
    } },
    { label: 'copy', hash: '#/meals', act: menuAction(0), wait: 900, expect: (page, c) => expectSheet(page, c, { focusName: 'mode' }) },
    { label: 'copy-conflicts', hash: '#/meals', act: menuAction(0), wait: 900, mockOnly: true, expect: async (page, c) => {
      await page.waitFor("!!document.querySelector('dialog.meals-copy-sheet[open]')");
      await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.meals-copy-sheet[open]');
        d.querySelector('input[value=overwrite]').click();
        d.querySelector('form').requestSubmit();
        return true;
      }`));
      await page.waitFor("!!document.querySelector('dialog.meals-copy-sheet[open] .meals-copyconflicts:not([hidden]) li')");
      const s = await page.evaluate("document.querySelector('dialog.meals-copy-sheet[open] button[type=submit]').textContent");
      if (s !== 'Überschreiben') c.fail(`submit label after the conflicts: ${s}`);
    } },
    { label: 'slots', hash: '#/meals/slots', expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({
        rows: document.querySelectorAll('.meals-slotrow').length,
        back: document.querySelector('#ui-appbar .ui-back')?.getAttribute('href'),
      })`));
      if (c.mock ? s.rows !== 4 : s.rows < 3) c.fail(`${s.rows} slots, expected ${c.mock ? 4 : 'the 3 default ones or more'}`);
      if (s.back !== '#/meals') c.fail(`back link ${s.back}`);
    } },
    { label: 'slots-en', hash: '#/meals/slots', query: 'lang=en', schemes: ['light'], expect: async () => {} },
    { label: 'slot-sheet', hash: '#/meals/slots', act: "document.querySelector('.meals-slotedit').click(), true", wait: 600,
      expect: (page, c) => expectSheet(page, c, { focusName: 'nameDe' }) },
    { label: 'slot-add', hash: '#/meals/slots', act: "document.querySelector('#meals-slot-add').click(), true", wait: 600,
      expect: (page, c) => expectSheet(page, c, { focusName: 'nameDe' }) },
    { label: 'error', hash: '#/meals', query: 'fail=503', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state')"))) c.fail('no error state');
    } },
  ],

  /** Flows: Enter saves, next free slot, delete + undo, week switch keeps the focus, copy, slots admin. Mock only. */
  async check(page, c) {
    const load = async (hash, query = '') => {
      await page.send('Page.navigate', { url: c.url(hash, query) });
      await page.waitFor(ready);
      await page.waitFor("!!document.querySelector('.meals-day, .meals-slotrow, .ui-error-state, .ui-empty')");
    };
    // a real key press: keyDown with text (Enter activates buttons and submits forms only with it), then keyUp
    const key = async (k, code, vk) => {
      const text = k === 'Enter' ? '\r' : undefined;
      await page.send('Input.dispatchKeyEvent', { type: text ? 'keyDown' : 'rawKeyDown', key: k, code, windowsVirtualKeyCode: vk, text, unmodifiedText: text });
      await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code, windowsVirtualKeyCode: vk });
    };
    // both modes (also against a real server): save a meal in an empty future week through the sheet, see it after
    // a reload, delete it again (leaves no data behind)
    await load('#/meals?week=2031-W10');
    const cell = '.meals-slot[data-date="2031-03-03"][data-slot=breakfast]';
    await page.evaluate(`document.querySelector('${cell}').click(), true`);
    await page.waitFor(sheetOpen);
    await page.send('Input.insertText', { text: 'Probe-Frühstück' });
    await key('Enter', 'Enter', 13);
    await page.waitFor(`document.querySelector('${cell}').textContent.includes('Probe-Frühstück')`);
    // a reload keeps it on the server (the mock starts fresh with every document)
    if (!c.mock) await load('#/meals?week=2031-W10');
    if (!(await page.evaluate(`document.querySelector('${cell}').textContent.includes('Probe-Frühstück')`))) c.fail('the saved meal is gone after a reload');
    await page.evaluate(`document.querySelector('${cell}').click(), true`);
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      [...document.querySelectorAll('dialog.ui-sheet[open] .ui-sheet-foot .ui-btn')].find((b) => b.textContent === 'Eintrag löschen').click();
      return true;
    }`));
    await page.waitFor(`document.querySelector('${cell}').classList.contains('is-empty')`);

    if (!c.mock) return; // the other flows change the demo data: only on the in-memory mock
    await load('#/meals');

    // keyboard: Enter on a row opens the sheet with the field focused; typing + Enter saves; focus back on the row
    await page.evaluate("document.querySelector('.meals-slot[data-date=\"2026-12-19\"][data-slot=lunch]').focus(), true");
    await key('Enter', 'Enter', 13);
    await page.waitFor(sheetOpen);
    if ((await page.evaluate('document.activeElement && document.activeElement.name')) !== 'text') c.fail('Enter on a row: the text field has no focus');
    await page.send('Input.insertText', { text: 'Gemüselasagne' });
    await key('Enter', 'Enter', 13);
    await page.waitFor(`!(${sheetOpen})`);
    await page.waitFor("document.querySelector('.meals-slot[data-date=\"2026-12-19\"][data-slot=lunch]').textContent.includes('Gemüselasagne')");
    // the row is redrawn when the save answers; the focus moves to it once the sheet has closed
    await page.waitFor("document.activeElement && document.activeElement.matches('.meals-slot[data-date=\"2026-12-19\"][data-slot=lunch]')", 3000)
      .catch(() => c.fail('focus did not return to the row'));

    // Escape closes without saving
    await page.evaluate("document.querySelector('.meals-slot[data-date=\"2026-12-20\"][data-slot=dinner]').click(), true");
    await page.waitFor(sheetOpen);
    await page.send('Input.insertText', { text: 'Nicht speichern' });
    await key('Escape', 'Escape', 27);
    await page.waitFor(`!(${sheetOpen})`);
    if (await page.evaluate("document.querySelector('.meals-slot[data-date=\"2026-12-20\"][data-slot=dinner]').textContent.includes('Nicht speichern')")) c.fail('Escape saved the meal');

    // "Nächster freier Platz →" saves and opens the next empty slot (Sunday breakfast)
    await page.evaluate("document.querySelector('.meals-slot[data-date=\"2026-12-19\"][data-slot=lunch]').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      const d = document.querySelector('dialog.ui-sheet[open]');
      [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].find((b) => b.textContent.startsWith('Nächster freier Platz')).click();
      return true;
    }`));
    await page.waitFor("!!document.querySelector('dialog.ui-sheet[open]') && /So\\.?, 20\\.12\\..*Frühstück/.test(document.querySelector('dialog.ui-sheet[open] h2').textContent)");
    await key('Escape', 'Escape', 27);
    await page.waitFor(`!(${sheetOpen})`);

    // delete with undo
    await page.evaluate("document.querySelector('.meals-slot[data-date=\"2026-12-19\"][data-slot=dinner]').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      [...document.querySelectorAll('dialog.ui-sheet[open] .ui-sheet-foot .ui-btn')].find((b) => b.textContent === 'Eintrag löschen').click();
      return true;
    }`));
    await page.waitFor("document.querySelector('.meals-slot[data-date=\"2026-12-19\"][data-slot=dinner]').classList.contains('is-empty')");
    await page.waitFor("!!document.querySelector('.ui-toast-action')");
    await page.evaluate("document.querySelector('.ui-toast-action').click(), true");
    await page.waitFor("document.querySelector('.meals-slot[data-date=\"2026-12-19\"][data-slot=dinner]').textContent.includes('Käsespätzle')");

    // week switch: next week, the focus stays on "next"; "Heute" goes back
    await page.evaluate("document.querySelector('[data-week-nav=next]').click(), true");
    await page.waitFor("location.hash === '#/meals?week=2026-W52' && document.body.dataset.ready === '1'");
    await page.waitFor("document.activeElement && document.activeElement.dataset.weekNav === 'next'");
    await page.evaluate("document.querySelector('[data-week-nav=today]').click(), true");
    await page.waitFor("location.hash === '#/meals' && document.body.dataset.ready === '1' && !!document.querySelector('.meals-day.is-today')");

    // copy last week: fill only empty slots
    await page.evaluate(menuAction(0));
    await page.waitFor("!!document.querySelector('dialog.meals-copy-sheet[open]')");
    await page.evaluate("document.querySelector('dialog.meals-copy-sheet[open] form').requestSubmit(), true");
    await page.waitFor("!document.querySelector('dialog.meals-copy-sheet[open]')");
    await page.waitFor("[...document.querySelectorAll('.ui-toast')].some((t) => /übernommen/.test(t.textContent))");
    if (!(await page.evaluate("document.querySelector('.meals-slot[data-date=\"2026-12-14\"][data-slot=breakfast]').textContent.includes('Müsli')"))) c.fail('copy (fill empty) changed an existing meal');

    // slots admin: add a slot, it appears in the week; reorder
    await page.evaluate(menuAction(1));
    await page.waitFor("location.hash === '#/meals/slots' && document.body.dataset.ready === '1'");
    await page.waitFor("!!document.querySelector('.meals-slotrow')");
    await page.evaluate("document.querySelector('#meals-slot-add').click(), true");
    await page.waitFor(sheetOpen);
    await page.send('Input.insertText', { text: 'Vesper' });
    await key('Enter', 'Enter', 13);
    await page.waitFor("[...document.querySelectorAll('.meals-slotrow')].some((r) => r.textContent.includes('Vesper'))");
    await page.evaluate("document.querySelector('.meals-slotrow [data-move=up]:not([disabled])').click(), true");
    await page.waitFor("[...document.querySelectorAll('.ui-toast')].some((t) => /Position/.test(t.textContent))");
    // a used slot cannot be deleted: the sheet says why
    await page.evaluate("[...document.querySelectorAll('.meals-slotrow')].find((r) => r.dataset.slotId === 'dinner').querySelector('.meals-slotedit').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate("[...document.querySelectorAll('dialog.ui-sheet[open] .ui-sheet-foot .ui-btn')].find((b) => b.textContent === 'Mahlzeit löschen').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert[open] .ui-btn.is-danger').click(), true");
    await page.waitFor("!!document.querySelector('dialog.meals-slot-sheet[open] .ui-form-alert')");
    await key('Escape', 'Escape', 27);
    await page.waitFor(`!(${sheetOpen})`);
    await page.evaluate("document.querySelector('#ui-appbar .ui-back').click(), true");
    await page.waitFor("location.hash.startsWith('#/meals') && !location.hash.includes('slots') && document.body.dataset.ready === '1'");
    await page.waitFor("!!document.querySelector('.meals-slot[data-slot^=vesper]')");
  },
};
