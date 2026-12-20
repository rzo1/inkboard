// Browser check of the section "Kalender" (calendar), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop, light and dark. Every page is opened in mock mode (or against a server with --base), audited (console
// errors, CSP, missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted into
// target/ui-shots/calendar/. API: scripts/ui-checks/README.md. Mock data (ui/mock/calendar.js) is synthetic.

const text = (page, sel) => page.evaluate(`document.querySelector(${JSON.stringify(sel)})?.textContent ?? ''`);
const count = (page, sel) => page.evaluate(`document.querySelectorAll(${JSON.stringify(sel)}).length`);

/** Fills the add sheet's address (and kind) and presses "Verbindung testen"; waits for the result. */
function testInSheet(url, kind) {
  return `(async () => {
    document.querySelector('#calendar-add').click();
    for (let i = 0; i < 50 && !document.querySelector('dialog.calendar-sheet[open]'); i++) await new Promise((r) => setTimeout(r, 30));
    const d = document.querySelector('dialog.calendar-sheet[open]');
    const k = d.querySelector('input[name="kind"][value="${kind}"]');
    k.checked = true; k.dispatchEvent(new Event('change', { bubbles: true }));
    const u = d.querySelector('input[name="url"]');
    u.value = ${JSON.stringify(url)}; u.dispatchEvent(new Event('input', { bubbles: true }));
    d.querySelector('input[name="name"]').value = 'Testkalender';
    d.querySelector('[data-test]').click();
    for (let i = 0; i < 50 && !d.querySelector('.calendar-test-ok, .calendar-test-fail'); i++) await new Promise((r) => setTimeout(r, 30));
    return true;
  })()`;
}

/**
 * Against a running server (--base): open the first calendar, test its connection (the result is shown inline,
 * whatever it is), add a calendar through the sheet, fetch it now and delete it again. Touches only its own calendar.
 */
async function realFlow(page, c) {
  await page.send('Page.navigate', { url: c.url('#/calendar') });
  await page.waitFor("document.body.dataset.ready === '1' && document.querySelector('#calendar-add')");
  const first = await page.evaluate("document.querySelector('.calendar-row')?.getAttribute('href') ?? ''");
  if (first) {
    await page.send('Page.navigate', { url: c.url(first) });
    await page.waitFor("document.querySelector('form.calendar-form [data-test]')");
    await page.evaluate("document.querySelector('[data-test]').click(), true");
    await page.waitFor("document.querySelector('.calendar-test-ok, .calendar-test-fail')", 30000);
  }
  await page.send('Page.navigate', { url: c.url('#/calendar') });
  await page.waitFor("document.body.dataset.ready === '1' && document.querySelector('#calendar-add')");
  await page.evaluate(`(async () => {
    document.querySelector('#calendar-add').click();
    for (let i = 0; i < 50 && !document.querySelector('dialog.calendar-sheet[open]'); i++) await new Promise((r) => setTimeout(r, 30));
    const d = document.querySelector('dialog.calendar-sheet[open]');
    const set = (n, v) => { const e = d.querySelector('input[name="' + n + '"]'); e.value = v; e.dispatchEvent(new Event('input', { bubbles: true })); };
    set('url', 'https://cal.example.org/ui-check.ics');
    set('name', 'UI-Check Kalender');
    d.querySelector('button[type=submit]').click();
    return true;
  })()`);
  await page.waitFor("/^#\\/calendar\\/\\d+$/.test(location.hash) && document.querySelector('#ui-view h1')?.textContent === 'UI-Check Kalender' && document.querySelector('#calendar-refresh')", 20000);
  await page.evaluate("document.querySelector('#calendar-refresh').click(), true");
  await page.waitFor("document.querySelector('.ui-toast')", 30000);
  await page.evaluate("document.querySelector('.ui-danger-zone button').click(), true");
  await page.waitFor("document.querySelector('dialog.is-alert[open]')");
  await page.evaluate("document.querySelector('dialog.is-alert[open] .is-danger').click(), true");
  await page.waitFor("location.hash === '#/calendar' && document.querySelector('#calendar-add')");
  const names = await page.evaluate("[...document.querySelectorAll('.calendar-row .ui-row-title')].map((e) => e.textContent).join('|')");
  if (names.includes('UI-Check')) c.fail(`deleted calendar still listed: ${names}`);
}

export default {
  id: 'calendar',
  pages: [
    { label: 'list', mockData: true, hash: '#/calendar', full: true, expect: async (page, c) => {
      const h1 = await text(page, '#ui-view h1');
      if (h1 !== 'Kalender') c.fail(`title ${h1}`);
      const rows = await count(page, '.calendar-row');
      if (c.mock && rows !== 4) c.fail(`expected 4 subscription rows, got ${rows}`);
      if (c.mock && !(await count(page, '.calendar-alert'))) c.fail('no amber card for the failing calendar');
      if (!(await count(page, '.calendar-row .ui-person'))) c.fail('no person markers in the list');
      if (!(await text(page, '#calendar-timezone')).includes('Europe/Berlin')) c.fail('time zone row missing');
    } },
    { label: 'list-en', mockData: true, hash: '#/calendar', query: 'lang=en', expect: async (page, c) => {
      const h1 = await text(page, '#ui-view h1');
      if (h1 !== 'Calendars' && h1 !== 'Calendar') c.fail(`english title ${h1}`);
      if (!(await text(page, '.calendar-subs')).includes('Subscriptions')) c.fail('english group title missing');
    } },
    { label: 'empty', hash: '#/calendar', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      if (!(await count(page, '.ui-empty .ui-btn'))) c.fail('empty state without action');
    } },
    { label: 'detail', hash: '#/calendar/2', full: true, mockOnly: true, expect: async (page, c) => {
      await page.waitFor("document.querySelector('.calendar-events-slot .ui-list, .calendar-events-empty')");
      if ((await text(page, '#ui-view h1')) !== 'Anna Arbeit') c.fail('detail title');
      if (!(await page.evaluate("document.querySelector('details.calendar-auth').open"))) c.fail('sign-in should be open when a user is stored');
      const ph = await page.evaluate("document.querySelector('input[name=password]').placeholder");
      if (ph !== 'gespeichert') c.fail(`password placeholder ${ph}`);
      if (await page.evaluate("document.querySelector('input[name=password]').value !== ''")) c.fail('password field must be empty');
      if (!(await page.evaluate("document.querySelector('input[name=grayTone][value=\"2\"]').checked"))) c.fail('tone 2 not selected');
      if (!(await page.evaluate("document.querySelector('input[name=ownerPersonId][value=\"p1\"]').checked"))) c.fail('owner Anna not selected');
    } },
    { label: 'detail-en', hash: '#/calendar/2', query: 'lang=en', mockOnly: true, schemes: ['light'] },
    { label: 'detail-failing', hash: '#/calendar/3', mockOnly: true, expect: async (page, c) => {
      if (!(await count(page, '.calendar-status.is-warn'))) c.fail('failing status card is not amber');
      if (!(await text(page, '.calendar-failure')).includes('Adresse nicht gefunden')) c.fail('failure text missing');
    } },
    { label: 'detail-disabled', hash: '#/calendar/4', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      if (await count(page, '#calendar-refresh')) c.fail('a disabled calendar offers "Jetzt abrufen"');
    } },
    { label: 'detail-test-ok', hash: '#/calendar/1', mockOnly: true, act: "document.querySelector('[data-test]').click(), true", wait: 600, expect: async (page, c) => {
      if (!(await count(page, '.calendar-test-ok'))) c.fail('test ok result not shown inline');
    } },
    { label: 'detail-dirty', hash: '#/calendar/1', mockOnly: true, schemes: ['light'],
      act: "(() => { const n = document.querySelector('input[name=name]'); n.value = 'Familie neu'; n.dispatchEvent(new Event('input', { bubbles: true })); return true; })()",
      expect: async (page, c) => {
        if (!(await count(page, '.ui-savebar.is-visible'))) c.fail('save bar not visible after an edit');
      } },
    { label: 'add-sheet', hash: '#/calendar', mockOnly: true, act: "document.querySelector('#calendar-add').click(), true", wait: 600, expect: async (page, c) => {
      const labels = await page.evaluate("[...document.querySelectorAll('dialog.calendar-sheet[open] .ui-sheet-foot .ui-btn')].map((b) => b.textContent).join('|')");
      if (!labels.includes('Abbrechen') || !labels.includes('Hinzufügen')) c.fail(`sheet buttons ${labels}`);
      if (await page.evaluate("document.querySelector('dialog.calendar-sheet[open] details.calendar-auth').open")) c.fail('sign-in should start collapsed');
    } },
    { label: 'add-test-501', hash: '#/calendar', mockOnly: true, act: testInSheet('https://cal.example.org/team/basic.ics', 'caldav'), wait: 300, expect: async (page, c) => {
      const t = await text(page, 'dialog[open] .calendar-test-fail');
      if (!t.includes('501')) c.fail(`501 hint missing: ${t}`);
      if (!(await count(page, 'dialog[open] [data-use-ics]'))) c.fail('no "Als ICS-Adresse verwenden" action');
    } },
    { label: 'add-test-501-en', hash: '#/calendar', query: 'lang=en', mockOnly: true, schemes: ['dark'], act: testInSheet('https://cal.example.org/team/basic.ics', 'caldav'), wait: 300 },
    // round 1: a REPORT answered with a plain file (NOT_CALDAV, HTTP 200) also offers ICS and shows no "(HTTP 200)"
    { label: 'add-test-file', hash: '#/calendar', mockOnly: true, schemes: ['light'], act: testInSheet('https://cal.example.org/export/team.ical', 'caldav'), wait: 300, expect: async (page, c) => {
      const t = await text(page, 'dialog[open] .calendar-test-fail .calendar-test-title');
      if (!t || t.includes('HTTP 200')) c.fail(`title of the file case: ${t}`);
      if (!(await count(page, 'dialog[open] [data-use-ics]'))) c.fail('no "Als ICS-Adresse verwenden" action for HTTP 200');
    } },
    // round 1: a user:password@ address is refused with the reason, not "Dieser Wert ist ungültig."
    { label: 'add-url-credentials', hash: '#/calendar', mockOnly: true, schemes: ['light'],
      act: `(async () => {
        document.querySelector('#calendar-add').click();
        for (let i = 0; i < 50 && !document.querySelector('dialog.calendar-sheet[open]'); i++) await new Promise((r) => setTimeout(r, 30));
        const d = document.querySelector('dialog.calendar-sheet[open]');
        d.querySelector('input[name="url"]').value = 'https://anna:secret@calendar.example.org/a.ics';
        d.querySelector('input[name="name"]').value = 'Testkalender';
        d.querySelector('button[type=submit]').click();
        return true;
      })()`, wait: 300, expect: async (page, c) => {
      const t = await text(page, 'dialog[open] input[name="url"] ~ .ui-error, dialog[open] .ui-field:has(input[name="url"]) .ui-error');
      if (!t.includes('Anmeldung')) c.fail(`reason missing: ${t}`);
    } },
    { label: 'add-insecure', hash: '#/calendar', mockOnly: true, schemes: ['light'],
      act: `(async () => {
        document.querySelector('#calendar-add').click();
        await new Promise((r) => setTimeout(r, 200));
        const d = document.querySelector('dialog.calendar-sheet[open]');
        d.querySelector('details.calendar-auth').open = true;
        const u = d.querySelector('input[name=url]'); u.value = 'http://cal.example.org/a.ics'; u.dispatchEvent(new Event('input', { bubbles: true }));
        const n = d.querySelector('input[name=username]'); n.value = 'anna'; n.dispatchEvent(new Event('input', { bubbles: true }));
        return true;
      })()`,
      expect: async (page, c) => {
        if (await page.evaluate("document.querySelector('dialog[open] .calendar-insecure').hidden")) c.fail('http:// credential warning not shown');
      } },
    // the time zone is edited in one place (Einstellungen › Erweitert); the calendar page shows it and links there
    { label: 'timezone-link', hash: '#/calendar', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      const href = await page.evaluate("document.querySelector('#calendar-timezone')?.getAttribute('href')");
      if (href !== '#/settings/advanced') c.fail(`time zone row links to ${href}`);
    } },
    { label: 'not-found', hash: '#/calendar/999', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      if (!(await count(page, '.ui-empty'))) c.fail('no not-found state');
    } },
    { label: 'error', hash: '#/calendar', query: 'fail=503', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      if (!(await count(page, '.ui-error-state'))) c.fail('no error state on 503');
    } },
  ],

  // Flows across several steps (mock only): add a calendar, test 501 -> switch to ICS, save, edit + save, refresh,
  // delete; the password is never shown and only sent when typed.
  async check(page, c) {
    if (!c.mock) {
      await realFlow(page, c);
      return;
    }
    await page.send('Page.navigate', { url: c.url('#/calendar') });
    await page.waitFor("document.body.dataset.ready === '1' && document.querySelector('.calendar-row')");
    await page.evaluate(testInSheet('https://cal.example.org/team/basic.ics', 'caldav'));
    await page.evaluate("document.querySelector('dialog[open] [data-use-ics]').click(), true");
    const kind = await page.evaluate("document.querySelector('dialog[open] input[name=kind]:checked').value");
    if (kind !== 'ics') c.fail(`"use as ICS" left kind ${kind}`);
    await page.evaluate("document.querySelector('dialog[open] [data-test]').click(), true");
    await page.waitFor("document.querySelector('dialog[open] .calendar-test-ok')");
    await page.evaluate("document.querySelector('dialog[open] button[type=submit]').click(), true");
    await page.waitFor("location.hash.startsWith('#/calendar/1') && document.querySelector('#ui-view h1')?.textContent === 'Testkalender'");
    // edit: rename, choose tone 0, save through the save bar
    await page.evaluate(`(() => {
      const n = document.querySelector('input[name=name]'); n.value = 'Testkalender 2'; n.dispatchEvent(new Event('input', { bubbles: true }));
      const t = document.querySelector('input[name=grayTone][value="0"]'); t.checked = true; t.dispatchEvent(new Event('change', { bubbles: true }));
      document.querySelector('.ui-savebar .is-primary').click();
      return true;
    })()`);
    await page.waitFor("document.querySelector('#ui-view h1')?.textContent === 'Testkalender 2' && !document.querySelector('.ui-savebar.is-visible')");
    const log = await page.evaluate("JSON.stringify(window.__inkboardUi?.app?.mock?.log?.filter((e) => e.method === 'PUT').map((e) => e.body) ?? null)");
    if (log && log !== 'null') {
      const puts = JSON.parse(log);
      const last = puts[puts.length - 1];
      if (!last || last.grayTone !== 0 || last.name !== 'Testkalender 2' || 'password' in last) c.fail(`PUT body ${JSON.stringify(last)}`);
    }
    // refresh now
    await page.evaluate("document.querySelector('#calendar-refresh').click(), true");
    await page.waitFor("document.querySelector('.ui-toast')");
    // delete
    await page.evaluate("[...document.querySelectorAll('.ui-danger-zone button')][0].click(), true");
    await page.waitFor("document.querySelector('dialog.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.is-alert[open] .is-danger').click(), true");
    await page.waitFor("location.hash === '#/calendar' && document.querySelector('.calendar-row')");
    const names = await page.evaluate("[...document.querySelectorAll('.calendar-row .ui-row-title')].map((e) => e.textContent).join('|')");
    if (names.includes('Testkalender')) c.fail(`deleted calendar still listed: ${names}`);
  },
};
