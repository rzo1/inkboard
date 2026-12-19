// Adversary review of the M7/M8 frontend pre-work: failing tests for defects found in review.
// BLOCKER/MAJOR tests fail by default. MINOR tests are skipped unless opted in:
//   node:    INKBOARD_ADVERSARY_MINOR=1 scripts/test-frontend.sh
//   browser: editor/tests.html?adversary=1
// DOM tests are skipped under node.
import { equal, ok, skip } from './assert.js';
import { validatePlaylist } from '../playlist-model.js';

const MINOR_ENABLED =
  (typeof process !== 'undefined' && process.env && process.env.INKBOARD_ADVERSARY_MINOR === '1') ||
  (typeof location !== 'undefined' && new URLSearchParams(location.search).get('adversary') === '1');

function minor() {
  if (!MINOR_ENABLED) skip('MINOR adversary finding; opt in with INKBOARD_ADVERSARY_MINOR=1 (node) or ?adversary=1 (browser)');
}

function needDom() {
  if (typeof document === 'undefined') skip('needs a DOM');
}

const i18n = { lang: 'de', t: (k, p) => (p ? `${k} ${JSON.stringify(p)}` : k), pick: (x) => (typeof x === 'string' ? x : x?.de ?? '') };

// ---- editor in a phone-sized iframe (mock mode), loaded once ----
let phoneEditor = null;
function loadPhoneEditor() {
  if (phoneEditor) return phoneEditor;
  phoneEditor = (async () => {
    try {
      localStorage.removeItem('inkboard.editor.last'); // start on the first target / first page
    } catch {
      /* ignore */
    }
    const frame = document.createElement('iframe');
    frame.style.cssText = 'width:412px;height:915px;border:0;position:absolute;left:-10000px;top:0';
    frame.src = new URL('../index.html?mock=1&latency=1', import.meta.url).href;
    document.body.append(frame);
    const end = Date.now() + 20000;
    while (Date.now() < end) {
      const ready = frame.contentDocument?.body?.dataset.ready;
      if (ready === '1') break;
      if (ready === 'error') throw new Error('editor failed to boot in iframe');
      await new Promise((r) => setTimeout(r, 100));
    }
    await new Promise((r) => setTimeout(r, 300));
    return frame;
  })();
  return phoneEditor;
}

function itemByName(doc, name) {
  return [...doc.querySelectorAll('#grid .grid-stack-item')].find((el) => el.querySelector('.widget-name')?.textContent === name);
}

export const tests = {
  // ------------------------------------------------------------------ MAJOR
  async 'MAJOR phone: a 1-row widget (Akku 3x1) has a tappable body to select/configure it'() {
    needDom();
    const frame = await loadPhoneEditor();
    const doc = frame.contentDocument;
    const item = itemByName(doc, 'Akku');
    ok(item, 'mock page "Morgen" contains the 3x1 battery widget');
    const body = item.querySelector('.widget-body').getBoundingClientRect();
    // On Pixel 6a (412 px) the body is ~4 px high (coarse pointer) / ~6 px (fine pointer): only the drag grip and
    // the remove button remain, tapping the widget never selects it, so its config form is unreachable on phones.
    ok(body.height >= 24, `widget body of a 1-row widget must be at least 24 px high to be tappable, is ${body.height.toFixed(1)} px`);
  },

  // ------------------------------------------------------------------ MINOR
  async 'MINOR playlist checker interprets the entered time in the target time zone (as its label says)'() {
    needDom();
    const { createPlaylistEditor } = await import('../playlist-editor.js');
    const browserTz = Intl.DateTimeFormat().resolvedOptions().timeZone;
    const offsetMin = (tz) => {
      const d = new Date('2026-12-07T12:00:00Z');
      const p = Object.fromEntries(new Intl.DateTimeFormat('en-US', { timeZone: tz, hourCycle: 'h23', day: 'numeric', hour: 'numeric', minute: 'numeric' }).formatToParts(d).map((x) => [x.type, x.value]));
      return (Number(p.day) - 7) * 1440 + Number(p.hour) * 60 + Number(p.minute) - 720;
    };
    const tz = ['Pacific/Kiritimati', 'Pacific/Pago_Pago'].find((z) => Math.abs(offsetMin(z) - offsetMin(browserTz)) >= 120);
    const pages = [{ id: 'a', name: 'A' }, { id: 'b', name: 'B' }];
    const playlist = {
      version: 1,
      entries: [
        { pageId: 'a', enabled: true, windows: [{ start: '07:00', end: '08:00', days: ['MON'] }] },
        { pageId: 'b', enabled: true, windows: [{ start: '20:00', end: '21:00', days: ['SUN'] }] },
      ],
    };
    const box = document.createElement('div');
    document.body.append(box);
    try {
      const ed = createPlaylistEditor(box, { i18n, api: { getPlaylist: async () => playlist }, getTarget: () => ({ id: 't', name: 'T', timezone: tz }), getPages: () => pages });
      await ed.load();
      const input = box.querySelector('#pl-check');
      input.value = '2026-12-07T07:30'; // Monday 07:30 in the target's time zone (label: "Zeitpunkt (<tz>)")
      input.dispatchEvent(new Event('change'));
      const result = box.querySelector('.checker-result')?.textContent ?? '';
      ok(result.startsWith('playlist.checkResult') && result.includes('"A"'), `Monday 07:30 ${tz} must show page A, got: ${result} (browser tz ${browserTz})`);
    } finally {
      box.remove();
    }
  },

  'MINOR playlist with every page disabled is rejected (contract has no output for it)'() {
    minor();
    const res = validatePlaylist({ version: 1, entries: [{ pageId: 'a', enabled: false, windows: [] }] }, [{ id: 'a', name: 'A' }]);
    equal(res.valid, false, 'all-disabled playlist is accepted, but "first enabled page" fallback is then empty and the Kindle endpoint has nothing to render');
  },

  async 'MINOR playlist: a whole-day window 00:00-24:00 is distinguishable in the UI'() {
    needDom();
    const { createPlaylistEditor } = await import('../playlist-editor.js');
    const box = document.createElement('div');
    document.body.append(box);
    try {
      const ed = createPlaylistEditor(box, {
        i18n,
        api: { getPlaylist: async () => ({ version: 1, entries: [{ pageId: 'a', enabled: true, windows: [{ start: '00:00', end: '24:00', days: ['SAT'] }] }] }) },
        getTarget: () => ({ id: 't', name: 'T', timezone: 'Europe/Berlin' }),
        getPages: () => [{ id: 'a', name: 'A' }],
      });
      await ed.load();
      const s = box.querySelector('#pl-0-w0-start').value;
      const e = box.querySelector('#pl-0-w0-end').value;
      ok(!(s === e), `whole-day window renders as ${s}–${e} (looks empty; re-entering the end time makes it invalid; 24:00 cannot be entered)`);
    } finally {
      box.remove();
    }
  },

  async 'MINOR playlist save (Ctrl+S) after a failed load does not throw'() {
    needDom();
    const { createPlaylistEditor } = await import('../playlist-editor.js');
    const box = document.createElement('div');
    document.body.append(box);
    try {
      const ed = createPlaylistEditor(box, {
        i18n,
        api: { getPlaylist: async () => { throw Object.assign(new Error('offline'), { kind: 'network' }); } },
        getTarget: () => ({ id: 't', name: 'T', timezone: 'Europe/Berlin' }),
        getPages: () => [{ id: 'a', name: 'A' }],
      });
      await ed.load();
      let threw = null;
      try {
        await ed.save();
      } catch (err) {
        threw = err;
      }
      ok(!threw, `save() threw ${threw}`);
    } finally {
      box.remove();
    }
  },

  async 'MINOR config form: option values that differ only in special characters get distinct ids'() {
    needDom();
    const { renderConfigForm } = await import('../../lib/forms.js');
    const box = document.createElement('div');
    document.body.append(box);
    try {
      renderConfigForm(box, {
        schema: { fields: [{ key: 'slots', type: 'multi-select', label: 'Slots', options: [{ value: 'a b', label: 'A B' }, { value: 'a_b', label: 'A_B' }] }] },
        values: {},
        i18n,
      });
      const ids = [...box.querySelectorAll('input[type="checkbox"]')].map((i) => i.id);
      equal(new Set(ids).size, ids.length, `duplicate checkbox ids ${JSON.stringify(ids)}: the second label toggles the first box`);
    } finally {
      box.remove();
    }
  },

  async 'MINOR phone: 2-row widget title is not clipped (Datum und Uhrzeit 9x2)'() {
    needDom();
    const frame = await loadPhoneEditor();
    const item = itemByName(frame.contentDocument, 'Datum und Uhrzeit');
    ok(item, 'clock widget present');
    const name = item.querySelector('.widget-name');
    ok(name.scrollHeight <= name.clientHeight + 1, `title clipped: ${name.clientHeight}px visible of ${name.scrollHeight}px`);
  },
};
