// Regression tests of the whole-codebase review (2026-12-07), frontend findings. Node and browser; no DOM needed
// (the few DOM-shaped checks use a minimal stub document).
import { deepEqual, equal, ok, skip } from './assert.js';
import { STORAGE_KEY, LEGACY_STORAGE_KEY, initialLang } from '../../lib/i18n.js';
import { mapError, errorMessageKey, safeNextPath } from '../../lib/api.js';
import { mayLeave, hasUnsavedChanges, nextPath, setLeaveGuard } from '../../js/sections.js';
import { targetFormValues, targetUpdateBody, localeOptions, unfitPages } from '../../js/target-model.js';
import { codePointLength, inputMaxLength } from '../../js/text-limits.js';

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
    const codes = ['limit_reached', 'invalid_json', 'unknown_station', 'internal_error', 'backup_failed', 'network'];
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      deepEqual(codes.filter((c) => !(`error.${c}` in bundle)), [], `error keys missing in i18n/${lang}.json`);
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
  async 'shell: a network failure becomes code "network", not the browser text'() {
    const { api, setCsrfToken } = await import('../../js/api.js');
    setCsrfToken('x');
    try {
      await withGlobal('fetch', async () => { throw new TypeError('Failed to fetch'); }, async () => {
        let error = null;
        try {
          await api('GET', '/admin/targets');
        } catch (e) {
          error = e;
        }
        ok(error, 'rejected');
        equal(error.code, 'network');
        equal(error.status, 0);
      });
    } finally {
      setCsrfToken(null);
    }
  },

  // ---- fe-shell-401-no-relogin
  async 'shell: a 401 unauthorized reports the expired session; a wrong password does not'() {
    const { api, setCsrfToken, setSessionExpiredHandler } = await import('../../js/api.js');
    const seen = [];
    setSessionExpiredHandler((e) => seen.push(e.code));
    setCsrfToken('x');
    try {
      await withGlobal('fetch', async (url) => (String(url).endsWith('/admin/login')
        ? jsonResponse(401, { code: 'invalid_credentials', message: 'Wrong password' })
        : jsonResponse(401, { code: 'unauthorized', message: 'Login required' })), async () => {
        await api('GET', '/admin/targets').catch(() => {});
        deepEqual(seen, ['unauthorized']);
        await api('POST', '/admin/login', { username: 'admin', password: 'x' }, { headers: {} }).catch(() => {});
        deepEqual(seen, ['unauthorized'], 'no session-expired call for a wrong password');
      });
    } finally {
      setSessionExpiredHandler(null);
      setCsrfToken(null);
    }
  },
  'shell: the return path after the login is validated'() {
    equal(nextPath('?next=%2Feditor%2Findex.html', safeNextPath), '/editor/index.html');
    equal(nextPath('?next=%2Feditor%2Findex.html%3Fmock%3D1', safeNextPath), '/editor/index.html?mock=1');
    equal(nextPath('', safeNextPath), null);
    equal(nextPath('?next=%2F%2Fevil.example%2F', safeNextPath), null, 'protocol-relative');
    equal(nextPath('?next=https%3A%2F%2Fevil.example%2F', safeNextPath), null, 'other origin');
    equal(nextPath('?next=%2F', safeNextPath), null, 'the shell itself');
    equal(nextPath('?next=%2Findex.html%23%2Fmeals', safeNextPath), null, 'the shell itself');
  },
  async 'shell: login and password change follow next; 401s re-route to the login'(ctx) {
    const app = await ctx.readText('js/app.js');
    ok(app.includes('setSessionExpiredHandler(onSessionExpired)'), 'the shell handles expired sessions');
    equal((app.match(/if \(!followNext\(\)\) \{/g) || []).length, 2, 'login and the forced password change honor next');
    ok(app.includes('nextPath(location.search, safeNextPath)'), 'next is validated by safeNextPath');
  },

  // ---- fe-lang-storage-key-mismatch
  'shell and editor share one language key'() {
    equal(STORAGE_KEY, 'inkboard.language');
    equal(initialLang(memoryStorage({ 'inkboard.language': 'en' })), 'en', 'the shell\'s choice reaches the editor');
    equal(initialLang(memoryStorage({ [LEGACY_STORAGE_KEY]: 'en' })), 'en', 'an earlier editor choice is kept');
    equal(initialLang(memoryStorage({ 'inkboard.language': 'de', [LEGACY_STORAGE_KEY]: 'en' })), 'de', 'the shared key wins');
  },
  async 'the shell reads and writes the shared key'(ctx) {
    const { initialLanguage } = await import('../../js/i18n.js');
    if (typeof window !== 'undefined' && window.localStorage) {
      // browser: localStorage cannot be replaced; set the key and restore it
      const before = localStorage.getItem(STORAGE_KEY);
      try {
        localStorage.setItem(STORAGE_KEY, 'en');
        equal(initialLanguage(), 'en');
      } finally {
        if (before === null) localStorage.removeItem(STORAGE_KEY);
        else localStorage.setItem(STORAGE_KEY, before);
      }
    } else {
      await withGlobal('localStorage', memoryStorage({ [STORAGE_KEY]: 'en' }), () => equal(initialLanguage(), 'en'));
    }
    const shell = await ctx.readText('js/i18n.js');
    ok(shell.includes("import {STORAGE_KEY, initialLang} from '../lib/i18n.js'"), 'no own key in js/i18n.js');
  },

  // ---- fe-backup-link-errors
  async 'the backup is fetched and checked before it is saved'(ctx) {
    const status = await ctx.readText('js/status.js');
    ok(!status.includes("href: '/api/admin/backup'"), 'no plain download link that would save an error body');
    const settings = await ctx.readText('js/settings.js');
    ok(settings.includes("apiBinary('GET', '/admin/backup'"), 'downloaded through apiBinary (errors throw)');
    const { backupFileName } = await import('../../js/settings.js');
    equal(backupFileName('attachment; filename="inkboard-backup-20261207-120000Z.sql.gz"'), 'inkboard-backup-20261207-120000Z.sql.gz');
    equal(backupFileName(null), 'inkboard-backup.sql.gz');
    equal(backupFileName('attachment; filename="../../etc/passwd"'), 'inkboard-backup.sql.gz', 'no paths');
  },
  async 'apiBinary throws on an error answer instead of returning it as a file'() {
    const { apiBinary } = await import('../../js/api.js');
    const accepts = [];
    await withGlobal('fetch', async (url, init) => {
      accepts.push(init.headers.Accept);
      return jsonResponse(409, { code: 'conflict', message: 'A backup is being created right now' });
    }, async () => {
      let error = null;
      try {
        await apiBinary('GET', '/admin/backup', undefined, undefined, { accept: 'application/gzip' });
      } catch (e) {
        error = e;
      }
      ok(error, 'rejected');
      equal(error.code, 'busy', 'a running backup (409 without current)');
    });
    equal(accepts[0], 'application/gzip, application/json');
  },

  // ---- fe-targets-no-settings-ui
  'target form values and the PUT body'() {
    const target = { name: 'Flur', width: 1072, height: 1448, rotation: 90, grayLevels: 16, locale: 'en-GB',
      timezone: 'Europe/Berlin', refreshSeconds: 600, footerEnabled: true, footerCorner: 'top-left', footerBattery: false,
      latitude: 49.07, longitude: 9.15 };
    const values = targetFormValues(target);
    equal(values.rotation, '90');
    equal(values.footerCorner, 'top-left');
    deepEqual(targetUpdateBody({ ...values, name: ' Flur ', width: '758', height: '1024' }), {
      name: 'Flur', width: 758, height: 1024, rotation: 90, grayLevels: 16, locale: 'en-GB', timezone: 'Europe/Berlin',
      refreshSeconds: 600, footerEnabled: true, footerCorner: 'top-left', footerBattery: false,
      // M9: a target without quiet hours keeps none
      quietHours: null,
    });
    // not a whole number: sent as text so the server names the field (JSON null would keep the old value)
    equal(targetUpdateBody({ ...values, width: 'abc' }).width, 'abc');
    deepEqual(localeOptions('de-AT'), ['de-DE', 'en-GB', 'en-US', 'de-AT'], 'a stored other tag stays selectable');
    deepEqual(unfitPages({ status: 409, current: { pages: [{ id: 'p1', name: 'Morgen' }] } }), ['Morgen']);
    equal(unfitPages({ status: 409, code: 'busy', current: null }), null);
  },
  async 'targets can be edited and their token regenerated; a Settings section exists'(ctx) {
    const views = await ctx.readText('js/views.js');
    ok(views.includes("api('PUT', '/admin/targets/' + encodeURIComponent(target.id), body)"), 'PUT target settings');
    ok(views.includes("'/token')"), 'POST .../token');
    ok(views.includes("confirm(t('targets.tokenConfirm'"), 'the token is only replaced after a confirmation');
    const app = await ctx.readText('js/app.js');
    ok(/\['settings', \(root\) => renderSettings\(root\)\]/.test(app), 'settings section registered');
    const keys = [...views.matchAll(/\bt\('(targets\.[a-zA-Z.]+)'/g)].map((m) => m[1]).filter((k) => !k.endsWith('.'));
    keys.push(...['bottom-right', 'bottom-left', 'top-right', 'top-left'].map((c) => `targets.footerCorner.${c}`));
    keys.push('targets.locale.de-DE', 'targets.locale.en-GB', 'targets.locale.en-US', 'nav.settings');
    const settings = await ctx.readText('js/settings.js');
    keys.push(...[...settings.matchAll(/\bt\('([a-zA-Z.]+)'/g)].map((m) => m[1]));
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      deepEqual(keys.filter((k) => !(k in bundle)), [], `missing in i18n/${lang}.json`);
    }
  },

  async 'DOM: a target is edited (PUT), a 409 names the pages that do not fit, the token is regenerated'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const target = { id: 't1', name: 'Flur', width: 1072, height: 1448, rotation: 0, grayLevels: 16, locale: 'de-DE',
      timezone: 'Europe/Berlin', refreshSeconds: 300, footerEnabled: true, footerCorner: 'bottom-right', footerBattery: false,
      imagePath: '/api/targets/t1/image.png?token=old', pageCount: 1, status: { state: 'NEVER_SEEN', flags: [] } };
    const requests = [];
    let fit = false;
    const realFetch = window.fetch;
    const realConfirm = window.confirm;
    const webapp = new URL('../../', import.meta.url);
    window.fetch = async (input, init = {}) => {
      const url = new URL(typeof input === 'string' ? input : input.url, location.href);
      const bundle = url.pathname.match(/i18n\/(de|en)\.json$/);
      if (bundle) return realFetch(new URL(`i18n/${bundle[1]}.json`, webapp), init);
      const method = init.method || 'GET';
      requests.push({ method, path: url.pathname, body: init.body ? JSON.parse(init.body) : null });
      if (method === 'GET' && url.pathname === '/api/admin/targets') return jsonResponse(200, [target]);
      if (method === 'PUT' && url.pathname === '/api/admin/targets/t1') {
        if (!fit) return jsonResponse(409, { code: 'conflict', message: 'x', current: { pages: [{ id: 'p1', name: 'Morgen' }] } });
        Object.assign(target, JSON.parse(init.body));
        return jsonResponse(200, { ...target, adjustedPages: [] });
      }
      if (method === 'POST' && url.pathname === '/api/admin/targets/t1/token') {
        target.imagePath = '/api/targets/t1/image.png?token=new';
        return jsonResponse(200, target);
      }
      return jsonResponse(404, { code: 'not_found', message: 'no mock' });
    };
    window.confirm = () => true;
    const { setLanguage } = await import('../../js/i18n.js');
    const { setCsrfToken } = await import('../../js/api.js');
    const { renderTargets } = await import('../../js/views.js');
    const stored = localStorage.getItem('inkboard.language');
    const root = document.createElement('main');
    document.body.append(root);
    const until = async (cond, what) => {
      for (let i = 0; i < 150; i += 1) {
        const v = cond();
        if (v) return v;
        await new Promise((r) => setTimeout(r, 20));
      }
      throw new Error('timed out waiting for ' + what);
    };
    try {
      await setLanguage('de');
      setCsrfToken('test-csrf');
      await renderTargets(root);
      [...root.querySelectorAll('button')].find((b) => b.textContent === 'Bearbeiten').click();
      const form = await until(() => root.querySelector('form.target-edit'), 'the edit form');
      form.querySelector('select[id$="-rotation"]').value = '90';
      form.querySelector('select[id$="-corner"]').value = 'top-left';
      form.requestSubmit();
      await until(() => form.querySelector('.message').textContent, 'the 409 message');
      ok(form.querySelector('.message').textContent.includes('Morgen'), 'names the page that does not fit');
      fit = true;
      form.requestSubmit();
      await until(() => !root.querySelector('form.target-edit'), 'the saved state');
      const put = requests.filter((r) => r.method === 'PUT').pop();
      equal(put.body.rotation, 90);
      equal(put.body.footerCorner, 'top-left');
      [...root.querySelectorAll('button')].find((b) => b.textContent === 'Neuen Zugangsschlüssel erzeugen').click();
      await until(() => root.textContent.includes('token=new'), 'the new image URL');
      ok(requests.some((r) => r.method === 'POST' && r.path === '/api/admin/targets/t1/token'), 'token regenerated');
    } finally {
      root.remove();
      setCsrfToken(null);
      window.fetch = realFetch;
      window.confirm = realConfirm;
      if (stored === null) localStorage.removeItem('inkboard.language');
      else localStorage.setItem('inkboard.language', stored);
    }
  },

  // ---- fe-editor-no-way-back
  async 'the layout editor links back to the shell, asking first when something is unsaved'(ctx) {
    const html = await ctx.readText('editor/index.html');
    // UI refresh: "‹ <Gerät>" back to the device detail of the admin UI (href set by editor/chrome-nav.js); every
    // link that leaves the editor (back link, breadcrumb, rail) carries data-leave and goes through the confirmation
    ok(/<a id="back-link"[^>]*href="\.\.\/ui\/#\/devices"[^>]*data-leave/.test(html), 'visible back link in the header');
    const editor = await ctx.readText('editor/editor.js');
    ok(/closest\('a\[data-leave\]'\)[^]*?e\.preventDefault\(\);\n[^]*?if \(!\(await confirmLeave\(\)\)\) return;/.test(editor),
      'the link goes through the discard confirmation');
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`editor/messages/${lang}.json`));
      ok(bundle['editor.back'] && bundle['editor.backLabel'], `back link texts in ${lang}`);
    }
  },

  // ---- fe-unsaved-lost-on-nav
  'leave guard: asks only with unsaved changes, and only once'() {
    let dirty = true;
    let asked = 0;
    setLeaveGuard(() => dirty);
    try {
      ok(hasUnsavedChanges());
      equal(mayLeave(() => { asked += 1; return false; }), false, 'stays when the user says no');
      ok(hasUnsavedChanges(), 'the draft is still guarded');
      equal(mayLeave(() => { asked += 1; return true; }), true);
      equal(asked, 2);
      ok(!hasUnsavedChanges(), 'given up: no second question (e.g. in beforeunload)');
      setLeaveGuard(() => dirty);
      dirty = false;
      equal(mayLeave(() => { throw new Error('must not ask'); }), true, 'nothing unsaved: no question');
      setLeaveGuard(() => { throw new Error('broken view'); });
      ok(!hasUnsavedChanges(), 'a failing guard never blocks navigation');
    } finally {
      setLeaveGuard(null);
    }
  },
  async 'the shell checks the guard on nav links, language switch, logout and reload; editors register it'(ctx) {
    const app = await ctx.readText('js/app.js');
    ok(/addEventListener\('hashchange', \(\) => \{\n\s+if \(!mayLeave\(confirmDiscard\)\) \{\n\s+[^\n]*\n\s+history\.replaceState/.test(app), 'hashchange');
    ok(/languageSelect\.addEventListener\('change', async \(\) => \{\n[^\n]*\n\s+if \(!mayLeave\(confirmDiscard\)\)/.test(app), 'language switch');
    ok(app.includes("addEventListener('beforeunload'"), 'reload / close');
    ok(app.includes('setLeaveGuard(null); // the next view registers its own'), 'a view only guards itself');
    ok((await ctx.readText('messages/messages-view.js')).includes('setLeaveGuard(() => dirty)'), 'message editor');
    ok((await ctx.readText('js/todos.js')).includes('setLeaveGuard('), 'todo edit form');
    ok((await ctx.readText('js/mealplan.js')).includes('setLeaveGuard('), 'meal plan inline editor');
  },

  // ---- pwa-maxlength-utf16
  'maxlength leaves room for surrogate pairs; limits count code points'() {
    equal(inputMaxLength(100), '200');
    const title = '🎂'.repeat(100); // 100 code points = 200 UTF-16 units: the server accepts it
    equal(codePointLength(title), 100);
    ok(title.length <= Number(inputMaxLength(100)), 'the browser does not cut it');
  },
  async 'message and TODO inputs use the doubled maxlength'(ctx) {
    const messages = await ctx.readText('messages/messages-view.js');
    ok(!/maxlength: 100\b/.test(messages), 'no maxlength 100 in the message editor');
    ok(messages.includes('maxlength: inputMaxLength(MAX_TITLE)'), 'title uses inputMaxLength');
    const todos = await ctx.readText('js/todos.js');
    ok(!/maxlength: (200|2000)\b/.test(todos), 'no UTF-16 maxlength 200/2000 in the TODO view');
    equal((todos.match(/maxlength: inputMaxLength\(MAX_(TITLE|NOTES)\)/g) || []).length, 3, 'edit title, notes, quick add');
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`i18n/${lang}.json`));
      for (const key of ['todos.titleTooLong', 'todos.notesTooLong', 'messages.titleTooLong']) ok(key in bundle, `${key} (${lang})`);
    }
  },
};
