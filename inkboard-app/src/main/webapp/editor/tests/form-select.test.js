// Select fields of the generic config form produce only values the SERVER accepts (ConfigSchema rule:
// select -> one of the option values, never null). Regression 2026-12-19: the form turned the server's
// "" options (photo.daily album "all albums", wifi.qr network "none", messages.message message "none") into null and
// offered a client-side "(none)" = null for every optional select; the server answered 400 "missing" on save.
// The end-to-end proof against the real server is step 3b of scripts/browser-check-editor.mjs.
import { equal, ok, skip, rejects } from './assert.js';
import { createApi } from '../../lib/api.js';
import { createMockBackend } from '../mock-api.js';
import { coerceValue, schemaToFormModel, validateValues } from '../../lib/form-model.js';

const L = (de, en) => ({ de, en });
// shapes as GET /api/admin/widget-types sends them (photo.daily, weather.sunmoon)
const schema = {
  fields: [
    { key: 'album', type: 'select', label: L('Album', 'Album'), required: false, default: '',
      options: [{ value: '', label: L('Alle Alben', 'All albums') }, { value: 'Weihnachten', label: L('Weihnachten', 'Christmas') }] },
    { key: 'layout', type: 'select', label: L('Anordnung', 'Layout'), required: false, default: 'auto',
      options: [{ value: 'auto', label: L('Automatisch', 'Automatic') }, { value: 'row', label: L('Zeile', 'Row') }] },
  ],
};
const i18n = { lang: 'de', t: (k) => k };

export const tests = {
  async 'the mock backend rejects a null select like the server (400 missing)'() {
    const backend = createMockBackend({ latencyMs: 0 });
    const api = createApi({ fetch: backend.fetch, createObjectURL: () => 'blob:x', onUnauthorized() {}, onPasswordChangeRequired() {} });
    await api.login('admin', 'admin');
    const [target] = await api.listTargets();
    await rejects(() => api.widgetPreview(target.id, { type: 'core.clock', w: 6, h: 2, config: { dateStyle: null } }),
      (e) => e.kind === 'validation' && e.fields['config.dateStyle'] === 'missing');
  },
  'coerceValue keeps "" when it is an option of the select'() {
    const album = schemaToFormModel(schema).fields[0];
    equal(coerceValue(album, ''), '');
    equal(coerceValue(album, 'Weihnachten'), 'Weihnachten');
  },
  'coerceValue maps "" to null only when "" is no option (unset)'() {
    const layout = schemaToFormModel(schema).fields[1];
    equal(coerceValue(layout, ''), null);
    equal(coerceValue(layout, 'row'), 'row');
    equal(coerceValue({ type: 'select' }, ''), null);
  },
  'the "" option is valid on the client as on the server'() {
    ok(validateValues(schema, { album: '', layout: 'auto' }).valid);
  },
  async 'the form offers no client-only empty choice and "" stays ""'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { renderConfigForm } = await import('../../lib/forms.js');
    const box = document.createElement('div');
    document.body.append(box);
    let latest = null;
    try {
      renderConfigForm(box, { schema, values: { album: 'Weihnachten' }, persons: [], i18n, onChange: (v) => { latest = v; } });
      const album = box.querySelector('select[name="album"]');
      const layout = box.querySelector('select[name="layout"]');
      equal(album.options.length, 2, 'only the server options');
      equal(layout.options.length, 2, 'no "(none)" for an optional select with a valid value');
      album.value = '';
      album.dispatchEvent(new Event('change', { bubbles: true }));
      equal(latest.album, '', '"all albums" is sent as ""');
    } finally {
      box.remove();
    }
  },
  async 'a value that is no option shows a placeholder that cannot be chosen'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { renderConfigForm } = await import('../../lib/forms.js');
    const box = document.createElement('div');
    document.body.append(box);
    try {
      renderConfigForm(box, { schema, values: { album: 'Sommer (gelöscht)' }, persons: [], i18n });
      const album = box.querySelector('select[name="album"]');
      equal(album.options.length, 3);
      ok(album.options[0].disabled, 'placeholder disabled');
    } finally {
      box.remove();
    }
  },
};
