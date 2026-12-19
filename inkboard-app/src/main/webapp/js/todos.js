// TODOs ("Aufgaben"): one list per person plus the shared household list. Mobile first: quick add,
// a large check box per item, up/down buttons to reorder, an inline edit form, and a dialog when an
// item was changed on another phone meanwhile (409 with the current state).
// Every change sends the version the item was loaded with in If-Match. User text is only ever set
// as text, never as HTML. No secure-context APIs (plain HTTP on the LAN).
import {api} from './api.js';
import {t, currentLanguage} from './i18n.js';
import {el, errorText} from './views.js';
import {personBadge, sharedBadge} from './persons.js';
import {setLeaveGuard} from './sections.js';
import {codePointLength, inputMaxLength} from './text-limits.js';

const SELECTED_KEY = 'inkboard.todos.list';
const SHOW_DONE_KEY = 'inkboard.todos.showDone';
const SHARED = 'shared';
// TodoContent limits in code points; maxlength gets twice that (emoji are two UTF-16 units), the check on save the rest
const MAX_TITLE = 200;
const MAX_NOTES = 2000;

/** The message key of a too long title or notes (collapsed whitespace, so never stricter than the server), or null. */
function tooLong(titleText, notesText) {
  if (codePointLength(String(titleText).replace(/\s+/g, ' ').trim()) > MAX_TITLE) {
    return t('todos.titleTooLong', {max: MAX_TITLE});
  }
  if (codePointLength(String(notesText || '').trim()) > MAX_NOTES) {
    return t('todos.notesTooLong', {max: MAX_NOTES});
  }
  return null;
}

function ifMatch(item) {
  return {'If-Match': '"' + item.version + '"'};
}

function listKey(personId) {
  return personId === null || personId === undefined ? SHARED : String(personId);
}

function pad(number) {
  return String(number).padStart(2, '0');
}

/** Today as YYYY-MM-DD in the phone's local time (the household's zone in practice). */
export function localToday(now = new Date()) {
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

/** 'overdue' | 'today' | 'upcoming' | null, in the phone's local time. */
export function dueState(due, now = new Date()) {
  if (!due) {
    return null;
  }
  const today = localToday(now);
  if (due.date < today) {
    return 'overdue';
  }
  if (due.date === today) {
    if (due.time && due.time <= `${pad(now.getHours())}:${pad(now.getMinutes())}`) {
      return 'overdue';
    }
    return 'today';
  }
  return 'upcoming';
}

/** "heute 18:00", "morgen", "Fr 11.12." in the UI language. */
export function dueText(due, now = new Date()) {
  if (!due) {
    return '';
  }
  const [year, month, day] = due.date.split('-').map(Number);
  const date = new Date(year, month - 1, day);
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const days = Math.round((date - today) / 86400000);
  let text;
  if (days === 0) {
    text = t('todos.due.today');
  } else if (days === 1) {
    text = t('todos.due.tomorrow');
  } else if (days === -1) {
    text = t('todos.due.yesterday');
  } else {
    text = new Intl.DateTimeFormat(currentLanguage() === 'en' ? 'en-GB' : 'de-DE',
      {weekday: 'short', day: 'numeric', month: 'short'}).format(date);
  }
  return due.time ? text + ' ' + due.time : text;
}

/** Modal dialog (no <dialog> needed): resolves with the value of the chosen button. */
function choose(title, lines, buttons) {
  return new Promise((resolve) => {
    const close = (value) => {
      overlay.remove();
      resolve(value);
    };
    const box = el('div', {class: 'modal card', role: 'alertdialog', 'aria-modal': 'true',
      'aria-labelledby': 'modal-title'},
    el('h2', {id: 'modal-title', text: title}),
    lines.map((line) => el('p', {text: line})),
    el('div', {class: 'actions'}, buttons.map(([value, label, cls]) =>
      el('button', {type: 'button', class: cls || '', text: label, onclick: () => close(value)}))));
    const overlay = el('div', {class: 'modal-overlay'}, box);
    document.body.append(overlay);
    box.querySelector('button:last-child').focus();
  });
}

function describe(item) {
  const parts = [item.title];
  if (item.done) {
    parts.push(t('todos.conflict.isDone'));
  }
  if (item.due) {
    parts.push(t('todos.due') + ': ' + dueText(item.due));
  }
  if (item.priority === 'high') {
    parts.push(t('todos.priority.high'));
  }
  return parts.join(' · ');
}

export async function renderTodos(root) {
  const message = el('p', {class: 'message', role: 'alert'});
  const tabs = el('div', {class: 'todo-tabs', role: 'tablist'});
  const list = el('ul', {class: 'todo-list'});
  const doneList = el('ul', {class: 'todo-list todo-done'});
  const showDone = el('input', {type: 'checkbox', id: 'todo-show-done',
    checked: localStorage.getItem(SHOW_DONE_KEY) === '1'});
  let persons = [];
  let lists = [];
  let selected = localStorage.getItem(SELECTED_KEY) || null;
  let editing = null;
  let editDirty = false; // the open edit form has changes

  const ownerName = (key) => {
    if (key === SHARED) {
      return t('todos.shared');
    }
    const person = persons.find((p) => String(p.id) === key);
    return person ? person.name : t('todos.unknownPerson');
  };

  /**
   * Runs a change; on 409 shows what is stored now and lets the user keep it or (for edits) apply
   * their own change on top of it.
   */
  const mutate = async (work, retryWith) => {
    message.textContent = '';
    try {
      await work();
    } catch (error) {
      if (error.code === 'conflict') {
        const current = error.current;
        const lines = current ? [t('todos.conflict.changed'), t('todos.conflict.now') + ' ' + describe(current)]
          : [t('todos.conflict.deleted')];
        const buttons = [['reload', t('todos.conflict.keep')]];
        if (current && retryWith) {
          buttons.unshift(['overwrite', t('todos.conflict.overwrite'), 'link']);
        }
        const choice = await choose(t('todos.conflict.title'), lines, buttons);
        if (choice === 'overwrite') {
          try {
            await retryWith(current);
          } catch (again) {
            message.textContent = errorText(again);
          }
        }
      } else {
        message.textContent = errorText(error);
      }
    }
    await reload();
  };

  const editForm = (item) => {
    const id = 'todo-edit-' + item.id;
    editDirty = false;
    const title = el('input', {id: id + '-title', type: 'text', maxlength: inputMaxLength(MAX_TITLE), value: item.title,
      required: true});
    const notes = el('textarea', {id: id + '-notes', rows: 3, maxlength: inputMaxLength(MAX_NOTES)});
    notes.value = item.notes || '';
    const date = el('input', {id: id + '-date', type: 'date', value: item.due ? item.due.date : ''});
    const time = el('input', {id: id + '-time', type: 'time', value: item.due && item.due.time ? item.due.time : ''});
    const high = el('input', {id: id + '-high', type: 'checkbox', checked: item.priority === 'high'});
    const owner = el('select', {id: id + '-owner'},
      persons.filter((p) => p.active || listKey(item.personId) === String(p.id)).map((p) =>
        el('option', {value: String(p.id), text: p.name, selected: listKey(item.personId) === String(p.id)})),
      el('option', {value: SHARED, text: t('todos.shared'), selected: item.personId === null}));
    const body = () => {
      const result = {title: title.value, notes: notes.value || null, priority: high.checked ? 'high' : 'normal',
        due: date.value ? {date: date.value, time: time.value || null} : null};
      if (owner.value !== listKey(item.personId)) {
        result.personId = owner.value === SHARED ? null : owner.value;
      }
      return result;
    };
    const node = el('form', {class: 'todo-edit', novalidate: true},
      el('label', {for: title.id}, el('span', {text: t('todos.title')}), title),
      el('label', {for: notes.id}, el('span', {text: t('todos.notes')}), notes),
      el('div', {class: 'todo-due-row'},
        el('label', {for: date.id}, el('span', {text: t('todos.dueDate')}), date),
        el('label', {for: time.id}, el('span', {text: t('todos.dueTime')}), time)),
      el('label', {class: 'check', for: high.id}, high, el('span', {text: t('todos.priority.high')})),
      el('label', {for: owner.id}, el('span', {text: t('todos.owner')}), owner),
      el('div', {class: 'actions'},
        el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: () => mutate(
          () => api('DELETE', '/admin/todos/' + encodeURIComponent(item.id), undefined, {headers: ifMatch(item)}))}),
        el('button', {type: 'button', class: 'link', text: t('common.cancel'), onclick: () => {
          editing = null;
          render();
        }}),
        el('button', {type: 'submit', text: t('common.save')})));
    const markDirty = () => {
      editDirty = true;
    };
    node.addEventListener('input', markDirty);
    node.addEventListener('change', markDirty);
    node.addEventListener('submit', async (event) => {
      event.preventDefault();
      const problem = tooLong(title.value, notes.value);
      if (problem) {
        message.textContent = problem;
        title.focus();
        return;
      }
      editing = null;
      const changes = body();
      await mutate(() => api('PUT', '/admin/todos/' + encodeURIComponent(item.id), changes, {headers: ifMatch(item)}),
        (current) => api('PUT', '/admin/todos/' + encodeURIComponent(item.id), changes, {headers: ifMatch(current)}));
    });
    return node;
  };

  const row = (item, index, open) => {
    if (editing === item.id) {
      return el('li', {class: 'todo-item editing'}, editForm(item));
    }
    const state = item.done ? null : dueState(item.due);
    const check = el('button', {type: 'button', class: 'todo-check' + (item.done ? ' checked' : ''),
      role: 'checkbox', 'aria-checked': item.done ? 'true' : 'false',
      'aria-label': t(item.done ? 'todos.uncheck' : 'todos.check', {title: item.title}),
      onclick: () => mutate(() => api('PUT', '/admin/todos/' + encodeURIComponent(item.id) + '/done',
        {done: !item.done}, {headers: ifMatch(item)}))}, item.done ? '✓' : '');
    const meta = [];
    if (item.priority === 'high') {
      meta.push(el('span', {class: 'todo-priority', text: '!' + ' ' + t('todos.priority.high')}));
    }
    if (item.due) {
      meta.push(el('span', {class: 'todo-due' + (state ? ' due-' + state : ''),
        text: (state === 'overdue' ? t('todos.overdue') + ' · ' : '') + dueText(item.due)}));
    }
    if (item.notes) {
      meta.push(el('span', {class: 'todo-notes', text: item.notes}));
    }
    const move = (kind, anchor) => mutate(() => api('PUT', '/admin/todos/' + encodeURIComponent(item.id) + '/position',
      anchor ? {move: kind, anchorId: anchor.id} : {move: kind}, {headers: ifMatch(item)}));
    const actions = [];
    if (open) {
      actions.push(
        el('button', {type: 'button', class: 'link icon', text: '↑', 'aria-label': t('todos.up'),
          disabled: index === 0, onclick: () => move('before', open[index - 1])}),
        el('button', {type: 'button', class: 'link icon', text: '↓', 'aria-label': t('todos.down'),
          disabled: index === open.length - 1, onclick: () => move('after', open[index + 1])}));
    }
    actions.push(el('button', {type: 'button', class: 'link icon', text: '✎', 'aria-label': t('common.edit'),
      onclick: () => {
        editing = item.id;
        render();
      }}));
    return el('li', {class: 'todo-item' + (item.done ? ' done' : '') + (state === 'overdue' ? ' overdue' : '')},
      check,
      el('div', {class: 'todo-text'}, el('span', {class: 'todo-title', text: item.title}),
        meta.length ? el('div', {class: 'todo-meta'}, meta) : null),
      el('div', {class: 'todo-actions'}, actions));
  };

  function render() {
    tabs.replaceChildren(...lists.map((entry) => {
      const key = listKey(entry.personId);
      const person = persons.find((p) => String(p.id) === key);
      return el('button', {type: 'button', role: 'tab', class: 'todo-tab',
        'aria-selected': key === selected ? 'true' : 'false',
        onclick: () => {
          selected = key;
          localStorage.setItem(SELECTED_KEY, key);
          editing = null;
          render();
        }},
      person ? personBadge(person) : sharedBadge(),
      el('span', {text: ownerName(key)}),
      el('span', {class: 'todo-count', text: String(entry.open)}));
    }));
    const current = lists.find((entry) => listKey(entry.personId) === selected) || lists[lists.length - 1];
    const items = current ? current.items : [];
    const open = items.filter((item) => !item.done);
    const done = items.filter((item) => item.done)
      .sort((a, b) => String(b.doneAt).localeCompare(String(a.doneAt)));
    list.replaceChildren(...(open.length ? open.map((item, index) => row(item, index, open))
      : [el('li', {class: 'empty', text: t('todos.none')})]));
    doneList.replaceChildren(...(showDone.checked ? done.map((item, index) => row(item, index, null)) : []));
    doneList.hidden = !showDone.checked || done.length === 0;
    addOwnerLabel.textContent = t('todos.addTo', {name: ownerName(selected)});
  }

  async function reload() {
    try {
      [persons, lists] = await Promise.all([api('GET', '/admin/persons'), api('GET', '/admin/todos/lists')]);
      // inactive persons keep their list only while it has items
      lists = lists.filter((entry) => {
        const person = persons.find((p) => String(p.id) === listKey(entry.personId));
        return entry.personId === null || !person || person.active || entry.items.length > 0;
      });
      if (!lists.some((entry) => listKey(entry.personId) === selected)) {
        selected = lists.length ? listKey(lists[0].personId) : SHARED;
      }
      render();
    } catch (error) {
      message.textContent = errorText(error);
    }
  }

  // quick add: title only, details optional
  const title = el('input', {id: 'todo-new-title', type: 'text', maxlength: inputMaxLength(MAX_TITLE), required: true,
    placeholder: t('todos.quickAddPlaceholder'), enterkeyhint: 'done', autocomplete: 'off'});
  const date = el('input', {id: 'todo-new-date', type: 'date'});
  const time = el('input', {id: 'todo-new-time', type: 'time'});
  const high = el('input', {id: 'todo-new-high', type: 'checkbox'});
  const addOwnerLabel = el('span', {class: 'hint'});
  const addButton = el('button', {type: 'submit', text: t('todos.add')});
  const quickAdd = el('form', {class: 'card todo-add', novalidate: true},
    addOwnerLabel,
    el('div', {class: 'todo-add-row'}, el('label', {for: title.id, class: 'visually-hidden', text: t('todos.title')}),
      title, addButton),
    el('details', {},
      el('summary', {text: t('todos.details')}),
      el('div', {class: 'todo-due-row'},
        el('label', {for: date.id}, el('span', {text: t('todos.dueDate')}), date),
        el('label', {for: time.id}, el('span', {text: t('todos.dueTime')}), time)),
      el('label', {class: 'check', for: high.id}, high, el('span', {text: t('todos.priority.high')}))));
  quickAdd.addEventListener('submit', async (event) => {
    event.preventDefault();
    if (!title.value.trim()) {
      title.focus();
      return;
    }
    const problem = tooLong(title.value, '');
    if (problem) {
      message.textContent = problem;
      title.focus();
      return;
    }
    addButton.disabled = true;
    message.textContent = '';
    try {
      await api('POST', '/admin/todos', {
        personId: selected === SHARED ? null : selected,
        title: title.value,
        priority: high.checked ? 'high' : 'normal',
        due: date.value ? {date: date.value, time: time.value || null} : null
      });
      title.value = '';
      date.value = '';
      time.value = '';
      high.checked = false;
      await reload();
      title.focus();
    } catch (error) {
      message.textContent = errorText(error);
    } finally {
      addButton.disabled = false;
    }
  });
  showDone.addEventListener('change', () => {
    localStorage.setItem(SHOW_DONE_KEY, showDone.checked ? '1' : '0');
    render();
  });

  root.replaceChildren(el('section', {class: 'todos'},
    el('h1', {text: t('todos.heading')}),
    tabs, quickAdd, message, list,
    el('label', {class: 'check todo-show-done', for: showDone.id}, showDone, el('span', {text: t('todos.showDone')})),
    doneList));
  // the shell asks before a nav link, a language switch or a reload drops an open edit or a typed new title
  setLeaveGuard(() => (editing !== null && editDirty) || title.value.trim() !== '');
  await reload();
}
