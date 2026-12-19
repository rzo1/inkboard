// To-dos, same quick-entry pattern as the meal plan: person chips, 1-tap check-off with undo, sticky quick add,
// a sheet per item with "move up / down" for keyboard and screen reader users.

import { html, icon, setHtml, sheet, toast, fmtDate, dayDate, confirmDialog } from '../ui.js';

export function personMarker(c, id) {
  const p = c.persons.find((x) => x.id === id);
  if (!p) return html`<span class="nx-person is-shared" title="${c.t('nx.todo.household')}" aria-label="${c.t('nx.todo.household')}">HH</span>`;
  return html`<span class="nx-person is-${p.marker.style === 'striped' ? 'striped' : p.marker.style === 'outline' ? 'outline' : 'solid'}" title="${p.name}" aria-label="${p.name}">${p.shortLabel}</span>`;
}

function dueLabel(c, td, today) {
  if (!td.due) return '';
  const over = td.due < today && !td.done;
  const text = td.due === today ? c.t('nx.today') : fmtDate(c.lang, dayDate(td.due), { weekday: 'short', day: 'numeric', month: 'short' });
  return html`<span class="nx-due ${over ? 'is-over' : ''}">${over ? html`${icon('exclamation-triangle-fill')} ${c.t('nx.todo.overdue')} · ` : ''}${text}</span>`;
}

export function todoRow(c, td, today) {
  const id = `td-${td.id}`;
  return html`<li class="nx-todo ${td.done ? 'is-done' : ''}" data-id="${td.id}">
    <span class="nx-check"><input class="form-check-input" type="checkbox" id="${id}-c" ${td.done ? 'checked' : ''} aria-labelledby="${id}-t" aria-describedby="${id}-d"></span>
    <button type="button" class="nx-row" data-open="${td.id}">
      <span class="nx-row-main"><span class="nx-row-title" id="${id}-t">${td.priority === 'high' ? html`<span class="visually-hidden">${c.t('nx.todo.high')}: </span><strong aria-hidden="true">! </strong>` : ''}${td.title}</span>
      <span class="nx-row-sub" id="${id}-d">${dueLabel(c, td, today)}</span></span>
      ${personMarker(c, td.person)}
    </button></li>`;
}

/** Check-off with toast + undo; tap on the row opens the sheet. */
export function wireTodoRows(c, list, todos, redraw) {
  list.querySelectorAll('.nx-todo').forEach((li) => {
    const td = todos.find((x) => x.id === li.dataset.id);
    li.querySelector('input').addEventListener('change', async (e) => {
      const done = e.target.checked;
      await c.x('PATCH', `/todos/${td.id}`, { body: { done } });
      td.done = done;
      li.classList.toggle('is-done', done);
      if (done) {
        toast(c.t('nx.todo.doneToast', { title: td.title }), { action: { label: c.t('nx.undo'), run: async () => {
          await c.x('PATCH', `/todos/${td.id}`, { body: { done: false } });
          td.done = false;
          li.classList.remove('is-done');
          li.querySelector('input').checked = false;
          redraw();
        } } });
      }
    });
    li.querySelector('[data-open]').addEventListener('click', () => openTodoSheet(c, td, todos, redraw));
  });
}

export async function quickAddTodo(c, title, person, due = null) {
  const text = title.trim();
  if (!text) return null;
  const td = await c.x('POST', '/todos', { body: { title: text, person, due } });
  toast(c.t('nx.todo.added'));
  return td;
}

function openTodoSheet(c, td, todos, redraw) {
  const { t } = c;
  const i = todos.indexOf(td);
  sheet({
    t, title: t('nx.todo.edit'),
    body: html`
      <div><label class="form-label" for="td-title">${t('nx.todo.title')}</label>
        <input class="form-control" id="td-title" name="title" value="${td.title}" required></div>
      <div class="nx-fields-2 d-grid gap-3">
        <div><label class="form-label" for="td-due">${t('nx.todo.due')}</label><input class="form-control" type="date" id="td-due" name="due" value="${td.due ?? ''}"></div>
        <div><label class="form-label" for="td-prio">${t('nx.todo.priority')}</label>
          <select class="form-select" id="td-prio" name="priority"><option value="normal" ${td.priority === 'normal' ? 'selected' : ''}>${t('nx.todo.normal')}</option><option value="high" ${td.priority === 'high' ? 'selected' : ''}>${t('nx.todo.high')}</option></select></div>
      </div>
      <div><label class="form-label" for="td-person">${t('nx.todo.person')}</label>
        <select class="form-select" id="td-person" name="person"><option value="">${t('nx.todo.household')}</option>${c.persons.filter((p) => p.active).map((p) => html`<option value="${p.id}" ${td.person === p.id ? 'selected' : ''}>${p.name}</option>`)}</select></div>
      <details><summary class="nx-row-accent py-2">${t('nx.todo.notes')}</summary><label class="visually-hidden" for="td-notes">${t('nx.todo.notes')}</label><textarea class="form-control mt-2" id="td-notes" name="notes" rows="3">${td.notes ?? ''}</textarea></details>
      <div class="d-flex gap-2"><button type="button" class="btn btn-tinted flex-fill" data-move="-1" ${i <= 0 ? 'disabled' : ''}>${icon('arrow-up')}${t('nx.todo.up')}</button>
        <button type="button" class="btn btn-tinted flex-fill" data-move="1" ${i >= todos.length - 1 ? 'disabled' : ''}>${icon('arrow-down')}${t('nx.todo.down')}</button></div>`,
    actions: [
      { label: t('common.delete'), kind: 'btn-danger-plain', icon: 'trash3', run: async () => {
        if (!(await confirmDialog({ t, title: t('nx.todo.deleteTitle'), message: t('nx.todo.deleteMsg', { title: td.title }), confirmLabel: t('common.delete') }))) return false;
        await c.x('DELETE', `/todos/${td.id}`);
        todos.splice(todos.indexOf(td), 1);
        redraw();
        toast(t('nx.todo.deleted'));
      } },
      { label: t('common.save'), kind: 'btn-primary', submit: true, run: async (form) => {
        const body = { title: form.elements.title.value.trim(), due: form.elements.due.value || null, priority: form.elements.priority.value, person: form.elements.person.value || null, notes: form.elements.notes.value };
        Object.assign(td, await c.x('PATCH', `/todos/${td.id}`, { body }));
        redraw();
        toast(t('nx.saved'));
      } },
    ],
    onMount: (dlg, form, done) => {
      dlg.querySelectorAll('[data-move]').forEach((b) => b.addEventListener('click', () => {
        const from = todos.indexOf(td);
        const to = from + Number(b.dataset.move);
        todos.splice(from, 1);
        todos.splice(to, 0, td);
        redraw();
        toast(t('nx.todo.moved'));
        done('moved');
      }));
    },
  });
}

export async function renderTodos(c) {
  const { t, x, view } = c;
  const demo = await x('GET', '/demo');
  const todos = await x('GET', '/todos');
  let filter = c.query.get('person') ?? 'all';
  let showDone = false;
  c.setBar({ title: t('nav.todos') });
  const chips = [['all', t('nx.todo.all')], ...c.persons.filter((p) => p.active && ['p1', 'p2'].includes(p.id)).map((p) => [p.id, p.name]), ['shared', t('nx.todo.household')]];
  function draw() {
    const visible = todos.filter((td) => (filter === 'all' || (filter === 'shared' ? !td.person : td.person === filter)) && (showDone || !td.done));
    const open = visible.filter((td) => !td.done);
    const done = visible.filter((td) => td.done);
    setHtml(view, html`
      <h1 class="nx-large-title" tabindex="-1">${t('nav.todos')}</h1>
      <div class="nx-chips is-scroll mb-3" role="group" aria-label="${t('nx.todo.filter')}">
        ${chips.map(([id, label]) => html`<button type="button" class="nx-chip" aria-pressed="${String(filter === id)}" data-filter="${id}">${label}</button>`)}
      </div>
      <section class="nx-group" aria-labelledby="open-h"><h2 class="nx-group-head" id="open-h">${t('nx.todo.open', { n: open.length })}</h2>
        ${open.length ? html`<ul class="nx-list" id="todo-list">${open.map((td) => todoRow(c, td, demo.today))}</ul>` : html`<div class="nx-card nx-empty mb-0">${icon('check2-square')}<p>${t('nx.todo.empty')}</p></div>`}
      </section>
      ${done.length ? html`<section class="nx-group"><h2 class="nx-group-head">${t('nx.todo.doneList')}</h2><ul class="nx-list" id="done-list">${done.map((td) => todoRow(c, td, demo.today))}</ul></section>` : ''}
      <ul class="nx-list mb-4"><li><label class="nx-row form-switch"><span class="nx-row-main nx-row-title">${t('nx.todo.showDone')}</span><input class="form-check-input" type="checkbox" role="switch" id="show-done" ${showDone ? 'checked' : ''}></label></li></ul>
      <form class="nx-quickbar" id="quick">
        <label class="visually-hidden" for="quick-input">${t('nx.todo.quickLabel')}</label>
        <input class="form-control" id="quick-input" name="title" autocomplete="off" enterkeyhint="send" placeholder="${filter === 'all' || filter === 'shared' ? t('nx.todo.quickPlaceholder') : t('nx.todo.quickFor', { name: chips.find((ch) => ch[0] === filter)[1] })}">
        <button class="btn btn-primary nx-iconbtn" aria-label="${t('nx.todo.add')}">${icon('plus-lg')}</button>
      </form>`);
    view.querySelectorAll('[data-filter]').forEach((b) => b.addEventListener('click', () => {
      filter = b.dataset.filter;
      draw();
      view.querySelector(`[data-filter="${filter}"]`).focus();
    }));
    view.querySelector('#show-done').addEventListener('change', (e) => {
      showDone = e.target.checked;
      draw();
      view.querySelector('#show-done').focus();
    });
    for (const list of view.querySelectorAll('#todo-list, #done-list')) wireTodoRows(c, list, todos, draw);
    view.querySelector('#quick').addEventListener('submit', async (e) => {
      e.preventDefault();
      const input = e.currentTarget.elements.title;
      const td = await quickAddTodo(c, input.value, filter === 'all' || filter === 'shared' ? null : filter);
      if (td) {
        todos.unshift(td);
        draw();
        view.querySelector('#quick-input').focus();
      }
    });
  }
  draw();
  return null;
}
