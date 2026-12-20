// Interactive flows against a REAL server (--base), for the sections whose own module runs its flows only on the
// in-memory mock (they rely on its demo data): Geräte (create sheet, window sheet, rename in the save bar, version
// conflict is covered by verification-r3, delete in the danger zone), Start (meal sheet: save, delete, undo by
// keyboard, delete again) and Fotos (upload, edit caption in the save bar, delete). Persons, to-dos, meals, messages,
// Wi-Fi, transit, calendar and weather run their own flows against the real server already. Every flow leaves the
// server's data as it was (own uniquely named items, removed again). Pixel 6a only (the phone is the primary target;
// the same code runs on every viewport).
import { PAGE_PHOTOS } from '../lib/browser.mjs';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const js = (fn) => `(${fn})()`;
const q = JSON.stringify;
const ready = `document.readyState === 'complete' && document.body.dataset.ready === '1' && !document.querySelector('#ui-view .ui-skeleton')`;
const sheetOpen = "!!document.querySelector('dialog.ui-sheet[open]')";
const API = (expr) => `(async () => { const api = window.__inkboardUi.app.api; ${expr} })()`;
const setValue = (sel, v) => js(`() => {
  const el = document.querySelector(${q(sel)});
  el.focus(); el.value = ${q(v)};
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
  el.blur();
  return true;
}`);
const clickText = (sel, text) => js(`() => {
  const el = [...document.querySelectorAll(${q(sel)})].find((x) => x.textContent.includes(${q(text)}));
  if (!el) return false;
  el.click();
  return true;
}`);
async function key(page, k, code, vk, modifiers = 0) {
  const text = k === 'Enter' ? '\r' : undefined;
  await page.send('Input.dispatchKeyEvent', { type: text ? 'keyDown' : 'rawKeyDown', key: k, code, windowsVirtualKeyCode: vk, text, unmodifiedText: text, modifiers });
  await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code, windowsVirtualKeyCode: vk, modifiers });
}

async function devices(page, c, tag) {
  const name = `R-Check Gerät ${tag}`;
  let id = null;
  try {
    await page.send('Page.navigate', { url: c.url('#/devices') });
    await page.waitFor(ready);
    await page.evaluate("document.querySelector('#devices-add').click(), true");
    await page.waitFor(sheetOpen);
    await page.evaluate(js(`() => {
      const f = document.querySelector('dialog.ui-sheet[open] form');
      f.elements.name.value = ${q(name)};
      f.elements.name.dispatchEvent(new Event('input', { bubbles: true }));
      f.requestSubmit();
      return true;
    }`));
    await page.waitFor(`/^#\\/devices\\/[^?]+\\?setup=1$/.test(location.hash) && ${ready} && document.querySelector('#ui-view h1')?.textContent === ${q(name)}`);
    id = await page.evaluate("decodeURIComponent(location.hash.slice('#/devices/'.length).split('?')[0])");
    if (!(await page.evaluate("document.querySelector('#devices-setup')?.classList.contains('is-highlight')"))) c.fail('devices (real): new device without the highlighted setup');

    // a time window through the window sheet, ending at 24:00 (a page without windows offers it on its "immer" chip)
    const addWindow = "document.querySelector('#ui-view .devices-add-window, #ui-view .devices-always')";
    await page.waitFor(`!!${addWindow}`);
    await page.evaluate(`${addWindow}.click(), true`);
    await page.waitFor(sheetOpen);
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=start]', '2030'));
    await page.evaluate(setValue('dialog.ui-sheet[open] input[name=end]', '24'));
    await page.evaluate(clickText('dialog.ui-sheet[open] .ui-weekdays-presets .ui-chip', 'Alle'));
    await page.evaluate("document.querySelector('dialog.ui-sheet[open] form').requestSubmit(), true");
    await page.waitFor(`!(${sheetOpen}) && [...document.querySelectorAll('#ui-view .devices-window')].some((x) => x.textContent.includes('20:30–24:00'))`);
    const pl = await page.evaluate(API(`const r = await api.request('GET', '/api/admin/targets/${id}/playlist'); return r.entries[0]?.windows?.at(-1) ?? null;`));
    if (!pl || pl.start !== '20:30' || pl.end !== '24:00' || pl.days?.length !== 7) c.fail(`devices (real): saved window ${q(pl)}`);

    // rename in the save bar
    await page.evaluate(setValue('#devices-form input[name=name]', `${name} B`));
    await page.waitFor("document.querySelector('.ui-savebar').classList.contains('is-visible')");
    await page.evaluate("document.querySelector('.ui-savebar .ui-btn.is-primary').click(), true");
    await page.waitFor(`document.querySelector('#ui-view h1')?.textContent === ${q(`${name} B`)} && !document.querySelector('.ui-savebar').classList.contains('is-visible')`);
    const server = await page.evaluate(API(`return (await api.request('GET', '/api/admin/targets/${id}')).name;`));
    if (server !== `${name} B`) c.fail(`devices (real): renamed to "${server}" on the server`);

    // delete in the danger zone (second row: the first one is the new access token)
    await page.evaluate("document.querySelectorAll('#ui-view .ui-danger-zone .ui-row')[1].click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert[open] .ui-btn.is-danger').click(), true");
    await page.waitFor(`location.hash === '#/devices' && ${ready}`);
    await sleep(200);
    if (await page.evaluate(`[...document.querySelectorAll('#ui-view .devices-row')].some((r) => r.textContent.includes(${q(name)}))`)) c.fail('devices (real): the deleted device is still listed');
    const left = await page.evaluate(API(`return (await api.request('GET', '/api/admin/targets')).some((t) => t.id === ${q(id)});`));
    if (left) c.fail('devices (real): the deleted device is still on the server');
    else id = null;
  } finally {
    if (id) await page.evaluate(API(`await api.request('DELETE', '/api/admin/targets/${id}'); return true;`)).catch(() => {});
  }
}

async function start(page, c, tag) {
  await page.send('Page.navigate', { url: c.url('#/start') });
  await page.waitFor(`${ready} && !!document.querySelector('.start-meals')`);
  await sleep(300);
  const slot = await page.evaluate("document.querySelector('.start-meal.is-empty')?.dataset.slot ?? null");
  if (!slot) return; // today is fully planned on this server: nothing to try without touching its data
  const row = `document.querySelector('.start-meal[data-slot=${q(slot)}]')`;
  const text = `R-Check Essen ${tag}`;
  await page.evaluate(`${row}.click(), true`);
  await page.waitFor(sheetOpen);
  await page.evaluate(js(`() => { const i = document.querySelector('dialog.ui-sheet[open] input[name=text]'); i.value = ${q(text)}; i.dispatchEvent(new Event('input', { bubbles: true })); i.form.requestSubmit(); return true; }`));
  await page.waitFor(`!(${sheetOpen}) && ${row}?.textContent.includes(${q(text)})`);
  // delete: the undo is one Tab away from the row the focus returns to
  await page.evaluate(`${row}.focus(), ${row}.click(), true`);
  await page.waitFor(sheetOpen);
  await page.evaluate(clickText('dialog.ui-sheet[open] .ui-btn', 'Eintrag löschen'));
  await page.waitFor(`!(${sheetOpen}) && ${row}?.classList.contains('is-empty') && !!document.querySelector('.ui-toast-action')`);
  await sleep(300);
  await key(page, 'Tab', 'Tab', 9);
  if (!(await page.evaluate("document.activeElement?.classList.contains('ui-toast-action')"))) c.fail(`start (real): Tab after "Eintrag löschen" does not reach "Rückgängig" (focus on ${await page.evaluate('document.activeElement?.className')})`);
  await key(page, 'Enter', 'Enter', 13);
  await page.waitFor(`${row}?.textContent.includes(${q(text)})`).catch(() => c.fail('start (real): undo did not bring the meal back'));
  // and away again (no data left behind)
  await page.evaluate(`${row}.click(), true`);
  await page.waitFor(sheetOpen);
  await page.evaluate(clickText('dialog.ui-sheet[open] .ui-btn', 'Eintrag löschen'));
  await page.waitFor(`!(${sheetOpen}) && ${row}?.classList.contains('is-empty')`);
  const week = await page.evaluate(API(`const w = await api.request('GET', '/api/admin/mealplan/weeks/current'); return JSON.stringify(w);`));
  if (week.includes(text)) c.fail('start (real): the deleted meal is still on the server');
}

async function photos(page, c, tag) {
  await page.send('Page.navigate', { url: c.url('#/photos') });
  await page.waitFor(ready);
  const created = await page.evaluate(PAGE_PHOTOS + `; __jpeg('r-check-${tag}.jpg', 1, 800, 600).then((f) => __uploadPhoto(f))`);
  if (created?.status !== 201 && created?.status !== 200) {
    c.fail(`photos (real): seeding upload answered ${created?.status}`);
    return;
  }
  const id = created.json.id;
  try {
    await page.send('Page.navigate', { url: c.url(`#/photos/${id}`) });
    await page.waitFor(`${ready} && !!document.querySelector('[name=caption]')`);
    const caption = `R-Check Foto ${tag}`;
    await page.evaluate(setValue('[name=caption]', caption));
    await page.waitFor("document.querySelector('.ui-savebar').classList.contains('is-visible')");
    await page.evaluate(clickText('.ui-savebar .ui-btn', 'Speichern'));
    await page.waitFor(`!document.querySelector('.ui-savebar').classList.contains('is-visible') && document.querySelector('#ui-view h1')?.textContent === ${q(caption)}`);
    await page.evaluate("document.querySelector('.ui-danger-zone .ui-row').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert[open] .ui-btn.is-danger').click(), true");
    await page.waitFor(`location.hash === '#/photos' && ${ready}`);
    await sleep(200);
    if (await page.evaluate(`!!document.querySelector('.photos-tile[data-id=${q(id)}]')`)) c.fail('photos (real): the deleted photo is still listed');
  } finally {
    await page.evaluate(API(`try { const p = await api.request('GET', '/api/admin/photo/photos/${id}'); await api.request('DELETE', '/api/admin/photo/photos/${id}', { query: { version: p.version } }); } catch (e) {} return true;`)).catch(() => {});
  }
}

export default {
  id: 'real-flows',
  pages: [],
  async check(page, c) {
    if (c.mock || c.vp.name !== 'pixel-6a') return;
    const tag = `${Date.now() % 100000}`;
    for (const [name, flow] of [['devices', devices], ['start', start], ['photos', photos]]) {
      try {
        await flow(page, c, tag);
      } catch (e) {
        c.fail(`${name} (real): ${e.message}`);
      }
    }
  },
};
