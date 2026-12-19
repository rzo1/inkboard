// S2 photos: + uploads, filter chips, thumbnail grid; detail with focal point, fields, chips, switch, collapsed device
// preview, sticky save bar and the danger zone.

import { html, icon, setHtml, toast, confirmDialog, saveBar, fmtDate, dayDate } from '../ui.js';

const UPLOAD_ID = 'nx-upload';

function uploadAction(c) {
  return html`<label class="btn btn-plain nx-iconbtn mb-0" for="${UPLOAD_ID}" aria-label="${c.t('nx.photo.upload')}" title="${c.t('nx.photo.upload')}">${icon('plus-lg')}</label>
    <input type="file" id="${UPLOAD_ID}" accept="image/jpeg" multiple class="visually-hidden" tabindex="-1">`;
}
function wireUpload(c) {
  const input = document.getElementById(UPLOAD_ID);
  input.addEventListener('change', () => {
    const n = input.files.length;
    if (n) toast(c.t('nx.photo.uploading', { n }));
    input.value = '';
  });
  // keyboard: the label is the visible control; Enter/Space must open the picker
  const label = document.querySelector(`label[for="${UPLOAD_ID}"]`);
  label.tabIndex = 0;
  label.setAttribute('role', 'button');
  label.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      input.click();
    }
  });
}

export async function renderPhotos(c) {
  const { t, x, view } = c;
  const photos = await x('GET', '/photos');
  let filter = c.query.get('f') ?? 'all';
  c.setBar({ title: t('nx.nav.photos'), actions: uploadAction(c) });
  wireUpload(c);
  const albums = [...new Set(photos.map((p) => p.album).filter(Boolean))];
  const people = c.persons.filter((p) => photos.some((ph) => ph.persons.includes(p.id)));
  const filters = [['all', t('nx.photo.all')], ...albums.map((a) => ['album:' + a, a]), ...people.map((p) => ['person:' + p.id, p.name]), ['hidden', t('nx.photo.hidden')]];
  const match = (p) => filter === 'all' || (filter === 'hidden' ? !p.active
    : filter.startsWith('album:') ? p.album === filter.slice(6) : p.persons.includes(filter.slice(7)));
  function draw() {
    const list = photos.filter(match);
    setHtml(view, html`
      <h1 class="nx-large-title" tabindex="-1">${t('nx.nav.photos')}</h1>
      <div class="nx-chips is-scroll mb-3" role="group" aria-label="${t('nx.photo.filter')}">
        ${filters.map(([id, label]) => html`<button type="button" class="nx-chip" aria-pressed="${String(filter === id)}" data-f="${id}">${label}</button>`)}
      </div>
      <p class="nx-muted nx-small mb-2" aria-live="polite">${t('nx.photo.count', { n: list.length })}</p>
      ${list.length ? html`<ul class="nx-photo-grid list-unstyled">${list.map((p) => html`<li><a class="nx-photo ${p.active ? '' : 'is-hidden'}" href="#/photos/${p.id}">
          <img src="${p.url}" alt="${p.caption}" loading="lazy" width="400" height="300">
          ${p.active ? '' : html`<span class="nx-photo-badge">${icon('eye-slash')} ${t('nx.photo.hiddenBadge')}</span>`}
          <span class="nx-photo-cap" aria-hidden="true">${p.caption}</span></a></li>`)}</ul>`
        : html`<div class="nx-card nx-empty">${icon('images')}<p>${t('nx.photo.empty')}</p><label class="btn btn-primary" for="${UPLOAD_ID}">${icon('upload')}${t('nx.photo.upload')}</label></div>`}
      <p class="nx-group-foot">${t('nx.photo.hint')} <a href="#/settings/advanced">${t('nav.settings')} ›</a></p>`);
    view.querySelectorAll('[data-f]').forEach((b) => b.addEventListener('click', () => {
      filter = b.dataset.f;
      draw();
      view.querySelector(`[data-f="${CSS.escape(filter)}"]`).focus();
    }));
  }
  draw();
  if (c.query.get('upload') === '1') toast(t('nx.photo.pickHint'));
  return null;
}

export async function renderPhotoDetail(c) {
  const { t, x, view } = c;
  const photos = await x('GET', '/photos');
  const p = photos.find((ph) => ph.id === c.match[1]);
  c.setBar({ title: p?.caption ?? t('nx.nav.photos'), back: { href: '#/photos', label: t('nx.nav.photos') } });
  if (!p) {
    setHtml(view, html`<div class="nx-empty"><p>${t('nx.notFound')}</p></div>`);
    return null;
  }
  const allTags = [...new Set(photos.flatMap((ph) => ph.tags))];
  let focal = { ...p.focal };
  setHtml(view, html`
    <h1 class="nx-large-title" tabindex="-1">${p.caption}</h1>
    <p class="nx-subtitle">${fmtDate(c.lang, dayDate(p.takenAt), { dateStyle: 'long' })} · ${p.album}</p>
    <div class="nx-detail-grid">
      <div>
        <div class="nx-focal" id="focal" tabindex="0" role="slider" aria-label="${t('nx.photo.focal')}" aria-valuetext="" aria-describedby="focal-help">
          <img src="${p.url}" alt="${p.caption}" width="400" height="300"><span class="nx-focal-mark" id="focal-mark"></span>
        </div>
        <p class="nx-group-foot mb-4" id="focal-help">${icon('bullseye')} ${t('nx.photo.focalHelp')}</p>
      </div>
      <form id="photo-form">
        <section class="nx-group"><h2 class="nx-group-head">${t('nx.photo.details')}</h2>
          <div class="nx-list nx-fields">
            <div><label class="form-label" for="ph-cap">${t('nx.photo.caption')}</label><input class="form-control" id="ph-cap" name="caption" value="${p.caption}" maxlength="120"></div>
            <div class="nx-fields-2 d-grid gap-3">
              <div><label class="form-label" for="ph-date">${t('nx.photo.date')}</label><input class="form-control" type="date" id="ph-date" name="takenAt" value="${p.takenAt}"></div>
              <div><label class="form-label" for="ph-album">${t('nx.photo.album')}</label><input class="form-control" id="ph-album" name="album" value="${p.album}" list="albums"><datalist id="albums">${[...new Set(photos.map((ph) => ph.album))].map((a) => html`<option value="${a}">`)}</datalist></div>
            </div>
            <fieldset><legend class="form-label">${t('nx.photo.tags')}</legend>
              <div class="nx-chips">${allTags.map((tag) => html`<label class="nx-chip"><input type="checkbox" class="visually-hidden" name="tag:${tag}" ${p.tags.includes(tag) ? 'checked' : ''}>${tag}</label>`)}</div></fieldset>
            <fieldset><legend class="form-label">${t('nav.persons')}</legend>
              <div class="nx-chips">${c.persons.filter((pp) => pp.active).map((pp) => html`<label class="nx-chip"><input type="checkbox" class="visually-hidden" name="person:${pp.id}" ${p.persons.includes(pp.id) ? 'checked' : ''}>${pp.name}</label>`)}</div></fieldset>
          </div>
          <ul class="nx-list mt-3"><li><label class="nx-row form-switch"><span class="nx-row-main"><span class="nx-row-title">${t('nx.photo.show')}</span><span class="nx-row-sub">${t('nx.photo.showSub')}</span></span><input class="form-check-input" type="checkbox" role="switch" name="active" ${p.active ? 'checked' : ''}></label></li></ul>
        </section>
        <section class="nx-group"><ul class="nx-list"><li><details id="dev-prev"><summary class="nx-row"><span class="nx-row-main nx-row-title">${t('nx.photo.preview')}</span>${icon('chevron-right', 'nx-chev')}</summary>
          <div class="nx-fields"><div><label class="form-label" for="pv-dev">${t('nx.photo.previewDevice')}</label><select class="form-select" id="pv-dev">${c.targets.map((tg) => html`<option value="${tg.id}">${tg.name}</option>`)}</select></div>
          <img class="nx-preview-img" id="pv-img" alt="${t('nx.photo.previewAlt')}" width="280" height="378"></div></details></li></ul></section>
        <section class="nx-group nx-danger-group"><h2 class="nx-group-head">${t('nx.danger')}</h2>
          <ul class="nx-list"><li><button type="button" class="nx-row nx-row-danger" id="ph-del">${icon('trash3')} ${t('nx.photo.delete')}</button></li></ul></section>
      </form>
    </div>`);
  const mark = view.querySelector('#focal-mark');
  const box = view.querySelector('#focal');
  const place = () => {
    mark.style.left = `${focal.x * 100}%`;
    mark.style.top = `${focal.y * 100}%`;
    box.setAttribute('aria-valuetext', t('nx.photo.focalValue', { x: Math.round(focal.x * 100), y: Math.round(focal.y * 100) }));
  };
  place();
  const bar = saveBar({
    t, root: view,
    onSave: async () => {
      const f = view.querySelector('#photo-form').elements;
      const body = { caption: f.caption.value, takenAt: f.takenAt.value, album: f.album.value, active: f.active.checked, focal,
        tags: allTags.filter((tag) => f[`tag:${tag}`].checked), persons: c.persons.filter((pp) => f[`person:${pp.id}`]?.checked).map((pp) => pp.id) };
      await x('PATCH', `/photos/${p.id}`, { body });
      Object.assign(p, body);
      toast(t('nx.saved'));
    },
    onDiscard: () => {
      focal = { ...p.focal };
      place();
    },
  });
  const setFocal = (nx, ny) => {
    focal = { x: Math.min(1, Math.max(0, nx)), y: Math.min(1, Math.max(0, ny)) };
    place();
    bar.bump();
  };
  box.addEventListener('click', (e) => {
    const r = box.getBoundingClientRect();
    setFocal((e.clientX - r.left) / r.width, (e.clientY - r.top) / r.height);
  });
  box.addEventListener('keydown', (e) => {
    const d = { ArrowLeft: [-0.05, 0], ArrowRight: [0.05, 0], ArrowUp: [0, -0.05], ArrowDown: [0, 0.05] }[e.key];
    if (!d) return;
    e.preventDefault();
    setFocal(focal.x + d[0], focal.y + d[1]);
  });
  view.querySelector('#dev-prev').addEventListener('toggle', async (e) => {
    if (!e.target.open) return;
    const tg = c.targets[0];
    const pages = await c.api.listPages(tg.id);
    view.querySelector('#pv-img').src = await c.api.pagePreview(tg.id, pages[0].id, { view: 'device' });
  });
  view.querySelector('#ph-del').addEventListener('click', async () => {
    const ok = await confirmDialog({ t, title: t('nx.photo.deleteTitle', { name: p.caption }), message: t('nx.photo.deleteMsg'), confirmLabel: t('nx.photo.delete') });
    if (!ok) return;
    await x('DELETE', `/photos/${p.id}`);
    bar.reset();
    toast(t('nx.photo.deleted'));
    c.go('#/photos');
  });
  c.setGuard(() => bar.isDirty());
  return () => bar.destroy();
}
