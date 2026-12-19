// Headless check of the PWA section "Fotos"/"Photos" (photo module) against a RUNNING Inkboard, at Pixel 6a,
// iPhone 17 Pro Max and desktop viewports over plain HTTP (insecure context). No npm.
//
//   node [--experimental-websocket] scripts/browser-check-photos.mjs <base url> <admin password>
//
// On a fresh installation pass the bootstrap password and set PHOTO_CHECK_NEW_PASSWORD (the check changes it).
// The pictures are painted in the page (canvas, synthetic sky and hills): no real photo, no personal data.
// Per viewport, through the UI's own file input (the same code path as a picked file):
//   - a JPEG upload lands in the list with its thumbnail,
//   - a PNG upload is refused with the localized "JPEG only" message (sniffed by the server, not by the name),
//   - the edit form with a long caption without spaces, a long album name with umlauts, tags, a person and a tap
//     on the focal point; saving, the server-rendered preview, cancel,
//   - the language switch to English,
// each with the layout checks (no horizontal overflow, header below the safe area, insecure context, no service
// worker). Screenshots in target/photos-check/. Uploaded photos are left in place.
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkBase, PAGE_PHOTOS, runViewports, sleep } from './lib/browser.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUT = path.join(ROOT, 'target/photos-check');
const [baseArg, password] = process.argv.slice(2);
if (!baseArg || !password) {
  console.error('usage: browser-check-photos.mjs <base url> <admin password>');
  process.exit(2);
}
const BASE = checkBase(baseArg);
const NEW_PASSWORD = process.env.PHOTO_CHECK_NEW_PASSWORD;
const LONG_CAPTION = 'Sonnenuntergang' + 'überdemNeckartalbeiLauffen'.repeat(6);
const LONG_ALBUM = 'Weihnachten bei Großeltern Müller-Lüdenscheidt 2026';

await runViewports(OUT, async (page, vp) => {
  const { evaluate, waitFor, shot, navigate, login, layout, errors, first } = page;
  await login(BASE, first ? password : (NEW_PASSWORD || password), NEW_PASSWORD);
  if (first) {
    await evaluate(`(async () => {
      const persons = (await __api('GET', '/admin/persons')).json;
      for (const name of ['Anna', 'Ben']) {
        if (!persons.some((p) => p.name === name)) await __api('POST', '/admin/persons', { name });
      }
      return true;
    })()`);
  }
  await evaluate(`localStorage.setItem('inkboard.language', 'de'); localStorage.setItem('inkboard.installHint.dismissed', '1'); true`);
  await navigate(`${BASE}/?check=${vp.name}#/photos`);
  await evaluate(PAGE_PHOTOS + 'true');
  await waitFor(`document.getElementById('photo-files') && [...document.querySelectorAll('h2')].some((h) => h.textContent === 'Fotos')`);
  const accept = await evaluate(`document.getElementById('photo-files').accept`);
  if (accept !== 'image/jpeg') errors.push('file input accepts ' + accept);
  await layout('photos list');
  const before = await evaluate(`(async () => (await __api('GET', '/admin/photo/photos')).json.map((p) => p.id))()`);

  // a JPEG and a PNG through the file input, like a picked file
  const name = `Neckar ${vp.name}.jpg`;
  await evaluate(`(async () => {
    const input = document.getElementById('photo-files');
    const dt = new DataTransfer();
    dt.items.add(await __jpeg(${JSON.stringify(name)}, ${before.length % 3}));
    dt.items.add(await __pngFile('bildschirmfoto.png'));
    input.files = dt.files;
    input.dispatchEvent(new Event('change', { bubbles: true }));
    return true;
  })()`);
  await waitFor(`document.querySelector('.photo-errors li')`, 30000);
  await waitFor(`document.querySelectorAll('.photo-card').length > ${before.length}`, 30000);
  const refused = await evaluate(`document.querySelector('.photo-errors').textContent`);
  if (!refused.includes('bildschirmfoto.png') || !refused.includes('Nur JPEG-Fotos werden unterstützt')) {
    errors.push('PNG upload not refused with the localized message: ' + refused.slice(0, 200));
  }
  if (refused.includes(name)) errors.push('JPEG upload failed: ' + refused.slice(0, 200));
  const created = await evaluate(`(async () => (await __api('GET', '/admin/photo/photos')).json
    .find((p) => !${JSON.stringify(before)}.includes(p.id)))()`);
  if (!created) throw new Error('uploaded photo not in the list');
  const card = `[...document.querySelectorAll('.photo-card')].find((c) => (c.querySelector('img')?.getAttribute('src') || '').includes(${JSON.stringify(created.id)})
    || c.querySelector('form') && c.dataset.check === ${JSON.stringify(vp.name)})`;
  await waitFor(`${card}?.querySelector('img.photo-thumb')?.naturalWidth > 0`, 15000);
  await layout('photos uploaded');
  await shot('uploaded');

  // edit: long texts, a person, the focal point
  await evaluate(`(() => { const c = ${card}; c.dataset.check = ${JSON.stringify(vp.name)}; [...c.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click(); return true; })()`);
  await waitFor(`document.getElementById('photo-caption')`);
  const tap = await evaluate(`(() => {
    const set = (id, value) => { const f = document.getElementById(id); f.value = value; f.dispatchEvent(new Event('input', { bubbles: true })); };
    set('photo-caption', ${JSON.stringify(LONG_CAPTION)});
    set('photo-album', ${JSON.stringify(LONG_ALBUM)});
    set('photo-tags', 'familie, weihnachten, neckar, sonnenuntergang');
    const anna = [...document.querySelectorAll('.photo-person-boxes label')].find((l) => l.textContent.includes('Anna'));
    if (anna) anna.querySelector('input').checked = true;
    const box = document.querySelector('.photo-focal');
    const r = box.getBoundingClientRect();
    box.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: r.left + r.width * 0.25, clientY: r.top + r.height * 0.4 }));
    const save = [...document.querySelectorAll('.photo-edit button[type=submit]')][0].getBoundingClientRect();
    return Math.round(save.height);
  })()`);
  if (vp.mobile && tap < 44) errors.push('save button tap target below 44 px: ' + tap);
  await layout('photos edit');
  await shot('edit');
  await evaluate(`(() => { [...document.querySelectorAll('.photo-preview-box button')].find((b) => b.textContent.length > 0).click(); return true; })()`);
  await waitFor(`document.querySelector('.photo-preview')?.naturalWidth > 0`, 20000);
  const preview = await evaluate(`(() => { const i = document.querySelector('.photo-preview'); const r = i.getBoundingClientRect();
    return { right: r.right, width: window.innerWidth }; })()`);
  if (preview.right > preview.width + 1) errors.push('preview wider than the screen');
  await layout('photos preview');
  await shot('preview');
  await evaluate(`(() => { document.querySelector('.photo-edit').requestSubmit(); return true; })()`);
  await waitFor(`!document.querySelector('.photo-edit') && document.querySelector('.photo-list').textContent.includes(${JSON.stringify(LONG_CAPTION.slice(0, 30))})`, 15000);
  const saved = await evaluate(`(async () => (await __api('GET', '/admin/photo/photos')).json.find((p) => p.id === ${JSON.stringify(created.id)}))()`);
  if (saved.caption !== LONG_CAPTION) errors.push('caption not saved');
  if (saved.album !== LONG_ALBUM) errors.push('album not saved: ' + saved.album);
  if (!(saved.tags || []).includes('neckar')) errors.push('tags not saved: ' + JSON.stringify(saved.tags));
  if (!saved.focal || Math.abs(saved.focal.x - 0.25) > 0.05) errors.push('focal point not saved: ' + JSON.stringify(saved.focal));
  const annaId = await evaluate(`(async () => (await __api('GET', '/admin/persons')).json.find((p) => p.name === 'Anna')?.id)()`);
  if (!(saved.persons || []).some((id) => String(id) === String(annaId))) errors.push('person not saved: ' + JSON.stringify(saved.persons));
  if (!(await evaluate(`${card}?.querySelector('.photo-persons')?.textContent.includes('Anna')`))) {
    errors.push('the card does not show the person');
  }
  await layout('photos saved');
  await shot('saved');
  // the edit form shows the saved person checked, so saving again keeps it
  await evaluate(`(() => { [...${card}.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click(); return true; })()`);
  await waitFor(`document.getElementById('photo-caption')`);
  const checked = await evaluate(`[...document.querySelectorAll('.photo-person-boxes label')].find((l) => l.textContent.includes('Anna'))?.querySelector('input').checked`);
  if (!checked) errors.push('the edit form does not show the saved person checked');
  await evaluate(`(() => { [...document.querySelectorAll('.photo-edit button')].find((b) => b.textContent === 'Abbrechen').click(); return true; })()`);
  await waitFor(`!document.querySelector('.photo-edit')`);

  // English
  await evaluate(`(async () => { const s = document.querySelector('#language'); s.value = 'en'; s.dispatchEvent(new Event('change')); return true; })()`);
  await waitFor(`[...document.querySelectorAll('h2')].some((h) => h.textContent === 'Photos')`);
  await sleep(300);
  await layout('photos en');
  await shot('en');
  await evaluate(`(async () => { const s = document.querySelector('#language'); s.value = 'de'; s.dispatchEvent(new Event('change')); return true; })()`);
});
