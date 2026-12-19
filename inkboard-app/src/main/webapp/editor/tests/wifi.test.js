// Wi-Fi section (js/wifi.js): the write-only password in the request body, the SSID byte count, translations and
// the leave guard.
import { deepEqual, equal, ok } from './assert.js';

export const tests = {
  async 'the password is sent only when typed; empty keeps the stored one; open removes it'() {
    const { networkBody } = await import('../../js/wifi.js');
    const stored = { id: '3', hasPassword: true };
    const values = { name: ' Gäste-WLAN ', ssid: ' Gast ', security: 'WPA', password: '', hidden: false };
    deepEqual(networkBody(values, stored), { name: 'Gäste-WLAN', ssid: ' Gast ', security: 'WPA', hidden: false },
      'empty field on edit: no password member (unchanged)');
    equal(networkBody({ ...values, password: 'neu-12345' }, stored).password, 'neu-12345');
    equal(networkBody(values, null).password, null, 'a new network without password: the server asks for one');
    equal(networkBody({ ...values, security: 'nopass', password: 'ignored' }, stored).password, null,
      'open: the stored password is removed, a typed one is never sent');
    ok(!('password' in networkBody({ ...values, security: 'nopass' }, { id: '4', hasPassword: false })));
    ok(!('password' in networkBody({ ...values, security: 'nopass' }, null)));
  },
  async 'the SSID length is counted in UTF-8 bytes'() {
    const { utf8Length } = await import('../../js/wifi.js');
    equal(utf8Length('Gast'), 4);
    equal(utf8Length('Gäste'), 6);
    equal(utf8Length(''), 0);
    equal(utf8Length(null), 0);
  },
  async 'every wifi text exists in German and English, and the section is registered'(ctx) {
    const source = await ctx.readText('js/wifi.js');
    const de = JSON.parse(await ctx.readText('i18n/de.json'));
    const en = JSON.parse(await ctx.readText('i18n/en.json'));
    const keys = [...source.matchAll(/t\('(wifi\.[A-Za-z.]+)'/g)].map((m) => m[1])
      .filter((key) => !key.endsWith('.'));
    ok(keys.length > 10, 'keys found');
    for (const key of keys) {
      ok(key in de, 'de: ' + key);
      ok(key in en, 'en: ' + key);
    }
    for (const value of ['WPA', 'SAE', 'WEP', 'nopass']) {
      for (const prefix of ['wifi.security.', 'wifi.security.short.']) {
        ok(prefix + value in de && prefix + value in en, prefix + value);
      }
    }
    ok('nav.wifi' in de && 'nav.wifi' in en);
    ok(source.includes('setLeaveGuard(() => formsDirty(root))'));
    ok((await ctx.readText('js/app.js')).includes("['wifi', (root) => renderWifi(root)]"));
    const editorDe = JSON.parse(await ctx.readText('editor/messages/de.json'));
    const editorEn = JSON.parse(await ctx.readText('editor/messages/en.json'));
    equal(editorDe['module.wifi'], 'WLAN');
    equal(editorEn['module.wifi'], 'Wi-Fi');
  },
  async 'Android quote stripping is warned about, values stay as typed'() {
    const { androidStripsQuotes, networkBody } = await import('../../js/wifi.js');
    equal(androidStripsQuotes('"Gast"'), true);
    equal(androidStripsQuotes('""'), true);
    equal(androidStripsQuotes('"'), false);
    equal(androidStripsQuotes('"Gast'), false);
    equal(androidStripsQuotes('Ga"st"x'), false);
    equal(androidStripsQuotes(null), false);
    deepEqual(networkBody({ name: 'n', ssid: '"Gast"', security: 'SAE', password: '"pw-12345"', hidden: false }, null),
      { name: 'n', ssid: '"Gast"', security: 'SAE', hidden: false, password: '"pw-12345"' });
  },
  async 'a 409 edit conflict continues from the server state, so saving again does not conflict forever'() {
    const { afterConflict } = await import('../../js/wifi.js');
    const loaded = { id: '3', version: 1, name: 'alt' };
    const current = { id: '3', version: 2, name: 'neu', hasPassword: true };
    equal(afterConflict(loaded, { status: 409, code: 'conflict', current }), current);
    equal(afterConflict(loaded, { status: 409, code: 'busy', current: null }), loaded, 'busy: retry as is');
    equal(afterConflict(loaded, { status: 400, code: 'validation_failed', current: null }), loaded);
    equal(afterConflict(loaded, null), loaded);
  },
  async 'the form takes the version of the conflict for the next PUT'(ctx) {
    const source = await ctx.readText('js/wifi.js');
    ok(source.includes('network = current;'), 'adopts the current network');
    ok(source.includes('version: network.version'), 'sends the adopted version');
  },
};
