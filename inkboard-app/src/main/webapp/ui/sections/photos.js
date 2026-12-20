// Section "Fotos" (photos, AUDIT S2): the photos of the widget "Foto des Tages". '#/photos' is the grid (filter
// chips, upload with progress, drag & drop on desktop), '#/photos/<id>' the detail (focal point, fields, turning,
// device preview, save bar, danger zone), '#/photos/limits' the upload limits (until Einstellungen → Erweitert
// takes them over). User strings only ever go in as text.

import { h, icon, group, emptyState, filterChips, personMarker, loadInto, errorText, toast, button } from '../components/index.js';
import { paths, filterOptions, matchesFilter, validFilter, uploadErrorKey, retryableByHand } from './photos/model.js';
import { uploadQueue } from './photos/upload.js';
import { renderDetail } from './photos/detail.js';
import { renderLimits } from './photos/limits.js';

/** The filter of the grid, kept while the app runs (back from a detail page shows the same filter). */
let currentFilter = 'all';

/** The accessible name of a photo: its caption, else its date, else "Foto ohne Bildunterschrift". */
export function photoName(ctx, photo) {
  if (photo.caption) return photo.caption;
  if (photo.takenOn) return ctx.t('photos.untitledOn', { date: ctx.fmt.date(photo.takenOn, 'long') });
  return ctx.t('photos.untitled');
}

/** The message of a refused or failed upload. */
export function uploadReason(ctx, error, maxUploadMb) {
  const key = uploadErrorKey(error?.code);
  if (key) return ctx.t(key, { mb: maxUploadMb ?? '' });
  if (error?.kind === 'aborted') return ctx.t('photos.upload.error.aborted');
  return errorText(error);
}

/** A hidden file input (JPEG; iOS converts HEIC photos to JPEG for it) and the function that opens the picker. */
function filePicker(ctx, onFiles) {
  const input = h('input', {
    type: 'file', accept: 'image/jpeg', multiple: true, hidden: true, tabindex: '-1',
    'aria-label': ctx.t('photos.upload.choose'), class: 'photos-file',
    on: { change: () => {
      const files = [...(input.files ?? [])];
      input.value = '';
      if (files.length) onFiles(files);
    } },
  });
  return { input, open: () => input.click() };
}

/** The progress card of the upload queue (redrawn on every change of the queue's state). */
function progressCard(ctx, queue, s, maxUploadMb) {
  if (!s.total) return null;
  const failed = s.items.filter((i) => i.status === 'failed');
  const sent = s.done + failed.length;
  const fraction = s.total ? (sent + (s.current?.progress ?? 0)) / s.total : 0;
  let line;
  if (s.current?.status === 'waiting-retry') line = ctx.t('photos.upload.busy', { s: s.current.wait });
  else if (s.running && s.current) line = ctx.t('photos.upload.progress', { n: s.position, total: s.total, name: s.current.name });
  else if (s.running) line = ctx.t('photos.upload.preparing');
  else line = ctx.tn('photos.upload.done', s.done, { total: s.total });
  return h('section', { class: ['photos-progress', failed.length && !s.running ? 'is-failed' : null], 'aria-labelledby': 'photos-progress-title' },
    h('div', { class: 'photos-progress-head' },
      icon(s.running ? 'cloud-upload' : failed.length ? 'exclamation-triangle-fill' : 'check-circle-fill'),
      h('h2', { id: 'photos-progress-title', text: ctx.t('photos.upload.title') }),
      s.running
        ? button({ label: ctx.t('photos.upload.stop'), kind: 'plain', small: true, onClick: () => queue.abort(), attrs: { id: 'photos-upload-stop' } })
        : button({ label: ctx.t('common.close'), kind: 'plain', small: true, onClick: () => {
          queue.clear();
          // the card is gone: focus goes to the upload button, not to the document
          document.getElementById('photos-upload')?.focus();
        }, attrs: { id: 'photos-upload-close' } })),
    h('p', { class: 'photos-progress-line', text: line }),
    h('progress', { class: 'photos-progress-bar', max: '100', value: String(Math.round(fraction * 100)), 'aria-label': ctx.t('photos.upload.title') }),
    failed.length ? h('ul', { class: 'photos-progress-errors', 'aria-label': ctx.t('photos.upload.failedList') }, failed.map((item) => h('li', {},
      h('span', { class: 'photos-progress-error' },
        h('strong', { text: item.name || ctx.t('photos.upload.noName') }),
        h('span', { text: uploadReason(ctx, item.error, item.maxUploadMb ?? maxUploadMb) })),
      retryableByHand(item.error) || item.error?.kind === 'unauthorized' || item.error?.kind === 'aborted'
        ? button({ label: ctx.t('common.retry'), kind: 'secondary', small: true, icon: 'arrow-clockwise', onClick: () => queue.retry(item.id) })
        : null))) : null);
}

/** '#/photos': the grid. */
async function renderList(ctx) {
  const queue = uploadQueue(ctx);
  let data = null;
  const limits = { maxUploadMb: undefined };
  const pick = () => picker.open();
  const add = (files) => {
    queue.add(files, { maxUploadMb: limits.maxUploadMb });
  };
  const picker = filePicker(ctx, add);
  const body = ctx.page({
    title: ctx.t('nav.photos'),
    actions: [{ icon: 'plus-lg', label: ctx.t('photos.upload.action'), onClick: pick, attrs: { id: 'photos-upload' } }],
  });
  const progressHost = h('div', { class: 'photos-progress-host' });
  // one persistent live region: screen readers hear "Foto 2 von 5 …" once per file, not every progress tick
  const announce = h('p', { class: 'visually-hidden', role: 'status', 'aria-live': 'polite' });
  const content = h('div', { class: 'photos-content' });
  body.classList.add('photos-list');
  body.append(picker.input, announce, progressHost, content);

  // the queue's state: progress card; a finished photo reloads the grid
  let seenDone = queue.state().done;
  let shape = '';
  const drawProgress = (s) => {
    const card = progressCard(ctx, queue, s, limits.maxUploadMb);
    // same buttons as before (only the line and the bar moved on): update in place, so a focused button keeps focus
    const next = JSON.stringify([s.running, s.total, s.items.map((i) => `${i.id}:${i.status === 'failed' ? 'f' : ''}`)]);
    const old = progressHost.firstElementChild;
    if (card && old && next === shape) {
      old.querySelector('.photos-progress-line').textContent = card.querySelector('.photos-progress-line').textContent;
      old.querySelector('.photos-progress-bar').value = card.querySelector('.photos-progress-bar').value;
    } else progressHost.replaceChildren(card ?? '');
    shape = next;
    const line = card?.querySelector('.photos-progress-line')?.textContent ?? '';
    if (announce.textContent !== line) announce.textContent = line;
    if (s.done > seenDone) {
      seenDone = s.done;
      refresh();
    } else if (s.done < seenDone) seenDone = s.done;
  };
  ctx.onCleanup(queue.subscribe(drawProgress));
  drawProgress(queue.state());

  // drag & drop (desktop): the page is the drop target; files dropped next to it do not open in the browser
  const hasFiles = (e) => [...(e.dataTransfer?.types ?? [])].includes('Files');
  body.addEventListener('dragover', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    body.classList.add('photos-dropping');
  });
  body.addEventListener('dragleave', (e) => {
    if (!body.contains(e.relatedTarget)) body.classList.remove('photos-dropping');
  });
  body.addEventListener('drop', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    body.classList.remove('photos-dropping');
    const files = [...(e.dataTransfer?.files ?? [])];
    if (files.length) add(files);
  });
  const swallow = (e) => {
    if (hasFiles(e) && !body.contains(e.target)) e.preventDefault();
  };
  window.addEventListener('dragover', swallow);
  window.addEventListener('drop', swallow);
  ctx.onCleanup(() => {
    window.removeEventListener('dragover', swallow);
    window.removeEventListener('drop', swallow);
  });

  async function load() {
    const [photos, persons, settings] = await Promise.all([
      ctx.api.request('GET', paths.photos(), { signal: ctx.signal }),
      ctx.data.persons(),
      ctx.api.request('GET', paths.settings(), { signal: ctx.signal }),
    ]);
    return { photos, persons, settings };
  }

  async function refresh() {
    if (!data || ctx.signal.aborted) return;
    try {
      data.photos = await ctx.api.request('GET', paths.photos(), { signal: ctx.signal });
      if (!ctx.signal.aborted) draw();
    } catch (err) {
      ctx.handleError(err);
    }
  }

  function draw() {
    const { photos, persons, settings } = data;
    limits.maxUploadMb = settings.maxUploadMb;
    const hint = h('p', { class: 'photos-hint' },
      icon('info-circle'), ' ',
      h('span', { text: ctx.t('photos.hint', { mb: settings.maxUploadMb }) }), ' ',
      h('a', { href: ctx.href('photos', 'limits'), id: 'photos-limits-link', text: ctx.t('photos.limits.link') }));
    const nodes = [];
    if (ctx.query.get('upload') === '1' && photos.length) {
      nodes.push(h('div', { class: 'photos-pick' },
        h('p', { text: ctx.t('photos.upload.pickText') }),
        button({ label: ctx.t('photos.upload.choose'), kind: 'primary', icon: 'cloud-upload', onClick: pick, attrs: { id: 'photos-pick' } })));
    }
    if (!photos.length) {
      nodes.push(emptyState({
        icon: 'images', title: ctx.t('photos.empty.title'), text: ctx.t('photos.empty.text'),
        action: { label: ctx.t('photos.upload.choose'), icon: 'cloud-upload', onClick: pick },
      }), hint);
      content.replaceChildren(...nodes);
      return;
    }
    currentFilter = validFilter(currentFilter, photos, persons);
    const o = filterOptions(photos, persons);
    const options = [
      { value: 'all', label: ctx.t('photos.filter.all'), count: photos.length },
      ...o.albums.map((a) => ({ value: a.value, label: a.name, icon: 'images', count: a.count })),
      ...o.persons.map((p) => ({ value: p.value, label: p.person.name, lead: personMarker(p.person, { size: 'sm' }), count: p.count })),
      ...(o.hidden ? [{ value: 'hidden', label: ctx.t('photos.filter.hidden'), icon: 'eye-slash', count: o.hidden }] : []),
    ];
    const count = h('p', { class: 'photos-count', 'aria-live': 'polite' });
    const grid = h('ul', { class: 'photos-grid', 'aria-label': ctx.t('nav.photos') });
    const drawGrid = () => {
      const shown = photos.filter((p) => matchesFilter(p, currentFilter));
      count.textContent = ctx.tn('photos.count', shown.length);
      grid.replaceChildren(...shown.map((p) => h('li', {},
        h('a', { class: ['photos-tile', !p.enabled && 'is-hidden'], href: ctx.href('photos', p.id), dataset: { id: p.id },
          'aria-label': p.enabled ? photoName(ctx, p) : ctx.t('photos.tileHidden', { name: photoName(ctx, p) }) },
          h('img', { src: p.thumbUrl, alt: photoName(ctx, p), loading: 'lazy', decoding: 'async', width: p.width, height: p.height, draggable: 'false' }),
          p.enabled ? null : h('span', { class: 'photos-badge' }, icon('eye-slash'), h('span', { text: ctx.t('photos.hiddenBadge') })),
          p.caption ? h('span', { class: 'photos-caption', 'aria-hidden': 'true', text: p.caption }) : null))));
      if (!shown.length) grid.replaceChildren(h('li', { class: 'photos-none', text: ctx.t('photos.filter.none') }));
    };
    const chips = filterChips({
      label: ctx.t('photos.filter.label'), options, value: currentFilter, scroll: true, class: 'photos-chips',
      onChange: (v) => {
        currentFilter = v;
        drawGrid();
      },
    });
    drawGrid();
    nodes.push(chips, count, grid, hint);
    content.replaceChildren(...nodes);
  }

  await loadInto(content, load, (d) => {
    data = d;
    draw();
  }, { signal: ctx.signal, rows: 4 });
}

let finishedToast = false;

export const routes = {
  '': (ctx) => {
    const queue = uploadQueue(ctx);
    if (!finishedToast) {
      // once per app: a finished batch is announced also when the user went elsewhere meanwhile
      finishedToast = true;
      queue.onFinished((s) => {
        if (!s.total) return;
        const failed = s.items.filter((i) => i.status === 'failed').length;
        toast(failed ? ctx.t('photos.upload.toastFailed', { done: s.done, failed }) : ctx.tn('photos.upload.toastDone', s.done),
          { kind: failed ? 'error' : 'success' });
      });
    }
    return renderList(ctx);
  },
  limits: (ctx) => renderLimits(ctx),
  ':id': (ctx) => renderDetail(ctx),
};
