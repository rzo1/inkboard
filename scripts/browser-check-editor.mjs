// Headless browser check of the layout editor (M7) against a RUNNING Inkboard (real API, real renderer), without
// npm: Chrome driven over the DevTools protocol with Node's built-in WebSocket.
//
// For the Pixel 6a (412x915) and iPhone 17 Pro Max (440x956) viewports, plus desktop:
//  1. logs in (on a fresh installation: changes the bootstrap password first) and seeds two persons, a target
//     "Küche (Editor-Check)" with a demo page "Morgen" (widgets of all modules) and a page per viewport,
//  2. opens the editor from the admin UI's device detail (#/devices/<id>, "Layout bearbeiten"),
//  3. checks the palette (every widget type of the server, grouped by module with translated headings) and the
//     generic config form of every type (no unsupported field type, person and multi-person pickers present),
//  4. adds widgets through the palette (the bottom sheet on phones), edits a config field, saves, and checks the
//     stored layout through the API; the live preview is the server's PNG,
//  3b. every select option the generic form produces is accepted by the server (widget preview validation),
//  5. playlist tab: shows the date range, exclusive mode and window refresh stored through the API, adds a time
//     window to another page, asks the server's "what shows when" check, saves, checks through the API that every
//     field survived the save, and that the editor's check shows the exclusive note from the server's answer,
//  6. screenshots (layout, inspector, playlist; DE, plus EN on desktop) to target/frontend-check/editor-*.png.
//
// Plain HTTP on a non-localhost host name (inkboard.test -> 127.0.0.1), so the page is NOT a secure context,
// like Inkboard on http://truenas:8080. The script asserts window.isSecureContext === false.
//
// Usage: scripts/browser-check-editor.sh [BASE_URL]   (default http://localhost:8080)
//   INKBOARD_PASSWORD      current admin password (or the bootstrap password on a fresh installation)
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
// date range, exclusive flag and per-window refresh of the "Abend" page (outside the 12:30 check below)
const V7_RULES = { validFrom: '2026-12-01', validUntil: '2026-12-31', exclusive: true };
const V7_WINDOWS = [{ start: '16:00', end: '20:00', days: ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'], refreshMinutes: 5 }];
const target = new URL(process.argv[2] || 'http://localhost:8080');
const BASE = `http://${HOST}:${target.port || 80}`;
let password = process.env.INKBOARD_PASSWORD || '';
const newPassword = process.env.INKBOARD_NEW_PASSWORD || `check-${Date.now().toString(36)}-editor`;
const TARGET_NAME = 'Küche (Editor-Check)';
const MODULES = ['core', 'calendar', 'mealplan', 'messages', 'todo', 'transit', 'weather', 'wifi'];

const VIEWPORTS = [
  { name: 'pixel-6a', width: 412, height: 915, dpr: 2.625, mobile: true,
    ua: 'Mozilla/5.0 (Linux; Android 16; Pixel 6a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36' },
  { name: 'iphone-17-pro-max', width: 440, height: 956, dpr: 3, mobile: true,
    ua: 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Mobile/15E148 Safari/604.1' },
  { name: 'desktop', width: 1440, height: 900, dpr: 1, mobile: false, ua: null },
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
    // 401 of the session probe before the login is expected; a widget preview of an unconfigured widget answers 400
    if (msg.method === 'Log.entryAdded' && msg.params.entry.level === 'error' && !/favicon|\/api\/admin\/session/.test(msg.params.entry.url ?? '')
        && !/status of (401|400)/.test(msg.params.entry.text)) errors.push(`log: ${msg.params.entry.text} ${msg.params.entry.url ?? ''}`);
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
    const file = path.join(OUT, `editor-${vp.name}-${name}.png`);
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
  let parsed = null;
  try { parsed = text ? JSON.parse(text) : null; } catch { parsed = text; }
  return {status: r.status, body: parsed};
};`;
const api = (page, method, p, body) => page.evaluate(`${API} __api(${JSON.stringify(method)}, ${JSON.stringify(p)}${body === undefined ? '' : `, ${JSON.stringify(body)}`})`);

async function login(page) {
  await page.evaluate(API);
  const session = await page.evaluate(`fetch('/api/admin/session').then((r) => r.json())`);
  if (!session.authenticated) {
    const r = await api(page, 'POST', '/admin/login', { username: 'admin', password });
    if (r.status !== 200) throw new Error(`login failed: HTTP ${r.status} (set INKBOARD_PASSWORD)`);
    if (r.body.passwordChangeRequired) {
      const c = await api(page, 'POST', '/admin/password', { currentPassword: password, newPassword });
      if (c.status !== 200) throw new Error(`password change failed: HTTP ${c.status}`);
      password = newPassword;
      console.log('Changed the bootstrap password (INKBOARD_NEW_PASSWORD or a generated one).');
    }
  }
}

const w = (type, x, y, wd, ht, config = {}) => ({ type, x, y, w: wd, h: ht, config });

/** Persons, the check target and its demo page "Morgen" (once). */
async function seed(page) {
  const persons = (await api(page, 'GET', '/admin/persons')).body;
  for (const [name, shortLabel] of [['Anna', 'AN'], ['Ben', 'BE']]) {
    if (!persons.some((p) => p.name === name)) {
      const r = await api(page, 'POST', '/admin/persons', { name, shortLabel });
      if (r.status !== 201) throw new Error(`seeding person ${name}: HTTP ${r.status} ${JSON.stringify(r.body)}`);
    }
  }
  let t = (await api(page, 'GET', '/admin/targets')).body.find((x) => x.name === TARGET_NAME);
  if (!t) {
    const r = await api(page, 'POST', '/admin/targets', { name: TARGET_NAME, latitude: 49.07, longitude: 9.15 });
    if (r.status !== 201) throw new Error(`seeding target: HTTP ${r.status} ${JSON.stringify(r.body)}`);
    t = r.body;
    const ids = (await api(page, 'GET', '/admin/persons')).body.map((p) => p.id);
    const morning = (await api(page, 'POST', `/admin/targets/${t.id}/pages`, { name: 'Morgen', widgets: [
      w('core.clock', 0, 0, 9, 2), w('core.battery', 9, 0, 3, 2),
      w('calendar.agenda', 0, 2, 6, 6, { persons: ids }), w('weather.current', 6, 2, 6, 3),
      w('todo.list', 6, 5, 6, 3), w('mealplan.week', 0, 8, 12, 5),
      w('core.text', 0, 13, 12, 3, { text: 'Brotdosen nicht vergessen!' }),
    ] })).body;
    if (!morning?.id) throw new Error(`seeding page: ${JSON.stringify(morning)}`);
    const evening = await api(page, 'POST', `/admin/targets/${t.id}/pages`, { name: 'Abend', widgets: [
      w('core.clock', 0, 0, 12, 2), w('mealplan.week', 0, 2, 12, 8), w('messages.message', 0, 10, 12, 6),
    ] });
    if (evening.status !== 201) throw new Error(`seeding page: ${JSON.stringify(evening.body)}`);
    const pl = (await api(page, 'GET', `/admin/targets/${t.id}/playlist`)).body;
    pl.entries.find((e) => e.pageId === morning.id).windows = [{ start: '06:00', end: '09:00', days: ['MON', 'TUE', 'WED', 'THU', 'FRI'] }];
    pl.entries.find((e) => e.pageId === evening.body.id).windows = [{ start: '16:00', end: '20:00', days: ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'] }];
    const saved = await api(page, 'PUT', `/admin/targets/${t.id}/playlist`, pl);
    if (saved.status !== 200) throw new Error(`seeding playlist: ${JSON.stringify(saved.body)}`);
  }
  return t.id;
}

async function runViewport(cdp, vp, first) {
  const page = await openPage(cdp, vp);
  const problems = [];
  const files = [];
  try {
    await page.send('Page.navigate', { url: `${BASE}/` });
    await page.waitFor(`document.readyState === 'complete' && document.body.dataset.ready === '1'`, 20000);
    if (await page.evaluate('window.isSecureContext')) problems.push('expected a non-secure context (plain HTTP)');
    await page.evaluate(`localStorage.setItem('inkboard.language', 'de'); localStorage.removeItem('inkboard.editor.last')`);
    await login(page);
    const targetId = first ? await seed(page) : (await api(page, 'GET', '/admin/targets')).body.find((x) => x.name === TARGET_NAME).id;
    const pages = (await api(page, 'GET', `/admin/targets/${targetId}/pages`)).body;
    const morning = pages.find((p) => p.name === 'Morgen');
    const own = (await api(page, 'POST', `/admin/targets/${targetId}/pages`, { name: `Check ${vp.name}` })).body;
    // core V7 fields stored through the API: the editor must show them and keep them on an unrelated save
    // (regression 2026-12-19: lib/api.js dropped them, every editor save reset them to null/false)
    const evening = pages.find((p) => p.name === 'Abend');
    {
      const pl = (await api(page, 'GET', `/admin/targets/${targetId}/playlist`)).body;
      const e = pl.entries.find((x) => x.pageId === evening.id);
      Object.assign(e, V7_RULES);
      e.windows = V7_WINDOWS.map((w) => ({ ...w }));
      const r = await api(page, 'PUT', `/admin/targets/${targetId}/playlist`, pl);
      if (r.status !== 200) throw new Error(`storing V7 playlist fields: HTTP ${r.status} ${JSON.stringify(r.body)}`);
    }

    // 1. from the admin UI's device detail into the editor
    const editorLink = `[...document.querySelectorAll('#ui-view a[href*="editor/index.html?"]')].find((a) => new URL(a.href).searchParams.get('target') === ${JSON.stringify(String(targetId))} && !new URL(a.href).searchParams.has('page'))`;
    await page.send('Page.navigate', { url: `${BASE}/?loaded=${Date.now()}#/devices/${encodeURIComponent(targetId)}` });
    await page.waitFor(`!!${editorLink}`, 20000);
    const href = await page.evaluate(`${editorLink}.href`);
    const navLink = await page.evaluate(`!!document.querySelector('#ui-sidebar a[href$="#/editor"]')`);
    if (!navLink) problems.push('nav: no link to the layout editor');
    await page.send('Page.navigate', { url: `${href}&page=${encodeURIComponent(morning.id)}` });
    await page.waitFor(`document.body.dataset.ready === '1'`, 20000);
    if (await page.evaluate(`window.inkboardEditor.state.target.id`) !== targetId) problems.push('editor: ?target= not honoured');
    await page.waitFor(`document.querySelector('.page-preview-img')?.naturalWidth > 0`, 20000);
    if (await page.evaluate('document.documentElement.scrollWidth > window.innerWidth + 1')) problems.push('editor: horizontal overflow');
    files.push(await page.shot('layout-de'));
    files.push(await page.shot('layout-de-full', true));

    // 2. palette: every widget type of the server, grouped by module, translated headings
    const types = (await api(page, 'GET', '/admin/widget-types')).body;
    const palette = await page.evaluate(`[...new Set([...document.querySelectorAll('#palette-sheet-body .palette-item')].map((b) => b.dataset.type))]`);
    const missing = types.map((x) => x.id).filter((id) => !palette.includes(id));
    if (missing.length) problems.push(`palette: missing ${missing.join(', ')}`);
    const modules = [...new Set(types.map((x) => x.module))];
    for (const m of MODULES) if (!modules.includes(m)) problems.push(`server: no widget type of module ${m}`);
    const headings = await page.evaluate(`[...document.querySelectorAll('#palette-sheet-body .palette-group h3')].map((h) => h.textContent)`);
    if (headings.length !== modules.length) problems.push(`palette: ${headings.length} groups for ${modules.length} modules`);
    for (const h of headings) if (MODULES.includes(h)) problems.push(`palette: untranslated group heading "${h}"`);

    // 3. the generic config form of every type: no unsupported field, persons offered
    const forms = await page.evaluate(`(async () => {
      const { renderConfigForm } = await import('/lib/forms.js');
      const { mergeWithDefaults } = await import('/lib/form-model.js');
      const ed = window.inkboardEditor.state;
      const i18n = { lang: 'de', t: (k) => k };
      const out = [];
      for (const type of ed.types) {
        const box = document.createElement('div');
        renderConfigForm(box, { schema: type.configSchema, values: mergeWithDefaults(type.configSchema, {}), persons: ed.persons, i18n });
        out.push({ id: type.id, fieldTypes: type.configSchema.fields.map((f) => f.type),
          readonly: box.querySelectorAll('.field-readonly').length, controls: box.querySelectorAll('input, select, textarea').length,
          personChecks: box.querySelectorAll('.field-group input[type=checkbox]').length });
      }
      return out;
    })()`);
    const fieldTypes = new Set(forms.flatMap((f) => f.fieldTypes));
    for (const f of forms) {
      if (f.readonly) problems.push(`form ${f.id}: ${f.readonly} unsupported field(s)`);
      if (f.fieldTypes.length && !f.controls) problems.push(`form ${f.id}: no controls`);
    }
    // person pickers: the calendar, todo and transit widgets filter by persons
    if (!fieldTypes.has('multi-person')) problems.push('no widget type uses a multi-person field');
    if (!forms.some((f) => f.personChecks >= 2)) problems.push('no form offers the two persons as checkboxes');

    // 3b. what the generic form produces is what the SERVER accepts: for every type, choose an option of every select
    // field through the form's own <select> (first option, then the "" option where the server offers one, else the
    // last one) and let the server validate the resulting config (widget preview). Regression 2026-12-19: the form
    // turned the server's "" options (photo.daily album "all albums", wifi.qr network "none") into null and offered a
    // client-side "(none)" = null for optional selects; the server accepts only option values, so saving failed.
    if (first) {
      const configs = await page.evaluate(`(async () => {
        const { renderConfigForm } = await import('/lib/forms.js');
        const ed = window.inkboardEditor.state;
        const i18n = { lang: 'de', t: (k) => k };
        const out = [];
        for (const type of ed.types) {
          const selects = type.configSchema.fields.filter((f) => f.type === 'select' && (f.options || []).length);
          if (!selects.length) continue;
          for (const pick of ['first', 'emptyOrLast']) {
            const box = document.createElement('div');
            let latest = null;
            renderConfigForm(box, { schema: type.configSchema, values: {}, persons: ed.persons, i18n, onChange: (v) => { latest = v; } });
            for (const f of selects) {
              const values = f.options.map((o) => String(o.value));
              const value = pick === 'first' ? values[0] : (values.includes('') ? '' : values[values.length - 1]);
              const select = box.querySelector('select[name="' + f.key + '"]');
              if (!select) { out.push({ type: type.id, error: 'no select for ' + f.key }); continue; }
              const index = [...select.options].findIndex((o) => o.value === value && !o.disabled);
              if (index < 0) { out.push({ type: type.id, error: f.key + ': option "' + value + '" not selectable' }); continue; }
              select.selectedIndex = index;
              select.dispatchEvent(new Event('change', { bubbles: true }));
            }
            out.push({ type: type.id, pick, w: type.defaultSize.w, h: type.defaultSize.h, config: latest });
          }
        }
        return out;
      })()`);
      for (const c of configs) {
        if (c.error) {
          problems.push(`form ${c.type}: ${c.error}`);
          continue;
        }
        const r = await api(page, 'POST', `/admin/targets/${targetId}/widget-preview.png`, { type: c.type, w: c.w, h: c.h, config: c.config });
        if (r.status !== 200) problems.push(`form ${c.type} (${c.pick}): server rejects ${JSON.stringify(c.config)}: HTTP ${r.status} ${JSON.stringify(r.body)}`);
      }
    }

    // 4. add widgets through the palette, configure, save
    await page.evaluate(`(async () => {
      const ed = window.inkboardEditor;
      const own = ${JSON.stringify(own.id)};
      // switch the page through the page list (as a user would)
      const btn = [...document.querySelectorAll('#page-list .page-select')].find((b) => b.textContent.includes(${JSON.stringify(own.name)}));
      if (!btn) throw new Error('page not in the page list');
      if (!document.getElementById('pages-details').open) document.querySelector('#pages-details summary').click();
      btn.click();
    })()`);
    await page.waitFor(`window.inkboardEditor.state.pageId === ${JSON.stringify(own.id)} && window.inkboardEditor.state.widgets.length === 0`);
    const add = async (typeId) => {
      if (vp.mobile) {
        await page.evaluate(`document.getElementById('add-widget-btn').click()`);
        await page.waitFor(`document.getElementById('palette-sheet').open`);
        await page.evaluate(`document.querySelector('#palette-sheet-body .palette-item[data-type="${typeId}"]').click()`);
      } else {
        await page.evaluate(`document.querySelector('#palette-inline .palette-item[data-type="${typeId}"]').click()`);
      }
      await page.waitFor(`window.inkboardEditor.state.widgets.some((w) => w.type === '${typeId}')`);
    };
    for (const typeId of ['core.clock', 'todo.list', 'core.text']) await add(typeId);
    // the text widget is selected: its config form is in the inspector
    await page.waitFor(`document.querySelector('#inspector-body .config-form textarea, #inspector-body .config-form input[type=text]') !== null`);
    await page.evaluate(`(() => {
      const f = document.querySelector('#inspector-body .config-form textarea, #inspector-body .config-form input[type=text]');
      f.value = 'Hallo aus dem Editor-Check';
      f.dispatchEvent(new Event('input', { bubbles: true }));
      f.dispatchEvent(new Event('change', { bubbles: true }));
    })()`);
    await page.waitFor(`window.inkboardEditor.state.widgets.find((w) => w.type === 'core.text').config.text === 'Hallo aus dem Editor-Check'`);
    await page.waitFor(`document.querySelector('#inspector-body img')?.naturalWidth > 0`, 20000);
    if (vp.mobile) await page.evaluate(`document.getElementById('inspector').scrollIntoView()`);
    files.push(await page.shot('inspector-de'));
    await page.evaluate(`document.getElementById(${JSON.stringify(vp.mobile ? 'save-btn-mobile' : 'save-btn')}).click()`);
    await page.waitFor(`!window.inkboardEditor.isDirty() && !window.inkboardEditor.state.saving`);
    const layout = (await api(page, 'GET', `/admin/targets/${targetId}/pages/${own.id}/layout`)).body;
    const stored = layout.widgets.map((x) => x.type).sort().join(',');
    if (stored !== 'core.clock,core.text,todo.list') problems.push(`saved layout: ${stored}`);
    if (layout.widgets.find((x) => x.type === 'core.text')?.config.text !== 'Hallo aus dem Editor-Check') problems.push('saved layout: text config lost');
    if (layout.version !== 1) problems.push(`saved layout: version ${layout.version}`);
    await page.waitFor(`document.querySelector('.page-preview-img')?.naturalWidth > 0`, 20000);
    // the editor's preview is the server's device-sized PNG
    const size = await page.evaluate(`[document.querySelector('.page-preview-img').naturalWidth, document.querySelector('.page-preview-img').naturalHeight]`);
    if (size[0] !== 1072 || size[1] !== 1448) problems.push(`preview: ${size.join('x')} instead of 1072x1448`);

    // 5. playlist: a window for the own page, the server's check, save
    await page.evaluate(`document.getElementById('tab-playlist').click()`);
    await page.waitFor(`document.querySelectorAll('.playlist-entry').length >= 3`);
    const index = await page.evaluate(`[...document.querySelectorAll('.playlist-entry .entry-name')].findIndex((h) => h.textContent === ${JSON.stringify(own.name)})`);
    const eIndex = await page.evaluate(`[...document.querySelectorAll('.playlist-entry .entry-name')].findIndex((h) => h.textContent === 'Abend')`);
    const shown = await page.evaluate(`(() => {
      const v = (id) => document.getElementById(id)?.value ?? null;
      return { validFrom: v('pl-${eIndex}-validFrom'), validUntil: v('pl-${eIndex}-validUntil'), mode: v('pl-${eIndex}-mode'), refresh: v('pl-${eIndex}-w0-refresh') };
    })()`);
    const want = { validFrom: V7_RULES.validFrom, validUntil: V7_RULES.validUntil, mode: 'exclusive', refresh: String(V7_WINDOWS[0].refreshMinutes) };
    if (JSON.stringify(shown) !== JSON.stringify(want)) problems.push(`editor shows the stored V7 fields as ${JSON.stringify(shown)}, expected ${JSON.stringify(want)}`);
    await page.evaluate(`document.getElementById('pl-${index}-addwin').click()`);
    await page.waitFor(`document.getElementById('pl-${index}-w0-start') !== null`);
    await page.evaluate(`(() => {
      const set = (id, v) => { const i = document.getElementById(id); i.value = v; i.dispatchEvent(new Event('change', { bubbles: true })); };
      set('pl-${index}-w0-start', '12:00');
      set('pl-${index}-w0-end', '14:00');
      const c = document.getElementById('pl-check'); c.value = '2026-12-07T12:30'; c.dispatchEvent(new Event('change', { bubbles: true }));
    })()`);
    await page.waitFor(`document.querySelector('.checker-source') !== null`);
    const result = await page.evaluate(`document.querySelector('.checker-result').textContent`);
    if (!result.includes(own.name)) problems.push(`check: "${result}" does not name ${own.name}`);
    await page.evaluate(`document.querySelector('.playlist-checker').scrollIntoView({ block: 'end' })`);
    files.push(await page.shot('playlist-de'));
    await page.evaluate(`document.querySelector('.playlist-actions .btn-primary').click()`);
    await page.waitFor(`!window.inkboardEditor.playlist.isDirty()`);
    const pl = (await api(page, 'GET', `/admin/targets/${targetId}/playlist`)).body;
    const entry = pl.entries.find((e) => e.pageId === own.id);
    if (JSON.stringify(entry?.windows) !== JSON.stringify([{ start: '12:00', end: '14:00', days: ['MON', 'TUE', 'WED', 'THU', 'FRI'] }])) {
      problems.push(`saved playlist entry: ${JSON.stringify(entry)}`);
    }
    const kept = pl.entries.find((e) => e.pageId === evening.id);
    const keptRules = kept && { validFrom: kept.validFrom, validUntil: kept.validUntil, exclusive: kept.exclusive, windows: kept.windows };
    if (JSON.stringify(keptRules) !== JSON.stringify({ ...V7_RULES, windows: V7_WINDOWS })) {
      problems.push(`editor save lost V7 fields of "Abend": ${JSON.stringify(kept)}`);
    }
    const check = (await api(page, 'POST', `/admin/targets/${targetId}/playlist/check`, { at: '2026-12-07T12:30' })).body;
    if (!check.pageIds?.includes(own.id) || check.pageIds.includes(morning.id)) problems.push(`server check after save: ${JSON.stringify(check)}`);
    // the editor's check through the real API: inside the exclusive "Abend" window only that page shows, with the note
    await page.evaluate(`(() => { const c = document.getElementById('pl-check'); c.value = '2026-12-07T17:00'; c.dispatchEvent(new Event('change', { bubbles: true })); })()`);
    await page.waitFor(`document.querySelector('.checker-source') !== null && document.querySelector('.checker-result').textContent.includes('Abend')`);
    const exclusiveNote = await page.evaluate(`[...document.querySelectorAll('.checker-note')].map((p) => p.textContent).join(' | ')`);
    if (!exclusiveNote) problems.push('check at 17:00: the server result shows no exclusive note');

    if (!vp.mobile) {
      // English
      await page.evaluate(`document.getElementById('tab-layout').click()`);
      await page.evaluate(`(() => { const s = document.getElementById('lang-select'); s.value = 'en'; s.dispatchEvent(new Event('change')); })()`);
      await page.waitFor(`document.getElementById('tab-layout').textContent === 'Layout' && document.querySelector('#palette-inline .palette-group h3')?.textContent === 'General'`);
      const btn = await page.evaluate(`[...document.querySelectorAll('#page-list .page-select')].find((b) => b.textContent.includes('Morgen')) !== undefined`);
      if (btn) {
        await page.evaluate(`[...document.querySelectorAll('#page-list .page-select')].find((b) => b.textContent.includes('Morgen')).click()`);
        await page.waitFor(`window.inkboardEditor.state.pageId === ${JSON.stringify(morning.id)}`);
        await page.waitFor(`document.querySelector('.page-preview-img')?.naturalWidth > 0`, 20000);
      }
      files.push(await page.shot('layout-en'));
      await page.evaluate(`(() => { const s = document.getElementById('lang-select'); s.value = 'de'; s.dispatchEvent(new Event('change')); })()`);
    }
    if (await page.evaluate('document.documentElement.scrollWidth > window.innerWidth + 1')) problems.push('editor: horizontal overflow at the end');
    await api(page, 'DELETE', `/admin/targets/${targetId}/pages/${own.id}`);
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
