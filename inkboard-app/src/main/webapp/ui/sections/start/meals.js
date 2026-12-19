// Start page: "Heute essen" (today's slots; a tap opens the meal sheet: text with suggestions from past meals,
// optional note, "Eintrag löschen") and "Vorwoche übernehmen" (copy last week, conflicts: overwrite or fill only the
// empty slots; undo in the toast).
// Concurrency: a slot shown empty is saved create-only (If-None-Match: *); a meal another phone saved meanwhile comes
// back as 409 and the sheet offers "Überschreiben" or "Behalten". Undo never overwrites or deletes a change made
// after the action it undoes.

import { h, icon, field, chip, openSheet, actionSheet, toast, setFieldError } from '../../components/index.js';
import { cardFrame, loadCard } from './card.js';
import { todayMeals, slotName, copyConflicts, copyUndoOps, undoStep, inputMaxLength, codePointLength, LIMITS } from './model.js';
import * as api from './api.js';

/**
 * Mounts the card into `area`; `area.refresh()` reloads it (after the sheet saved, after a copy).
 * @returns {Promise<boolean>}
 */
export function mountMeals(ctx, area) {
  const { section, body } = cardFrame({ id: 'start-meals', title: ctx.t('start.meals.title'), icon: 'cup-hot', class: 'start-meals',
    link: { href: ctx.href('meals'), label: ctx.t('start.meals.week'), ariaLabel: ctx.t('start.meals.weekLabel') } });
  area.replaceChildren(section);
  const refresh = (quiet = true) => loadCard(ctx, body, () => api.mealWeek(ctx.api, ctx.timeZone, ctx.signal),
    (week) => drawMeals(ctx, body, week, () => refresh()), { rows: 3, quiet, onMissing: () => { area.hidden = true; } });
  area.refresh = refresh;
  return refresh(false);
}

function drawMeals(ctx, body, week, refresh) {
  const today = todayMeals(week);
  if (!today.rows.length) {
    body.replaceChildren(h('p', { class: 'start-muted', text: ctx.t('start.meals.noSlots') }),
      h('a', { class: 'ui-btn is-secondary', href: ctx.href('meals') }, h('span', { text: ctx.t('start.meals.open') })));
    return;
  }
  body.replaceChildren(h('ul', { class: 'ui-list start-meal-list' }, today.rows.map(({ slot, entry }) => {
    const name = slotName(slot, ctx.lang);
    return h('li', {}, h('button', {
      type: 'button', class: ['ui-row', 'start-meal', !entry && 'is-empty'], dataset: { slot: slot.id },
      on: { click: () => openMealSheet(ctx, { date: today.date, slot, entry, onSaved: refresh }) },
    },
    h('span', { class: 'start-meal-slot', text: name }),
    h('span', { class: 'ui-row-main' }, entry
      ? h('span', { class: 'ui-row-title', text: entry.text })
      : h('span', { class: 'start-meal-add' }, icon('plus-lg'), h('span', { text: ctx.t('start.meals.add') }))),
    icon('chevron-right', { class: 'ui-chev' })));
  })));
}

/** A 409 of a create-only save: the meal another request saved meanwhile (null if none). */
function savedMeanwhile(err) {
  return err?.kind === 'conflict' && err.current && typeof err.current.text === 'string' ? err.current : null;
}

/**
 * The meal sheet: one day and slot. A slot shown empty is saved create-only; a filled one with a plain PUT. Deletes
 * (only a filled slot) with undo.
 * @param {{date: string, slot: object, entry: object|null, onSaved: Function}} o
 */
export function openMealSheet(ctx, o) {
  const name = slotName(o.slot, ctx.lang);
  // what this sheet knows is in the slot: null = shown empty (create-only); after a 409 the meal saved meanwhile
  // (after the conflict was shown, Speichern and Überschreiben both replace it: the user has seen it)
  let known = o.entry ?? null;
  let ctl = null;
  const text = field({
    name: 'text', label: ctx.t('start.meals.field'), required: true, value: o.entry?.text ?? '',
    attrs: { maxlength: inputMaxLength(LIMITS.mealText), autocomplete: 'off', enterkeyhint: 'done', autofocus: true },
  });
  const notes = field({ name: 'notes', label: ctx.t('start.meals.notes'), as: 'textarea', value: o.entry?.notes ?? '',
    attrs: { maxlength: inputMaxLength(LIMITS.mealNotes), rows: '2' } });
  const notesBox = h('details', { class: 'start-meal-notes', open: o.entry?.notes ? true : undefined },
    h('summary', {}, icon('chevron-right'), h('span', { text: ctx.t('start.meals.notesToggle') })), notes);
  const chipsId = 'start-meal-suggest-label';
  const chips = h('div', { class: 'ui-chips start-meal-suggest', role: 'group', 'aria-labelledby': chipsId });
  const suggest = h('div', { class: 'start-meal-suggest-box', hidden: true },
    h('p', { class: 'ui-label', id: chipsId, text: ctx.t('start.meals.suggestions') }), chips);
  // "Inzwischen eingetragen: …" with Überschreiben / Behalten (the old UI's create-only conflict, js/mealplan.js)
  const conflictText = h('p', { class: 'start-meal-conflict-text' });
  const conflict = h('div', { class: 'start-meal-conflict', role: 'alert', hidden: true },
    icon('exclamation-triangle-fill'), h('div', { class: 'start-meal-conflict-main' }, conflictText,
      h('div', { class: 'start-meal-conflict-actions' },
        h('button', { type: 'button', class: 'ui-btn is-secondary start-meal-overwrite', text: ctx.t('start.meals.conflict.overwrite'),
          on: { click: (e) => e.currentTarget.closest('form')?.requestSubmit() } }),
        h('button', { type: 'button', class: 'ui-btn is-plain start-meal-keep', text: ctx.t('start.meals.conflict.keep'),
          on: { click: () => {
            o.onSaved?.();
            ctl?.close('kept');
          } } }))));
  const input = text.control;
  let controller = null;
  let timer = null;
  const loadSuggestions = async () => {
    controller?.abort();
    controller = new AbortController();
    const q = input.value.trim();
    try {
      const list = await api.mealSuggestions(ctx.api, q, controller.signal);
      const items = (list ?? []).map((s) => s.text).filter((t) => t && t !== q).slice(0, 6);
      chips.replaceChildren(...items.map((t) => chip({ text: t, onClick: () => {
        input.value = t;
        input.dispatchEvent(new Event('input', { bubbles: true }));
        input.focus();
      } })));
      suggest.hidden = !items.length;
    } catch (err) {
      if (err?.name !== 'AbortError') suggest.hidden = true;
    }
  };
  input.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(loadSuggestions, 250);
  });
  loadSuggestions();
  const day = ctx.fmt.date(o.date, 'dayShort');
  const extra = o.entry ? [{
    label: ctx.t('start.meals.delete'), kind: 'danger-plain', icon: 'trash3',
    run: async () => {
      try {
        await api.deleteMeal(ctx.api, o.date, o.slot.id); // already empty (404) counts as deleted
      } catch (err) {
        ctx.handleError(err);
        return false;
      }
      const old = o.entry;
      toast(ctx.t('start.meals.deleted', { slot: name }), { undo: true, onUndo: async () => {
        try {
          // create-only: a meal someone entered after the delete stays
          await api.saveMeal(ctx.api, o.date, o.slot.id, old.text, old.notes, { createOnly: true });
        } catch (err) {
          const other = savedMeanwhile(err);
          if (other) toast(ctx.t('start.meals.undoKept', { slot: name, text: other.text }), { kind: 'info' });
          else ctx.handleError(err);
        }
        await o.onSaved?.();
      } });
      o.onSaved?.();
      return 'deleted';
    },
  }] : [];
  return openSheet({
    title: ctx.t('start.meals.sheetTitle', { day, slot: name }),
    class: 'start-meal-sheet',
    content: [conflict, text, suggest, notesBox],
    extraActions: extra,
    onSubmit: async (form, c) => {
      ctl = c;
      const value = form.elements.text.value.trim();
      const note = form.elements.notes.value.trim();
      if (codePointLength(value) > LIMITS.mealText) {
        setFieldError(input, ctx.t('common.validation.tooLong', { max: LIMITS.mealText }));
        input.focus();
        return false;
      }
      if (codePointLength(note) > LIMITS.mealNotes) {
        notesBox.open = true;
        setFieldError(notes.control, ctx.t('common.validation.tooLong', { max: LIMITS.mealNotes }));
        notes.control.focus();
        return false;
      }
      const createOnly = !known;
      let saved;
      try {
        saved = await api.saveMeal(ctx.api, o.date, o.slot.id, value, note, { createOnly });
      } catch (err) {
        const other = createOnly ? savedMeanwhile(err) : null;
        if (!other) throw err;
        known = other;
        conflictText.textContent = ctx.t('start.meals.conflict.text', { text: other.text });
        conflict.hidden = false;
        conflict.querySelector('.start-meal-overwrite')?.focus();
        o.onSaved?.(); // the card behind the sheet shows the meal saved meanwhile
        return false;
      }
      conflict.hidden = true;
      toast(ctx.t('start.meals.saved', { slot: name }), { kind: 'success' });
      o.onSaved?.();
      return saved;
    },
  }).finally(() => {
    clearTimeout(timer);
    controller?.abort();
  });
}

/**
 * "Vorwoche übernehmen": copies last week onto the current one. Without conflicts it copies right away (undo in the
 * toast); with conflicts it asks "Überschreiben" or "Nur leere Plätze füllen".
 * @param {Function} [onDone] refreshes the meals card
 */
export async function copyLastWeek(ctx, onDone) {
  let week;
  try {
    week = await api.mealWeek(ctx.api, ctx.timeZone);
  } catch (err) {
    ctx.handleError(err);
    return null;
  }
  if (!week?.previous) return null;
  let result;
  try {
    result = await api.copyWeek(ctx.api, week.week, week.previous, 'fail');
  } catch (err) {
    if (err?.kind !== 'conflict') {
      ctx.handleError(err);
      return null;
    }
    const n = copyConflicts(err).length;
    const policy = await actionSheet({
      title: ctx.tn('start.copy.conflict', n, { n }),
      actions: [
        { label: ctx.t('start.copy.skip'), icon: 'plus-circle', run: () => 'skip-existing' },
        { label: ctx.t('start.copy.overwrite'), icon: 'arrow-repeat', run: () => 'overwrite' },
      ],
    });
    if (!policy || !ctx.current()) return null;
    try {
      result = await api.copyWeek(ctx.api, week.week, week.previous, policy);
    } catch (err2) {
      ctx.handleError(err2);
      return null;
    }
  }
  const written = Number(result?.written ?? 0);
  if (!written) {
    toast(ctx.t('start.copy.nothing'), { kind: 'info' });
    return result;
  }
  const ops = copyUndoOps(result);
  toast(ctx.tn('start.copy.done', written, { n: written }), { kind: 'success', undo: true, onUndo: async () => {
    try {
      const kept = await undoCopy(ctx, ops);
      toast(kept ? ctx.tn('start.copy.undonePartly', kept, { n: kept }) : ctx.t('start.copy.undone'), { kind: 'info' });
    } catch (err) {
      ctx.handleError(err);
    }
    await onDone?.();
  } });
  await onDone?.();
  return result;
}

/**
 * Undoes a copy slot by slot, but only where the slot still holds what the copy wrote (undoStep): a meal edited on
 * another phone after the copy stays. The check and the write are two requests (the server has no conditional
 * DELETE/PUT on an entry's content); the window is the round trip of one request.
 * @returns {Promise<number>} the slots left alone because they changed after the copy
 */
export async function undoCopy(ctx, ops) {
  let kept = 0;
  for (const op of ops) {
    const step = undoStep(op, await api.mealEntry(ctx.api, op.date, op.slotId));
    if (step === 'skip') kept += 1;
    if (step !== 'apply') continue;
    if (op.method === 'DELETE') await api.deleteMeal(ctx.api, op.date, op.slotId);
    else await api.saveMeal(ctx.api, op.date, op.slotId, op.body.text, op.body.notes);
  }
  return kept;
}
