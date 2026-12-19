// Headless check of the PWA section "Abfahrten"/"Departures" (transit, M5; added in M8) against a RUNNING Inkboard,
// at Pixel 6a, iPhone 17 Pro Max and desktop viewports over plain HTTP (insecure context). No npm.
//
//   node [--experimental-websocket] scripts/browser-check-transit.mjs <base url> <admin password>
//
// The server must allow loopback outbound targets (INKBOARD_OUTBOUND_ALLOW_LOOPBACK=true, a test switch): the check
// starts an EFA stub on 127.0.0.1 that answers stop searches and departure monitors with the recorded Lauffen
// (Neckar) fixtures of the transit module, shifted to the current time. Nothing goes to the real EFA-BW.
// On a fresh installation pass the bootstrap password and set TRANSIT_CHECK_NEW_PASSWORD.
// Creates two persons, a provider "EFA-Stub (Check)" and one commute per viewport through the UI (left in place),
// drives the stop search, the window editor, saving, the live preview and the language switch; screenshots in
// target/transit-check/.
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkBase, runViewports } from './lib/browser.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUT = path.join(ROOT, 'target/transit-check');
const FIXTURES = path.join(ROOT, 'inkboard-module-transit/src/test/resources/fixtures/efa');
const [baseArg, password] = process.argv.slice(2);
if (!baseArg || !password) {
  console.error('usage: browser-check-transit.mjs <base url> <admin password>');
  process.exit(2);
}
const BASE = checkBase(baseArg);
const NEW_PASSWORD = process.env.TRANSIT_CHECK_NEW_PASSWORD;

/** Shifts every ISO instant of the recorded departure monitor so its first departure is a few minutes from now. */
function shifted(json) {
  const instants = [...json.matchAll(/"departureTimePlanned":"([^"]+)"/g)].map((m) => Date.parse(m[1]));
  const offset = Date.now() + 4 * 60_000 - Math.min(...instants);
  return json.replace(/"(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})Z"/g,
    (_, iso) => '"' + new Date(Date.parse(iso + 'Z') + offset).toISOString().replace('.000', '') + '"');
}

async function startStub() {
  const stopfinder = await readFile(path.join(FIXTURES, 'efa-bw-stopfinder-lauffen-2026-12-06.json'), 'utf8');
  const monitor = await readFile(path.join(FIXTURES, 'efa-bw-dm-lauffen-bahnhof-2026-12-06.json'), 'utf8');
  let requests = 0;
  const server = createServer((req, res) => {
    requests++;
    const body = req.url.includes('XML_STOPFINDER_REQUEST') ? stopfinder
      : req.url.includes('XML_DM_REQUEST') ? shifted(monitor) : null;
    if (body === null) {
      res.writeHead(404).end();
      return;
    }
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' }).end(body);
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  return { server, url: `http://127.0.0.1:${server.address().port}/nvbw`, requests: () => requests };
}

const stub = await startStub();
let providerId = null;
let annaName = 'Anna';
const RUN = new Date().toISOString().slice(11, 19);

await runViewports(OUT, async (page, vp) => {
  const { evaluate, waitFor, shot, navigate, login, layout, errors, first } = page;
  await login(BASE, first ? password : (NEW_PASSWORD || password), NEW_PASSWORD);
  if (first) {
    providerId = await evaluate(`(async () => {
      const persons = (await __api('GET', '/admin/persons')).json;
      for (const name of ['Anna', 'Ben']) {
        if (!persons.some((p) => p.name === name)) await __api('POST', '/admin/persons', { name });
      }
      const providers = (await __api('GET', '/admin/transit/providers')).json;
      const existing = providers.find((p) => p.name === 'EFA-Stub (Check)');
      if (existing) {
        await __api('PUT', '/admin/transit/providers/' + existing.id, { name: existing.name, baseUrl: ${JSON.stringify(stub.url)}, enabled: true });
        return existing.id;
      }
      const r = await __api('POST', '/admin/transit/providers', { name: 'EFA-Stub (Check)', kind: 'efa', baseUrl: ${JSON.stringify(stub.url)}, enabled: true });
      if (r.status !== 201 && r.status !== 200) throw new Error('provider: ' + r.status + ' ' + JSON.stringify(r.json));
      return r.json.id;
    })()`);
  }
  await evaluate(`localStorage.setItem('inkboard.language', 'de'); true`);
  await navigate(`${BASE}/?check=${vp.name}#/transit`);
  await waitFor(`document.querySelector('.subscriptions') && document.querySelector('form') && [...document.querySelectorAll('h1')].some((h) => h.textContent === 'Abfahrten')`);
  await layout('transit list');
  await shot('list');

  // new commute through the form: name, person, provider, stop search, lines, a window
  // unique per run (a commute name need not be unique; earlier runs leave theirs in place)
  const name = `Bahn ${vp.name} ${RUN}`;
  await evaluate(`(() => {
    const set = (id, value) => { const f = document.getElementById(id); f.value = value; f.dispatchEvent(new Event('input', { bubbles: true })); f.dispatchEvent(new Event('change', { bubbles: true })); };
    set('tr-name-new', ${JSON.stringify(name)});
    const anna = [...document.querySelectorAll('input[id^="tr-person-new-"]')].find((b) => b.parentElement.textContent.includes(${JSON.stringify(annaName)}));
    if (anna) anna.checked = true;
    set('tr-provider-new', ${JSON.stringify(providerId)});
    set('tr-new-stop', 'Lauffen');
    return true;
  })()`);
  await waitFor(`document.querySelectorAll('.stop-option').length > 0`, 10000);
  const tap = await evaluate(`Math.round(document.querySelector('.stop-option').getBoundingClientRect().height)`);
  if (vp.mobile && tap < 44) errors.push('stop result tap target below 44 px: ' + tap);
  await shot('stop-search');
  await evaluate(`(() => {
    const option = [...document.querySelectorAll('.stop-option')].find((o) => o.textContent.includes('de:08125:1438')) || document.querySelector('.stop-option');
    option.click();
    const lines = document.getElementById('tr-lines-new');
    lines.value = 'MEX12\\nMEX18';
    // a window around now, every day, so the commute is active and the preview shows departures
    const pad = (n) => String(n).padStart(2, '0');
    const now = new Date();
    const start = pad(Math.max(0, now.getHours() - 1)) + ':00';
    const end = now.getHours() >= 22 ? '24:00' : pad(now.getHours() + 2) + ':00';
    const editor = document.querySelector('.window-editor');
    editor.querySelectorAll('input[type=checkbox]').forEach((b) => { b.checked = true; });
    const times = editor.querySelectorAll('input[type=text]');
    times[0].value = start; times[1].value = end;
    return true;
  })()`);
  const stopId = await evaluate(`document.getElementById('tr-new-stop-id').value`);
  if (stopId !== 'de:08125:1438') errors.push('stop pick did not set the id: ' + stopId);
  await shot('form');
  await evaluate(`(() => { const f = document.getElementById('tr-name-new').closest('form'); f.requestSubmit(); return true; })()`);
  await waitFor(`[...document.querySelectorAll('.subscription h2')].some((h) => h.textContent === ${JSON.stringify(name)})`, 10000);
  // the card of this commute: found by its heading and marked, because while it shows its edit form the heading is
  // the form's title; a reload of the list re-creates the cards, then it is found by its heading again
  const card = `(() => {
    const marked = document.querySelector('.subscription[data-check=${JSON.stringify(vp.name)}]');
    if (marked) return marked;
    const found = [...document.querySelectorAll('.subscription')].find((li) => li.querySelector('h2')?.textContent === ${JSON.stringify(name)});
    if (found) found.dataset.check = ${JSON.stringify(vp.name)};
    return found;
  })()`;
  const badge = await evaluate(`!!${card}.querySelector('.person-badge, .badge')`);
  if (!badge) errors.push('commute card without person or state badge');

  // live preview through the stub
  await evaluate(`(() => { [...${card}.querySelectorAll('button')].find((b) => b.textContent === 'Live-Vorschau').click(); return true; })()`);
  await waitFor(`${card}.querySelector('table.departures tr, .preview .message, .preview .hint:not(:empty)') && !${card}.querySelector('.preview').textContent.includes('…')`, 15000);
  const preview = await evaluate(`(() => {
    const c = ${card};
    const table = c.querySelector('table.departures');
    return { rows: table ? table.querySelectorAll('tr').length : 0, text: c.querySelector('.preview').textContent.slice(0, 200),
      overflow: table ? table.getBoundingClientRect().right > window.innerWidth + 1 : false };
  })()`);
  if (preview.rows < 1) errors.push('live preview shows no departures: ' + preview.text);
  if (preview.overflow) errors.push('departure table wider than the screen');
  await layout('transit preview');
  await evaluate(`${card}.scrollIntoView(); true`);
  await shot('preview');

  // edit opens the form in the card, cancel restores it
  await evaluate(`(() => { [...${card}.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click(); return true; })()`);
  await waitFor(`${card}.querySelector('form .window-editor')`);
  await layout('transit edit');
  await shot('edit');
  await evaluate(`(() => { [...${card}.querySelectorAll('form button')].find((b) => b.textContent === 'Abbrechen').click(); return true; })()`);
  await waitFor(`!${card}.querySelector('form')`);

  // English
  await evaluate(`(async () => { const s = document.querySelector('#language'); s.value = 'en'; s.dispatchEvent(new Event('change')); return true; })()`);
  await waitFor(`[...document.querySelectorAll('h1')].some((h) => h.textContent === 'Departures')`);
  await layout('transit en');
  await shot('en');
  await evaluate(`(async () => { const s = document.querySelector('#language'); s.value = 'de'; s.dispatchEvent(new Event('change')); return true; })()`);
}).finally(() => stub.server.close());
