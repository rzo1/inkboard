// Start page: "Heute essen" (today's slots; a tap opens the meal sheet: text with suggestions from past meals,
// optional note, "Eintrag löschen") and "Vorwoche übernehmen" (copy last week, conflicts: overwrite or fill only the
// empty slots; undo in the toast).

import { h, icon, field, chip, openSheet, actionSheet, toast } from '../../components/index.js';
import { cardFrame, loadCard } from './card.js';
import { todayMeals, slotName, copyConflicts, copyUndoOps } from './model.js';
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

/**
 * The meal sheet: one day and slot. Saves with PUT, deletes (only a filled slot) with undo.
 * @param {{date: string, slot: object, entry: object|null, onSaved: Function}} o
 */
export function openMealSheet(ctx, o) {
  const name = slotName(o.slot, ctx.lang);
  const text = field({
    name: 'text', label: ctx.t('start.meals.field'), required: true, value: o.entry?.text ?? '',
    attrs: { maxlength: '200', autocomplete: 'off', enterkeyhint: 'done', autofocus: true },
  });
  const notes = field({ name: 'notes', label: ctx.t('start.meals.notes'), as: 'textarea', value: o.entry?.notes ?? '', attrs: { maxlength: '2000', rows: '2' } });
  const notesBox = h('details', { class: 'start-meal-notes', open: o.entry?.notes ? true : undefined },
    h('summary', {}, icon('chevron-right'), h('span', { text: ctx.t('start.meals.notesToggle') })), notes);
  const chipsId = 'start-meal-suggest-label';
  const chips = h('div', { class: 'ui-chips start-meal-suggest', role: 'group', 'aria-labelledby': chipsId });
  const suggest = h('div', { class: 'start-meal-suggest-box', hidden: true },
    h('p', { class: 'ui-label', id: chipsId, text: ctx.t('start.meals.suggestions') }), chips);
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
        await api.deleteMeal(ctx.api, o.date, o.slot.id);
      } catch (err) {
        ctx.handleError(err);
        return false;
      }
      const old = o.entry;
      toast(ctx.t('start.meals.deleted', { slot: name }), { undo: true, onUndo: async () => {
        try {
          await api.saveMeal(ctx.api, o.date, o.slot.id, old.text, old.notes);
          await o.onSaved?.();
        } catch (err) {
          ctx.handleError(err);
        }
      } });
      o.onSaved?.();
      return 'deleted';
    },
  }] : [];
  return openSheet({
    title: ctx.t('start.meals.sheetTitle', { day, slot: name }),
    class: 'start-meal-sheet',
    content: [text, suggest, notesBox],
    extraActions: extra,
    onSubmit: async (form) => {
      const saved = await api.saveMeal(ctx.api, o.date, o.slot.id, form.elements.text.value.trim(), form.elements.notes.value.trim());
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
      for (const op of ops) {
        if (op.method === 'DELETE') await api.deleteMeal(ctx.api, op.date, op.slotId);
        else await api.saveMeal(ctx.api, op.date, op.slotId, op.body.text, op.body.notes);
      }
      toast(ctx.t('start.copy.undone'), { kind: 'info' });
    } catch (err) {
      ctx.handleError(err);
    }
    await onDone?.();
  } });
  await onDone?.();
  return result;
}
