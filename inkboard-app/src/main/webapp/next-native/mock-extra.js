// Mock data for the "Native" prototype. It wraps the layout editor's in-memory backend (editor/mock-api.js: targets,
// pages, playlists, persons, previews) and adds the sections the editor mock does not have (device telemetry, meal plan,
// to-dos, photos, waste). Synthetic household only (Anna, Ben); photos are painted SVGs. No personal data.
// Paths under /api/admin/x/ are prototype stand-ins, not the real contract.

import { createMockBackend } from '../editor/mock-api.js';
import { addDays, isoDay } from './ui.js';

const json = (status, body) => new Response(body === null ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

function paint(variant) {
  const skies = [['#1d3b8b', '#f6a04d'], ['#5aa9e6', '#e3f2fd'], ['#2b1b4f', '#d96c75'], ['#0f4c5c', '#9fd3c7'], ['#6b2d5c', '#f0b67f'], ['#30475e', '#dfe7ec']];
  const hills = [['#2f5d34', '#3f7a3c', '#1f3d24'], ['#7a5c2e', '#9b7a3f', '#4d3a1c'], ['#3b4d61', '#5b6f84', '#253241']];
  const [top, bottom] = skies[variant % skies.length];
  const [h1, h2, h3] = hills[variant % hills.length];
  const sx = 120 + (variant * 53) % 220;
  const wave = (y, a, f, ph) => {
    let d = `M0 300 L0 ${y}`;
    for (let x = 0; x <= 400; x += 20) d += ` L${x} ${(y + Math.sin(x / 400 * f + ph) * a).toFixed(1)}`;
    return d + ' L400 300 Z';
  };
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 400 300"><defs><linearGradient id="g" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${top}"/><stop offset="1" stop-color="${bottom}"/></linearGradient></defs><rect width="400" height="300" fill="url(#g)"/><circle cx="${sx}" cy="95" r="28" fill="#fff4c2"/><path d="${wave(190, 14, 5, variant)}" fill="${h1}"/><path d="${wave(215, 12, 7, variant + 1)}" fill="${h2}"/><path d="${wave(245, 10, 9, variant + 2)}" fill="${h3}"/></svg>`;
  return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
}

export function demoNow() {
  const p = new URLSearchParams(location.search).get('now');
  const d = p ? new Date(p) : new Date('2026-12-19T07:42:00+01:00');
  return Number.isNaN(d.getTime()) ? new Date() : d;
}

function seed(now, fresh) {
  const today = isoDay(now);
  const wd = (new Date(today + 'T12:00:00Z').getUTCDay() + 6) % 7; // 0 = Monday
  const monday = addDays(today, -wd);
  const min = (m) => new Date(now.getTime() - m * 60000).toISOString();
  if (fresh) {
    return { today, monday, devices: [], meals: [], todos: [], photos: [], pickups: [], subs: [], fresh: true, slots: defaultSlots(), types: wasteTypes(), rules: [], persons: [] };
  }
  const meals = [];
  const plan = [
    ['Müsli', 'Linsensuppe', 'Spaghetti Bolognese'],
    ['Brot mit Käse', 'Reste', 'Ofengemüse mit Feta'],
    ['Müsli', 'Kantine', 'Flammkuchen mit Lauch'],
    ['Joghurt mit Obst', 'Kantine', 'Kartoffelsuppe'],
    ['Müsli', 'Fischstäbchen', 'Pizza'],
    ['Pfannkuchen', 'Käsespätzle', null],
    [null, null, null],
  ];
  plan.forEach((row, i) => row.forEach((text, s) => {
    if (text) meals.push({ date: addDays(monday, i), slot: ['breakfast', 'lunch', 'dinner'][s], text, note: i === 5 && s === 1 ? 'mit Röstzwiebeln' : '' });
  }));
  const todos = [
    { id: 'td1', title: 'Geschenk für Oma besorgen', person: 'p1', due: today, priority: 'high', done: false },
    { id: 'td2', title: 'Fahrrad aufpumpen', person: 'p2', due: today, priority: 'normal', done: false },
    { id: 'td3', title: 'Altglas wegbringen', person: null, due: addDays(today, -1), priority: 'normal', done: false },
    { id: 'td4', title: 'Bibliotheksbücher zurückgeben', person: 'p2', due: addDays(today, 2), priority: 'normal', done: false },
    { id: 'td5', title: 'Weihnachtskarten schreiben', person: 'p1', due: addDays(today, 3), priority: 'normal', done: false },
    { id: 'td6', title: 'Batterien kaufen', person: null, due: null, priority: 'normal', done: false },
    { id: 'td7', title: 'Zimmer aufräumen', person: 'p2', due: null, priority: 'normal', done: true },
  ];
  const photos = [
    ['Herbstspaziergang am Fluss', '2026-10-18', 'Herbst', ['Natur'], ['p1', 'p2']],
    ['Sonnenuntergang', '2026-10-25', 'Herbst', ['Natur', 'Abend'], []],
    ['Weinberge', '2026-10-03', 'Herbst', ['Wandern'], ['p1']],
    ['Erster Schnee', '2026-11-29', 'Advent', ['Winter'], ['p2']],
    ['Adventsmarkt', '2026-12-05', 'Advent', ['Winter', 'Stadt'], ['p1', 'p2']],
    ['Plätzchen backen', '2026-12-12', 'Advent', ['Familie'], ['p2']],
    ['Nebelmorgen', '2026-11-08', 'Herbst', ['Natur'], []],
    ['Laternenumzug', '2026-11-11', 'Herbst', ['Familie'], ['p2']],
    ['Winterwald', '2026-12-13', 'Advent', ['Winter', 'Wandern'], ['p1']],
  ].map(([caption, takenAt, album, tags, persons], i) => ({
    id: `ph${i + 1}`, caption, takenAt, album, tags, persons, active: i !== 6, focal: { x: 0.3 + (i % 3) * 0.2, y: 0.4 }, url: paint(i),
  }));
  const pickups = [];
  const rule = [['bio', 1, 7], ['rest', 3, 14], ['yellow', 2, 14], ['paper', 4, 28]];
  for (const [type, dow, every] of rule) {
    let d = addDays(monday, dow);
    if (type === 'rest' || type === 'paper') d = addDays(d, 7);
    for (; d < addDays(today, 35); d = addDays(d, every)) if (d >= today) pickups.push({ id: `${type}-${d}`, date: d, type, source: 'sub' });
  }
  pickups.push({ id: 'one1', date: addDays(today, 20), type: 'bulky', source: 'once', note: 'Sperrmüll (angemeldet)' });
  pickups.sort((a, b) => a.date.localeCompare(b.date));
  return {
    today, monday, fresh: false,
    devices: [
      { id: 't1', status: 'ONLINE', battery: 73, charging: false, lastSeen: min(3), nextExpected: new Date(now.getTime() + 12 * 60000).toISOString(), wifi: -58, firmware: '5.16.2.1.1', model: 'Kindle Paperwhite 3', uptime: 4 * 86400 + 3 * 3600, script: '1.4.0', warnings: [], history: [92, 88, 86, 83, 80, 77, 73],
        refresh: 15, quietFrom: '23:00', quietTo: '05:30', place: 'Lauffen am Neckar', lat: '49.0763', lon: '9.1428', station: 'Heilbronn, 6,1 km', rotation: 0, locale: 'de-DE', timezone: 'Europe/Berlin', footer: true, footerCorner: 'bottom-right', footerBattery: true },
      { id: 't2', status: 'LATE', battery: 18, charging: false, lastSeen: min(52), nextExpected: min(22), wifi: -71, firmware: '5.16.2.1.1', model: 'Kindle Paperwhite 3', uptime: 11 * 86400, script: '1.2.0', warnings: ['BATTERY_LOW', 'SCRIPT_OUTDATED'], history: [41, 37, 33, 29, 25, 21, 18],
        refresh: 30, quietFrom: '22:00', quietTo: '06:00', place: 'Lauffen am Neckar', lat: '49.0763', lon: '9.1428', station: 'Heilbronn, 6,1 km', rotation: 90, locale: 'de-DE', timezone: 'Europe/Berlin', footer: true, footerCorner: 'top-left', footerBattery: false },
    ],
    slots: defaultSlots(),
    meals,
    suggestions: ['Pizza', 'Flammkuchen mit Lauch', 'Spaghetti Bolognese', 'Linsensuppe', 'Kartoffelsuppe', 'Ofengemüse mit Feta', 'Käsespätzle', 'Gemüsecurry', 'Pfannkuchen', 'Lasagne'],
    todos,
    photos,
    pickups,
    subs: [{ id: 'ws1', name: 'Abfallkalender Musterstadt', url: 'https://abfall.example.org/musterstadt/2027.ics', lastFetch: min(98), count: 102, ok: true, interval: 24, user: '', active: true }],
    types: wasteTypes(),
    rules: [['bio', 'Bio'], ['rest', 'Rest'], ['paper', 'Papier'], ['paper', 'PPK'], ['yellow', 'Gelb'], ['yellow', 'Wertstoff'], ['bulky', 'Sperr']].map(([type, keyword], i) => ({ id: `r${i}`, type, keyword })),
  };
}

const defaultSlots = () => [{ id: 'breakfast' }, { id: 'lunch' }, { id: 'dinner' }];
const wasteTypes = () => [
  { id: 'bio', hidden: false, label: '' }, { id: 'rest', hidden: false, label: '' }, { id: 'paper', hidden: false, label: '' },
  { id: 'yellow', hidden: false, label: '' }, { id: 'bulky', hidden: false, label: '' }, { id: 'glass', hidden: true, label: '' },
  { id: 'xmas', hidden: false, label: 'Christbäume' },
];

/** fetch() for lib/api.js: prototype routes here, everything else to the editor's mock backend. */
export function createNativeMock({ now = demoNow(), fresh = false } = {}) {
  const editorMock = createMockBackend({ latencyMs: 0, now: () => now });
  const s = seed(now, fresh);
  let n = 100;
  async function handle(method, path, query, body) {
    const p = path.replace('/api/admin/x', '');
    if (p === '/demo' && method === 'GET') return json(200, { today: s.today, monday: s.monday, fresh: s.fresh, now: now.toISOString() });
    if (p === '/devices' && method === 'GET') return json(200, s.devices);
    let m = p.match(/^\/devices\/([^/]+)$/);
    if (m && method === 'PATCH') {
      const d = s.devices.find((x) => x.id === m[1]);
      Object.assign(d, body);
      return json(200, d);
    }
    if (p === '/meals' && method === 'GET') return json(200, { slots: s.slots, entries: s.meals.filter((e) => e.date >= query.from && e.date <= query.to), suggestions: s.suggestions ?? [] });
    m = p.match(/^\/meals\/(\d{4}-\d\d-\d\d)\/([a-z]+)$/);
    if (m && method === 'PUT') {
      s.meals = s.meals.filter((e) => !(e.date === m[1] && e.slot === m[2]));
      s.meals.push({ date: m[1], slot: m[2], text: body.text, note: body.note ?? '' });
      return json(200, body);
    }
    if (m && method === 'DELETE') {
      s.meals = s.meals.filter((e) => !(e.date === m[1] && e.slot === m[2]));
      return json(204, null);
    }
    if (p === '/meals/copy-last-week' && method === 'POST') {
      const from = addDays(body.monday, -7);
      let added = 0;
      for (let i = 0; i < 7; i++) {
        for (const e of s.meals.filter((x) => x.date === addDays(from, i))) {
          const date = addDays(body.monday, i);
          const has = s.meals.some((x) => x.date === date && x.slot === e.slot);
          if (has && body.mode === 'empty') continue;
          s.meals = s.meals.filter((x) => !(x.date === date && x.slot === e.slot));
          s.meals.push({ ...e, date });
          added++;
        }
      }
      return json(200, { added });
    }
    if (p === '/todos' && method === 'GET') return json(200, s.todos);
    if (p === '/todos' && method === 'POST') {
      const td = { id: `td${++n}`, done: false, priority: 'normal', due: null, ...body };
      s.todos.unshift(td);
      return json(201, td);
    }
    m = p.match(/^\/todos\/([^/]+)$/);
    if (m && method === 'PATCH') {
      const td = s.todos.find((x) => x.id === m[1]);
      Object.assign(td, body);
      return json(200, td);
    }
    if (m && method === 'DELETE') {
      s.todos = s.todos.filter((x) => x.id !== m[1]);
      return json(204, null);
    }
    if (p === '/photos' && method === 'GET') return json(200, s.photos);
    m = p.match(/^\/photos\/([^/]+)$/);
    if (m && method === 'PATCH') {
      const ph = s.photos.find((x) => x.id === m[1]);
      Object.assign(ph, body);
      return json(200, ph);
    }
    if (m && method === 'DELETE') {
      s.photos = s.photos.filter((x) => x.id !== m[1]);
      return json(204, null);
    }
    if (p === '/waste' && method === 'GET') return json(200, { pickups: s.pickups, subs: s.subs, types: s.types, rules: s.rules });
    if (p === '/waste/pickups' && method === 'POST') {
      const pk = { id: `one${++n}`, source: 'once', ...body };
      s.pickups.push(pk);
      s.pickups.sort((a, b) => a.date.localeCompare(b.date));
      return json(201, pk);
    }
    m = p.match(/^\/waste\/pickups\/([^/]+)$/);
    if (m && method === 'DELETE') {
      s.pickups = s.pickups.filter((x) => x.id !== m[1]);
      return json(204, null);
    }
    if (p === '/waste/config' && method === 'PUT') {
      s.types = body.types;
      s.rules = body.rules;
      return json(200, body);
    }
    m = p.match(/^\/waste\/subs\/([^/]+)\/test$/);
    if (m && method === 'POST') return json(200, { ok: true, pickups: s.pickups.filter((x) => x.source === 'sub').slice(0, 5) });
    return null;
  }
  return {
    state: s,
    editorMock,
    fetch: async (input, init = {}) => {
      const url = new URL(typeof input === 'string' ? input : input.url, 'http://mock.local');
      const method = (init.method || 'GET').toUpperCase();
      if (url.pathname.startsWith('/api/admin/x/')) {
        const body = init.body ? JSON.parse(init.body) : null;
        const r = await handle(method, url.pathname, Object.fromEntries(url.searchParams), body);
        if (r) return r;
        return json(404, { code: 'not_found', message: 'not_found' });
      }
      return editorMock.fetch(input, init);
    },
  };
}
