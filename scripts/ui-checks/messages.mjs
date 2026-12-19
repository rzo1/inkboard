// Browser check of the section "Nachrichten" (messages), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/messages/. API: scripts/ui-checks/README.md.

export default {
  id: 'messages',
  pages: [
    { label: 'index', hash: '#/messages', expect: async (page, c) => {
      const h1 = await page.evaluate("document.querySelector('#ui-view h1')?.textContent ?? ''");
      if (!h1.trim()) c.fail('no page title');
    } },
  ],
};
