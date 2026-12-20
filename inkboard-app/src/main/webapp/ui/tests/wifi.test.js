// Unit tests of the section "WLAN für Gäste" (wifi): the pure model (rules of WifiInput / WifiSecurity, request
// bodies, error mapping), the mock backend (same rules and shapes as WifiResource) and, in a browser, the network
// fields (reveal toggle, live hints) and the server-error mapping. Runs under node (scripts/test-frontend.sh) and in
// the browser (ui/tests/index.html); DOM tests skip under node.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes, networkFields, networkSummary, showServerErrors } from '../sections/wifi.js';
import {
  utf8Length, androidStripsQuotes, nameProblem, ssidProblem, passwordProblem, networkBody, afterConflict, serverProblems,
  problemKey, previewQuery, previewPath, sortNetworks, PROBLEM_KEYS,
} from '../sections/wifi/model.js';
import { fetchPng } from '../components/download.js';
import { createUiMock } from '../core/mock.js';

const needsDom = () => {
  if (typeof document === 'undefined') skip('needs a DOM');
};

/** A mock with an authenticated session and a tiny JSON client (CSRF header like lib/api.js). */
async function mockClient(flags = '') {
  const mock = await createUiMock({ params: new URLSearchParams(flags) });
  const call = async (method, path, body) => {
    const res = await mock.fetch(path, {
      method,
      headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': mock.session.csrfToken },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const type = res.headers.get('Content-Type') ?? '';
    if (type.startsWith('image/')) return { status: res.status, type, body: await res.blob() };
    const text = await res.text();
    return { status: res.status, type, body: text ? JSON.parse(text) : null };
  };
  return { mock, call };
}

/** A minimal page context for the field builders (German strings echo their key and params). */
function fakeCtx() {
  return {
    t: (key, p) => (p ? `${key} ${JSON.stringify(p)}` : key),
    lang: 'de',
  };
}

export const tests = {
  'the section has a list page and a detail page'() {
    equal(typeof routes[''], 'function');
    equal(typeof routes[':id'], 'function');
  },

  // ---------------------------------------------------------------- model
  'SSIDs count UTF-8 bytes: umlauts twice, emoji four times; spaces are kept'() {
    equal(utf8Length('Gast'), 4);
    equal(utf8Length('Gäste'), 6);
    equal(utf8Length('😀'), 4);
    equal(ssidProblem('a'.repeat(32)), null);
    equal(ssidProblem('ä'.repeat(16)), null);
    equal(ssidProblem(`${'ä'.repeat(16)}x`), 'tooLong');
    equal(ssidProblem('   '), 'required');
    equal(ssidProblem(' Gast '), null, 'leading/trailing spaces are part of the name');
    equal(ssidProblem('a\nb'), 'control');
    equal(ssidProblem('a\u0085'), 'control', 'C1 control');
    equal(ssidProblem('a\ud800'), 'encoding', 'lone surrogate');
  },
  'names are trimmed, at most 100 characters, without control characters'() {
    equal(nameProblem(''), 'required');
    equal(nameProblem('   '), 'required');
    equal(nameProblem(` ${'x'.repeat(100)} `), null);
    equal(nameProblem('x'.repeat(101)), 'tooLong');
    equal(nameProblem('a\tb'), 'control');
  },
  'passwords follow WifiSecurity.passwordProblem'() {
    equal(passwordProblem('WPA', ''), 'required');
    equal(passwordProblem('WPA', '', { hasStored: true }), null, 'empty keeps the stored one');
    equal(passwordProblem('WPA', '1234567'), 'wpaLength');
    equal(passwordProblem('WPA', '12345678'), null);
    equal(passwordProblem('WPA', 'x'.repeat(63)), null);
    equal(passwordProblem('WPA', 'a'.repeat(64)), null, '64 hex digits');
    equal(passwordProblem('WPA', 'g'.repeat(64)), 'wpaHex');
    equal(passwordProblem('WPA', 'x'.repeat(65)), 'tooLongInput');
    equal(passwordProblem('WPA', 'Grüße-123'), 'wpaAscii');
    equal(passwordProblem('SAE', 'a'.repeat(64)), 'saeLength', 'SAE has no raw hex key');
    equal(passwordProblem('SAE', 'Grüße-123'), 'saeAscii');
    equal(passwordProblem('SAE', 'regentonne'), null);
    equal(passwordProblem('WEP', 'abcde'), null);
    equal(passwordProblem('WEP', 'abcdefghijklm'), null);
    equal(passwordProblem('WEP', '0123456789'), null);
    equal(passwordProblem('WEP', '0123456789abcdef0123456789'), null);
    equal(passwordProblem('WEP', 'abcdef'), 'wep');
    equal(passwordProblem('WEP', 'ghijklmnop'), 'wep', '10 characters must be hex');
    equal(passwordProblem('nopass', ''), null);
  },
  'Android strips double quotes around a value (warning only)'() {
    ok(androidStripsQuotes('"Gast"'));
    ok(!androidStripsQuotes('"'));
    ok(!androidStripsQuotes('Gast"'));
    ok(!androidStripsQuotes(null));
  },
  'request body: a typed password is set, an empty field keeps it, "open" removes it'() {
    const values = { name: '  Gäste  ', ssid: ' Gast ', security: 'WPA', password: '', hidden: false };
    deepEqual(networkBody(values, null), { name: 'Gäste', ssid: ' Gast ', security: 'WPA', hidden: false, password: null },
      'a new network without a password sends null (the server asks for one)');
    deepEqual(networkBody(values, { hasPassword: true }), { name: 'Gäste', ssid: ' Gast ', security: 'WPA', hidden: false },
      'kept: no password property');
    equal(networkBody({ ...values, password: 'geheim123' }, { hasPassword: true }).password, 'geheim123');
    const open = networkBody({ ...values, security: 'nopass', password: 'ignored', hidden: true }, { hasPassword: true });
    ok('password' in open && open.password === null, 'open removes the stored password');
    equal(open.hidden, true);
    ok(!('password' in networkBody({ ...values, security: 'nopass' }, { hasPassword: false })));
    ok(!('password' in networkBody({ ...values, security: 'nopass' }, null)));
  },
  'a 409 edit conflict continues from the server state; other errors keep the network'() {
    const mine = { id: '1', version: 1 };
    const current = { id: '1', version: 2 };
    equal(afterConflict(mine, { kind: 'conflict', current }), current);
    equal(afterConflict(mine, { kind: 'busy' }), mine);
    equal(afterConflict(mine, { kind: 'conflict', current: null }), mine);
    equal(afterConflict(mine, { kind: 'validation' }), mine);
  },
  'server texts map to translated problems, unknown texts to the generic message'() {
    deepEqual(serverProblems({
      name: 'required', ssid: 'must have at most 32 bytes in UTF-8 (umlauts count twice)',
      password: 'a WPA passphrase has 8 to 63 characters (or 64 hex digits)',
    }), { name: 'required', ssid: 'tooLong', password: 'wpaLength' });
    const pw = (text) => serverProblems({ password: text }).password;
    equal(pw('required for WPA'), 'required');
    equal(pw('an open network (nopass) has no password'), 'open');
    equal(pw('must have at most 64 characters'), 'tooLongInput');
    equal(pw('64 characters must be hex digits (a raw WPA key); a passphrase has 8 to 63'), 'wpaHex');
    equal(pw('a WPA passphrase may only contain printable ASCII characters (no umlauts, no control characters)'), 'wpaAscii');
    equal(pw('a WPA3 (SAE) password has 8 to 63 characters'), 'saeLength');
    equal(pw('a WPA3 (SAE) password may only contain printable ASCII characters (no umlauts, no control characters)'), 'saeAscii');
    equal(pw('a WEP key has 5 or 13 ASCII characters or 10 or 26 hex digits'), 'wep');
    equal(pw('the stored password cannot be read; please enter it again'), 'reenter');
    equal(pw('the stored password does not suit SAE; please enter it again'), 'reenter');
    equal(serverProblems({ ssid: 'contains invalid characters' }).ssid, 'encoding');
    equal(serverProblems({ ssid: 'must not contain line breaks or control characters' }).ssid, 'control');
    equal(serverProblems({ security: 'must be WPA, WEP or nopass' }).security, 'invalid');
    equal(serverProblems({ name: 'something new' }).name, 'invalid');
    equal(problemKey('password', 'wep'), 'wifi.error.wep');
    equal(problemKey('name', 'invalid'), 'common.validation.invalid');
    equal(problemKey('nope', 'x'), 'common.validation.invalid');
  },
  'every problem code has a message in both languages'() {
    // keys are checked against the message files by the browser check (missing keys fail); here: the table is complete
    const codes = { password: ['required', 'tooLongInput', 'wpaLength', 'wpaHex', 'wpaAscii', 'saeLength', 'saeAscii', 'wep', 'open', 'reenter'],
      name: ['required', 'tooLong', 'control'], ssid: ['required', 'tooLong', 'control', 'encoding'] };
    for (const [f, list] of Object.entries(codes)) for (const c of list) ok(PROBLEM_KEYS[f][c], `${f}.${c}`);
  },
  'preview: 6×5 cells, the UI language, the version in the query'() {
    equal(previewPath({ id: '7' }), '/api/admin/wifi/networks/7/preview.png');
    deepEqual(previewQuery({ id: '7', version: 3 }, 'en'), { w: 6, h: 5, lang: 'en', v: '3' });
    equal(previewQuery({ id: '7' }, 'fr').lang, 'de');
  },
  'networks sort by name like the server, then by id'() {
    deepEqual(sortNetworks([{ id: '2', name: 'b' }, { id: '1', name: 'B' }, { id: '3', name: 'a' }]).map((n) => n.id), ['3', '1', '2']);
  },
  'the list row summary names SSID, security and password state (no password value)'() {
    const t = (k, p) => (p ? `${k}:${p.ssid}|${p.security}|${p.password}` : k);
    equal(networkSummary(t, { ssid: 'X', security: 'WPA', hasPassword: true }), 'wifi.row.sub:X|wifi.security.short.WPA|wifi.passwordStored');
    equal(networkSummary(t, { ssid: 'X', security: 'nopass', hasPassword: false }), 'wifi.row.sub:X|wifi.security.short.nopass|wifi.noPassword');
  },

  // ---------------------------------------------------------------- mock (same rules as WifiResource)
  async 'mock: list without passwords, sorted by name; ?fresh=1 is empty'() {
    const { call } = await mockClient();
    const r = await call('GET', '/api/admin/wifi/networks');
    equal(r.status, 200);
    deepEqual(r.body.map((n) => n.name), ['Gartenhaus', 'Gäste-WLAN', 'Werkstatt']);
    ok(r.body.every((n) => !('password' in n) && typeof n.hasPassword === 'boolean' && typeof n.version === 'number'));
    ok(!JSON.stringify(r.body).includes('Kaktus'), 'no stored password in an answer');
    const fresh = await mockClient('fresh=1');
    deepEqual((await fresh.call('GET', '/api/admin/wifi/networks')).body, []);
  },
  async 'mock: create checks name, SSID and the password against the type'() {
    const { call } = await mockClient('fresh=1');
    let r = await call('POST', '/api/admin/wifi/networks', { name: ' ', ssid: '', security: 'WPA' });
    equal(r.status, 400);
    deepEqual(Object.keys(r.body.fields).sort(), ['name', 'ssid']);
    r = await call('POST', '/api/admin/wifi/networks', { name: 'Gast', ssid: 'G', security: 'WPA', password: null });
    equal(r.status, 400);
    equal(serverProblems(r.body.fields).password, 'required');
    r = await call('POST', '/api/admin/wifi/networks', { name: 'Gast', ssid: 'G', security: 'WEP', password: 'abcdef' });
    equal(serverProblems(r.body.fields).password, 'wep');
    r = await call('POST', '/api/admin/wifi/networks', { name: 'Gast', ssid: 'G', security: 'nopass', password: 'x' });
    equal(serverProblems(r.body.fields).password, 'open');
    r = await call('POST', '/api/admin/wifi/networks', { name: ' Gast ', ssid: '"G"', security: 'WPA', password: '"geheim12"', hidden: true });
    equal(r.status, 201);
    equal(r.body.name, 'Gast');
    equal(r.body.hasPassword, true);
    equal(r.body.hidden, true);
    equal(r.body.version, 0);
    equal(r.body.warnings.length, 2, 'quote warnings for SSID and typed password');
  },
  async 'mock: at most 20 networks (409 limit_reached)'() {
    const { call } = await mockClient('fresh=1');
    for (let i = 0; i < 20; i += 1) equal((await call('POST', '/api/admin/wifi/networks', { name: `N${i}`, ssid: `S${i}`, security: 'nopass' })).status, 201);
    const r = await call('POST', '/api/admin/wifi/networks', { name: 'N20', ssid: 'S20', security: 'nopass' });
    equal(r.status, 409);
    equal(r.body.code, 'limit_reached');
  },
  async 'mock: update needs the version, keeps or removes the password, 409 with current'() {
    const { call } = await mockClient();
    let r = await call('PUT', '/api/admin/wifi/networks/1', { name: 'X' });
    equal(r.status, 400, 'version required');
    r = await call('PUT', '/api/admin/wifi/networks/1', { name: 'Gäste', version: 2 });
    equal(r.status, 200);
    equal(r.body.hasPassword, true, 'absent password = kept');
    equal(r.body.version, 3);
    r = await call('PUT', '/api/admin/wifi/networks/1', { name: 'Stale', version: 2 });
    equal(r.status, 409);
    equal(r.body.code, 'conflict');
    equal(r.body.current.name, 'Gäste');
    equal(r.body.current.version, 3);
    r = await call('PUT', '/api/admin/wifi/networks/1', { security: 'WEP', version: 3 });
    equal(r.status, 400);
    equal(serverProblems(r.body.fields).password, 'reenter', 'the stored WPA password does not suit WEP');
    r = await call('PUT', '/api/admin/wifi/networks/1', { security: 'nopass', password: null, version: 3 });
    equal(r.status, 200);
    equal(r.body.hasPassword, false);
    r = await call('PUT', '/api/admin/wifi/networks/1', { security: 'WPA', version: 4 });
    equal(serverProblems(r.body.fields).password, 'required', 'no stored password any more');
    r = await call('PUT', '/api/admin/wifi/networks/nope', { version: 0 });
    equal(r.status, 404);
  },
  async 'mock: delete, then 404; preview is a PNG with validated parameters'() {
    const { call } = await mockClient();
    let r = await call('GET', '/api/admin/wifi/networks/2/preview.png?w=6&h=5&lang=en');
    equal(r.status, 200);
    equal(r.type, 'image/png');
    r = await call('GET', '/api/admin/wifi/networks/2/preview.png?w=13');
    equal(r.status, 400);
    r = await call('GET', '/api/admin/wifi/networks/2/preview.png?lang=fr');
    equal(r.status, 400);
    equal((await call('DELETE', '/api/admin/wifi/networks/2')).status, 204);
    equal((await call('GET', '/api/admin/wifi/networks/2')).status, 404);
    equal((await call('DELETE', '/api/admin/wifi/networks/2')).status, 404);
    equal((await call('GET', '/api/admin/wifi/networks/2/preview.png')).status, 404);
  },
  async 'mock: every wifi endpoint is owned by the section and needs CSRF for changes'() {
    const { mock } = await mockClient();
    equal(mock.ownerOf('GET', '/api/admin/wifi/networks'), 'wifi');
    equal(mock.ownerOf('PUT', '/api/admin/wifi/networks/:id'), 'wifi');
    equal(mock.ownerOf('GET', '/api/admin/wifi/networks/:id/preview.png'), 'wifi');
    const res = await mock.fetch('/api/admin/wifi/networks/1', { method: 'DELETE', headers: {} });
    equal(res.status, 403);
  },
  async 'fetchPng: object URL on success, ApiError with kind on failure, session errors go through the client'() {
    const { mock } = await mockClient();
    let pinged = 0;
    const ctx = { lang: 'de', mock, api: { request: () => { pinged += 1; return Promise.resolve(); } } };
    const { url } = await fetchPng(ctx, 'GET', '/api/admin/wifi/networks/1/preview.png', { query: { w: 6, h: 5 }, createObjectURL: () => 'blob:wifi' });
    equal(url, 'blob:wifi');
    let err = null;
    try {
      await fetchPng(ctx, 'GET', '/api/admin/wifi/networks/99/preview.png', { createObjectURL: () => 'x' });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'not_found');
    mock.session.authenticated = false;
    err = null;
    try {
      await fetchPng(ctx, 'GET', '/api/admin/wifi/networks/1/preview.png', { createObjectURL: () => 'x' });
    } catch (e) {
      err = e;
    }
    equal(err?.kind, 'unauthorized');
    equal(pinged, 1, 'the shared client sees the expired session');
  },

  // ---------------------------------------------------------------- DOM
  'fields: reveal toggles the typed password, hints follow the input'() {
    needsDom();
    const f = networkFields(fakeCtx(), { id: '1', name: 'A', ssid: 'S', security: 'WPA', hidden: false, hasPassword: true, version: 0 });
    const root = document.createElement('form');
    root.append(...f.network, ...f.security);
    document.body.append(root);
    try {
      const { password, reveal, security, ssid } = f.controls;
      equal(password.type, 'password');
      equal(password.autocomplete, 'new-password');
      equal(password.placeholder, 'wifi.passwordKept');
      reveal.click();
      equal(password.type, 'text');
      equal(reveal.getAttribute('aria-pressed'), 'true');
      equal(reveal.getAttribute('aria-label'), 'wifi.reveal.hide');
      reveal.click();
      equal(password.type, 'password');
      ssid.value = '"Gäste"';
      ssid.dispatchEvent(new Event('input', { bubbles: true }));
      ok(root.querySelector('.ui-hint').textContent.includes('"bytes":8'), 'byte counter');
      ok(!root.querySelectorAll('.wifi-warn')[0].hidden, 'Android quote warning');
      security.value = 'nopass';
      security.dispatchEvent(new Event('change', { bubbles: true }));
      ok(root.querySelector('.wifi-password').hidden, 'no password field for an open network');
      ok(!root.querySelector('.wifi-open-hint').hidden, 'removing the stored password is announced');
      f.setStored({ hasPassword: false });
      ok(root.querySelector('.wifi-open-hint').hidden);
      password.value = 'abc';
      reveal.click();
      f.clearPassword();
      equal(password.value, '');
      equal(password.type, 'password', 'clearing hides the input again');
      deepEqual(Object.keys(f.values()).sort(), ['hidden', 'name', 'password', 'security', 'ssid']);
    } finally {
      root.remove();
    }
  },
  'fields: the password validator knows the stored password and the type'() {
    needsDom();
    const f = networkFields(fakeCtx(), null);
    const root = document.createElement('form');
    root.append(...f.network, ...f.security);
    document.body.append(root);
    try {
      const { password, security } = f.controls;
      equal(password.uiValidate(), 'wifi.error.passwordRequired');
      password.value = 'abcde';
      equal(password.uiValidate(), 'wifi.error.wpaLength');
      security.value = 'WEP';
      equal(password.uiValidate(), null);
      f.setStored({ hasPassword: true });
      password.value = '';
      equal(password.uiValidate(), null, 'empty keeps the stored password');
    } finally {
      root.remove();
    }
  },
  'server errors land under their fields, translated; a limit goes to the form alert'() {
    needsDom();
    const ctx = fakeCtx();
    const f = networkFields(ctx, null);
    const form = document.createElement('form');
    form.append(...f.network, ...f.security);
    document.body.append(form);
    try {
      showServerErrors(ctx, form, { kind: 'validation', fields: { password: 'a WEP key has 5 or 13 ASCII characters or 10 or 26 hex digits', ssid: 'required' } });
      equal(f.controls.password.getAttribute('aria-invalid'), 'true');
      ok(form.textContent.includes('wifi.error.wep'));
      ok(form.textContent.includes('wifi.error.ssidRequired'));
      ok(!form.textContent.includes('WEP key has'), 'no English server text');
      showServerErrors(ctx, form, { kind: 'limit_reached' });
      equal(f.controls.password.getAttribute('aria-invalid'), null, 'cleared');
      ok(form.querySelector('.ui-form-alert').textContent.includes('wifi.error.limit'));
    } finally {
      form.remove();
    }
  },
};
