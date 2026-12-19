// Headless check of the M8 web app polish against a RUNNING Inkboard, at Pixel 6a, iPhone 17 Pro Max and desktop
// viewports over plain HTTP (insecure context): the status page (device cards with telemetry, status badge and
// battery trend; data sources), the kindle-dash setup panel of a target (server URL, package download), the
// home-screen meta tags and manifest (served as application/manifest+json), the platform's "Add to Home Screen" hint
// (Android on the Pixel, iOS on the iPhone, none on desktop), the leave guard of the target, person, calendar and
// transit forms, no service worker, safe areas, no horizontal overflow. No npm.
//
//   node [--experimental-websocket] scripts/browser-check-status.mjs <base url> <admin password>
//
// On a fresh installation pass the bootstrap password and set STATUS_CHECK_NEW_PASSWORD. Creates a target
// "Flur (Status-Check)" (left in place) and fetches its Kindle image twice with telemetry. Screenshots in
// target/status-check/. Downloads are intercepted in the page (nothing is written to the download folder).
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkBase, runViewports } from './lib/browser.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUT = path.join(ROOT, 'target/status-check');
const [baseArg, password] = process.argv.slice(2);
if (!baseArg || !password) {
  console.error('usage: browser-check-status.mjs <base url> <admin password>');
  process.exit(2);
}
const BASE = checkBase(baseArg);
const NEW_PASSWORD = process.env.STATUS_CHECK_NEW_PASSWORD;
const TARGET = 'Flur (Status-Check)';
let targetId = null;

await runViewports(OUT, async (page, vp) => {
  const { evaluate, waitFor, shot, navigate, login, layout, errors, first } = page;
  await login(BASE, first ? password : (NEW_PASSWORD || password), NEW_PASSWORD);
  if (first) {
    targetId = await evaluate(`(async () => {
      const targets = (await __api('GET', '/admin/targets')).json;
      let target = targets.find((t) => t.name === ${JSON.stringify(TARGET)});
      let token;
      if (!target) {
        const r = await __api('POST', '/admin/targets', { name: ${JSON.stringify(TARGET)}, withDefaultPage: true });
        if (r.status !== 201) throw new Error('target: ' + r.status);
        target = r.json; token = r.json.accessToken;
      } else {
        token = (await __api('POST', '/admin/targets/' + target.id + '/token')).json.accessToken;
      }
      // two fetches like the kindle-dash script sends them (telemetry as query parameters)
      for (const battery of [64, 63]) {
        const q = 'token=' + encodeURIComponent(token) + '&battery=' + battery + '&charging=0&wifi=72&fw=5.16.2.1.1'
          + '&model=0G1&uptime=93784&script=2';
        const r = await fetch('/api/targets/' + target.id + '/image.png?' + q);
        if (r.status !== 200) throw new Error('kindle fetch: ' + r.status);
      }
      return target.id;
    })()`);
  }

  // home-screen meta tags and manifest (work over plain HTTP)
  await evaluate(`localStorage.removeItem('inkboard.installHint.dismissed'); true`);
  await navigate(`${BASE}/?check=${vp.name}#/status`);
  // the install hint of the platform: the harness sets the device's user agent (Pixel = Android, iPhone = iOS)
  const expectedHint = { 'pixel-6a': 'Startbildschirm', 'iphone-17-pro-max': 'Teilen' }[vp.name] ?? null;
  const hint = expectedHint
    ? await waitFor(`document.querySelector('#install-hint .install-hint')?.textContent`, 5000).catch(() => '')
    : await evaluate(`document.querySelector('#install-hint .install-hint')?.textContent ?? ''`);
  const ua = await evaluate('navigator.userAgent');
  if (vp.name === 'pixel-6a' && !/Android/.test(ua)) errors.push('Pixel 6a without an Android user agent: ' + ua);
  if (vp.name === 'iphone-17-pro-max' && !/iPhone/.test(ua)) errors.push('iPhone without an iOS user agent: ' + ua);
  if (expectedHint && !hint.includes(expectedHint)) errors.push(`install hint: expected "${expectedHint}", got "${hint}"`);
  if (vp.name === 'pixel-6a' && hint.includes('Teilen')) errors.push('Pixel 6a shows the iOS install hint');
  if (!expectedHint && hint) errors.push('desktop shows an install hint: ' + hint);
  const manifestType = await evaluate(`(async () => (await fetch('/manifest.webmanifest')).headers.get('Content-Type'))()`);
  if (!/^application\/manifest\+json/.test(manifestType || '')) errors.push('manifest Content-Type: ' + manifestType);
  const head = await evaluate(`(async () => {
    const meta = (name) => document.querySelector('meta[name="' + name + '"]')?.content ?? null;
    const viewport = meta('viewport') || '';
    const manifestHref = document.querySelector('link[rel="manifest"]')?.href;
    const manifest = manifestHref ? await (await fetch(manifestHref)).json() : null;
    return { viewportFit: viewport.includes('viewport-fit=cover'), capable: meta('apple-mobile-web-app-capable'),
      statusBar: meta('apple-mobile-web-app-status-bar-style'), title: meta('apple-mobile-web-app-title'),
      touchIcon: !!document.querySelector('link[rel="apple-touch-icon"]'),
      manifestIcons: manifest ? manifest.icons.length : 0, display: manifest?.display, start: manifest?.start_url,
      swRegistered: 'serviceWorker' in navigator ? (await navigator.serviceWorker.getRegistrations?.() ?? []).length : 0 };
  })()`);
  if (!head.viewportFit) errors.push('viewport meta without viewport-fit=cover');
  if (head.capable !== 'yes' || !head.statusBar || !head.title) errors.push('iOS web clip meta tags: ' + JSON.stringify(head));
  if (!head.touchIcon) errors.push('no apple-touch-icon');
  if (head.manifestIcons < 2 || head.display !== 'standalone') errors.push('manifest: ' + JSON.stringify(head));
  if (head.swRegistered) errors.push('a service worker was registered in an insecure context');

  // status page: the device card of the check target
  const card = `document.querySelector('.status-device[data-target=${JSON.stringify(targetId)}]')`;
  await waitFor(`${card}`);
  // a fresh server lists a data source only after its first background fetch (success or failure): reload the
  // status page (its own "reload" button) for a bounded time instead of reading it once right after the start
  await evaluate(`(async () => {
    const end = Date.now() + 60000;
    while (Date.now() < end && !document.querySelector('.card:not(.status-device)')) {
      document.querySelector('.section-head button.link')?.click();
      await new Promise((r) => setTimeout(r, 1000));
    }
  })()`);
  const status = await evaluate(`(() => {
    const c = ${card};
    const chart = c.querySelector('svg.trend polyline.trend-line');
    return { text: c.textContent, badge: c.querySelector('.badge')?.textContent, chart: !!chart,
      points: (chart?.getAttribute('points') || '').trim().split(/\\s+/).filter(Boolean).length,
      sources: document.querySelectorAll('.card:not(.status-device)').length };
  })()`);
  for (const expected of ['63', '5.16.2.1.1', 'Kindle Paperwhite 3', '72']) {
    if (!status.text.includes(expected)) errors.push(`status card lacks "${expected}"`);
  }
  if (!status.badge || !/Online/i.test(status.badge)) errors.push('status badge: ' + status.badge);
  // the history keeps one reading per interval: a device seen for the first time has one point, the chart needs two
  // (the chart itself is covered by editor/tests/status.test.js)
  if (status.chart ? status.points < 2 : !status.text.includes('noch zu wenige Messwerte')) {
    errors.push('battery trend: neither a chart nor the "too few readings" hint');
  }
  if (status.sources < 1) errors.push('no data source cards');
  // M9 battery review: refresh plan with quiet hours and the battery estimate (new target defaults)
  for (const expected of ['alle 30 Minuten', 'Nachtruhe 23:00–05:00', '36× pro Tag', 'Akku ≈ 30 Tage']) {
    if (!status.text.includes(expected)) errors.push(`status card lacks "${expected}"`);
  }
  await layout('status');
  await shot('status');

  // targets: refresh plan on the card, interval and quiet hours in the edit form
  await navigate(`${BASE}/?check=${vp.name}#/targets`);
  const targetCard = `[...document.querySelectorAll('.card')].find((c) => c.querySelector('h2')?.textContent === ${JSON.stringify(TARGET)})`;
  await waitFor(`${targetCard}`);
  const plan = await evaluate(`${targetCard}.querySelector('.refresh-plan')?.textContent || ''`);
  if (!plan.includes('alle 30 Minuten') || !plan.includes('Nachtruhe 23:00–05:00') || !plan.includes('Tage')) {
    errors.push('target card refresh plan: ' + plan);
  }
  const device = await evaluate(`${targetCard}.textContent`);
  if (!device.includes('WLAN 72 %') || !device.includes('FW 5.16.2.1.1')) errors.push('target card lacks Wi-Fi/firmware');
  await evaluate(`(() => { [...${targetCard}.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click(); return true; })()`);
  const prefix = `target-${targetId}-`;
  await waitFor(`document.getElementById(${JSON.stringify(prefix + 'quiet-start')})`);
  const form = await evaluate(`(() => {
    const byId = (id) => document.getElementById(${JSON.stringify(prefix)} + id);
    const refresh = byId('refresh');
    const quiet = byId('quiet');
    const row = byId('quiet-start').closest('.field-row');
    const before = { refresh: refresh.value, options: refresh.options.length, quiet: quiet.checked,
      start: byId('quiet-start').value, end: byId('quiet-end').value, shown: !row.hidden && row.offsetHeight > 0,
      minTap: Math.min(refresh.getBoundingClientRect().height, byId('quiet-start').getBoundingClientRect().height) };
    quiet.click();
    const hiddenAfterOff = row.hidden && row.offsetHeight === 0;
    quiet.click();
    return { ...before, hiddenAfterOff, shownAgain: !row.hidden };
  })()`);
  if (form.refresh !== '1800' || form.options < 10) errors.push('refresh select: ' + JSON.stringify(form));
  if (!form.quiet || form.start !== '23:00' || form.end !== '05:00' || !form.shown) errors.push('quiet hours: ' + JSON.stringify(form));
  if (!form.hiddenAfterOff || !form.shownAgain) errors.push('quiet hours toggle: ' + JSON.stringify(form));
  if (vp.mobile && form.minTap < 36) errors.push('target form controls too small: ' + form.minTap);
  await layout('target form');
  await evaluate(`document.getElementById(${JSON.stringify(prefix + 'quiet')}).scrollIntoView({block: 'center'}); true`);
  await shot('target-quiet-hours');
  await evaluate(`(() => { [...${targetCard}.querySelectorAll('button')].find((b) => b.textContent === 'Abbrechen').click(); return true; })()`);
  await waitFor(`!document.getElementById(${JSON.stringify(prefix + 'quiet')})`);
  await evaluate(`(() => { [...${targetCard}.querySelectorAll('button')].find((b) => b.textContent === 'Kindle einrichten').click(); return true; })()`);
  await waitFor(`document.querySelector('.kindle-dash')`);
  const panel = await evaluate(`(() => {
    const p = document.querySelector('.kindle-dash');
    return { server: p.querySelector('input[type=url]').value, links: [...p.querySelectorAll('a')].map((a) => a.href),
      buttons: p.querySelectorAll('.downloads button').length,
      minTap: Math.min(...[...p.querySelectorAll('.downloads button')].map((b) => b.getBoundingClientRect().height)) };
  })()`);
  if (panel.server !== BASE) errors.push('suggested server URL: ' + panel.server);
  if (panel.buttons !== 3) errors.push('download buttons: ' + panel.buttons);
  if (!panel.links.some((l) => l.includes('installing-kual'))) errors.push('no KUAL link');
  if (vp.mobile && panel.minTap < 44) errors.push('download tap target below 44 px: ' + panel.minTap);
  await layout('kindle setup');
  await evaluate(`document.querySelector('.kindle-dash').scrollIntoView(); true`);
  await shot('kindle-setup');
  // the package download: intercepted before the browser would save it
  const download = await evaluate(`(async () => {
    window.__downloads = [];
    window.__blobs = new Map();
    const createObjectURL = URL.createObjectURL;
    URL.createObjectURL = (blob) => { const url = createObjectURL(blob); window.__blobs.set(url, blob); return url; };
    const original = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () {
      if (this.download) { window.__downloads.push({ name: this.download, blob: window.__blobs.get(this.href) }); return; }
      return original.call(this);
    };
    document.querySelector('.kindle-dash .downloads button').click();
    const end = Date.now() + 10000;
    while (Date.now() < end && window.__downloads.length === 0 && !document.querySelector('.kindle-dash .message').textContent) {
      await new Promise((r) => setTimeout(r, 50));
    }
    const d = window.__downloads[0];
    if (!d) return { error: document.querySelector('.kindle-dash .message').textContent };
    const bytes = new Uint8Array(await d.blob.arrayBuffer());
    return { name: d.name, zip: bytes[0] === 0x50 && bytes[1] === 0x4b, size: bytes.length,
      info: document.querySelector('.kindle-dash [role=status]').textContent };
  })()`);
  if (!download.zip || download.name !== `inkboard-kindle-${targetId}.zip`) errors.push('package download: ' + JSON.stringify(download));
  // a wrong server URL is refused with a message, nothing is saved
  const refused = await evaluate(`(async () => {
    window.__downloads = [];
    const field = document.querySelector('.kindle-dash input[type=url]');
    field.value = 'http://truenas:8080/some/path';
    document.querySelector('.kindle-dash .downloads button').click();
    const end = Date.now() + 10000;
    while (Date.now() < end && !document.querySelector('.kindle-dash .message').textContent) await new Promise((r) => setTimeout(r, 50));
    return { message: document.querySelector('.kindle-dash .message').textContent, saved: window.__downloads.length };
  })()`);
  if (!refused.message || refused.saved) errors.push('a wrong server URL was not refused: ' + JSON.stringify(refused));

  // leave guard: unsaved input in the target, person, calendar and transit forms asks before the view is replaced
  await checkLeaveGuards(page, vp);

  // English
  await evaluate(`(async () => { const s = document.querySelector('#language'); s.value = 'en'; s.dispatchEvent(new Event('change')); return true; })()`);
  await navigate(`${BASE}/?check=${vp.name}#/status`);
  await waitFor(`${card} && ${card}.textContent.includes('Kindle Paperwhite 3')`);
  await layout('status en');
  await shot('status-en');
  await evaluate(`localStorage.setItem('inkboard.language', 'de'); true`);
});

/**
 * For each form: open the section, change a field, then navigate away through the hash. The shell must ask (window.confirm
 * stubbed to answer "no" and record the question) and stay; after the form is saved or left unchanged it must not ask.
 */
async function checkLeaveGuards(page, vp) {
  const { evaluate, waitFor, navigate, errors } = page;
  const cases = [
    { section: 'targets',
      field: `document.getElementById(${JSON.stringify(`target-${targetId}-name`)})`, value: 'Flur (geändert)' },
    { section: 'persons', field: `document.getElementById('new-person-name')`, value: 'Clara' },
    { section: 'calendars', field: `document.getElementById('cal-name-new')`, value: 'Schule' },
    { section: 'transit', field: `document.getElementById('tr-name-new')`, value: 'Clara Schule' },
  ];
  const card = `[...document.querySelectorAll('.card')].find((card) => card.querySelector('h2')?.textContent === ${JSON.stringify(TARGET)})`;
  const openTargetForm = async () => {
    await waitFor(card);
    await evaluate(`(() => { [...${card}.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click(); return true; })()`);
  };
  for (const c of cases) {
    // via another section: a navigation to the hash already shown would not re-render the view
    await navigate(`${BASE}/?check=${vp.name}#/status`);
    await navigate(`${BASE}/?check=${vp.name}#/${c.section}`);
    await waitFor(`document.querySelector('form')`);
    if (c.section === 'targets') {
      // open the target's edit form through its "Bearbeiten" button
      await openTargetForm();
    }
    await waitFor(c.field);
    const result = await evaluate(`(async () => {
      const asked = [];
      window.confirm = (text) => { asked.push(text); return false; };
      const wait = () => new Promise((r) => setTimeout(r, 150));
      // unchanged form: leaving does not ask
      location.hash = '#/status';
      await wait();
      const cleanLeft = location.hash === '#/status' && asked.length === 0;
      return { cleanLeft };
    })()`);
    if (!result.cleanLeft) errors.push(`${c.section}: leaving an unchanged form asked or stayed`);
    // back to the form, now with input
    await navigate(`${BASE}/?check=${vp.name}#/${c.section}`);
    await waitFor(`document.querySelector('form')`);
    if (c.section === 'targets') {
      await openTargetForm();
    }
    await waitFor(c.field);
    const dirty = await evaluate(`(async () => {
      const asked = [];
      window.confirm = (text) => { asked.push(text); return false; };
      const wait = () => new Promise((r) => setTimeout(r, 150));
      const field = ${c.field};
      field.value = ${JSON.stringify(c.value)};
      field.dispatchEvent(new Event('input', { bubbles: true }));
      location.hash = '#/status';
      await wait();
      const stayed = location.hash === '#/${c.section}' && !!${c.field} && ${c.field}.value === ${JSON.stringify(c.value)};
      const askedOnce = asked.length === 1 && /ungespeichert|unsaved|verwerfen/i.test(asked[0]);
      // now answer "yes": the view is left
      window.confirm = (text) => { asked.push(text); return true; };
      location.hash = '#/status';
      await wait();
      return { stayed, askedOnce, left: location.hash === '#/status', question: asked[0] ?? null };
    })()`);
    if (!dirty.stayed || !dirty.askedOnce || !dirty.left) errors.push(`${c.section}: leave guard ${JSON.stringify(dirty)}`);
  }
}
