// Headless check of the PWA section "Aufgaben"/"To-dos" against a RUNNING Inkboard (scripts/run-local.sh),
// at Pixel 6a, iPhone 17 Pro Max and desktop viewports, over plain HTTP on a non-localhost host name
// (insecure context, like http://truenas:8080). No npm: Chrome over the DevTools protocol.
//
//   node [--experimental-websocket] scripts/browser-check-todos.mjs http://localhost:8091 <admin password>
//
// The password is the current admin password. On a fresh installation pass the bootstrap password and
// set TODO_CHECK_NEW_PASSWORD: the check then performs the forced password change first.
// Creates two persons and some todos (left in place), drives quick add, check off, reorder, edit, a
// provoked 409 conflict (dialog), the language switch, and saves screenshots to target/todo-check/.
import { spawn } from 'node:child_process';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { VIEWPORTS } from './lib/browser.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUT = path.join(ROOT, 'target/todo-check');
const HOST = 'inkboard.test';
const [baseArg, password] = process.argv.slice(2);
if (!baseArg || !password) {
  console.error('usage: browser-check-todos.mjs <base url> <admin password>');
  process.exit(2);
}
const port = new URL(baseArg).port || '80';
const BASE = `http://${HOST}:${port}`;

// the shared viewports incl. user agents (Pixel = Android, iPhone = iOS), see scripts/lib/browser.mjs

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let annaId = null; // the person seeded by the first viewport; every viewport shows her list

function findChrome() {
  return [process.env.CHROME, '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    '/Applications/Chromium.app/Contents/MacOS/Chromium', '/usr/bin/google-chrome', '/usr/bin/chromium']
    .filter(Boolean).find((c) => existsSync(c));
}

function launch(bin, profile) {
  const proc = spawn(bin, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`,
    `--host-resolver-rules=MAP ${HOST} 127.0.0.1`, '--no-first-run', '--no-default-browser-check',
    '--disable-background-networking', '--disable-component-update', '--hide-scrollbars', 'about:blank'],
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
    proc.on('exit', (code) => reject(new Error(`Chrome exited ${code}`)));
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
    } else if (msg.method) {
      listeners.forEach((l) => l(msg));
    }
  });
  return {
    ws,
    send: (method, params = {}, sessionId) => {
      const n = ++id;
      ws.send(JSON.stringify({ id: n, method, params, sessionId }));
      return new Promise((resolve, reject) => pending.set(n, { resolve, reject }));
    },
    on: (fn) => listeners.push(fn),
  };
}

// runs in the page: API calls with the session's CSRF token
const PAGE_API = `
  window.__api = async (method, path, body, headers = {}) => {
    const session = await (await fetch('/api/admin/session')).json();
    const response = await fetch('/api' + path, { method, credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': session.csrfToken || 'x', ...headers },
      body: body === undefined ? undefined : JSON.stringify(body) });
    const text = await response.text();
    return { status: response.status, json: text ? JSON.parse(text) : null };
  };`;

async function main() {
  const bin = findChrome();
  if (!bin) {
    console.log('No Chrome found (CHROME=...)');
    process.exit(2);
  }
  await mkdir(OUT, { recursive: true });
  const profile = await mkdtemp(path.join(tmpdir(), 'inkboard-todo-chrome-'));
  const chrome = await launch(bin, profile);
  const cdp = await connect(chrome.wsUrl);
  let failed = false;
  try {
    let seeded = false;
    for (const vp of VIEWPORTS) {
      const errors = await viewport(cdp, vp, !seeded);
      seeded = true;
      failed ||= errors.length > 0;
      console.log(`${errors.length ? 'FAIL' : 'PASS'} ${vp.name}`);
      errors.forEach((e) => console.log('   - ' + e));
    }
  } finally {
    await Promise.race([cdp.send('Browser.close').catch(() => {}), sleep(3000)]);
    if (chrome.proc.exitCode === null) chrome.proc.kill('SIGKILL');
    await rm(profile, { recursive: true, force: true });
  }
  process.exit(failed ? 1 : 0);
}

async function viewport(cdp, vp, seed) {
  const errors = [];
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const send = (m, p) => cdp.send(m, p, sessionId);
  const jsErrors = [];
  cdp.on((msg) => {
    if (msg.sessionId !== sessionId) return;
    if (msg.method === 'Runtime.exceptionThrown') jsErrors.push(msg.params.exceptionDetails?.exception?.description ?? msg.params.exceptionDetails?.text);
    if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') jsErrors.push('console.error ' + msg.params.args.map((a) => a.value ?? a.description).join(' '));
  });
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: vp.width, height: vp.height, deviceScaleFactor: vp.dpr, mobile: vp.mobile });
  if (vp.mobile) await send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
  if (vp.ua) {
    await send('Emulation.setUserAgentOverride', { userAgent: vp.ua, platform: vp.platform,
      ...(vp.uaMetadata ? { userAgentMetadata: vp.uaMetadata } : {}) });
  }
  if (vp.safeArea) await send('Emulation.setSafeAreaInsetsOverride', { insets: vp.safeArea }).catch(() => {});
  const evaluate = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
    return r.result.value;
  };
  const waitFor = async (expression, timeout = 15000) => {
    const end = Date.now() + timeout;
    while (Date.now() < end) {
      const v = await evaluate(expression).catch(() => undefined);
      if (v) return v;
      await sleep(100);
    }
    throw new Error('timeout waiting for ' + expression);
  };
  const shot = async (label) => {
    const m = await send('Page.getLayoutMetrics');
    const size = m.cssContentSize ?? m.contentSize;
    const { data } = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: true,
      clip: { x: 0, y: 0, width: vp.width, height: Math.min(Math.ceil(size.height), 4000), scale: 1 } });
    await writeFile(path.join(OUT, `${vp.name}-${label}.png`), Buffer.from(data, 'base64'));
  };
  try {
    await send('Page.navigate', { url: `${BASE}/` });
    await waitFor('document.readyState === "complete"');
    await evaluate(PAGE_API + 'true');
    const login = await evaluate(`(async () => {
      const r = await __api('POST', '/admin/login', { username: 'admin', password: ${JSON.stringify(password)} });
      if (r.status === 200 && r.json.passwordChangeRequired && ${JSON.stringify(process.env.TODO_CHECK_NEW_PASSWORD ?? '')}) {
        const c = await __api('POST', '/admin/password', { currentPassword: ${JSON.stringify(password)}, newPassword: ${JSON.stringify(process.env.TODO_CHECK_NEW_PASSWORD ?? '')} });
        return c.status;
      }
      return r.status;
    })()`);
    if (login !== 200) throw new Error('login failed: ' + login);
    if (seed) {
      const seeded = await evaluate(`(async () => {
        const anna = (await __api('POST', '/admin/persons', { name: 'Anna' })).json;
        const ben = (await __api('POST', '/admin/persons', { name: 'Ben' })).json;
        const d = (n) => { const x = new Date(); x.setDate(x.getDate() + n); return x.getFullYear() + '-' + String(x.getMonth() + 1).padStart(2, '0') + '-' + String(x.getDate()).padStart(2, '0'); };
        const todos = [
          { personId: anna.id, title: 'Zahnarzttermin für Ben vereinbaren', priority: 'high', due: { date: d(-1) } },
          { personId: anna.id, title: 'Bücherei: Bücher zurückgeben', due: { date: d(0), time: '18:00' }, notes: 'Ausweis nicht vergessen' },
          { personId: anna.id, title: 'Überweisung für die Klassenfahrt nach Füssen inklusive Busfahrt und Übernachtungen' },
          { personId: ben.id, title: 'Fahrradschloss reparieren', due: { date: d(2) } },
          { personId: null, title: 'Einkaufen: Milch, Brötchen, Äpfel' },
        ];
        for (const t of todos) await __api('POST', '/admin/todos', t);
        localStorage.setItem('inkboard.todos.list', anna.id);
        return anna.id;
      })()`);
      if (!seeded) throw new Error('seeding failed');
      annaId = seeded;
    } else {
      await evaluate(`localStorage.setItem('inkboard.todos.list', ${JSON.stringify(annaId)}); true`);
    }
    await evaluate(`localStorage.setItem('inkboard.language', 'de'); true`).catch(() => {});
    // a full load (not just a hash change), so the app starts with the session the login created
    await send('Page.navigate', { url: `${BASE}/?check=${vp.name}#/todos` });
    await waitFor('document.readyState === "complete"');
    await evaluate(PAGE_API + 'true');
    await waitFor('document.querySelectorAll(".todo-item").length > 0 && document.querySelectorAll(".todo-tab").length >= 3');
    const layout = await evaluate(`(() => ({
      secure: window.isSecureContext,
      overflowX: document.documentElement.scrollWidth > window.innerWidth + 1,
      minTap: Math.min(...[...document.querySelectorAll('.todo-check, .todo-actions button, .todo-add button')].map((b) => b.getBoundingClientRect().height)),
      overdue: document.querySelectorAll('.todo-item.overdue').length,
      tabs: document.querySelectorAll('.todo-tab').length,
    }))()`);
    if (layout.secure !== false) errors.push('expected an insecure context');
    if (layout.overflowX) errors.push('horizontal overflow');
    if (vp.mobile && layout.minTap < 44) errors.push('tap target below 44 px: ' + layout.minTap);
    if (layout.overdue < 1) errors.push('no overdue item highlighted');
    await shot('list');

    // quick add
    const added = await evaluate(`(async () => {
      const before = document.querySelectorAll('.todo-list:not(.todo-done) .todo-item').length;
      const input = document.querySelector('#todo-new-title');
      input.value = 'Geschenk für Oma Käthe besorgen ${vp.name}';
      document.querySelector('.todo-add').requestSubmit();
      const end = Date.now() + 5000;
      while (Date.now() < end && document.querySelectorAll('.todo-list:not(.todo-done) .todo-item').length === before) await new Promise((r) => setTimeout(r, 50));
      return document.querySelectorAll('.todo-list:not(.todo-done) .todo-item').length - before;
    })()`);
    if (added !== 1) errors.push('quick add did not add one item: ' + added);

    // move the new (last) item up
    const moved = await evaluate(`(async () => {
      const titles = () => [...document.querySelectorAll('.todo-list:not(.todo-done) .todo-title')].map((e) => e.textContent);
      const before = titles();
      const rows = document.querySelectorAll('.todo-list:not(.todo-done) .todo-item');
      rows[rows.length - 1].querySelector('[aria-label]:not(.todo-check)').click();
      const end = Date.now() + 5000;
      while (Date.now() < end && JSON.stringify(titles()) === JSON.stringify(before)) await new Promise((r) => setTimeout(r, 50));
      const after = titles();
      return after[after.length - 2] === before[before.length - 1];
    })()`);
    if (!moved) errors.push('moving up did not reorder');

    // check off the first item
    const checked = await evaluate(`(async () => {
      const before = document.querySelectorAll('.todo-list:not(.todo-done) .todo-item').length;
      // the item this viewport added (keeps the seeded overdue items for the other viewports)
      [...document.querySelectorAll('.todo-list:not(.todo-done) .todo-item')]
        .find((li) => li.querySelector('.todo-title').textContent.endsWith('${vp.name}')).querySelector('.todo-check').click();
      const end = Date.now() + 5000;
      while (Date.now() < end && document.querySelectorAll('.todo-list:not(.todo-done) .todo-item').length === before) await new Promise((r) => setTimeout(r, 50));
      return before - document.querySelectorAll('.todo-list:not(.todo-done) .todo-item').length;
    })()`);
    if (checked !== 1) errors.push('check off did not remove the item from the open list');
    await evaluate(`(async () => { const c = document.querySelector('#todo-show-done'); c.checked = true; c.dispatchEvent(new Event('change')); return true; })()`);
    const strike = await evaluate(`getComputedStyle(document.querySelector('.todo-done .todo-title')).textDecorationLine`);
    if (!String(strike).includes('line-through')) errors.push('done item not struck through');
    await shot('done');

    // edit form
    await evaluate(`document.querySelector('.todo-list:not(.todo-done) .todo-actions button:last-child').click(); true`);
    await waitFor('document.querySelector(".todo-edit")');
    await shot('edit');

    // conflict: change the item behind the UI's back, then save from the open form
    const conflict = await evaluate(`(async () => {
      const id = document.querySelector('.todo-edit input').id.split('-')[2];
      const item = (await __api('GET', '/admin/todos/' + id)).json;
      await __api('PUT', '/admin/todos/' + id, { title: item.title + ' (anderes Handy)' }, { 'If-Match': '"' + item.version + '"' });
      document.querySelector('.todo-edit input').value = 'Meine Änderung';
      document.querySelector('.todo-edit').requestSubmit();
      const end = Date.now() + 5000;
      while (Date.now() < end && !document.querySelector('.modal')) await new Promise((r) => setTimeout(r, 50));
      const modal = document.querySelector('.modal');
      return modal && { text: modal.textContent, buttons: modal.querySelectorAll('button').length };
    })()`);
    if (!conflict || conflict.buttons !== 2 || !conflict.text.includes('anderes Handy')) errors.push('conflict dialog: ' + JSON.stringify(conflict));
    await shot('conflict');
    if (conflict) {
      const resolved = await evaluate(`(async () => {
        document.querySelector('.modal button.link').click();
        const end = Date.now() + 5000;
        while (Date.now() < end && ![...document.querySelectorAll('.todo-title')].some((e) => e.textContent === 'Meine Änderung')) await new Promise((r) => setTimeout(r, 50));
        return [...document.querySelectorAll('.todo-title')].some((e) => e.textContent === 'Meine Änderung');
      })()`);
      if (!resolved) errors.push('"save my change anyway" did not save');
    }

    // English
    await evaluate(`(async () => { const s = document.querySelector('#language'); s.value = 'en'; s.dispatchEvent(new Event('change')); return true; })()`);
    await waitFor(`document.querySelector('.todos h1') && document.querySelector('.todos h1').textContent === 'To-dos'`);
    await shot('en');
    await evaluate(`(async () => { const s = document.querySelector('#language'); s.value = 'de'; s.dispatchEvent(new Event('change')); return true; })()`);
    if (jsErrors.length) errors.push(...jsErrors.map((e) => 'js: ' + String(e).split('\n')[0]));
  } catch (e) {
    errors.push(String(e.stack ?? e).split('\n').slice(0, 2).join(' | '));
    await shot('error').catch(() => {});
  } finally {
    await cdp.send('Target.closeTarget', { targetId });
  }
  return errors;
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
