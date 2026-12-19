// Tags as chips: the current tags (each chip removes itself on tap), a text field with suggestions and "Hinzufügen".
// The value lives in a hidden input `name` (comma separated), so the save bar tracks it and "Verwerfen" restores it.
// Text typed but not yet confirmed counts as well (it is in the hidden value while typed, so "Speichern" saves it
// and the save bar appears); it becomes a chip on Enter, on a comma (from the `input` event: Android keyboards
// report soft keys as 'Unidentified' in keydown), on "Hinzufügen" and when the field loses focus.
// Promotion candidate for the shared components (a "chip input").

import { h, icon, uid } from '../../components/index.js';
import { normalizeTag, parseTags, LIMITS } from './model.js';

/**
 * @param {object} ctx page context (strings)
 * @param {{name: string, value: string[], suggestions?: string[]}} o
 * @returns {HTMLElement & {setValue: (tags: string[]) => void, getValue: () => string[]}}
 */
export function tagEditor(ctx, o) {
  let tags = parseTags((o.value ?? []).join(','));
  const hidden = h('input', { type: 'hidden', name: o.name, value: tags.join(',') });
  const inputId = uid('photos-tag');
  const listId = uid('photos-tag-list');
  const hintId = `${inputId}-hint`;
  const chips = h('ul', { class: 'photos-tags', 'aria-label': ctx.t('photos.tags.current') });
  const input = h('input', {
    class: 'ui-input', id: inputId, type: 'text', list: listId, autocomplete: 'off', enterkeyhint: 'enter',
    maxlength: String(LIMITS.tag), 'aria-describedby': hintId, placeholder: ctx.t('photos.tags.placeholder'),
  });
  const addBtn = h('button', { type: 'button', class: 'ui-btn is-secondary photos-tag-add' }, icon('plus-lg'), h('span', { text: ctx.t('common.add') }));
  const status = h('p', { class: 'visually-hidden', role: 'status', 'aria-live': 'polite' });
  const datalist = h('datalist', { id: listId });

  /** Tags plus the text typed but not yet confirmed (as it would be saved now). */
  const effective = () => [...tags, ...parseTags(input.value).filter((t) => !tags.includes(t))].slice(0, LIMITS.tags);
  function sync(announce) {
    hidden.value = effective().join(',');
    chips.replaceChildren(...tags.map((tag) => h('li', {},
      h('button', {
        type: 'button', class: 'photos-tag', 'aria-label': ctx.t('photos.tags.remove', { tag }),
        on: { click: (e) => {
          const index = tags.indexOf(tag);
          set(tags.filter((t) => t !== tag), ctx.t('photos.tags.removed', { tag }));
          // focus stays in the list: the next chip, else the text field
          const next = chips.querySelectorAll('.photos-tag')[Math.min(index, tags.length - 1)];
          (next ?? input).focus();
          e.preventDefault();
        } },
      }, h('span', { text: tag }), icon('x-lg')))));
    chips.hidden = !tags.length;
    datalist.replaceChildren(...(o.suggestions ?? []).filter((s) => !tags.includes(s)).map((s) => h('option', { value: s })));
    addBtn.disabled = tags.length >= LIMITS.tags;
    if (announce) status.textContent = announce;
  }
  function set(next, announce) {
    tags = next;
    sync(announce);
    hidden.dispatchEvent(new Event('input', { bubbles: true }));
    hidden.dispatchEvent(new Event('change', { bubbles: true }));
  }
  function addFromInput() {
    const fresh = parseTags(input.value).filter((t) => !tags.includes(t));
    input.value = '';
    if (!fresh.length) {
      sync();
      return;
    }
    const next = [...tags, ...fresh].slice(0, LIMITS.tags);
    set(next, ctx.t('photos.tags.added', { tag: fresh.join(', ') }));
  }
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      addFromInput();
    } else if (e.key === 'Backspace' && !input.value && tags.length) {
      set(tags.slice(0, -1), ctx.t('photos.tags.removed', { tag: tags[tags.length - 1] }));
    }
  });
  input.addEventListener('input', () => {
    const text = input.value;
    const cut = text.lastIndexOf(',');
    if (cut >= 0) {
      // everything before the last comma becomes chips, the rest stays in the field
      const fresh = parseTags(text.slice(0, cut)).filter((t) => !tags.includes(t));
      input.value = text.slice(cut + 1).replace(/^\s+/, '');
      if (fresh.length) {
        set([...tags, ...fresh].slice(0, LIMITS.tags), ctx.t('photos.tags.added', { tag: fresh.join(', ') }));
        return;
      }
    }
    // the pending text is part of the value: the save bar sees it, "Speichern" saves it
    hidden.value = effective().join(',');
  });
  // leaving the field (or picking a suggestion from the list, no Enter on phones) confirms the text
  input.addEventListener('change', () => {
    if (normalizeTag(input.value)) addFromInput();
  });
  addBtn.addEventListener('click', addFromInput);
  hidden.addEventListener('ui-reset', () => {
    input.value = '';
    tags = parseTags(hidden.value);
    sync();
  });
  sync();

  const el = h('div', { class: 'ui-field photos-tagfield' },
    h('label', { class: 'ui-label', for: inputId, text: ctx.t('photos.tags.label') }),
    chips,
    h('div', { class: 'photos-tag-entry' }, input, addBtn),
    h('p', { class: 'ui-hint', id: hintId, text: ctx.t('photos.tags.hint') }),
    datalist, hidden, status);
  el.setValue = (next) => {
    input.value = '';
    tags = parseTags((next ?? []).join(','));
    sync();
  };
  el.getValue = () => effective();
  return el;
}
