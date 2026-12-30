// Headless check of the admin UI (served at /) at Pixel 6a, iPhone 17 Pro Max and desktop, light and dark.
//
//   scripts/browser-check-ui.sh [--only shell,meals] [--no-shots] [--base http://localhost:8080 --password …]
//
// Without --base the script serves inkboard-app/src/main/webapp itself (own loopback port, the server's CSP read from
// SecurityHeadersFilter.java) and runs the UI on its mock backend (?mock=1): no TomEE, no database, no network,
// synthetic data at a fixed clock (Sat 19.12.2026 07:42). With --base it checks a running server (the session from
// the password; pages marked mockOnly are skipped, pages marked mockData are audited without their act/expect).
//
// Check modules are auto-discovered: every scripts/ui-checks/<id>.mjs exports
//   default { id, pages: [{ label, hash, query?, act?, wait?, expect?, mockOnly?, mockData?, allowConsole?, schemes? }], check? }
// (see scripts/ui-checks/README.md). Per page the runner opens a fresh document, waits for body[data-ready="1"], runs
// `act` (in-page expression) and `expect(page, c)`, and then checks: console errors and uncaught exceptions, CSP
// violations, missing i18n keys, horizontal overflow, safe areas (app bar, tab bar, large title), Bootstrap's default
// blue anywhere, WCAG audit (contrast, accessible names, 44 px targets, duplicate ids, img alt). Screenshots go to
// target/ui-shots/<id>/<viewport>-<scheme>-<label>.png, the full report to target/ui-shots/report.json.
// Finally the browser test pages run once per viewport (DOM tests included): ui/tests/index.html (core + sections) and
// editor/tests.html (layout editor, lib/, pwa/, messages/ suites). Plus: the old address /ui/ redirects to / with its
// query and hash, and old deep links (#/targets, #/status) land on their new routes.
import { createServer } from 'node:http';
import { readFile, readdir, stat, writeFile, mkdir } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { runViewports, HOST, sleep } from './lib/browser.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const WEBAPP = path.join(ROOT, 'inkboard-app/src/main/webapp');
const OUT = path.join(ROOT, 'target/ui-shots');
const CHECKS = path.join(ROOT, 'scripts/ui-checks');

const args = process.argv.slice(2);
const arg = (name) => {
  const i = args.indexOf(name);
  return i >= 0 ? args[i + 1] : undefined;
};
const ONLY = arg('--only')?.split(',').map((s) => s.trim()).filter(Boolean);
const SHOTS = !args.includes('--no-shots');
const BASE_ARG = arg('--base');
const PASSWORD = arg('--password') ?? process.env.INKBOARD_PASSWORD;
const MOCK = !BASE_ARG;

// ------------------------------------------------------------------ CSP from the server source
async function serverCsp() {
  const java = await readFile(path.join(ROOT, 'inkboard-core/src/main/java/dev/inkboard/core/web/SecurityHeadersFilter.java'), 'utf8');
  const m = java.match(/CONTENT_SECURITY_POLICY\s*=\s*((?:"[^"]*"\s*\+?\s*)+);/);
  if (!m) throw new Error('CSP not found in SecurityHeadersFilter.java');
  return [...m[1].matchAll(/"([^"]*)"/g)].map((x) => x[1]).join('');
}

// ------------------------------------------------------------------ static server (mock mode)
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png', '.jpg': 'image/jpeg',
  '.webmanifest': 'application/manifest+json', '.txt': 'text/plain; charset=utf-8', '.woff2': 'font/woff2' };
function startServer(csp) {
  const server = createServer(async (req, res) => {
    try {
      const url = new URL(req.url, 'http://x');
      let p = decodeURIComponent(url.pathname);
      if (p.endsWith('/')) p += 'index.html';
      const file = path.join(WEBAPP, path.normalize(p).replace(/^(\.\.[/\\])+/, ''));
      if (!file.startsWith(WEBAPP) || !existsSync(file) || (await stat(file)).isDirectory()) {
        res.writeHead(404, { 'Content-Security-Policy': csp, 'Content-Type': 'text/plain' });
        res.end('not found');
        return;
      }
      // the editor's DOM tests (editor/tests.html, dev-only) load editor/index.html into a same-origin iframe; the
      // server's "frame-ancestors 'none'" would block that, so only an HTML document requested by that test page
      // (Referer; Chrome sends no Sec-Fetch-* headers to a non-trustworthy http:// host) gets 'self'. No page of the
      // app is framed by the checks, so their audit runs with the server's exact CSP.
      const framed = path.extname(file) === '.html' && /\/editor\/tests\.html(?:[?#]|$)/.test(String(req.headers.referer ?? ''));
      res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] ?? 'application/octet-stream', 'Cache-Control': 'no-cache',
        'Content-Security-Policy': framed ? csp.replace("frame-ancestors 'none'", "frame-ancestors 'self'") : csp, 'X-Content-Type-Options': 'nosniff' });
      res.end(await readFile(file));
    } catch (e) {
      res.writeHead(500);
      res.end(String(e));
    }
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server)));
}

// ------------------------------------------------------------------ in-page probes
/** Installed before any page script: collects errors, console errors/warnings and CSP violations per document. */
const HOOK = `(() => {
  const log = (window.__uiProblems = []);
  const push = (kind, text) => log.push({ kind, text: String(text).slice(0, 300) });
  addEventListener('error', (e) => push('exception', e.message || e.error), true);
  addEventListener('unhandledrejection', (e) => push('rejection', e.reason && (e.reason.stack || e.reason.message) || e.reason));
  document.addEventListener('securitypolicyviolation', (e) => push('csp', e.violatedDirective + ' ' + e.blockedURI + ' ' + (e.sourceFile || '') + ':' + e.lineNumber));
  for (const level of ['error', 'warn']) {
    const orig = console[level].bind(console);
    console[level] = (...a) => { push('console.' + level, a.map((x) => (x && x.stack) || (typeof x === 'object' ? JSON.stringify(x) : x)).join(' ')); orig(...a); };
  }
})();`;

const AUDIT = `(() => {
  const vis = (el) => { const r = el.getBoundingClientRect(); const s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' && !el.closest('[hidden],[inert],dialog:not([open])'); };
  const desc = (el) => (el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (el.className && typeof el.className === 'string' ? '.' + el.className.trim().split(/\\s+/).slice(0, 2).join('.') : '') + ' "' + (el.getAttribute('aria-label') || el.textContent || el.value || '').trim().replace(/\\s+/g, ' ').slice(0, 40) + '"');
  const name = (el) => {
    if (el.getAttribute('aria-label')) return el.getAttribute('aria-label');
    const lb = el.getAttribute('aria-labelledby');
    if (lb) return lb.split(' ').map((id) => document.getElementById(id)?.textContent ?? '').join(' ').trim();
    if (el.labels && el.labels.length) return [...el.labels].map((l) => l.textContent).join(' ').trim();
    const wrap = el.closest('label'); if (wrap) return wrap.textContent.trim();
    if (['BUTTON', 'A', 'SUMMARY'].includes(el.tagName) || el.getAttribute('role')) return (el.textContent || '').trim() || el.getAttribute('title') || '';
    return el.getAttribute('title') || '';
  };
  // modal open: only the dialog is reachable
  const scope = document.querySelector('dialog[open]') || document;
  const interactive = [...scope.querySelectorAll('a[href], button, input:not([type=hidden]), select, textarea, summary, [role=tab], [tabindex="0"]')];
  const out = { small: [], unlabeled: [], contrast: [], noAlt: [], dupIds: [], controls: 0 };
  for (const el of interactive) {
    if (el.matches('.ui-skip') && !el.matches(':focus')) continue;
    if (el.closest('.visually-hidden, .ui-vh') || el.matches('.visually-hidden, .ui-vh')) {
      // visually hidden native inputs (segmented control) are operated through their visible label
      const host = el.id ? document.querySelector('label[for="' + CSS.escape(el.id) + '"]') : el.closest('label');
      if (!host || !vis(host)) continue;
      const r = host.getBoundingClientRect();
      if (r.height < 43.5 || r.width < 43.5) out.small.push(desc(host) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height));
      if (!name(el)) out.unlabeled.push(desc(el));
      continue;
    }
    if (!vis(el)) continue;
    out.controls++;
    if (!name(el)) out.unlabeled.push(desc(el));
    const r = el.getBoundingClientRect();
    // inline links in running text are exempt (WCAG 2.5.8); so are controls inside a larger labelled row
    const inline = el.tagName === 'A' && getComputedStyle(el).display === 'inline' && el.parentElement.closest('p, li, .ui-group-foot, .ui-hint');
    const host = el.closest('label.ui-row, .ui-checkrow');
    const hr = host && host !== el ? host.getBoundingClientRect() : null;
    if (!inline && (r.height < 43.5 || r.width < 43.5) && !(hr && hr.height >= 43.5 && hr.width >= 43.5)) out.small.push(desc(el) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height));
  }
  for (const img of document.querySelectorAll('img')) if (vis(img) && !img.hasAttribute('alt')) out.noAlt.push(img.src.slice(0, 60));
  const ids = new Map(); for (const el of document.querySelectorAll('[id]')) ids.set(el.id, (ids.get(el.id) || 0) + 1);
  out.dupIds = [...ids].filter(([, n]) => n > 1).map(([id]) => id);
  const parse = (c) => { const m = c.match(/rgba?\\(([^)]+)\\)/); if (!m) return null; const p = m[1].split(/[ ,\\/]+/).filter(Boolean).map(Number); return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 }; };
  const lum = ({ r, g, b }) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
  const blend = (top, bot) => ({ r: top.r * top.a + bot.r * (1 - top.a), g: top.g * top.a + bot.g * (1 - top.a), b: top.b * top.a + bot.b * (1 - top.a), a: 1 });
  const pageBg = parse(getComputedStyle(document.body).backgroundColor) || { r: 255, g: 255, b: 255, a: 1 };
  const bgOf = (el) => { const layers = []; for (let e = el; e; e = e.parentElement) { const s = getComputedStyle(e);
      if (s.backgroundImage !== 'none' && !e.matches('.ui-person, .ui-select, .ui-skeleton-row')) return null;
      const c = parse(s.backgroundColor); if (c && c.a > 0) { layers.push(c); if (c.a >= 1) break; } }
    let base = pageBg.a >= 1 ? pageBg : { r: 255, g: 255, b: 255, a: 1 };
    for (const l of layers.reverse()) base = blend(l, base); return base; };
  const seen = new Set();
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  for (let n = walker.nextNode(); n; n = walker.nextNode()) {
    if (!n.textContent.trim()) continue;
    const el = n.parentElement; if (!el || !vis(el) || el.closest('svg, .visually-hidden, .ui-vh, [aria-hidden=true], .ui-person')) continue;
    const s = getComputedStyle(el); if (parseFloat(s.opacity) < 0.99) continue;
    let anc = el.parentElement, faded = false; while (anc) { if (parseFloat(getComputedStyle(anc).opacity) < 0.99) { faded = true; break; } anc = anc.parentElement; }
    if (faded) continue;
    let fg = parse(s.color); const bg = bgOf(el); if (!fg || !bg) continue;
    if (fg.a < 1) fg = blend(fg, bg);
    const L1 = lum(fg), L2 = lum(bg); const ratio = (Math.max(L1, L2) + 0.05) / (Math.min(L1, L2) + 0.05);
    const size = parseFloat(s.fontSize); const bold = Number(s.fontWeight) >= 700; const large = size >= 24 || (bold && size >= 18.66);
    const disabled = el.closest(':disabled, [aria-disabled=true]');
    if (!disabled && ratio < (large ? 3 : 4.5)) { const k = desc(el) + ' ' + ratio.toFixed(2); if (!seen.has(k)) { seen.add(k); out.contrast.push(k); } }
  }
  return out;
})()`;

/** Bootstrap's default blue (#0d6efd, its focus/hover/dark variants) must not appear anywhere (Calm theme). */
const BLUE_PROBE = `(() => {
  const blues = ['13, 110, 253', '134, 183, 254', '10, 88, 202', '11, 94, 215', '110, 168, 254', '158, 197, 254', '207, 226, 255'];
  const props = ['color', 'background-color', 'border-top-color', 'border-bottom-color', 'outline-color', 'box-shadow', 'accent-color', 'caret-color'];
  const hits = [];
  for (const el of document.querySelectorAll('body *')) {
    if (el.closest('svg')) continue;
    const s = getComputedStyle(el);
    for (const p of props) { const v = s.getPropertyValue(p); if (blues.some((b) => v.includes(b))) { hits.push(el.tagName.toLowerCase() + (el.className && typeof el.className === 'string' ? '.' + el.className.split(' ')[0] : '') + ' ' + p + ' ' + v); break; } }
    if (hits.length > 10) break;
  }
  return hits;
})()`;

const SAFE_PROBE = `(() => {
  const probe = document.createElement('div');
  probe.style.setProperty('position', 'absolute');
  probe.style.setProperty('visibility', 'hidden');
  probe.style.setProperty('padding-top', 'env(safe-area-inset-top, 0px)');
  probe.style.setProperty('padding-bottom', 'env(safe-area-inset-bottom, 0px)');
  document.body.append(probe);
  const cs = getComputedStyle(probe);
  const top = parseFloat(cs.paddingTop) || 0, bottom = parseFloat(cs.paddingBottom) || 0;
  probe.remove();
  const out = { top, bottom, problems: [] };
  const vis = (el) => el && getComputedStyle(el).display !== 'none' && !el.closest('[hidden]') && el.getBoundingClientRect().height > 0;
  const bar = document.querySelector('#ui-appbar');
  if (vis(bar)) {
    const row = bar.querySelector('.ui-appbar-row');
    if (vis(row) && getComputedStyle(row).visibility !== 'hidden' && row.getBoundingClientRect().top < top - 0.5) out.problems.push('app bar row inside the top safe area');
  }
  const h1 = document.querySelector('#ui-view h1');
  if (vis(h1) && scrollY === 0 && h1.getBoundingClientRect().top < top - 0.5) out.problems.push('large title inside the top safe area');
  const tabs = document.querySelector('#ui-tabbar');
  if (vis(tabs)) {
    const last = tabs.querySelector('.ui-tab');
    if (last && last.getBoundingClientRect().bottom > innerHeight - bottom + 0.5) out.problems.push('tab bar items inside the bottom safe area');
  }
  const auth = document.querySelector('#ui-auth:not([hidden]) .ui-auth-card');
  if (vis(auth) && auth.getBoundingClientRect().top < top - 0.5) out.problems.push('login card inside the top safe area');
  out.overflowX = document.documentElement.scrollWidth > innerWidth + 1;
  return out;
})()`;

// ------------------------------------------------------------------ modules
async function loadModules() {
  const files = (await readdir(CHECKS)).filter((f) => f.endsWith('.mjs')).sort((a, b) => (a === 'shell.mjs' ? -1 : b === 'shell.mjs' ? 1 : a.localeCompare(b)));
  const mods = [];
  for (const f of files) {
    const mod = (await import(pathToFileURL(path.join(CHECKS, f)).href)).default;
    if (!mod || !mod.id || !Array.isArray(mod.pages)) throw new Error(`scripts/ui-checks/${f}: default export { id, pages } expected`);
    if (`${mod.id}.mjs` !== f) throw new Error(`scripts/ui-checks/${f}: id '${mod.id}' must match the file name`);
    if (!ONLY || ONLY.includes(mod.id)) mods.push(mod);
  }
  return mods;
}

// ------------------------------------------------------------------ main
const csp = await serverCsp();
const modules = await loadModules();
let server = null;
let base;
if (MOCK) {
  server = await startServer(csp);
  base = `http://${HOST}:${server.address().port}`;
} else {
  base = `http://${HOST}:${new URL(BASE_ARG).port || '80'}`;
  if (!PASSWORD) {
    console.error('--base needs --password (or INKBOARD_PASSWORD)');
    process.exit(2);
  }
}
await mkdir(OUT, { recursive: true });
const report = { mode: MOCK ? 'mock' : 'server', csp, pages: [], tests: {} };
let counter = 0;

const failed = await runViewports(OUT, async (page, vp) => {
  await page.send('Page.addScriptToEvaluateOnNewDocument', { source: HOOK });
  await page.send('Network.setCacheDisabled', { cacheDisabled: true }).catch(() => {});
  // the page behaves as focused even when its window is not the browser's active one (three viewports, one browser):
  // otherwise el.focus()/el.blur() fire no focus events and fields that normalize on blur (time fields) do nothing
  await page.send('Emulation.setFocusEmulationEnabled', { enabled: true }).catch(() => {});
  if (!MOCK) await page.login(base, PASSWORD);

  for (const mod of modules) {
    for (const spec of mod.pages) {
      if (spec.mockOnly && !MOCK) continue;
      if (spec.viewports && !spec.viewports.includes(vp.name)) continue;
      for (const scheme of spec.schemes ?? ['light', 'dark']) {
        const where = `${mod.id}/${spec.label}/${scheme}`;
        const fail = (msg) => page.errors.push(`${where}: ${msg}`);
        await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
        const query = new URLSearchParams(spec.query ?? '');
        if (MOCK) query.set('mock', '1');
        // a new document per page (the mock keeps its state in memory). On a slow CI runner the load itself rarely
        // stalls (seen twice for editor/index on GitHub runners, never locally): the load gets one second attempt,
        // the checks below never do.
        const load = async () => {
          const stamp = String(++counter);
          query.set('_', stamp);
          await page.send('Page.navigate', { url: `${base}/?${query}${spec.hash ?? ''}` });
          // right after Page.navigate the previous document (complete, ready) may still answer: wait for the new one
          await page.waitFor(`new URLSearchParams(location.search).get('_') === '${stamp}' && document.readyState === "complete" && document.body.dataset.ready === "1"`, spec.timeout ?? 15000);
        };
        try {
          try {
            await load();
          } catch (e) {
            if (!/^timeout waiting for/.test(e.message)) throw e;
            console.log(`   ${vp.name} ${where}: load timed out, second attempt`);
            await load();
          }
          await sleep(150);
          // mockData: the page's act/expect need the mock's synthetic data set or its fixed clock; against a real
          // server the page is still opened and audited (console, CSP, i18n, overflow, safe areas, contrast, ...)
          const dataless = spec.mockData && !MOCK;
          if (spec.act && !dataless) {
            await page.evaluate(spec.act);
            await page.waitFor('document.body.dataset.ready === "1"');
            await sleep(spec.wait ?? 450);
          }
          const c = { fail, vp, scheme, base, mock: MOCK };
          if (spec.expect && !dataless) await spec.expect(page, c);
          const problems = await page.evaluate('window.__uiProblems || []');
          const allow = (spec.allowConsole ?? []).map((r) => new RegExp(r));
          for (const p of problems) {
            if (p.kind === 'csp') fail(`CSP violation: ${p.text}`);
            else if (!allow.some((r) => r.test(p.text))) fail(`${p.kind}: ${p.text.split('\n')[0]}`);
          }
          const missing = await page.evaluate('(window.__inkboardUi && window.__inkboardUi.missingKeys) || []');
          if (missing.length) fail(`missing i18n keys: ${missing.join(', ')}`);
          const safe = await page.evaluate(SAFE_PROBE);
          safe.problems.forEach(fail);
          if (safe.overflowX) fail('horizontal overflow');
          const blue = await page.evaluate(BLUE_PROBE);
          if (blue.length) fail(`Bootstrap blue: ${blue.slice(0, 3).join(' | ')}`);
          const audit = await page.evaluate(AUDIT);
          for (const x of audit.small) fail(`target < 44 px: ${x}`);
          for (const x of audit.unlabeled) fail(`no accessible name: ${x}`);
          for (const x of audit.contrast) fail(`contrast: ${x}`);
          for (const x of audit.noAlt) fail(`img without alt: ${x}`);
          for (const x of audit.dupIds) fail(`duplicate id: ${x}`);
          report.pages.push({ viewport: vp.name, module: mod.id, label: spec.label, scheme, controls: audit.controls, safe: { top: safe.top, bottom: safe.bottom } });
          if (SHOTS) {
            await page.shot(`${scheme}-${spec.label}`, { dir: path.join(OUT, mod.id), viewportOnly: true });
            if (spec.full) {
              // a stitched full-page capture would paint the fixed bars once in the middle: hide them for this file
              await page.evaluate("document.querySelectorAll('#ui-tabbar, #ui-appbar, .ui-savebar').forEach((e) => e.style.setProperty('visibility', 'hidden')), true");
              await page.shot(`${scheme}-${spec.label}-full`, { dir: path.join(OUT, mod.id) });
              await page.evaluate("document.querySelectorAll('#ui-tabbar, #ui-appbar, .ui-savebar').forEach((e) => e.style.removeProperty('visibility')), true");
            }
          }
        } catch (e) {
          fail(String(e.message ?? e).split('\n')[0]);
          if (SHOTS) await page.shot(`${scheme}-${spec.label}-error`, { dir: path.join(OUT, mod.id), viewportOnly: true }).catch(() => {});
        }
      }
    }
    if (mod.check) {
      try {
        await mod.check(page, { fail: (m) => page.errors.push(`${mod.id}/check: ${m}`), vp, base, mock: MOCK, url: (hash, q = '') => `${base}/?${MOCK ? 'mock=1&' : ''}${q}&_=${++counter}${hash}` });
      } catch (e) {
        page.errors.push(`${mod.id}/check: ${String(e.message ?? e).split('\n')[0]}`);
      }
    }
  }

  // the switch-over from the old admin app: /ui/ redirects to /, old deep links reach the new routes
  if (!ONLY || ONLY.includes('redirects')) {
    const cases = [
      [`/ui/?${MOCK ? 'mock=1&' : ''}_=${++counter}#/meals`, '/', '#/meals'],
      [`/?${MOCK ? 'mock=1&' : ''}_=${++counter}#/targets`, '/', '#/devices'],
      [`/?${MOCK ? 'mock=1&' : ''}_=${++counter}#/status`, '/', '#/settings/sources'],
      [`/?${MOCK ? 'mock=1&' : ''}_=${++counter}#/calendars`, '/', '#/calendar'],
    ];
    for (const [from, pathname, hash] of cases) {
      await page.send('Page.navigate', { url: `${base}${from}` });
      try {
        await page.waitFor(`location.pathname === ${JSON.stringify(pathname)} && location.hash === ${JSON.stringify(hash)} && document.body.dataset.ready === '1'`, 15000);
        if (MOCK && !(await page.evaluate("location.search.includes('mock=1')"))) page.errors.push(`redirects: ${from} dropped ?mock=1`);
      } catch {
        const at = await page.evaluate('location.pathname + location.search + location.hash').catch(() => '?');
        page.errors.push(`redirects: ${from} should reach ${pathname}${hash}, is at ${at}`);
      }
    }
  }

  // the layout editor's browser test page (lib/, pwa/, messages/ and editor suites; was browser-check-frontend step 1)
  if (MOCK && (!ONLY || ONLY.includes('tests'))) {
    await page.send('Page.navigate', { url: `${base}/editor/tests.html?_=${++counter}` });
    try {
      await page.waitFor('window.__testResults !== undefined', 60000);
      const r = await page.evaluate('window.__testResults');
      report.tests[`editor-${vp.name}`] = r;
      if (r.failed) r.failures.forEach((f) => page.errors.push(`editor/tests: ${typeof f === 'string' ? f : `${f.name}: ${String(f.error).split('\n')[0]}`}`));
      if (r.secureContext) page.errors.push('editor/tests: expected a non-secure context (plain HTTP)');
      console.log(`   editor/tests ${vp.name}: ${r.passed} passed, ${r.failed} failed, ${r.skipped} skipped`);
    } catch (e) {
      const state = await page.evaluate("({ summary: (document.getElementById('summary')?.textContent ?? '') + ' at ' + (document.body.dataset.running ?? '?'), problems: (window.__uiProblems || []).slice(0, 5).map((p) => p.kind + ': ' + String(p.text).split('\\n')[0]) })").catch(() => ({}));
      page.errors.push(`editor/tests: ${e.message} (${state.summary ?? '?'}; ${(state.problems ?? []).join(' | ') || 'no console problems'})`);
    }
    const editorProblems = (await page.evaluate('window.__uiProblems || []').catch(() => [])).filter((p) => p.kind === 'csp' || p.kind === 'exception');
    editorProblems.forEach((p) => page.errors.push(`editor/tests ${p.kind}: ${String(p.text).split('\n')[0]}`));
  }

  // the browser test page (core + section suites, DOM tests included)
  if (MOCK && (!ONLY || ONLY.includes('tests'))) {
    await page.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: 'light' }] });
    await page.send('Page.navigate', { url: `${base}/ui/tests/index.html?_=${++counter}` });
    try {
      await page.waitFor('document.body.dataset.done === "1"', 60000);
      const r = await page.evaluate('window.__uiTestResults');
      report.tests[vp.name] = r;
      if (r.failed) r.failures.forEach((f) => page.errors.push(`ui/tests: ${f}`));
      console.log(`   ui/tests ${vp.name}: ${r.passed} passed, ${r.failed} failed, ${r.skipped} skipped`);
      const problems = (await page.evaluate('window.__uiProblems || []')).filter((p) => p.kind === 'csp' || p.kind === 'exception');
      problems.forEach((p) => page.errors.push(`ui/tests ${p.kind}: ${p.text}`));
    } catch (e) {
      page.errors.push(`ui/tests: ${e.message}`);
    }
  }
}, undefined, { exit: false, consoleErrors: false });

server?.close();
await writeFile(path.join(OUT, 'report.json'), JSON.stringify(report, null, 2) + '\n');
const count = report.pages.length;
console.log(`${failed ? 'FAILED' : 'OK'}: ${modules.length} modules, ${count} page checks${SHOTS ? `, screenshots in ${path.relative(ROOT, OUT)}/` : ''}`);
process.exit(failed ? 1 : 0);
