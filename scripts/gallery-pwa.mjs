// PWA screens of the final screenshot gallery (M9) against a RUNNING, FRESH Inkboard: seeds the demo household
// through the admin API and takes the screens of the admin UI (served at /) and the layout editor at the Pixel 6a and
// iPhone 17 Pro Max viewports over plain HTTP (insecure context, like http://truenas:8080), in German and English,
// light and dark, into target/gallery/final/pwa/ (<viewport>-<screen>-<lang>[-dark].png).
// No npm: Chrome over the DevTools protocol (scripts/lib/browser.mjs).
//
//   node [--experimental-websocket] scripts/gallery-pwa.mjs <base url> <bootstrap password>
//
// Normally started by scripts/gallery-pwa.sh (own server, own database volume, removed afterwards). The server must
// allow loopback outbound targets (INKBOARD_OUTBOUND_ALLOW_LOOPBACK=true): the script serves the demo calendars (ICS)
// and an EFA stub (the recorded Lauffen (Neckar) departure monitor of the transit module, shifted to now) on
// 127.0.0.1, so nothing goes to a real calendar server or to EFA-BW. The weather module may fetch DWD open data for
// the target's location (Lauffen am Neckar) as it does in production.
//
// The demo data mirrors the Kindle gallery's (FinalDemo): Anna and Ben, three calendars, a meal plan, MEX12/MEX18
// and bus 664 commutes, to-dos and messages, a portrait target "Küche" with the morning, evening, week and family
// pages and a landscape target "Flur". The server runs on the real clock, so the data is placed around today.
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkBase, PAGE_PHOTOS, runViewports, sleep, VIEWPORTS } from './lib/browser.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUT = path.join(ROOT, 'target/gallery/final/pwa');
const FIXTURES = path.join(ROOT, 'inkboard-module-transit/src/test/resources/fixtures/efa');
const [baseArg, bootstrapPassword] = process.argv.slice(2);
if (!baseArg || !bootstrapPassword) {
  console.error('usage: gallery-pwa.mjs <base url> <bootstrap password>');
  process.exit(2);
}
const BASE = checkBase(baseArg);
const PASSWORD = process.env.GALLERY_NEW_PASSWORD || 'Inkboard-Galerie-2026';
const PHONES = VIEWPORTS.filter((vp) => vp.mobile);
// the files: half the device resolution keeps them sharp and the repository small
const SHOT = { maxHeight: 2400, scale: 0.5 };

// ------------------------------------------------------------------ dates around today (Europe/Berlin)

const ZONE = 'Europe/Berlin';
function localDate(offsetDays = 0) {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: ZONE, year: 'numeric', month: '2-digit', day: '2-digit' })
    .format(new Date(Date.now() + offsetDays * 86400000));
  return parts; // YYYY-MM-DD
}
const TODAY = localDate();
const weekday = (date) => new Date(date + 'T12:00:00Z').getUTCDay(); // 0 = Sunday
const MONDAY = localDate(-((weekday(TODAY) + 6) % 7));
const day = (offset) => {
  const d = new Date(MONDAY + 'T12:00:00Z');
  d.setUTCDate(d.getUTCDate() + offset);
  return d.toISOString().slice(0, 10);
};
const compact = (date) => date.replaceAll('-', '');

// ------------------------------------------------------------------ stubs: ICS calendars and EFA

function ics(events) {
  const lines = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//Inkboard//Gallery//DE'];
  for (const e of events) {
    lines.push('BEGIN:VEVENT', `UID:${e.uid}@gallery.inkboard`, 'DTSTAMP:20261201T000000Z', `SUMMARY:${e.title}`);
    if (e.location) lines.push(`LOCATION:${e.location}`);
    lines.push(...e.lines, 'END:VEVENT');
  }
  lines.push('END:VCALENDAR');
  return lines.join('\r\n') + '\r\n';
}
const timed = (date, start, end) => [`DTSTART;TZID=Europe/Berlin:${compact(date)}T${start.replace(':', '')}00`,
  `DTEND;TZID=Europe/Berlin:${compact(date)}T${end.replace(':', '')}00`];
const allDay = (from, to) => [`DTSTART;VALUE=DATE:${compact(from)}`, `DTEND;VALUE=DATE:${compact(to)}`];

const CALENDARS = {
  anna: ics([
    { uid: 'anna-yoga', title: 'Yoga', location: 'Studio Süd', lines: [...timed(day(-28), '07:30', '08:30'), 'RRULE:FREQ=WEEKLY;BYDAY=MO'] },
    { uid: 'anna-eltern', title: 'Elternabend und Jahreshauptversammlung des Fördervereins der Grundschule am Märchenwald', location: 'Aula', lines: timed(day(2), '19:00', '21:00') },
    { uid: 'anna-zahn', title: 'Zahnärztin Dr. Müßig', location: 'Praxis am Marktplatz', lines: timed(day(3), '09:00', '09:45') },
    { uid: 'anna-feier', title: 'Weihnachtsfeier Büro', lines: allDay(day(4), day(5)) },
  ]),
  ben: ics([
    { uid: 'ben-fussball', title: 'Fußballtraining', location: 'Sportplatz', lines: [...timed(day(-27), '15:00', '16:30'), 'RRULE:FREQ=WEEKLY;BYDAY=TU,TH'] },
    { uid: 'ben-klavier', title: 'Klavierstunde', lines: timed(day(2), '14:00', '14:45') },
    { uid: 'ben-mathe', title: 'Mathe-Arbeit (Brüche)', lines: timed(day(4), '08:00', '09:30') },
    { uid: 'ben-fahrt', title: 'Klassenfahrt Jugendherberge Überlingen', lines: allDay(day(5), day(8)) },
  ]),
  familie: ics([
    { uid: 'family-sack', title: 'Gelber Sack', lines: [...allDay(day(2), day(3)), 'RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=WE'] },
    { uid: 'family-markt', title: 'Weihnachtsmarkt', lines: timed(day(5), '17:00', '20:00') },
    { uid: 'family-advent', title: 'Adventskaffee bei Tante Käthe', location: 'Heilbronn', lines: timed(day(6), '15:00', '18:00') },
  ]),
};

/** Shifts every ISO instant of the recorded departure monitor so its first departure is a few minutes from now. */
function shifted(json) {
  const instants = [...json.matchAll(/"departureTimePlanned":"([^"]+)"/g)].map((m) => Date.parse(m[1]));
  const offset = Date.now() + 4 * 60_000 - Math.min(...instants);
  return json.replace(/"(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})Z"/g,
    (_, iso) => '"' + new Date(Date.parse(iso + 'Z') + offset).toISOString().replace('.000', '') + '"');
}

async function startStubs() {
  const stopfinder = await readFile(path.join(FIXTURES, 'efa-bw-stopfinder-lauffen-2026-12-06.json'), 'utf8');
  const monitor = await readFile(path.join(FIXTURES, 'efa-bw-dm-lauffen-bahnhof-2026-12-06.json'), 'utf8');
  const server = createServer((req, res) => {
    const calendar = req.url.match(/^\/ics\/(\w+)\.ics/);
    if (calendar && CALENDARS[calendar[1]]) {
      res.writeHead(200, { 'Content-Type': 'text/calendar; charset=utf-8' }).end(CALENDARS[calendar[1]]);
      return;
    }
    const body = req.url.includes('XML_STOPFINDER_REQUEST') ? stopfinder
      : req.url.includes('XML_DM_REQUEST') ? shifted(monitor) : null;
    if (body === null) {
      res.writeHead(404).end();
      return;
    }
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' }).end(body);
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  return { server, url: `http://127.0.0.1:${server.address().port}` };
}

// ------------------------------------------------------------------ demo data

const w = (type, x, y, wd, ht, config = {}) => ({ type, x, y, w: wd, h: ht, config });
const WORKDAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI'];
const EVERY_DAY = [...WORKDAYS, 'SAT', 'SUN'];
const run = (text, style = '', size = 'M') => ({ text, bold: style.includes('b'), italic: style.includes('i'),
  underline: style.includes('u'), size });
const para = (align, ...runs) => ({ align, bullet: false, runs });
const bullet = (...runs) => ({ align: 'left', bullet: true, runs });
const doc = (...paragraphs) => ({ version: 1, paragraphs });

async function seed(api, stubs) {
  const must = async (what, promise, ok = [200, 201]) => {
    const r = await promise;
    if (!ok.includes(r.status)) throw new Error(`seeding ${what}: HTTP ${r.status} ${JSON.stringify(r.json)}`);
    return r.json;
  };
  const anna = await must('Anna', api('POST', '/admin/persons', { name: 'Anna', shortLabel: 'AN', marker: { tone: 3, style: 'solid' } }));
  const ben = await must('Ben', api('POST', '/admin/persons', { name: 'Ben', shortLabel: 'BE', marker: { tone: 9, style: 'solid' } }));

  for (const [name, file, owner, tone] of [['Anna (SOGo)', 'anna', anna.id, 2], ['Ben Schule', 'ben', ben.id, 8],
    ['Familie', 'familie', null, 12]]) {
    await must('calendar ' + name, api('POST', '/admin/calendar/subscriptions', { name, kind: 'ics',
      url: `${stubs.url}/ics/${file}.ics`, ownerPersonId: owner, grayTone: tone, enabled: true, refreshMinutes: 30 }));
  }

  const provider = await must('provider', api('POST', '/admin/transit/providers', { name: 'EFA-BW (NVBW)', kind: 'efa',
    baseUrl: `${stubs.url}/nvbw`, enabled: true }));
  const commute = (name, personIds, destinations, lines, products, windows, walkingMinutes, maxRows) => ({ name,
    personIds, providerId: provider.id, stopId: 'de:08125:1438', stopName: 'Lauffen (Neckar), Bahnhof', destinations,
    via: [], lines, platforms: [], products, walkingMinutes, maxRows, leadMinutes: 10, refreshMinutes: 3, enabled: true,
    windows });
  const annaCommute = await must('commute Anna', api('POST', '/admin/transit/commutes', commute('Anna: Heilbronn', [anna.id],
    ['Heilbronn', 'Osterburken'], ['MEX12', 'MEX18'], [], [{ days: WORKDAYS, start: '06:15', end: '07:45' }], 8, 3)));
  const benCommute = await must('commute Ben', api('POST', '/admin/transit/commutes', commute('Ben: Stuttgart', [ben.id],
    ['Tübingen', 'Stuttgart'], ['MEX12', 'MEX18'], [], [{ days: WORKDAYS, start: '06:30', end: '08:00' },
      { days: WORKDAYS, start: '12:30', end: '13:30' }], 8, 3)));
  const busCommute = await must('commute bus', api('POST', '/admin/transit/commutes', commute('Bus 664 Brackenheim', [],
    [], ['664'], ['bus'], [{ days: WORKDAYS, start: '06:00', end: '07:30' }], 4, 2)));

  const meals = [
    ['Müsli mit Äpfeln', 'Schupfnudeln mit Sauerkraut', 'Brotzeit mit Käse'],
    ['Rührei auf Vollkornbrot', 'Gemüselasagne', 'Kürbissuppe'],
    ['Müsli mit Äpfeln', 'Maultaschen in Brühe', 'Flammkuchen mit Lauch'],
    [null, 'Kartoffelsuppe mit Würstchen', 'Ofengemüse mit Feta'],
    ['Joghurt mit Beeren', 'Selbstgemachte Käsespätzle mit Röstzwiebeln, grünem Salat und Gurken-Dill-Joghurt für alle', 'Pizza'],
    [null, null, null],
    ['Pfannkuchen', 'Rinderrouladen mit Spätzle und Rotkohl', 'Brotzeit'],
  ];
  for (let d = 0; d < 7; d++) {
    for (const [i, slot] of ['breakfast', 'lunch', 'dinner'].entries()) {
      if (meals[d][i]) await must('meal', api('PUT', `/admin/mealplan/entries/${day(d)}/${slot}`, { text: meals[d][i] }));
    }
  }
  for (const [d, slot, text] of [[-7, 'lunch', 'Linsensuppe mit Spätzle'], [-6, 'dinner', 'Gemüsesuppe'],
    [-5, 'lunch', 'Spaghetti Bolognese'], [-4, 'dinner', 'Raclette'], [-3, 'lunch', 'Grünkohl mit Kartoffeln']]) {
    await must('meal', api('PUT', `/admin/mealplan/entries/${day(d)}/${slot}`, { text }));
  }

  const todo = async (title, personId, due, priority = 'normal', notes = null, done = false) => {
    const created = await must('todo ' + title, api('POST', '/admin/todos', { title, notes, due, priority, personId }));
    if (done) {
      await must('todo done', api('PUT', `/admin/todos/${created.id}/done`, { done: true }, { 'If-Match': String(created.version) }));
    }
  };
  await todo('Zahnarzttermin für Ben vereinbaren', anna.id, { date: localDate(-1), time: null }, 'high');
  await todo('Bücherei: Bücher zurückgeben', anna.id, { date: TODAY, time: '18:00' }, 'normal', 'Ausweis nicht vergessen');
  await todo('Geschenk für Oma Käthe besorgen', anna.id, { date: localDate(3), time: null });
  await todo('Steuererklärung: Belege sortieren', anna.id, null);
  await todo('Müll rausbringen', anna.id, null, 'normal', null, true);
  await todo('Fahrradschloss reparieren', ben.id, { date: TODAY, time: '12:00' }, 'high');
  await todo('Trainingstasche packen', ben.id, { date: TODAY, time: null });
  await todo('Mathe-Hausaufgaben S. 42', ben.id, { date: localDate(1), time: null });
  await todo('Überweisung für die Klassenfahrt nach Füssen inklusive Busfahrt, Übernachtungen und Eintritt Schloss '
    + 'Neuschwanstein prüfen und abschicken', ben.id, { date: localDate(5), time: null });
  await todo('Einkaufen: Milch, Brötchen, Äpfel', null, { date: TODAY, time: null });
  await todo('Heizungsableser-Termin bestätigen', null, { date: localDate(6), time: null }, 'high', 'Termin per Mail an Hausverwaltung');
  await todo('Adventskalender befüllen', null, null, 'normal', null, true);

  const message = (title, content, addressees = [], schedule = null) =>
    must('message ' + title, api('POST', '/admin/messages', { title, content, enabled: true, tags: [], addressees, schedule }));
  const welcome = await message('Guten Morgen', doc(
    para('center', run('Guten Morgen, ', 'b', 'XL'), run('ihr zwei!', 'bi', 'XL')),
    para('center', run('Heute: '), run('Gelber Sack', 'u'), run(' raus und Brotdosen nicht vergessen.')),
    para('right', run('– Mama', 'i', 'S'))), [], { days: WORKDAYS, start: '06:00', end: '09:00' });
  const goodLuck = await message('Ben Mathe', doc(para('center', run('Viel Erfolg, Ben!', 'b', 'XL')),
    para('center', run('Freitag ist die Mathe-Arbeit – du schaffst das ★', '', 'L'))), [ben.id]);
  const thanks = await message('Danke Anna', doc(para('center', run('Danke fürs Kochen ♥', 'b', 'L')),
    para('center', run('Die Käsespätzle waren großartig.', 'i'))), [anna.id]);
  await message('Wochenende', doc(para('center', run('♥ ★ ☀', '', 'XL')),
    para('center', run('Schönes Wochenende ', 'b', 'L'), run('☀', '', 'L')),
    bullet(run('♥ für Oma Müller zum Geburtstag')), bullet(run('★ Weihnachtsmarkt am Samstag'))), [],
    { days: ['SAT', 'SUN'] });

  // targets: the kitchen Kindle (portrait) with the four pages of the Kindle gallery, the hall Kindle (landscape)
  const kitchen = await must('target Küche', api('POST', '/admin/targets', { name: 'Küche', latitude: 49.07, longitude: 9.15 }));
  const page = (name, widgets) => must('page ' + name, api('POST', `/admin/targets/${kitchen.id}/pages`, { name, widgets }));
  const morning = await page('Morgen', [
    w('core.clock', 0, 0, 7, 3), w('weather.current', 7, 0, 5, 3, { showDetails: false }),
    w('transit.departures', 0, 3, 6, 4, { commutes: [annaCommute.id] }),
    w('transit.departures', 6, 3, 6, 4, { commutes: [benCommute.id] }),
    w('transit.departures', 0, 7, 12, 2, { commutes: [busCommute.id] }),
    w('weather.hourly', 0, 9, 12, 3, { hours: 8 }), w('calendar.today', 0, 12, 12, 4)]);
  const evening = await page('Abend', [
    w('core.clock', 0, 0, 12, 2), w('mealplan.week', 0, 2, 12, 6),
    w('todo.list', 0, 8, 6, 8, { textSize: 'small', maxItems: 12 }), w('calendar.agenda', 6, 8, 6, 8, { daysAhead: 2 })]);
  const week = await page('Woche', [
    w('calendar.week', 0, 0, 12, 5), w('mealplan.week', 0, 5, 12, 7, { style: 'table', slots: ['lunch', 'dinner'] }),
    w('weather.forecast', 0, 12, 12, 4, { days: 7 })]);
  const family = await page('Familie', [
    w('core.clock', 0, 0, 12, 2),
    w('messages.message', 0, 2, 7, 3, { mode: 'fixed', message: goodLuck.id, border: true }),
    w('messages.message', 7, 2, 5, 3, { mode: 'fixed', message: thanks.id, border: true }),
    w('calendar.agenda', 0, 5, 6, 4, { persons: [anna.id], includeShared: false, daysAhead: 4 }),
    w('calendar.agenda', 6, 5, 6, 4, { persons: [ben.id], includeShared: false, daysAhead: 4 }),
    w('todo.list', 0, 9, 6, 4, { persons: [anna.id], includeShared: false, textSize: 'small', done: 'recent' }),
    w('todo.list', 6, 9, 6, 4, { persons: [ben.id], includeShared: false, textSize: 'small', done: 'recent' }),
    w('messages.message', 0, 13, 12, 3, { mode: 'fixed', message: welcome.id, border: true })]);
  const playlist = await must('playlist', api('GET', `/admin/targets/${kitchen.id}/playlist`));
  const windows = new Map([[morning.id, [{ start: '06:00', end: '09:00', days: WORKDAYS }]],
    [evening.id, [{ start: '16:00', end: '21:00', days: EVERY_DAY }]],
    [family.id, [{ start: '09:00', end: '20:00', days: ['SAT', 'SUN'] }]]]);
  for (const entry of playlist.entries) {
    // the page every new target starts with stays as the fallback without windows; week rotates all day
    entry.windows = windows.get(entry.pageId) ?? [];
    if (!windows.has(entry.pageId) && entry.pageId !== week.id) entry.enabled = false;
  }
  await must('playlist', api('PUT', `/admin/targets/${kitchen.id}/playlist`, playlist));

  const hall = await must('target Flur', api('POST', '/admin/targets', { name: 'Flur', rotation: 90, locale: 'en-GB',
    latitude: 49.07, longitude: 9.15, footerBattery: true }));
  await must('page Flur', api('POST', `/admin/targets/${hall.id}/pages`, { name: 'Family', widgets: [
    w('core.clock', 0, 0, 6, 2), w('weather.current', 6, 0, 6, 2),
    w('calendar.agenda', 0, 2, 6, 7, { daysAhead: 3 }), w('todo.list', 6, 2, 6, 7, { textSize: 'small' })] }));

  // the devices fetch their images like the generated kindle-dash script (telemetry as query parameters)
  const fetchImage = async (target, battery, charging) => {
    const q = `token=${encodeURIComponent(target.accessToken)}&battery=${battery}&charging=${charging}&wifi=68`
      + '&fw=5.16.2.1.1&model=0G1&uptime=93784&script=1';
    const r = await api('GET_IMAGE', `/targets/${target.id}/image.png?${q}`);
    if (r.status !== 200) throw new Error(`kindle fetch ${target.name}: HTTP ${r.status}`);
  };
  await fetchImage(kitchen, 72, 0);
  await fetchImage(kitchen, 71, 0);
  await fetchImage(hall, 8, 0);
  await seedPhotos(must, anna, ben);
  return { kitchen, morning };
}

/** Three photos for the photos screen: synthetic pictures painted in the page (no real photo), uploaded raw. */
async function seedPhotos(must, anna, ben) {
  for (const [i, caption, album, tags, persons] of [
    [0, 'Sonnenuntergang am Neckar', 'Herbst', ['neckar'], [anna.id]],
    [1, 'Ausflug auf den Michaelsberg', 'Herbst', ['wandern'], [anna.id, ben.id]],
    [2, 'Weihnachtsmarkt Heilbronn', 'Advent', ['familie'], []]]) {
    const created = await must('photo ' + caption, galleryPage.evaluate(PAGE_PHOTOS
      + `; __jpeg('foto-${i + 1}.jpg', ${i}).then((f) => __uploadPhoto(f))`));
    await must('photo meta ' + caption, galleryPage.api('PUT', `/admin/photo/photos/${created.id}`, { version: created.version,
      caption, album, tags, persons, takenOn: day(-3 - i * 9), enabled: true }));
  }
}
let galleryPage = null;

// ------------------------------------------------------------------ screens

const ready = (route, extra = 'true') => `document.body.dataset.ready === '1' && document.body.dataset.route === ${JSON.stringify(route)} && !document.querySelector('#ui-view .ui-skeleton') && (${extra})`;
const viewText = (text) => `document.getElementById('ui-view')?.textContent.includes(${JSON.stringify(text)})`;
const SCREENS = [
  ['start', '#/start', ready('start', viewText('Küche'))],
  ['meals', '#/meals', ready('meals', viewText('Maultaschen'))],
  ['todos', '#/todos', ready('todos', viewText('Zahnarzttermin'))],
  ['devices', '#/devices', ready('devices', viewText('Küche'))],
  ['device', (s) => `#/devices/${encodeURIComponent(s.kitchen.id)}`, (s) => ready(`devices/${s.kitchen.id}`, `document.querySelector('.devices-preview-img')?.naturalWidth > 0`)],
  ['more', '#/more', ready('more')],
  ['calendar', '#/calendar', ready('calendar')],
  ['weather', '#/weather', ready('weather')],
  ['transit', '#/transit', ready('transit', viewText('Ben: Stuttgart'))],
  ['messages', '#/messages', ready('messages', viewText('Danke Anna'))],
  ['photos', '#/photos', ready('photos', `[...document.querySelectorAll('#ui-view img')].filter((i) => i.complete && i.naturalWidth > 0).length >= 3`)],
  ['settings', '#/settings', ready('settings')],
  ['sources', '#/settings/sources', ready('settings/sources')],
];

const stubs = await startStubs();
let seeded = null;

await runViewports(OUT, async (page, vp) => {
  const { evaluate, waitFor, shot, navigate, login, layout, send, first } = page;
  const api = (method, apiPath, body, headers) => evaluate(method === 'GET_IMAGE'
    ? `(async () => { const r = await fetch('/api' + ${JSON.stringify(apiPath)}); return { status: r.status }; })()`
    : `__api(${JSON.stringify(method)}, ${JSON.stringify(apiPath)}, ${JSON.stringify(body)}, ${JSON.stringify(headers ?? {})})`);
  const language = async (lang) => {
    if (!(await evaluate(`location.protocol.startsWith('http')`))) await navigate(`${BASE}/`);
    await evaluate(`localStorage.setItem('inkboard.language', ${JSON.stringify(lang)}); true`);
  };

  if (first) {
    galleryPage = { evaluate, api };
    await login(BASE, bootstrapPassword, PASSWORD);
    seeded = await seed(api, stubs);
    // first fetches of the calendars and departures run in the background
    await sleep(4000);
  }

  // every viewport after the first starts on about:blank (lib/browser.mjs opens a new target per viewport), where
  // localStorage throws a SecurityError: load the app's origin before touching it
  const onOrigin = async () => {
    if (!(await evaluate(`location.protocol.startsWith('http')`))) await navigate(`${BASE}/`);
  };
  const scheme = async (dark) => {
    await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: dark ? 'dark' : 'light' }] });
    await onOrigin();
    await evaluate(`localStorage.removeItem('inkboard.theme'); true`);
  };

  for (const lang of ['de', 'en']) {
    for (const dark of [false, true]) {
      const suffix = `${lang}${dark ? '-dark' : ''}`;
      await scheme(dark);
      // login screen: signed out
      await navigate(`${BASE}/`);
      await api('POST', '/admin/logout');
      await language(lang);
      await navigate(`${BASE}/?gallery=${vp.name}-${suffix}#/start`);
      await waitFor(`document.querySelector('#ui-auth:not([hidden]) input[type=password]')`);
      await sleep(300);
      await layout('login ' + suffix);
      await shot(`login-${suffix}`, SHOT);
      await login(BASE, PASSWORD);
      await language(lang);

      for (const [name, hash, isReady] of SCREENS) {
        const h = typeof hash === 'function' ? hash(seeded) : hash;
        await navigate(`${BASE}/?gallery=${vp.name}-${suffix}-${name}${h}`);
        await waitFor(typeof isReady === 'function' ? isReady(seeded) : isReady, 20000);
        await sleep(800);
        await layout(`${name} ${suffix}`);
        await shot(`${name}-${suffix}`, SHOT);
      }

      // layout editor with the live preview of the morning page, then its playlist tab
      await navigate(`${BASE}/editor/index.html?target=${encodeURIComponent(seeded.kitchen.id)}&page=${encodeURIComponent(seeded.morning.id)}`);
      await waitFor(`document.body.dataset.ready === '1'`, 20000);
      await waitFor(`document.querySelector('.page-preview-img')?.naturalWidth > 0`, 30000);
      await sleep(800);
      await layout(`editor ${suffix}`);
      await shot(`editor-${suffix}`, SHOT);
      await evaluate(`document.getElementById('tab-playlist').click(); true`);
      await waitFor(`document.querySelectorAll('.playlist-entry').length >= 4`);
      await sleep(800);
      await shot(`playlist-${suffix}`, SHOT);
    }
  }
  await scheme(false);
  await language('de');
}, PHONES);
