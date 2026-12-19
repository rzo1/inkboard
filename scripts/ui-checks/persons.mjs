// Browser check of the section "Personen" (persons), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/persons/. The flow in check() works on persons it creates itself (also against a real server) and
// deletes them again: add through the sheet, active switch, reorder by keyboard and by drag (mouse on desktop, touch
// on phones), change the marker in the detail and save, delete with "Ebenfalls löschen". API: scripts/ui-checks/README.md.

const ready = 'document.body.dataset.ready === "1"';
const js = (fn) => `(${fn})()`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const api = (method, path, body) => `window.__inkboardUi.app.api.request(${JSON.stringify(method)}, ${JSON.stringify(path)}${body ? `, { body: ${JSON.stringify(body)} }` : ''})`;
const h1Is = (text) => async (page, c) => {
  const h1 = await page.evaluate("document.querySelector('#ui-view h1')?.textContent ?? ''");
  if (h1 !== text) c.fail(`title "${h1}", expected "${text}"`);
};

export default {
  id: 'persons',
  pages: [
    { label: 'list', hash: '#/persons', full: true, expect: async (page, c) => {
      await h1Is('Personen')(page, c);
      const n = await page.evaluate("document.querySelectorAll('#ui-view .persons-item').length");
      if (c.mock && n !== 4) c.fail(`${n} persons listed, expected 4`);
      const parts = await page.evaluate(js(`() => [...document.querySelectorAll('#ui-view .persons-item')].every((li) =>
        li.querySelector('.persons-grip[aria-label]') && li.querySelector('a.persons-link .ui-person') && li.querySelector('input[role=switch]'))`));
      if (!parts) c.fail('a row lacks its handle, marker or switch');
      if (c.mock && !(await page.evaluate("!!document.querySelector('#ui-view .persons-item.is-inactive .persons-badge:not([hidden])')"))) c.fail('inactive person not marked');
    } },
    { label: 'list-en', hash: '#/persons', query: 'lang=en', expect: h1Is('People') },
    { label: 'empty', hash: '#/persons', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty .ui-btn.is-primary')"))) c.fail('no empty state with an action');
    } },
    { label: 'error', hash: '#/persons', query: 'fail=503', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-error-state button')"))) c.fail('no error state with retry');
    } },
    { label: 'add-sheet', hash: '#/persons', act: "document.querySelector('#persons-add').click(), true", wait: 700, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet.persons-sheet[open]');
        return d && { name: !!d.querySelector('input[name=name]'), label: !!d.querySelector('input[name=shortLabel]'),
          marker: !!d.querySelector('.persons-add-marker .ui-person'), focus: document.activeElement?.name,
          buttons: [...d.querySelectorAll('.ui-sheet-foot .ui-btn')].map((b) => b.textContent) };
      }`));
      if (!s) return c.fail('add sheet not open');
      if (!s.name || !s.label) c.fail('name or short label field missing');
      if (c.mock && !s.marker) c.fail('no marker preview');
      if (s.focus !== 'name') c.fail(`focus on ${s.focus}, expected the name`);
      if (s.buttons.join('|') !== 'Abbrechen|Anlegen') c.fail(`sheet buttons ${s.buttons.join('|')}`);
    } },
    { label: 'move-sheet', hash: '#/persons', act: "document.querySelectorAll('#ui-view .persons-grip')[1].click(), true", wait: 600, mockOnly: true, expect: async (page, c) => {
      const labels = await page.evaluate("[...document.querySelectorAll('dialog.ui-sheet[open] .ui-actions .ui-row')].map((b) => b.textContent)");
      if (labels.join('|') !== 'Nach oben|Nach unten|Ans Ende') c.fail(`move actions ${labels.join('|')}`);
    } },
    { label: 'detail', hash: '#/persons/p1', full: true, mockOnly: true, expect: async (page, c) => {
      await h1Is('Anna')(page, c);
      const s = await page.evaluate(js(`() => ({
        radios: document.querySelectorAll('#ui-view input[name=marker]').length,
        disabled: document.querySelectorAll('#ui-view input[name=marker]:disabled').length,
        checked: document.querySelector('#ui-view input[name=marker]:checked')?.value,
        steps: document.querySelectorAll('#ui-view .persons-scale-step').length,
        current: document.querySelector('#ui-view .persons-scale-step.is-current')?.dataset.tone,
        bar: document.querySelector('.ui-savebar')?.classList.contains('is-visible'),
      })`));
      if (s.radios !== 33) c.fail(`${s.radios} markers, expected 33`);
      if (s.disabled !== 3) c.fail(`${s.disabled} disabled markers, expected the 3 of the other persons`);
      if (s.checked !== 'solid:3') c.fail(`checked ${s.checked}`);
      if (s.steps !== 16 || s.current !== '3') c.fail(`gray scale ${s.steps} steps, current ${s.current}`);
      if (s.bar) c.fail('save bar visible before any change');
    } },
    { label: 'detail-en', hash: '#/persons/p2', query: 'lang=en', mockOnly: true, viewports: ['desktop', 'pixel-6a'], expect: h1Is('Ben') },
    { label: 'detail-dirty', hash: '#/persons/p1', mockOnly: true,
      act: js(`() => {
        const i = document.querySelector('#ui-view input[name=shortLabel]');
        i.value = 'AJ';
        i.dispatchEvent(new Event('input', { bubbles: true }));
        document.querySelector('#ui-view input[name=marker][value="half:6"] + label').click();
        return true;
      }`),
      expect: async (page, c) => {
        const s = await page.evaluate(js(`() => ({
          bar: document.querySelector('.ui-savebar')?.classList.contains('is-visible'),
          text: document.querySelector('.ui-savebar-text')?.textContent,
          label: document.querySelector('#ui-view .persons-preview .ui-person-label')?.textContent,
          tone: document.querySelector('#ui-view .persons-scale-step.is-current')?.dataset.tone,
        })`));
        if (!s.bar) c.fail('save bar not shown after a change');
        if (s.text !== '2 ungespeicherte Änderungen') c.fail(`save bar text ${s.text}`);
        if (s.label !== 'AJ' || s.tone !== '6') c.fail(`preview not updated: ${s.label} ${s.tone}`);
      } },
    { label: 'delete-sheet', hash: '#/persons/p1', mockOnly: true, act: "document.querySelector('#persons-delete').click(), true", wait: 700, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet.persons-delete[open]');
        return d && { rows: d.querySelectorAll('.persons-usage li').length, choice: d.querySelector('input[name=items]:checked')?.value,
          focus: document.activeElement?.hasAttribute('data-cancel') && !!document.activeElement.closest('.ui-sheet-foot'),
          danger: !!d.querySelector('button[type=submit].is-danger') };
      }`));
      if (!s) return c.fail('delete sheet not open');
      if (s.rows !== 2) c.fail(`${s.rows} usage rows, expected 2`);
      if (s.choice !== 'shared') c.fail(`default choice ${s.choice}`);
      // like confirmDialog: Enter on the first focus must not delete anything
      if (!s.focus) c.fail('focus is not on "Abbrechen"');
      if (!s.danger) c.fail('the delete button is not styled as destructive');
    } },
    { label: 'delete-sheet-none', hash: '#/persons/p3', mockOnly: true, act: "document.querySelector('#persons-delete').click(), true", wait: 700, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => {
        const d = document.querySelector('dialog.ui-sheet.persons-delete[open]');
        return d && { radios: d.querySelectorAll('input[name=items]').length, focus: document.activeElement?.hasAttribute('data-cancel') };
      }`));
      if (!s) return c.fail('delete sheet not open');
      if (s.radios) c.fail('a choice without items');
      if (!s.focus) c.fail('focus is not on "Abbrechen"');
    } },
    { label: 'not-found', hash: '#/persons/nope', mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#ui-view .ui-empty a[href=\"#/persons\"]')"))) c.fail('no way back from a missing person');
    } },
  ],

  async check(page, c) {
    const fail = (m) => c.fail(`${c.vp.name}: ${m}`);
    const list = () => page.evaluate(`${api('GET', '/api/admin/persons')}.then((l) => l.map((p) => ({ id: String(p.id), name: p.name, active: p.active, marker: p.marker.style + ':' + p.marker.tone })))`);
    // one document for the whole flow (the mock keeps its data in memory): later pages are opened by hash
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
    const key = async (k, code, vk) => {
      await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: k, code, windowsVirtualKeyCode: vk });
      await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code, windowsVirtualKeyCode: vk });
    };
    const tag = `${Date.now() % 100000}`;
    const nameA = `Probe A${tag}`;
    const nameB = `Probe B${tag}`;

    // 1. add through the sheet
    await open('#/persons');
    await page.evaluate("document.querySelector('#persons-add').click(), true");
    await page.waitFor("!!document.querySelector('dialog.persons-sheet[open] input[name=name]')");
    await page.evaluate(js(`() => {
      const i = document.querySelector('dialog.persons-sheet[open] input[name=name]');
      i.value = ${JSON.stringify(nameA)};
      i.dispatchEvent(new Event('input', { bubbles: true }));
      i.form.requestSubmit();
      return true;
    }`));
    await page.waitFor(`!document.querySelector('dialog.ui-sheet[open]') && [...document.querySelectorAll('#ui-view .persons-name')].some((e) => e.textContent.includes(${JSON.stringify(nameA)}))`);
    let persons = await list();
    const a = persons.find((p) => p.name === nameA);
    if (!a) return fail('the new person is not on the server');
    const b = await page.evaluate(`${api('POST', '/api/admin/persons', { name: nameB, shortLabel: 'PB' })}.then((p) => String(p.id))`);
    await open('#/persons');

    // 2. the active switch saves at once
    await page.evaluate(`document.querySelector('#ui-view li[data-id="${a.id}"] input[role=switch]').click(), true`);
    await page.waitFor(`document.querySelector('#ui-view li[data-id="${a.id}"]').classList.contains('is-inactive')`);
    await sleep(200);
    if ((await list()).find((p) => p.id === a.id)?.active !== false) fail('active switch not saved');

    // 3. reorder by keyboard: the new person moves up by one
    let ids = (await list()).map((p) => p.id);
    const before = ids.indexOf(b);
    await page.evaluate(`document.querySelector('#ui-view li[data-id="${b}"] .persons-grip').focus(), true`);
    await key('ArrowUp', 'ArrowUp', 38);
    await sleep(400);
    ids = (await list()).map((p) => p.id);
    if (ids.indexOf(b) !== before - 1) fail(`keyboard move: position ${ids.indexOf(b)}, expected ${before - 1}`);
    if ((await page.evaluate('document.activeElement?.closest("li")?.dataset.id')) !== b) fail('focus left the moved handle');

    // 4. reorder by drag: the first row is dragged below the last one
    await open('#/persons');
    const geo = await page.evaluate(js(`() => {
      const rows = [...document.querySelectorAll('#ui-view .persons-item')];
      document.querySelector('#ui-view .persons-list').scrollIntoView({ block: 'center' });
      const g = rows[0].querySelector('.persons-grip').getBoundingClientRect();
      const last = rows[rows.length - 1].getBoundingClientRect();
      return { id: rows[0].dataset.id, x: g.x + g.width / 2, y: g.y + g.height / 2, to: Math.min(innerHeight - 4, last.bottom - 4), n: rows.length };
    }`));
    const steps = 12;
    if (c.vp.mobile) {
      const t = (type, y) => page.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x: geo.x, y }] });
      await t('touchStart', geo.y);
      for (let i = 1; i <= steps; i += 1) await t('touchMove', geo.y + ((geo.to - geo.y) * i) / steps);
      await t('touchEnd', geo.to);
    } else {
      const m = (type, y, extra = {}) => page.send('Input.dispatchMouseEvent', { type, x: geo.x, y, button: 'left', ...extra });
      await m('mouseMoved', geo.y, { button: 'none' });
      await m('mousePressed', geo.y, { clickCount: 1 });
      for (let i = 1; i <= steps; i += 1) await m('mouseMoved', geo.y + ((geo.to - geo.y) * i) / steps, { buttons: 1 });
      await m('mouseReleased', geo.to, { clickCount: 1 });
    }
    await sleep(500);
    if (await page.evaluate("!!document.querySelector('dialog.ui-sheet[open]')")) fail('a drag opened the move sheet');
    ids = (await list()).map((p) => p.id);
    if (ids.indexOf(geo.id) <= 0) fail(`drag: ${geo.id} still at position ${ids.indexOf(geo.id)} of ${geo.n}`);
    if (await page.evaluate("!!document.querySelector('#ui-view .persons-item.is-dragging, #ui-view .persons-item[style]')")) fail('drag state left behind');

    // 5. detail: choose a free marker, save
    await open(`#/persons/${a.id}`);
    const free = await page.evaluate("document.querySelector('#ui-view input[name=marker]:not(:disabled):not(:checked)')?.value");
    await page.evaluate(`document.querySelector('#ui-view input[name=marker][value="${free}"] + label').click(), true`);
    await page.waitFor("document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await page.waitFor("!document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
    persons = await list();
    if (persons.find((p) => p.id === a.id)?.marker !== free) fail(`marker not saved: ${persons.find((p) => p.id === a.id)?.marker} != ${free}`);

    // 5b. a marker taken meanwhile (another tab): the save fails, the picker reloads and shows it as taken
    {
      const other = await page.evaluate("document.querySelector('#ui-view input[name=marker]:not(:disabled):not(:checked)')?.value");
      await page.evaluate(`document.querySelector('#ui-view input[name=marker][value="${other}"] + label').click(), true`);
      await page.waitFor("document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
      const [style, tone] = other.split(':');
      await page.evaluate(`${api('PUT', `/api/admin/persons/${b}`, { marker: { style, tone: Number(tone) } })}.then(() => true)`);
      await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
      await page.waitFor("!!document.querySelector('#ui-view .persons-marker-error:not([hidden])')");
      await page.waitFor(`!!document.querySelector('#ui-view input[name=marker][value="${other}"]:disabled')`, 5000).catch(() => fail(`marker ${other} taken meanwhile is still pickable after the failed save`));
      const st = await page.evaluate(`({ checked: document.querySelector('#ui-view input[name=marker]:checked')?.value,
        error: !document.querySelector('#ui-view .persons-marker-error').hidden })`);
      if (st.checked !== free) fail(`after the failed save ${st.checked} is chosen, expected the own marker ${free}`);
      if (!st.error) fail('the marker error disappeared');
    }

    // 5c. no single key deletes: Enter on the first focus of the delete sheet, then Enter on a radio
    if (c.mock) {
      await open('#/persons/p1');
      for (const step of ['first', 'radio']) {
        await page.evaluate("document.querySelector('#persons-delete').click(), true");
        await page.waitFor("!!document.querySelector('dialog.persons-delete[open]')");
        await sleep(300);
        if (step === 'radio') await page.evaluate("document.querySelector('dialog.persons-delete[open] input[name=items][value=shared]').focus(), true");
        for (const type of ['rawKeyDown', 'char', 'keyUp']) {
          await page.send('Input.dispatchKeyEvent', { type, key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, text: '\r' });
        }
        await sleep(600);
        if (!(await list()).some((p) => p.id === 'p1')) {
          fail(`Enter on the ${step === 'first' ? 'initially focused control' : '"shared" radio'} of the delete sheet deleted the person`);
          break;
        }
        await page.evaluate("document.querySelector('dialog.persons-delete[open] .ui-sheet-foot [data-cancel]')?.click(), true");
        await page.waitFor("!document.querySelector('dialog.ui-sheet[open]')");
      }
    }

    // 5d. long list (mock): at the limit "+" explains it; a drag reaches rows below the screen by auto-scroll
    if (c.mock) {
      const have = (await list()).length;
      const extra = [];
      for (let i = have; i < 30; i += 1) {
        extra.push(await page.evaluate(`${api('POST', '/api/admin/persons', { name: `Probe L${tag}-${i}` })}.then((p) => String(p.id))`));
      }
      await open('#/persons');
      const hint = await page.evaluate("document.querySelector('#ui-view .persons-group .persons-limit')?.textContent ?? ''");
      if (!hint.includes('30')) fail(`no limit hint at 30 persons: "${hint}"`);
      await page.evaluate("document.querySelector('#persons-add').click(), true");
      await sleep(500);
      if (await page.evaluate("!!document.querySelector('dialog.persons-sheet[open]')")) fail('"+" opened the add sheet at the limit');
      if (!(await page.evaluate("[...document.querySelectorAll('.ui-toast')].some((t) => t.textContent.includes('30'))"))) fail('"+" at the limit shows no hint');

      await page.evaluate("scrollTo(0, 0), document.querySelector('#ui-view .ui-scroll, main')?.scrollTo?.(0, 0), true");
      await sleep(200);
      const g2 = await page.evaluate(js(`() => {
        const rows = [...document.querySelectorAll('#ui-view .persons-item')];
        const row = rows.find((r) => r.getBoundingClientRect().top > 140) ?? rows[0];
        const g = row.querySelector('.persons-grip').getBoundingClientRect();
        return { id: row.dataset.id, x: g.x + g.width / 2, y: g.y + g.height / 2, to: innerHeight - 20,
          visible: rows.filter((r) => r.getBoundingClientRect().bottom <= innerHeight).length, n: rows.length };
      }`));
      if (g2.visible >= g2.n) fail(`the long list fits the screen (${g2.visible}/${g2.n}): auto-scroll not exercised`);
      const hold = 30;
      if (c.vp.mobile) {
        const t = (type, y) => page.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x: g2.x, y }] });
        await t('touchStart', g2.y);
        for (let i = 1; i <= 8; i += 1) await t('touchMove', g2.y + ((g2.to - g2.y) * i) / 8);
        for (let i = 0; i < hold; i += 1) { await sleep(80); await t('touchMove', g2.to + (i % 2)); }
        await t('touchEnd', g2.to);
      } else {
        const m = (type, y, extraArgs = {}) => page.send('Input.dispatchMouseEvent', { type, x: g2.x, y, button: 'left', ...extraArgs });
        await m('mouseMoved', g2.y, { button: 'none' });
        await m('mousePressed', g2.y, { clickCount: 1 });
        for (let i = 1; i <= 8; i += 1) await m('mouseMoved', g2.y + ((g2.to - g2.y) * i) / 8, { buttons: 1 });
        for (let i = 0; i < hold; i += 1) { await sleep(80); await m('mouseMoved', g2.to + (i % 2), { buttons: 1 }); }
        await m('mouseReleased', g2.to, { clickCount: 1 });
      }
      await sleep(500);
      const pos = (await list()).map((p) => p.id).indexOf(g2.id);
      if (pos < g2.visible) fail(`drag with auto-scroll: row ended at position ${pos}, not below the ${g2.visible} rows visible at the start`);
      for (const id of extra) await page.evaluate(`${api('DELETE', `/api/admin/persons/${id}`)}.then(() => true)`);
      await open(`#/persons/${a.id}`);
    }

    // 6. delete both, the first through the sheet with "Ebenfalls löschen"
    await page.evaluate("document.querySelector('#persons-delete').click(), true");
    await page.waitFor("!!document.querySelector('dialog.persons-delete[open]')");
    await page.evaluate(js(`() => {
      const d = document.querySelector('dialog.persons-delete[open]');
      const r = d.querySelector('input[name=items][value=delete]');
      if (r) r.click();
      d.querySelector('button[type=submit]').click();
      return true;
    }`));
    await page.waitFor(`location.hash === '#/persons' && ${ready} && !document.querySelector('dialog.ui-sheet[open]')`);
    if ((await list()).some((p) => p.id === a.id)) fail('deleted person still on the server');
    await page.evaluate(`${api('DELETE', `/api/admin/persons/${b}`)}.then(() => true)`);
  },
};
