// The "Native" shell around the unchanged layout editor (editor.html): renders the sidebar (icon rail), translates the
// shell's own labels and keeps the back link and breadcrumb ("Geräte › Küche › Layout") in sync with the editor.
import { createI18n } from '../lib/i18n.js';
import { renderShell } from './shell.js';

const i18n = createI18n({ baseUrl: new URL('./messages', import.meta.url).href });
const t = i18n.t;

async function loadLang(lang) {
  const [base, own] = await Promise.all([
    fetch(new URL(`../i18n/${lang}.json`, import.meta.url), { cache: 'no-cache' }).then((r) => r.json()),
    fetch(new URL(`./messages/${lang}.json`, import.meta.url), { cache: 'no-cache' }).then((r) => r.json()),
  ]);
  i18n.addBundle(lang, { ...base, ...own });
}

function apply() {
  document.querySelectorAll('[data-nx-i18n]').forEach((el) => {
    el.textContent = t(el.dataset.nxI18n);
  });
  document.querySelectorAll('[data-nx-i18n-attr]').forEach((el) => {
    const [attr, key] = el.dataset.nxI18nAttr.split(':');
    el.setAttribute(attr, t(key));
  });
}

function sync() {
  const ed = window.inkboardEditor;
  const target = ed?.state?.target;
  if (!target) return;
  const href = `index.html#/devices/${encodeURIComponent(target.id)}`;
  const back = document.getElementById('back-link');
  back.href = href;
  back.setAttribute('aria-label', t('nx.editor.back', { name: target.name }));
  document.getElementById('back-label').textContent = target.name;
  const crumb = document.getElementById('crumb-device');
  crumb.href = href;
  crumb.textContent = target.name;
  document.getElementById('crumb-tab').textContent = t(ed.state.tab === 'playlist' ? 'nx.editor.schedule' : 'nx.editor.layout');
  document.title = `${target.name} · ${t('nx.editor.layout')} – Inkboard`;
}

async function boot() {
  await loadLang('de');
  if (i18n.lang !== 'de') await loadLang(i18n.lang);
  apply();
  renderShell({ t, current: 'editor', prefix: 'index.html', forceRail: true });
  // the editor boots on its own; follow its state (target select, tabs)
  const timer = setInterval(() => {
    if (document.body.dataset.ready) {
      clearInterval(timer);
      sync();
    }
  }, 100);
  document.getElementById('target-select').addEventListener('change', () => setTimeout(sync, 300));
  for (const id of ['tab-layout', 'tab-playlist']) document.getElementById(id).addEventListener('click', () => setTimeout(sync, 0));
  // editor.js re-applies its own i18n on a language change; keep ours
  i18n.onChange(apply);
}

boot().catch((e) => console.error(e));
