// Photos section: pure logic (js/photos-model.js), the raw upload in js/api.js, and the i18n keys of the section.
import { deepEqual, equal, ok } from './assert.js';
import { focalFromTap, hasPerson, looksLikeImage, parseTags, photoPersons, previewPath, retryableUpload, tooLarge,
  uploadErrorKey }
  from '../../js/photos-model.js';
import { apiUpload, setCsrfToken } from '../../js/api.js';

export const tests = {
  'person ids match although the persons API sends strings and photos numbers'() {
    const persons = [{ id: '1', name: 'Anna' }, { id: '2', name: 'Ben' }];
    const photo = { persons: [2, 1, 7] };
    ok(hasPerson(photo, '1'), 'the edit form must pre-check Anna, or saving drops her');
    ok(hasPerson(photo, 2));
    ok(!hasPerson(photo, '3'));
    ok(!hasPerson({}, '1'));
    deepEqual(photoPersons(photo, persons).map((p) => p.name), ['Ben', 'Anna'], 'unknown ids are left out');
    deepEqual(photoPersons({ persons: null }, persons), []);
  },
  'a tap sets the focal point relative to the picture, clamped and rounded'() {
    const rect = { left: 10, top: 20, width: 200, height: 100 };
    deepEqual(focalFromTap(110, 70, rect), { x: 0.5, y: 0.5 });
    deepEqual(focalFromTap(10, 20, rect), { x: 0, y: 0 });
    deepEqual(focalFromTap(500, -40, rect), { x: 1, y: 0 });
    deepEqual(focalFromTap(43.3, 95, rect), { x: 0.17, y: 0.75 });
    deepEqual(focalFromTap(1, 1, { left: 0, top: 0, width: 0, height: 0 }), { x: 0.5, y: 0.5 });
  },
  'tags are split at commas, trimmed, lower-cased and unique'() {
    deepEqual(parseTags(' Urlaub, Meer ,urlaub,,  Neckar  Tal '), ['urlaub', 'meer', 'neckar tal']);
    deepEqual(parseTags(''), []);
    deepEqual(parseTags(null), []);
  },
  'refused uploads have a message of their own, other errors fall back'() {
    equal(uploadErrorKey('heic_unsupported'), 'photos.upload.heic_unsupported');
    equal(uploadErrorKey('too_large'), 'photos.upload.too_large');
    equal(uploadErrorKey('not_found'), null);
    ok(looksLikeImage({ type: 'image/jpeg', name: 'a' }));
    ok(looksLikeImage({ type: '', name: 'IMG_0001.HEIC' }), 'HEIC goes to the server, which explains the refusal');
    ok(!looksLikeImage({ type: 'application/pdf', name: 'scan.pdf' }));
    equal(uploadErrorKey('unsupported_format'), 'photos.upload.unsupported_format');
    equal(uploadErrorKey('unsupported_media_type'), null, 'the content type is not checked any more');
  },
  'files above the upload limit are refused before sending, busy uploads are retried a few times'() {
    const mib = 1024 * 1024;
    ok(!tooLarge({ size: 25 * mib }, 25), 'exactly the limit is fine');
    ok(tooLarge({ size: 25 * mib + 1 }, 25));
    ok(!tooLarge({ size: 80 * mib }, undefined), 'no limit known: the server decides');
    ok(!tooLarge(null, 25));
    ok(retryableUpload({ code: 'busy' }, 1));
    ok(!retryableUpload({ code: 'busy' }, 5), 'at most five attempts');
    ok(!retryableUpload({ code: 'too_large' }, 1));
  },
  'the preview path carries the widget size and options'() {
    equal(previewPath('a b', { targetId: 't1', fit: 'fit' }),
      '/admin/photo/photos/a%20b/preview.png?w=12&h=8&targetId=t1&fit=fit');
    equal(previewPath('x', { w: 6, h: 4 }), '/admin/photo/photos/x/preview.png?w=6&h=4');
  },
  async 'an upload sends the file as the raw body with the CSRF header'() {
    const calls = [];
    const original = globalThis.fetch;
    globalThis.fetch = async (url, init) => {
      calls.push({ url, init });
      return new Response(JSON.stringify({ id: 'p1' }), { status: 201, headers: { 'Content-Type': 'application/json' } });
    };
    try {
      setCsrfToken('token-1');
      const file = new Blob([new Uint8Array([0xff, 0xd8, 0xff])], { type: 'image/jpeg' });
      deepEqual(await apiUpload('/admin/photo/photos', file), { id: 'p1' });
      equal(calls.length, 1);
      equal(calls[0].url, '/api/admin/photo/photos');
      equal(calls[0].init.method, 'POST');
      equal(calls[0].init.headers['Content-Type'], 'image/jpeg');
      equal(calls[0].init.headers['X-CSRF-Token'], 'token-1');
      equal(calls[0].init.body, file);
      // a file without a type (some HEIC files) is sent as octet-stream: the server sniffs the content
      await apiUpload('/admin/photo/photos', new Blob([new Uint8Array([1])]));
      equal(calls[1].init.headers['Content-Type'], 'application/octet-stream');
    } finally {
      globalThis.fetch = original;
      setCsrfToken(null);
    }
  },
  async 'every key the section uses exists in DE and EN'(ctx) {
    const source = await ctx.readText('js/photos.js') + await ctx.readText('js/photos-model.js');
    const keys = new Set([...source.matchAll(/t\('((?:photos|nav|common)\.[A-Za-z.]+)'/g)].map((m) => m[1]));
    for (const code of ['heic_unsupported', 'unsupported_format', 'too_many_pixels', 'too_many_scans',
      'corrupt_image', 'empty_upload', 'too_large', 'busy']) {
      keys.add('photos.upload.' + code);
    }
    ok(keys.size > 30, 'keys found: ' + keys.size);
    for (const lang of ['de', 'en']) {
      const messages = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      deepEqual([...keys].filter((key) => !(key in messages)), [], `missing in ${lang}.json`);
    }
    const de = JSON.parse(await ctx.readText('i18n/de.json'));
    equal(de['nav.photos'], 'Fotos');
  },
  async 'the file picker takes several images and the section is registered'(ctx) {
    const source = await ctx.readText('js/photos.js');
    ok(/type: 'file', accept: 'image\/jpeg', multiple: true/.test(source), 'input type=file accept=image/jpeg multiple');
    ok(/addEventListener\('drop'/.test(source), 'drag and drop on desktop');
    ok(!/crypto\.|serviceWorker|clipboard/.test(source), 'no secure-context APIs');
    ok(!/innerHTML/.test(source), 'no HTML from strings');
    const app = await ctx.readText('js/app.js');
    ok(app.includes("['photos', (root) => renderPhotos(root)]"), 'section registered');
  },
};
