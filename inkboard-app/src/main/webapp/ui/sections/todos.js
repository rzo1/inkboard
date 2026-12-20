// Section "Aufgaben" (todos): one list per person plus the household list (TODO module, /api/admin/todos).
//
// Phone first: filter chips per person (with "Alle" and "Haushalt"), one tap on the circle checks an item off (toast
// with "Rückgängig"), a sticky quick-add bar above the tab bar (thumb reach), "Zuletzt erledigt" below the open
// items, a sheet per item (title, notes, due date + own time field, priority, person, delete, "Nach oben / Nach
// unten"), drag reorder at the handle, overdue items marked with icon + text (never colour alone).
//
// Every change of an existing item sends the version it was loaded with (`version` in the body; for DELETE as the
// query parameter `version`, the API client sends no custom headers). A 409 brings the current item: the sheet asks
// "Meine Änderung speichern / Aktuellen Stand übernehmen" (as the old page did) plus "Weiter bearbeiten" (focused; also
// Escape), which goes back to the sheet with the edits intact; list actions reload the list.
// User text only ever goes in as text (h() / textContent). Pure logic: sections/todos/model.js.

import { h, icon, uid, button, filterChips, emptyState, errorState, skeleton, openSheet, confirmDialog, toast, field,
  timeField, segmented, personMarker, setFieldError, errorText, followKeyboard } from '../components/index.js';
import * as M from './todos/model.js';
import { enableDragReorder } from './todos/drag.js';

const FILTER_KEY = 'inkboard.ui.todos.filter';
const ADD_TO_KEY = 'inkboard.ui.todos.addTo';
const BASE = '/api/admin/todos';

function stored(key) {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function store(key, value) {
  try {
    localStorage.setItem(key, value);
  } catch {
    // private mode: the choice is not remembered
  }
}

const itemPath = (id, suffix = '') => `${BASE}/${encodeURIComponent(id)}${suffix}`;

export const routes = {
  '': (ctx) => todosPage(ctx),
};

/**
 * The to-do page.
 * @param {object} ctx page context
 */
async function todosPage(ctx) {
  const t = ctx.t;
  // '#/todos?person=<id|shared|all>' (links from the start page) wins over the remembered filter
  const fromQuery = ctx.query?.get?.('person') || null;
  // '#/todos?show=due' (the start page's "+n weitere fällige Aufgaben"): only what is due today or overdue, of everyone
  const dueOnly = ctx.query?.get?.('show') === 'due';
  const S = {
    persons: [],
    owners: [],
    filter: fromQuery || (dueOnly ? M.ALL : stored(FILTER_KEY)) || M.ALL,
    showAllDone: false,
    loaded: false,
  };
  const pending = new Set();
  const api = (method, path, o = {}) => ctx.api.request(method, path, o);
  let clock = M.wallClock(ctx.now(), ctx.timeZone);

  const body = ctx.page({
    title: t('nav.todos'),
    actions: [{ icon: 'plus-lg', label: t('todos.new'), onClick: () => editSheet(null), attrs: { id: 'todos-new' } }],
  });
  body.classList.add('todos-page');
  const chipsSlot = h('div', { class: 'todos-chips' });
  const listSlot = h('div', { class: 'todos-lists' });

  // ------------------------------------------------------------------ helpers

  const ownerName = (o) => {
    if (!o || o.key === M.SHARED) return t('common.person.shared');
    if (!o.person) return t('todos.unknownPerson');
    return o.person.active === false ? t('todos.inactive', { name: o.person.name }) : o.person.name;
  };
  const ownerByKey = (key) => S.owners.find((o) => o.key === key) ?? null;
  const marker = (o, size = 'sm') => personMarker(o?.key === M.SHARED ? null : o?.person ?? { shortLabel: '?', marker: { tone: 8, style: 'outline' } }, { size });
  const findItem = (id) => {
    for (const o of S.owners) {
      const it = o.items.find((x) => x.id === id);
      if (it) return it;
    }
    return null;
  };

  function dueText(due) {
    const off = M.dayOffset(due.date, clock.day);
    const day = off === 0 ? t('todos.due.today') : off === 1 ? t('todos.due.tomorrow') : off === -1 ? t('todos.due.yesterday')
      : ctx.fmt.date(due.date, 'dayShort');
    return due.time ? t('todos.due.withTime', { day, time: due.time }) : day;
  }

  /** One line about an item's state (conflict dialog). */
  function describe(item) {
    const parts = [`„${item.title}“`];
    if (item.done) parts.push(t('todos.conflict.isDone'));
    if (item.due) parts.push(dueText(item.due));
    if (item.priority === 'high') parts.push(t('todos.priority.badge'));
    parts.push(ownerName(ownerByKey(M.ownerKey(item.personId))));
    return parts.join(' · ');
  }

  /** After a change from a sheet: draw this page, or (it was rendered again meanwhile) refresh the live one. */
  function redrawLive() {
    if (!ctx.signal.aborted) draw();
    else ctx.rerender();
  }

  /** List actions (check off, reorder): a conflict or a vanished item reloads the list with a short note. */
  function mutationError(err) {
    if (err?.kind === 'conflict' || err?.kind === 'not_found') {
      toast(t(err.kind === 'conflict' && err.current ? 'todos.conflict.reloaded' : 'todos.conflict.deleted'));
      reload();
      return;
    }
    ctx.handleError(err);
  }

  // ------------------------------------------------------------------ loading

  async function fetchAll() {
    const [persons, lists] = await Promise.all([
      ctx.data.persons(),
      api('GET', `${BASE}/lists`, { query: { status: 'all' }, signal: ctx.signal }),
    ]);
    S.persons = persons ?? [];
    S.owners = M.buildOwners(lists, S.persons);
    S.filter = M.normalizeFilter(S.filter, S.owners);
    if (fromQuery && S.filter === fromQuery) store(FILTER_KEY, S.filter);
    S.loaded = true;
  }

  async function reload() {
    try {
      await fetchAll();
      if (!ctx.signal.aborted) draw();
    } catch (err) {
      if (err?.name !== 'AbortError') ctx.handleError(err);
    }
  }

  // ------------------------------------------------------------------ rows

  function itemRow(item, owner, o = {}) {
    const state = item.done ? null : M.dueState(item.due, clock);
    const titleId = uid('todos-t');
    const prioId = uid('todos-p');
    const subId = uid('todos-s');
    const high = item.priority === 'high' && !item.done;
    const check = h('button', {
      type: 'button', class: 'todos-check', role: 'checkbox', 'aria-checked': String(!!item.done),
      'aria-labelledby': titleId, title: t(item.done ? 'todos.uncheck' : 'todos.check', { title: item.title }),
      dataset: { focusKey: `check:${item.id}` }, on: { click: () => toggleDone(item.id) },
    }, h('span', { class: 'todos-box', 'aria-hidden': 'true' }, icon('check-lg')));

    const sub = [];
    if (item.done) {
      sub.push(h('span', { class: 'todos-meta', text: t('todos.done.at', { when: ctx.fmt.relative(item.doneAt) }) }));
    } else if (item.due) {
      sub.push(h('span', { class: ['todos-due', state && `is-${state}`] },
        state === 'overdue' ? icon('exclamation-triangle-fill') : icon('calendar-event'),
        h('span', { text: state === 'overdue' ? `${t('todos.overdue')} · ${dueText(item.due)}` : dueText(item.due) })));
    }
    if (item.notes && !item.done) {
      sub.push(h('span', { class: 'todos-note' }, icon('card-text'), h('span', { text: item.notes.split('\n')[0] })));
    }
    const open = h('button', {
      type: 'button', class: 'todos-open', dataset: { focusKey: `open:${item.id}` },
      'aria-label': t('todos.open.item', { title: item.title }), on: { click: () => editSheet(item.id) },
    },
    h('span', { class: 'todos-main' },
      h('span', { class: 'todos-title' },
        h('span', { id: titleId, class: 'todos-title-text', text: item.title }),
        high ? [' ', h('span', { class: 'todos-prio', id: prioId }, icon('exclamation-circle-fill'), h('span', { text: t('todos.priority.badge') }))] : null),
      sub.length ? h('span', { class: 'todos-sub', id: subId }, sub) : null),
    o.showOwner ? marker(owner, 'md') : null);
    // the open button's aria-label replaces its content as its name: priority, due/overdue, notes and "erledigt vor …"
    // reach screen readers as the description of both controls (WCAG 1.3.1), not only as colour, icon and hidden text
    const described = [high && prioId, sub.length && subId].filter(Boolean).join(' ');
    if (described) {
      check.setAttribute('aria-describedby', described);
      open.setAttribute('aria-describedby', described);
    }

    return h('li', {
      class: ['todos-item', item.done && 'is-done', state === 'overdue' && 'is-overdue', item.priority === 'high' && 'is-high'],
      dataset: { id: item.id },
    },
    o.grip ? h('span', { class: 'todos-grip', 'data-grip': '', 'aria-hidden': 'true', title: t('todos.grip') }, icon('grip-vertical')) : null,
    check, open);
  }

  function ownerGroup(owner, showHead) {
    const open = owner.items.filter((i) => !i.done);
    const headId = uid('todos-g');
    const head = h('div', { class: 'ui-group-head todos-group-head' },
      h('h2', { id: headId }, showHead ? marker(owner, 'sm') : null, h('span', { text: showHead ? ownerName(owner) : t('todos.open.heading') })),
      h('span', { class: 'todos-count', text: ctx.tn('todos.count', open.length) }));
    let content;
    if (!open.length) {
      content = h('p', { class: 'todos-none', text: t('todos.none.owner', { name: ownerName(owner) }) });
    } else {
      const reorder = open.length > 1;
      content = h('ul', { class: 'ui-list todos-list', 'aria-labelledby': headId, dataset: { owner: owner.key } },
        open.map((item) => itemRow(item, owner, { grip: reorder })));
      if (reorder) {
        enableDragReorder(content, {
          signal: ctx.signal,
          edges: visibleEdges,
          onDrop: (newIds, oldIds, id) => {
            const req = M.dropRequest(newIds, oldIds, id);
            if (req) moveItem(id, req, 'todos.moved');
          },
        });
      }
    }
    return h('section', { class: 'ui-group todos-group', 'aria-labelledby': headId }, head, content);
  }

  function doneGroup(owners) {
    const { recent, all } = M.doneItems(owners, ctx.now());
    if (!all.length) return null;
    const shown = S.showAllDone ? all : recent.slice(0, M.RECENT_MAX);
    const headId = uid('todos-d');
    const toggle = (showAll) => () => {
      S.showAllDone = showAll;
      draw();
    };
    const hidden = all.length - shown.length;
    const foot = [];
    if (!S.showAllDone && hidden > 0) {
      foot.push(button({ label: t('todos.done.showAll', { n: all.length }), kind: 'plain', small: true, onClick: toggle(true), attrs: { 'data-focus-key': 'done-toggle' } }));
    } else if (S.showAllDone && all.length > Math.min(recent.length, M.RECENT_MAX)) {
      foot.push(button({ label: t('todos.done.showRecent'), kind: 'plain', small: true, onClick: toggle(false), attrs: { 'data-focus-key': 'done-toggle' } }));
    }
    return h('section', { class: 'ui-group todos-group todos-done', 'aria-labelledby': headId },
      h('div', { class: 'ui-group-head todos-group-head' }, h('h2', { id: headId, text: t(S.showAllDone ? 'todos.done.headingAll' : 'todos.done.heading') })),
      shown.length
        ? h('ul', { class: 'ui-list todos-list', 'aria-labelledby': headId }, shown.map(({ item, owner }) => itemRow(item, owner, { showOwner: S.filter === M.ALL })))
        : h('p', { class: 'todos-none', text: ctx.tn('todos.done.older', hidden) }),
      foot.length ? h('div', { class: 'todos-done-foot' }, foot) : null);
  }

  /** '?show=due': the open items due today or overdue of the visible owners, earliest first, with whose they are. */
  function dueGroup(owners) {
    const rows = owners.flatMap((owner) => owner.items
      .filter((item) => !item.done && ['overdue', 'today'].includes(M.dueState(item.due, clock)))
      .map((item) => ({ item, owner })))
      .sort((a, b) => `${a.item.due.date} ${a.item.due.time ?? '99:99'}`.localeCompare(`${b.item.due.date} ${b.item.due.time ?? '99:99'}`));
    const headId = uid('todos-due');
    return h('section', { class: 'ui-group todos-group todos-due-view', 'aria-labelledby': headId },
      h('div', { class: 'ui-group-head todos-group-head' },
        h('h2', { id: headId, text: t('todos.dueView.heading') }),
        h('span', { class: 'todos-count', text: ctx.tn('todos.count', rows.length) })),
      rows.length
        ? h('ul', { class: 'ui-list todos-list', 'aria-labelledby': headId }, rows.map(({ item, owner }) => itemRow(item, owner, { showOwner: true })))
        : h('p', { class: 'todos-none', text: t('todos.dueView.none') }),
      h('div', { class: 'todos-done-foot' },
        button({ label: t('todos.dueView.showAll'), kind: 'plain', small: true, href: ctx.href('todos'), attrs: { id: 'todos-due-all' } })));
  }

  /** The part of the viewport the list shows in: below the app bar, above the quick-add bar (drag edge scrolling). */
  function visibleEdges() {
    const top = document.getElementById('ui-appbar')?.getBoundingClientRect().bottom ?? 0;
    const bar = quick.form.hidden ? null : quick.form.getBoundingClientRect();
    const tabbar = document.getElementById('ui-tabbar');
    const tabTop = tabbar && tabbar.offsetParent !== null ? tabbar.getBoundingClientRect().top : innerHeight;
    const bottom = Math.min(bar && bar.height ? bar.top : innerHeight, tabTop, innerHeight);
    return { top: Math.max(0, top), bottom };
  }

  // ------------------------------------------------------------------ drawing

  function chips() {
    const total = S.owners.reduce((n, o) => n + o.open, 0);
    const el = filterChips({
      label: t('todos.filter.label'), scroll: true, value: S.filter,
      options: [
        { value: M.ALL, label: t('todos.filter.all'), count: total },
        ...S.owners.map((o) => ({ value: o.key, label: ownerName(o), lead: marker(o, 'sm'), count: o.open })),
      ],
      onChange: (v) => {
        S.filter = v;
        store(FILTER_KEY, v);
        draw();
      },
    });
    el.classList.add('todos-filter');
    for (const b of el.querySelectorAll('button')) b.dataset.focusKey = `chip:${b.dataset.value}`;
    return el;
  }

  function draw() {
    if (!S.loaded) return;
    clock = M.wallClock(ctx.now(), ctx.timeZone);
    S.filter = M.normalizeFilter(S.filter, S.owners);
    const active = document.activeElement;
    const focusKey = active && body.contains(active) ? active.dataset?.focusKey : null;
    const visible = M.visibleOwners(S.owners, S.filter);
    const nothing = S.owners.every((o) => o.items.length === 0);

    chipsSlot.replaceChildren(chips());
    const parts = [];
    if (nothing) {
      parts.push(emptyState({
        icon: 'check2-square', title: t('todos.empty.title'), text: t('todos.empty.text'),
        action: { label: t('todos.empty.action'), icon: 'plus-lg', onClick: () => quick.input.focus() },
      }));
    } else if (dueOnly) {
      parts.push(dueGroup(visible));
    } else if (S.filter === M.ALL) {
      const withOpen = visible.filter((o) => o.open > 0);
      if (withOpen.length) parts.push(...withOpen.map((o) => ownerGroup(o, true)));
      else parts.push(h('div', { class: 'todos-alldone' }, icon('check2-square'), h('p', { text: t('todos.none.all') })));
    } else {
      parts.push(ownerGroup(visible[0], false));
    }
    const done = nothing || dueOnly ? null : doneGroup(visible);
    if (done) parts.push(done);
    listSlot.replaceChildren(...parts);
    updateQuick();
    if (focusKey) {
      const again = body.querySelector(`[data-focus-key="${CSS.escape(focusKey)}"]`);
      if (again) again.focus({ preventScroll: true });
      else if (!body.contains(document.activeElement)) body.closest('[data-section]')?.querySelector('h1')?.focus({ preventScroll: true });
    }
  }

  // ------------------------------------------------------------------ actions

  async function toggleDone(id) {
    const item = findItem(id);
    if (!item || pending.has(id)) return;
    pending.add(id);
    const target = !item.done;
    const before = { ...item };
    M.replaceItem(S.owners, { ...item, done: target, doneAt: target ? ctx.now().toISOString() : null });
    draw();
    try {
      const saved = await api('PUT', itemPath(id, '/done'), { body: { done: target, version: before.version } });
      M.replaceItem(S.owners, saved);
      if (!ctx.signal.aborted) draw();
      if (target) {
        toast(t('todos.checked', { title: saved.title }), {
          undo: true,
          onUndo: async () => {
            const latest = findItem(id) ?? saved;
            try {
              const reopened = await api('PUT', itemPath(id, '/done'), { body: { done: false, version: latest.version } });
              M.replaceItem(S.owners, reopened);
              redrawLive();
            } catch (err) {
              mutationError(err);
            }
          },
        });
      } else {
        toast(t('todos.reopened', { title: saved.title }));
      }
    } catch (err) {
      M.replaceItem(S.owners, before);
      if (!ctx.signal.aborted) draw();
      mutationError(err);
    } finally {
      pending.delete(id);
    }
  }

  /** Saves a position ({move, anchorId}); the answer is the owner's whole list in its new order. */
  async function moveItem(id, req, announce) {
    const item = findItem(id);
    const owner = M.ownerOfItem(S.owners, id);
    if (!item || !owner) return false;
    try {
      const r = await api('PUT', itemPath(id, '/position'), { body: { ...req, version: item.version } });
      owner.items = r.items;
      M.recount(owner);
      redrawLive();
      toast(t(announce, { title: item.title }));
      return true;
    } catch (err) {
      if (!ctx.signal.aborted) draw();
      mutationError(err);
      return false;
    }
  }

  // ------------------------------------------------------------------ quick add (sticky bar)

  const quick = (() => {
    const inputId = 'todos-quick-input';
    const errorId = 'todos-quick-error';
    const input = h('input', {
      class: 'ui-input todos-quick-input', id: inputId, name: 'title', type: 'text', autocomplete: 'off', enterkeyhint: 'done',
      maxlength: M.MAX_TITLE * 2, 'aria-describedby': errorId,
    });
    const ownerSel = h('select', { class: 'ui-input ui-select todos-quick-owner', id: 'todos-quick-owner', name: 'owner', 'aria-label': t('todos.quick.owner') });
    const error = h('p', { class: 'ui-error todos-quick-error', id: errorId, role: 'alert', hidden: true });
    const submit = button({ label: t('todos.quick.submit'), icon: 'plus-lg', iconOnly: true, kind: 'primary', type: 'submit', attrs: { id: 'todos-quick-add' } });
    const form = h('form', { class: 'todos-quickbar', novalidate: true, 'aria-label': t('todos.quick.label') },
      error,
      h('div', { class: 'todos-quick-row' },
        h('label', { class: 'visually-hidden', for: inputId, text: t('todos.quick.label') }),
        ownerSel, input, submit));
    const showError = (msg) => {
      error.replaceChildren(icon('exclamation-circle-fill'), h('span', { text: msg }));
      error.hidden = !msg;
      if (msg) input.setAttribute('aria-invalid', 'true');
      else input.removeAttribute('aria-invalid');
    };
    input.addEventListener('input', () => {
      if (!error.hidden) showError('');
    });
    ownerSel.addEventListener('change', () => store(ADD_TO_KEY, ownerSel.value));
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      const problem = M.titleProblem(input.value);
      if (problem === 'required') {
        input.focus();
        return;
      }
      if (problem) {
        showError(t('todos.titleTooLong', { max: M.MAX_TITLE }));
        input.focus();
        return;
      }
      const owner = S.filter === M.ALL ? ownerSel.value : S.filter;
      submit.disabled = true;
      submit.setAttribute('aria-busy', 'true');
      try {
        const created = await api('POST', BASE, { body: { title: input.value.trim(), personId: M.personIdOf(owner) } });
        input.value = '';
        showError('');
        M.replaceItem(S.owners, created);
        if (!ctx.signal.aborted) draw();
        toast(t('todos.quick.added', { title: created.title }));
        input.focus();
      } catch (err) {
        if (err?.kind === 'validation') showError(errorText(err));
        else ctx.handleError(err);
      } finally {
        submit.disabled = false;
        submit.removeAttribute('aria-busy');
      }
    });
    return { form, input, ownerSel };
  })();

  function updateQuick() {
    const all = S.filter === M.ALL;
    const options = S.owners.filter((o) => o.key === M.SHARED || o.person?.active !== false);
    const keep = quick.ownerSel.value || stored(ADD_TO_KEY) || M.SHARED;
    quick.ownerSel.replaceChildren(...options.map((o) => h('option', { value: o.key, text: ownerName(o) })));
    quick.ownerSel.value = options.some((o) => o.key === keep) ? keep : M.SHARED;
    quick.ownerSel.hidden = !all;
    const owner = ownerByKey(S.filter);
    quick.input.placeholder = all || !owner ? t('todos.quick.placeholder') : t('todos.quick.placeholderFor', { name: ownerName(owner) });
  }

  // ------------------------------------------------------------------ the item sheet

  function ownerOptions(currentKey) {
    return S.owners
      .filter((o) => o.key === M.SHARED || o.key === currentKey || o.person?.active !== false)
      .filter((o) => o.key === M.SHARED || o.person || o.key === currentKey)
      .map((o) => ({ value: o.key, label: ownerName(o) }));
  }

  function readSheet(form) {
    const el = form.elements;
    return {
      title: el.title.value,
      notes: el.notes.value,
      date: el['due.date'].value,
      time: el['due.time'].value.trim(),
      priority: form.querySelector('input[name="priority"]:checked')?.value ?? 'normal',
      owner: el.owner.value,
    };
  }

  async function editSheet(id) {
    const item = id ? findItem(id) : null;
    if (id && !item) return;
    const isNew = !item;
    const presetOwner = isNew ? (S.filter !== M.ALL ? S.filter : quick.ownerSel.value || M.SHARED) : M.ownerKey(item.personId);

    const content = (form) => {
      const title = field({
        name: 'title', label: t('todos.title'), required: true, value: item?.title ?? '',
        attrs: { maxlength: M.MAX_TITLE * 2, autocomplete: 'off', enterkeyhint: 'done', autofocus: isNew ? '' : undefined },
        validate: (v) => (M.titleProblem(v) === 'tooLong' ? t('todos.titleTooLong', { max: M.MAX_TITLE }) : null),
      });
      const owner = field({ name: 'owner', label: t('todos.owner'), as: 'select', options: ownerOptions(presetOwner), value: presetOwner });
      const date = field({
        name: 'due.date', label: t('todos.due.label'), type: 'date', value: item?.due?.date ?? '',
        attrs: { min: '2000-01-01', max: '2199-12-31' },
        validate: (v) => (!v && form.elements['due.time']?.value.trim() ? t('todos.due.needsDate') : null),
      });
      const time = timeField({ name: 'due.time', label: t('todos.due.time'), value: item?.due?.time ?? '', hint: t('todos.due.timeHint') });
      const clear = button({
        label: t('todos.due.clear'), kind: 'plain', small: true, icon: 'x-circle', class: 'todos-due-clear',
        onClick: () => {
          date.control.value = '';
          time.control.value = '';
          setFieldError(date.control, null);
          setFieldError(time.control, null);
          date.control.dispatchEvent(new Event('input', { bubbles: true }));
          clear.hidden = true;
          date.control.focus();
        },
      });
      clear.hidden = !date.control.value && !time.control.value;
      const syncClear = () => {
        clear.hidden = !date.control.value && !time.control.value;
      };
      date.control.addEventListener('input', syncClear);
      date.control.addEventListener('change', syncClear);
      time.control.addEventListener('input', syncClear);
      const priority = segmented({
        name: 'priority', label: t('todos.priority.label'), showLabel: true, value: item?.priority ?? 'normal',
        options: [{ value: 'normal', label: t('todos.priority.normal') }, { value: 'high', label: t('todos.priority.high'), icon: 'exclamation-circle-fill' }],
      });
      const notes = field({
        name: 'notes', label: t('todos.notes'), as: 'textarea', value: item?.notes ?? '', attrs: { maxlength: M.MAX_NOTES * 2, rows: 3 },
        validate: (v) => (M.notesProblem(v) ? t('todos.notesTooLong', { max: M.MAX_NOTES }) : null),
      });
      const parts = [title, owner, h('div', { class: 'ui-fields-2 todos-due-fields' }, date, time), clear, priority, notes];
      if (item && !item.done) parts.push(orderControls(item.id));
      return parts;
    };

    await openSheet({
      title: t(isNew ? 'todos.new' : 'todos.edit'),
      class: 'todos-sheet',
      content,
      extraActions: isNew ? [] : [{
        label: t('todos.delete'), kind: 'danger-plain', icon: 'trash3',
        run: async () => {
          const latest = findItem(item.id) ?? item;
          const ok = await confirmDialog({
            title: t('todos.delete.title'), message: t('todos.delete.message', { title: latest.title }), confirmLabel: t('common.delete'), danger: true,
          });
          if (!ok) return false;
          try {
            await api('DELETE', itemPath(latest.id), { query: { version: latest.version } });
          } catch (err) {
            if (err?.kind === 'conflict' && err.current) {
              // changed elsewhere meanwhile: show the current state, do not delete what the user has not seen
              M.replaceItem(S.owners, err.current);
              redrawLive();
              toast(t('todos.conflict.reloaded'));
              return true;
            }
            ctx.handleError(err);
            return false;
          }
          M.removeItem(S.owners, latest.id);
          redrawLive();
          toast(t('todos.deleted', { title: latest.title }));
          return true;
        },
      }],
      onSubmit: async (form, ctl) => {
        const v = readSheet(form);
        const latest = item ? findItem(item.id) ?? item : null;
        let saved;
        try {
          saved = isNew ? await api('POST', BASE, { body: M.itemBody(v, null) })
            : await api('PUT', itemPath(item.id), { body: M.itemBody(v, latest) });
        } catch (err) {
          if (isNew || err?.kind !== 'conflict') throw err;
          if (!err.current) {
            M.removeItem(S.owners, item.id);
            redrawLive();
            toast(t('todos.conflict.deleted'));
            return true;
          }
          const overwrite = await confirmDialog({
            title: t('todos.conflict.title'), message: t('todos.conflict.message', { current: describe(err.current) }),
            confirmLabel: t('todos.conflict.overwrite'), cancelLabel: t('todos.conflict.keep'), backLabel: t('todos.conflict.back'), danger: false,
          });
          if (overwrite === null) {
            // "Weiter bearbeiten" or Escape: back to the sheet with the edits intact (still a leave guard)
            ctl.dialog.dataset.dirty = '';
            return false;
          }
          if (!overwrite) {
            M.replaceItem(S.owners, err.current);
            redrawLive();
            return true;
          }
          saved = await api('PUT', itemPath(item.id), { body: M.itemBody(v, err.current) });
        }
        M.replaceItem(S.owners, saved);
        redrawLive();
        toast(t('todos.saved', { title: saved.title }));
        return saved;
      },
    });
  }

  /** "Nach oben / Nach unten" in the sheet: saved at once, the sheet stays open. */
  function orderControls(id) {
    const legendId = uid('todos-order');
    const up = button({ label: t('todos.move.up'), icon: 'arrow-up', kind: 'secondary', attrs: { 'data-move': 'up' } });
    const down = button({ label: t('todos.move.down'), icon: 'arrow-down', kind: 'secondary', attrs: { 'data-move': 'down' } });
    const openOf = () => (M.ownerOfItem(S.owners, id)?.items ?? []).filter((i) => !i.done);
    const sync = () => {
      const open = openOf();
      const i = open.findIndex((x) => x.id === id);
      up.disabled = i <= 0;
      down.disabled = i < 0 || i >= open.length - 1;
    };
    const step = (dir) => async (e) => {
      const req = M.stepRequest(openOf(), id, dir);
      if (!req) return;
      const btn = e.currentTarget;
      btn.disabled = true;
      await moveItem(id, req, dir < 0 ? 'todos.moved.up' : 'todos.moved.down');
      sync();
      if (btn.disabled) (dir < 0 ? down : up).focus();
      else btn.focus();
    };
    up.addEventListener('click', step(-1));
    down.addEventListener('click', step(1));
    sync();
    return h('div', { class: 'todos-order', role: 'group', 'aria-labelledby': legendId },
      h('span', { class: 'ui-label', id: legendId, text: t('todos.move.label') }),
      h('div', { class: 'todos-order-buttons' }, up, down),
      h('p', { class: 'ui-hint', text: t('todos.move.hint') }));
  }

  // ------------------------------------------------------------------ page

  body.append(chipsSlot, listSlot, quick.form);
  document.body.classList.add('ui-has-savebar');
  // iOS Safari (and Chrome 108+ without interactive-widget) keep the layout viewport when the keyboard opens: the
  // fixed bar follows the keyboard through --ui-kb like the sheets do (todos.css)
  const unfollowKeyboard = followKeyboard(quick.form);
  ctx.onCleanup(() => {
    unfollowKeyboard();
    document.body.classList.remove('ui-has-savebar');
  });
  // a typed but not added title is a leave guard (as on the old page)
  ctx.guard(() => quick.input.value.trim() !== '');

  // overdue marks follow the clock (a due time passes, midnight); other phones' changes when the app comes back
  const tick = setInterval(() => {
    const next = M.wallClock(ctx.now(), ctx.timeZone);
    if (next.day !== clock.day || next.time !== clock.time) {
      const signature = (c) => S.owners.flatMap((o) => o.items.map((i) => M.dueState(i.due, c))).join();
      const changed = signature(next) !== signature(clock) || next.day !== clock.day;
      clock = next;
      if (changed && !listSlot.querySelector('.is-reordering')) draw();
    }
  }, 30000);
  const onVisible = () => {
    if (document.visibilityState === 'visible' && !listSlot.querySelector('.is-reordering') && !document.querySelector('dialog[open]')) reload();
  };
  document.addEventListener('visibilitychange', onVisible);
  ctx.onCleanup(() => {
    clearInterval(tick);
    document.removeEventListener('visibilitychange', onVisible);
  });

  listSlot.replaceChildren(skeleton({ rows: 4 }));
  try {
    await fetchAll();
  } catch (err) {
    if (ctx.signal.aborted || err?.name === 'AbortError') return;
    if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') return;
    if (!err?.kind) console.error(err);
    listSlot.replaceChildren(errorState({ error: err, onRetry: () => ctx.rerender() }));
    quick.form.hidden = true;
    return;
  }
  if (ctx.signal.aborted) return;
  draw();
}
