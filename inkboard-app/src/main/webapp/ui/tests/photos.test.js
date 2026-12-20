// Unit tests of the section "Fotos" (photos). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes } from '../sections/photos.js';
import {
  focalFromTap, focalFromKey, turnFocal, parseTags, normalizeTag, uploadErrorKey, tooLarge, looksLikeImage, retryable,
  retryableByHand, retryDelay, previewQuery, hasPerson, toServerPersonId, filterOptions, matchesFilter, validFilter,
  toServerEdit, paths, MAX_ATTEMPTS, containRect, retryWhileBusy,
} from '../sections/photos/model.js';
import { createUploadQueue, fetchSender, xhrSender, uploadTimeoutMs } from '../sections/photos/upload.js';
import { createPageContext } from '../core/page.js';
import { readForm } from '../components/savebar.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';
import { configure } from '../components/base.js';

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const file = (name, type = 'image/jpeg', size = 1000) => new File([new Uint8Array(size)], name, { type });
const busyError = (retryAfter = '1') => Object.assign(new Error('busy'), { kind: 'busy', code: 'busy', status: 503, retryAfter });

async function mockApi(params = '') {
  const mock = await createUiMock({ params: new URLSearchParams(params) });
  const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
  await api.session();
  return { mock, api };
}

/** A page context stand-in for the DOM tests (strings are the keys). */
function fakeCtx() {
  return { t: (k, p = {}) => `${k}${Object.keys(p).length ? JSON.stringify(p) : ''}`, tn: (k, n) => `${k}:${n}` };
}

export const tests = {
  'the section has a list and a detail (the upload limits live in Einstellungen › Erweitert)'() {
    ok(typeof routes[''] === 'function');
    ok(typeof routes[':id'] === 'function');
    ok(!routes.limits, 'no second editor of the upload limits');
  },

  'focal point from a tap: relative to the picture, clamped, two decimals; no size -> center'() {
    const rect = { left: 10, top: 20, width: 200, height: 100 };
    deepEqual(focalFromTap(60, 45, rect), { x: 0.25, y: 0.25 });
    deepEqual(focalFromTap(0, 500, rect), { x: 0, y: 1 });
    deepEqual(focalFromTap(143.3, 20, rect), { x: 0.67, y: 0 });
    deepEqual(focalFromTap(5, 5, { left: 0, top: 0, width: 0, height: 0 }), { x: 0.5, y: 0.5 });
    deepEqual(focalFromTap(5, 5, null), { x: 0.5, y: 0.5 });
  },

  'focal point from keys: 5 % steps (10 % with Shift), edges with Home/End/PageUp/PageDown, clamped'() {
    const f = { x: 0.5, y: 0.5 };
    deepEqual(focalFromKey(f, 'ArrowLeft'), { x: 0.45, y: 0.5 });
    deepEqual(focalFromKey(f, 'ArrowDown', true), { x: 0.5, y: 0.6 });
    deepEqual(focalFromKey({ x: 0.98, y: 0.02 }, 'ArrowRight'), { x: 1, y: 0.02 });
    deepEqual(focalFromKey({ x: 0.98, y: 0.02 }, 'ArrowUp'), { x: 0.98, y: 0 });
    deepEqual(focalFromKey(f, 'Home'), { x: 0, y: 0.5 });
    deepEqual(focalFromKey(f, 'End'), { x: 1, y: 0.5 });
    deepEqual(focalFromKey(f, 'PageUp'), { x: 0.5, y: 0 });
    deepEqual(focalFromKey(f, 'PageDown'), { x: 0.5, y: 1 });
    equal(focalFromKey(f, 'a'), null);
  },

  'turning moves the focal point like the server (QuarterTurn.focal); four turns are the identity'() {
    deepEqual(turnFocal({ x: 0.75, y: 0.25 }, 90), { x: 0.75, y: 0.75 });
    deepEqual(turnFocal({ x: 0.75, y: 0.25 }, 180), { x: 0.25, y: 0.75 });
    deepEqual(turnFocal({ x: 0.75, y: 0.25 }, 270), { x: 0.25, y: 0.25 });
    let f = { x: 0.3, y: 0.9 };
    for (let i = 0; i < 4; i++) f = turnFocal(f, 90);
    deepEqual(f, { x: 0.3, y: 0.9 });
    deepEqual(turnFocal(turnFocal({ x: 0.1, y: 0.2 }, 90), 270), { x: 0.1, y: 0.2 });
  },

  'tags are normalized like the server: trimmed, collapsed, lower case, no duplicates'() {
    deepEqual(parseTags('Urlaub, Meer ,  urlaub,, Am  See'), ['urlaub', 'meer', 'am see']);
    deepEqual(parseTags(''), []);
    equal(normalizeTag('  Großer   Baum '), 'großer baum');
  },

  'upload checks: image types, size limit, error keys, automatic and manual retries'() {
    ok(looksLikeImage(file('a.jpg')));
    ok(looksLikeImage(file('IMG_1.HEIC', '')));
    ok(looksLikeImage(file('x.png', 'image/png')), 'PNG is sent: the server explains the refusal');
    ok(!looksLikeImage(file('notes.txt', 'text/plain')));
    ok(tooLarge({ size: 25 * 1024 * 1024 + 1 }, 25));
    ok(!tooLarge({ size: 25 * 1024 * 1024 }, 25));
    ok(!tooLarge({ size: 10 }, undefined), 'no limit known: the server decides');
    equal(uploadErrorKey('heic_unsupported'), 'photos.upload.error.heic_unsupported');
    equal(uploadErrorKey('too_large'), 'photos.upload.error.too_large');
    equal(uploadErrorKey('something_else'), null);
    ok(retryable(busyError(), 1));
    ok(!retryable(busyError(), MAX_ATTEMPTS));
    ok(!retryable({ code: 'corrupt_image' }, 1));
    ok(retryableByHand({ kind: 'network' }));
    ok(retryableByHand(busyError()));
    ok(!retryableByHand({ kind: 'validation', code: 'unsupported_format' }));
    equal(retryDelay(busyError('3')), 3);
    equal(retryDelay(busyError('99')), 10);
    equal(retryDelay(busyError(null)), 2);
  },

  'filters: albums, persons on photos, hidden; a stale filter falls back to all'() {
    const persons = [{ id: '1', name: 'A' }, { id: '2', name: 'B' }, { id: '3', name: 'C' }];
    const photos = [
      { id: 'a', album: 'Herbst', persons: [1], enabled: true },
      { id: 'b', album: 'Herbst', persons: [1, 2], enabled: false },
      { id: 'c', album: '', persons: [], enabled: true },
      { id: 'd', album: 'Advent', persons: [], enabled: true },
    ];
    const o = filterOptions(photos, persons);
    deepEqual(o.albums.map((a) => [a.value, a.count]), [['album:Advent', 1], ['album:Herbst', 2]]);
    deepEqual(o.persons.map((p) => [p.value, p.count]), [['person:1', 2], ['person:2', 1]]);
    equal(o.hidden, 1);
    deepEqual(photos.filter((p) => matchesFilter(p, 'person:1')).map((p) => p.id), ['a', 'b']);
    deepEqual(photos.filter((p) => matchesFilter(p, 'hidden')).map((p) => p.id), ['b']);
    deepEqual(photos.filter((p) => matchesFilter(p, 'album:Advent')).map((p) => p.id), ['d']);
    equal(photos.filter((p) => matchesFilter(p, 'all')).length, 4);
    equal(validFilter('album:Sommer', photos, persons), 'all');
    equal(validFilter('person:3', photos, persons), 'all');
    equal(validFilter('person:2', photos, persons), 'person:2');
    equal(validFilter('hidden', photos.filter((p) => p.enabled), persons), 'all');
    ok(hasPerson(photos[0], '1') && !hasPerson(photos[2], 1));
  },

  'the edit body: trimmed texts, null date, normalized tags, numeric person ids (mock ids stay strings)'() {
    const body = toServerEdit(4, { caption: '  Am See ', takenOn: '', album: ' Sommer ', tags: 'See,baden', persons: '1,12', enabled: 'false' }, { x: 0.2, y: 0.8 });
    deepEqual(body, { version: 4, caption: 'Am See', takenOn: null, album: 'Sommer', tags: ['see', 'baden'], persons: [1, 12], enabled: false, focal: { x: 0.2, y: 0.8 } });
    deepEqual(toServerEdit(1, { persons: 'p1', enabled: 'true', takenOn: '2026-12-01' }, { x: 0.5, y: 0.5 }).persons, ['p1']);
    equal(toServerPersonId('7'), 7);
    deepEqual(previewQuery({ targetId: 't1', fit: 'fit' }), { w: '12', h: '8', targetId: 't1', fit: 'fit' });
    equal(paths.rotate('a b'), '/api/admin/photo/photos/a%20b/rotate');
  },

  async 'upload queue: one file after the other, a busy server is waited for (Retry-After), refusals are kept'() {
    const sent = [];
    const waits = [];
    let busyOnce = true;
    const queue = createUploadQueue({
      sleep: async (ms) => {
        waits.push(ms);
      },
      send: async (f, { onProgress }) => {
        sent.push(f.name);
        if (f.name === 'b.jpg' && busyOnce) {
          busyOnce = false;
          throw busyError('3');
        }
        if (f.name === 'bad.jpg') throw Object.assign(new Error('x'), { kind: 'validation', code: 'corrupt_image' });
        onProgress(0.5);
        onProgress(1);
        return { id: f.name };
      },
    });
    const states = [];
    queue.subscribe((s) => states.push(s));
    let finished = null;
    queue.onFinished((s) => {
      finished = s;
    });
    await queue.add([file('a.jpg'), file('b.jpg'), file('notes.txt', 'text/plain'), file('big.jpg', 'image/jpeg', 2 * 1024 * 1024), file('bad.jpg')], { maxUploadMb: 1 });
    deepEqual(sent, ['a.jpg', 'b.jpg', 'b.jpg', 'bad.jpg'], 'checked files are not sent; the busy one twice');
    deepEqual(waits, [3000]);
    const s = queue.state();
    equal(s.total, 5);
    equal(s.done, 2);
    equal(s.failed, 3);
    ok(!s.running);
    deepEqual(s.items.filter((i) => i.status === 'failed').map((i) => [i.name, i.error.code]),
      [['notes.txt', 'unsupported_format'], ['big.jpg', 'too_large'], ['bad.jpg', 'corrupt_image']]);
    ok(states.some((x) => x.current?.status === 'waiting-retry' && x.current.wait === 3), 'the wait is visible');
    ok(states.some((x) => x.current?.status === 'sending' && x.current.progress === 0.5), 'progress is reported');
    equal(finished?.done, 2);
  },

  async 'upload queue: gives up after five busy answers; a failed file can be sent again by hand'() {
    let busy = true;
    let calls = 0;
    const queue = createUploadQueue({
      sleep: async () => {},
      send: async () => {
        calls += 1;
        if (busy) throw busyError();
        return { id: 'x' };
      },
    });
    await queue.add([file('a.jpg')]);
    equal(calls, MAX_ATTEMPTS);
    const failed = queue.state().items[0];
    equal(failed.status, 'failed');
    busy = false;
    await queue.retry(failed.id);
    equal(queue.state().items[0].status, 'done');
    queue.clear();
    equal(queue.state().total, 0);
  },

  async 'upload queue: abort stops the batch; the file in flight ends as cancelled'() {
    let release;
    const queue = createUploadQueue({
      sleep: async () => {},
      send: (f, { signal }) => new Promise((resolve, reject) => {
        release = resolve;
        signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
      }),
    });
    const done = queue.add([file('a.jpg'), file('b.jpg')]);
    await tick();
    ok(queue.state().running);
    queue.abort();
    await done;
    ok(!queue.state().running);
    equal(queue.state().items.filter((i) => i.status === 'done').length, 0);
    ok(release);
  },

  async 'mock: upload sends the CSRF header; refusals, busy and the new photo look like the server'() {
    const { mock, api } = await mockApi();
    const send = fetchSender(api, mock.fetch);
    const progress = [];
    const created = await send(file('Neu.jpg'), { onProgress: (p) => progress.push(p) });
    ok(created.id && created.thumbUrl.startsWith('data:image/svg+xml'), 'created with a painted thumbnail');
    deepEqual(progress, [0.5, 1]);
    const posted = mock.log.filter((l) => l.method === 'POST' && l.path === paths.photos());
    equal(posted.at(-1).headers['x-csrf-token'], mock.session.csrfToken);
    let err = null;
    try {
      await send(file('IMG_1.HEIC', 'image/heic'), { onProgress: () => {} });
    } catch (e) {
      err = e;
    }
    equal(err?.code, 'heic_unsupported');
    equal(err?.status, 415);
    err = null;
    try {
      await send(file('busy.jpg'), { onProgress: () => {} });
    } catch (e) {
      err = e;
    }
    equal(err?.code, 'busy');
    equal(err?.retryAfter, 1);
    ok(retryable(err, 1));
    const again = await send(file('busy.jpg'), { onProgress: () => {} });
    ok(again.id);
    const list = await api.request('GET', paths.photos());
    equal(list.length, 12, 'ten demo photos plus two uploads');
  },

  async 'mock: edit with optimistic locking, turning moves size and focal point, delete'() {
    const { api } = await mockApi();
    const [first] = await api.request('GET', paths.photos());
    const edited = await api.request('PUT', paths.photo(first.id), { body: { version: first.version, caption: ' Neuer  Titel ', tags: ['A', 'a'], focal: { x: 0.25, y: 0.5 } } });
    equal(edited.caption, 'Neuer Titel');
    deepEqual(edited.tags, ['a']);
    let err = null;
    try {
      await api.request('PUT', paths.photo(first.id), { body: { version: first.version, caption: 'x' } });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'conflict');
    equal(err?.current?.caption, 'Neuer Titel');
    const turned = await api.request('POST', paths.rotate(first.id), { body: { version: edited.version, degrees: 90 } });
    equal(turned.width, edited.height);
    deepEqual(turned.focal, turnFocal(edited.focal, 90));
    ok(turned.thumbUrl !== edited.thumbUrl, 'a turned photo has a new thumbnail URL');
    await api.request('DELETE', paths.photo(first.id));
    err = null;
    try {
      await api.request('GET', paths.photo(first.id));
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'not_found');
  },

  async 'mock: upload limits are validated like the server; fresh=1 has no photos'() {
    const { api } = await mockApi();
    const s = await api.request('PUT', paths.settings(), { body: { maxUploadMb: 10, maxMegapixels: 40 } });
    deepEqual(s, { maxUploadMb: 10, maxMegapixels: 40 });
    let err = null;
    try {
      await api.request('PUT', paths.settings(), { body: { maxUploadMb: 0 } });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'validation');
    ok(err.fields.maxUploadMb);
    const fresh = await mockApi('fresh=1');
    deepEqual(await fresh.api.request('GET', paths.photos()), []);
  },

  async 'xhr sender: CSRF header, progress, JSON answer, Retry-After of a busy answer'() {
    const api = { csrfToken: 'tok', session: async () => ({ csrfToken: 'tok2' }), request: async () => null };
    const made = [];
    class FakeXhr {
      constructor() {
        this.headers = {};
        this.upload = {};
        made.push(this);
      }
      open(method, url) {
        this.method = method;
        this.url = url;
      }
      setRequestHeader(k, v) {
        this.headers[k] = v;
      }
      getResponseHeader(k) {
        return k === 'Retry-After' ? this.retryAfter ?? null : null;
      }
      send() {
        setTimeout(() => {
          this.upload.onprogress?.({ lengthComputable: true, loaded: 5, total: 10 });
          this.status = made.length === 1 ? 201 : 503;
          this.retryAfter = '4';
          this.responseText = made.length === 1 ? '{"id":"n1"}' : '{"code":"busy"}';
          this.onload();
        }, 0);
      }
    }
    const send = xhrSender(api, () => new FakeXhr());
    const progress = [];
    const photo = await send(file('a.jpg'), { onProgress: (p) => progress.push(p) });
    deepEqual(photo, { id: 'n1' });
    equal(made[0].method, 'POST');
    equal(made[0].url, paths.photos());
    equal(made[0].headers['X-CSRF-Token'], 'tok');
    equal(made[0].headers['Content-Type'], 'image/jpeg');
    deepEqual(progress, [0.5]);
    let err = null;
    try {
      await send(file('b.jpg'), { onProgress: () => {} });
    } catch (e) {
      err = e;
    }
    equal(err?.code, 'busy');
    equal(err?.retryAfter, 4);
  },

  async 'tag editor (DOM): Enter adds normalized tags, a chip removes itself, the hidden value follows'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    configure({ i18n: { t: (k) => k, has: () => false, tn: (k, n) => `${n}`, lang: 'de' } });
    const { tagEditor } = await import('../sections/photos/tags.js');
    const form = document.createElement('form');
    const ed = tagEditor(fakeCtx(), { name: 'tags', value: ['see'], suggestions: ['baden', 'see'] });
    form.append(ed);
    document.body.append(form);
    let inputs = 0;
    form.addEventListener('input', () => {
      inputs += 1;
    });
    const hidden = form.querySelector('input[name="tags"]');
    const text = ed.querySelector('input.ui-input');
    text.value = ' Am  Strand, see';
    text.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    equal(hidden.value, 'see,am strand');
    ok(inputs > 0, 'the save bar hears the change');
    deepEqual([...ed.querySelectorAll('datalist option')].map((o) => o.value), ['baden']);
    ed.querySelector('.photos-tag').click();
    equal(hidden.value, 'am strand');
    hidden.value = 'x,y';
    hidden.dispatchEvent(new Event('ui-reset'));
    deepEqual(ed.getValue(), ['x', 'y']);
    equal(ed.querySelectorAll('.photos-tag').length, 2);
    form.remove();
  },
  // ------------------------------------------------------------------ fix round 1 (adversary findings)

  async 'regression: "Stopp" while the queue waits for Retry-After never sends the file afterwards (xhr sender)'() {
    const api = { csrfToken: 'tok', session: async () => ({ csrfToken: 'tok' }), request: async () => null };
    const sent = [];
    class FakeXhr {
      constructor() {
        this.upload = {};
        this.aborted = false;
      }
      open() {}
      setRequestHeader() {}
      getResponseHeader(k) {
        return k === 'Retry-After' ? '1' : null;
      }
      abort() {
        this.aborted = true;
        this.onabort?.();
      }
      send() {
        const n = sent.push(this);
        setTimeout(() => {
          if (this.aborted) return;
          this.status = n === 1 ? 503 : 201;
          this.responseText = n === 1 ? '{"code":"busy"}' : '{"id":"created-after-stop"}';
          this.onload();
        }, 5);
      }
    }
    const queue = createUploadQueue({
      send: xhrSender(api, () => new FakeXhr()),
      // like the real sleep: resolves at once when the signal aborts
      sleep: (ms, signal) => new Promise((resolve) => signal.addEventListener('abort', resolve, { once: true })),
    });
    const done = queue.add([file('a.jpg')]);
    await tick(30);
    equal(queue.state().current?.status, 'waiting-retry');
    queue.abort();
    await done;
    await tick(30);
    equal(sent.length, 1, 'no request after "Stopp"');
    equal(sent.filter((x) => !x.aborted && x.status === 201).length, 0);
    ok(!queue.state().running);
  },

  async 'regression: both senders refuse an already aborted signal before sending anything'() {
    const api = { csrfToken: 'tok', session: async () => ({ csrfToken: 'tok' }), request: async () => null };
    let xhrs = 0;
    let fetches = 0;
    const controller = new AbortController();
    controller.abort();
    const senders = [
      xhrSender(api, () => {
        xhrs += 1;
        return { upload: {}, open() {}, setRequestHeader() {}, send() {}, abort() {} };
      }),
      fetchSender(api, async () => {
        fetches += 1;
        return { ok: true, status: 201, text: async () => '{}', headers: { get: () => null } };
      }),
    ];
    for (const send of senders) {
      let err = null;
      try {
        await send(file('a.jpg'), { signal: controller.signal, onProgress: () => {} });
      } catch (e) {
        err = e;
      }
      equal(err?.name, 'AbortError');
    }
    equal(xhrs, 0);
    equal(fetches, 0);
  },

  async 'regression: the upload XHR has a deadline; a timeout ends as a network error (manual retry)'() {
    ok(uploadTimeoutMs(file('a.jpg', 'image/jpeg', 0)) >= 120_000);
    ok(uploadTimeoutMs({ size: 100 * 1024 * 1024 }) > uploadTimeoutMs({ size: 1024 * 1024 }), 'larger files get more time');
    ok(uploadTimeoutMs({ size: 100 * 1024 * 1024 }) <= 15 * 60_000, 'but not forever');
    const api = { csrfToken: 'tok', session: async () => ({ csrfToken: 'tok' }), request: async () => null };
    let made = null;
    const send = xhrSender(api, () => {
      made = { upload: {}, open() {}, setRequestHeader() {}, abort() {}, send() {
        setTimeout(() => this.ontimeout?.(), 0);
      } };
      return made;
    });
    let err = null;
    try {
      await send(file('a.jpg'), { onProgress: () => {} });
    } catch (e) {
      err = e;
    }
    ok(made.timeout > 0, 'xhr.timeout is set');
    equal(err?.kind, 'network');
    ok(retryableByHand(err));
  },

  async 'regression: retryWhileBusy waits for a busy server (turning during uploads), gives up after MAX_ATTEMPTS'() {
    const waits = [];
    let calls = 0;
    const result = await retryWhileBusy(async () => {
      calls += 1;
      if (calls < 3) throw busyError('2');
      return 'turned';
    }, { sleep: async (ms) => waits.push(ms) });
    equal(result, 'turned');
    deepEqual(waits, [2000, 2000]);
    calls = 0;
    let err = null;
    try {
      await retryWhileBusy(async () => {
        calls += 1;
        throw busyError();
      }, { sleep: async () => {} });
    } catch (e) {
      err = e;
    }
    equal(calls, MAX_ATTEMPTS);
    equal(err?.code, 'busy');
    calls = 0;
    try {
      await retryWhileBusy(async () => {
        calls += 1;
        throw Object.assign(new Error('x'), { kind: 'conflict' });
      }, { sleep: async () => {} });
    } catch (e) {
      err = e;
    }
    equal(calls, 1, 'other errors are not retried');
    const controller = new AbortController();
    calls = 0;
    try {
      await retryWhileBusy(async () => {
        calls += 1;
        throw busyError();
      }, { sleep: async () => controller.abort(), signal: controller.signal });
    } catch (e) {
      err = e;
    }
    equal(calls, 1, 'leaving the page stops the retries');
  },

  'regression: taps count on the drawn picture, not on a letterbox (object-fit: contain)'() {
    // a 2:3 portrait picture in a 600 x 600 box: drawn 400 x 600, 100 px letterbox left and right
    const box = { left: 10, top: 20, width: 600, height: 600 };
    deepEqual(containRect(box, 2000, 3000), { left: 110, top: 20, width: 400, height: 600 });
    deepEqual(focalFromTap(110, 20, containRect(box, 2000, 3000)), { x: 0, y: 0 });
    deepEqual(focalFromTap(510, 620, containRect(box, 2000, 3000)), { x: 1, y: 1 });
    deepEqual(focalFromTap(60, 320, containRect(box, 2000, 3000)), { x: 0, y: 0.5 }, 'a tap in the letterbox clamps to the edge');
    // a landscape picture in a tall box: letterbox above and below
    deepEqual(containRect({ left: 0, top: 0, width: 300, height: 400 }, 600, 300), { left: 0, top: 125, width: 300, height: 150 });
    // no size known: the box itself
    deepEqual(containRect(box, 0, 0), box);
  },

  async 'regression (DOM): a typed but unconfirmed tag is in the form state at once and becomes a chip on leaving the field'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    configure({ i18n: { t: (k) => k, has: () => false, tn: (k, n) => `${n}`, lang: 'de' } });
    const { tagEditor } = await import('../sections/photos/tags.js');
    const form = document.createElement('form');
    const ed = tagEditor(fakeCtx(), { name: 'tags', value: ['see'], suggestions: [] });
    form.append(ed);
    document.body.append(form);
    let inputs = 0;
    form.addEventListener('input', () => {
      inputs += 1;
    });
    const text = ed.querySelector('input.ui-input');
    text.focus();
    text.value = 'Urlaub';
    text.dispatchEvent(new Event('input', { bubbles: true }));
    equal(readForm(form).tags, 'see,urlaub', 'typed text is saved with "Speichern"');
    ok(inputs > 0, 'the save bar hears it (dirty state)');
    deepEqual(ed.getValue(), ['see', 'urlaub']);
    text.blur();
    text.dispatchEvent(new Event('change', { bubbles: true }));
    equal(text.value, '', 'leaving the field confirms the text');
    deepEqual([...ed.querySelectorAll('.photos-tag')].map((b) => b.textContent), ['see', 'urlaub']);
    equal(readForm(form).tags, 'see,urlaub');
    // a comma typed on a phone keyboard (keydown 'Unidentified'): the input event splits
    text.value = 'meer, ber';
    text.dispatchEvent(new KeyboardEvent('keydown', { key: 'Unidentified', bubbles: true, cancelable: true }));
    text.dispatchEvent(new Event('input', { bubbles: true }));
    deepEqual([...ed.querySelectorAll('.photos-tag')].map((b) => b.textContent), ['see', 'urlaub', 'meer']);
    equal(text.value, 'ber', 'the text after the comma stays in the field');
    equal(readForm(form).tags, 'see,urlaub,meer,ber');
    // "Verwerfen" restores the value and drops the typed text
    const hidden = form.querySelector('input[name="tags"]');
    hidden.value = 'see';
    hidden.dispatchEvent(new Event('ui-reset'));
    equal(text.value, '');
    deepEqual(ed.getValue(), ['see']);
    form.remove();
  },

  async 'regression (DOM): without devices the preview still works at the default size'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { mock, api } = await mockApi();
    mock.backend.state.targets.splice(0);
    const i18n = { t: (k) => k, has: () => true, tn: (k, n) => `${k}:${n}`, lang: 'de' };
    configure({ i18n });
    const view = document.createElement('main');
    document.body.append(view);
    const app = {
      i18n, api, mock,
      data: { persons: async () => mock.persons, targets: async () => [] },
      router: { navigate: async () => {}, back: async () => {}, rerender: async () => {}, guards: { add: () => () => true } },
      shell: { view, setBar: () => {}, isPhone: () => false, onLayoutChange: () => () => {} },
      now: () => new Date('2026-12-19T06:42:00Z'),
      timeZone: 'Europe/Berlin',
    };
    const route = { kind: 'section', id: 'photos', section: { id: 'photos', route: 'photos', titleKey: 'nav.photos', tab: false }, sub: [], path: 'photos', query: new URLSearchParams() };
    const controller = new AbortController();
    const photos = await api.request('GET', paths.photos());
    const first = (photos.items ?? photos)[0];
    const { ctx, dispose } = createPageContext({ app, route, params: { id: first.id }, signal: controller.signal });
    try {
      const { renderDetail } = await import('../sections/photos/detail.js');
      await renderDetail(ctx);
      const target = view.querySelector('[name="previewTarget"]');
      ok(target, 'the device choice is there');
      deepEqual([...target.options].map((o) => [o.value, o.textContent]), [['', 'photos.preview.defaultTarget']]);
      ok(view.querySelector('.photos-preview-notargets a'), 'and a link to add a device');
      const details = view.querySelector('#photos-preview');
      details.open = true;
      details.dispatchEvent(new Event('toggle'));
      const img = view.querySelector('.photos-preview-img');
      for (let i = 0; i < 100 && img.hidden; i += 1) await tick(10);
      ok(!img.hidden, `the preview is shown: ${view.querySelector('.photos-preview-state')?.textContent}`);
      ok(img.alt.includes('photos.preview.alt'));
    } finally {
      controller.abort();
      dispose();
      view.remove();
    }
  },
};
