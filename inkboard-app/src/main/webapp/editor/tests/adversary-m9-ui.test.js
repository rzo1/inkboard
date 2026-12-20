// M9 final adversarial review (web app, editor, i18n, docs): failing tests for the defects found.
// All findings of this review are MINOR; they are fixed and the tests run unconditionally.
// Tests that read files outside the webapp (scripts, compose, THIRD_PARTY.md, kindle/README.md) are skipped in the browser (not served).
import { ok, skip } from './assert.js';

/** A file relative to the repository root (the webapp is inkboard-app/src/main/webapp/). */
async function repoFile(ctx, rel) {
  if (ctx.env !== 'node') skip('repository files are not served to the browser');
  return ctx.readText('../../../../' + rel);
}

export const tests = {
  async 'MINOR docker-compose.yml points to the backup where the web app has it (Settings, not Status)'(ctx) {
    const compose = await repoFile(ctx, 'docker-compose.yml');
    ok(!compose.includes('Status > Backup'), 'docker-compose.yml says "Status > Backup"; the backup moved to Settings');
  },

  async 'MINOR THIRD_PARTY.md bundled-assets table is one table (no blank line between its rows)'(ctx) {
    const text = await repoFile(ctx, 'THIRD_PARTY.md');
    ok(!/\|\n\n\| TeX hyphenation/.test(text), 'a blank line splits the table: the hyphenation rows render as plain text');
  },

  async 'MINOR THIRD_PARTY.md lists the CLDR windowsZones data shipped in the calendar module'(ctx) {
    const text = await repoFile(ctx, 'THIRD_PARTY.md');
    ok(/CLDR|windows-zones/.test(text), 'windows-zones.txt (Unicode CLDR windowsZones.xml) is not listed');
  },

  async 'MINOR kindle/README.md install step 5 states the 60 s first-cycle abort window, not 10-15 s'(ctx) {
    const text = await repoFile(ctx, 'kindle/README.md');
    ok(!text.includes('suspends 10-15 s later'), 'step 5 says "suspends 10-15 s later"; env.sh sets ABORT_WINDOW_LONG=60 for the first cycle');
  },

  async 'MINOR the shared browser harness emulates the Pixel 6a as Android (not desktop Chrome with touch = iPad)'(ctx) {
    // scripts/lib/browser.mjs drives browser-check-status/transit and gallery-pwa (the final PWA screenshots).
    // Without a user agent, desktop Chrome with touch emulation is "Macintosh + maxTouchPoints > 1", which
    // pwa/install.js classifies as iPadOS: the "pixel-6a" screenshots show the iOS "Teilen" hint.
    const text = await repoFile(ctx, 'scripts/lib/browser.mjs');
    const pixelLine = text.split('\n').find((l) => l.includes("name: 'pixel-6a'")) || '';
    ok(/Android/.test(pixelLine) || /setUserAgentOverride/.test(text), 'pixel-6a viewport has no Android user agent');
  },

  async 'MINOR person badge in config forms carries the person gray tone (CSS custom property is really set)'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { personBadge } = await import('../../lib/forms.js');
    const badge = personBadge({ shortLabel: 'AN', marker: { tone: 3, style: 'solid' } });
    // lib/dom.js h() does Object.assign(el.style, {'--badge-bg': …}): custom properties need setProperty(), so the
    // badge renders with an undefined var(--badge-bg) (no tone) in the editor's person fields
    ok(badge.style.getPropertyValue('--badge-bg') !== '', '--badge-bg is not set on the badge');
  },

  async 'MINOR one web app manifest (id "/"): the admin UI and the layout editor link the same document'(ctx) {
    // was: two manifests with the same id describing different apps; now there is only /manifest.webmanifest
    const root = JSON.parse(await ctx.readText('manifest.webmanifest'));
    ok(root.id === '/', 'id /');
    for (const page of ['index.html', 'editor/index.html']) {
      const html = await ctx.readText(page);
      const links = [...html.matchAll(/<link rel="manifest" href="([^"]+)"/g)].map((m) => m[1]);
      ok(links.length === 1, `${page}: one manifest link`);
      ok(new URL(links[0], `http://x/${page}`).pathname === '/manifest.webmanifest', `${page} links /manifest.webmanifest, not ${links[0]}`);
    }
  },
};
