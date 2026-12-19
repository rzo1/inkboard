// Tests of the PWA section "Wetter" (js/weather.js) against a mocked /api/admin/weather backend.
// The DOM tests run in the browser (editor/tests.html, driven by scripts/browser-check-frontend.sh at the
// Pixel 6a, iPhone 17 Pro Max and desktop viewports); under node they are skipped. The i18n key check runs
// everywhere.
import { equal, ok, skip } from './assert.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Waits until condition() is truthy (default at most 3 s). */
async function until(condition, what, timeoutMs = 3000) {
  for (let i = 0; i < timeoutMs / 20; i += 1) {
    const value = condition();
    if (value) return value;
    await sleep(20);
  }
  throw new Error(`timed out waiting for ${what}`);
}

const Q246 = { id: 'Q246', name: 'NECKARWESTHEIM KKW', latitude: 49.0333, longitude: 9.1667, elevation: 180 };
const K2689 = { id: 'K2689', name: 'HEILBRONN', latitude: 49.1333, longitude: 9.2333, elevation: 160 };

/** In-memory weather backend; answers like WeatherResource. */
function mockBackend() {
  const state = {
    override: null,
    failOverview: false,
    requests: [],
  };
  const forecast = (id) => ({
    status: id === 'Q246' ? 'FRESH' : 'STALE', refreshing: false,
    fetchedAt: '2026-12-06T12:20:00Z', issueTime: '2026-12-06T09:00:00Z', validUntil: '2026-12-16T09:00:00Z',
    lastAttempt: '2026-12-06T12:20:00Z', lastError: id === 'Q246' ? null : 'HTTP 503 for https://opendata.dwd.de/…',
  });
  const overview = () => {
    const station = state.override ? { ...state.override, distanceKm: 10.8 } : { ...Q246, distanceKm: 4.3 };
    return {
      catalog: { available: true, stations: 5649, fetchedAt: '2026-12-06T10:00:00Z', lastAttempt: '2026-12-06T10:00:00Z', lastError: null },
      refreshIntervalMinutes: 60, staleAfterMinutes: 180,
      attribution: { de: 'Quelle: Deutscher Wetterdienst', en: 'Source: Deutscher Wetterdienst' },
      targets: [
        { targetId: 't-flur', name: 'Flur <b>Lauffen</b>', latitude: 49.07, longitude: 9.15,
          source: state.override ? 'OVERRIDE' : 'NEAREST', station, problem: null },
        { targetId: 't-kueche', name: 'Küche', latitude: null, longitude: null, source: 'NONE', station: null,
          problem: 'NO_LOCATION' },
      ],
      stations: [{ ...station, sourceId: 'weather.station.' + station.id, targets: ['t-flur'], forecast: forecast(station.id) }],
    };
  };
  const json = (status, body) => new Response(body === null ? null : JSON.stringify(body),
    { status, headers: { 'Content-Type': 'application/json' } });
  state.handle = async (method, url, body) => {
    state.requests.push(`${method} ${url.pathname}${url.search}`);
    const path = url.pathname.replace(/^\/api/, '');
    if (path === '/admin/session') return json(200, { authenticated: true, csrfToken: 'test-csrf' });
    if (method === 'GET' && path === '/admin/weather') {
      return state.failOverview ? json(503, { code: 'unavailable', message: 'Service unavailable' }) : json(200, overview());
    }
    if (method === 'GET' && path === '/admin/weather/stations') {
      const q = (url.searchParams.get('q') || '').toLowerCase();
      const all = [{ ...Q246, distanceKm: 4.3 }, { ...K2689, distanceKm: 10.8 },
        { id: 'ZZZZ9', name: 'GONE', latitude: 50, longitude: 10, elevation: 1, distanceKm: 120 }];
      return json(200, { catalogAvailable: true, stations: q ? all.filter((s) => s.name.toLowerCase().includes(q)) : all });
    }
    if (method === 'PUT' && path === '/admin/weather/targets/t-flur/station') {
      const id = JSON.parse(body).stationId;
      if (id !== 'K2689' && id !== 'Q246') {
        return json(400, { code: 'unknown_station', message: 'Unknown station: ' + id });
      }
      state.override = id === 'K2689' ? K2689 : Q246;
      return json(200, {});
    }
    if (method === 'DELETE' && path === '/admin/weather/targets/t-flur/station') {
      state.override = null;
      return json(200, {});
    }
    if (method === 'POST' && path === '/admin/weather/refresh') return json(202, { scheduled: true });
    return json(404, { code: 'not_found', message: 'no mock for ' + method + ' ' + path });
  };
  return state;
}

/** Installs the mock as window.fetch (i18n files are still loaded from the webapp), renders the section. */
async function mount(backend, lang = 'de') {
  const realFetch = window.fetch;
  const webapp = new URL('../../', import.meta.url);
  window.fetch = async (input, init = {}) => {
    const url = new URL(typeof input === 'string' ? input : input.url, location.href);
    const i18n = url.pathname.match(/i18n\/(de|en)\.json$/);
    if (i18n) return realFetch(new URL(`i18n/${i18n[1]}.json`, webapp), init);
    return backend.handle(init.method || 'GET', url, init.body);
  };
  const { setLanguage } = await import('../../js/i18n.js');
  const { setCsrfToken } = await import('../../js/api.js');
  const { renderWeather } = await import('../../js/weather.js');
  const storedLanguage = localStorage.getItem('inkboard.language');
  await setLanguage(lang);
  setCsrfToken('test-csrf');
  const root = document.createElement('main');
  root.style.cssText = 'width:100%;max-width:44rem';
  document.body.append(root);
  await renderWeather(root);
  return {
    root,
    async restore() {
      root.remove();
      setCsrfToken(null);
      await setLanguage('de'); // still through the wrapper (it maps the i18n files to the webapp)
      window.fetch = realFetch;
      if (storedLanguage === null) localStorage.removeItem('inkboard.language');
      else localStorage.setItem('inkboard.language', storedLanguage);
    },
  };
}

const cards = (root) => [...root.querySelectorAll('li.card')];
const button = (scope, text) => [...scope.querySelectorAll('button')].find((b) => b.textContent === text);

export const tests = {
  async 'every i18n key of the weather section exists in German and English'(ctx) {
    const source = await ctx.readText('js/weather.js');
    const keys = new Set([...source.matchAll(/\bt\('([a-zA-Z0-9_.]+)'/g)].map((m) => m[1])
      .filter((k) => !k.endsWith('.'))); // prefixes completed at runtime are added below
    // keys built at runtime
    for (const s of ['FRESH', 'STALE', 'MISSING']) keys.add(`weather.status.${s}`);
    for (const p of ['NO_LOCATION', 'CATALOG_MISSING']) keys.add(`weather.problem.${p}`);
    keys.add('nav.weather');
    keys.add('nav.targets');
    ok(keys.size > 20, 'found the keys');
    for (const lang of ['de', 'en']) {
      const messages = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      const missing = [...keys].filter((k) => !(k in messages));
      equal(missing.join(', '), '', `missing in ${lang}.json`);
    }
  },

  async 'renders stations, sources, fetch state and the attribution from the API'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const backend = mockBackend();
    const view = await mount(backend);
    try {
      const { root } = view;
      equal(root.querySelector('h1').textContent, 'Wetter');
      ok(root.textContent.includes('5649 Stationen geladen'), 'catalog state');
      ok(root.textContent.includes('alle 60 Minuten im Hintergrund'), 'interval');
      const [flur, kueche] = cards(root);
      // user data is text, never markup
      equal(flur.querySelector('h2').textContent, 'Flur <b>Lauffen</b>');
      equal(flur.querySelector('h2 b'), null, 'no HTML injected');
      ok(flur.textContent.includes('NECKARWESTHEIM KKW (Q246) · 4,3 km entfernt'), 'station with distance');
      ok(flur.textContent.includes('automatisch (nächstgelegene Station)'), 'source');
      ok(flur.textContent.includes('49,07 / 9,15'), 'location, unambiguous with decimal commas');
      ok(flur.querySelector('.badge-weather-fresh'), 'fresh badge');
      ok(!flur.textContent.includes('Letzter Fehler'), 'no error shown for a fresh station');
      ok(kueche.textContent.includes('kein Standort eingestellt'), 'no location');
      ok(kueche.textContent.includes('Standort oder Station fehlt'), 'problem');
      equal(root.querySelector('.attribution').textContent, 'Quelle: Deutscher Wetterdienst');
      // fits the viewport (Pixel 6a: 412 px): nothing wider than the page
      ok(root.scrollWidth <= document.documentElement.clientWidth, `no horizontal overflow (${root.scrollWidth} px)`);
    } finally {
      await view.restore();
    }
  },

  async 'the station picker searches, sets an override, and "use the nearest" resets it'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const backend = mockBackend();
    const view = await mount(backend);
    try {
      const { root } = view;
      button(cards(root)[0], 'Station wählen').click();
      const field = await until(() => root.querySelector('input[type=search]'), 'the search field');
      field.value = 'heil';
      field.dispatchEvent(new Event('input'));
      const choice = await until(() => {
        const found = [...root.querySelectorAll('.station-choice')];
        return found.length === 1 ? found[0] : null;
      }, 'one search result');
      equal(choice.textContent, 'HEILBRONN (K2689) · 10,8 km entfernt');
      ok(backend.requests.some((r) => r.startsWith('GET /api/admin/weather/stations?') && r.includes('q=heil')
        && r.includes('lat=49.07') && r.includes('lon=9.15')), 'search sends query and the target location');
      choice.click();
      await until(() => cards(root)[0]?.textContent.includes('von Hand gewählt'), 'the override');
      ok(backend.requests.includes('PUT /api/admin/weather/targets/t-flur/station'), 'override saved');
      ok(cards(root)[0].textContent.includes('HEILBRONN (K2689)'));
      // the other station's error is shown with its time
      ok(cards(root)[0].querySelector('.error-text').textContent.includes('HTTP 503'), 'last error shown');

      button(cards(root)[0], 'Nächstgelegene verwenden').click();
      await until(() => cards(root)[0]?.textContent.includes('automatisch (nächstgelegene Station)'), 'the reset');
      ok(backend.requests.includes('DELETE /api/admin/weather/targets/t-flur/station'), 'override removed');
      equal(button(cards(root)[0], 'Nächstgelegene verwenden'), undefined, 'reset only offered for an override');
    } finally {
      await view.restore();
    }
  },

  async 'API errors are shown, not swallowed'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const backend = mockBackend();
    const view = await mount(backend, 'en');
    try {
      const { root } = view;
      // a rejected override (station gone from the catalog meanwhile): the card shows the localized message of the
      // server's code unknown_station (review 2026-12-07: no raw English server text)
      button(cards(root)[0], 'Choose station').click();
      const field = await until(() => root.querySelector('input[type=search]'), 'the search field');
      field.value = 'gone';
      field.dispatchEvent(new Event('input'));
      const gone = await until(() => {
        const found = [...root.querySelectorAll('.station-choice')];
        return found.length === 1 && found[0].textContent.startsWith('GONE') ? found[0] : null;
      }, 'the filtered result');
      gone.click();
      const cardMessage = await until(() => cards(root)[0].querySelector(':scope > .message').textContent,
        'the error in the card');
      ok(cardMessage.includes('This weather station does not exist'), cardMessage);
      button(cards(root)[0], 'Cancel').click();

      // invalid location input is caught before any request
      const card = cards(root)[0];
      card.querySelector('details').open = true;
      card.querySelector('input[inputmode=decimal]').value = 'abc';
      const before = backend.requests.length;
      card.querySelector('form.location button[type=submit]').click();
      await until(() => card.querySelector('form.location .message').textContent, 'the validation message');
      ok(card.querySelector('form.location .message').textContent.startsWith('Please enter latitude'), 'English message');
      equal(backend.requests.length, before, 'nothing sent');

      // the overview fails: the section shows the error
      backend.failOverview = true;
      button(root, 'Refresh now').click();
      await until(() => root.querySelector('section > .message').textContent, 'the error message', 4000);
      ok(root.querySelector('section > .message').textContent.includes('Service unavailable'),
        root.querySelector('section > .message').textContent);
    } finally {
      await view.restore();
    }
  },
};
