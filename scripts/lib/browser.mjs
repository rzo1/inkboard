// Shared helpers of the headless browser checks (scripts/browser-check-*.mjs): Chrome over the DevTools protocol,
// no npm. The checks run against a RUNNING Inkboard over plain HTTP on a non-localhost host name (insecure context,
// like http://truenas:8080), at the Pixel 6a, iPhone 17 Pro Max and desktop viewports.
import { spawn } from 'node:child_process';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

export const HOST = 'inkboard.test';

// User agents (plus client hints for the Pixel) as in browser-check-frontend/editor: without them desktop Chrome with
// touch emulation reports "Macintosh" + maxTouchPoints > 1, which pwa/install.js rightly classifies as iPadOS.
/** Hides visible position:fixed elements anchored at the viewport bottom (not dialogs); {@link UNHIDE_BOTTOM_FIXED} undoes it. */
export const HIDE_BOTTOM_FIXED = `(() => {
  for (const el of document.body.querySelectorAll('*')) {
    if (el.closest('dialog')) continue;
    const s = getComputedStyle(el);
    if (s.position !== 'fixed' || s.visibility === 'hidden' || s.display === 'none') continue;
    const r = el.getBoundingClientRect();
    if (r.height > 0 && r.bottom >= innerHeight - 1 - innerHeight * 0.25 && r.top > innerHeight * 0.4) {
      el.dataset.shotHidden = '';
      el.style.setProperty('visibility', 'hidden', 'important');
    }
  }
  return true;
})()`;
export const UNHIDE_BOTTOM_FIXED = `(() => { for (const el of document.querySelectorAll('[data-shot-hidden]')) { el.style.removeProperty('visibility'); delete el.dataset.shotHidden; } return true; })()`;

export const VIEWPORTS = [
  { name: 'pixel-6a', width: 412, height: 915, dpr: 2.625, mobile: true, safeArea: { top: 24, bottom: 16, left: 0, right: 0 },
    ua: 'Mozilla/5.0 (Linux; Android 16; Pixel 6a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36',
    platform: 'Linux armv8l',
    uaMetadata: { brands: [{ brand: 'Google Chrome', version: '142' }, { brand: 'Chromium', version: '142' }, { brand: 'Not_A Brand', version: '24' }],
      fullVersion: '142.0.0.0', platform: 'Android', platformVersion: '16.0.0', architecture: '', model: 'Pixel 6a', mobile: true } },
  { name: 'iphone-17-pro-max', width: 440, height: 956, dpr: 3, mobile: true, safeArea: { top: 62, bottom: 34, left: 0, right: 0 },
    ua: 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Mobile/15E148 Safari/604.1',
    platform: 'iPhone' },
  { name: 'desktop', width: 1280, height: 900, dpr: 1, mobile: false },
];

export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** The base URL with the host name replaced by HOST (mapped to 127.0.0.1 in Chrome). */
export function checkBase(baseArg) {
  const port = new URL(baseArg).port || '80';
  return `http://${HOST}:${port}`;
}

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
    send: (method, params = {}, sessionId) => {
      const n = ++id;
      ws.send(JSON.stringify({ id: n, method, params, sessionId }));
      return new Promise((resolve, reject) => pending.set(n, { resolve, reject }));
    },
    on: (fn) => listeners.push(fn),
  };
}

/** Runs in the page: API calls with the session's CSRF token. */
export const PAGE_API = `
  window.__api = async (method, path, body, headers = {}) => {
    const session = await (await fetch('/api/admin/session')).json();
    const response = await fetch('/api' + path, { method, credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': session.csrfToken || 'x', ...headers },
      body: body === undefined ? undefined : JSON.stringify(body) });
    const text = await response.text();
    let json = null;
    try { json = text ? JSON.parse(text) : null; } catch (e) { json = text; }
    return { status: response.status, json };
  };`;

/**
 * Runs {@code check(page, vp)} for every viewport (default {@link VIEWPORTS}) in its own tab and prints PASS/FAIL per
 * viewport. {@code page}
 * offers evaluate, waitFor, shot, navigate, login, send (raw DevTools command in the tab) and errors (push failures
 * there). Exit status 1 on any failure. Options: {@code exit: false} returns whether anything failed instead of
 * exiting; {@code consoleErrors: false} leaves console errors to the check (it collects them itself per page).
 */
export async function runViewports(outDir, check, viewports = VIEWPORTS, { exit = true, consoleErrors = true } = {}) {
  const bin = findChrome();
  if (!bin) {
    console.log('No Chrome found (CHROME=...)');
    process.exit(2);
  }
  await mkdir(outDir, { recursive: true });
  const profile = await mkdtemp(path.join(tmpdir(), 'inkboard-check-chrome-'));
  const chrome = await launch(bin, profile);
  const cdp = await connect(chrome.wsUrl);
  let failed = false;
  try {
    let index = 0;
    for (const vp of viewports) {
      const errors = await viewport(cdp, vp, outDir, index++, check, consoleErrors);
      failed ||= errors.length > 0;
      console.log(`${errors.length ? 'FAIL' : 'PASS'} ${vp.name}`);
      errors.forEach((e) => console.log('   - ' + e));
    }
  } finally {
    await Promise.race([cdp.send('Browser.close').catch(() => {}), sleep(3000)]);
    if (chrome.proc.exitCode === null) chrome.proc.kill('SIGKILL');
    await rm(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
  }
  if (!exit) return failed;
  process.exit(failed ? 1 : 0);
}

async function viewport(cdp, vp, outDir, index, check, consoleErrors = true) {
  const errors = [];
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const send = (m, p) => cdp.send(m, p, sessionId);
  const jsErrors = [];
  const dialogs = [];
  cdp.on((msg) => {
    if (msg.sessionId !== sessionId) return;
    if (msg.method === 'Runtime.exceptionThrown') jsErrors.push(msg.params.exceptionDetails?.exception?.description ?? msg.params.exceptionDetails?.text);
    if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') jsErrors.push('console.error ' + msg.params.args.map((a) => a.value ?? a.description).join(' '));
    if (msg.method === 'Page.javascriptDialogOpening') {
      dialogs.push(msg.params.message);
      send('Page.handleJavaScriptDialog', { accept: true }).catch(() => {});
    }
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
  /**
   * Full page up to {@code maxHeight} CSS px; {@code scale} multiplies the device pixel ratio of the file; {@code dir}
   * overrides the output directory; {@code viewportOnly} captures the visible viewport (fixed bars where they are).
   */
  const shot = async (label, { maxHeight = 4000, scale = 1, dir = outDir, viewportOnly = false } = {}) => {
    const m = await send('Page.getLayoutMetrics');
    const size = m.cssContentSize ?? m.contentSize;
    // a stitched full-page capture paints position:fixed bars anchored at the bottom of the viewport (tab bar, save
    // bar, quick-add bar) once at the ORIGINAL viewport bottom, i.e. in the middle of the page over the content:
    // hide them for this file when the page is taller than the viewport (top bars land at the top, where they belong)
    const hide = !viewportOnly && Math.ceil(size.height) > vp.height;
    // ...which only holds at scrollY 0: a page scrolled before the capture (the meal plan scrolls to today) would get
    // its app bar, a sticky bar and a focused skip link painted at the scroll position, over the content. So: top of
    // the page, no focus ring, and one frame for the styles to apply before the capture; the scroll position is
    // restored afterwards.
    let scrolled = null;
    if (hide) {
      scrolled = await evaluate(`(() => { const y = scrollY; document.activeElement?.blur?.(); window.scrollTo({ top: 0, left: 0, behavior: 'instant' }); return y; })()`);
      await evaluate(HIDE_BOTTOM_FIXED);
      // behavior 'instant': the UI sets scroll-behavior: smooth (without reduced motion), and a smooth scroll is still
      // on its way while the capture runs
      // a smooth scroll still running (e.g. from a focus() just before) can move the page again: hold it at the top
      // until it stayed there for three frames
      await evaluate(`new Promise((r) => { let still = 0, n = 0; const tick = () => {
        if (window.scrollY !== 0) { still = 0; window.scrollTo({ top: 0, left: 0, behavior: 'instant' }); } else still += 1;
        if (still >= 3 || ++n > 60) r(true); else requestAnimationFrame(tick); }; requestAnimationFrame(tick); })`);
    }
    let data;
    try {
      ({ data } = viewportOnly
        ? await send('Page.captureScreenshot', { format: 'png' })
        : await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: true,
          clip: { x: 0, y: 0, width: vp.width, height: Math.min(Math.ceil(size.height), maxHeight), scale } }));
    } finally {
      if (hide) {
        await evaluate(UNHIDE_BOTTOM_FIXED).catch(() => {});
        if (scrolled) await evaluate(`window.scrollTo({ top: ${Number(scrolled)}, left: 0, behavior: 'instant' }), true`).catch(() => {});
      }
    }
    await mkdir(dir, { recursive: true });
    await writeFile(path.join(dir, `${vp.name}-${label}.png`), Buffer.from(data, 'base64'));
  };
  const navigate = async (url) => {
    await send('Page.navigate', { url });
    await waitFor('document.readyState === "complete"');
    await evaluate(PAGE_API + 'true');
  };
  /** Logs in with the password; on a fresh installation changes it to newPassword first. */
  const login = async (base, password, newPassword) => {
    await navigate(`${base}/`);
    const status = await evaluate(`(async () => {
      const r = await __api('POST', '/admin/login', { username: 'admin', password: ${JSON.stringify(password)} });
      if (r.status === 200 && r.json.passwordChangeRequired && ${JSON.stringify(newPassword ?? '')}) {
        const c = await __api('POST', '/admin/password', { currentPassword: ${JSON.stringify(password)}, newPassword: ${JSON.stringify(newPassword ?? '')} });
        return c.status;
      }
      return r.status;
    })()`);
    if (status !== 200) throw new Error('login failed: ' + status);
  };
  /** Layout checks common to every page: insecure context, no horizontal overflow, header below the safe area. */
  const layout = async (label) => {
    const result = await evaluate(`(() => {
      // the header that must clear the status bar: the admin UI's app bar, the login card, the editor's chrome header
      const bar = document.querySelector('#ui-shell:not([hidden]) #ui-appbar') || document.querySelector('#ui-auth:not([hidden])') || document.querySelector('.ui-chrome');
      const style = bar ? getComputedStyle(bar) : null;
      // the inset the browser applies (emulated by Emulation.setSafeAreaInsetsOverride where Chrome supports it)
      const probe = document.createElement('div');
      probe.style.cssText = 'position:absolute;visibility:hidden;padding-top:env(safe-area-inset-top, 0px)';
      document.body.append(probe);
      const inset = parseFloat(getComputedStyle(probe).paddingTop) || 0;
      probe.remove();
      return { secure: window.isSecureContext, sw: 'serviceWorker' in navigator && navigator.serviceWorker.controller !== null,
        overflowX: document.documentElement.scrollWidth > window.innerWidth + 1,
        barPadTop: style ? parseFloat(style.paddingTop) : null, inset };
    })()`);
    if (result.secure !== false) errors.push(label + ': expected an insecure context');
    if (result.sw) errors.push(label + ': a service worker controls the page in an insecure context');
    if (result.overflowX) errors.push(label + ': horizontal overflow');
    if (result.barPadTop !== null && result.barPadTop < result.inset) {
      errors.push(`${label}: header padding ${result.barPadTop} px is inside the top safe area (${result.inset} px)`);
    }
    return result;
  };
  try {
    await check({ evaluate, waitFor, shot, navigate, login, layout, send, errors, dialogs, first: index === 0 }, vp);
    if (consoleErrors && jsErrors.length) errors.push(...jsErrors.map((e) => 'js: ' + String(e).split('\n')[0]));
  } catch (e) {
    errors.push(String(e.stack ?? e).split('\n').slice(0, 2).join(' | '));
    await shot('error').catch(() => {});
  } finally {
    await cdp.send('Target.closeTarget', { targetId });
  }
  return errors;
}

/**
 * Runs in the page (after PAGE_API): {@code __jpeg(name, variant, w, h)} paints a synthetic color picture (sky,
 * sun, hills; no real photo, no personal data) and returns it as a JPEG File; {@code __pngFile(name)} a PNG File
 * (for the rejection path); {@code __uploadPhoto(file)} posts it raw like the photo section does.
 */
export const PAGE_PHOTOS = `
  window.__jpeg = (name, variant = 0, w = 1600, h = 1200, type = 'image/jpeg') => new Promise((resolve) => {
    const c = document.createElement('canvas');
    c.width = w; c.height = h;
    const g = c.getContext('2d');
    const skies = [['#1d3b8b', '#f6a04d'], ['#5aa9e6', '#e3f2fd'], ['#2b1b4f', '#d96c75']];
    const [top, bottom] = skies[variant % skies.length];
    const sky = g.createLinearGradient(0, 0, 0, h * 0.7);
    sky.addColorStop(0, top); sky.addColorStop(1, bottom);
    g.fillStyle = sky; g.fillRect(0, 0, w, h);
    g.fillStyle = '#fff4c2'; g.beginPath(); g.arc(w * (0.3 + 0.2 * variant), h * 0.35, h * 0.09, 0, 2 * Math.PI); g.fill();
    const hills = ['#2f5d34', '#3f7a3c', '#1f3d24'];
    hills.forEach((color, i) => {
      g.fillStyle = color; g.beginPath(); g.moveTo(0, h);
      for (let x = 0; x <= w; x += w / 40) g.lineTo(x, h * (0.62 + 0.08 * i) + Math.sin(x / w * (5 + i * 2) + variant) * h * 0.05);
      g.lineTo(w, h); g.fill();
    });
    c.toBlob((blob) => resolve(new File([blob], name, { type })), type, 0.9);
  });
  window.__pngFile = (name) => window.__jpeg(name, 0, 64, 48, 'image/png');
  window.__uploadPhoto = async (file) => {
    const session = await (await fetch('/api/admin/session')).json();
    const r = await fetch('/api/admin/photo/photos', { method: 'POST', credentials: 'same-origin',
      headers: { 'Content-Type': file.type || 'application/octet-stream', 'X-CSRF-Token': session.csrfToken || 'x' }, body: file });
    let json = null;
    try { json = await r.json(); } catch (e) { json = null; }
    return { status: r.status, json };
  };`;
