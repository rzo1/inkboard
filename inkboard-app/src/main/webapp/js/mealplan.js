// Meal plan view ("Essensplan"), phone first: week Mon-Sun as day cards, tap a meal to edit inline,
// autocomplete from past meals, previous/next/today buttons and swipe, copy last week (with a
// choice on conflicts), slot management. User data is only ever set as text. No secure-context APIs.
import {api} from './api.js';
import {t, currentLanguage} from './i18n.js';
import {el, errorText} from './views.js';
import {
  browserZone, conflictList, dayLabel, debounce, draftChanged, entryDraft, inputMaxLength, isoWeekOf, MAX_NOTES,
  MAX_SLOT_NAME, MAX_TEXT, mealsHash, shiftWeek, slotName, slotNameDraft, swipeDirection, visibleSuggestions
} from './mealplan-model.js';
import {setLeaveGuard} from './sections.js';

const BASE = '/admin/mealplan';
const WEEKDAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];

let state = {week: null, data: null, editing: null};
// Every load gets a token; only the newest may render (fast taps on the week buttons answer out of order).
let loadToken = 0;

function weekdays() {
  return Object.fromEntries(WEEKDAYS.map((d) => [d, t('meal.day.' + d)]));
}

function zoneQuery() {
  const zone = browserZone();
  return zone ? '?zone=' + encodeURIComponent(zone) : '';
}

async function load(week) {
  try {
    return await api('GET', `${BASE}/weeks/${week || 'current'}${zoneQuery()}`);
  } catch (error) {
    if (error.fields && error.fields.zone) {
      return api('GET', `${BASE}/weeks/${week || 'current'}`); // the server does not know the browser zone
    }
    throw error;
  }
}

/**
 * Renders the meal plan screen into root; {@code week} null = the current week. The selected week
 * lives in the URL hash ({@code #/meals/2026-W50}), so a language switch or a reload keeps it.
 */
export async function renderMealPlan(root, week = null) {
  const token = ++loadToken;
  const message = el('p', {class: 'message', role: 'alert'});
  if (!state.data) {
    root.replaceChildren(el('p', {class: 'empty', text: t('meal.loading')}));
  }
  let data;
  try {
    data = await load(week);
  } catch (error) {
    if (token === loadToken) {
      root.replaceChildren(el('section', {class: 'card'}, el('h1', {text: t('meal.title')}),
        el('p', {class: 'message', role: 'alert', text: errorText(error)})));
    }
    return;
  }
  if (token !== loadToken) {
    return; // a newer request was started meanwhile; its answer renders
  }
  state.data = data;
  state.week = data.week;
  state.editing = null;
  draw(root, message);
  // the shell asks before a nav link, a week switch, a language switch or a reload drops an open, changed meal
  setLeaveGuard(() => Boolean(state.editing && state.editing.hasChanges && state.editing.hasChanges()));
}

function draw(root, message) {
  const data = state.data;
  const lang = currentLanguage();
  const names = weekdays();
  const go = (target) => {
    const hash = mealsHash(target && isoWeekOf(data.today) !== target ? target : null);
    if (location.hash === hash) {
      renderMealPlan(root, target);
    } else {
      location.hash = hash; // the app's hashchange handler renders it
    }
  };
  const header = el('div', {class: 'meal-head'},
    el('div', {class: 'meal-title'},
      el('h1', {text: t('meal.title')}),
      el('span', {class: 'hint', text: t('meal.week', {number: data.number, from: dayLabel(data.monday, lang, names),
        to: dayLabel(data.sunday, lang, names)})})),
    el('div', {class: 'meal-nav'},
      el('button', {type: 'button', class: 'link', 'aria-label': t('meal.previous'), text: '‹',
        disabled: !data.previous, onclick: () => go(data.previous)}),
      el('button', {type: 'button', class: 'link', text: t('meal.today'),
        disabled: isoWeekOf(data.today) === data.week, onclick: () => go(null)}),
      el('button', {type: 'button', class: 'link', 'aria-label': t('meal.next'), text: '›',
        disabled: !data.next, onclick: () => go(data.next)})));

  const days = el('div', {class: 'meal-days'});
  const active = data.slots.filter((s) => s.active || data.days.some((d) => d.entries[s.id]));
  for (const day of data.days) {
    days.append(dayCard(root, message, day, active, lang, names));
  }
  if (active.length === 0) {
    days.append(el('p', {class: 'empty', text: t('meal.noSlots')}));
  }
  attachSwipe(days, (direction) => {
    const target = shiftWeek(data.week, direction < 0 ? 1 : -1);
    if (target && state.editing === null) {
      go(target);
    }
  });

  const copy = el('button', {type: 'button', class: 'link', text: t('meal.copy.button'),
    onclick: () => copyLastWeek(root, message)});
  root.replaceChildren(header, message, days, el('div', {class: 'actions meal-actions'}, copy), slotSection(root));
}

function dayCard(root, message, day, slots, lang, names) {
  const today = day.date === state.data.today;
  const card = el('section', {class: 'card meal-day' + (today ? ' meal-today' : ''),
    'aria-current': today ? 'date' : null},
  el('h2', {}, dayLabel(day.date, lang, names), today ? el('span', {class: 'badge', text: t('meal.todayBadge')}) : null));
  const list = el('ul', {class: 'meal-slots'});
  for (const slot of slots) {
    list.append(slotRow(root, message, day.date, slot, day.entries[slot.id] || null, lang));
  }
  card.append(list);
  return card;
}

function slotRow(root, message, date, slot, entry, lang) {
  const row = el('li', {class: 'meal-slot'});
  const label = el('span', {class: 'meal-slot-name', text: slotName(slot, lang)});
  const showView = () => {
    const button = el('button', {type: 'button', class: 'meal-entry' + (entry ? '' : ' meal-empty'),
      'aria-label': t(entry ? 'meal.edit' : 'meal.add', {slot: slotName(slot, lang)}),
      onclick: () => showEdit()},
    el('span', {text: entry ? entry.text : (slot.active ? '+ ' + t('meal.addShort') : '–')}),
    entry && entry.notes ? el('small', {class: 'hint', text: entry.notes}) : null);
    button.disabled = !entry && !slot.active;
    row.replaceChildren(label, button);
  };
  const showEdit = () => {
    if (state.editing && state.editing !== row) {
      state.editing.cancel();
    }
    // maxlength leaves room for surrogate pairs; the code-point check below shows the dedicated message
    const text = el('input', {type: 'text', value: entry ? entry.text : '', maxlength: inputMaxLength(MAX_TEXT),
      autocomplete: 'off', enterkeyhint: 'done', 'aria-label': slotName(slot, lang)});
    const notes = el('textarea', {rows: '2', maxlength: inputMaxLength(MAX_NOTES), placeholder: t('meal.notes'),
      'aria-label': t('meal.notes')});
    notes.value = entry && entry.notes ? entry.notes : '';
    const suggestions = el('div', {class: 'meal-suggestions', role: 'listbox'});
    const error = el('p', {class: 'message', role: 'alert'});
    const conflict = el('div', {class: 'meal-edit-actions'});
    const remember = (value) => {
      entry = value;
      const day = state.data.days.find((d) => d.date === date);
      if (entry) {
        day.entries[slot.id] = entry;
      } else {
        delete day.entries[slot.id];
      }
    };
    // force: replace whatever is there (after the user saw the conflict)
    const save = async (force = false) => {
      const draft = entryDraft(text.value, notes.value);
      error.textContent = '';
      conflict.replaceChildren();
      if (!draft.ok) {
        error.textContent = t(draft.error);
        return;
      }
      if (!force && !draftChanged(entry, draft)) {
        cancel();
        return;
      }
      const path = `${BASE}/entries/${date}/${encodeURIComponent(slot.id)}`;
      try {
        if (draft.remove) {
          await api('DELETE', path);
          remember(null);
        } else if (entry || force) {
          remember(await api('PUT', path, draft.body));
        } else {
          // the cell looked empty: create-only, never replace a meal another phone saved meanwhile
          remember(await api('PUT', path, draft.body, {headers: {'If-None-Match': '*'}}));
        }
        state.editing = null;
        message.textContent = '';
        showView();
      } catch (e) {
        if (e.status === 404 && draft.remove) {
          remember(null);
          state.editing = null;
          showView();
          return;
        }
        if (e.status === 409 && e.code === 'conflict' && e.current && e.current.text) {
          remember(e.current);
          error.textContent = t('meal.conflict.saved', {text: e.current.text});
          conflict.replaceChildren(
            el('button', {type: 'button', text: t('meal.copy.overwrite'), onclick: () => save(true)}),
            el('button', {type: 'button', class: 'link', text: t('meal.conflict.keep'), onclick: cancel}));
          return;
        }
        error.textContent = errorText(e);
      }
    };
    const cancel = () => {
      fetchSuggestions.cancel();
      state.editing = null;
      showView();
    };
    const fetchSuggestions = debounce(async () => {
      const q = text.value.trim();
      if (q.length < 2) {
        suggestions.replaceChildren();
        return;
      }
      try {
        const list = await api('GET', `${BASE}/suggestions?q=${encodeURIComponent(q)}&limit=8`);
        suggestions.replaceChildren(...visibleSuggestions(list, text.value).map((s) =>
          el('button', {type: 'button', class: 'link', role: 'option', text: s, onclick: () => {
            text.value = s;
            suggestions.replaceChildren();
            text.focus();
          }})));
      } catch (e) {
        suggestions.replaceChildren(); // autocomplete is optional
      }
    }, 250);
    text.addEventListener('input', fetchSuggestions);
    text.addEventListener('keydown', (event) => {
      if (event.key === 'Enter') {
        event.preventDefault();
        save();
      } else if (event.key === 'Escape') {
        cancel();
      }
    });
    const buttons = el('div', {class: 'meal-edit-actions'},
      el('button', {type: 'button', text: t('meal.save'), onclick: () => save()}),
      el('button', {type: 'button', class: 'link', text: t('meal.cancel'), onclick: cancel}),
      entry ? el('button', {type: 'button', class: 'link danger', text: t('meal.delete'), onclick: () => {
        text.value = '';
        save();
      }}) : null);
    row.replaceChildren(label, el('div', {class: 'meal-edit'}, text, suggestions, notes, error, conflict, buttons));
    row.cancel = cancel;
    row.hasChanges = () => {
      const draft = entryDraft(text.value, notes.value);
      return !draft.ok || draftChanged(entry, draft);
    };
    state.editing = row;
    text.focus();
  };
  showView();
  return row;
}

async function copyLastWeek(root, message, policy = 'fail') {
  message.textContent = '';
  const from = state.data.previous;
  if (!from) {
    return;
  }
  try {
    const result = await api('POST', `${BASE}/weeks/${state.data.week}/copy`, {from, policy});
    await renderMealPlan(root, state.data.week);
    const info = root.querySelector('.message');
    if (info) {
      info.classList.add('info');
      info.textContent = t('meal.copy.done', {count: result.written});
    }
  } catch (error) {
    if (error.status === 409 && error.code === 'conflict') {
      showConflicts(root, message, conflictList(error));
    } else {
      message.textContent = errorText(error);
    }
  }
}

function showConflicts(root, message, conflicts) {
  const lang = currentLanguage();
  const names = weekdays();
  const slots = Object.fromEntries(state.data.slots.map((s) => [s.id, slotName(s, lang)]));
  const dialog = el('section', {class: 'card meal-conflicts', role: 'alertdialog', 'aria-labelledby': 'meal-conflict-title'},
    el('h2', {id: 'meal-conflict-title', text: t('meal.copy.conflictTitle', {count: conflicts.length})}),
    el('ul', {}, conflicts.map((c) => el('li', {},
      el('b', {text: `${dayLabel(c.date, lang, names)} ${slots[c.slotId] || c.slotId}: `}),
      el('span', {text: t('meal.copy.conflictLine', {existing: c.existing, incoming: c.incoming})})))),
    el('div', {class: 'meal-edit-actions'},
      el('button', {type: 'button', text: t('meal.copy.overwrite'), onclick: () => copyLastWeek(root, message, 'overwrite')}),
      el('button', {type: 'button', class: 'link', text: t('meal.copy.skip'),
        onclick: () => copyLastWeek(root, message, 'skip-existing')}),
      el('button', {type: 'button', class: 'link', text: t('meal.cancel'), onclick: () => dialog.remove()})));
  const existing = root.querySelector('.meal-conflicts');
  if (existing) {
    existing.remove();
  }
  message.after(dialog);
  dialog.scrollIntoView({block: 'nearest'});
}

function slotSection(root) {
  const lang = currentLanguage();
  const details = el('details', {class: 'card meal-slot-admin'}, el('summary', {text: t('meal.slots.title')}));
  const message = el('p', {class: 'message', role: 'alert'});
  const reload = async () => {
    await renderMealPlan(root, state.week);
    const section = root.querySelector('.meal-slot-admin');
    if (section) {
      section.open = true;
    }
  };
  const run = async (action) => {
    message.textContent = '';
    try {
      await action();
      await reload();
    } catch (error) {
      message.textContent = error.code === 'slot_in_use' ? t('meal.slots.inUse')
        : error.code === 'slot_exists' ? t('meal.slots.exists') : errorText(error);
    }
  };
  const slots = state.data.slots;
  const list = el('ul', {class: 'meal-slot-list'});
  slots.forEach((slot, index) => {
    const move = (delta) => {
      const ids = slots.map((s) => s.id);
      [ids[index], ids[index + delta]] = [ids[index + delta], ids[index]];
      return run(() => api('PUT', `${BASE}/slots/order`, {ids}));
    };
    const de = el('input', {type: 'text', value: slot.name.de || '', maxlength: String(MAX_SLOT_NAME),
      'aria-label': t('meal.slots.nameDe')});
    const en = el('input', {type: 'text', value: slot.name.en || '', maxlength: String(MAX_SLOT_NAME),
      'aria-label': t('meal.slots.nameEn')});
    list.append(el('li', {class: 'meal-slot-item' + (slot.active ? '' : ' inactive')},
      el('div', {class: 'meal-slot-names'}, de, en),
      el('div', {class: 'meal-edit-actions'},
        el('button', {type: 'button', class: 'link', text: t('meal.slots.rename'),
          onclick: () => {
            const draft = slotNameDraft(de.value, en.value);
            if (!draft.ok) {
              message.textContent = t(draft.error);
              return;
            }
            run(() => api('PATCH', `${BASE}/slots/${encodeURIComponent(slot.id)}`, draft.body));
          }}),
        el('button', {type: 'button', class: 'link', 'aria-label': t('meal.slots.up'), text: '↑',
          disabled: index === 0, onclick: () => move(-1)}),
        el('button', {type: 'button', class: 'link', 'aria-label': t('meal.slots.down'), text: '↓',
          disabled: index === slots.length - 1, onclick: () => move(1)}),
        el('button', {type: 'button', class: 'link', text: t(slot.active ? 'meal.slots.deactivate' : 'meal.slots.activate'),
          onclick: () => run(() => api('PATCH', `${BASE}/slots/${encodeURIComponent(slot.id)}`, {active: !slot.active}))}),
        el('button', {type: 'button', class: 'link danger', text: t('meal.delete'), onclick: () => {
          if (window.confirm(t('meal.slots.deleteConfirm', {name: slotName(slot, lang)}))) {
            run(() => api('DELETE', `${BASE}/slots/${encodeURIComponent(slot.id)}`));
          }
        }}))));
  });
  const newDe = el('input', {type: 'text', maxlength: String(MAX_SLOT_NAME), placeholder: t('meal.slots.nameDe'), 'aria-label': t('meal.slots.nameDe')});
  const newEn = el('input', {type: 'text', maxlength: String(MAX_SLOT_NAME), placeholder: t('meal.slots.nameEn'), 'aria-label': t('meal.slots.nameEn')});
  const add = el('form', {class: 'meal-slot-add'}, newDe, newEn, el('button', {type: 'submit', text: t('meal.slots.add')}));
  add.addEventListener('submit', (event) => {
    event.preventDefault();
    const draft = slotNameDraft(newDe.value, newEn.value);
    if (!draft.ok) {
      message.textContent = t(draft.error);
      return;
    }
    run(() => api('POST', `${BASE}/slots`, draft.body));
  });
  details.append(el('p', {class: 'hint', text: t('meal.slots.hint')}), list, add, message);
  return details;
}

function attachSwipe(node, onSwipe) {
  let start = null;
  node.addEventListener('touchstart', (event) => {
    const touch = event.changedTouches[0];
    start = event.touches.length === 1 ? {x: touch.clientX, y: touch.clientY, time: Date.now()} : null;
  }, {passive: true});
  node.addEventListener('touchend', (event) => {
    if (!start || event.target.closest('input, textarea, .meal-edit')) {
      start = null;
      return;
    }
    const touch = event.changedTouches[0];
    const direction = swipeDirection(touch.clientX - start.x, touch.clientY - start.y, Date.now() - start.time);
    start = null;
    if (direction !== 0) {
      onSwipe(direction);
    }
  }, {passive: true});
}
