// UI refresh prototype "Native" (inkboard-app/src/main/webapp/next-native/): screenshots of the six audit screens at
// Pixel 6a, iPhone 17 Pro Max (safe areas) and desktop 1440x900, light and dark, DE (start page also EN), into
// docs/ui-refresh/native/, plus headless checks: first-load weight, tap targets, labels, contrast, keyboard focus order.
//
//   node [--experimental-websocket] scripts/proto-native-shots.mjs [--no-shots]
//
// Serves the webapp directory itself (own loopback port, same CSP as the server's SecurityHeadersFilter), so no TomEE,
// no database and no network: the prototype runs on the mock backend (editor/mock-api.js + next-native/mock-extra.js)
// with a fixed demo clock (Sat 19.12.2026 07:42). Synthetic data only.
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { mkdtemp, mkdir, readFile, rm, writeFile, stat } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const WEBAPP = path.join(ROOT, 'inkboard-app/src/main/webapp');
const OUT = path.join(ROOT, 'docs/ui-refresh/native');
const SHOTS = !process.argv.includes('--no-shots');
const HOST = 'inkboard.test';
const CSP = "default-src 'self'; img-src 'self' data: blob:; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const VIEWPORTS = [
  { name: 'pixel-6a', width: 412, height: 915, dpr: 2.625, mobile: true, safeArea: { top: 24, bottom: 16, left: 0, right: 0 },
    ua: 'Mozilla/5.0 (Linux; Android 16; Pixel 6a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36' },
  { name: 'iphone-17-pro-max', width: 440, height: 956, dpr: 3, mobile: true, safeArea: { top: 62, bottom: 34, left: 0, right: 0 },
    ua: 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Mobile/15E148 Safari/604.1' },
  { name: 'desktop', width: 1440, height: 900, dpr: 1, mobile: false },
];

// ------------------------------------------------------------------ static server
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png', '.webmanifest': 'application/manifest+json', '.txt': 'text/plain' };
const served = new Map(); // url path -> {raw, gzip}
function startServer() {
  const server = createServer(async (req, res) => {
    const url = new URL(req.url, 'http://x');
    let p = decodeURIComponent(url.pathname);
    if (p.endsWith('/')) p += 'index.html';
    const file = path.join(WEBAPP, path.normalize(p).replace(/^(\.\.[/\\])+/, ''));
    if (!file.startsWith(WEBAPP) || !existsSync(file) || (await stat(file)).isDirectory()) {
      res.writeHead(404, { 'Content-Security-Policy': CSP });
      res.end('not found');
      return;
    }
    const body = await readFile(file);
    served.set(p, { raw: body.length, gzip: gzipSync(body, { level: 6 }).length });
    res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] ?? 'application/octet-stream', 'Cache-Control': 'no-cache',
      'Content-Security-Policy': CSP, 'X-Content-Type-Options': 'nosniff' });
    res.end(body);
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server)));
}

// ------------------------------------------------------------------ chrome over CDP (as scripts/lib/browser.mjs)
function findChrome() {
  return [process.env.CHROME, '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', '/Applications/Chromium.app/Contents/MacOS/Chromium',
    '/usr/bin/google-chrome', '/usr/bin/chromium'].filter(Boolean).find((c) => existsSync(c));
}
function launch(bin, profile) {
  const proc = spawn(bin, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`, `--host-resolver-rules=MAP ${HOST} 127.0.0.1`,
    '--no-first-run', '--no-default-browser-check', '--disable-background-networking', '--disable-component-update', '--hide-scrollbars', 'about:blank'],
  { stdio: ['ignore', 'ignore', 'pipe'] });
  return new Promise((resolve, reject) => {
    let buf = '';
    const timer = setTimeout(() => reject(new Error('Chrome did not start')), 20000);
    proc.stderr.on('data', (d) => {
      buf += d;
      const m = buf.match(/DevTools listening on (ws:\/\/\S+)/);
      if (m) {
        clearTimeout(timer);
        resolve({ proc, wsUrl: m[1] });
      }
    });
  });
}
async function connect(url) {
  const ws = new WebSocket(url);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve);
    ws.addEventListener('error', reject);
  });
  let id = 0;
  const pending = new Map();
  const listeners = [];
  ws.addEventListener('message', (ev) => {
    const msg = JSON.parse(ev.data);
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result);
    } else if (msg.method) listeners.forEach((l) => l(msg));
  });
  return {
    send: (method, params = {}, sessionId) => {
      const n = ++id;
      ws.send(JSON.stringify({ id: n, method, params, sessionId }));
      return new Promise((resolve, reject) => pending.set(n, { resolve, reject }));
    },
    on: (fn) => listeners.push(fn),
  };
}

async function openTab(cdp, vp, scheme) {
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const send = (m, p) => cdp.send(m, p, sessionId);
  const errors = [];
  const requests = new Map();
  cdp.on((msg) => {
    if (msg.sessionId !== sessionId) return;
    if (msg.method === 'Runtime.exceptionThrown') errors.push(msg.params.exceptionDetails?.exception?.description ?? msg.params.exceptionDetails?.text);
    if (msg.method === 'Runtime.consoleAPICalled' && (msg.params.type === 'error' || msg.params.type === 'warning')) errors.push(`console.${msg.params.type} ` + msg.params.args.map((a) => a.value ?? a.description).join(' '));
    if (msg.method === 'Network.responseReceived') requests.set(msg.params.requestId, { url: msg.params.response.url, status: msg.params.response.status });
    if (msg.method === 'Network.loadingFailed') errors.push('net: ' + msg.params.errorText + ' ' + (requests.get(msg.params.requestId)?.url ?? ''));
    if (msg.method === 'Log.entryAdded' && msg.params.entry.level === 'error' && !String(msg.params.entry.url ?? '').includes('/empty-') && !String(msg.params.entry.url ?? '').includes('favicon')) errors.push('log: ' + msg.params.entry.text + ' ' + (msg.params.entry.url ?? ''));
  });
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Network.enable');
  await send('Log.enable');
  await send('Network.setCacheDisabled', { cacheDisabled: true });
  await send('Emulation.setDeviceMetricsOverride', { width: vp.width, height: vp.height, deviceScaleFactor: vp.dpr, mobile: vp.mobile });
  if (vp.mobile) await send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
  if (vp.ua) await send('Emulation.setUserAgentOverride', { userAgent: vp.ua });
  if (vp.safeArea) await send('Emulation.setSafeAreaInsetsOverride', { insets: vp.safeArea }).catch(() => errors.push('safe-area emulation not supported'));
  await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  const evaluate = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
    return r.result.value;
  };
  const waitFor = async (expression, timeout = 15000) => {
    const end = Date.now() + timeout;
    while (Date.now() < end) {
      const v = await evaluate(expression).catch(() => undefined);
      if (v) return v;
      await sleep(80);
    }
    throw new Error('timeout waiting for ' + expression);
  };
  const navigate = async (url) => {
    await send('Page.navigate', { url });
    await waitFor('document.readyState === "complete"');
  };
  const shot = async (file, { full = false } = {}) => {
    const scale = vp.mobile ? 0.5 : 1;
    let height = vp.height;
    if (full) {
      // fixed bars would be painted once in the middle of a stitched full-page capture: hide them for these files
      await evaluate(`(document.querySelectorAll('.nx-tabbar, .bottom-bar').forEach((e) => e.style.setProperty('display', 'none', 'important')), true)`);
      const m = await send('Page.getLayoutMetrics');
      height = Math.min(Math.ceil((m.cssContentSize ?? m.contentSize).height), 4200);
    }
    const { data } = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: full,
      clip: { x: 0, y: full ? 0 : await evaluate('window.scrollY'), width: vp.width, height, scale } });
    await writeFile(path.join(OUT, file), Buffer.from(data, 'base64'));
    if (full) await evaluate(`(document.querySelectorAll('.nx-tabbar, .bottom-bar').forEach((e) => e.style.removeProperty('display')), true)`);
    return file;
  };
  const key = async (k, mods = 0) => {
    const codes = { Tab: 9, Enter: 13, Escape: 27, ArrowDown: 40, ArrowUp: 38, ' ': 32 };
    const base = { key: k, code: k === ' ' ? 'Space' : k, windowsVirtualKeyCode: codes[k], modifiers: mods };
    const text = k === 'Enter' ? '\r' : k === ' ' ? ' ' : undefined;
    await send('Input.dispatchKeyEvent', text ? { type: 'keyDown', text, ...base } : { type: 'rawKeyDown', ...base });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', ...base });
  };
  const close = () => cdp.send('Target.closeTarget', { targetId });
  return { send, evaluate, waitFor, navigate, shot, key, errors, requests, close };
}

// ------------------------------------------------------------------ in-page audits
const AUDIT = `(() => {
  const vis = (el) => { const r = el.getBoundingClientRect(); const s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' && !el.closest('[hidden],[inert],dialog:not([open])'); };
  const desc = (el) => (el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (el.className && typeof el.className === 'string' ? '.' + el.className.trim().split(/\\s+/).slice(0, 2).join('.') : '') + ' "' + (el.getAttribute('aria-label') || el.textContent || el.value || '').trim().replace(/\\s+/g, ' ').slice(0, 40) + '"');
  const name = (el) => {
    if (el.getAttribute('aria-label')) return el.getAttribute('aria-label');
    const lb = el.getAttribute('aria-labelledby');
    if (lb) return lb.split(' ').map((id) => document.getElementById(id)?.textContent ?? '').join(' ').trim();
    if (el.id) { const l = document.querySelector('label[for="' + CSS.escape(el.id) + '"]'); if (l) return l.textContent.trim(); }
    const wrap = el.closest('label'); if (wrap) return wrap.textContent.trim();
    if (el.closest('fieldset')?.querySelector('legend') && el.type === 'checkbox') return el.parentElement.textContent.trim();
    if (['BUTTON', 'A', 'SUMMARY'].includes(el.tagName) || el.getAttribute('role')) return (el.textContent || '').trim() || el.getAttribute('title') || '';
    return el.getAttribute('title') || el.getAttribute('placeholder') || '';
  };
  const interactive = [...document.querySelectorAll('a[href], button, input:not([type=hidden]), select, textarea, summary, [role=tab], [role=slider], [tabindex="0"]')];
  const out = { small: [], unlabeled: [], contrast: [], noAlt: [], dupIds: [], overflowX: document.documentElement.scrollWidth > innerWidth + 1, controls: 0 };
  for (const el of interactive) {
    if (el.matches('.visually-hidden-focusable, .skip-link') && !el.matches(':focus')) continue;
    if (el.matches('.visually-hidden, .nx-vh') || el.closest('.visually-hidden')) {
      // visually hidden native inputs are operated through their visible label/chip
      const host = el.closest('label');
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
    // inline links inside running text are exempt (WCAG 2.5.8); so are targets inside a larger labelled row
    const inline = el.tagName === 'A' && getComputedStyle(el).display === 'inline' && el.parentElement.closest('p, li, .nx-pl-name, .nx-group-foot');
    const inRow = el.closest('label.nx-row, .nx-row label') && el !== el.closest('label');
    const isCheckInRow = el.type === 'checkbox' && el.closest('label.nx-row');
    if (el.matches('.skip-link')) continue;
    if (!inline && !inRow && !isCheckInRow && (r.height < 43.5 || r.width < 43.5)) {
      // a checkbox/switch whose host cell is >= 44 counts as the target
      const host = el.closest('.nx-check, .form-switch, .nx-row');
      const hr = host?.getBoundingClientRect();
      if (!hr || hr.height < 43.5 || hr.width < 43.5) out.small.push((el.closest('#panel-layout, #panel-playlist, #install-hint-slot, .skip-link') ? '[editor, unchanged] ' : '') + desc(el) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height));
    }
  }
  for (const img of document.querySelectorAll('img')) if (vis(img) && !img.hasAttribute('alt')) out.noAlt.push(img.src.slice(0, 60));
  const ids = new Map(); for (const el of document.querySelectorAll('[id]')) ids.set(el.id, (ids.get(el.id) || 0) + 1);
  out.dupIds = [...ids].filter(([, n]) => n > 1).map(([id]) => id);
  // contrast of text against the first opaque background up the tree (gradients/images are skipped)
  const parse = (c) => { const m = c.match(/rgba?\\(([^)]+)\\)/); if (!m) return null; const p = m[1].split(/[ ,\\/]+/).filter(Boolean).map(Number); return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 }; };
  const lum = ({ r, g, b }) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
  const blend = (top, bot) => ({ r: top.r * top.a + bot.r * (1 - top.a), g: top.g * top.a + bot.g * (1 - top.a), b: top.b * top.a + bot.b * (1 - top.a), a: 1 });
  const bgOf = (el) => { const layers = []; for (let e = el; e; e = e.parentElement) { const s = getComputedStyle(e); if (s.backgroundImage !== 'none' && !e.matches('.nx-person, .form-check-input, .nx-sheet-grip')) return null; const c = parse(s.backgroundColor); if (c && c.a > 0) { layers.push(c); if (c.a >= 1) break; } }
    let base = { r: 255, g: 255, b: 255, a: 1 }; if (document.documentElement.dataset.bsTheme === 'dark') base = { r: 0, g: 0, b: 0, a: 1 };
    for (const l of layers.reverse()) base = blend(l, base); return base; };
  const seen = new Set();
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  for (let n = walker.nextNode(); n; n = walker.nextNode()) {
    if (!n.textContent.trim()) continue;
    const el = n.parentElement; if (!el || !vis(el) || el.closest('svg, .visually-hidden, .nx-vh, [aria-hidden=true], .grid-stack, .kindle-canvas, .nx-photo, .nx-focal')) continue;
    const s = getComputedStyle(el); if (parseFloat(s.opacity) < 0.99) continue;
    let fg = parse(s.color); const bg = bgOf(el); if (!fg || !bg) continue;
    if (fg.a < 1) fg = blend(fg, bg);
    const L1 = lum(fg), L2 = lum(bg); const ratio = (Math.max(L1, L2) + 0.05) / (Math.min(L1, L2) + 0.05);
    const size = parseFloat(s.fontSize); const bold = Number(s.fontWeight) >= 700; const large = size >= 24 || (bold && size >= 18.66);
    const disabled = el.closest(':disabled, [aria-disabled=true]');
    if (!disabled && ratio < (large ? 3 : 4.5)) { const k = desc(el) + ' ' + ratio.toFixed(2); if (!seen.has(k)) { seen.add(k); out.contrast.push(k); } }
  }
  return out;
})()`;

const FOCUS_PROBE = `(() => { const el = document.activeElement; if (!el || el === document.body) return null;
  const s = getComputedStyle(el); const r = el.getBoundingClientRect();
  const ring = (s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) >= 2) || (s.boxShadow && s.boxShadow !== 'none');
  const label = (el.getAttribute('aria-label') || el.textContent || el.value || '').trim().replace(/\\s+/g, ' ').slice(0, 36);
  return { tag: el.tagName.toLowerCase(), label, ring, inView: r.bottom > 0 && r.top < innerHeight }; })()`;

// ------------------------------------------------------------------ scenario
async function main() {
  await mkdir(OUT, { recursive: true });
  const server = await startServer();
  const port = server.address().port;
  const BASE = `http://${HOST}:${port}/next-native/`;
  const bin = findChrome();
  if (!bin) throw new Error('no Chrome (CHROME=...)');
  const profile = await mkdtemp(path.join(tmpdir(), 'inkboard-native-chrome-'));
  const chrome = await launch(bin, profile);
  const cdp = await connect(chrome.wsUrl);
  const report = { weight: {}, audits: {}, focus: {}, errors: [], shots: [] };
  try {
    // ---- weight: cold first load of the start page and of the editor (desktop, light)
    for (const [label, url, ready] of [['start', `${BASE}index.html#/start`, 'document.body.dataset.ready === "1"'], ['editor', `${BASE}editor.html?mock=1&target=t1`, 'document.body.dataset.ready === "1"']]) {
      served.clear();
      const tab = await openTab(cdp, VIEWPORTS[2], 'light');
      await tab.navigate(url);
      await tab.waitFor(ready);
      await sleep(600);
      const files = [...served].map(([p, s]) => ({ path: p, ...s }));
      report.weight[label] = { requests: files.length, raw: files.reduce((a, f) => a + f.raw, 0), gzip: files.reduce((a, f) => a + f.gzip, 0),
        files: files.sort((a, b) => b.raw - a.raw).map((f) => `${f.path} ${f.raw} B (gzip ${f.gzip} B)`) };
      report.errors.push(...tab.errors.map((e) => `${label}: ${e}`));
      await tab.close();
    }

    // ---- screens: per viewport and scheme
    const screens = [
      { id: '01-start', url: 'index.html#/start', full: true },
      { id: '01-start-en', url: 'index.html?lang=en#/start', lang: 'en' },
      { id: '01-start-fresh', url: 'index.html?fresh=1#/start' },
      { id: '02-photos', url: 'index.html#/photos' },
      { id: '02-photo-detail', url: 'index.html#/photos/ph5', act: `(() => { const f = document.querySelector('#focal'); const r = f.getBoundingClientRect();
          f.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: r.left + r.width * 0.62, clientY: r.top + r.height * 0.35 })); return true; })()` },
      { id: '03-waste', url: 'index.html#/waste', full: true },
      { id: '03-waste-rules', url: 'index.html#/waste?tab=rules', act: `(() => { const s = document.querySelector('[name="show:yellow"]'); s.click(); return true; })()` },
      { id: '03-waste-sheet', url: 'index.html#/waste', act: `(() => { document.querySelector('#add-once-inline').click(); return true; })()`, sheet: true },
      { id: '04-devices', url: 'index.html#/devices' },
      { id: '04-device-detail', url: 'index.html#/devices/t1', full: true },
      { id: '04-device-windows', url: 'index.html#/devices/t1', act: `(() => { const c = document.querySelector('[data-win]'); c.scrollIntoView({ block: 'center' }); return true; })()` },
      { id: '04-window-sheet', url: 'index.html#/devices/t1', act: `(() => { document.querySelector('[data-win]').click(); return true; })()`, sheet: true },
      { id: '05-meals', url: 'index.html#/meals', full: true },
      { id: '05-meal-sheet', url: 'index.html#/meals', act: `(() => { document.querySelector('.nx-day.is-today [data-slot="dinner"]').click(); return true; })()`, sheet: true },
      { id: '05-todos', url: 'index.html#/todos' },
      { id: '06-editor', url: 'editor.html?mock=1&target=t1&page=pg1', editor: true },
      { id: '06-editor-schedule', url: 'editor.html?mock=1&target=t1', editor: true, act: `(() => { document.querySelector('#tab-playlist').click(); return true; })()` },
      { id: '07-more', url: 'index.html#/more', phoneOnly: true },
    ];
    for (const vp of VIEWPORTS) {
      for (const scheme of ['light', 'dark']) {
        const tab = await openTab(cdp, vp, scheme);
        for (const s of screens) {
          if (s.phoneOnly && !vp.mobile) continue;
          // fresh page per screen (state is in memory); the language is stored like in the app
          await tab.navigate(`${BASE}empty-${Date.now()}`).catch(() => {});
          await tab.navigate(`${BASE}${s.url.startsWith('editor') ? s.url : s.url}`);
          await tab.evaluate(`localStorage.setItem('inkboard.language', ${JSON.stringify(s.lang ?? 'de')}); true`);
          await tab.send('Page.reload', { ignoreCache: true });
          await tab.waitFor('document.readyState === "complete"');
          await tab.waitFor('document.body.dataset.ready === "1"');
          await sleep(s.editor ? 1200 : 400);
          if (s.act) {
            await tab.evaluate(s.act);
            await sleep(s.sheet ? 700 : 500);
          }
          if (SHOTS) {
            report.shots.push(await tab.shot(`${vp.name}-${scheme}-${s.id}.png`));
            if (s.full && scheme === 'light') report.shots.push(await tab.shot(`${vp.name}-${scheme}-${s.id}-full.png`, { full: true }));
          }
          if (scheme === 'light' || s.id === '01-start' || s.id === '04-device-detail') {
            const a = await tab.evaluate(AUDIT);
            report.audits[`${vp.name}/${scheme}/${s.id}`] = a;
          }
        }
        report.errors.push(...tab.errors.map((e) => `${vp.name}/${scheme}: ${e}`));
        await tab.close();
      }
    }

    // ---- keyboard: focus order with Tab from the top (desktop and Pixel, light)
    for (const vp of [VIEWPORTS[2], VIEWPORTS[0]]) {
      for (const [label, url, n] of [['start', 'index.html#/start', 26], ['device', 'index.html#/devices/t1', 30], ['meals-sheet', 'index.html#/meals', 0], ['editor', 'editor.html?mock=1&target=t1', 14]]) {
        const tab = await openTab(cdp, vp, 'light');
        await tab.navigate(`${BASE}${url}`);
        await tab.waitFor('document.body.dataset.ready === "1"');
        await sleep(500);
        const seq = [];
        if (label === 'meals-sheet') {
          // open the sheet by keyboard: focus today's dinner row, Enter; then Tab through the sheet and Escape
          await tab.evaluate(`document.querySelector('.nx-day.is-today [data-slot="dinner"]').focus(); true`);
          await tab.key('Enter');
          await sleep(500);
          seq.push(await tab.evaluate(FOCUS_PROBE));
          for (let i = 0; i < 8; i++) {
            await tab.key('Tab');
            seq.push(await tab.evaluate(FOCUS_PROBE));
          }
          await tab.key('Escape');
          await sleep(300);
          seq.push({ afterEscape: await tab.evaluate(FOCUS_PROBE) });
        } else {
          for (let i = 0; i < n; i++) {
            await tab.key('Tab');
            seq.push(await tab.evaluate(FOCUS_PROBE));
          }
        }
        report.focus[`${vp.name}/${label}`] = seq;
        report.errors.push(...tab.errors.map((e) => `${vp.name}/focus/${label}: ${e}`));
        await tab.close();
      }
    }
  } finally {
    await Promise.race([cdp.send('Browser.close').catch(() => {}), sleep(3000)]);
    if (chrome.proc.exitCode === null) chrome.proc.kill('SIGKILL');
    await rm(profile, { recursive: true, force: true });
    server.close();
  }
  await writeFile(path.join(OUT, 'checks.json'), JSON.stringify(report, null, 2) + '\n');
  // summary
  console.log('weight', JSON.stringify(Object.fromEntries(Object.entries(report.weight).map(([k, v]) => [k, { requests: v.requests, raw: v.raw, gzip: v.gzip }]))));
  const agg = { small: new Set(), unlabeled: new Set(), contrast: new Set(), noAlt: new Set(), dupIds: new Set(), overflow: [] };
  for (const [k, a] of Object.entries(report.audits)) {
    a.small.forEach((x) => agg.small.add(`${k.split('/')[0]} ${x}`));
    a.unlabeled.forEach((x) => agg.unlabeled.add(x));
    a.contrast.forEach((x) => agg.contrast.add(`${k.split('/')[1]} ${x}`));
    a.noAlt.forEach((x) => agg.noAlt.add(x));
    a.dupIds.forEach((x) => agg.dupIds.add(`${k}: ${x}`));
    if (a.overflowX) agg.overflow.push(k);
  }
  for (const [k, v] of Object.entries(agg)) console.log(k, v.size ?? v.length, JSON.stringify([...v].slice(0, 40)));
  for (const [k, seq] of Object.entries(report.focus)) console.log('focus', k, JSON.stringify(seq.map((s) => (s && s.tag ? `${s.tag}:${s.label}${s.ring ? '' : ' [NO RING]'}${s.inView ? '' : ' [OFFSCREEN]'}` : s))));
  console.log('errors', report.errors.length, JSON.stringify(report.errors.slice(0, 30)));
  console.log('shots', report.shots.length);
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
