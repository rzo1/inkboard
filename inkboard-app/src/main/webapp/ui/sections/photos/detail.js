// '#/photos/<id>': one photo. The picture with its focal point (tap or arrow keys), turning by quarter turns, the
// fields (caption, date, album with suggestions, tags as chips, persons as marker chips, "Auf dem Kindle zeigen"),
// the device preview (collapsed; server-rendered by the same renderer as the Kindle image), one sticky save bar and
// the danger zone. Wide screens show the picture and the fields side by side.

import { h, icon, uid, group, list, field, button, busy, toast, saveBar, dangerZone, personMarker, emptyState, loadInto,
  wireValidation, errorText, readForm } from '../../components/index.js';
import { restoreForm } from '../../components/savebar.js';
import { paths, focalFromTap, focalFromKey, turnFocal, toServerEdit, previewQuery, hasPerson, sameId, LIMITS, containRect,
  retryWhileBusy } from './model.js';
import { tagEditor } from './tags.js';

/** Device and fit of the last preview (kept while the app runs). */
const previewChoice = { targetId: null, fit: 'fill' };

const focalText = (f) => `${f.x},${f.y}`;
const parseFocal = (s) => {
  const [x, y] = String(s).split(',').map(Number);
  return { x: Number.isFinite(x) ? x : 0.5, y: Number.isFinite(y) ? y : 0.5 };
};

function nameOf(ctx, photo) {
  if (photo.caption) return photo.caption;
  if (photo.takenOn) return ctx.t('photos.untitledOn', { date: ctx.fmt.date(photo.takenOn, 'long') });
  return ctx.t('photos.untitled');
}

function subtitleOf(ctx, photo) {
  return [photo.takenOn ? ctx.fmt.date(photo.takenOn, 'long') : null, photo.album || null,
    photo.enabled ? null : ctx.t('photos.hiddenBadge')].filter(Boolean).join(' · ');
}

/** Loads a server-rendered preview PNG as an object URL (the mock's fetch in ?mock=1; cookies on the server). */
async function loadPreview(ctx, photo, choice, signal) {
  const query = new URLSearchParams(previewQuery({ targetId: choice.targetId, fit: choice.fit }));
  query.set('v', String(Date.now()));
  const url = `${paths.preview(photo.id)}?${query}`;
  const doFetch = ctx.mock ? ctx.mock.fetch : (...a) => fetch(...a);
  const res = await doFetch(url, { credentials: 'same-origin', cache: 'no-store', signal, headers: { Accept: 'image/png, application/json' } });
  if (!res.ok) {
    // through the API client once, so an expired session shows the re-login and the error has its kind
    await ctx.api.request('GET', paths.photo(photo.id), { signal });
    const err = new Error('preview failed');
    err.kind = res.status === 404 ? 'not_found' : res.status >= 500 ? 'server' : 'validation';
    throw err;
  }
  return URL.createObjectURL(await res.blob());
}

/** The persons on the photo as toggle chips (checkbox inputs `persons`, so the save bar tracks them). */
function personChips(ctx, persons, photo) {
  const shown = persons.filter((p) => p.active || hasPerson(photo, p.id));
  if (!shown.length) {
    return h('div', { class: 'ui-field' },
      h('p', { class: 'ui-label', text: ctx.t('photos.persons.label') }),
      h('p', { class: 'ui-hint' }, h('span', { text: ctx.t('photos.persons.none') }), ' ',
        h('a', { href: ctx.href('persons'), text: ctx.t('photos.persons.manage') })));
  }
  const legendId = uid('photos-persons');
  return h('fieldset', { class: 'ui-field photos-persons', 'aria-labelledby': legendId },
    h('legend', { class: 'ui-label', id: legendId, text: ctx.t('photos.persons.label') }),
    h('div', { class: 'photos-person-chips' }, shown.map((p) => h('label', { class: 'photos-person-chip' },
      h('input', { type: 'checkbox', class: 'visually-hidden', name: 'persons', value: String(p.id), checked: hasPerson(photo, p.id), dataset: { group: '' } }),
      personMarker(p, { size: 'sm' }),
      h('span', { text: p.name }),
      icon('check-lg', { class: 'photos-person-check' })))),
    h('p', { class: 'ui-hint', text: ctx.t('photos.persons.hint') }));
}

export async function renderDetail(ctx) {
  const id = ctx.params.id;
  const body = ctx.page({ title: ctx.t('photos.detail.title') });
  let loaded = null;
  await loadInto(body, async () => {
    try {
      const [photo, persons, targets, albums, tags] = await Promise.all([
        ctx.api.request('GET', paths.photo(id), { signal: ctx.signal }),
        ctx.data.persons(),
        ctx.data.targets(),
        ctx.api.request('GET', paths.albums(), { signal: ctx.signal }),
        ctx.api.request('GET', paths.tags(), { signal: ctx.signal }),
      ]);
      return { photo, persons, targets, albums, tags };
    } catch (err) {
      if (err?.kind === 'not_found') return { missing: true };
      throw err;
    }
  }, (d) => {
    loaded = d;
  }, { signal: ctx.signal, rows: 6 });
  if (!loaded || ctx.signal.aborted) return;
  if (loaded.missing) {
    ctx.setTitle(ctx.t('photos.detail.missing'));
    body.replaceChildren(emptyState({ icon: 'image', title: ctx.t('photos.detail.missing'), text: ctx.t('photos.detail.missingText'),
      action: { label: ctx.t('photos.detail.toList'), href: ctx.href('photos') } }));
    return;
  }
  draw(ctx, body, loaded);
}

function draw(ctx, body, { photo: initial, persons, targets, albums, tags }) {
  let photo = initial;
  ctx.setTitle(nameOf(ctx, photo));
  const subtitle = h('p', { class: 'ui-subtitle photos-subtitle', text: subtitleOf(ctx, photo) });

  const form = h('form', { class: 'photos-detail', novalidate: true, 'aria-label': ctx.t('photos.detail.formLabel') });
  wireValidation(form);

  // ---------------------------------------------------------------- picture, focal point, turning
  const focalInput = h('input', { type: 'hidden', name: 'focal', value: focalText(photo.focal) });
  const helpId = uid('photos-focal-help');
  const mark = h('span', { class: 'photos-focal-mark', 'aria-hidden': 'true' });
  const img = h('img', { class: 'photos-focal-img', src: photo.thumbUrl, alt: '', draggable: 'false', width: photo.width, height: photo.height });
  const picker = h('div', {
    class: 'photos-focal', role: 'slider', tabindex: '0', id: 'photos-focal',
    'aria-label': ctx.t('photos.focal.label'), 'aria-describedby': helpId,
    'aria-valuemin': '0', 'aria-valuemax': '100', 'aria-orientation': 'horizontal',
  }, img, mark);
  // the box has the picture's aspect ratio (at most 70vh high), so it is not letterboxed and the mark's percentages
  // are percentages of the picture
  const sizeBox = () => {
    if (photo.width > 0 && photo.height > 0) picker.style.setProperty('--photos-ar', String(photo.width / photo.height));
  };
  sizeBox();
  const place = () => {
    const f = parseFocal(focalInput.value);
    mark.style.left = `${f.x * 100}%`;
    mark.style.top = `${f.y * 100}%`;
    picker.setAttribute('aria-valuenow', String(Math.round(f.x * 100)));
    picker.setAttribute('aria-valuetext', ctx.t('photos.focal.value', { x: Math.round(f.x * 100), y: Math.round(f.y * 100) }));
  };
  const setFocal = (f) => {
    focalInput.value = focalText(f);
    place();
    focalInput.dispatchEvent(new Event('input', { bubbles: true }));
  };
  focalInput.addEventListener('ui-reset', place);
  // taps count on the drawn picture, not on a letterbox around it (should the box ever be wider than the picture)
  picker.addEventListener('click', (e) => setFocal(focalFromTap(e.clientX, e.clientY,
    containRect(img.getBoundingClientRect(), img.naturalWidth || photo.width, img.naturalHeight || photo.height))));
  picker.addEventListener('keydown', (e) => {
    const f = focalFromKey(parseFocal(focalInput.value), e.key, e.shiftKey);
    if (!f) return;
    e.preventDefault();
    setFocal(f);
  });
  place();

  const turnButton = (degrees, labelKey, iconName) => button({
    label: ctx.t(labelKey), kind: 'secondary', icon: iconName, small: true,
    attrs: { id: degrees === 90 ? 'photos-turn-right' : 'photos-turn-left' },
    onClick: (e) => busy(e.currentTarget, () => turn(degrees)),
  });
  const picture = h('div', { class: 'photos-picture' },
    picker,
    h('p', { class: 'photos-focal-help', id: helpId }, icon('bullseye'), ' ', h('span', { text: ctx.t('photos.focal.help') })),
    h('div', { class: 'photos-turn', role: 'group', 'aria-label': ctx.t('photos.turn.label') },
      turnButton(270, 'photos.turn.left', 'arrow-counterclockwise'),
      turnButton(90, 'photos.turn.right', 'arrow-clockwise')),
    focalInput);

  // ---------------------------------------------------------------- fields
  const caption = field({ name: 'caption', label: ctx.t('photos.caption.label'), value: photo.caption,
    hint: ctx.t('photos.caption.hint'), attrs: { maxlength: String(LIMITS.caption), autocomplete: 'off', enterkeyhint: 'done' } });
  const taken = field({ name: 'takenOn', label: ctx.t('photos.takenOn.label'), type: 'date', value: photo.takenOn ?? '',
    hint: ' ', attrs: { min: '1800-01-01', max: '2999-12-31' } });
  const takenHint = taken.querySelector('.ui-hint');
  const showTaken = () => {
    takenHint.textContent = taken.control.value ? ctx.fmt.date(taken.control.value, 'long') : ctx.t('photos.takenOn.none');
  };
  taken.control.addEventListener('input', showTaken);
  taken.control.addEventListener('change', showTaken);
  taken.control.addEventListener('ui-reset', showTaken);
  showTaken();
  const albumListId = uid('photos-albums');
  const album = field({ name: 'album', label: ctx.t('photos.album.label'), value: photo.album, hint: ctx.t('photos.album.hint'),
    attrs: { maxlength: String(LIMITS.album), list: albumListId, autocomplete: 'off' } });
  album.append(h('datalist', { id: albumListId }, albums.map((a) => h('option', { value: a }))));
  const tagField = tagEditor(ctx, { name: 'tags', value: photo.tags ?? [], suggestions: tags });

  const enabledRow = list([{
    title: ctx.t('photos.enabled.label'), sub: ctx.t('photos.enabled.sub'),
    switch: { checked: photo.enabled, name: 'enabled' }, attrs: { id: 'photos-enabled' },
  }]);

  // ---------------------------------------------------------------- device preview (collapsed)
  // without a device the server previews at the default size (1072 x 1448)
  const targetOptions = targets.length
    ? targets.map((t) => ({ value: t.id, label: t.name }))
    : [{ value: '', label: ctx.t('photos.preview.defaultTarget') }];
  if (!targetOptions.some((o) => o.value === previewChoice.targetId)) previewChoice.targetId = targetOptions[0]?.value ?? '';
  const targetField = field({ name: 'previewTarget', label: ctx.t('photos.preview.target'), as: 'select', options: targetOptions,
    value: previewChoice.targetId, attrs: { 'data-untracked': '' } });
  const fitField = field({ name: 'previewFit', label: ctx.t('photos.preview.fit'), as: 'select', value: previewChoice.fit,
    options: [{ value: 'fill', label: ctx.t('photos.fit.fill') }, { value: 'fit', label: ctx.t('photos.fit.fit') }],
    attrs: { 'data-untracked': '' } });
  const previewImg = h('img', { class: 'photos-preview-img', alt: '', hidden: true });
  const previewState = h('div', { class: 'photos-preview-state', 'aria-live': 'polite' });
  const previewDirty = h('p', { class: 'ui-hint photos-preview-dirty', hidden: true, text: ctx.t('photos.preview.unsaved') });
  let previewUrl = null;
  let previewAbort = null;
  const revoke = () => {
    if (previewUrl) URL.revokeObjectURL(previewUrl);
    previewUrl = null;
  };
  ctx.onCleanup(() => {
    previewAbort?.abort();
    revoke();
  });
  async function refreshPreview() {
    if (!details.open) return;
    previewAbort?.abort();
    previewAbort = new AbortController();
    const signal = previewAbort.signal;
    previewChoice.targetId = targetField.control.value;
    previewChoice.fit = fitField.control.value;
    previewState.replaceChildren(h('p', { class: 'ui-hint', text: ctx.t('photos.preview.loading') }));
    previewImg.setAttribute('aria-busy', 'true');
    try {
      const url = await loadPreview(ctx, photo, previewChoice, signal);
      if (signal.aborted || ctx.signal.aborted) {
        URL.revokeObjectURL(url);
        return;
      }
      revoke();
      previewUrl = url;
      previewImg.src = url;
      const target = targets.find((t) => sameId(t.id, previewChoice.targetId));
      previewImg.alt = ctx.t('photos.preview.alt', { target: target?.name ?? targetOptions[0].label });
      previewImg.hidden = false;
      previewState.replaceChildren();
    } catch (err) {
      if (signal.aborted || err?.name === 'AbortError') return;
      previewImg.hidden = true;
      previewState.replaceChildren(h('p', { class: 'ui-error', role: 'alert' }, icon('exclamation-circle-fill'), h('span', { text: errorText(err) })));
    } finally {
      previewImg.removeAttribute('aria-busy');
    }
  }
  targetField.control.addEventListener('change', refreshPreview);
  fitField.control.addEventListener('change', refreshPreview);
  const details = h('details', { class: 'photos-preview', id: 'photos-preview' },
    h('summary', { class: 'photos-preview-summary' },
      h('span', { class: 'ui-lead is-accent', 'aria-hidden': 'true' }, icon('tablet')),
      h('span', { class: 'photos-preview-title', text: ctx.t('photos.preview.title') }),
      icon('chevron-down', { class: 'photos-preview-chev' })),
    h('div', { class: 'photos-preview-body' },
      h('div', { class: 'photos-preview-fields' }, targetField, fitField), previewDirty, previewState, previewImg,
      h('p', { class: 'ui-hint', text: ctx.t('photos.preview.hint') }),
      targets.length ? null : h('p', { class: 'ui-hint photos-preview-notargets' }, h('span', { text: ctx.t('photos.preview.noTargets') }), ' ',
        h('a', { href: ctx.href('devices'), text: ctx.t('photos.preview.addTarget') }))));
  details.addEventListener('toggle', () => {
    if (details.open) refreshPreview();
  });

  const fields = h('div', { class: 'photos-fields' },
    group({ title: ctx.t('photos.details.title'), children: h('div', { class: 'photos-card' }, caption, h('div', { class: 'photos-two' }, taken, album), tagField, personChips(ctx, persons, photo)) }),
    group({ title: ctx.t('photos.kindle.title'), children: enabledRow, footer: ctx.t('photos.kindle.footer') }),
    group({ children: details }),
    dangerZone({ actions: [{
      label: ctx.t('photos.delete.action'), description: ctx.t('photos.delete.description'),
      // a getter: the dialog names the photo as it is now (after a saved caption change)
      confirm: { get title() {
        return ctx.t('photos.delete.title', { name: nameOf(ctx, photo) });
      }, message: ctx.t('photos.delete.message'), confirmLabel: ctx.t('photos.delete.confirm') },
      run: async () => {
        await ctx.api.request('DELETE', paths.photo(photo.id));
        bar.reset();
        toast(ctx.t('photos.delete.done', { name: nameOf(ctx, photo) }), { kind: 'success' });
        await ctx.go(ctx.href('photos'));
      },
    }] }));
  form.append(picture, fields);
  body.replaceChildren(subtitle, form);

  // ---------------------------------------------------------------- saving
  const conflictBox = h('div', { class: 'photos-conflict', role: 'alert', hidden: true },
    icon('exclamation-triangle-fill'),
    h('span', { text: ctx.t('photos.conflict.text') }),
    button({ label: ctx.t('photos.conflict.reload'), kind: 'secondary', small: true, onClick: () => {
      bar.reset();
      ctx.rerender();
    } }));
  fields.prepend(conflictBox);

  const bar = saveBar({
    form, ctx,
    onSave: async () => {
      conflictBox.hidden = true;
      const values = readForm(form);
      const edit = toServerEdit(photo.version, values, parseFocal(values.focal));
      try {
        photo = await ctx.api.request('PUT', paths.photo(photo.id), { body: edit });
      } catch (err) {
        if (err?.kind === 'conflict' && err.current) {
          // the next "Speichern" overwrites the other change; "Neu laden" shows it
          photo = { ...photo, version: err.current.version };
          conflictBox.hidden = false;
          conflictBox.scrollIntoView({ block: 'nearest' });
          return false;
        }
        throw err;
      }
      // the server normalizes (spaces in the caption, tags in lower case): show what is stored
      caption.control.value = photo.caption;
      tagField.setValue(photo.tags);
      ctx.setTitle(nameOf(ctx, photo));
      subtitle.textContent = subtitleOf(ctx, photo);
      return true;
    },
  });
  const updateDirtyHint = () => {
    previewDirty.hidden = !bar.isDirty();
  };
  form.addEventListener('input', updateDirtyHint);
  form.addEventListener('change', updateDirtyHint);
  bar.element.addEventListener('click', () => setTimeout(updateDirtyHint, 0));

  // ---------------------------------------------------------------- turning (saved at once)
  async function turn(degrees) {
    try {
      // turning shares the server's single photo slot with uploads (which keep running across pages): wait as told
      const updated = await retryWhileBusy(
        () => ctx.api.request('POST', paths.rotate(photo.id), { body: { version: photo.version, degrees } }),
        { signal: ctx.signal });
      // the stored state turned on the server: make it the clean state of the form, keep the user's other edits and
      // turn an unsaved focal point along
      const current = readForm(form);
      restoreForm(form, bar.tracker.snapshot);
      focalInput.value = focalText(updated.focal);
      bar.reset();
      const localFocal = turnFocal(parseFocal(current.focal), degrees);
      restoreForm(form, { ...current, focal: focalText(localFocal) });
      focalInput.dispatchEvent(new Event('input', { bubbles: true }));
      photo = updated;
      img.src = photo.thumbUrl;
      img.width = photo.width;
      img.height = photo.height;
      sizeBox();
      place();
      toast(ctx.t(degrees === 90 ? 'photos.turn.doneRight' : 'photos.turn.doneLeft'), { kind: 'success' });
      if (details.open) refreshPreview();
    } catch (err) {
      if (err?.kind === 'conflict' && err.current) {
        conflictBox.hidden = false;
        return;
      }
      if (err?.name === 'AbortError' || ctx.signal.aborted) return;
      if (err?.code === 'busy') {
        toast(ctx.t('photos.turn.busy'), { kind: 'error' });
        return;
      }
      ctx.handleError(err);
    }
  }
}

