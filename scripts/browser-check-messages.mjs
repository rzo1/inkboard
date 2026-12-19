// Headless browser check of the "Nachrichten / Messages" section against a RUNNING Inkboard (real API,
// real renderer), without npm: Chrome driven over the DevTools protocol with Node's built-in WebSocket.
//
// For the Pixel 6a (412x915) and iPhone 17 Pro Max (440x956) viewports, plus desktop:
//  1. logs in (on a fresh installation: changes the bootstrap password first),
//  2. creates demo messages through the API (once),
//  3. screenshots the list and the editor with its live preview (DE and EN),
//  4. drives the WYSIWYG editor: types, formats with the toolbar and a shortcut, pastes hostile HTML,
//     picks an addressee person (touch-sized chips, no horizontal overflow), saves, and checks the stored
//     document model (JSON, sanitized, never HTML) and the addressees through the API.
// Screenshots go to target/frontend-check/messages-*.png.
//
// Plain HTTP on a non-localhost host name (inkboard.test -> 127.0.0.1), so the page is NOT a secure
// context, like Inkboard on http://truenas:8080. The script asserts window.isSecureContext === false.
//
// Usage: scripts/browser-check-messages.sh [BASE_URL]   (default http://localhost:8080)
//   INKBOARD_PASSWORD   current admin password (or the bootstrap password on a fresh installation)
//   INKBOARD_NEW_PASSWORD  new password if the bootstrap password must be changed (default: generated)
import { spawn } from 'node:child_process';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUT = path.join(ROOT, 'target/frontend-check');
const HOST = 'inkboard.test';
const target = new URL(process.argv[2] || 'http://localhost:8080');
const BASE = `http://${HOST}:${target.port || 80}`;
let password = process.env.INKBOARD_PASSWORD || '';
const newPassword = process.env.INKBOARD_NEW_PASSWORD || `check-${Date.now().toString(36)}-messages`;

const VIEWPORTS = [
  { name: 'pixel-6a', width: 412, height: 915, dpr: 2.625, mobile: true,
    ua: 'Mozilla/5.0 (Linux; Android 16; Pixel 6a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36' },
  { name: 'iphone-17-pro-max', width: 440, height: 956, dpr: 3, mobile: true,
    ua: 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Mobile/15E148 Safari/604.1' },
  { name: 'desktop', width: 1280, height: 900, dpr: 1, mobile: false, ua: null },
];

const DEMO = [
  { title: 'Willkommen', tags: ['gruss'], content: { paragraphs: [
    { align: 'center', runs: [{ text: 'Willkommen ', bold: true, size: 'XL' }, { text: 'zuhause!', bold: true, italic: true, size: 'XL' }] },
    { runs: [{ text: 'Schön, dass ihr da seid. Im ' }, { text: 'Kühlschrank', underline: true }, { text: ' steht Kuchen.' }] },
    { bullet: true, runs: [{ text: 'Schuhe bitte ausziehen' }] },
    { bullet: true, runs: [{ text: 'WLAN: ' }, { text: 'Gäste-Netz', bold: true }] },
    { align: 'right', runs: [{ text: '– Anna & Ben ♥', italic: true }] },
  ] } },
  { title: 'Geburtstag', tags: ['gruss'], schedule: { from: '2026-12-06', until: '2026-12-06', days: [], start: null, end: null },
    content: { paragraphs: [{ align: 'center', runs: [{ text: '♥ Alles Gute zum Geburtstag, Mama! ♥', bold: true, size: 'XL' }] }] } },
  { title: 'Morgens', tags: ['morgen'], enabled: false, schedule: { days: ['MON', 'TUE', 'WED', 'THU', 'FRI'], start: '06:00', end: '09:00' },
    content: { paragraphs: [{ runs: [{ text: 'Guten Morgen ☀ Brotdosen nicht vergessen!', size: 'L' }] }] } },
];

function findChrome() {
  return [process.env.CHROME, '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    '/Applications/Chromium.app/Contents/MacOS/Chromium', '/usr/bin/google-chrome', '/usr/bin/chromium',
    path.join(homedir(), 'Library/Caches/ms-playwright/chromium_headless_shell-1248/chrome-headless-shell-mac-arm64/chrome-headless-shell'),
  ].filter(Boolean).find((c) => existsSync(c)) ?? null;
}

function launchChrome(bin, profile) {
  const proc = spawn(bin, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`,
    `--host-resolver-rules=MAP ${HOST} ${target.hostname === 'localhost' ? '127.0.0.1' : target.hostname}`,
    '--no-first-run', '--no-default-browser-check', '--disable-background-networking', '--disable-component-update',
    '--disable-sync', '--hide-scrollbars', '--mute-audio', 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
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
    proc.on('exit', (code) => reject(new Error(`Chrome exited (${code}): ${buf.slice(-500)}`)));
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
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function openPage(cdp, vp) {
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const send = (m, p) => cdp.send(m, p, sessionId);
  const errors = [];
  cdp.listeners.push((msg) => {
    if (msg.sessionId !== sessionId) return;
    if (msg.method === 'Page.javascriptDialogOpening') cdp.send('Page.handleJavaScriptDialog', { accept: true }, sessionId).catch(() => {});
    if (msg.method === 'Runtime.exceptionThrown') errors.push(msg.params.exceptionDetails?.exception?.description ?? msg.params.exceptionDetails?.text);
    if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') errors.push(`console.error: ${msg.params.args.map((a) => a.value ?? a.description).join(' ')}`);
    // Parsing pasted HTML in the inert document makes Chrome report (and block) its inline handlers and
    // style attributes under the page's CSP; nothing runs. Expected for the hostile paste below.
    if (msg.method === 'Log.entryAdded' && /Content Security Policy/.test(msg.params.entry.text)
        && msg.params.entry.stackTrace?.callFrames?.[0]?.functionName === 'sanitizedTransfer') return;
    // 401 of the session probe before the login is expected
    if (msg.method === 'Log.entryAdded' && msg.params.entry.level === 'error' && !/favicon|\/api\/admin\/session/.test(msg.params.entry.url ?? '')
        && !/status of 401/.test(msg.params.entry.text)) errors.push(`log: ${msg.params.entry.text} ${msg.params.entry.url ?? ''}:${msg.params.entry.lineNumber ?? '?'} ${JSON.stringify(msg.params.entry.stackTrace?.callFrames?.slice(0, 3) ?? [])}`);
  });
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Log.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: vp.width, height: vp.height, deviceScaleFactor: vp.dpr, mobile: vp.mobile });
  if (vp.mobile) await send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
  if (vp.ua) await send('Emulation.setUserAgentOverride', { userAgent: vp.ua });
  const evaluate = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw new Error(`${expression.slice(0, 80)}: ${r.exceptionDetails.exception?.description ?? r.exceptionDetails.text}`);
    return r.result.value;
  };
  const waitFor = async (expression, ms = 15000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await evaluate(expression).catch(() => false)) return;
      await sleep(100);
    }
    throw new Error(`timeout waiting for ${expression}`);
  };
  const shot = async (name, full = false) => {
    let clip;
    if (full) {
      const { contentSize } = await send('Page.getLayoutMetrics');
      clip = { x: 0, y: 0, width: vp.width, height: Math.min(Math.ceil(contentSize.height), 6000), scale: 1 };
    }
    const { data } = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: full, ...(clip ? { clip } : {}) });
    const file = path.join(OUT, `messages-${vp.name}-${name}.png`);
    await writeFile(file, Buffer.from(data, 'base64'));
    return file;
  };
  return { send, evaluate, waitFor, shot, errors, close: () => cdp.send('Target.closeTarget', { targetId }) };
}

// in-page API helper (same cookie and CSRF as the app)
const API = `window.__api = async (method, path, body) => {
  const s = await (await fetch('/api/admin/session', {credentials: 'same-origin'})).json();
  const r = await fetch('/api' + path, {method, credentials: 'same-origin', headers: {'Content-Type': 'application/json', 'X-CSRF-Token': s.csrfToken || ''}, body: body === undefined ? undefined : JSON.stringify(body)});
  const text = await r.text();
  return {status: r.status, body: text ? JSON.parse(text) : null};
};`;

async function login(page) {
  await page.evaluate(API);
  const session = await page.evaluate(`fetch('/api/admin/session').then((r) => r.json())`);
  if (!session.authenticated) {
    const r = await page.evaluate(API + `__api('POST', '/admin/login', {username: 'admin', password: ${JSON.stringify(password)}})`);
    if (r.status !== 200) throw new Error(`login failed: HTTP ${r.status} (set INKBOARD_PASSWORD)`);
    if (r.body.passwordChangeRequired) {
      const c = await page.evaluate(API + `__api('POST', '/admin/password', {currentPassword: ${JSON.stringify(password)}, newPassword: ${JSON.stringify(newPassword)}})`);
      if (c.status !== 200) throw new Error(`password change failed: HTTP ${c.status}`);
      password = newPassword;
      console.log('Changed the bootstrap password (INKBOARD_NEW_PASSWORD or a generated one).');
    }
  }
}

async function seed(page) {
  const list = await page.evaluate(API + `__api('GET', '/admin/messages')`);
  const titles = new Set(list.body.map((m) => m.title));
  for (const message of DEMO) {
    if (!titles.has(message.title)) {
      const r = await page.evaluate(API + `__api('POST', '/admin/messages', ${JSON.stringify(message)})`);
      if (r.status !== 201) throw new Error(`seeding ${message.title}: HTTP ${r.status} ${JSON.stringify(r.body)}`);
    }
  }
  const persons = await page.evaluate(API + `__api('GET', '/admin/persons')`);
  for (const [name, shortLabel] of [['Anna', 'AN'], ['Ben', 'BE']]) {
    if (!persons.body.some((p) => p.name === name)) {
      const r = await page.evaluate(API + `__api('POST', '/admin/persons', ${JSON.stringify({ name, shortLabel })})`);
      if (r.status !== 201) throw new Error(`seeding person ${name}: HTTP ${r.status} ${JSON.stringify(r.body)}`);
    }
  }
  const targets = await page.evaluate(API + `__api('GET', '/admin/targets')`);
  if (!targets.body.some((t) => t.name === 'Flur (Check)')) {
    await page.evaluate(API + `__api('POST', '/admin/targets', {name: 'Flur (Check)', withDefaultPage: true})`);
  }
  const all = await page.evaluate(API + `__api('GET', '/admin/messages')`);
  return all.body.find((m) => m.title === 'Willkommen').id;
}

async function runViewport(cdp, vp, first) {
  const page = await openPage(cdp, vp);
  const problems = [];
  const files = [];
  try {
    await page.send('Page.navigate', { url: `${BASE}/index.html` });
    await page.waitFor(`document.readyState === 'complete' && document.getElementById('app').childElementCount > 0`);
    if (await page.evaluate('window.isSecureContext')) problems.push('expected a non-secure context (plain HTTP)');
    await page.evaluate(`localStorage.setItem('inkboard.language', 'de')`);
    await login(page);
    const welcomeId = first ? await seed(page) : (await page.evaluate(API + `__api('GET', '/admin/messages')`)).body.find((m) => m.title === 'Willkommen').id;

    // list
    // a real load after the API login (a hash change alone keeps the logged-out screen)
    await page.send('Page.navigate', { url: `${BASE}/index.html?loaded=${Date.now()}#/messages` });
    // thumbnails load lazily: the first one is in view
    await page.waitFor(`document.querySelectorAll('.msg-card img').length >= 3 && document.querySelector('.msg-card img').complete && document.querySelector('.msg-card img').naturalWidth > 0`);
    if (!(await page.evaluate(`document.querySelector('nav a[aria-current=page]').textContent === 'Nachrichten'`))) problems.push('nav: Nachrichten not current');
    files.push(await page.shot('list-de', true));

    // editor of the welcome message, with the preview
    await page.evaluate(`location.hash = '#/messages/${welcomeId}'`);
    await page.waitFor(`document.querySelector('.preview-image') && document.querySelector('.preview-image').naturalWidth > 0`);
    files.push(await page.shot('editor-de'));
    files.push(await page.shot('editor-de-full', true));
    // the sticky toolbar stays visible while scrolling through a long text
    await page.evaluate(`window.scrollTo(0, document.querySelector('.rt-area').getBoundingClientRect().top + window.scrollY + 40)`);
    await sleep(150);
    const toolbarTop = await page.evaluate(`document.querySelector('.rt-toolbar').getBoundingClientRect().top`);
    if (toolbarTop < -1 || toolbarTop > 80) problems.push(`toolbar not sticky (top ${toolbarTop})`);

    // English
    await page.evaluate(`(async () => { const s = document.getElementById('language'); s.value = 'en'; s.dispatchEvent(new Event('change')); })()`);
    await page.waitFor(`document.querySelector('nav a[aria-current=page]')?.textContent === 'Messages' && document.querySelector('.preview-image')?.naturalWidth > 0`);
    await page.evaluate('window.scrollTo(0, 0)');
    files.push(await page.shot('editor-en'));
    await page.evaluate(`(async () => { const s = document.getElementById('language'); s.value = 'de'; s.dispatchEvent(new Event('change')); })()`);
    await page.waitFor(`document.querySelector('nav a[aria-current=page]')?.textContent === 'Nachrichten'`);

    // drive the editor: new message
    await page.evaluate(`location.hash = '#/messages/new'`);
    await page.waitFor(`document.querySelector('.rt-area') !== null`);
    const title = `Check ${vp.name}`;
    await page.evaluate(`(() => { const i = document.querySelector('.msg-editor input[type=text]'); i.value = ${JSON.stringify(title)}; i.dispatchEvent(new Event('input')); })()`);
    await page.evaluate(`document.querySelector('.rt-area').focus()`);
    await page.send('Input.insertText', { text: 'Hallo ' });
    // bold via the toolbar for the next word
    await page.evaluate(`document.querySelector('button[data-command=bold]').click()`);
    await page.send('Input.insertText', { text: 'Welt' });
    if (await page.evaluate(`document.querySelector('button[data-command=bold]').getAttribute('aria-pressed')`) !== 'true') {
      problems.push('toolbar: bold not shown as active inside bold text');
    }
    await page.evaluate(`document.querySelector('button[data-command=bold]').click()`);
    await page.send('Input.insertText', { text: ' ♥' });
    // new paragraph, centered, size XL via the toolbar, italic via the keyboard shortcut
    await page.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, text: '\r' });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
    await page.evaluate(`document.querySelector('button[data-command=align][data-value=center]').click()`);
    await page.evaluate(`document.querySelector('button[data-command=size][data-value=XL]').click()`);
    // the shortcut is Cmd on Apple platforms (as the page sees them), Ctrl elsewhere
    const isMacPage = await page.evaluate(`/Mac|iPhone|iPad/.test(navigator.platform || navigator.userAgent)`);
    await page.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: 'i', code: 'KeyI', windowsVirtualKeyCode: 73, modifiers: isMacPage ? 4 : 2 });
    await page.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'i', code: 'KeyI', windowsVirtualKeyCode: 73, modifiers: isMacPage ? 4 : 2 });
    await page.send('Input.insertText', { text: 'Groß' });
    const state = await page.evaluate(`Object.fromEntries([...document.querySelectorAll('.rt-toolbar button[aria-pressed=true]')].map((b) => [b.dataset.command + (b.dataset.value ? ':' + b.dataset.value : ''), true]))`);
    for (const key of ['italic', 'size:XL', 'align:center']) if (!state[key]) problems.push(`toolbar state: ${key} not active (${JSON.stringify(state)})`);
    // paste hostile HTML: only text and whitelisted formatting arrive
    await page.evaluate(`(() => {
      const dt = new DataTransfer();
      dt.setData('text/html', '<p>Eingefügt <b>fett</b><img src=x onerror="window.__xss=1"><script>window.__xss=2<\\/script><span style="color:red;font-size:40px">rot</span></p>');
      dt.setData('text/plain', 'Eingefügt fett rot');
      document.querySelector('.rt-area').dispatchEvent(new ClipboardEvent('paste', {clipboardData: dt, bubbles: true, cancelable: true}));
    })()`);
    await page.waitFor(`document.querySelector('.preview-image')?.naturalWidth > 0`);
    await sleep(800); // the debounced preview of the last change
    await page.waitFor(`!document.querySelector('.preview-state').textContent`);
    // addressee picker: one chip per person, touch-sized, wrapping inside the viewport; pick Ben
    const benId = (await page.evaluate(API + `__api('GET', '/admin/persons')`)).body.find((p) => p.name === 'Ben').id;
    const chips = await page.evaluate(`[...document.querySelectorAll('.addressee-chip')].map((c) => {
      const r = c.getBoundingClientRect(); return {h: r.height, right: r.right, text: c.textContent}; })`);
    if (chips.length < 2) problems.push(`addressees: expected chips for the persons, got ${chips.length}`);
    for (const chip of chips) {
      if (chip.h < 44) problems.push(`addressees: chip "${chip.text}" only ${chip.h}px tall`);
      if (chip.right > vp.width + 1) problems.push(`addressees: chip "${chip.text}" leaves the viewport`);
    }
    if (await page.evaluate('document.documentElement.scrollWidth > window.innerWidth + 1')) {
      problems.push('editor: horizontal overflow');
    }
    await page.evaluate(`document.querySelector('.addressee-chip input[value="${benId}"]').click()`);
    await sleep(800); // the debounced preview with Ben's marker
    await page.waitFor(`!document.querySelector('.preview-state').textContent`);
    files.push(await page.shot('editor-new-de', true));
    if (await page.evaluate(`document.querySelector('.rt-area').querySelector('img,script,[style*=color],[onerror]') !== null`)) {
      problems.push('paste: forbidden markup in the editor');
    }
    if (await page.evaluate('window.__xss')) problems.push('paste: script executed');
    // save and check the stored model
    await page.evaluate(`document.querySelector('.msg-editor button[type=submit]').click()`);
    await page.waitFor(`location.hash === '#/messages' && document.querySelectorAll('.msg-card').length > 0`);
    const stored = (await page.evaluate(API + `__api('GET', '/admin/messages')`)).body.find((m) => m.title === title);
    if (!stored) {
      problems.push('saved message not found');
    } else {
      const json = JSON.stringify(stored.content);
      const expected = '{"version":1,"paragraphs":[{"runs":[{"text":"Hallo "},{"text":"Welt","bold":true},{"text":" ♥"}]},'
        // pasted text keeps its own (whitelisted) formatting: bold stays, color and font size are gone
        + '{"align":"center","runs":[{"text":"Groß","italic":true,"size":"XL"},{"text":"Eingefügt "},'
        + '{"text":"fett","bold":true},{"text":"rot"}]}]}';
      if (json !== expected) problems.push(`stored model differs:\n   got      ${json}\n   expected ${expected}`);
      if (/[<>]/.test(json)) problems.push('stored model contains markup characters');
      if (JSON.stringify(stored.addressees) !== JSON.stringify([String(benId)])) {
        problems.push(`stored addressees: ${JSON.stringify(stored.addressees)}, expected ["${benId}"]`);
      }
      await page.evaluate(API + `__api('DELETE', '/admin/messages/${stored.id}')`);
    }
  } catch (e) {
    problems.push(String(e && e.stack ? e.stack : e));
  } finally {
    problems.push(...page.errors);
    await page.close().catch(() => {});
  }
  return { problems, files };
}

async function main() {
  const bin = findChrome();
  if (!bin) {
    console.log('No Chrome/Chromium found (set CHROME=...).');
    process.exit(2);
  }
  if (typeof WebSocket === 'undefined') throw new Error('global WebSocket missing (Node 22+, or Node 20 with --experimental-websocket)');
  if (!password) {
    console.log('Set INKBOARD_PASSWORD (current admin password, or the bootstrap password on a fresh installation).');
    process.exit(2);
  }
  await mkdir(OUT, { recursive: true });
  const profile = await mkdtemp(path.join(tmpdir(), 'inkboard-chrome-'));
  const chrome = await launchChrome(bin, profile);
  const cdp = await Cdp.connect(chrome.wsUrl);
  let failed = false;
  try {
    console.log(`Browser: ${(await cdp.send('Browser.getVersion')).product}; Inkboard at ${target.origin} as ${BASE}`);
    let first = true;
    for (const vp of VIEWPORTS) {
      const { problems, files } = await runViewport(cdp, vp, first);
      first = false;
      failed ||= problems.length > 0;
      console.log(`${problems.length ? 'FAIL' : 'PASS'} ${vp.name}: ${files.map((f) => path.relative(ROOT, f)).join(', ')}`);
      for (const p of problems) console.log(`   - ${p}`);
    }
  } finally {
    await Promise.race([cdp.send('Browser.close').catch(() => {}), sleep(3000)]);
    cdp.ws.close();
    if (chrome.proc.exitCode === null) chrome.proc.kill('SIGKILL');
    await rm(profile, { recursive: true, force: true });
  }
  process.exit(failed ? 1 : 0);
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
