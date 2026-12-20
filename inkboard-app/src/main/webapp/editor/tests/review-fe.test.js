// Regression tests of the whole-codebase review (2026-12-07), frontend findings. Node and browser; no DOM needed
// (the few DOM-shaped checks use a minimal stub document).
import { deepEqual, equal, ok, skip } from './assert.js';
import { STORAGE_KEY, LEGACY_STORAGE_KEY, initialLang } from '../../lib/i18n.js';
import { mapError, errorMessageKey, safeNextPath, createApi } from '../../lib/api.js';
import { nextTarget } from '../../ui/core/router.js';
import { codePoints as codePointLength, inputMaxLength } from '../../ui/components/text.js';

// Since the admin UI moved to ui/ (served at /), the shell findings are checked against it: ui/app.js, ui/core/*,
// ui/components/*, ui/sections/*, strings in ui/messages/*.<lang>.json. Findings about views of the old app that the
// new UI covers in its own suites point there (ui/tests/<section>.test.js).

const memoryStorage = (init = {}) => {
  const map = new Map(Object.entries(init));
  return { getItem: (k) => (map.has(k) ? map.get(k) : null), setItem: (k, v) => map.set(k, String(v)), map };
};

/** Runs fn with globalThis[name] replaced (restored afterwards, also in the browser runner). */
async function withGlobal(name, value, fn) {
  const had = Object.prototype.hasOwnProperty.call(globalThis, name);
  const before = globalThis[name];
  globalThis[name] = value;
  try {
    return await fn();
  } finally {
    if (had) globalThis[name] = before;
    else delete globalThis[name];
  }
}

/** A minimal document for lib/dom.js h(): records elements, no layout. */
function stubDocument() {
  const made = [];
  class StubNode {}
  const element = (tag) => {
    const node = Object.assign(new StubNode(), {
      tag, attrs: {}, children: [], textContent: '', dataset: {}, style: {}, value: '',
      setAttribute(k, v) { this.attrs[k] = v; },
      addEventListener() {}, removeEventListener() {},
      append(...c) { this.children.push(...c); },
      remove() {}, select() {}, showModal() { this.open = true; },
    });
    made.push(node);
    return node;
  };
  return {
    made, StubNode,
    document: { createElement: element, createTextNode: (text) => Object.assign(new StubNode(), { text }), body: { append() {} } },
  };
}

const jsonResponse = (status, body) => new Response(body === null ? null : JSON.stringify(body),
  { status, headers: { 'Content-Type': 'application/json' } });

export const tests = {
  // ---- fe-prompt-label-function-source
  async 'promptDialog shows the text of a function label, not its source'() {
    const { promptDialog } = await import('../../lib/dom.js');
    const args = { title: () => 'Neue Seite', label: () => 'Name', value: 'Seite 2', confirmLabel: 'OK', cancelLabel: 'Abbrechen' };
    if (typeof window !== 'undefined' && window.document && typeof window.document.createElement === 'function') {
      // browser: the real dialog
      const answer = promptDialog(args);
      const dialog = [...document.querySelectorAll('dialog.ib-dialog')].pop();
      try {
        equal(dialog.querySelector('label').textContent, 'Name');
        equal(dialog.querySelector('h2').textContent, 'Neue Seite');
      } finally {
        dialog.close('cancel');
        await answer;
      }
      return;
    }
    const stub = stubDocument();
    await withGlobal('document', stub.document, () => withGlobal('Node', stub.StubNode, async () => {
      promptDialog(args);
    }));
    const label = stub.made.find((n) => n.tag === 'label');
    equal(label.textContent, 'Name');
    equal(stub.made.find((n) => n.tag === 'h2').textContent, 'Neue Seite');
  },
  async 'the editor passes the page name label as text'(ctx) {
    const editor = await ctx.readText('editor/editor.js');
    ok(!/promptDialog\(\{[^\n]*label: \(\) =>/.test(editor), 'no function label left in a promptDialog call');
  },

  // ---- fe-palette-module-messages-key
  async 'the palette has a heading for every module, messages included'(ctx) {
    // module ids as the server sends them (AcceptanceIT checks the same against the running server)
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
      for (const id of ['core', 'calendar', 'weather', 'mealplan', 'transit', 'todo', 'messages']) {
        ok(typeof bundle[`module.${id}`] === 'string', `module.${id} in editor/messages/${lang}.json`);
      }
    }
  },

  // ---- fe-i18n-server-codes-missing
  async 'the shell translates every server error code it can get'(ctx) {
    // the admin UI shows error.<kind> (components/fields.js errorText): every kind mapError produces needs a text
    const kinds = ['busy', 'conflict', 'csrf', 'forbidden', 'limit_reached', 'network', 'not_found', 'password_change_required',
      'rate_limited', 'server', 'unauthorized', 'unknown', 'validation'];
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`ui/messages/common.${lang}.json`));
      deepEqual(kinds.filter((k) => !(`error.${k}` in bundle)), [], `error keys missing in ui/messages/common.${lang}.json`);
      const editor = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
      ok('error.limit_reached' in editor, `editor/messages/${lang}.json has error.limit_reached`);
    }
  },
  'editor: a limit is not shown as an edit conflict'() {
    const e = mapError(409, { code: 'limit_reached', message: 'At most 20 pages per target' });
    equal(e.kind, 'limit_reached');
    equal(errorMessageKey(e), 'error.limit_reached');
    equal(mapError(409, { code: 'conflict', current: { version: 2 } }).kind, 'conflict');
  },
  // network failures of the shell's client (lib/api.js createApi): api.test.js 'network failure maps to kind network'

  // ---- fe-shell-401-no-relogin
  async 'shell: a 401 unauthorized reports the expired session; a wrong password does not'() {
    const seen = [];
    const fetch = async (url) => (String(url).endsWith('/login')
      ? jsonResponse(401, { code: 'invalid_credentials', message: 'Wrong password' })
      : jsonResponse(401, { code: 'unauthorized', message: 'Login required' }));
    const api = createApi({ fetch, onUnauthorized: (e) => seen.push(e?.kind ?? 'unauthorized'), onPasswordChangeRequired: () => {} });
    await api.request('GET', '/api/admin/targets').catch(() => {});
    equal(seen.length, 1, 'an expired session is reported');
    let err = null;
    await api.login('admin', 'x').catch((e) => { err = e; });
    equal(seen.length, 1, 'no session-expired call for a wrong password');
    ok(err, 'the wrong password still fails');
  },
  'shell: the return path after the login is validated'() {
    equal(nextTarget('?next=%2Feditor%2Findex.html', safeNextPath), '/editor/index.html');
    equal(nextTarget('?next=%2Feditor%2Findex.html%3Fmock%3D1', safeNextPath), '/editor/index.html?mock=1');
    equal(nextTarget('', safeNextPath), null);
    equal(nextTarget('?next=%2F%2Fevil.example%2F', safeNextPath), null, 'protocol-relative');
    equal(nextTarget('?next=https%3A%2F%2Fevil.example%2F', safeNextPath), null, 'other origin');
    equal(nextTarget('?next=%2F', safeNextPath), null, 'the shell itself');
    equal(nextTarget('?next=%2Findex.html%23%2Fmeals', safeNextPath), null, 'the shell itself');
  },
  async 'shell: login and password change follow next; 401s re-route to the login'(ctx) {
    const app = await ctx.readText('ui/app.js');
    ok(app.includes('const NEXT = nextTarget(location.search, safeNextPath);'), 'next is validated by safeNextPath');
    ok((app.match(/followNext\(\)/g) || []).length >= 3, 'login, the forced password change and an existing session honor next');
    ok(app.includes('reloginDialog'), 'a 401 mid-session asks for the password again');
  },

  // ---- fe-lang-storage-key-mismatch
  'shell and editor share one language key'() {
    equal(STORAGE_KEY, 'inkboard.language');
    equal(initialLang(memoryStorage({ 'inkboard.language': 'en' })), 'en', 'the shell\'s choice reaches the editor');
    equal(initialLang(memoryStorage({ [LEGACY_STORAGE_KEY]: 'en' })), 'en', 'an earlier editor choice is kept');
    equal(initialLang(memoryStorage({ 'inkboard.language': 'de', [LEGACY_STORAGE_KEY]: 'en' })), 'de', 'the shared key wins');
  },
  async 'the shell reads and writes the shared key'(ctx) {
    const shell = await ctx.readText('ui/core/i18n.js');
    ok(/import \{[^}]*\bSTORAGE_KEY\b[^}]*\} from '\.\.\/\.\.\/lib\/i18n\.js'/.test(shell), 'the admin UI takes the key from lib/i18n.js');
    ok(shell.includes('setItem(STORAGE_KEY'), 'and writes the choice under it');
    ok(!/['"]inkboard\.lang(uage)?['"]/.test(shell), 'no own key literal');
  },

  // ---- fe-backup-link-errors
  async 'the backup is fetched and checked before it is saved'(ctx) {
    const backup = await ctx.readText('ui/sections/settings/backup.js');
    ok(!/href: '\/api\/admin\/backup'/.test(backup), 'no plain download link that would save an error body');
    ok(backup.includes("fetchRaw(ctx, 'GET', '/api/admin/backup'"), 'downloaded through fetchRaw (errors throw)');
    const { backupFileName } = await import('../../ui/sections/settings/model.js');
    equal(backupFileName('attachment; filename="inkboard-backup-20261207-120000Z.sql.gz"'), 'inkboard-backup-20261207-120000Z.sql.gz');
    equal(backupFileName(null), 'inkboard-backup.sql.gz');
    equal(backupFileName('attachment; filename="../../etc/passwd"'), 'inkboard-backup.sql.gz', 'no paths');
  },
  async 'fetchRaw throws on an error answer instead of returning it as a file'() {
    const { fetchRaw } = await import('../../ui/components/download.js');
    const accepts = [];
    const ctx = { lang: 'de', mock: null, api: { csrfToken: 't', request: async () => {} } };
    let error = null;
    try {
      await fetchRaw(ctx, 'GET', '/api/admin/backup', {
        accept: 'application/gzip',
        fetch: async (url, init) => {
          accepts.push(init.headers.Accept);
          return jsonResponse(409, { code: 'conflict', message: 'A backup is being created right now' });
        },
      });
    } catch (e) {
      error = e;
    }
    ok(error, 'rejected');
    equal(error.kind, 'busy', 'a running backup (409 without current)');
    equal(accepts[0], 'application/gzip');
  },

  // ---- fe-targets-no-settings-ui: the device detail of the admin UI edits targets and regenerates tokens
  // (ui/tests/devices.test.js, scripts/ui-checks/devices.mjs)

  // ---- fe-editor-no-way-back
  async 'the layout editor links back to the shell, asking first when something is unsaved'(ctx) {
    const html = await ctx.readText('editor/index.html');
    // UI refresh: "‹ <Gerät>" back to the device detail of the admin UI (href set by editor/chrome-nav.js); every
    // link that leaves the editor (back link, breadcrumb, rail) carries data-leave and goes through the confirmation
    ok(/<a id="back-link"[^>]*href="\.\.\/#\/devices"[^>]*data-leave/.test(html), 'visible back link in the header');
    const editor = await ctx.readText('editor/editor.js');
    ok(/closest\('a\[data-leave\]'\)[^]*?e\.preventDefault\(\);\n[^]*?if \(!\(await confirmLeave\(\)\)\) return;/.test(editor),
      'the link goes through the discard confirmation');
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
      ok(bundle['editor.back'] && bundle['editor.backLabel'], `back link texts in ${lang}`);
    }
  },

  // ---- fe-unsaved-lost-on-nav: the admin UI's leave guard is the router's (ui/tests/router.test.js 'guards: …',
  // 'router: a blocking guard asks …') and the save bar's dirty tracker (ui/tests/savebar.test.js)
  async 'the admin UI asks before leaving unsaved input: router guards, sheets and the save bar'(ctx) {
    const router = await ctx.readText('ui/core/router.js');
    ok(router.includes("addEventListener('beforeunload'"), 'reload / close');
    const app = await ctx.readText('ui/app.js');
    ok(app.includes('hasDirtySheet'), 'a sheet with typed input blocks navigation');
    const savebar = await ctx.readText('ui/components/savebar.js');
    ok(/guard/.test(savebar), 'the save bar registers a guard');
  },

  // ---- pwa-maxlength-utf16
  'maxlength leaves room for surrogate pairs; limits count code points'() {
    equal(inputMaxLength(100), '200');
    const title = '🎂'.repeat(100); // 100 code points = 200 UTF-16 units: the server accepts it
    equal(codePointLength(title), 100);
    ok(title.length <= Number(inputMaxLength(100)), 'the browser does not cut it');
  },
  async 'message and TODO inputs use the doubled maxlength'(ctx) {
    const messages = await ctx.readText('ui/sections/messages/detail.js');
    ok(!/maxlength: '?100'?\b/.test(messages), 'no maxlength 100 in the message editor');
    ok(/maxlength: String\(MAX_TITLE \* 2\)|maxlength: inputMaxLength\(MAX_TITLE\)/.test(messages), 'title leaves room for surrogate pairs');
    const todos = await ctx.readText('ui/sections/todos.js');
    ok(!/maxlength: '?(200|2000)'?\b/.test(todos), 'no UTF-16 maxlength 200/2000 in the TODO view');
    equal((todos.match(/maxlength: M\.MAX_(TITLE|NOTES) \* 2/g) || []).length, 3, 'edit title, notes, quick add');
    for (const lang of ['de', 'en']) {
      const t = JSON.parse(await ctx.readText(`ui/messages/todos.${lang}.json`));
      const m = JSON.parse(await ctx.readText(`ui/messages/messages.${lang}.json`));
      ok(Object.keys(t).some((k) => /todos\..*title.*(long|max)/i.test(k)), `todos title limit text (${lang})`);
      ok(Object.keys(m).some((k) => /messages\..*title.*(long|max)/i.test(k)), `messages title limit text (${lang})`);
    }
  },
};
