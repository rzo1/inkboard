// Start page: "Aufgaben heute": the open to-dos due today or overdue (all persons and the household), one tap checks
// one off (toast with "Rückgängig"), and a quick add for today with person chips.

import { h, icon, field, filterChips, personMarker, toast, setFieldError } from '../../components/index.js';
import { cardFrame, loadCard } from './card.js';
import { dueTodos, dueKind, quickTodo, inputMaxLength, codePointLength, LIMITS } from './model.js';
import * as api from './api.js';

/** At most this many to-dos on the start page; the rest is behind "Alle". */
export const MAX_TODOS = 5;

/** The to-dos page filtered to the due and overdue ones ("+n weitere fällige Aufgaben"). */
export const dueHref = (ctx) => `${ctx.href('todos')}?show=due`;

/**
 * Mounts the card into `area`.
 * @param {object} ctx
 * @param {HTMLElement} area
 * @param {Array<object>} persons all persons (markers; the active ones are offered in the quick add)
 */
export function mountTodos(ctx, area, persons) {
  const { section, body } = cardFrame({ id: 'start-todos', title: ctx.t('start.todos.title'), icon: 'check2-square', class: 'start-todos',
    link: { href: ctx.href('todos'), label: ctx.t('start.todos.all'), ariaLabel: ctx.t('start.todos.allLabel') } });
  const listBox = h('div', { class: 'start-todo-box' });
  body.append(listBox, quickAdd(ctx, persons, () => refresh()));
  area.replaceChildren(section);
  const byId = new Map(persons.map((p) => [String(p.id), p]));
  const refresh = (quiet = true) => loadCard(ctx, listBox, () => api.openTodos(ctx.api, ctx.signal),
    (items) => drawTodos(ctx, listBox, items, byId, () => refresh()), { rows: 3, quiet, onMissing: () => { area.hidden = true; } });
  area.refresh = refresh;
  return refresh(false);
}

function dueText(ctx, item, today) {
  const kind = dueKind(item, today);
  const time = item.due?.time ? item.due.time : null;
  if (kind === 'overdue') return ctx.t('start.todos.overdue', { date: ctx.fmt.date(item.due.date, 'dayShort') });
  if (kind === 'today') return time ? ctx.t('start.todos.todayAt', { time }) : ctx.t('start.todos.today');
  return '';
}

function drawTodos(ctx, box, items, byId, refresh) {
  const today = ctx.fmt.today();
  const due = dueTodos(items, today);
  if (!due.length) {
    const open = (items ?? []).filter((i) => !i.done).length;
    box.replaceChildren(h('p', { class: 'start-todo-none' }, icon('check-circle'),
      h('span', { text: open ? ctx.tn('start.todos.noneDue', open, { n: open }) : ctx.t('start.todos.none') })));
    return;
  }
  const shown = due.slice(0, MAX_TODOS);
  const list = h('ul', { class: 'ui-list start-todo-list' }, shown.map((item) => h('li', {}, todoRow(ctx, item, byId, today, refresh))));
  const rest = due.length - shown.length;
  box.replaceChildren(list);
  if (rest > 0) {
    box.append(h('a', { class: 'start-todo-more', href: dueHref(ctx), title: ctx.t('start.todos.moreLabel') },
      h('span', { text: ctx.tn('start.todos.more', rest, { n: rest }) }), icon('chevron-right')));
  }
}

function todoRow(ctx, item, byId, today, refresh) {
  const kind = dueKind(item, today);
  const person = item.personId ? byId.get(String(item.personId)) ?? null : null;
  const titleId = `start-todo-${item.id}`;
  const subId = `${titleId}-due`;
  const check = h('input', {
    type: 'checkbox', class: 'start-todo-input-check', id: `${titleId}-check`, 'aria-labelledby': titleId, 'aria-describedby': subId,
    on: { change: (e) => checkOff(ctx, item, e.currentTarget, refresh) },
  });
  const ownerName = person ? person.name : ctx.t('common.person.shared');
  return h('div', { class: ['start-todo', kind === 'overdue' && 'is-overdue'], dataset: { todo: item.id } },
    h('label', { class: 'start-todo-check', for: check.id }, check,
      h('span', { class: 'start-todo-tick', 'aria-hidden': 'true' }, icon('check-lg'))),
    h('span', { class: 'ui-row-main' },
      h('span', { class: 'ui-row-title', id: titleId },
        item.priority === 'high' ? h('span', { class: 'start-todo-prio', title: ctx.t('start.todos.high') },
          icon('exclamation-circle-fill'), h('span', { class: 'visually-hidden', text: `${ctx.t('start.todos.high')}: ` })) : null,
        h('span', { text: item.title })),
      h('span', { class: ['ui-row-sub', 'start-todo-due'], id: subId },
        kind === 'overdue' ? icon('exclamation-triangle-fill') : null,
        h('span', { text: `${dueText(ctx, item, today)} · ${ownerName}` }))),
    personMarker(person, { size: 'sm' }));
}

async function checkOff(ctx, item, input, refresh) {
  const rowEl = input.closest('.start-todo');
  input.disabled = true;
  rowEl?.classList.add('is-done');
  let updated;
  try {
    updated = await api.setTodoDone(ctx.api, item, true);
  } catch (err) {
    // another phone checked it off already: what the user wanted has happened (no error, no undo of their check)
    if (err?.kind === 'conflict' && err.current?.done === true) {
      rowEl?.closest('li')?.remove();
      toast(ctx.t('start.todos.alreadyDone', { title: item.title }), { kind: 'info' });
      refresh();
      return;
    }
    // deleted on another phone: the server answers 404 (TodoApi: TodoNotFoundException), the row goes away
    if (gone(err)) {
      rowEl?.closest('li')?.remove();
      toast(ctx.t('start.todos.gone'), { kind: 'info' });
      refresh();
      return;
    }
    input.disabled = false;
    input.checked = false;
    rowEl?.classList.remove('is-done');
    if (err?.kind === 'conflict') toast(ctx.t('start.todos.conflict'), { kind: 'info' });
    else ctx.handleError(err);
    refresh();
    return;
  }
  // keep the keyboard user in the list: focus the next check box (or the quick add)
  const li = rowEl?.closest('li');
  const nextFocus = li?.nextElementSibling?.querySelector('input') ?? li?.previousElementSibling?.querySelector('input')
    ?? document.querySelector('#start-todo-quick');
  li?.remove();
  if (input === document.activeElement || !document.activeElement || document.activeElement === document.body) nextFocus?.focus({ preventScroll: true });
  toast(ctx.t('start.todos.done', { title: item.title }), { kind: 'success', undo: true, onUndo: async () => {
    try {
      await api.setTodoDone(ctx.api, updated ?? item, false);
    } catch (err) {
      // reopened elsewhere already: nothing to undo; any other change there wins (the list shows it)
      if (gone(err)) toast(ctx.t('start.todos.gone'), { kind: 'info' });
      else if (err?.kind === 'conflict') {
        if (err.current?.done !== false) toast(ctx.t('start.todos.conflict'), { kind: 'info' });
      } else ctx.handleError(err);
    }
    refresh();
  } });
  refresh();
}

/** The to-do no longer exists: 404 not_found from the server, or (older servers, the mock before) 409 without current. */
function gone(err) {
  return err?.kind === 'not_found' || err?.status === 404 || (err?.kind === 'conflict' && !err.current);
}

function quickAdd(ctx, persons, refresh) {
  const active = persons.filter((p) => p.active !== false);
  const title = field({
    name: 'title', id: 'start-todo-quick', label: ctx.t('start.todos.quickLabel'),
    attrs: { maxlength: inputMaxLength(LIMITS.todoTitle), autocomplete: 'off', enterkeyhint: 'done', placeholder: ctx.t('start.todos.quickPlaceholder') },
  });
  const owner = active.length ? filterChips({
    label: ctx.t('start.todos.for'), scroll: true, value: '',
    options: [{ value: '', label: ctx.t('common.person.shared'), lead: personMarker(null, { size: 'sm' }) },
      ...active.map((p) => ({ value: String(p.id), label: p.name, lead: personMarker(p, { size: 'sm' }) }))],
  }) : null;
  const add = h('button', { type: 'submit', class: 'ui-btn is-primary is-icon start-todo-add', 'aria-label': ctx.t('start.todos.add'), title: ctx.t('start.todos.add') }, icon('plus-lg'));
  const form = h('form', { class: 'start-todo-form', novalidate: true },
    h('div', { class: 'start-todo-input' }, title, add),
    owner ? h('div', { class: 'start-todo-owner' }, h('span', { class: 'start-todo-owner-label', 'aria-hidden': 'true', text: ctx.t('start.todos.for') }), owner) : null);
  const input = title.control;
  input.addEventListener('input', () => {
    if (input.getAttribute('aria-invalid') === 'true' && input.value.trim()) setFieldError(input, null);
  });
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    const text = input.value.trim();
    if (!text) {
      setFieldError(input, ctx.t('common.validation.required'));
      input.focus();
      return;
    }
    if (codePointLength(text) > LIMITS.todoTitle) {
      setFieldError(input, ctx.t('common.validation.tooLong', { max: LIMITS.todoTitle }));
      input.focus();
      return;
    }
    if (add.disabled) return;
    add.disabled = true;
    add.setAttribute('aria-busy', 'true');
    try {
      const created = await api.createTodo(ctx.api, quickTodo(text, owner?.getValue() || null, ctx.fmt.today()));
      input.value = '';
      setFieldError(input, null);
      toast(ctx.t('start.todos.added', { title: created?.title ?? text }), { kind: 'success' });
      await refresh();
    } catch (err) {
      if (err?.kind === 'validation') setFieldError(input, ctx.t('start.todos.invalid'));
      else ctx.handleError(err);
    } finally {
      add.disabled = false;
      add.removeAttribute('aria-busy');
      if (input.isConnected) input.focus({ preventScroll: true });
    }
  });
  return form;
}
