// Inkboard layout editor (M7). Wires api, i18n, gridstack view, palette, inspector, preview, pages, playlist.
// `?mock=1` runs against the in-memory mock backend (editor/mock-api.js).

import { createApi, ApiError, errorMessageKey, defaultLoginRedirect, defaultPasswordChangeRedirect } from '../lib/api.js';
import { createI18n } from '../lib/i18n.js';
import { h, $, render, announce, confirmDialog, promptDialog, showDialog, debounce } from '../lib/dom.js';
import { mergeWithDefaults, validateValues } from '../lib/form-model.js';
import { gridSpec } from './grid-math.js';
import { withCids, snapshot, placeNewWidget, validateLayout, clampToGrid, newCid, isAreaFree } from './layout-model.js';
import { createGridView } from './grid-view.js';
import { renderPalette } from './palette.js';
import { createInspector } from './inspector.js';
import { createPreviewPane } from './preview-pane.js';
import { renderPageList } from './page-list.js';
import { createPlaylistEditor } from './playlist-editor.js';
import { setupInstallHint, setupServiceWorker } from '../pwa/install.js';
import { createEditorChrome, visitLanguageStorage } from './chrome-nav.js';

const params = new URLSearchParams(location.search);
const MOCK = params.get('mock') === '1';
const LAST_KEY = 'inkboard.editor.last';
const DESKTOP = '(min-width: 1000px)'; // editor.css: three columns from 1000 px (room for the icon rail)

function safeStorage() {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

// the admin UI's language (Konto); `?lang=` overrides it for this visit (editor/chrome-nav.js)
const i18n = createI18n({ baseUrl: new URL('./messages', import.meta.url).href, storage: visitLanguageStorage(params.get('lang'), safeStorage()) });
const t = i18n.t;

const state = {
  targets: [],
  target: null,
  spec: null,
  pages: [],
  pageId: null,
  types: [],
  typesById: new Map(),
  persons: [],
  version: 0,
  widgets: [],
  base: '[]',
  selected: null,
  saving: false,
  playlistDirty: false,
  tab: 'layout',
};

let api;
let backend = null;
let hooks = {};
let grid;
let inspector;
let preview;
let playlistEditor;
let chrome = null;

// ---------------------------------------------------------------- helpers

const getWidget = (cid) => state.widgets.find((w) => w.cid === cid);
const getType = (id) => state.typesById.get(id);
const isDirty = () => state.pageId !== null && snapshot(state.widgets) !== state.base;

function errorText(e) {
  if (e instanceof ApiError) {
    const base = t(errorMessageKey(e));
    return e.kind === 'rate_limited' && e.retryAfter ? `${base} ${t('error.retryAfter', { s: e.retryAfter })}` : base;
  }
  console.error(e);
  return t('error.unknown');
}

let bannerSpec = null;
const resolve = (v) => (typeof v === 'function' ? v() : v);

/**
 * Shows the banner. `text` and action labels may be functions, so a language switch can re-render the banner in the new
 * language instead of hiding it (e.g. the 409 conflict with its actions).
 */
function showBanner(text, { kind = 'error', actions = [] } = {}, { scroll = true } = {}) {
  bannerSpec = { text, opts: { kind, actions } };
  const banner = $('#banner');
  render(
    banner,
    h('p', { text: resolve(text) }),
    h(
      'div',
      { class: 'banner-actions' },
      actions.map((a) => h('button', { type: 'button', class: a.primary ? 'btn btn-primary' : a.danger ? 'btn btn-danger' : 'btn', text: resolve(a.label), onclick: a.onClick })),
      h('button', { type: 'button', class: 'btn', text: t('common.dismiss'), onclick: hideBanner }),
    ),
  );
  if (!scroll) {
    banner.hidden = false;
    return;
  }
  banner.className = kind === 'ok' ? 'banner banner-ok' : kind === 'warn' ? 'banner banner-warn' : 'banner';
  banner.setAttribute('role', kind === 'ok' ? 'status' : 'alert');
  banner.hidden = false;
  if (kind !== 'ok') banner.scrollIntoView({ block: 'nearest' });
}

/**
 * Keeps `--ed-header-h` on <html> at the height of the header while it is sticky (tablet/desktop), 0 otherwise (phones,
 * where it scrolls away). editor.css turns it into `scroll-padding-top`, so scrollIntoView() of the banner, the
 * inspector or a focused field never puts them under the header, where a tap would hit the header's back link.
 */
function trackHeaderHeight() {
  const header = $('#ed-chrome');
  if (!header) return;
  const update = () => {
    const sticky = getComputedStyle(header).position === 'sticky';
    document.documentElement.style.setProperty('--ed-header-h', `${sticky ? Math.ceil(header.getBoundingClientRect().height) : 0}px`);
  };
  update();
  if (typeof ResizeObserver === 'function') new ResizeObserver(update).observe(header);
  addEventListener('resize', update);
}

function hideBanner() {
  bannerSpec = null;
  $('#banner').hidden = true;
}

function relabelBanner() {
  if (bannerSpec && !$('#banner').hidden) showBanner(bannerSpec.text, bannerSpec.opts, { scroll: false });
}

// ---------------------------------------------------------------- drafts (survive session expiry and reloads)

const DRAFT_PREFIX = 'inkboard.editor.draft.';
const draftPagePrefix = (tid, pid) => `${DRAFT_PREFIX}${encodeURIComponent(tid)}.${encodeURIComponent(pid)}.`;
const draftKey = (tid, pid, version) => `${draftPagePrefix(tid, pid)}v${version}`;

function storeDraft() {
  if (!state.target || !state.pageId) return;
  try {
    if (!isDirty()) {
      clearDrafts();
      return;
    }
    const widgets = state.widgets.map(({ cid, ...w }) => w);
    localStorage.setItem(draftKey(state.target.id, state.pageId, state.version), JSON.stringify({ version: state.version, savedAt: new Date().toISOString(), widgets }));
  } catch {
    /* storage full or unavailable: nothing we can do */
  }
}
const storeDraftSoon = debounce(storeDraft, 400);

const DRAFT_MAX_AGE_MS = 14 * 24 * 3600 * 1000;
const DRAFT_MAX_COUNT = 50;

/**
 * Housekeeping on load: drops drafts of pages of this target that no longer exist, drafts older than 14 days (any
 * target) and, above 50 drafts in total, the oldest ones.
 */
function sweepDrafts(tid, pages, now = Date.now()) {
  try {
    const targetPrefix = `${DRAFT_PREFIX}${encodeURIComponent(tid)}.`;
    const live = new Set(pages.map((p) => draftPagePrefix(tid, p.id)));
    const all = [];
    for (let i = 0; i < localStorage.length; i += 1) {
      const k = localStorage.key(i);
      if (k && k.startsWith(DRAFT_PREFIX)) all.push(k);
    }
    const keep = [];
    for (const k of all) {
      let savedAt = NaN;
      try {
        savedAt = Date.parse(JSON.parse(localStorage.getItem(k))?.savedAt);
      } catch {
        /* unreadable: dropped below */
      }
      const orphan = k.startsWith(targetPrefix) && ![...live].some((p) => k.startsWith(p));
      if (orphan || !Number.isFinite(savedAt) || now - savedAt > DRAFT_MAX_AGE_MS) localStorage.removeItem(k);
      else keep.push({ k, savedAt });
    }
    keep.sort((a, b) => a.savedAt - b.savedAt);
    for (const d of keep.slice(0, Math.max(0, keep.length - DRAFT_MAX_COUNT))) localStorage.removeItem(d.k);
  } catch {
    /* storage unavailable */
  }
}

/** Removes all drafts of a page (all versions). */
function clearDrafts(tid = state.target?.id, pid = state.pageId) {
  if (!tid || !pid) return;
  try {
    const prefix = draftPagePrefix(tid, pid);
    for (let i = localStorage.length - 1; i >= 0; i -= 1) {
      const k = localStorage.key(i);
      if (k && k.startsWith(prefix)) localStorage.removeItem(k);
    }
  } catch {
    /* ignore */
  }
}

/**
 * The draft of this page to offer, or null. Prefers the draft for the current server version; otherwise the newest
 * draft of an older version (marked `stale`: someone saved the page meanwhile). Nothing is deleted here: a draft only
 * goes away when the user restores-and-saves, discards it, or saves the page. Older duplicates are pruned.
 */
function takeDraft(tid, pid, version) {
  try {
    const prefix = draftPagePrefix(tid, pid);
    const found = [];
    for (let i = 0; i < localStorage.length; i += 1) {
      const k = localStorage.key(i);
      if (!k || !k.startsWith(prefix)) continue;
      try {
        const d = JSON.parse(localStorage.getItem(k));
        if (d && Array.isArray(d.widgets)) found.push({ key: k, ...d });
      } catch {
        localStorage.removeItem(k); // unreadable
      }
    }
    if (!found.length) return null;
    const exact = found.find((d) => d.key === draftKey(tid, pid, version));
    const best = exact || found.sort((a, b) => String(b.savedAt).localeCompare(String(a.savedAt)))[0];
    for (const d of found) if (d !== best) localStorage.removeItem(d.key);
    return { ...best, stale: !exact };
  } catch {
    return null;
  }
}

function offerDraft(draft) {
  const when = () => new Date(draft.savedAt).toLocaleString(i18n.lang);
  const text = () => (draft.stale ? t('draft.foundStale', { time: when() }) : t('draft.found', { time: when() }));
  showBanner(text, {
    kind: 'warn',
    actions: [
      {
        label: () => t('draft.restore'),
        primary: true,
        onClick: () => {
          hideBanner();
          state.widgets = clampToGrid(withCids(draft.widgets), state.spec.columns, state.spec.rows, state.typesById).widgets;
          // A stale draft keeps the version it was based on: saving it then answers 409 and shows the conflict dialog
          // (reload or overwrite) instead of silently overwriting the newer server state.
          if (draft.stale && Number.isFinite(draft.version)) {
            clearDrafts();
            state.version = draft.version;
          }
          grid.load(state.widgets);
          syncFromGrid();
          drawWidgetList();
          changed();
          announce(t('draft.restored'));
        },
      },
      {
        label: () => t('draft.discard'),
        onClick: () => {
          hideBanner();
          clearDrafts();
        },
      },
    ],
  });
}

// ---------------------------------------------------------------- in-page re-login (session expired)

let loginOpen = null;

/** 401 hook: keep the draft, ask for the password in a dialog instead of navigating away. */
function onSessionExpired() {
  storeDraftSoon.cancel();
  storeDraft();
  if (loginOpen) return loginOpen;
  const userId = 'relogin-user';
  const pwId = 'relogin-pw';
  const errorEl = h('p', { class: 'field-error', role: 'alert', hidden: true });
  const user = h('input', { id: userId, type: 'text', autocomplete: 'username', value: 'admin', required: true });
  const pw = h('input', { id: pwId, type: 'password', autocomplete: 'current-password', required: true });
  const loginBtn = h('button', { type: 'submit', value: 'login', class: 'btn btn-primary', text: t('relogin.submit') });
  let busy = false;
  const dlg = h(
    'dialog',
    { class: 'ib-dialog', id: 'relogin-dialog', 'aria-labelledby': 'relogin-title' },
    h(
      'form',
      {
        method: 'dialog',
        onsubmit: async (e) => {
          e.preventDefault();
          // one request per submit: double taps / Enter + tap must not send two logins (each rotates the session, A2,
          // and counts against the login rate limit)
          if (busy) return;
          busy = true;
          loginBtn.disabled = true;
          loginBtn.setAttribute('aria-busy', 'true');
          errorEl.hidden = true;
          try {
            const s = await api.login(user.value, pw.value);
            if (!s.authenticated) throw new ApiError({ kind: 'unauthorized' });
            if (s.passwordChangeRequired) {
              defaultPasswordChangeRedirect();
              return;
            }
            dlg.close('ok');
            showBanner(() => t('relogin.done'), { kind: 'ok' });
          } catch (err) {
            errorEl.textContent = err.kind === 'unauthorized' ? t('relogin.wrong') : errorText(err);
            errorEl.hidden = false;
            pw.select();
          } finally {
            busy = false;
            loginBtn.disabled = false;
            loginBtn.removeAttribute('aria-busy');
          }
        },
      },
      h('h2', { id: 'relogin-title', text: t('relogin.title') }),
      h('p', { text: t('relogin.message') }),
      h('label', { for: userId, text: t('relogin.user') }),
      user,
      h('label', { for: pwId, text: t('relogin.password') }),
      pw,
      errorEl,
      h(
        'div',
        { class: 'ib-dialog-actions' },
        h('button', { type: 'button', class: 'btn', text: t('relogin.toLoginPage'), onclick: () => defaultLoginRedirect() }),
        // type=button: the login button stays the form's default button for Enter (implicit submission)
        h('button', { type: 'button', value: 'cancel', class: 'btn', text: t('common.cancel'), onclick: () => dlg.close('cancel') }),
        loginBtn,
      ),
    ),
  );
  document.body.append(dlg);
  loginOpen = showDialog(dlg).then((v) => {
    dlg.remove();
    loginOpen = null;
    if (v !== 'ok') {
      showBanner(() => t('error.unauthorized'), {
        actions: [{ label: () => t('relogin.again'), primary: true, onClick: () => { hideBanner(); onSessionExpired(); } }],
      });
    }
    return v === 'ok';
  });
  pw.focus();
  return loginOpen;
}

// ---------------------------------------------------------------- widget list (alternative way to select)

function drawWidgetList() {
  const sorted = state.widgets.slice().sort((a, b) => a.y - b.y || a.x - b.x);
  render(
    $('#widget-list'),
    sorted.length
      ? h(
        'ul',
        { class: 'widget-list' },
        sorted.map((w) => {
          const name = getType(w.type) ? i18n.pick(getType(w.type).name) : t('grid.unknownType', { type: w.type });
          return h(
            'li',
            {},
            h('button', {
              type: 'button',
              'aria-current': state.selected === w.cid ? 'true' : null,
              dataset: { cid: w.cid },
              text: t('inspector.widgetListItem', { name, x: w.x + 1, y: w.y + 1, w: w.w, h: w.h }),
              onclick: () => select(w.cid, { reveal: true }),
            }),
          );
        }),
      )
      : h('p', { class: 'muted small', text: t('inspector.noWidgets') }),
  );
}

function remember() {
  try {
    localStorage.setItem(LAST_KEY, JSON.stringify({ targetId: state.target?.id, pageId: state.pageId }));
  } catch {
    /* ignore */
  }
}

function recall() {
  try {
    return JSON.parse(localStorage.getItem(LAST_KEY) || '{}') || {};
  } catch {
    return {};
  }
}

function updateDirty() {
  const dirty = isDirty();
  const status = $('#dirty-status');
  status.textContent = state.saving ? t('editor.saving') : dirty ? t('editor.unsaved') : state.pageId ? t('editor.allSaved') : '';
  status.classList.toggle('is-dirty', dirty);
  for (const b of [$('#save-btn'), $('#save-btn-mobile')]) {
    b.disabled = !dirty || state.saving;
    b.textContent = state.saving ? t('editor.saving') : t('editor.save');
  }
  document.body.dataset.dirty = dirty ? '1' : '0';
}

function draftRequest() {
  if (!state.target || !state.pageId) return null;
  return { targetId: state.target.id, pageId: state.pageId, draft: isDirty() ? state.widgets : null, version: state.version, grid: heldGrid() };
}

/** The grid this editor's layout was made on (sent with saves and draft previews: stale after a rotation). */
function heldGrid() {
  return state.spec ? { cols: state.spec.columns, rows: state.spec.rows } : undefined;
}

function changed() {
  updateDirty();
  preview.refresh();
  storeDraftSoon();
}

function updateGridInfo() {
  const s = state.spec;
  if (!s) return;
  $('#grid-info').textContent = t('grid.info', { w: s.logicalWidth, h: s.logicalHeight, cols: s.columns, rows: s.rows, rot: s.rotation });
  const page = state.pages.find((p) => p.id === state.pageId);
  $('#grid-heading').textContent = page ? t('grid.heading', { page: page.name }) : t('pages.none');
}

async function confirmDiscard() {
  if (!isDirty()) return true;
  const ok = await confirmDialog({ title: t('editor.discardTitle'), message: t('editor.discardMessage'), confirmLabel: t('editor.discard'), cancelLabel: t('common.cancel'), danger: true });
  if (ok) {
    storeDraftSoon.cancel();
    clearDrafts();
  }
  return ok;
}

// ---------------------------------------------------------------- targets & pages

async function loadTarget(targetId, preferredPageId) {
  state.target = state.targets.find((x) => x.id === targetId) || state.targets[0] || null;
  $('#target-select').value = state.target?.id ?? '';
  chrome?.sync();
  if (!state.target) {
    showBanner(() => t('editor.noTargets'), { kind: 'warn' });
    return;
  }
  state.spec = gridSpec(state.target);
  grid.init(state.spec);
  preview.relabel(); // label shows the target time zone
  if (!state.spec.fromServer) console.warn('target without server grid: using the full canvas without footer');
  try {
    state.pages = await api.listPages(state.target.id);
    sweepDrafts(state.target.id, state.pages);
  } catch (e) {
    showBanner(() => errorText(e));
    state.pages = [];
  }
  drawPages();
  const pid = state.pages.some((p) => p.id === preferredPageId) ? preferredPageId : state.pages[0]?.id ?? null;
  await loadPage(pid);
  await playlistEditor.load();
}

async function loadPage(pageId) {
  state.pageId = pageId;
  state.selected = null;
  inspector.show(null);
  if (!pageId) {
    state.widgets = [];
    state.base = '[]';
    grid.load([]);
    drawPages();
    updateGridInfo();
    updateDirty();
    preview.refreshNow();
    return;
  }
  try {
    const layout = await api.getLayout(state.target.id, pageId);
    // the layout's grid (G1) is authoritative; re-init when it differs from the target's
    const spec = gridSpec(state.target, layout.grid);
    if (JSON.stringify([spec.columns, spec.rows, spec.content, spec.footer]) !== JSON.stringify([state.spec.columns, state.spec.rows, state.spec.content, state.spec.footer])) {
      state.spec = spec;
      grid.init(state.spec);
    }
    state.version = layout.version;
    const widgets = withCids(layout.widgets);
    state.base = snapshot(widgets);
    const fitted = clampToGrid(widgets, state.spec.columns, state.spec.rows, state.typesById);
    state.widgets = fitted.widgets;
    grid.load(state.widgets);
    syncFromGrid();
    const draft = takeDraft(state.target.id, pageId, layout.version);
    if (draft && snapshot(withCids(draft.widgets)) !== state.base) offerDraft(draft);
    else if (fitted.unplaced.length || fitted.adjusted.length) {
      const names = fitted.unplaced.map((w) => (getType(w.type) ? i18n.pick(getType(w.type).name) : w.type)).join(', ');
      showBanner(() => fitted.unplaced.length ? t('editor.layoutUnplaced', { names }) : t('editor.layoutAdjusted'), { kind: 'warn' });
    }
  } catch (e) {
    showBanner(() => errorText(e));
    state.widgets = [];
    state.base = '[]';
    grid.load([]);
  }
  remember();
  drawPages();
  drawWidgetList();
  updateGridInfo();
  updateDirty();
  preview.refreshNow();
}

function drawPages() {
  renderPageList($('#page-list'), {
    pages: state.pages,
    currentId: state.pageId,
    i18n,
    onSelect: async (id) => {
      if (id === state.pageId) return;
      if (!(await confirmDiscard())) return;
      await loadPage(id);
    },
    onAdd: addPage,
    onRename: renamePage,
    onMove: movePage,
    onDelete: deletePage,
  });
  $('#pages-details summary h2').textContent = t('pages.headingCount', { n: state.pages.length });
}

async function addPage() {
  const name = await promptDialog({ title: t('pages.addTitle'), label: t('pages.name'), value: t('pages.defaultName', { n: state.pages.length + 1 }), confirmLabel: t('pages.create'), cancelLabel: t('common.cancel') });
  if (!name) return;
  if (!(await confirmDiscard())) return;
  try {
    const page = await api.createPage(state.target.id, name);
    state.pages = await api.listPages(state.target.id);
    await loadPage(page.id);
    await playlistEditor.syncPages();
    announce(t('pages.added', { name }));
  } catch (e) {
    showBanner(() => errorText(e));
  }
}

async function renamePage(id) {
  const page = state.pages.find((p) => p.id === id);
  const name = await promptDialog({ title: t('pages.renameTitle'), label: t('pages.name'), value: page.name, confirmLabel: t('common.ok'), cancelLabel: t('common.cancel') });
  if (!name || name === page.name) return;
  try {
    const updated = await api.renamePage(state.target.id, id, name);
    page.name = updated.name;
    drawPages();
    updateGridInfo();
    playlistEditor.relabel();
    announce(t('pages.renamed', { name }));
  } catch (e) {
    showBanner(() => errorText(e));
  }
}

async function movePage(id, delta) {
  const ids = state.pages.map((p) => p.id);
  const i = ids.indexOf(id);
  const j = i + delta;
  if (j < 0 || j >= ids.length) return;
  [ids[i], ids[j]] = [ids[j], ids[i]];
  try {
    state.pages = await api.reorderPages(state.target.id, ids);
    drawPages();
    const items = $('#page-list').querySelectorAll('.page-item');
    const btns = items[j]?.querySelectorAll('.icon-btn');
    const btn = btns?.[delta < 0 ? 1 : 2];
    (btn && !btn.disabled ? btn : items[j]?.querySelector('.page-select'))?.focus();
    announce(t('pages.moved', { name: state.pages[j].name, pos: j + 1 }));
    await playlistEditor.syncPages();
  } catch (e) {
    showBanner(() => errorText(e));
  }
}

async function deletePage(id) {
  const page = state.pages.find((p) => p.id === id);
  const ok = await confirmDialog({ title: t('pages.deleteTitle', { name: page.name }), message: t('pages.deleteMessage'), confirmLabel: t('pages.delete'), cancelLabel: t('common.cancel'), danger: true });
  if (!ok) return;
  try {
    await api.deletePage(state.target.id, id);
    if (state.pageId === id) storeDraftSoon.cancel();
    clearDrafts(state.target.id, id); // its drafts can never be restored
    const idx = state.pages.findIndex((p) => p.id === id);
    state.pages = state.pages.filter((p) => p.id !== id);
    if (state.pageId === id) {
      state.base = snapshot(state.widgets); // the page is gone; its changes cannot be saved
      await loadPage(state.pages[Math.min(idx, state.pages.length - 1)]?.id ?? null);
    } else drawPages();
    await playlistEditor.syncPages();
    announce(t('pages.deleted', { name: page.name }));
  } catch (e) {
    showBanner(() => errorText(e));
  }
}

// ---------------------------------------------------------------- widgets

function syncFromGrid() {
  for (const g of grid.readGeometry()) {
    const w = getWidget(g.cid);
    if (w) Object.assign(w, { x: g.x, y: g.y, w: g.w, h: g.h });
  }
}

function addWidget(typeId, rect) {
  if (!state.pageId) {
    showBanner(() => t('pages.none'), { kind: 'warn' });
    return null;
  }
  const type = getType(typeId);
  if (!type) return null;
  const { columns, rows } = state.spec;
  let pos = null;
  if (rect) {
    const r = { ...rect, w: Math.max(rect.w, type.minSize.w), h: Math.max(rect.h, type.minSize.h) };
    if (r.x + r.w <= columns && r.y + r.h <= rows && isAreaFree(state.widgets, r)) pos = r;
  }
  pos = pos || placeNewWidget(state.widgets, type, columns, rows);
  if (!pos) {
    showBanner(() => t('palette.noSpace', { name: i18n.pick(type.name) }), { kind: 'warn' });
    announce(t('palette.noSpace', { name: i18n.pick(type.name) }), { assertive: true });
    return null;
  }
  const w = { cid: newCid(), id: null, type: type.id, ...pos, config: mergeWithDefaults(type.configSchema, {}) };
  state.widgets.push(w);
  grid.add(w);
  syncFromGrid();
  select(w.cid, { reveal: true });
  drawWidgetList();
  announce(t('palette.added', { name: i18n.pick(type.name), x: w.x + 1, y: w.y + 1 }));
  changed();
  return w.cid;
}

async function removeWidget(cid) {
  const w = getWidget(cid);
  if (!w) return;
  const name = getType(w.type) ? i18n.pick(getType(w.type).name) : w.type;
  const ok = await confirmDialog({ title: t('grid.removeTitle', { name }), confirmLabel: t('grid.remove'), cancelLabel: t('common.cancel'), danger: true });
  if (!ok) return;
  state.widgets = state.widgets.filter((x) => x.cid !== cid);
  grid.remove(cid);
  if (state.selected === cid) select(null);
  drawWidgetList();
  announce(t('grid.removed', { name }));
  changed();
  $('#grid-region').focus();
}

function select(cid, { reveal = false } = {}) {
  state.selected = cid;
  grid.select(cid);
  inspector.show(cid);
  for (const b of document.querySelectorAll('#widget-list button')) b.setAttribute('aria-current', String(b.dataset.cid === cid));
  if (cid && reveal && !matchMedia(DESKTOP).matches) $('#inspector').scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function onGeometry(changes) {
  for (const c of changes) {
    const w = getWidget(c.cid);
    if (w) Object.assign(w, { x: c.x, y: c.y, w: c.w, h: c.h });
  }
  inspector.syncGeometry();
  drawWidgetList();
  changed();
}

function setGeometry(cid, rect) {
  const type = getType(getWidget(cid).type);
  const min = type?.minSize ?? { w: 1, h: 1 };
  const { columns, rows } = state.spec;
  if (rect.w < min.w || rect.h < min.h || rect.x < 0 || rect.y < 0 || rect.x + rect.w > columns || rect.y + rect.h > rows) return false;
  if (!isAreaFree(state.widgets, rect, cid)) return false;
  Object.assign(getWidget(cid), rect);
  grid.update(cid, rect);
  drawWidgetList();
  changed();
  return true;
}

// ---------------------------------------------------------------- save

async function saveLayout({ overwriteVersion = null } = {}) {
  if (!state.pageId || state.saving) return false;
  const { columns, rows } = state.spec;
  // client-side validation first: config of every widget, then geometry
  for (const w of state.widgets) {
    const type = getType(w.type);
    if (!type) continue;
    const res = validateValues(type.configSchema, w.config, { persons: state.persons });
    if (!res.valid) {
      select(w.cid, { reveal: true });
      inspector.validate({ focus: true });
      showBanner(() => t('editor.invalidConfig', { name: i18n.pick(type.name) }));
      return false;
    }
  }
  const problems = validateLayout(state.widgets, columns, rows, state.typesById);
  if (problems.length) {
    select(problems[0].cid, { reveal: true });
    showBanner(() => t('editor.invalidLayout', { problem: t(`layout.problem.${problems[0].code}`) }));
    return false;
  }
  state.saving = true;
  updateDirty();
  const sent = state.widgets.map((w) => ({ ...w }));
  try {
    const saved = await api.saveLayout(state.target.id, state.pageId, overwriteVersion ?? state.version, sent, heldGrid());
    state.version = saved.version;
    // the response lists the widgets in request order; keep our client ids
    const withIds = saved.widgets.map((w, i) => ({ ...w, cid: sent[i]?.cid ?? newCid() }));
    const touchedSinceSend = snapshot(state.widgets) !== snapshot(sent);
    if (!touchedSinceSend) state.widgets = withIds;
    else for (const w of state.widgets) w.id = withIds.find((x) => x.cid === w.cid)?.id ?? w.id;
    state.base = snapshot(withIds);
    storeDraftSoon.cancel();
    clearDrafts();
    if (isDirty()) storeDraft(); // edits made while the request was running
    const page = state.pages.find((p) => p.id === state.pageId);
    if (page) page.widgetCount = saved.widgets.length;
    hideBanner();
    announce(t('editor.saved'));
    showBanner(() => t('editor.saved'), { kind: 'ok' });
    return true;
  } catch (e) {
    if (e instanceof ApiError && e.kind === 'conflict') {
      const reload = {
        label: () => t('conflict.reload'),
        onClick: async () => {
          hideBanner();
          state.base = snapshot(state.widgets);
          clearDrafts();
          await loadPage(state.pageId);
        },
      };
      const held = heldGrid();
      const now = e.current?.grid;
      if (now && held && (now.cols !== held.cols || now.rows !== held.rows)) {
        // the target was turned or resized: this layout belongs to the old grid, only a reload can continue
        showBanner(() => t('conflict.grid', { rows: now.rows, cols: now.cols }), { actions: [reload] });
      } else {
        showBanner(() => t('conflict.layout'), {
          actions: [
            reload,
            { label: () => t('conflict.overwrite'), danger: true, onClick: () => { hideBanner(); saveLayout({ overwriteVersion: e.current?.version ?? state.version }); } },
          ],
        });
      }
    } else if (e instanceof ApiError && e.kind === 'validation') {
      const key = Object.keys(e.fields).find((k) => /^widgets\[\d+\]/.test(k));
      const idx = key ? Number(key.match(/^widgets\[(\d+)\]/)[1]) : -1;
      if (idx >= 0 && sent[idx]) {
        select(sent[idx].cid, { reveal: true });
        inspector.validate({ focus: false });
      }
      showBanner(() => (e.message ? `${t('error.validation')} ${e.message}` : t('error.validation')));
    } else {
      showBanner(() => errorText(e));
    }
    return false;
  } finally {
    state.saving = false;
    updateDirty();
    preview.refresh();
  }
}

// ---------------------------------------------------------------- tabs, palette, language

function setTab(tab) {
  state.tab = tab;
  for (const [name, btn, panel] of [['layout', $('#tab-layout'), $('#panel-layout')], ['playlist', $('#tab-playlist'), $('#panel-playlist')]]) {
    const on = name === tab;
    btn.setAttribute('aria-selected', String(on));
    btn.tabIndex = on ? 0 : -1;
    panel.hidden = !on;
  }
  document.body.dataset.tab = tab;
  chrome?.sync();
  if (tab === 'layout') requestAnimationFrame(() => grid.resize());
}

function drawPalettes() {
  const coarse = !matchMedia('(pointer: fine)').matches;
  renderPalette($('#palette-inline'), { types: state.types, i18n, onAdd: (id) => addWidget(id), draggable: !coarse });
  if (!coarse) grid.setupDragIn('.palette-draggable');
  renderPalette($('#palette-sheet-body'), {
    types: state.types,
    i18n,
    onAdd: (id) => {
      $('#palette-sheet').close('added');
      addWidget(id);
    },
  });
}

function relabelAll() {
  relabelBanner(); // re-render in the new language (e.g. keep a 409 conflict with its actions)
  i18n.apply();
  drawPalettes();
  drawPages();
  drawWidgetList();
  grid.relabel();
  inspector.show(state.selected);
  preview.relabel();
  playlistEditor.relabel();
  updateGridInfo();
  updateDirty();
  $('#lang-select').value = i18n.lang;
  chrome?.sync();
}

/** Asks before unsaved layout or playlist changes are dropped; true = go ahead (nothing unsaved is left then). */
async function confirmLeave() {
  if (!(await confirmDiscard()) || (state.playlistDirty && !(await confirmDialog({ title: t('editor.discardTitle'), message: t('playlist.discardMessage'), confirmLabel: t('editor.discard'), cancelLabel: t('common.cancel'), danger: true })))) {
    return false;
  }
  state.base = snapshot(state.widgets);
  return true;
}

function wireUi() {
  $('#target-select').addEventListener('change', async (e) => {
    const next = e.target.value;
    if (!(await confirmLeave())) {
      e.target.value = state.target?.id ?? '';
      return;
    }
    await loadTarget(next);
  });
  // back into the admin UI ("‹ Küche", the breadcrumb, the rail; the only way out in the iOS home-screen web clip):
  // every link marked data-leave asks first if something is unsaved. A modified click (new tab) loses nothing.
  document.addEventListener('click', async (e) => {
    const link = e.target instanceof Element ? e.target.closest('a[data-leave]') : null;
    if (!link || e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    e.preventDefault();
    const href = link.href;
    if (!(await confirmLeave())) return;
    state.playlistDirty = false; // confirmed: the beforeunload guard must not ask a second time
    location.assign(href);
  });
  $('#lang-select').addEventListener('change', async (e) => {
    await i18n.setLang(e.target.value);
  });
  i18n.onChange(relabelAll);
  i18n.onChange(() => chrome.relabel());
  for (const b of [$('#save-btn'), $('#save-btn-mobile')]) b.addEventListener('click', () => saveLayout());
  $('#add-widget-btn').addEventListener('click', () => showDialog($('#palette-sheet')));
  $('#palette-sheet').addEventListener('click', (e) => {
    if (e.target === e.currentTarget) e.currentTarget.close('backdrop');
  });
  const tabs = [$('#tab-layout'), $('#tab-playlist')];
  tabs.forEach((btn, i) => {
    btn.addEventListener('click', () => setTab(i === 0 ? 'layout' : 'playlist'));
    btn.addEventListener('keydown', (e) => {
      if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
      e.preventDefault();
      const next = tabs[(i + 1) % 2];
      next.focus();
      next.click();
    });
  });
  document.addEventListener('keydown', (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
      e.preventDefault();
      if (state.tab === 'layout') saveLayout();
      else playlistEditor.save();
    }
  });
  window.addEventListener('beforeunload', (e) => {
    if (isDirty() || state.playlistDirty) {
      e.preventDefault();
      e.returnValue = '';
    }
  });
  let raf = 0;
  window.addEventListener('resize', () => {
    cancelAnimationFrame(raf);
    raf = requestAnimationFrame(() => grid.resize());
  });
}

// ---------------------------------------------------------------- boot

async function boot() {
  try {
    await i18n.init();
  } catch (e) {
    console.error(e);
  }
  i18n.apply();
  $('#lang-select').value = i18n.lang;
  chrome = createEditorChrome({ i18n, getState: () => state });
  chrome.relabel();

  if (MOCK) {
    let mockModule;
    try {
      // dev only: mock-api.js is excluded from the production WAR
      mockModule = await import('./mock-api.js');
    } catch (e) {
      showBanner(() => t('editor.mockUnavailable'));
      document.body.dataset.ready = 'error';
      return;
    }
    backend = mockModule.createMockBackend({ latencyMs: Number(params.get('latency') ?? 60) });
    $('#mock-badge').hidden = false;
    hooks = {
      onUnauthorized: () => showBanner(() => `${t('error.unauthorized')} (mock)`),
      onPasswordChangeRequired: () => showBanner(() => `${t('error.password_change_required')} (mock)`),
    };
  }
  // mid-session 401: keep the draft and re-login in a dialog instead of navigating away (also in mock mode)
  hooks.onUnauthorized = onSessionExpired;
  api = createApi({ fetch: backend?.fetch, acceptLanguage: () => i18n.lang, ...hooks });

  grid = createGridView({
    gridEl: $('#grid'),
    frameEl: $('#grid-frame'),
    canvasEl: $('#kindle-canvas'),
    footerEl: $('#footer-band'),
    GridStack: window.GridStack,
    i18n,
    getWidget,
    getWidgets: () => state.widgets,
    getType,
    onGeometry,
    onSelect: (cid) => select(cid, { reveal: true }),
    onRemove: removeWidget,
    onDropNew: (typeId, rect) => addWidget(typeId, rect),
    onBlocked: () => announce(t('grid.blocked'), { assertive: true }),
    limitHeight: () => matchMedia(DESKTOP).matches,
  });
  inspector = createInspector($('#inspector-body'), {
    i18n,
    get api() {
      return api;
    },
    getTarget: () => state.target,
    getWidget,
    getType,
    getPersons: () => state.persons,
    getSpec: () => state.spec,
    onConfig: (cid, values) => {
      const w = getWidget(cid);
      if (!w) return;
      w.config = values;
      changed();
    },
    onGeometry: setGeometry,
    onRemove: removeWidget,
  });
  preview = createPreviewPane($('#preview-pane'), { i18n, api, getRequest: draftRequest, getTarget: () => state.target });
  playlistEditor = createPlaylistEditor($('#playlist-editor'), {
    i18n,
    api,
    getTarget: () => state.target,
    getPages: () => state.pages,
    onDirty: (d) => {
      state.playlistDirty = d;
      $('#tab-playlist').classList.toggle('is-dirty', d);
    },
    onSaved: async () => {
      state.pages = await api.listPages(state.target.id);
      drawPages();
    },
  });
  wireUi();
  trackHeaderHeight();
  setTab('layout');
  // phones: the page list starts collapsed so the grid is visible without scrolling
  if (!matchMedia(DESKTOP).matches) $('#pages-details').open = false;
  setupInstallHint($('#install-hint-slot'), i18n);
  setupServiceWorker($('#install-hint-slot'), i18n); // HTTPS mode only; no-op over plain HTTP

  try {
    const session = await api.session();
    if (!session.authenticated) {
      // first visit without a session: M1's login page (nothing unsaved yet); mid-session 401s use the dialog
      if (MOCK) onSessionExpired();
      else defaultLoginRedirect();
      return;
    }
    if (session.passwordChangeRequired) {
      (hooks.onPasswordChangeRequired ?? defaultPasswordChangeRedirect)();
      return;
    }
    const [types, persons, targets] = await Promise.all([api.listWidgetTypes(), api.listPersons(), api.listTargets()]);
    state.types = types;
    state.typesById = new Map(types.map((x) => [x.id, x]));
    state.persons = persons;
    state.targets = targets;
  } catch (e) {
    showBanner(() => errorText(e));
    document.body.dataset.ready = 'error';
    return;
  }
  render($('#target-select'), state.targets.map((x) => h('option', { value: x.id, text: x.name })));
  drawPalettes();
  const last = recall();
  // `?target=<id>[&page=<id>]` (link from the PWA's target list) wins over the last edited target
  const known = (id) => !!id && state.targets.some((x) => x.id === id);
  const wanted = params.get('target');
  const targetId = known(wanted) ? wanted : known(last.targetId) ? last.targetId : state.targets[0]?.id;
  const pageId = params.get('page') || (last.targetId === targetId ? last.pageId : null);
  await loadTarget(targetId, pageId);
  // `?tab=playlist` (the device detail's "Zeitplan" link) opens the schedule
  if (params.get('tab') === 'playlist') setTab('playlist');
  document.body.dataset.ready = '1';
}

// test/debug hook (used by scripts/check-frontend-browser.mjs; harmless in production)
window.inkboardEditor = {
  state,
  addWidget,
  select,
  save: () => saveLayout(),
  isDirty,
  changed,
  reloadPage: () => loadPage(state.pageId),
  get mock() {
    return backend;
  },
  get playlist() {
    return playlistEditor;
  },
  setTab,
};

boot().catch((e) => {
  console.error(e);
  document.body.dataset.ready = 'error';
});
