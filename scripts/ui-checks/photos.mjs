// Browser check of the section "Fotos" (photos), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/photos/. API: scripts/ui-checks/README.md. Mock data only (painted landscapes, one CC0 cat photo).

const ready = 'document.body.dataset.ready === "1"';
const js = (fn) => `(${fn})()`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
/** The first demo photo of the mock ("Herbstspaziergang am Fluss"). */
const FIRST = '00000000-0000-4000-8000-000000000001';
/** The cat (the newest demo photo, first in the grid; a real CC0 photo, ui/mock/tabby-cat.jpg). */
const CAT = '00000000-0000-4000-8000-000000000004';

/** Drops synthetic files on the grid like a desktop drag & drop (the file picker cannot be driven headless). */
const drop = (files) => js(`() => {
  const dt = new DataTransfer();
  for (const [name, type, size] of ${JSON.stringify(files)}) dt.items.add(new File([new Uint8Array(size)], name, { type }));
  const target = document.querySelector('.photos-list');
  target.dispatchEvent(new DragEvent('dragover', { dataTransfer: dt, bubbles: true, cancelable: true }));
  target.dispatchEvent(new DragEvent('drop', { dataTransfer: dt, bubbles: true, cancelable: true }));
  return true;
}`);

const tileCount = "document.querySelectorAll('.photos-grid .photos-tile').length";

export default {
  id: 'photos',
  pages: [
    { label: 'list', hash: '#/photos', full: true, expect: async (page, c) => {
      if (!c.mock) return; // the checks below know the mock's demo data
      const s = await page.evaluate(js(`() => ({
        h1: document.querySelector('#ui-view h1')?.textContent,
        tiles: document.querySelectorAll('.photos-grid .photos-tile').length,
        chips: [...document.querySelectorAll('.photos-chips .ui-chip')].map((b) => b.textContent),
        cols: getComputedStyle(document.querySelector('.photos-grid')).gridTemplateColumns.split(' ').length,
        upload: document.querySelector('#photos-upload')?.getAttribute('aria-label'),
        hidden: document.querySelectorAll('.photos-tile.is-hidden .photos-badge').length,
        alts: [...document.querySelectorAll('.photos-tile img')].every((i) => i.alt.trim().length > 0),
      })`));
      if (s.h1 !== 'Fotos') c.fail(`title ${s.h1}`);
      if (s.tiles !== 10) c.fail(`${s.tiles} tiles, expected 10`);
      if (!s.chips[0]?.startsWith('Alle') || !s.chips.some((t) => t.startsWith('Herbst')) || !s.chips.some((t) => t.startsWith('Ausgeblendet'))) c.fail(`chips ${s.chips}`);
      if (!s.chips.some((t) => t.includes('Anna'))) c.fail('no person chip');
      const want = c.vp.mobile ? 3 : 5;
      if (c.vp.mobile ? s.cols !== want : s.cols < want) c.fail(`${s.cols} grid columns, expected ${want}`);
      if (s.upload !== 'Fotos hochladen') c.fail(`upload action ${s.upload}`);
      if (s.hidden !== 2) c.fail(`${s.hidden} hidden badges, expected 2`);
      if (!s.alts) c.fail('a thumbnail without alt text');
    } },
    { label: 'list-en', hash: '#/photos', query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      if (!c.mock) return; // the checks below know the mock's demo data
      const t = await page.evaluate("document.querySelector('.photos-count').textContent");
      if (t !== '10 photos') c.fail(`count ${t}`);
    } },
    { label: 'filter-hidden', mockOnly: true, hash: '#/photos', act: "document.querySelector('.photos-chips [data-value=hidden]').click(), true", expect: async (page, c) => {
      const n = await page.evaluate(tileCount);
      if (n !== 2) c.fail(`hidden filter shows ${n}, expected 2`);
    } },
    { label: 'filter-person', mockOnly: true, hash: '#/photos', schemes: ['light'], act: "document.querySelector('.photos-chips [data-value=\"person:p2\"]').click(), true", expect: async (page, c) => {
      const n = await page.evaluate(tileCount);
      if (n !== 4) c.fail(`person filter (Ben) shows ${n}, expected 4`);
    } },
    { label: 'empty', mockOnly: true, hash: '#/photos', query: 'fresh=1', expect: async (page, c) => {
      const s = await page.evaluate("({ title: document.querySelector('.ui-empty-title')?.textContent, btn: document.querySelector('.ui-empty .ui-btn')?.textContent })");
      if (s.title !== 'Noch keine Fotos') c.fail(`empty title ${s.title}`);
      if (s.btn !== 'Fotos auswählen') c.fail(`empty action ${s.btn}`);
    } },
    { label: 'upload-start', hash: '#/photos?upload=1', schemes: ['light'], mockOnly: true, expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('#photos-pick')"))) c.fail('upload=1 shows no "Fotos auswählen" button');
    } },
    { label: 'uploading', hash: '#/photos', query: 'latency=1500', mockOnly: true, wait: 900,
      act: drop([['Strand.jpg', 'image/jpeg', 4000], ['Wiese.jpg', 'image/jpeg', 4000], ['Berg.jpg', 'image/jpeg', 4000]]),
      expect: async (page, c) => {
        const line = await page.evaluate("document.querySelector('.photos-progress-line')?.textContent ?? ''");
        if (!/Foto \d von 3 wird hochgeladen/.test(line)) c.fail(`progress line: ${line}`);
      } },
    { label: 'upload-errors', hash: '#/photos', mockOnly: true, wait: 300,
      act: drop([['Neu.jpg', 'image/jpeg', 4000], ['Scan.png', 'image/png', 4000], ['IMG_0815.HEIC', 'image/heic', 4000], ['notiz.txt', 'text/plain', 10]]),
      expect: async (page, c) => {
        await page.waitFor("!!document.querySelector('.photos-progress.is-failed')");
        const s = await page.evaluate(js(`() => ({
          line: document.querySelector('.photos-progress-line').textContent,
          errors: [...document.querySelectorAll('.photos-progress-errors li')].map((li) => li.textContent),
          tiles: document.querySelectorAll('.photos-grid .photos-tile').length,
        })`));
        if (!/1 von 4 Fotos hochgeladen/.test(s.line)) c.fail(`done line: ${s.line}`);
        if (s.errors.length !== 3) c.fail(`errors: ${s.errors}`);
        if (!s.errors.some((e) => e.includes('HEIC'))) c.fail('no HEIC explanation');
        if (s.tiles !== 11) c.fail(`grid not refreshed after the upload: ${s.tiles}`);
      } },
    // mock and real server: a real JPEG (painted on a canvas) goes through the upload (XMLHttpRequest on the server)
    { label: 'upload-jpeg', hash: '#/photos', schemes: ['light'], viewports: ['desktop'], wait: 200,
      act: js(`() => {
        const cv = document.createElement('canvas');
        cv.width = 640; cv.height = 480;
        const g = cv.getContext('2d');
        const grad = g.createLinearGradient(0, 0, 0, 480);
        grad.addColorStop(0, '#2f6f73'); grad.addColorStop(1, '#a9d0c8');
        g.fillStyle = grad; g.fillRect(0, 0, 640, 480);
        g.fillStyle = '#2f6a55'; g.fillRect(0, 320, 640, 160);
        cv.toBlob((blob) => {
          const dt = new DataTransfer();
          dt.items.add(new File([blob], 'Gemalt.jpg', { type: 'image/jpeg' }));
          document.querySelector('.photos-list').dispatchEvent(new DragEvent('drop', { dataTransfer: dt, bubbles: true, cancelable: true }));
        }, 'image/jpeg', 0.9);
        return true;
      }`),
      expect: async (page, c) => {
        await page.waitFor("/1 von 1 Fotos hochgeladen/.test(document.querySelector('.photos-progress-line')?.textContent ?? '')", 20000);
        if (await page.evaluate("!!document.querySelector('.photos-progress.is-failed')")) c.fail('the JPEG upload failed');
      } },
    { label: 'error', hash: '#/photos', query: 'fail=500', schemes: ['light'], mockOnly: true, allowConsole: [/500/], expect: async (page, c) => {
      if (!(await page.evaluate("!!document.querySelector('.ui-error-state button')"))) c.fail('no error state with retry');
    } },
    { label: 'detail', mockOnly: true, hash: `#/photos/${FIRST}`, full: true, expect: async (page, c) => {
      const s = await page.evaluate(js(`() => ({
        h1: document.querySelector('#ui-view h1').textContent,
        sub: document.querySelector('.photos-subtitle')?.textContent,
        slider: document.querySelector('#photos-focal')?.getAttribute('aria-valuetext'),
        caption: document.querySelector('[name=caption]')?.value,
        tags: [...document.querySelectorAll('.photos-tag')].map((b) => b.textContent),
        persons: [...document.querySelectorAll('[name=persons]:checked')].map((i) => i.value),
        enabled: document.querySelector('[name=enabled]')?.checked,
        back: document.querySelector('#ui-appbar .ui-back')?.getAttribute('href'),
        danger: !!document.querySelector('.ui-danger-zone'),
        savebar: document.querySelector('.ui-savebar')?.classList.contains('is-visible'),
      })`));
      if (s.h1 !== 'Herbstspaziergang am Fluss') c.fail(`title ${s.h1}`);
      if (s.sub !== '18. Oktober 2026 · Herbst') c.fail(`subtitle ${s.sub}`);
      if (s.slider !== '62 % von links, 40 % von oben') c.fail(`focal ${s.slider}`);
      if (s.tags.join('|') !== 'wald|spaziergang') c.fail(`tags ${s.tags}`);
      if (s.persons.join() !== 'p1,p2') c.fail(`persons ${s.persons}`);
      if (!s.enabled) c.fail('switch off');
      if (s.back !== '#/photos') c.fail(`back ${s.back}`);
      if (!s.danger) c.fail('no danger zone');
      if (s.savebar) c.fail('save bar visible before any change');
      // the focal box has the picture's aspect ratio (no letterbox: taps and the mark are relative to the picture)
      const box = await page.evaluate(js(`() => {
        const img = document.querySelector('.photos-focal-img');
        const r = document.querySelector('#photos-focal').getBoundingClientRect();
        return { w: r.width, h: r.height, ar: Number(img.getAttribute('width')) / Number(img.getAttribute('height')), vh: innerHeight };
      }`));
      if (Math.abs(box.w / box.h - box.ar) > 0.02) c.fail(`focal box ${Math.round(box.w)}x${Math.round(box.h)} is letterboxed (picture ${box.ar.toFixed(3)})`);
      if (box.h > box.vh * 0.7 + 1) c.fail(`focal box ${Math.round(box.h)} px is higher than 70vh`);
    } },
    { label: 'detail-dirty', mockOnly: true, hash: `#/photos/${FIRST}`, act: js(`() => {
        const img = document.querySelector('.photos-focal-img');
        const r = img.getBoundingClientRect();
        document.querySelector('#photos-focal').dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: r.left + r.width * 0.2, clientY: r.top + r.height * 0.7 }));
        return true;
      }`), expect: async (page, c) => {
        const s = await page.evaluate("({ bar: document.querySelector('.ui-savebar').classList.contains('is-visible'), text: document.querySelector('.ui-savebar-text').textContent, v: document.querySelector('#photos-focal').getAttribute('aria-valuetext') })");
        if (!s.bar) c.fail('no save bar after moving the focal point');
        if (s.text !== '1 ungespeicherte Änderung') c.fail(`save bar text ${s.text}`);
        if (s.v !== '20 % von links, 70 % von oben') c.fail(`focal after tap ${s.v}`);
      } },
    { label: 'detail-preview', mockOnly: true, hash: `#/photos/${FIRST}`, wait: 700, act: js(`() => {
        const d = document.querySelector('#photos-preview');
        d.open = true;
        d.scrollIntoView();
        return true;
      }`), expect: async (page, c) => {
        await page.waitFor("!document.querySelector('.photos-preview-img').hidden && document.querySelector('.photos-preview-img').naturalWidth > 0");
        const alt = await page.evaluate("document.querySelector('.photos-preview-img').alt");
        if (!/Küche/.test(alt)) c.fail(`preview alt ${alt}`);
      } },
    // the cat (the mock's one real photo, a JPEG file): thumbnail and gray preview both load
    { label: 'detail-cat-preview', mockOnly: true, hash: `#/photos/${CAT}`, query: 'lang=en', schemes: ['light'], wait: 700, act: js(`() => {
        const d = document.querySelector('#photos-preview');
        d.open = true;
        d.scrollIntoView();
        return true;
      }`), expect: async (page, c) => {
        await page.waitFor("!document.querySelector('.photos-preview-img').hidden && document.querySelector('.photos-preview-img').naturalWidth > 0");
        const s = await page.evaluate("({ h1: document.querySelector('#ui-view h1').textContent, thumb: document.querySelector('.photos-focal-img').naturalWidth })");
        if (s.h1 !== 'Katze mit blauen Augen') c.fail(`title ${s.h1}`);
        if (s.thumb !== 999) c.fail(`cat picture not loaded (natural width ${s.thumb})`);
      } },
    { label: 'detail-en', mockOnly: true, hash: `#/photos/${FIRST}`, query: 'lang=en', schemes: ['light'], expect: async (page, c) => {
      const sub = await page.evaluate("document.querySelector('.photos-subtitle').textContent");
      if (sub !== '18 October 2026 · Herbst') c.fail(`English subtitle ${sub}`);
    } },
    { label: 'detail-untitled', mockOnly: true, hash: '#/photos/00000000-0000-4000-8000-000000000009', schemes: ['light'], expect: async (page, c) => {
      const h1 = await page.evaluate("document.querySelector('#ui-view h1').textContent");
      if (h1 !== 'Foto ohne Bildunterschrift') c.fail(`title ${h1}`);
    } },
    { label: 'detail-missing', hash: '#/photos/00000000-0000-4000-8000-0000000000ff', schemes: ['light'], mockOnly: true, allowConsole: [/404/], expect: async (page, c) => {
      const t = await page.evaluate("document.querySelector('.ui-empty-title')?.textContent");
      if (t !== 'Foto nicht gefunden') c.fail(`missing photo: ${t}`);
    } },
    // mock and real server: the first photo of the grid, with its preview (no assumption about the data)
    { label: 'detail-first', mockData: true, hash: '#/photos', schemes: ['light'], wait: 600, act: "document.querySelector('.photos-tile')?.click(), true",
      expect: async (page, c) => {
        await page.waitFor("location.hash.startsWith('#/photos/') && !!document.querySelector('#photos-focal')");
        await page.evaluate("(d => { d.open = true; return true; })(document.querySelector('#photos-preview'))");
        await page.waitFor("!document.querySelector('.photos-preview-img').hidden && document.querySelector('.photos-preview-img').naturalWidth > 0");
        const n = await page.evaluate("document.querySelectorAll('.photos-tag-entry input, [name=caption], [name=album], [name=takenOn], [name=enabled]').length");
        if (n !== 5) c.fail(`detail fields: ${n}`);
      } },
    // the upload limits are edited in one place (Einstellungen › Erweitert): the grid's hint links there
    { label: 'limits-link', hash: '#/photos', schemes: ['light'], expect: async (page, c) => {
      const href = await page.evaluate("document.querySelector('#photos-limits-link')?.getAttribute('href')");
      if (href !== '#/settings/advanced') c.fail(`limits link goes to ${href}`);
    } },
  ],

  /** Flows: edit and save, turn, tags, delete, leave guard, upload limits (in Einstellungen). Mock only (they change data). */
  async check(page, c) {
    if (!c.mock) return;
    // edit caption, tags and a person, save: the list shows the new caption
    await page.send('Page.navigate', { url: c.url('#/photos') });
    await page.waitFor(ready);
    await page.evaluate(`document.querySelector('.photos-tile[data-id="${FIRST}"]').click(), true`);
    await page.waitFor(`location.hash === '#/photos/${FIRST}' && document.body.dataset.ready === '1' && !!document.querySelector('[name=caption]')`);
    await page.evaluate(js(`() => {
      const cap = document.querySelector('[name=caption]');
      cap.value = '  Spaziergang   im Herbst ';
      cap.dispatchEvent(new Event('input', { bubbles: true }));
      const tag = document.querySelector('.photos-tag-entry input');
      tag.value = 'Fluss';
      tag.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
      document.querySelector('[name=persons][value=p3]').click();
      return true;
    }`));
    const changes = await page.evaluate("document.querySelector('.ui-savebar-text').textContent");
    if (changes !== '3 ungespeicherte Änderungen') c.fail(`save bar after three edits: ${changes}`);
    await page.evaluate("[...document.querySelectorAll('.ui-savebar .ui-btn')].find((b) => b.textContent === 'Speichern').click(), true");
    await page.waitFor("!document.querySelector('.ui-savebar').classList.contains('is-visible')");
    const saved = await page.evaluate("({ h1: document.querySelector('#ui-view h1').textContent, cap: document.querySelector('[name=caption]').value, tags: document.querySelector('[name=tags]').value })");
    if (saved.h1 !== 'Spaziergang im Herbst' || saved.cap !== 'Spaziergang im Herbst') c.fail(`after save: ${JSON.stringify(saved)}`);
    if (saved.tags !== 'wald,spaziergang,fluss') c.fail(`tags after save: ${saved.tags}`);

    // turn right: the picture's size swaps, the focal point turns, the change is saved at once
    const before = await page.evaluate("({ w: document.querySelector('.photos-focal-img').getAttribute('width'), h: document.querySelector('.photos-focal-img').getAttribute('height'), v: document.querySelector('#photos-focal').getAttribute('aria-valuetext') })");
    await page.evaluate("document.querySelector('#photos-turn-right').click(), true");
    await page.waitFor(`document.querySelector('.photos-focal-img').getAttribute('width') === '${before.h}'`);
    const after = await page.evaluate("({ v: document.querySelector('#photos-focal').getAttribute('aria-valuetext'), bar: document.querySelector('.ui-savebar').classList.contains('is-visible') })");
    if (after.v !== '60 % von links, 62 % von oben') c.fail(`focal after turning right: ${after.v} (before ${before.v})`);
    if (after.bar) c.fail('turning left the form dirty');

    // leave guard: a dirty form asks before Back; "Weiter bearbeiten" stays
    await page.evaluate(js(`() => {
      const cap = document.querySelector('[name=caption]');
      cap.value = 'Ungespeichert';
      cap.dispatchEvent(new Event('input', { bubbles: true }));
      return true;
    }`));
    await page.evaluate("history.back(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate("[...document.querySelectorAll('dialog.ui-sheet.is-alert[open] .ui-btn')].find((b) => b.textContent === 'Weiter bearbeiten').click(), true");
    await sleep(300);
    if ((await page.evaluate("document.querySelector('[name=caption]')?.value")) !== 'Ungespeichert') c.fail('the guard dropped the input');
    await page.evaluate("[...document.querySelectorAll('.ui-savebar .ui-btn')].find((b) => b.textContent === 'Verwerfen').click(), true");

    // delete in the danger zone: confirm, back to the grid with one photo less
    await page.evaluate("document.querySelector('.ui-danger-zone .ui-row').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    const title = await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert[open] h2').textContent");
    if (title !== '„Spaziergang im Herbst“ löschen?') c.fail(`delete dialog: ${title}`);
    await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert[open] .ui-btn.is-danger').click(), true");
    await page.waitFor("location.hash === '#/photos' && document.body.dataset.ready === '1' && !!document.querySelector('.photos-grid')");
    const n = await page.evaluate(tileCount);
    if (n !== 9) c.fail(`after delete ${n} photos, expected 9`);

    // keyboard: the focal point moves with the arrow keys
    await page.send('Page.navigate', { url: c.url('#/photos/00000000-0000-4000-8000-000000000002') });
    await page.waitFor(ready);
    await page.evaluate("document.querySelector('#photos-focal').focus(), true");
    await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: 'ArrowRight', code: 'ArrowRight', windowsVirtualKeyCode: 39 });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'ArrowRight', code: 'ArrowRight', windowsVirtualKeyCode: 39 });
    const v = await page.evaluate("document.querySelector('#photos-focal').getAttribute('aria-valuetext')");
    if (v !== '55 % von links, 50 % von oben') c.fail(`arrow key: ${v}`);
    await page.evaluate("[...document.querySelectorAll('.ui-savebar .ui-btn')].find((b) => b.textContent === 'Verwerfen').click(), true");

    // upload limits (sheet of Einstellungen › Erweitert): invalid input stays inline, a valid one is saved
    await page.send('Page.navigate', { url: c.url('#/settings/advanced') });
    await page.waitFor(ready);
    await page.waitFor("!!document.querySelector('#settings-photo-upload')");
    await page.evaluate("document.querySelector('#settings-photo-upload').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet[open] [name=maxUploadMb]')");
    const submitMb = (v) => page.evaluate(js(`() => {
      const mb = document.querySelector('dialog.ui-sheet[open] [name=maxUploadMb]');
      mb.value = ${JSON.stringify(v)};
      mb.dispatchEvent(new Event('input', { bubbles: true }));
      mb.form.requestSubmit();
      return true;
    }`));
    await submitMb('0');
    await page.waitFor("document.querySelector('dialog.ui-sheet[open] [name=maxUploadMb]')?.getAttribute('aria-invalid') === 'true'");
    await submitMb('12');
    await page.waitFor("!document.querySelector('dialog.ui-sheet[open]') && /12/.test(document.querySelector('#settings-photo-upload')?.textContent ?? '')");
  },
};
