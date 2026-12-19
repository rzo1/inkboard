// Browser check of the section "Layout-Editor" (editor), run by scripts/browser-check-ui.mjs at Pixel 6a, iPhone 17 Pro Max
// and desktop. Every page is opened in mock mode (or against a server with --base), audited (console errors, CSP,
// missing i18n keys, contrast, labels, 44 px targets, overflow, safe areas) and screenshotted (light and dark) into
// target/ui-shots/editor/. API: scripts/ui-checks/README.md.

export default {
  id: 'editor',
  pages: [
    { label: 'index', hash: '#/editor', expect: async (page, c) => {
      const h1 = await page.evaluate("document.querySelector('#ui-view h1')?.textContent ?? ''");
      if (!h1.trim()) c.fail('no page title');
    } },
  ],
};
