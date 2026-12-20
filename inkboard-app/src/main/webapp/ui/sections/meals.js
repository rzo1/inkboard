// Section "Essensplan" (meals): quick entry of the week's meals (AUDIT S5) and the management of the meal slots
// (Frühstück, Mittagessen, …; moved here from the old page's collapsed "Mahlzeiten verwalten").
//
//   #/meals                 the current week, opened scrolled to today
//   #/meals?week=2026-W50   another week (‹ › in the sticky week bar, swipe, "Heute")
//   #/meals/slots           Mahlzeiten verwalten: add, rename (DE/EN), reorder, activate/deactivate, delete
//
// A slot row opens the meal sheet: the text field has the focus, suggestion chips from past meals, a collapsed note,
// Speichern (also Enter), "Nächster freier Platz →" (saves and opens the next empty slot), "Eintrag löschen" (with
// undo). The "⋯" menu has "Vorwoche übernehmen" (fill only empty slots, or overwrite after seeing what is replaced)
// and "Mahlzeiten verwalten". API: inkboard-module-mealplan MealPlanResource (/api/admin/mealplan/...).

import {
  h, icon, group, emptyState, loadInto, openSheet, confirmDialog, actionSheet, toast, field, checkbox,
  validateForm, applyServerErrors, formAlert, setFieldError, formatDate, errorText, latestOnly,
} from '../components/index.js';
import * as M from './meals/model.js';

const BASE = '/api/admin/mealplan';
const enc = encodeURIComponent;

/** The week-bar button that gets the focus after a week switch ('prev' | 'next' | 'today'), so keyboard users can
 *  page through the weeks without tabbing back to the bar each time. */
let pendingFocus = null;

export const routes = {
  '': weekPage,
  slots: slotsPage,
};

// ------------------------------------------------------------------ week page

/** Loads a week ('current' or an id) in the household's zone (for "today"); an unknown zone falls back to the server's. */
async function loadWeek(ctx, week) {
  const path = `${BASE}/weeks/${week ? enc(week) : 'current'}`;
  try {
    return await ctx.api.request('GET', path, { query: { zone: ctx.timeZone }, signal: ctx.signal });
  } catch (err) {
    if (err?.kind === 'validation' && err.fields && err.fields.zone) return ctx.api.request('GET', path, { signal: ctx.signal });
    throw err;
  }
}

function weekHash(ctx, week) {
  return week ? `${ctx.href('meals')}?week=${enc(week)}` : ctx.href('meals');
}

async function weekPage(ctx) {
  const requested = M.parseWeek(ctx.query.get('week'));
  const t = ctx.t;
  const store = { week: null };
  const body = ctx.page({
    title: t('nav.meals'),
    actions: [{ icon: 'three-dots', label: t('meals.menu.label'), onClick: () => openMenu(ctx, store), attrs: { id: 'meals-more' } }],
  });
  const days = h('div', { class: 'meals-days' });

  /** True while this render is the page on screen (a sheet may outlive a refresh or the page). */
  const live = () => ctx.current() === ctx;
  store.redraw = () => {
    if (live()) drawDays(ctx, store, days);
  };
  /** Fetches the shown week again (after a copy, a conflict) and redraws it in place (keeps the scroll position). */
  store.reload = async () => {
    if (!live()) {
      await ctx.current()?.rerender();
      return;
    }
    store.week = await loadWeek(ctx, store.week.week);
    store.redraw();
  };
  store.focusRow = (date, slotId) => {
    const view = ctx.current()?.view;
    view?.querySelector(`.meals-slot[data-date="${CSS.escape(date)}"][data-slot="${CSS.escape(slotId)}"]`)?.focus({ preventScroll: false });
  };

  await loadInto(body, () => loadWeek(ctx, requested), (week) => {
    store.week = week;
    body.append(weekBar(ctx, week), days);
    drawDays(ctx, store, days);
    attachSwipe(days, (direction) => {
      const target = direction < 0 ? week.next : week.previous;
      if (target) ctx.go(weekHash(ctx, target === M.isoWeekOf(week.today) ? null : target));
    });
  }, { signal: ctx.signal, rows: 6 });

  // app.js scrolls to the top once the handler is done: scroll to today (or focus the week button) after that
  const onRendered = () => {
    const focus = pendingFocus;
    pendingFocus = null;
    const week = store.week;
    if (!week) return;
    if (focus) {
      ctx.view.querySelector(`[data-week-nav="${focus}"]:not([disabled])`)?.focus({ preventScroll: true });
      return;
    }
    if (M.isoWeekOf(week.today) === week.week) {
      ctx.view.querySelector(`#meals-day-${CSS.escape(week.today)}`)?.scrollIntoView({ block: 'start' });
    }
  };
  ctx.view.addEventListener('ui-rendered', onRendered, { once: true });
  ctx.onCleanup(() => ctx.view.removeEventListener('ui-rendered', onRendered));
}

function weekBar(ctx, week) {
  const t = ctx.t;
  const isCurrent = M.isoWeekOf(week.today) === week.week;
  const sameYear = String(week.year) === week.today.slice(0, 4);
  const opts = { day: 'numeric', month: 'short', ...(sameYear ? {} : { year: 'numeric' }) };
  const range = t('meals.week.range', {
    from: formatDate(week.monday, { lang: ctx.lang, options: opts }),
    to: formatDate(week.sunday, { lang: ctx.lang, options: opts }),
  });
  const nav = (which, target, iconName, label) => h('button', {
    type: 'button', class: 'ui-btn is-secondary is-icon meals-weeknav', disabled: !target, 'aria-label': label, title: label,
    dataset: { weekNav: which },
    on: { click: () => {
      pendingFocus = which;
      ctx.go(weekHash(ctx, target === M.isoWeekOf(week.today) ? null : target));
    } },
  }, icon(iconName));
  return h('div', { class: 'meals-weekbar', role: 'group', 'aria-label': t('meals.week.nav') },
    nav('prev', week.previous, 'chevron-left', t('meals.week.prev')),
    h('div', { class: 'meals-weeklabel', 'aria-live': 'polite' },
      h('strong', { text: t('meals.week.label', { n: week.number }) }),
      h('span', { text: range })),
    isCurrent ? null : h('button', {
      type: 'button', class: 'ui-btn is-secondary meals-weektoday', dataset: { weekNav: 'today' },
      on: { click: () => ctx.go(weekHash(ctx, null)) },
    }, h('span', { text: t('meals.week.today') })),
    nav('next', week.next, 'chevron-right', t('meals.week.next')));
}

function drawDays(ctx, store, container) {
  const t = ctx.t;
  const week = store.week;
  const slots = M.visibleSlots(week);
  if (!week.slots.some((s) => s.active) && !slots.length) {
    container.replaceChildren(emptyState({
      icon: 'cup-hot', title: t('meals.noSlots.title'), text: t('meals.noSlots.text'),
      action: { label: t('meals.menu.slots'), href: ctx.href('meals', 'slots'), icon: 'sliders' },
    }));
    return;
  }
  container.replaceChildren(...week.days.map((day) => {
    const isToday = day.date === week.today;
    const headId = `meals-dh-${day.date}`;
    const dayLabel = ctx.fmt.date(day.date, 'dayLong');
    const rows = slots.map((slot) => slotRow(ctx, store, day, slot, dayLabel)).filter(Boolean);
    return h('section', {
      class: ['meals-day', isToday && 'is-today'], id: `meals-day-${day.date}`, 'aria-labelledby': headId,
      'aria-current': isToday ? 'date' : undefined,
    },
    h('h2', { class: 'meals-dayhead', id: headId },
      h('span', { text: dayLabel }),
      isToday ? h('span', { class: 'meals-todaybadge', text: t('meals.today') }) : null),
    h('ul', { class: 'ui-list meals-list' }, rows.map((r) => h('li', {}, r))));
  }));
}

function slotRow(ctx, store, day, slot, dayLabel) {
  const t = ctx.t;
  const entry = day.entries?.[slot.id] ?? null;
  if (!slot.active && !entry) return null;
  const name = M.slotName(slot, ctx.lang);
  return h('button', {
    type: 'button', class: ['ui-row', 'meals-slot', !entry && 'is-empty'], dataset: { date: day.date, slot: slot.id },
    on: { click: () => openCell(ctx, store, day.date, slot.id) },
  },
  h('span', { class: 'visually-hidden', text: `${dayLabel}, ` }),
  h('span', { class: 'meals-slotname' }, name, slot.active ? null : h('span', { class: 'meals-inactive', text: t('meals.inactive') })),
  h('span', { class: 'meals-slotmain' }, entry
    ? [h('span', { class: 'meals-slottext', text: entry.text }), entry.notes ? h('span', { class: 'meals-slotnote', text: entry.notes }) : null]
    : h('span', { class: 'meals-slotadd' }, icon('plus-lg'), h('span', { text: t('meals.add') }))),
  icon('chevron-right', { class: 'ui-chev' }));
}

/** Opens the sheet of a cell; continues with the next free slot when asked; focuses the cell's row at the end. */
async function openCell(ctx, store, date, slotId) {
  let cell = { date, slotId };
  let last = cell;
  while (cell) {
    last = cell;
    const result = await openMealSheet(ctx, store, cell);
    cell = result && result.next ? result.next : null;
  }
  store.focusRow(last.date, last.slotId);
}

/**
 * The meal sheet of one cell. Resolves with {saved}, {deleted}, {next: {date, slotId}} or null (cancelled).
 */
function openMealSheet(ctx, store, { date, slotId }) {
  const t = ctx.t;
  const week = store.week;
  const slot = week.slots.find((s) => s.id === slotId);
  if (!slot) return Promise.resolve(null);
  const slotLabel = M.slotName(slot, ctx.lang);
  const title = `${ctx.fmt.date(date, 'dayShort')} · ${slotLabel}`;
  const path = `${BASE}/entries/${enc(date)}/${enc(slotId)}`;
  let current = M.entryAt(week, date, slotId);
  const original = current ? { ...current } : null;

  if (!slot.active) return openInactiveSheet(ctx, store, { date, slotId, title, path, slotLabel, entry: current });

  const closing = new AbortController();
  let force = false; // after a conflict the user chose "Überschreiben"
  let busy = false;

  const text = field({
    name: 'text', label: t('meals.sheet.what'), required: true, value: current?.text ?? '',
    attrs: { autocomplete: 'off', autocapitalize: 'sentences', enterkeyhint: 'done', autofocus: true, maxlength: M.inputMaxLength(M.MAX_TEXT) },
    validate: (v) => {
      if (!M.normalizeText(v)) return t('meals.error.textRequired');
      return M.codePoints(M.normalizeText(v)) > M.MAX_TEXT ? t('meals.error.textTooLong', { max: M.MAX_TEXT }) : null;
    },
  });
  const noteDetails = h('details', { class: 'meals-note', open: !!current?.notes });
  const notes = field({
    name: 'notes', label: t('meals.sheet.note'), as: 'textarea', value: current?.notes ?? '', hint: t('meals.sheet.noteHint'),
    attrs: { rows: 2, maxlength: M.inputMaxLength(M.MAX_NOTES) },
    validate: (v) => {
      if (M.codePoints(String(v).trim()) <= M.MAX_NOTES) return null;
      noteDetails.open = true;
      return t('meals.error.notesTooLong', { max: M.MAX_NOTES });
    },
  });
  noteDetails.append(h('summary', {}, icon('card-text'), h('span', { text: t(current?.notes ? 'meals.sheet.note' : 'meals.sheet.noteAdd') })), notes);

  const suggestHead = h('span', { class: 'meals-suggesthead', id: `meals-sugg-${date}-${slotId}`, text: t('meals.sheet.recent') });
  const chips = h('div', { class: 'ui-chips meals-chips', role: 'group', 'aria-labelledby': suggestHead.id });
  const suggest = h('div', { class: 'meals-suggest', hidden: true }, suggestHead, chips);
  const conflictBox = h('div', { class: 'meals-conflict', role: 'alert', hidden: true });

  const showSuggestions = (list, typed) => {
    const texts = M.suggestionTexts(list, text.control.value, 8);
    suggestHead.textContent = t(typed ? 'meals.sheet.matching' : 'meals.sheet.recent');
    chips.replaceChildren(...texts.map((s) => h('button', {
      type: 'button', class: 'ui-chip is-action meals-chip', dataset: { suggestion: s },
      on: { click: () => {
        text.control.value = s;
        text.control.dispatchEvent(new Event('input', { bubbles: true }));
        text.control.focus();
      } },
    }, h('span', { text: s }))));
    suggest.hidden = texts.length === 0;
  };
  // only the answer to the latest query may show its chips (a slow answer for 'Sup' must not replace 'Suppe mit')
  const suggestions = latestOnly((q) => ctx.api.request('GET', `${BASE}/suggestions`, { query: { q, limit: 12 }, signal: closing.signal }));
  const fetchSuggestions = async () => {
    const q = M.normalizeText(text.control.value);
    try {
      const r = await suggestions(q);
      if (!r.stale && !closing.signal.aborted) showSuggestions(r.value, q.length > 0);
    } catch {
      // autocomplete is optional: no chips on any error
    }
  };
  const debounced = M.debounce(fetchSuggestions, 250);
  text.control.addEventListener('input', () => {
    if (force) resetConflict();
    debounced();
  });

  function resetConflict() {
    force = false;
    conflictBox.hidden = true;
    conflictBox.replaceChildren();
  }

  /** Saves the form; false (sheet stays open) on a conflict; throws API errors. */
  async function persist(form, dialog) {
    const draft = M.entryDraft(text.control.value, notes.control.value);
    if (!draft.ok) {
      setFieldError(form.elements[draft.field], t(draft.error, { max: draft.field === 'text' ? M.MAX_TEXT : M.MAX_NOTES }));
      return false;
    }
    if (!force && current && !M.draftChanged(current, draft.body)) return { unchanged: true };
    let saved;
    try {
      saved = await ctx.api.request('PUT', path, { body: draft.body, query: !current && !force ? { createOnly: 'true' } : undefined });
    } catch (err) {
      if (err?.kind === 'conflict' && err.current && typeof err.current.text === 'string') {
        // another phone filled the slot meanwhile: show it, offer overwrite / keep
        current = err.current;
        M.putEntry(store.week, date, slotId, current);
        store.redraw();
        showConflict(form, dialog, err.current);
        dialog.dataset.dirty = '';
        return false;
      }
      if (err?.kind === 'validation' && err.fields && err.fields.slotId) {
        formAlert(form, t(err.fields.slotId === 'inactive' ? 'meals.error.slotInactive' : 'meals.error.slotUnknown'));
        dialog.dataset.dirty = '';
        return false;
      }
      throw err;
    }
    current = saved;
    M.putEntry(store.week, date, slotId, saved);
    store.redraw();
    toast(t('common.saved'), { kind: 'success' });
    return { saved };
  }

  function showConflict(form, dialog, theirs) {
    force = false;
    conflictBox.hidden = false;
    conflictBox.replaceChildren(
      h('p', { text: t('meals.sheet.conflict', { text: theirs.text }) }),
      h('div', { class: 'meals-conflict-actions' },
        h('button', { type: 'button', class: 'ui-btn is-primary', on: { click: () => {
          force = true;
          form.requestSubmit();
        } } }, h('span', { text: t('meals.sheet.overwrite') })),
        h('button', { type: 'button', class: 'ui-btn is-secondary', on: { click: () => {
          delete dialog.dataset.dirty;
          dialog.close();
        } } }, h('span', { text: t('meals.sheet.keep') }))));
  }

  const extraActions = [];
  if (original) {
    extraActions.push({
      label: t('meals.sheet.delete'), kind: 'danger-plain', icon: 'trash3',
      run: async ({ form }) => {
        if (busy) return false;
        busy = true;
        try {
          await deleteEntry(ctx, store, { date, slotId, path, entry: current ?? original });
          return { deleted: true };
        } catch (err) {
          formAlert(form, errorTextOf(ctx, err));
          return false;
        } finally {
          busy = false;
        }
      },
    });
  }
  if (M.nextFreeSlot(week, date, slotId)) {
    extraActions.push({
      label: t('meals.sheet.next'), kind: 'secondary',
      run: async ({ form, dialog }) => {
        if (busy || !validateForm(form)) return false;
        busy = true;
        try {
          const r = await persist(form, dialog);
          if (r === false) return false;
          const next = M.nextFreeSlot(store.week, date, slotId);
          return next ? { next } : r;
        } catch (err) {
          if (err?.kind) applyServerErrors(form, err);
          else formAlert(form, errorTextOf(ctx, err));
          return false;
        } finally {
          busy = false;
        }
      },
    });
  }

  const promise = openSheet({
    title,
    class: 'meals-sheet',
    content: [text, suggest, conflictBox, noteDetails],
    extraActions,
    onSubmit: async (form, { dialog }) => {
      if (busy) return false;
      busy = true;
      try {
        return await persist(form, dialog);
      } finally {
        busy = false;
      }
    },
  });
  fetchSuggestions();
  return promise.finally(() => {
    closing.abort();
    debounced.cancel();
  });
}

/** An entry of a deactivated slot: it can be read and deleted, not changed (the server refuses new text). */
function openInactiveSheet(ctx, store, { date, slotId, title, path, slotLabel, entry }) {
  const t = ctx.t;
  return openSheet({
    title,
    class: 'meals-sheet',
    content: [
      h('p', { class: 'meals-inactive-text', text: entry?.text ?? '' }),
      entry?.notes ? h('p', { class: 'meals-inactive-note', text: entry.notes }) : null,
      h('p', { class: 'meals-hint', text: t('meals.sheet.inactive', { slot: slotLabel }) }),
      h('a', { class: 'meals-link', href: ctx.href('meals', 'slots'), text: t('meals.menu.slots') }),
    ],
    extraActions: entry ? [{
      label: t('meals.sheet.delete'), kind: 'danger-plain', icon: 'trash3',
      run: async ({ form }) => {
        try {
          await deleteEntry(ctx, store, { date, slotId, path, entry });
          return { deleted: true };
        } catch (err) {
          formAlert(form, errorTextOf(ctx, err));
          return false;
        }
      },
    }] : [],
  });
}

/** Deletes an entry (404 = already gone) and offers undo (create-only: never replaces what was saved meanwhile). */
async function deleteEntry(ctx, store, { date, slotId, path, entry }) {
  const t = ctx.t;
  try {
    await ctx.api.request('DELETE', path);
  } catch (err) {
    if (err?.kind !== 'not_found') throw err;
  }
  M.putEntry(store.week, date, slotId, null);
  store.redraw();
  const restore = { text: entry.text, notes: entry.notes ?? null };
  toast(t('meals.deleted', { text: entry.text }), {
    undo: true,
    onUndo: async () => {
      try {
        const saved = await ctx.api.request('PUT', path, { body: restore, query: { createOnly: 'true' } });
        if (store.week && store.week.days.some((d) => d.date === date)) {
          M.putEntry(store.week, date, slotId, saved);
          store.redraw();
        }
      } catch (err) {
        if (err?.kind === 'conflict') {
          toast(t('meals.undo.conflict'), { kind: 'error' });
          await store.reload().catch(() => {});
        } else ctx.handleError(err);
      }
    },
  });
}

function errorTextOf(ctx, err) {
  if (!err?.kind) console.error(err);
  return errorText(err);
}

/** The "⋯" menu of the week. */
function openMenu(ctx, store) {
  const t = ctx.t;
  const week = store.week;
  const actions = [];
  if (week && week.previous) actions.push({ label: t('meals.menu.copy'), icon: 'copy', run: () => copyLastWeek(ctx, store) });
  actions.push({ label: t('meals.menu.slots'), icon: 'sliders', run: () => ctx.go(ctx.href('meals', 'slots')) });
  return actionSheet({ title: t('meals.menu.label'), actions });
}

/**
 * "Vorwoche übernehmen": fill only empty slots (skip-existing), or overwrite. Overwriting first asks the server with
 * policy "fail": without conflicts the copy is done, with conflicts the sheet lists them and the second Submit
 * overwrites exactly those.
 */
async function copyLastWeek(ctx, store) {
  const t = ctx.t;
  const week = store.week;
  if (!week?.previous) return;
  const fromNumber = Number(week.previous.slice(6));
  let confirmed = false;
  const conflictsBox = h('div', { class: 'meals-copyconflicts', role: 'alert', hidden: true });
  let submitBtn = null;
  const option = (value, titleKey, subKey, checked) => {
    const id = `meals-copy-${value}`;
    return h('li', {}, h('label', { class: 'ui-row meals-radio', for: id },
      h('input', { type: 'radio', name: 'mode', id, value, checked, class: 'meals-radioinput' }),
      h('span', { class: 'ui-row-main' }, h('span', { class: 'ui-row-title', text: t(titleKey) }), h('span', { class: 'ui-row-sub', text: t(subKey) }))));
  };
  const reset = () => {
    confirmed = false;
    conflictsBox.hidden = true;
    conflictsBox.replaceChildren();
    if (submitBtn) submitBtn.textContent = t('meals.copy.submit');
  };
  const result = await openSheet({
    title: t('meals.copy.title'),
    class: 'meals-copy-sheet',
    submitLabel: t('meals.copy.submit'),
    content: [
      h('p', { class: 'meals-hint', text: t('meals.copy.intro', { from: fromNumber, to: week.number }) }),
      h('fieldset', { class: 'meals-fieldset', on: { change: reset } },
        h('legend', { class: 'ui-label', text: t('meals.copy.mode') }),
        h('ul', { class: 'ui-list' },
          option('skip-existing', 'meals.copy.empty', 'meals.copy.emptySub', true),
          option('overwrite', 'meals.copy.overwrite', 'meals.copy.overwriteSub', false))),
      conflictsBox,
    ],
    onOpen: (dialog) => {
      submitBtn = dialog.querySelector('button[type="submit"]');
    },
    onSubmit: async (form, { dialog }) => {
      const mode = form.elements.mode.value;
      const policy = mode === 'overwrite' ? (confirmed ? 'overwrite' : 'fail') : 'skip-existing';
      try {
        return await ctx.api.request('POST', `${BASE}/weeks/${enc(week.week)}/copy`, { body: { from: week.previous, policy } });
      } catch (err) {
        if (err?.kind === 'conflict' && err.current && Array.isArray(err.current.conflicts)) {
          showCopyConflicts(ctx, week, conflictsBox, M.copyConflicts(err));
          confirmed = true;
          submitBtn.textContent = t('meals.copy.confirm');
          dialog.dataset.dirty = '';
          return false;
        }
        throw err;
      }
    },
  });
  if (!result) return;
  const copied = Number(result.written) || 0;
  const kept = Array.isArray(result.skippedConflicts) ? result.skippedConflicts.length : 0;
  const message = copied === 0
    ? t('meals.copy.none')
    : ctx.tn('meals.copy.done', copied, { n: copied }) + (kept ? ` ${ctx.tn('meals.copy.kept', kept, { n: kept })}` : '');
  toast(message, { kind: copied ? 'success' : 'info' });
  try {
    await store.reload();
  } catch (err) {
    ctx.handleError(err);
  }
}

function showCopyConflicts(ctx, week, box, conflicts) {
  const t = ctx.t;
  const names = Object.fromEntries(week.slots.map((s) => [s.id, M.slotName(s, ctx.lang)]));
  box.hidden = false;
  box.replaceChildren(
    h('p', { class: 'meals-copyconflicts-head', text: ctx.tn('meals.copy.conflicts', conflicts.length, { n: conflicts.length }) }),
    h('ul', {}, conflicts.map((c) => h('li', {},
      h('strong', { text: `${ctx.fmt.date(c.date, 'dayShort')} · ${names[c.slotId] ?? c.slotId}: ` }),
      h('span', { text: t(c.notesOnly ? 'meals.copy.conflictNote' : 'meals.copy.conflictLine', { existing: c.existing, incoming: c.incoming }) })))));
}

/** Week switch by a horizontal swipe on the days (phones), like the old page. Listeners die with the element. */
function attachSwipe(node, onSwipe) {
  let start = null;
  node.addEventListener('touchstart', (e) => {
    const touch = e.changedTouches[0];
    start = e.touches.length === 1 ? { x: touch.clientX, y: touch.clientY, time: Date.now() } : null;
  }, { passive: true });
  node.addEventListener('touchend', (e) => {
    if (!start) return;
    const touch = e.changedTouches[0];
    const direction = M.swipeDirection(touch.clientX - start.x, touch.clientY - start.y, Date.now() - start.time);
    start = null;
    if (direction !== 0) onSwipe(direction);
  }, { passive: true });
}

// ------------------------------------------------------------------ slots page

async function slotsPage(ctx) {
  const t = ctx.t;
  const state = { slots: [] };
  const body = ctx.page({
    title: t('meals.slots.title'),
    actions: [{ icon: 'plus-lg', label: t('meals.slots.add'), onClick: () => addSlot(ctx, state, draw), attrs: { id: 'meals-slot-add' } }],
  });
  const listBox = h('div', { class: 'meals-slots' });
  const live = () => ctx.current() === ctx;

  function draw(focus) {
    if (!live()) {
      ctx.current()?.rerender();
      return;
    }
    const slots = state.slots;
    if (!slots.length) {
      listBox.replaceChildren(emptyState({
        icon: 'cup-hot', title: t('meals.slots.empty.title'), text: t('meals.slots.empty.text'),
        action: { label: t('meals.slots.add'), onClick: () => addSlot(ctx, state, draw), icon: 'plus-lg' },
      }));
      return;
    }
    listBox.replaceChildren(group({
      title: t('meals.slots.group'),
      footer: t('meals.slots.footer'),
      children: h('ul', { class: 'ui-list meals-slotlist' }, slots.map((slot, i) => h('li', {}, slotItem(ctx, state, draw, slot, i)))),
    }), h('div', { class: 'meals-slotfoot' },
      h('button', { type: 'button', class: 'ui-btn is-secondary', on: { click: () => addSlot(ctx, state, draw) } }, icon('plus-lg'), h('span', { text: t('meals.slots.add') }))));
    if (focus) {
      const el = listBox.querySelector(focus) ?? listBox.querySelector(focus.replace(/\[data-move="[a-z]+"\]/, '[data-move]:not([disabled])'));
      el?.focus();
    }
  }

  await loadInto(body, () => ctx.api.request('GET', `${BASE}/slots`, { signal: ctx.signal }), (slots) => {
    state.slots = slots;
    body.append(h('p', { class: 'meals-intro', text: t('meals.slots.intro') }), listBox);
    draw();
  }, { signal: ctx.signal });
}

function slotItem(ctx, state, draw, slot, index) {
  const t = ctx.t;
  const lang = ctx.lang;
  const name = M.slotName(slot, lang);
  const other = lang === 'en' ? slot.name?.de : slot.name?.en;
  const sel = (dir) => `[data-slot-id="${CSS.escape(slot.id)}"] [data-move="${dir}"]`;
  const move = async (delta) => {
    const ids = M.movedOrder(state.slots, slot.id, delta);
    if (!ids) return;
    try {
      state.slots = await ctx.api.request('PUT', `${BASE}/slots/order`, { body: { ids } });
      draw(sel(delta < 0 ? 'up' : 'down'));
      toast(t('meals.slots.moved', { name, n: ids.indexOf(slot.id) + 1 }));
    } catch (err) {
      ctx.handleError(err);
    }
  };
  const moveBtn = (dir, delta, disabled) => h('button', {
    type: 'button', class: 'ui-btn is-plain is-icon meals-move', disabled, dataset: { move: dir },
    'aria-label': t(`meals.slots.${dir}`, { name }), title: t(`meals.slots.${dir}`, { name }),
    on: { click: () => move(delta) },
  }, icon(dir === 'up' ? 'arrow-up' : 'arrow-down'));
  return h('div', { class: 'meals-slotrow', dataset: { slotId: slot.id } },
    h('button', { type: 'button', class: 'ui-row meals-slotedit', on: { click: () => editSlot(ctx, state, draw, slot) } },
      h('span', { class: 'ui-row-main' },
        h('span', { class: 'ui-row-title' }, name, slot.active ? null : h('span', { class: 'meals-inactive', text: t('meals.inactive') })),
        other && other !== name ? h('span', { class: 'ui-row-sub', text: t(lang === 'en' ? 'meals.slots.otherDe' : 'meals.slots.otherEn', { name: other }) }) : null),
      icon('chevron-right', { class: 'ui-chev' })),
    moveBtn('up', -1, index === 0),
    moveBtn('down', 1, index === state.slots.length - 1));
}

function nameFields(ctx, slot) {
  const t = ctx.t;
  const nameDe = field({
    name: 'nameDe', label: t('meals.slots.nameDe'), required: true, value: slot?.name?.de ?? '',
    attrs: { autocomplete: 'off', maxlength: M.inputMaxLength(M.MAX_SLOT_NAME), autofocus: !slot },
    validate: (v) => {
      const d = M.slotNameDraft(v, '');
      return d.ok || d.field !== 'nameDe' ? null : t(d.error, { max: M.MAX_SLOT_NAME });
    },
  });
  const nameEn = field({
    name: 'nameEn', label: t('meals.slots.nameEn'), value: slot && slot.name?.en !== slot.name?.de ? slot.name?.en ?? '' : '', hint: t('meals.slots.nameEnHint'),
    attrs: { autocomplete: 'off', maxlength: M.inputMaxLength(M.MAX_SLOT_NAME), lang: 'en' },
    validate: (v) => (M.codePoints(M.normalizeText(v)) > M.MAX_SLOT_NAME ? t('meals.slots.error.nameTooLong', { max: M.MAX_SLOT_NAME }) : null),
  });
  return [nameDe, nameEn];
}

/** Server errors of a slot form onto its fields; keeps the sheet open and dirty. */
function slotErrors(ctx, form, dialog, err) {
  if (err?.kind === 'conflict' && err.code === 'slot_exists') {
    setFieldError(form.elements.nameDe, ctx.t('meals.slots.exists'));
    form.elements.nameDe.focus();
  } else if (err?.kind === 'validation') {
    applyServerErrors(form, err, { names: { name: 'nameDe', 'name.de': 'nameDe', id: 'nameDe' } });
  } else throw err;
  dialog.dataset.dirty = '';
  return false;
}

async function addSlot(ctx, state, draw) {
  const t = ctx.t;
  const created = await openSheet({
    title: t('meals.slots.addTitle'),
    class: 'meals-slot-sheet',
    submitLabel: t('meals.slots.addSubmit'),
    content: nameFields(ctx, null),
    onSubmit: async (form, { dialog }) => {
      const draft = M.slotNameDraft(form.elements.nameDe.value, form.elements.nameEn.value);
      try {
        return await ctx.api.request('POST', `${BASE}/slots`, { body: { ...draft.body, active: true } });
      } catch (err) {
        return slotErrors(ctx, form, dialog, err);
      }
    },
  });
  if (!created) return;
  state.slots = [...state.slots, created];
  draw(`[data-slot-id="${CSS.escape(created.id)}"] .meals-slotedit`);
  toast(t('common.saved'), { kind: 'success' });
}

async function editSlot(ctx, state, draw, slot) {
  const t = ctx.t;
  const name = M.slotName(slot, ctx.lang);
  const active = checkbox({ name: 'active', label: t('meals.slots.active'), checked: slot.active, switch: true, hint: t('meals.slots.activeHint') });
  const result = await openSheet({
    title: t('meals.slots.editTitle', { name }),
    class: 'meals-slot-sheet',
    content: [...nameFields(ctx, slot), active],
    extraActions: [{
      label: t('meals.slots.delete'), kind: 'danger-plain', icon: 'trash3',
      run: async ({ form }) => {
        const ok = await confirmDialog({
          title: t('meals.slots.deleteTitle'),
          message: t('meals.slots.deleteMessage', { name }),
          confirmLabel: t('meals.slots.deleteConfirm'),
          danger: true,
        });
        if (!ok) return false;
        try {
          await ctx.api.request('DELETE', `${BASE}/slots/${enc(slot.id)}`);
        } catch (err) {
          if (err?.kind === 'conflict' && err.code === 'slot_in_use') {
            formAlert(form, t('meals.slots.inUse', { name }));
            return false;
          }
          if (err?.kind !== 'not_found') {
            formAlert(form, errorTextOf(ctx, err));
            return false;
          }
        }
        return { deleted: true };
      },
    }],
    onSubmit: async (form, { dialog }) => {
      const draft = M.slotNameDraft(form.elements.nameDe.value, form.elements.nameEn.value);
      const body = { name: draft.body.name, active: form.elements.active.checked };
      if (body.name.de === slot.name?.de && body.name.en === slot.name?.en && body.active === slot.active) return { unchanged: true };
      try {
        return { saved: await ctx.api.request('PATCH', `${BASE}/slots/${enc(slot.id)}`, { body }) };
      } catch (err) {
        return slotErrors(ctx, form, dialog, err);
      }
    },
  });
  if (!result) return;
  if (result.deleted) {
    state.slots = state.slots.filter((s) => s.id !== slot.id);
    draw();
    toast(t('meals.slots.deleted', { name }), { kind: 'success' });
    return;
  }
  if (result.saved) {
    state.slots = state.slots.map((s) => (s.id === slot.id ? result.saved : s));
    toast(t('common.saved'), { kind: 'success' });
  }
  draw(`[data-slot-id="${CSS.escape(slot.id)}"] .meals-slotedit`);
}
