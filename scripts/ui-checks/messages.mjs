// Browser check of the section "Nachrichten" (messages), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/messages/. API: scripts/ui-checks/README.md.

const titleOf = "document.querySelector('#ui-view h1')?.textContent ?? ''";
/** Waits until every list thumbnail and the editor preview are drawn (or failed). */
const imagesDone = "![...document.querySelectorAll('.messages-thumb')].some((x) => x.classList.contains('is-loading'))"
  + " && !document.querySelector('.messages-preview-frame[aria-busy]')";

export default {
  id: 'messages',
  pages: [
    { label: 'list', mockData: true, hash: '#/messages', full: true, expect: async (page, c) => {
      const h1 = await page.evaluate(titleOf);
      if (!h1.trim()) c.fail('no page title');
      await page.waitFor(imagesDone);
      const n = await page.evaluate("document.querySelectorAll('.messages-item').length");
      if (n < 1) c.fail('no messages in the list');
      const failed = await page.evaluate("document.querySelectorAll('.messages-thumb.is-failed').length");
      if (failed) c.fail(`${failed} thumbnails failed`);
      const sub = await page.evaluate("document.querySelector('.messages-sub')?.textContent ?? ''");
      if (!sub.trim()) c.fail('no schedule summary');
    } },
    { label: 'list-en', hash: '#/messages', query: 'lang=en', mockOnly: true, viewports: ['pixel-6a', 'desktop'], expect: async (page, c) => {
      await page.waitFor(imagesDone);
      const sub = await page.evaluate("[...document.querySelectorAll('.messages-sub')].map((x) => x.textContent).join('|')");
      if (!/always|Fri, Sat/.test(sub)) c.fail(`English summary: ${sub}`);
    } },
    { label: 'empty', hash: '#/messages', query: 'fresh=1', mockOnly: true, expect: async (page, c) => {
      const empty = await page.evaluate("!!document.querySelector('.ui-empty')");
      if (!empty) c.fail('no empty state');
    } },
    { label: 'error', hash: '#/messages', query: 'fail=503', mockOnly: true, schemes: ['light'], expect: async (page, c) => {
      const err = await page.evaluate("!!document.querySelector('.ui-error-state')");
      if (!err) c.fail('no error state');
    } },
    { label: 'detail', hash: '#/messages/m5', mockOnly: true, full: true, expect: async (page, c) => {
      await page.waitFor(imagesDone);
      const title = await page.evaluate(titleOf);
      if (title !== 'Gute Nacht') c.fail(`title ${title}`);
      const end = await page.evaluate("document.querySelector('input[name=\"end\"]')?.value");
      if (end !== '24:00') c.fail(`end ${end}`);
      const img = await page.evaluate("!document.querySelector('.messages-preview-img')?.hidden");
      if (!img) c.fail('no preview image');
      const small = await page.evaluate("[...document.querySelectorAll('.rt-toolbar button')].filter((b) => { const r = b.getBoundingClientRect(); return r.width < 44 || r.height < 44; }).length");
      if (small) c.fail(`${small} toolbar buttons smaller than 44 px`);
    } },
    { label: 'new', hash: '#/messages/new', expect: async (page, c) => {
      const title = await page.evaluate(titleOf);
      if (!/Neue Nachricht|New message/.test(title)) c.fail(`title ${title}`);
    } },
    { label: 'detail-dirty', hash: '#/messages/m1', mockOnly: true, viewports: ['pixel-6a', 'desktop'],
      act: "(() => { const i = document.querySelector('input[name=\"title\"]'); i.value = 'Guten Morgen, ihr Lieben'; i.dispatchEvent(new Event('input', { bubbles: true })); return true; })()",
      expect: async (page, c) => {
        const bar = await page.evaluate("document.querySelector('.ui-savebar')?.classList.contains('is-visible')");
        if (!bar) c.fail('save bar not visible');
      } },
    { label: 'detail-en', hash: '#/messages/m4', query: 'lang=en', mockOnly: true, viewports: ['iphone-17-pro-max', 'desktop'], expect: async (page, c) => {
      await page.waitFor(imagesDone);
      const summary = await page.evaluate("document.querySelector('.messages-summary')?.textContent ?? ''");
      if (!/^Shown: /.test(summary)) c.fail(`summary ${summary}`);
    } },
    { label: 'warning', hash: '#/messages/new', schemes: ['light'], viewports: ['pixel-6a'],
      act: "(() => { const a = document.querySelector('.rt-area'); a.focus(); document.execCommand('insertText', false, 'Party 🎉'); return true; })()",
      wait: 900,
      expect: async (page, c) => {
        await page.waitFor("!!document.querySelector('.messages-warning')");
        const text = await page.evaluate("document.querySelector('.messages-warning')?.textContent ?? ''");
        if (!text.includes('🎉')) c.fail(`warning ${text}`);
      } },
  ],

  // the main flows end to end (mock or a real server): create with validation, toggle in the list, edit, delete
  async check(page, c) {
    if (c.vp.name !== 'pixel-6a') return;
    const ready = 'document.readyState === "complete" && document.body.dataset.ready === "1"';
    const open = async (hash) => {
      await page.send('Page.navigate', { url: c.url(hash) });
      await page.waitFor(ready);
    };
    const title = `Check ${Date.now()}`;
    const saveBtn = "document.querySelector('.ui-savebar.is-visible .ui-btn.is-primary')";
    // 1. new message: saving without text is refused inline, with text it is created and the list shows it
    await open('#/messages/new');
    await page.waitFor("!!document.querySelector('.rt-area')");
    await page.evaluate(`(() => { const i = document.querySelector('input[name="title"]'); i.value = ${JSON.stringify(title)}; i.dispatchEvent(new Event('input', { bubbles: true })); return true; })()`);
    await page.waitFor(`!!${saveBtn}`);
    await page.evaluate(`${saveBtn}.click(), true`);
    await page.waitFor("document.querySelector('.rt-area')?.getAttribute('aria-invalid') === 'true'");
    await page.evaluate("(() => { const a = document.querySelector('.rt-area'); a.focus(); document.execCommand('insertText', false, 'Hallo aus dem Check'); return true; })()");
    await page.evaluate("(() => { const e = document.querySelector('input[name=\"end\"]'); document.querySelector('input[name=\"scheduled\"]').click(); const s = document.querySelector('input[name=\"start\"]'); s.value = '20'; s.dispatchEvent(new Event('input', { bubbles: true })); s.dispatchEvent(new Event('blur')); e.value = '24'; e.dispatchEvent(new Event('input', { bubbles: true })); e.dispatchEvent(new Event('blur')); return true; })()");
    await page.waitFor(`!!${saveBtn}`);
    await page.evaluate(`${saveBtn}.click(), true`);
    await page.waitFor("location.hash === '#/messages' && !!document.querySelector('.messages-item')", 10000);
    const row = `[...document.querySelectorAll('.messages-item')].find((li) => li.querySelector('.messages-title').textContent === ${JSON.stringify(title)})`;
    await page.waitFor(`!!${row}`);
    const sub = await page.evaluate(`${row}.querySelector('.messages-sub').textContent`);
    if (!sub.includes('20:00–24:00')) c.fail(`created schedule summary: ${sub}`);
    // 2. the switch in the list saves at once
    await page.evaluate(`${row}.querySelector('input[role="switch"]').click(), true`);
    await page.waitFor(`${row}.classList.contains('is-off')`);
    // 3. edit: open, change the title, save; the app bar shows the new title
    await page.evaluate(`${row}.querySelector('.messages-link').click(), true`);
    await page.waitFor(`document.querySelector('#ui-view h1')?.textContent === ${JSON.stringify(title)}`);
    await page.evaluate(`(() => { const i = document.querySelector('input[name="title"]'); i.value = ${JSON.stringify(`${title} B`)}; i.dispatchEvent(new Event('input', { bubbles: true })); return true; })()`);
    await page.waitFor(`!!${saveBtn}`);
    await page.evaluate(`${saveBtn}.click(), true`);
    await page.waitFor(`document.querySelector('#ui-view h1')?.textContent === ${JSON.stringify(`${title} B`)} && !document.querySelector('.ui-savebar.is-visible')`);
    // 4. delete through the danger zone and its confirm dialog
    await page.evaluate("document.querySelector('.ui-danger-zone button').click(), true");
    await page.waitFor("!!document.querySelector('dialog.ui-sheet.is-alert[open]')");
    await page.evaluate("document.querySelector('dialog.ui-sheet.is-alert .ui-btn.is-danger').click(), true");
    await page.waitFor("location.hash === '#/messages' && !!document.querySelector('#ui-view h1')", 10000);
    await page.waitFor("!document.querySelector('.ui-skeleton')");
    const left = await page.evaluate(`!!${row.replace(JSON.stringify(title), JSON.stringify(`${title} B`))}`);
    if (left) c.fail('the deleted message is still listed');
  },
};
