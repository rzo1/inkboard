// Headless browser check of the frontend without npm: a tiny static server for the webapp directory,
// Chrome (or Chromium / chrome-headless-shell) driven over the DevTools protocol with Node's built-in WebSocket.
//
// What it does, for the Pixel 6a (412x915), iPhone 17 Pro Max (440x956) and a desktop viewport:
//  1. opens editor/tests.html and requires all browser tests to pass,
//  2. opens editor/index.html?mock=1 and drives the editor (add a widget via the palette, configure it,
//     save, provoke a 409 conflict, switch to the playlist tab), checking for JS errors,
//  3. saves screenshots to target/frontend-check/.
//
// Plain HTTP on a non-localhost host name: Chrome maps `inkboard.test` to 127.0.0.1
// (--host-resolver-rules), so the page is NOT a secure context, like Inkboard on http://truenas:8080.
// The script asserts window.isSecureContext === false.
//
// Usage: scripts/browser-check-frontend.sh   (env CHROME=/path/to/chrome to override the browser)
import http from 'node:http';
import { spawn } from 'node:child_process';
import { mkdtemp, mkdir, readFile, rm, writeFile, stat } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const WEBAPP = path.join(ROOT, 'inkboard-app/src/main/webapp');
const OUT = path.join(ROOT, 'target/frontend-check');
const HOST = 'inkboard.test';

const VIEWPORTS = [
  {
    name: 'pixel-6a',
    width: 412,
    height: 915,
    dpr: 2.625,
    mobile: true,
    ua: 'Mozilla/5.0 (Linux; Android 16; Pixel 6a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36',
    safeArea: { top: 24, bottom: 16, left: 0, right: 0 },
  },
  {
    name: 'iphone-17-pro-max',
    width: 440,
    height: 956,
    dpr: 3,
    mobile: true,
    ua: 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Mobile/15E148 Safari/604.1',
    safeArea: { top: 62, bottom: 34, left: 0, right: 0 },
  },
  { name: 'desktop', width: 1440, height: 900, dpr: 1, mobile: false, ua: null, safeArea: null },
];

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.txt': 'text/plain; charset=utf-8',
};

function findChrome() {
  const candidates = [
    process.env.CHROME,
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    '/Applications/Chromium.app/Contents/MacOS/Chromium',
    '/usr/bin/google-chrome',
    '/usr/bin/chromium',
    '/usr/bin/chromium-browser',
    path.join(homedir(), 'Library/Caches/ms-playwright/chromium_headless_shell-1248/chrome-headless-shell-mac-arm64/chrome-headless-shell'),
  ].filter(Boolean);
  return candidates.find((c) => existsSync(c)) ?? null;
}

function startServer() {
  const server = http.createServer(async (req, res) => {
    try {
      const url = new URL(req.url, 'http://x');
      let p = decodeURIComponent(url.pathname);
      if (p.endsWith('/')) p += 'index.html';
      const file = path.normalize(path.join(WEBAPP, p));
      if (!file.startsWith(WEBAPP + path.sep) || file.includes(`${path.sep}WEB-INF${path.sep}`)) {
        res.writeHead(404).end();
        return;
      }
      const s = await stat(file).catch(() => null);
      if (!s || !s.isFile()) {
        res.writeHead(404, { 'Content-Type': 'text/plain' }).end('not found');
        return;
      }
      res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] ?? 'application/octet-stream', 'Cache-Control': 'no-store' });
      res.end(await readFile(file));
    } catch (e) {
      res.writeHead(500).end(String(e));
    }
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server)));
}

function launchChrome(bin, profile) {
  const args = [
    '--headless=new',
    '--remote-debugging-port=0',
    `--user-data-dir=${profile}`,
    `--host-resolver-rules=MAP ${HOST} 127.0.0.1`,
    '--no-first-run',
    '--no-default-browser-check',
    '--disable-background-networking',
    '--disable-component-update',
    '--disable-sync',
    '--hide-scrollbars',
    '--mute-audio',
    'about:blank',
  ];
  const proc = spawn(bin, args, { stdio: ['ignore', 'ignore', 'pipe'] });
  return new Promise((resolve, reject) => {
    let buf = '';
    const timer = setTimeout(() => reject(new Error(`Chrome did not start: ${buf.slice(-500)}`)), 20000);
    proc.stderr.on('data', (d) => {
      buf += d.toString();
      const m = buf.match(/DevTools listening on (ws:\/\/\S+)/);
      if (m) {
        clearTimeout(timer);
        resolve({ proc, wsUrl: m[1] });
      }
    });
    proc.on('exit', (code) => {
      clearTimeout(timer);
      reject(new Error(`Chrome exited (${code}): ${buf.slice(-500)}`));
    });
  });
}

class Cdp {
  constructor(ws) {
    this.ws = ws;
    this.id = 0;
    this.pending = new Map();
    this.listeners = [];
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(typeof ev.data === 'string' ? ev.data : Buffer.from(ev.data).toString());
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(`${msg.error.message} ${msg.error.data ?? ''}`));
        else resolve(msg.result);
      } else if (msg.method) {
        for (const l of this.listeners) l(msg);
      }
    });
  }

  static connect(url) {
    const ws = new WebSocket(url);
    return new Promise((resolve, reject) => {
      ws.addEventListener('open', () => resolve(new Cdp(ws)));
      ws.addEventListener('error', (e) => reject(e.error ?? new Error('websocket error')));
    });
  }

  send(method, params = {}, sessionId) {
    const id = ++this.id;
    this.ws.send(JSON.stringify({ id, method, params, sessionId }));
    return new Promise((resolve, reject) => this.pending.set(id, { resolve, reject }));
  }

  on(fn) {
    this.listeners.push(fn);
  }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
  const bin = findChrome();
  if (!bin) {
    console.log('No Chrome/Chromium found (set CHROME=...). Open editor/tests.html and editor/index.html?mock=1 manually.');
    process.exit(2);
  }
  if (typeof WebSocket === 'undefined') throw new Error('global WebSocket missing (Node 22+, or Node 20 with --experimental-websocket)');
  await mkdir(OUT, { recursive: true });
  const server = await startServer();
  const port = server.address().port;
  const base = `http://${HOST}:${port}`;
  const profile = await mkdtemp(path.join(tmpdir(), 'inkboard-chrome-'));
  let chrome = null;
  let cdp = null;
  const report = { browser: bin, base, viewports: [] };
  let failed = false;
  try {
    chrome = await launchChrome(bin, profile);
    cdp = await Cdp.connect(chrome.wsUrl);
    const version = await cdp.send('Browser.getVersion');
    report.browserVersion = version.product;
    console.log(`Browser: ${version.product}; serving ${WEBAPP} at ${base} (127.0.0.1:${port})`);

    // Ctrl+C / kill: leave no Chrome or server behind
    for (const sig of ['SIGINT', 'SIGTERM']) {
      process.once(sig, () => {
        try { chrome?.proc.kill('SIGKILL'); } catch { /* ignore */ }
        server.close();
        process.exit(130);
      });
    }
    for (const vp of VIEWPORTS) {
      const r = await runViewport(cdp, base, vp);
      report.viewports.push(r);
      const ok = r.errors.length === 0;
      failed ||= !ok;
      console.log(`${ok ? 'PASS' : 'FAIL'} ${vp.name}: tests ${r.tests?.passed ?? '?'} passed / ${r.tests?.failed ?? '?'} failed / ${r.tests?.skipped ?? '?'} skipped; secureContext=${r.secureContext}; screenshots: ${r.screenshots.map((s) => path.relative(ROOT, s)).join(', ')}`);
      for (const e of r.errors) console.log(`   - ${e}`);
    }
  } finally {
    try {
      if (cdp) await Promise.race([cdp.send('Browser.close'), sleep(3000)]);
    } catch {
      /* ignore */
    }
    cdp?.ws.close();
    if (chrome && chrome.proc.exitCode === null) {
      chrome.proc.kill('SIGTERM');
      await Promise.race([new Promise((r) => chrome.proc.once('exit', r)), sleep(3000)]);
      if (chrome.proc.exitCode === null) chrome.proc.kill('SIGKILL');
    }
    await new Promise((r) => server.close(r));
    await rm(profile, { recursive: true, force: true });
  }
  await writeFile(path.join(OUT, 'report.json'), JSON.stringify(report, null, 2));
  console.log(`Report: ${path.relative(ROOT, path.join(OUT, 'report.json'))}`);
  process.exit(failed ? 1 : 0);
}

async function runViewport(cdp, base, vp) {
  const errors = [];
  const screenshots = [];
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const send = (m, p) => cdp.send(m, p, sessionId);
  const jsErrors = [];
  const dialogs = [];
  cdp.on((msg) => {
    if (msg.sessionId !== sessionId) return;
    // leaving a dirty editor raises beforeunload; the check navigates away on purpose (draft restore test)
    if (msg.method === 'Page.javascriptDialogOpening') {
      dialogs.push(msg.params.type);
      cdp.send('Page.handleJavaScriptDialog', { accept: true }, sessionId).catch(() => {});
    }
    if (msg.method === 'Runtime.exceptionThrown') jsErrors.push(msg.params.exceptionDetails?.exception?.description ?? msg.params.exceptionDetails?.text);
    if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') jsErrors.push(`console.error: ${msg.params.args.map((a) => a.value ?? a.description).join(' ')}`);
    if (msg.method === 'Log.entryAdded' && msg.params.entry.level === 'error' && !/favicon/.test(msg.params.entry.url ?? '') && !/beforeunload' confirmation panel/.test(msg.params.entry.text)) jsErrors.push(`log: ${msg.params.entry.text} ${msg.params.entry.url ?? ''}`);
  });
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Log.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: vp.width, height: vp.height, deviceScaleFactor: vp.dpr, mobile: vp.mobile });
  if (vp.mobile) {
    await send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
    await send('Emulation.setEmitTouchEventsForMouse', { enabled: true, configuration: 'mobile' }).catch(() => {});
  }
  if (vp.ua) await send('Emulation.setUserAgentOverride', { userAgent: vp.ua, platform: vp.name.startsWith('iphone') ? 'iPhone' : 'Linux armv8l' });
  if (vp.safeArea) {
    // experimental (recent Chrome); without it env(safe-area-inset-*) is 0, which is fine too
    await send('Emulation.setSafeAreaInsetsOverride', { insets: vp.safeArea }).catch(() => {});
  }

  const evaluate = async (expression) => {
    // never hang on a promise that does not settle: fail the step after 60 s
    const r = await Promise.race([
      send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true }),
      sleep(60000).then(() => { throw new Error(`evaluate timed out: ${expression.slice(0, 160).replace(/\s+/g, ' ')}`); }),
    ]);
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
    return r.result.value;
  };
  const waitFor = async (expression, timeout = 20000) => {
    const end = Date.now() + timeout;
    while (Date.now() < end) {
      const v = await evaluate(expression).catch(() => undefined);
      if (v) return v;
      await sleep(100);
    }
    throw new Error(`timeout waiting for ${expression}`);
  };
  const navigate = async (url) => {
    await send('Page.navigate', { url });
    await waitFor('document.readyState === "complete"');
  };
  const shot = async (label, full = false) => {
    let params = { format: 'png' };
    if (full) {
      const m = await send('Page.getLayoutMetrics');
      const size = m.cssContentSize ?? m.contentSize;
      params = { format: 'png', captureBeyondViewport: true, clip: { x: 0, y: 0, width: vp.width, height: Math.min(Math.ceil(size.height), 6000), scale: 1 } };
    }
    const { data } = await send('Page.captureScreenshot', params);
    const file = path.join(OUT, `${vp.name}-${label}.png`);
    await writeFile(file, Buffer.from(data, 'base64'));
    screenshots.push(file);
  };

  const result = { viewport: vp.name, errors, screenshots };
  try {
    // 1) browser test page
    await navigate(`${base}/editor/tests.html`);
    const tests = await waitFor('window.__testResults', 30000);
    result.tests = { passed: tests.passed, failed: tests.failed, skipped: tests.skipped };
    result.secureContext = tests.secureContext;
    if (tests.failed) errors.push(...tests.failures.map((f) => `test ${f.name}: ${f.error.split('\n')[0]}`));
    if (tests.secureContext !== false) errors.push('expected an insecure context (plain HTTP, non-localhost host)');
    await shot('tests', true);

    // 1b) same page with the MINOR adversary tests opted in. Exactly one is expected to fail: the all-disabled
    //     playlist test, rebutted by binding decision P1 (an all-disabled playlist is valid).
    await navigate(`${base}/editor/tests.html?adversary=1`);
    const adv = await waitFor('window.__testResults', 30000);
    const REBUTTED = /MINOR playlist with every page disabled is rejected/;
    const advFailures = adv.failures.filter((f) => !REBUTTED.test(f.name));
    result.adversary = { passed: adv.passed, failed: adv.failed, rebutted: adv.failures.length - advFailures.length };
    if (advFailures.length) errors.push(...advFailures.map((f) => `adversary ${f.name}: ${f.error.split('\n')[0]}`));

    // 2) editor in mock mode
    jsErrors.length = 0;
    await navigate(`${base}/editor/index.html?mock=1&latency=20`);
    const ready = await waitFor('document.body.dataset.ready', 20000);
    if (ready !== '1') throw new Error(`editor not ready: ${ready}`);
    await waitFor('document.querySelector("#preview-pane").dataset.loaded', 10000);
    const initial = await evaluate(`(() => ({
      secure: window.isSecureContext,
      items: document.querySelectorAll('#grid .grid-stack-item').length,
      widgets: inkboardEditor.state.widgets.length,
      rows: inkboardEditor.state.spec.rows,
      canvasAspect: (() => { const r = document.querySelector('#kindle-canvas').getBoundingClientRect(); return r.height / r.width; })(),
      footerBand: (() => { const f = document.querySelector('#footer-band'); const c = document.querySelector('#kindle-canvas').getBoundingClientRect(); const r = f.getBoundingClientRect(); return !f.hidden && { atBottom: Math.abs(r.bottom - c.bottom) < 6, ratio: r.height / c.height }; })(),
      gridInsideContent: (() => { const g = document.querySelector('#grid').getBoundingClientRect(); const f = document.querySelector('#footer-band').getBoundingClientRect(); return g.bottom <= f.top + 1; })(),
      preview: (() => { const i = document.querySelector('.page-preview-img'); return i && i.naturalWidth + 'x' + i.naturalHeight; })(),
      overflowX: document.documentElement.scrollWidth > window.innerWidth + 1,
      bottomBar: getComputedStyle(document.querySelector('.bottom-bar')).display,
      installHint: document.querySelector('#install-hint-slot').textContent.trim(),
      swController: !!(navigator.serviceWorker && navigator.serviceWorker.controller),
      minTap: Math.min(...[...document.querySelectorAll('button:not([hidden])')].filter(b => b.offsetParent && !b.closest('.grid-stack-item')).map(b => b.getBoundingClientRect().height)),
    }))()`);
    result.editor = initial;
    if (initial.secure !== false) errors.push('editor: expected insecure context');
    if (initial.items !== initial.widgets || initial.items === 0) errors.push(`editor: grid items ${initial.items} vs widgets ${initial.widgets}`);
    if (Math.abs(initial.canvasAspect - 1448 / 1072) > 0.03) errors.push(`editor: canvas aspect ${initial.canvasAspect.toFixed(3)} != Kindle 1.351`);
    if (!initial.footerBand || !initial.footerBand.atBottom || Math.abs(initial.footerBand.ratio - 36 / 1448) > 0.01) errors.push(`editor: footer band ${JSON.stringify(initial.footerBand)}`);
    if (!initial.gridInsideContent) errors.push('editor: grid overlaps the footer band');
    if (initial.preview !== '1072x1448') errors.push(`editor: preview image ${initial.preview}`);
    if (initial.overflowX) errors.push('editor: horizontal overflow');
    if (vp.mobile && initial.bottomBar === 'none') errors.push('editor: bottom bar hidden on phone');
    if (vp.mobile && !initial.installHint) errors.push('editor: no install hint on phone over HTTP');
    if (vp.mobile && initial.minTap < 36) errors.push(`editor: tap target too small (${initial.minTap}px)`);
    await shot('editor');

    // tap the 1-row "Akku" widget (real touch on phones, mouse elsewhere) -> it must become selected
    const akku = await evaluate(`(() => {
      const w = inkboardEditor.state.widgets.find((x) => x.type === 'core.battery' && x.h === 1);
      const el = document.querySelector('#grid .grid-stack-item[gs-id="' + w.cid + '"] .widget-body');
      el.scrollIntoView({ block: 'center' });
      const r = el.getBoundingClientRect();
      return { cid: w.cid, x: r.left + r.width / 2, y: r.top + r.height / 2, h: r.height };
    })()`);
    await evaluate('inkboardEditor.select(null), true').catch(() => {});
    await sleep(100);
    if (vp.mobile) {
      await send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: akku.x, y: akku.y }] });
      await sleep(40);
      await send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    } else {
      for (const type of ['mousePressed', 'mouseReleased']) await send('Input.dispatchMouseEvent', { type, x: akku.x, y: akku.y, button: 'left', clickCount: 1 });
    }
    const tapped = await waitFor(`inkboardEditor.state.selected === ${JSON.stringify(akku.cid)} && document.querySelector('#inspector-body').textContent.includes('Akku')`, 4000).catch(() => false);
    result.tap1row = { bodyHeight: Math.round(akku.h), selected: !!tapped };
    if (akku.h < 24) errors.push(`tap: 1-row widget body only ${akku.h}px high`);
    if (!tapped) errors.push('tap: tapping the 1-row Akku widget did not select it');
    // alternative: the widget list in the inspector
    const listSel = await evaluate(`(async () => {
      inkboardEditor.select(null);
      document.querySelector('#widget-list-details').open = true;
      const clock = inkboardEditor.state.widgets.find((x) => x.type === 'core.clock');
      const btn = document.querySelector('#widget-list button[data-cid="' + clock.cid + '"]');
      btn.click();
      await new Promise((r) => setTimeout(r, 50));
      const w = inkboardEditor.state.widgets.find((x) => x.cid === inkboardEditor.state.selected);
      return { type: w && w.type, current: btn.getAttribute('aria-current'), items: document.querySelectorAll('#widget-list li').length };
    })()`);
    result.widgetList = listSel;
    if (listSel.type !== 'core.clock' || listSel.current !== 'true') errors.push(`widget list: ${JSON.stringify(listSel)}`);
    await shot('editor-selected', true);

    // switch to page 2 (has free rows), add a note via the palette (bottom sheet on phones), configure, save
    const flow = await evaluate(`(async () => {
      const sleep = (ms) => new Promise(r => setTimeout(r, ms));
      const until = async (fn, t = 5000) => { const end = Date.now() + t; while (Date.now() < end) { const v = fn(); if (v) return v; await sleep(50); } throw new Error('timeout: ' + fn); };
      const pages = [...document.querySelectorAll('#page-list .page-select')];
      pages[1].click();
      await until(() => inkboardEditor.state.pageId === 'pg2' && document.querySelectorAll('#grid .grid-stack-item').length === inkboardEditor.state.widgets.length);
      const before = inkboardEditor.state.widgets.length;
      const phone = getComputedStyle(document.querySelector('.bottom-bar')).display !== 'none';
      if (phone) {
        document.querySelector('#add-widget-btn').click();
        await until(() => document.querySelector('#palette-sheet').open);
        document.querySelector('#palette-sheet-body [data-type="core.text"]').click();
      } else {
        document.querySelector('#palette-inline [data-type="core.text"]').click();
      }
      await until(() => inkboardEditor.state.widgets.length === before + 1);
      const added = inkboardEditor.state.widgets[inkboardEditor.state.widgets.length - 1];
      const dirtyAfterAdd = document.body.dataset.dirty;
      // saving with the required text empty must be blocked by validation
      const blocked = await inkboardEditor.save();
      const summaryShown = !!document.querySelector('.form-error-summary:not([hidden])');
      const ta = document.querySelector('#inspector-body textarea[name="text"]');
      ta.value = 'Müll rausbringen';
      ta.dispatchEvent(new Event('input'));
      const loadedBeforeSave = Number(document.querySelector('#preview-pane').dataset.loaded || 0);
      const saved = await inkboardEditor.save();
      await until(() => document.body.dataset.dirty === '0');
      const newId = inkboardEditor.state.widgets.find(w => w.cid === added.cid).id;
      return { loadedBeforeSave, phone, dirtyAfterAdd, blocked, summaryShown, saved, newId, sheetOpen: document.querySelector('#palette-sheet').open, pos: [added.x, added.y, added.w, added.h] };
    })()`);
    result.flow = flow;
    if (flow.dirtyAfterAdd !== '1') errors.push('flow: not dirty after adding a widget');
    if (flow.blocked !== false || !flow.summaryShown) errors.push('flow: save with an empty required field was not blocked');
    if (flow.saved !== true || !flow.newId) errors.push('flow: save failed or no server id');
    if (flow.sheetOpen) errors.push('flow: palette sheet still open');
    await waitFor(`Number(document.querySelector('#preview-pane').dataset.loaded) > ${flow.loadedBeforeSave} && !document.querySelector('#preview-pane .preview-frame[aria-busy="true"]')`, 8000).catch(() => errors.push('flow: preview not refreshed after save'));
    const widgetPreview = await waitFor(`(() => { const i = document.querySelector('.widget-preview-img'); return i && !i.hidden && i.naturalWidth > 0 && (i.naturalWidth + 'x' + i.naturalHeight); })()`, 8000).catch(() => null);
    if (!widgetPreview) errors.push('flow: widget preview not shown after fixing the config');
    const summaryGone = await evaluate(`!document.querySelector('.form-error-summary:not([hidden])')`);
    if (!summaryGone) errors.push('flow: error summary still visible after fixing the field');
    result.flow.widgetPreview = widgetPreview;
    await shot('editor-configured', true);

    // 409 conflict
    const conflict = await evaluate(`(async () => {
      const sleep = (ms) => new Promise(r => setTimeout(r, ms));
      inkboardEditor.mock.simulateConcurrentEdit(inkboardEditor.state.pageId);
      const w = inkboardEditor.state.widgets[0];
      const cfg = { ...w.config, showDate: !w.config.showDate };
      w.config = cfg;
      document.querySelector('#save-btn').disabled = false;
      const ok = await inkboardEditor.save();
      await sleep(50);
      const banner = document.querySelector('#banner');
      return { ok, bannerVisible: !banner.hidden, text: banner.textContent, buttons: [...banner.querySelectorAll('button')].map(b => b.textContent) };
    })()`);
    result.conflict = conflict;
    if (conflict.ok !== false || !conflict.bannerVisible || conflict.buttons.length < 3) errors.push(`conflict: ${JSON.stringify(conflict)}`);
    await shot('editor-conflict');

    // playlist tab + language switch to English
    const pl = await evaluate(`(async () => {
      const sleep = (ms) => new Promise(r => setTimeout(r, ms));
      document.querySelector('#tab-playlist').click();
      await sleep(100);
      const entries = document.querySelectorAll('.playlist-entry').length;
      document.querySelector('#pl-0-addwin').click(); // add a time window to the first page
      await sleep(50);
      const dirty = document.querySelector('.playlist-actions .btn-primary').disabled === false;
      const sel = document.querySelector('#lang-select');
      sel.value = 'en';
      sel.dispatchEvent(new Event('change'));
      await sleep(300);
      const banner = document.querySelector('#banner');
      return { entries, dirty, lang: document.documentElement.lang, tab: document.querySelector('#tab-playlist').textContent,
        bannerVisible: !banner.hidden, bannerText: banner.querySelector('p').textContent, bannerButtons: banner.querySelectorAll('button').length };
    })()`);
    result.playlist = pl;
    if (pl.entries < 1 || !pl.dirty || pl.lang !== 'en') errors.push(`playlist: ${JSON.stringify(pl)}`);
    if (!pl.bannerVisible || pl.bannerButtons < 3 || /Seite|geändert/.test(pl.bannerText)) errors.push(`language switch: conflict banner not relabelled: ${JSON.stringify(pl)}`);
    await shot('playlist-en', true);

    // session expiry: unsaved change -> 401 on save -> in-page re-login dialog -> save works, nothing lost
    const sess = await evaluate(`(async () => {
      const sleep = (ms) => new Promise(r => setTimeout(r, ms));
      const until = async (fn, t = 5000) => { const end = Date.now() + t; while (Date.now() < end) { const v = fn(); if (v) return v; await sleep(50); } throw new Error('timeout: ' + fn); };
      document.querySelector('#tab-layout').click();
      await inkboardEditor.reloadPage();
      await until(() => document.body.dataset.dirty === '0');
      const w = inkboardEditor.state.widgets[0];
      w.config = { ...w.config, showDate: !w.config.showDate };
      inkboardEditor.changed();
      await sleep(600); // draft autosave is debounced
      const draftKeys = Object.keys(localStorage).filter((k) => k.startsWith('inkboard.editor.draft.'));
      inkboardEditor.mock.expireSession();
      const savePromise = inkboardEditor.save();
      const dlg = await until(() => document.querySelector('#relogin-dialog[open]'));
      const urlBefore = location.href;
      document.querySelector('#relogin-pw').value = 'admin';
      dlg.querySelector('button[value="login"]').click();
      await until(() => !document.querySelector('#relogin-dialog'));
      await savePromise.catch(() => {});
      const stillDirty = document.body.dataset.dirty;
      const saved = await inkboardEditor.save();
      await until(() => document.body.dataset.dirty === '0');
      const draftsAfter = Object.keys(localStorage).filter((k) => k.startsWith('inkboard.editor.draft.')).length;
      return { draftKeys: draftKeys.length, stayed: location.href === urlBefore, stillDirty, saved, draftsAfter };
    })()`);
    result.session = sess;
    if (sess.draftKeys !== 1 || !sess.stayed || sess.stillDirty !== '1' || sess.saved !== true || sess.draftsAfter !== 0) errors.push(`session expiry: ${JSON.stringify(sess)}`);

    // draft survives a reload and is offered for restore (fresh mock = seed version on both loads)
    await navigate(`${base}/editor/index.html?mock=1&latency=20`);
    await waitFor('document.body.dataset.ready === "1"', 20000);
    await evaluate(`(async () => {
      const w = inkboardEditor.state.widgets[0];
      w.config = { ...w.config, showDate: !w.config.showDate };
      inkboardEditor.changed();
      await new Promise((r) => setTimeout(r, 600));
      return true;
    })()`);
    dialogs.length = 0;
    await navigate(`${base}/editor/index.html?mock=1&latency=20`);
    // (no assertion on beforeunload: Chrome only shows it after a user gesture on that page)
    await waitFor('document.body.dataset.ready === "1"', 20000);
    const restore = await waitFor(`(() => { const b = document.querySelector('#banner'); return !b.hidden && b.querySelectorAll('button').length >= 3 && b.textContent; })()`, 8000).catch(() => null);
    if (!restore) errors.push('draft: no restore offer after reload');
    else {
      await shot('draft-restore');
      const restored = await evaluate(`(async () => {
        document.querySelector('#banner .btn-primary').click();
        await new Promise((r) => setTimeout(r, 100));
        return document.body.dataset.dirty;
      })()`);
      if (restored !== '1') errors.push('draft: restore did not bring back the unsaved change');
    }
    if (jsErrors.length) errors.push(...jsErrors.map((e) => `js: ${String(e).split('\n')[0]}`));
  } catch (e) {
    errors.push(String(e && e.stack ? e.stack.split('\n').slice(0, 3).join(' | ') : e));
    try {
      await shot('error');
    } catch {
      /* ignore */
    }
  } finally {
    // reset the stored language for the next viewport
    await send('Runtime.evaluate', { expression: 'try { localStorage.clear() } catch {}' }).catch(() => {});
    await cdp.send('Target.closeTarget', { targetId });
  }
  return result;
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
