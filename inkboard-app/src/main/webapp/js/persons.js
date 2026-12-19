// Persons (household members): list, add, edit, reorder, delete with a usage check.
// User data is only ever set as text, never as HTML.
import {api} from './api.js';
import {t} from './i18n.js';
import {el, errorText, form, formsDirty, input} from './views.js';
import {setLeaveGuard} from './sections.js';

/** Short labels: at most 3 characters as the server counts them (code points, so an emoji is one). */
export const MAX_SHORT_LABEL = 3;

export function shortLabelTooLong(value) {
  return [...value.trim()].length > MAX_SHORT_LABEL;
}

function checkShortLabel(value) {
  if (shortLabelTooLong(value)) {
    throw {code: 'short_label_too_long'};
  }
}

/** Gray of a marker tone (0 black .. 15 white), as the Kindle shows it. */
export function toneColor(tone) {
  const value = Math.round((Number(tone) * 255) / 15);
  return `rgb(${value}, ${value}, ${value})`;
}

/** Badge that mimics the Kindle marker; decorative, the name is always shown next to it. */
export function personBadge(person) {
  const marker = person.marker || {tone: 8, style: 'outline'};
  const badge = el('span', {class: 'person-badge person-badge-' + marker.style, 'aria-hidden': 'true',
    text: person.shortLabel || '?'});
  badge.style.setProperty('--badge-tone', toneColor(marker.tone));
  const filled = ['solid', 'square', 'diamond'].includes(marker.style);
  badge.style.setProperty('--badge-text', filled && marker.tone <= 7 ? '#fff' : '#000');
  return badge;
}

/** The shared/household symbol. */
export function sharedBadge() {
  return el('span', {class: 'person-badge person-badge-shared', 'aria-hidden': 'true', text: '⌂'});
}

export function selectField(id, label, options, value) {
  const field = el('select', {id, name: id},
    options.map(([optionValue, text]) => el('option', {value: optionValue, text,
      selected: String(optionValue) === String(value)})));
  return {field, node: el('label', {for: id}, el('span', {text: label}), field)};
}

/** One select over the fixed marker set; markers of other persons are listed but disabled. */
function markerField(prefix, person, markers) {
  const id = prefix + '-marker';
  const field = el('select', {id, name: id},
    markers.map((m) => {
      const value = m.style + ':' + m.tone;
      const own = m.style === person.marker.style && m.tone === person.marker.tone;
      const taken = m.takenBy !== null && m.takenBy !== person.id;
      return el('option', {value, selected: own, disabled: taken && !own,
        text: t('persons.style.' + m.style) + ', ' + t('persons.tone', {tone: m.tone})
          + (m.tone === 0 ? ' – ' + t('persons.black') : '') + (m.tone === 15 ? ' – ' + t('persons.white') : '')
          + (taken ? ' (' + t('persons.taken') + ')' : '')});
    }));
  const preview = el('span', {class: 'marker-preview'});
  const update = () => {
    const [style, tone] = field.value.split(':');
    preview.replaceChildren(personBadge({shortLabel: person.shortLabel, marker: {style, tone: Number(tone)}}));
  };
  field.addEventListener('change', update);
  update();
  return {field, node: el('label', {for: id}, el('span', {text: t('persons.marker')}),
    el('span', {class: 'marker-row'}, preview, field)),
  value: () => {
    const [style, tone] = field.value.split(':');
    return {style, tone: Number(tone)};
  }};
}

function personEditor(person, markers, onSaved, onCancel) {
  const name = input('person-name-' + person.id, t('persons.name'), 'text', {maxlength: 100, value: person.name});
  const label = input('person-label-' + person.id, t('persons.shortLabel'), 'text',
    {maxlength: 12, value: person.shortLabel, autocapitalize: 'characters'});
  const marker = markerField('person-' + person.id, person, markers);
  const active = el('input', {type: 'checkbox', id: 'person-active-' + person.id, checked: person.active});
  const activeLabel = el('label', {class: 'check', for: 'person-active-' + person.id}, active,
    el('span', {text: t('persons.active')}));
  const node = form(t('persons.edit', {name: person.name}), [name.node, label.node, marker.node, activeLabel,
    el('button', {type: 'button', class: 'link', text: t('common.cancel'), onclick: onCancel})],
  t('common.save'), async () => {
    checkShortLabel(label.field.value);
    await api('PUT', '/admin/persons/' + encodeURIComponent(person.id), {
      name: name.field.value, shortLabel: label.field.value, marker: marker.value(), active: active.checked});
    await onSaved();
  });
  return node;
}

async function deletePerson(person, reload, message) {
  const usage = await api('GET', '/admin/persons/' + encodeURIComponent(person.id) + '/usage');
  const lang = document.documentElement.lang === 'en' ? 'en' : 'de';
  const lines = usage.usage.map((entry) => `• ${entry.count} ${entry.what[lang] || entry.what.de}: `
    + (entry.whenDeleted[lang] || entry.whenDeleted.de));
  let text = t('persons.deleteConfirm', {name: person.name});
  if (lines.length) {
    text += '\n\n' + t('persons.deleteUsage') + '\n' + lines.join('\n');
  }
  if (!confirm(text)) {
    return;
  }
  // items of modules without a "shared" notion: keep them as shared unless the admin wants them gone
  const items = lines.length && confirm(t('persons.deleteItemsToo')) ? 'delete' : 'shared';
  try {
    await api('DELETE', '/admin/persons/' + encodeURIComponent(person.id) + '?items=' + items);
    await reload();
  } catch (error) {
    message.textContent = errorText(error);
  }
}

export async function renderPersons(root) {
  const list = el('ul', {class: 'persons'});
  const message = el('p', {class: 'message', role: 'alert'});
  let persons = [];

  const move = async (index, delta) => {
    const ids = persons.map((p) => p.id);
    const [moved] = ids.splice(index, 1);
    ids.splice(index + delta, 0, moved);
    try {
      await api('PUT', '/admin/persons/order', {personIds: ids});
      await reload();
    } catch (error) {
      message.textContent = errorText(error);
    }
  };

  const card = (person, index) => {
    const item = el('li', {class: 'card person' + (person.active ? '' : ' inactive')});
    const show = () => item.replaceChildren(
      el('div', {class: 'person-head'}, personBadge(person), el('h2', {text: person.name}),
        person.active ? null : el('span', {class: 'badge', text: t('persons.inactive')})),
      el('p', {class: 'hint', text: t('persons.markerSummary', {tone: person.marker.tone,
        style: t('persons.style.' + person.marker.style)})}),
      el('div', {class: 'actions'},
        el('button', {type: 'button', class: 'link', text: '↑', 'aria-label': t('persons.up'),
          disabled: index === 0, onclick: () => move(index, -1)}),
        el('button', {type: 'button', class: 'link', text: '↓', 'aria-label': t('persons.down'),
          disabled: index === persons.length - 1, onclick: () => move(index, 1)}),
        el('button', {type: 'button', class: 'link', text: t('common.edit'),
          onclick: async () => {
            try {
              const markers = await api('GET', '/admin/persons/markers');
              item.replaceChildren(personEditor(person, markers, reload, show));
            } catch (error) {
              message.textContent = errorText(error);
            }
          }}),
        el('button', {type: 'button', class: 'link danger', text: t('common.delete'),
          onclick: () => deletePerson(person, reload, message)})));
    show();
    return item;
  };

  async function reload() {
    try {
      persons = await api('GET', '/admin/persons');
      list.replaceChildren(...(persons.length ? persons.map(card)
        : [el('li', {class: 'empty', text: t('persons.none')})]));
    } catch (error) {
      message.textContent = errorText(error);
    }
  }

  const name = input('new-person-name', t('persons.name'), 'text', {maxlength: 100, required: true});
  const label = input('new-person-label', t('persons.shortLabelOptional'), 'text',
    {maxlength: 12, autocapitalize: 'characters'});
  const createForm = form(t('persons.create'), [name.node, label.node,
    el('p', {class: 'hint', text: t('persons.markerHint')})], t('persons.createSubmit'), async () => {
    const body = {name: name.field.value};
    checkShortLabel(label.field.value);
    if (label.field.value.trim()) {
      body.shortLabel = label.field.value;
    }
    await api('POST', '/admin/persons', body);
    name.field.value = '';
    label.field.value = '';
    await reload();
  });
  root.replaceChildren(el('section', {}, el('h1', {text: t('persons.title')}),
    el('p', {class: 'hint', text: t('persons.intro')}), message, list), createForm);
  setLeaveGuard(() => formsDirty(root));
  await reload();
}
