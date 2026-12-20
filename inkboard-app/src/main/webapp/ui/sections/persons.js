// Section "Personen" (persons): the household members and their grayscale markers.
//
//   #/persons       list: marker, name, active switch, reorder (drag, arrow keys, or tap the handle for up/down);
//                   "+" opens the add sheet (name, optional short label; the server picks a free marker)
//   #/persons/<id>  detail: Kindle preview, name, short label, active, marker picker over the fixed set of 33
//                   markers (others' markers disabled), save bar; "Person löschen" explains what happens to the
//                   person's items (usage per module) and lets the admin keep them as shared or delete them
//
// API (inkboard-core PersonResource): GET/POST /api/admin/persons, PUT /api/admin/persons/order,
// GET/PUT/DELETE /api/admin/persons/{id} (?items=shared|delete), GET /api/admin/persons/{id}/usage,
// GET /api/admin/persons/markers, GET /api/admin/persons/markers/suggestion.
import {
  h, icon, uid, group, emptyState, errorState, skeleton, loadInto, openSheet, actionSheet, field, checkbox, toast,
  saveBar, personMarker, applyServerErrors, clearErrors, formAlert, errorText, busy,
} from '../components/index.js';
import { fromServerPerson } from '../../lib/api.js';
import {
  MAX_PERSONS, createBody, defaultShortLabel, localized, nameProblem, serverFieldCodes, shortLabelProblem, sortPersons,
  updateBody, usageTotal, markerKey,
} from './persons/model.js';
import { markerPicker, kindlePreview, markerText } from './persons/markers.js';
import { makeReorderable } from './persons/reorder.js';

const BASE = '/api/admin/persons';
const enc = encodeURIComponent;

export const routes = {
  '': listPage,
  ':id': detailPage,
};

// ------------------------------------------------------------------ shared helpers

/**
 * Shows a failed save inline, translated: the server's validation problems are English sentences per field
 * (`fields: {marker: 'already used by …'}`), mapped to this section's messages by serverFieldCodes().
 */
export function showServerErrors(ctx, form, err, o = {}) {
  clearErrors(form);
  o.onMarker?.(null);
  if (err?.kind === 'limit_reached') {
    formAlert(form, ctx.t('persons.error.limit', { max: MAX_PERSONS }));
    return;
  }
  if (err?.kind !== 'validation') {
    formAlert(form, errorText(err));
    return;
  }
  const codes = serverFieldCodes(err.fields);
  // the marker is a radio group: its error goes under the picker, not into one swatch
  if (codes.marker && o.onMarker) {
    o.onMarker(ctx.t(codes.marker));
    delete codes.marker;
    if (!Object.keys(codes).length) return;
  }
  const keys = [...new Set(Object.values(codes))];
  applyServerErrors(form, { ...err, fields: codes }, { messages: Object.fromEntries(keys.map((k) => [k, k])) });
}

/** A failed save because the chosen marker belongs to another person by now (`fields.marker: 'already used by …'`). */
export const markerTakenError = (err) => err?.kind === 'validation' && serverFieldCodes(err.fields).marker === 'persons.error.markerTaken';

const sessionError = (err) => err?.kind === 'unauthorized' || err?.kind === 'password_change_required';

/** A visually hidden polite live region of the page (announces moves and switches). */
function liveRegion() {
  return h('p', { class: 'visually-hidden', 'aria-live': 'polite', role: 'status' });
}

// ------------------------------------------------------------------ list

async function listPage(ctx) {
  // the number of persons once the list is loaded: at the limit "+" explains it instead of opening the sheet
  let count = null;
  const body = ctx.page({
    title: ctx.t('nav.persons'),
    actions: [{ icon: 'plus-lg', label: ctx.t('persons.add'), onClick: () => addPerson(ctx, count), attrs: { id: 'persons-add' } }],
  });
  const live = liveRegion();
  await loadInto(body, () => ctx.api.request('GET', BASE, { signal: ctx.signal }), (raw) => {
    const persons = sortPersons((raw ?? []).map(fromServerPerson));
    count = persons.length;
    if (!persons.length) {
      body.append(emptyState({
        icon: 'people', title: ctx.t('persons.empty.title'), text: ctx.t('persons.empty.text'),
        action: { label: ctx.t('persons.add'), icon: 'person-plus', onClick: () => addPerson(ctx) },
      }), live);
      return;
    }
    body.append(personList(ctx, persons, live), live);
  }, { signal: ctx.signal, rows: 4 });
}

function personList(ctx, persons, live) {
  const byId = new Map(persons.map((p) => [p.id, p]));
  const hintId = uid('persons-move-hint');
  const ul = h('ul', { class: ['ui-list', 'persons-list'], 'aria-label': ctx.t('persons.list.label') },
    persons.map((p) => personItem(ctx, p, hintId, live)));
  let order = persons.map((p) => p.id);
  let saving = Promise.resolve();

  const announce = (id) => {
    const ids = ctrl.ids();
    live.textContent = ctx.t('persons.move.position', { name: byId.get(id)?.name ?? '', pos: ids.indexOf(id) + 1, count: ids.length });
  };
  const ctrl = makeReorderable({
    list: ul,
    handle: '.persons-grip',
    onMove: (ids, id) => {
      announce(id);
      const previous = order;
      order = ids;
      // one request at a time, in order: the last one wins on the server as on the screen
      saving = saving.then(() => ctx.api.request('PUT', `${BASE}/order`, { body: { personIds: ids } })).then(() => {
        ctx.data.invalidate('persons');
      }).catch((err) => {
        if (sessionError(err)) return;
        order = previous;
        toast(`${ctx.t('persons.move.failed')} ${errorText(err)}`, { kind: 'error' });
        ctx.rerender();
      });
    },
    onTap: (li) => {
      const id = li.dataset.id;
      const index = ctrl.ids().indexOf(id);
      const last = ctrl.ids().length - 1;
      const name = byId.get(id)?.name ?? '';
      const focusGrip = () => ul.querySelector(`li[data-id="${CSS.escape(id)}"] .persons-grip`)?.focus();
      const act = (to) => () => {
        ctrl.move(id, to);
        setTimeout(focusGrip, 0);
      };
      actionSheet({
        title: ctx.t('persons.move.title', { name }),
        actions: [
          index > 0 && { label: ctx.t('persons.move.up'), icon: 'arrow-up', run: act(index - 1) },
          index < last && { label: ctx.t('persons.move.down'), icon: 'arrow-down', run: act(index + 1) },
          index > 1 && { label: ctx.t('persons.move.first'), icon: 'chevron-up', run: act(0) },
          index < last - 1 && { label: ctx.t('persons.move.last'), icon: 'chevron-down', run: act(last) },
        ].filter(Boolean),
      });
    },
  });
  ctx.onCleanup(() => ctrl.destroy());
  return group({
    title: ctx.t('persons.list.title'),
    class: 'persons-group',
    footer: [h('span', { id: hintId, text: ctx.t('persons.list.foot') }),
      atLimit(persons.length) && h('span', { class: 'persons-limit', role: 'note', text: ` ${ctx.t('persons.error.limit', { max: MAX_PERSONS })}` })].filter(Boolean),
    children: ul,
  });
}

function personItem(ctx, p, hintId, live) {
  const sub = h('span', { class: 'persons-sub', text: markerText(p.marker) });
  const badge = h('span', { class: ['ui-badge', 'persons-badge'], text: ctx.t('persons.inactive'), hidden: p.active });
  const sw = h('input', {
    type: 'checkbox', role: 'switch', class: 'ui-switch', checked: p.active,
  });
  const item = h('li', { class: ['persons-item', !p.active && 'is-inactive'], dataset: { id: p.id } },
    h('button', {
      type: 'button', class: 'persons-grip', 'aria-label': ctx.t('persons.move.handle', { name: p.name }), 'aria-describedby': hintId,
    }, icon('grip-vertical')),
    h('a', { class: 'persons-link', href: ctx.href('persons', p.id) },
      personMarker(p, { size: 'md' }),
      h('span', { class: 'persons-main' },
        h('span', { class: 'persons-name' }, h('span', { text: p.name }), ' ', badge),
        sub),
      icon('chevron-right', { class: 'persons-chev' })),
    h('label', { class: 'ui-checkrow persons-active' },
      h('span', { class: 'visually-hidden', text: ctx.t('persons.active.of', { name: p.name }) }), sw));
  sw.addEventListener('change', async () => {
    const active = sw.checked;
    sw.disabled = true;
    try {
      const saved = fromServerPerson(await ctx.api.request('PUT', `${BASE}/${enc(p.id)}`, { body: { active } }));
      p.active = saved.active;
      ctx.data.invalidate('persons');
      live.textContent = ctx.t(saved.active ? 'persons.active.on' : 'persons.active.off', { name: p.name });
    } catch (err) {
      sw.checked = !active;
      ctx.handleError(err);
    } finally {
      sw.disabled = false;
      badge.hidden = p.active;
      item.classList.toggle('is-inactive', !p.active);
    }
  });
  return item;
}

// ------------------------------------------------------------------ add

/** True when no further person can be added (PersonService.MAX_PERSONS). */
export const atLimit = (count) => count != null && count >= MAX_PERSONS;

/**
 * The add sheet. `count` is the number of listed persons (null: unknown); at the limit a hint replaces the sheet, so
 * the admin does not fill in a form the server must refuse. A 409 limit_reached from the suggestion (a person added
 * in another tab meanwhile) ends the same way. The marker set (33) is larger than the limit (30), so the server always
 * has a free marker to suggest.
 */
async function addPerson(ctx, count = null) {
  const limitReached = () => toast(ctx.t('persons.error.limit', { max: MAX_PERSONS }), { kind: 'info' });
  if (atLimit(count)) {
    limitReached();
    return;
  }
  let suggestion;
  try {
    suggestion = await ctx.api.request('GET', `${BASE}/markers/suggestion`);
  } catch (err) {
    if (err?.kind === 'limit_reached') limitReached();
    else ctx.handleError(err);
    return;
  }
  if (!ctx.current()) return;
  const preview = h('span', { class: 'persons-add-marker' });
  let nameField;
  let labelField;
  const redraw = () => {
    const name = nameField.control.value;
    const label = labelField.control.value.trim() || defaultShortLabel(name);
    preview.replaceChildren(personMarker({ shortLabel: label, marker: suggestion }, { size: 'lg' }));
  };
  const created = await openSheet({
    title: ctx.t('persons.add.title'),
    class: 'persons-sheet',
    submitLabel: ctx.t('persons.add.submit'),
    content: () => {
      nameField = field({
        name: 'name', label: ctx.t('persons.name'), required: true,
        attrs: { autocomplete: 'off', autocapitalize: 'words', autofocus: true, enterkeyhint: 'next' },
        validate: (v) => (nameProblem(v) === 'tooLong' ? ctx.t('persons.error.nameLong') : null),
      });
      labelField = field({
        name: 'shortLabel', label: ctx.t('persons.shortLabel'),
        hint: ctx.t('persons.add.labelHint', { example: 'AN' }),
        attrs: { autocomplete: 'off', autocapitalize: 'characters', spellcheck: 'false', enterkeyhint: 'done' },
        validate: (v) => (shortLabelProblem(v) === 'tooLong' ? ctx.t('persons.error.shortLabelLong') : null),
      });
      nameField.control.addEventListener('input', redraw);
      labelField.control.addEventListener('input', redraw);
      redraw();
      return [nameField, labelField,
        h('div', { class: 'persons-add-auto' }, preview,
          h('p', { class: 'persons-add-auto-text' }, h('span', { text: ctx.t('persons.add.markerAuto') }),
            h('span', { class: 'persons-muted', text: markerText(suggestion) })))];
    },
    onSubmit: async (form, { dialog }) => {
      try {
        return fromServerPerson(await ctx.api.request('POST', BASE, { body: createBody({ name: nameField.control.value, shortLabel: labelField.control.value }) }));
      } catch (err) {
        if (sessionError(err)) throw err;
        showServerErrors(ctx, form, err);
        dialog.dataset.dirty = '';
        return false;
      }
    },
  });
  if (!created) return;
  ctx.data.invalidate('persons');
  const live = ctx.current();
  if (!live) return;
  toast(ctx.t('persons.add.created', { name: created.name }), {
    kind: 'success',
    action: { label: ctx.t('persons.add.changeMarker'), run: () => live.current()?.go(ctx.href('persons', created.id)) },
  });
  live.rerender();
}

// ------------------------------------------------------------------ detail

async function detailPage(ctx) {
  const id = ctx.params.id;
  const body = ctx.page({ title: ctx.t('nav.persons'), large: true });
  body.replaceChildren(skeleton({ rows: 5 }));
  let person;
  let markers;
  let persons;
  try {
    [person, markers, persons] = await Promise.all([
      ctx.api.request('GET', `${BASE}/${enc(id)}`, { signal: ctx.signal }).then(fromServerPerson),
      ctx.api.request('GET', `${BASE}/markers`, { signal: ctx.signal }),
      ctx.api.request('GET', BASE, { signal: ctx.signal }).then((list) => list.map(fromServerPerson)),
    ]);
  } catch (err) {
    if (ctx.signal.aborted || err?.name === 'AbortError') return;
    if (sessionError(err)) return;
    if (err?.kind === 'not_found') {
      body.replaceChildren(emptyState({
        icon: 'person', title: ctx.t('common.notFound.title'), text: ctx.t('persons.detail.notFound'),
        action: { label: ctx.t('persons.detail.back'), href: ctx.href('persons') },
      }));
      return;
    }
    if (!err?.kind) console.error(err);
    body.replaceChildren(errorState({ error: err, onRetry: () => ctx.rerender() }));
    return;
  }
  if (ctx.signal.aborted) return;
  ctx.setTitle(person.name);
  body.replaceChildren();

  const shown = { name: person.name, shortLabel: person.shortLabel, marker: { ...person.marker } };
  const preview = kindlePreview(shown);
  const nameField = field({
    name: 'name', label: ctx.t('persons.name'), required: true, value: person.name,
    attrs: { autocomplete: 'off', autocapitalize: 'words' },
    validate: (v) => (nameProblem(v) === 'tooLong' ? ctx.t('persons.error.nameLong') : null),
  });
  const labelField = field({
    name: 'shortLabel', label: ctx.t('persons.shortLabel'), required: true, value: person.shortLabel,
    hint: ctx.t('persons.shortLabel.hint'),
    attrs: { autocomplete: 'off', autocapitalize: 'characters', spellcheck: 'false' },
    validate: (v) => (shortLabelProblem(v, { required: true }) === 'tooLong' ? ctx.t('persons.error.shortLabelLong') : null),
  });
  const active = checkbox({ name: 'active', label: ctx.t('persons.active'), checked: person.active, switch: true, hint: ctx.t('persons.active.hint') });
  const picker = markerPicker({
    markers, person, persons,
    onChange: (marker) => preview.update({ marker }),
  });
  nameField.control.addEventListener('input', () => preview.update({ name: nameField.control.value.trim() || person.name }));
  labelField.control.addEventListener('input', () => {
    const label = [...labelField.control.value.trim()].slice(0, 3).join('');
    picker.setLabel(label);
    preview.update({ shortLabel: label });
  });

  const markerError = h('p', { class: 'ui-error persons-marker-error', role: 'alert', hidden: true });
  const showMarkerError = (text) => {
    markerError.replaceChildren(...(text ? [icon('exclamation-circle-fill'), h('span', { text })] : []));
    markerError.hidden = !text;
    if (text) markerError.scrollIntoView({ block: 'nearest' });
  };
  picker.addEventListener('change', () => showMarkerError(null));
  // another tab (or device) took the chosen marker meanwhile: redraw the picker from the server's current state, so
  // the marker shows as taken and cannot be picked again; the error under the picker stays
  const refreshMarkers = async () => {
    try {
      const [fresh, all] = await Promise.all([
        ctx.api.request('GET', `${BASE}/markers`, { signal: ctx.signal }),
        ctx.api.request('GET', BASE, { signal: ctx.signal }).then((list) => list.map(fromServerPerson)),
      ]);
      if (ctx.signal.aborted) return;
      const chosen = picker.refresh(fresh, all);
      if (chosen) preview.update({ marker: chosen });
    } catch (err) {
      if (!ctx.signal.aborted && !sessionError(err) && err?.name !== 'AbortError') console.warn('persons: marker refresh failed', err);
    }
  };
  const form = h('form', { class: 'persons-form', novalidate: true },
    group({ title: ctx.t('persons.detail.details'), class: 'persons-fields', children: h('div', { class: 'persons-card' }, nameField, labelField, active) }),
    group({ title: ctx.t('persons.marker.title'), class: 'persons-markers', footer: ctx.t('persons.marker.foot'), children: h('div', { class: 'persons-card' }, markerError, picker) }));

  const bar = saveBar({
    form, ctx,
    onSave: async () => {
      const values = { name: nameField.control.value, shortLabel: labelField.control.value, active: active.control.checked, marker: markerKey(picker.value()) };
      try {
        const saved = fromServerPerson(await ctx.api.request('PUT', `${BASE}/${enc(person.id)}`, { body: updateBody(values) }));
        Object.assign(person, saved);
        nameField.control.value = saved.name;
        labelField.control.value = saved.shortLabel;
        ctx.data.invalidate('persons');
        ctx.setTitle(saved.name);
        preview.update({ name: saved.name, shortLabel: saved.shortLabel, marker: saved.marker });
        return true;
      } catch (err) {
        if (sessionError(err)) return false;
        showServerErrors(ctx, form, err, { onMarker: showMarkerError });
        if (markerTakenError(err)) await refreshMarkers();
        return false;
      }
    },
    onDiscard: () => {
      showMarkerError(null);
      picker.setLabel(person.shortLabel);
      preview.update({ name: person.name, shortLabel: person.shortLabel, marker: picker.value() ?? person.marker });
    },
  });

  const deleteBtn = h('button', { type: 'button', class: 'ui-row is-danger-row', id: 'persons-delete' },
    h('span', { class: 'ui-lead is-red', 'aria-hidden': 'true' }, icon('trash3')),
    h('span', { class: 'ui-row-main' }, h('span', { class: 'ui-row-title', text: ctx.t('persons.delete.action') }),
      h('span', { class: 'ui-row-sub', text: ctx.t('persons.delete.description') })));
  deleteBtn.addEventListener('click', () => busy(deleteBtn, () => deletePerson(ctx, person, bar)));
  const danger = h('section', { class: 'ui-group ui-danger-zone', 'aria-label': ctx.t('common.danger.title') },
    h('div', { class: 'ui-group-head' }, h('h2', { text: ctx.t('common.danger.title') })),
    h('ul', { class: 'ui-list' }, h('li', {}, deleteBtn)));

  body.append(preview, form, danger);
  bar.reset();
}

/**
 * Makes sure no single key deletes the person: the first focus goes to "Abbrechen" (openSheet focuses [autofocus]
 * first, like confirmDialog), and Enter on a radio of the sheet does not submit it (browsers submit a form
 * implicitly on Enter in a radio). Only "Löschen" itself (click, Enter/Space on the button) deletes.
 */
export function guardDeleteSheet(dialog, form) {
  const cancel = dialog.querySelector('.ui-sheet-foot [data-cancel]');
  if (cancel) cancel.autofocus = true;
  form.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && e.target instanceof HTMLInputElement && e.target.type === 'radio') e.preventDefault();
  });
}

async function deletePerson(ctx, person, bar) {
  let usage;
  try {
    usage = (await ctx.api.request('GET', `${BASE}/${enc(person.id)}/usage`))?.usage ?? [];
  } catch (err) {
    ctx.handleError(err);
    return;
  }
  if (!ctx.current()) return;
  const name = person.name;
  const total = usageTotal(usage);
  const ok = await openSheet({
    title: ctx.t('persons.delete.title', { name }),
    class: 'persons-sheet persons-delete',
    submitLabel: ctx.t('persons.delete.submit'),
    onOpen: (dialog, form) => {
      dialog.querySelector('button[type="submit"]')?.classList.replace('is-primary', 'is-danger');
      guardDeleteSheet(dialog, form);
    },
    content: () => {
      const parts = [h('p', { text: ctx.t('persons.delete.intro', { name }) })];
      if (!total) {
        parts.push(h('p', { class: 'persons-muted', text: ctx.t('persons.delete.none', { name }) }));
        return parts;
      }
      const lang = ctx.lang;
      parts.push(
        h('h3', { class: 'persons-delete-head', text: ctx.t('persons.delete.usage', { name }) }),
        h('ul', { class: 'persons-usage' }, usage.filter((u) => Number(u.count) > 0).map((u) => h('li', {},
          h('span', { class: 'persons-usage-what', text: ctx.t('persons.delete.usageRow', { count: ctx.fmt.number(Number(u.count)), what: localized(u.what, lang) }) }),
          h('span', { class: 'persons-muted', text: localized(u.whenDeleted, lang) })))));
      const legendId = uid('persons-items');
      const option = (value, label, hint, checked) => {
        const oid = uid('persons-items');
        return h('div', { class: 'persons-option' },
          h('label', { class: 'ui-checkrow', for: oid },
            h('input', { type: 'radio', class: 'ui-check', id: oid, name: 'items', value, checked, 'aria-describedby': `${oid}-hint` }),
            h('span', { class: 'persons-option-text' }, h('span', { class: 'persons-option-label', text: label }),
              h('span', { class: 'persons-muted', id: `${oid}-hint`, text: hint }))));
      };
      parts.push(h('fieldset', { class: 'persons-choice', 'aria-labelledby': legendId },
        h('legend', { id: legendId, class: 'persons-delete-head', text: ctx.t('persons.delete.choice') }),
        option('shared', ctx.t('persons.delete.shared'), ctx.t('persons.delete.sharedHint'), true),
        option('delete', ctx.t('persons.delete.items'), ctx.t('persons.delete.itemsHint', { name }), false)));
      return parts;
    },
    onSubmit: async (form) => {
      const items = form.querySelector('input[name="items"]:checked')?.value ?? 'shared';
      try {
        await ctx.api.request('DELETE', `${BASE}/${enc(person.id)}`, { query: { items } });
      } catch (err) {
        if (err?.kind === 'not_found') return true; // already gone: same outcome
        throw err;
      }
      return true;
    },
  });
  if (!ok) return;
  ctx.data.invalidate('persons');
  bar.reset();
  toast(ctx.t('persons.delete.done', { name }), { kind: 'success' });
  ctx.back(ctx.href('persons'));
}
