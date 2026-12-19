// "Nachrichten / Messages" section of the web app: list (enabled toggle, schedule summary,
// addressees, thumbnail) and editor (title, tags, addressee persons, schedule, WYSIWYG content, live
// preview through the server's renderer). User data is only ever set as text, never as HTML. Plain HTTP,
// no secure-context APIs.
import {api, apiBinary} from '../js/api.js';
import {t, currentLanguage} from '../js/i18n.js';
import {personBadge} from '../js/persons.js';
import {addresseeOptions, addresseePayload, addresseePersons, toggleAddressee} from './addressees.js';
import {createRichEditor} from './rich-editor.js';
import {MAX_CHARACTERS, characterCount, isBlank, normalizeModel} from './rich-model.js';
import {DAYS, scheduleFromForm, summary} from './schedule.js';
import {warningTexts, warningsFromHeaders} from './warnings.js';
import {setLeaveGuard} from '../js/sections.js';
import {el} from '../js/views.js';
import {codePointLength, inputMaxLength} from '../js/text-limits.js';

/** MessageJson.MAX_TITLE_LENGTH, in code points. */
const MAX_TITLE = 100;

const PREVIEW_DELAY_MS = 450;
/** Preview sizes in grid cells of the default target (the widget's size on a page). */
const PRESETS = {small: {w: 4, h: 2}, medium: {w: 6, h: 4}, large: {w: 12, h: 6}};

function locale() {
  return currentLanguage() === 'en' ? 'en-GB' : 'de-DE';
}

function scheduleLabels() {
  return {
    always: t('messages.schedule.always'),
    from: t('messages.schedule.fromShort'),
    until: t('messages.schedule.untilShort'),
    dayName: (day) => t('messages.day.' + day),
  };
}

/** The server's field problems ({"title": "at most 100 characters"}) as list items. */
function problemList(error) {
  const fields = error && error.fields ? error.fields : {};
  const items = Object.entries(fields).map(([field, text]) => el('li', {}, el('code', {text: field}), ' ', text));
  return items.length ? el('ul', {class: 'problems'}, items) : null;
}

function errorText(error) {
  const text = t('error.' + (error && error.code));
  return text.startsWith('??') ? t('error.generic', {message: error && error.message ? error.message : '?'}) : text;
}

function showError(box, error) {
  box.replaceChildren(el('p', {text: errorText(error)}), problemList(error));
}

function thumbnailPath(message) {
  return `/api/admin/messages/${encodeURIComponent(message.id)}/preview.png?w=6&h=3&locale=${locale()}`
    + `&v=${encodeURIComponent(message.version)}`;
}

function messageCard(message, reload, root, persons) {
  const toggle = el('input', {type: 'checkbox', class: 'switch', 'aria-label': t('messages.enabled')});
  toggle.checked = message.enabled;
  const status = el('p', {class: 'message', role: 'alert'});
  toggle.addEventListener('change', async () => {
    toggle.disabled = true;
    try {
      await api('PATCH', '/admin/messages/' + encodeURIComponent(message.id), {enabled: toggle.checked});
      await reload();
    } catch (error) {
      toggle.checked = !toggle.checked;
      status.textContent = errorText(error);
    } finally {
      toggle.disabled = false;
    }
  });
  const badges = [];
  if (message.enabled && message.activeNow) badges.push(el('span', {class: 'badge badge-online', text: t('messages.activeNow')}));
  if (message.enabled && !message.activeNow) badges.push(el('span', {class: 'badge badge-late', text: t('messages.notNow')}));
  if (!message.enabled) badges.push(el('span', {class: 'badge badge-never_seen', text: t('messages.disabled')}));
  for (const tag of message.tags || []) badges.push(el('span', {class: 'badge tag', text: '#' + tag}));
  for (const person of addresseePersons(persons, message.addressees)) {
    badges.push(el('span', {class: 'badge addressee', title: t('messages.addressees')}, personBadge(person),
      el('span', {text: person.name})));
  }
  const open = () => { location.hash = '#/messages/' + encodeURIComponent(message.id); };
  return el('li', {class: 'card msg-card' + (message.enabled ? '' : ' msg-off')},
    el('button', {type: 'button', class: 'msg-thumb', 'aria-label': t('messages.edit') + ': ' + message.title, onclick: open},
      el('img', {src: thumbnailPath(message), alt: '', loading: 'lazy', width: 536, height: 264})),
    el('div', {class: 'msg-body'},
      el('div', {class: 'msg-head'},
        el('h2', {}, el('a', {href: '#/messages/' + encodeURIComponent(message.id), text: message.title})),
        el('label', {class: 'switch-label'}, toggle, el('span', {text: t('messages.enabled')}))),
      el('p', {class: 'hint', text: summary(message.schedule, scheduleLabels(), currentLanguage())}),
      el('div', {class: 'badges'}, badges),
      status));
}

export async function renderMessageList(root) {
  const list = el('ul', {class: 'msg-list'});
  const message = el('div', {class: 'message', role: 'alert'});
  const reload = async () => {
    try {
      const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
      const [messages, persons] = await Promise.all([
        api('GET', '/admin/messages' + (zone ? '?zone=' + encodeURIComponent(zone) : '')),
        api('GET', '/admin/persons').catch(() => []),
      ]);
      list.replaceChildren(...(messages.length
        ? messages.map((item) => messageCard(item, reload, root, persons))
        : [el('li', {class: 'empty', text: t('messages.none')})]));
    } catch (error) {
      showError(message, error);
    }
  };
  root.replaceChildren(el('section', {class: 'msg-section'},
    el('div', {class: 'section-head'},
      el('h1', {text: t('messages.title')}),
      el('a', {class: 'button', href: '#/messages/new', text: t('messages.new')})),
    el('p', {class: 'hint', text: t('messages.intro')}),
    message, list));
  await reload();
}

function field(label, control, hint) {
  return el('label', {class: 'field'}, el('span', {text: label}), control, hint ? el('small', {class: 'hint', text: hint}) : null);
}

/** Editor for a new (id null) or an existing message. */
export async function renderMessageEditor(root, id) {
  const status = el('div', {class: 'message', role: 'alert'});
  root.replaceChildren(el('p', {class: 'hint', text: t('messages.loading')}));
  let message = null;
  let targets = [];
  let knownTags = [];
  let persons = [];
  try {
    [message, targets, knownTags, persons] = await Promise.all([
      id ? api('GET', '/admin/messages/' + encodeURIComponent(id)) : Promise.resolve(null),
      api('GET', '/admin/targets').catch(() => []),
      api('GET', '/admin/messages/tags').catch(() => []),
      api('GET', '/admin/persons').catch(() => []),
    ]);
  } catch (error) {
    root.replaceChildren(el('section', {}, el('h1', {text: t('messages.title')}), status,
      el('a', {href: '#/messages', text: t('messages.back')})));
    showError(status, error);
    return;
  }
  let version = message ? message.version : null;
  let dirty = false;

  // --- fields
  // maxlength leaves room for surrogate pairs (emoji); the code-point check on save shows the dedicated message
  const title = el('input', {type: 'text', maxlength: inputMaxLength(MAX_TITLE), required: true, autocomplete: 'off',
    enterkeyhint: 'next'});
  title.value = message ? message.title : '';
  const tagList = el('datalist', {id: 'msg-tag-list'}, knownTags.map((tag) => el('option', {value: tag})));
  const tags = el('input', {type: 'text', list: 'msg-tag-list', autocomplete: 'off', autocapitalize: 'none',
    placeholder: t('messages.tagsPlaceholder')});
  tags.value = message ? (message.tags || []).join(', ') : '';
  const enabled = el('input', {type: 'checkbox', class: 'switch'});
  enabled.checked = message ? message.enabled : true;

  // --- addressees: one toggle chip per person (44 px tall, wraps on phones); none selected = for everybody
  let selectedAddressees = new Set(addresseePayload(persons, message ? message.addressees : []));
  const addresseeChips = addresseeOptions(persons, selectedAddressees).map((option) => {
    const box = el('input', {type: 'checkbox', value: option.id, name: 'addressee'});
    box.checked = option.selected;
    box.addEventListener('change', () => {
      selectedAddressees = toggleAddressee(selectedAddressees, option.id, box.checked);
      dirty = true;
      schedulePreview();
    });
    return el('label', {class: 'chip addressee-chip' + (option.inactive ? ' inactive' : '')}, box,
      personBadge(option.person), el('span', {text: option.person.name}),
      option.inactive ? el('small', {class: 'hint', text: t('messages.addresseeInactive')}) : null);
  });
  const addressees = el('fieldset', {class: 'addressees'},
    el('legend', {text: t('messages.addressees')}),
    addresseeChips.length
      ? el('div', {class: 'chips'}, addresseeChips)
      : el('p', {class: 'hint'}, t('messages.addresseesNoPersons') + ' ',
        el('a', {href: '#/persons', text: t('messages.addresseesPersonsLink')})),
    el('small', {class: 'hint', text: t('messages.addresseesHint')}));

  // --- schedule
  const schedule = message && message.schedule ? message.schedule : null;
  const scheduled = el('input', {type: 'checkbox', class: 'switch'});
  scheduled.checked = Boolean(schedule);
  const from = el('input', {type: 'date'});
  from.value = schedule && schedule.from ? schedule.from : '';
  const until = el('input', {type: 'date'});
  until.value = schedule && schedule.until ? schedule.until : '';
  const start = el('input', {type: 'text', inputmode: 'numeric', pattern: '\\d{2}:\\d{2}', placeholder: '06:00', maxlength: 5, size: 5});
  start.value = schedule && schedule.start ? schedule.start : '';
  const end = el('input', {type: 'text', inputmode: 'numeric', pattern: '\\d{2}:\\d{2}', placeholder: '09:00', maxlength: 5, size: 5});
  end.value = schedule && schedule.end ? schedule.end : '';
  const dayBoxes = DAYS.map((day) => {
    const box = el('input', {type: 'checkbox', value: day});
    box.checked = Boolean(schedule && schedule.days && schedule.days.includes(day));
    return {day, box, node: el('label', {class: 'day'}, box, el('span', {text: t('messages.day.' + day)}))};
  });
  const scheduleBody = el('div', {class: 'schedule-body'},
    el('div', {class: 'row'}, field(t('messages.schedule.from'), from), field(t('messages.schedule.until'), until)),
    el('fieldset', {class: 'days'}, el('legend', {text: t('messages.schedule.days')}), dayBoxes.map((d) => d.node)),
    el('div', {class: 'row'}, field(t('messages.schedule.start'), start), field(t('messages.schedule.end'), end, t('messages.schedule.endHint'))),
    el('p', {class: 'hint', text: t('messages.schedule.hint')}));
  const syncSchedule = () => { scheduleBody.hidden = !scheduled.checked; };
  syncSchedule();

  // --- content
  const counter = el('span', {class: 'counter', 'aria-live': 'polite'});
  const warnings = el('div', {class: 'warnings', 'aria-live': 'polite'});
  const editor = createRichEditor({t, label: t('messages.content'), onChange: () => {
    dirty = true;
    updateCounter();
    schedulePreview();
  }});
  editor.setModel(message ? message.content : {paragraphs: []});

  // --- preview
  const sizeSelect = el('select', {'aria-label': t('messages.preview.size')},
    el('option', {value: 'small', text: t('messages.preview.small')}),
    el('option', {value: 'medium', text: t('messages.preview.medium')}),
    el('option', {value: 'large', text: t('messages.preview.large')}),
    targets.map((target) => el('option', {value: 'target:' + target.id, text: t('messages.preview.target', {name: target.name})})));
  sizeSelect.value = 'medium';
  const previewImage = el('img', {class: 'preview-image', alt: t('messages.preview.alt')});
  const previewState = el('p', {class: 'hint preview-state', 'aria-live': 'polite'});
  let previewTimer = null;
  let previewAbort = null;
  let previewUrl = null;

  function updateCounter() {
    const count = characterCount(editor.getModel());
    counter.textContent = t('messages.counter', {count, max: MAX_CHARACTERS});
    counter.classList.toggle('over', count > MAX_CHARACTERS);
  }

  function schedulePreview() {
    clearTimeout(previewTimer);
    previewTimer = setTimeout(renderPreview, PREVIEW_DELAY_MS);
  }

  async function renderPreview() {
    if (!previewImage.isConnected) return;
    const model = editor.getModel();
    if (isBlank(model)) {
      previewState.textContent = t('messages.preview.empty');
      return;
    }
    const body = {content: model, locale: locale(), addressees: addresseePayload(persons, selectedAddressees)};
    if (sizeSelect.value.startsWith('target:')) {
      const target = targets.find((item) => 'target:' + item.id === sizeSelect.value);
      body.targetId = target.id;
      body.w = 12;
      body.h = Math.min(40, target.grid && target.grid.rows ? target.grid.rows : 16);
    } else {
      Object.assign(body, PRESETS[sizeSelect.value] || PRESETS.medium);
    }
    if (previewAbort) previewAbort.abort();
    previewAbort = new AbortController();
    previewState.textContent = t('messages.preview.rendering');
    try {
      const {blob, headers} = await apiBinary('POST', '/admin/messages/preview.png', body, previewAbort.signal);
      if (previewUrl) URL.revokeObjectURL(previewUrl);
      previewUrl = URL.createObjectURL(blob);
      previewImage.src = previewUrl;
      previewState.textContent = '';
      showWarnings(warningsFromHeaders(headers));
    } catch (error) {
      if (error && error.name === 'AbortError') return;
      previewState.textContent = '';
      warnings.replaceChildren(el('div', {class: 'warning'}, el('p', {text: t('messages.preview.failed')}), problemList(error)));
    }
  }

  /** Shows the API's warnings (accepted, but changed or not fully drawable) below the editor. */
  function showWarnings(list) {
    const texts = warningTexts(list, t);
    warnings.replaceChildren(...texts.map((text) => el('p', {class: 'warning', text})));
    return texts.length;
  }

  // --- save, delete
  const save = el('button', {type: 'submit', text: t('messages.save')});
  const remove = id ? el('button', {type: 'button', class: 'link danger', text: t('messages.delete')}) : null;
  const cancel = el('a', {class: 'button link', href: '#/messages', text: t('messages.back')});

  function payload() {
    const {schedule: scheduleJson, problems} = scheduleFromForm({
      enabled: scheduled.checked, from: from.value, until: until.value, start: start.value, end: end.value,
      days: dayBoxes.filter((d) => d.box.checked).map((d) => d.day),
    });
    const body = {
      title: title.value.trim(),
      enabled: enabled.checked,
      tags: tags.value.split(',').map((tag) => tag.trim()).filter(Boolean),
      addressees: addresseePayload(persons, selectedAddressees),
      schedule: scheduleJson,
      content: normalizeModel(editor.getModel()),
    };
    if (version !== null) body.version = version;
    return {body, problems};
  }

  const form = el('form', {class: 'msg-editor', novalidate: true},
    el('div', {class: 'section-head'},
      el('h1', {text: id ? t('messages.editTitle') : t('messages.newTitle')}), cancel),
    el('div', {class: 'card fields'},
      field(t('messages.titleLabel'), title),
      field(t('messages.tags'), tags, t('messages.tagsHint')), tagList,
      addressees,
      el('label', {class: 'switch-label'}, enabled, el('span', {text: t('messages.enabled')}))),
    el('div', {class: 'card content'},
      el('div', {class: 'content-head'}, el('span', {class: 'label', text: t('messages.content')}), counter),
      editor.element, warnings),
    el('div', {class: 'card preview'},
      el('div', {class: 'content-head'}, el('span', {class: 'label', text: t('messages.preview.title')}), sizeSelect),
      el('div', {class: 'preview-frame'}, previewImage), previewState),
    el('div', {class: 'card schedule'},
      el('label', {class: 'switch-label'}, scheduled, el('span', {text: t('messages.schedule.enable')})), scheduleBody),
    status,
    el('div', {class: 'actions sticky-actions'}, remove, save));

  for (const input of [title, tags, enabled, scheduled, from, until, start, end, ...dayBoxes.map((d) => d.box)]) {
    input.addEventListener('input', () => { dirty = true; });
    input.addEventListener('change', () => { dirty = true; syncSchedule(); });
  }
  sizeSelect.addEventListener('change', renderPreview);

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    status.replaceChildren();
    const {body, problems} = payload();
    if (!body.title) {
      status.replaceChildren(el('p', {text: t('messages.titleRequired')}));
      title.focus();
      return;
    }
    if (codePointLength(body.title) > MAX_TITLE) {
      status.replaceChildren(el('p', {text: t('messages.titleTooLong', {max: MAX_TITLE})}));
      title.focus();
      return;
    }
    if (isBlank(body.content)) {
      status.replaceChildren(el('p', {text: t('messages.contentRequired')}));
      editor.focus();
      return;
    }
    if (Object.keys(problems).length) {
      status.replaceChildren(el('p', {text: t('messages.schedule.invalid')}),
        el('ul', {class: 'problems'}, Object.entries(problems).map(([key, code]) =>
          el('li', {text: t('messages.schedule.problem.' + code)}))));
      return;
    }
    save.disabled = true;
    try {
      const saved = id
        ? await api('PUT', '/admin/messages/' + encodeURIComponent(id), body)
        : await api('POST', '/admin/messages', body);
      dirty = false;
      version = saved.version;
      if (!id) {
        // the editor stays open on warnings: further saves update the new message
        id = saved.id;
        history.replaceState(null, '', '#/messages/' + encodeURIComponent(id));
      }
      if (!showWarnings(saved.warnings)) {
        location.hash = '#/messages';
        return;
      }
      // saved, but the server changed or cannot fully draw the content: show what is stored, stay here
      editor.setModel(saved.content);
      updateCounter();
      status.replaceChildren(el('p', {text: t('messages.savedWithWarnings')}),
        el('a', {class: 'button link', href: '#/messages', text: t('messages.back')}));
      renderPreview();
    } catch (error) {
      if (error.status === 409 && error.current) {
        const reloadButton = el('button', {type: 'button', class: 'link', text: t('messages.conflictReload'),
          onclick: () => renderMessageEditor(root, id)});
        status.replaceChildren(el('p', {text: t('messages.conflict')}), reloadButton);
      } else {
        showError(status, error);
      }
    } finally {
      save.disabled = false;
    }
  });

  if (remove) {
    remove.addEventListener('click', async () => {
      if (!confirm(t('messages.deleteConfirm', {title: message.title}))) return;
      try {
        await api('DELETE', '/admin/messages/' + encodeURIComponent(id));
        dirty = false;
        location.hash = '#/messages';
      } catch (error) {
        showError(status, error);
      }
    });
  }

  root.replaceChildren(form);
  // the shell asks before a nav link, a language switch or a reload drops the draft (the "back" link included)
  setLeaveGuard(() => dirty);
  updateCounter();
  if (message && message.warnings) showWarnings(message.warnings);
  renderPreview();
  if (!id) title.focus();
}
