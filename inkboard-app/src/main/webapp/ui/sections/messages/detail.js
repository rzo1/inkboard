// Detail page of a message ('#/messages/new', '#/messages/<id>'): the existing rich-text editor of the old app
// (messages/rich-editor.js, unchanged; its toolbar gets the new theme and icons here), a live preview through the
// server's renderer, title, enabled switch, tags with suggestions, addressee persons, schedule (date range, weekdays,
// time window with the own time field, 24:00 allowed as the end) and the danger zone. A save bar tracks every field,
// the text included (a hidden input holds the document model as JSON).
import {
  h, icon, uid, field, checkbox, help, group, loadInto, saveBar, weekdayPicker, timeField, personMarker,
  dangerZone, toast, setFieldError, formAlert, clearErrors, wireValidation, errorText, fetchPng,
} from '../../components/index.js';
import { createRichEditor } from '../../../messages/rich-editor.js';
import {
  MAX_CHARACTERS, MAX_TITLE, addTag, addresseeOptions, buildPayload, characterCount, formatTags, isBlank,
  normalizeModel, parseTags, previewBody, scheduleSummary, serverProblems, tagProblem, tagSuggestions, warningTexts,
  warningsFromHeaders, codePoints,
} from './model.js';

const API = '/api/admin/messages';
const enc = encodeURIComponent;
const PREVIEW_DELAY_MS = 450;

/** Icons for the editor's toolbar buttons (the component draws text glyphs; the new theme uses the icon sprite). */
const TOOL_ICONS = {
  bold: 'type-bold', italic: 'type-italic', underline: 'type-underline', bullet: 'list-ul',
  'align:left': 'text-left', 'align:center': 'text-center', 'align:right': 'text-right',
};

/** Restyles the toolbar of the existing editor: icons from the sprite, the size buttons keep their S/M/L/XL. */
function themeToolbar(editorEl) {
  for (const b of editorEl.querySelectorAll('.rt-toolbar button[data-command]')) {
    const key = b.dataset.value ? `${b.dataset.command}:${b.dataset.value}` : b.dataset.command;
    const name = TOOL_ICONS[key] ?? TOOL_ICONS[b.dataset.command];
    if (name) b.replaceChildren(icon(name));
  }
}

/**
 * @param {object} ctx page context
 * @param {string|null} id null for a new message
 */
export async function renderDetail(ctx, id) {
  const isNew = id === null;
  const body = ctx.page({ title: ctx.t(isNew ? 'messages.newTitle' : 'messages.editTitle') });
  body.classList.add('messages-page', 'messages-detail');
  await loadInto(body, () => Promise.all([
    isNew ? Promise.resolve(null) : ctx.api.request('GET', `${API}/${enc(id)}`, { query: { zone: ctx.timeZone }, signal: ctx.signal }),
    ctx.data.persons().catch(() => []),
    ctx.data.targets().catch(() => []),
    ctx.api.request('GET', `${API}/tags`, { signal: ctx.signal }).catch(() => []),
  ]), ([message, persons, targets, knownTags]) => buildForm(ctx, body, { id, message, persons, targets, knownTags }),
  { signal: ctx.signal, rows: 6 });
}

function buildForm(ctx, body, { id: initialId, message, persons, targets, knownTags }) {
  const { t } = ctx;
  let id = initialId;
  let version = message ? message.version : null;
  if (message) ctx.setTitle(message.title);

  const form = h('form', { class: 'messages-form', novalidate: true });
  wireValidation(form);

  // ------------------------------------------------------------------ text (rich editor)
  const counterId = uid('messages-counter');
  const contentLabelId = uid('messages-content-label');
  const contentInput = h('input', { type: 'hidden', name: 'content' });
  const counter = h('span', { class: 'messages-counter', id: counterId, 'aria-live': 'polite' });
  const contentError = h('p', { class: 'ui-error messages-content-error', id: uid('messages-content-error'), hidden: true });
  const warnings = h('div', { class: 'messages-warnings', role: 'status', 'aria-live': 'polite' });
  const editor = createRichEditor({
    t: (key, p) => t(key, p),
    label: t('messages.content'),
    onChange: () => {
      syncContent(true);
      schedulePreview();
    },
  });
  themeToolbar(editor.element);
  editor.area.setAttribute('aria-describedby', counterId);
  editor.area.setAttribute('aria-labelledby', contentLabelId);
  editor.setModel(message ? message.content : { paragraphs: [] });

  /** Writes the editor's model into the hidden input (tracked by the save bar); `notify` marks the form changed. */
  function syncContent(notify) {
    const model = normalizeModel(editor.getModel());
    const json = JSON.stringify(model);
    const count = characterCount(model);
    counter.textContent = t('messages.counter', { count, max: MAX_CHARACTERS });
    counter.classList.toggle('is-over', count > MAX_CHARACTERS);
    if (contentInput.value !== json) {
      contentInput.value = json;
      if (notify) contentInput.dispatchEvent(new Event('input', { bubbles: true }));
    }
    if (!contentError.hidden && !isBlank(model) && count <= MAX_CHARACTERS) showContentError(null);
  }
  // "Verwerfen" of the save bar restores the hidden input: draw the restored document
  contentInput.addEventListener('ui-reset', () => {
    try {
      editor.setModel(JSON.parse(contentInput.value || '{"paragraphs":[]}'));
    } catch {
      editor.setModel({ paragraphs: [] });
    }
    syncContent(false);
    schedulePreview();
  });

  function showContentError(text) {
    contentError.hidden = !text;
    contentError.replaceChildren(...(text ? [icon('exclamation-circle-fill'), h('span', { text })] : []));
    const describedBy = [text ? contentError.id : null, counterId].filter(Boolean).join(' ');
    editor.area.setAttribute('aria-describedby', describedBy);
    if (text) editor.area.setAttribute('aria-invalid', 'true');
    else editor.area.removeAttribute('aria-invalid');
  }

  const textGroup = group({
    title: t('messages.group.text'),
    class: 'messages-text-group',
    children: h('div', { class: 'messages-card' }, h('div', { class: 'ui-field messages-content' },
      h('div', { class: 'messages-content-head' },
        h('span', { class: 'ui-label', id: contentLabelId, text: t('messages.content') }), counter),
      editor.element, contentInput, contentError, warnings,
      help(t('messages.content.help')))),
  });

  // ------------------------------------------------------------------ preview
  const sizeField = field({
    name: 'previewSize', label: t('messages.preview.size'), as: 'select', value: 'medium',
    attrs: { 'data-untracked': '' },
    options: [
      { value: 'small', label: t('messages.preview.small') },
      { value: 'medium', label: t('messages.preview.medium') },
      { value: 'large', label: t('messages.preview.large') },
      ...targets.map((target) => ({ value: `target:${target.id}`, label: t('messages.preview.target', { name: target.name }) })),
    ],
  });
  const previewImg = h('img', { class: 'messages-preview-img', alt: t('messages.preview.alt'), hidden: true });
  const previewState = h('p', { class: 'messages-preview-state', 'aria-live': 'polite' });
  const previewFrame = h('div', { class: 'messages-preview-frame' }, previewImg, previewState);
  const previewGroup = group({
    title: t('messages.preview.title'),
    class: 'messages-preview-group',
    children: h('div', { class: 'messages-card' }, sizeField, previewFrame,
      h('p', { class: 'ui-hint', text: t('messages.preview.hint') })),
  });
  let previewTimer = null;
  let previewAbort = null;
  let previewUrl = null;
  sizeField.control.addEventListener('change', () => renderPreview());

  // ------------------------------------------------------------------ details: title, enabled, tags
  const titleField = field({
    name: 'title', label: t('messages.titleLabel'), required: true, value: message ? message.title : '',
    hint: t('messages.titleHint'),
    attrs: { autocomplete: 'off', enterkeyhint: 'next', maxlength: String(MAX_TITLE * 2) },
    validate: (v) => (codePoints(v.trim()) > MAX_TITLE ? t('messages.problem.titleTooLong', { max: MAX_TITLE }) : null),
  });
  const enabledField = checkbox({ name: 'enabled', label: t('messages.enabled'), checked: message ? message.enabled : true, switch: true, hint: t('messages.enabledHint') });
  const tagsField = field({
    name: 'tags', label: t('messages.tags'), value: message ? formatTags(message.tags) : '',
    hint: t('messages.tagsHint'),
    attrs: { autocomplete: 'off', autocapitalize: 'none', spellcheck: 'false', placeholder: t('messages.tagsPlaceholder') },
    validate: (v) => {
      const p = tagProblem(parseTags(v));
      return p ? t(`messages.problem.tags.${p.code}`, { tag: p.tag ?? '', max: p.code === 'count' ? 10 : 30 }) : null;
    },
  });
  const suggestions = h('div', { class: 'messages-suggest', role: 'group', 'aria-label': t('messages.tagsSuggest') });
  function drawSuggestions() {
    const open = tagSuggestions(knownTags, parseTags(tagsField.control.value));
    suggestions.hidden = open.length === 0;
    suggestions.replaceChildren(...open.map((tag) => h('button', {
      type: 'button', class: 'ui-chip is-action messages-suggest-chip', 'aria-label': t('messages.tagsAdd', { tag }),
      on: { click: () => {
        tagsField.control.value = addTag(tagsField.control.value, tag);
        tagsField.control.dispatchEvent(new Event('input', { bubbles: true }));
        tagsField.control.focus();
      } },
    }, icon('plus'), h('span', { text: tag }))));
  }
  tagsField.control.addEventListener('input', drawSuggestions);
  tagsField.control.addEventListener('ui-reset', drawSuggestions);
  tagsField.append(suggestions);
  drawSuggestions();
  const detailsGroup = group({
    title: t('messages.group.details'),
    children: h('div', { class: 'messages-card ui-stack' }, titleField, enabledField, tagsField),
  });

  // ------------------------------------------------------------------ addressees
  const options = addresseeOptions(persons, message ? message.addressees : []);
  const addresseeLegendId = uid('messages-for');
  const addresseeBoxes = [];
  const addressees = h('fieldset', { class: 'ui-field messages-addressees', 'aria-labelledby': addresseeLegendId },
    h('legend', { class: 'visually-hidden', id: addresseeLegendId, text: t('messages.addressees') }),
    options.length
      ? h('div', { class: 'messages-chips' }, options.map((option) => {
        const box = h('input', { type: 'checkbox', class: 'visually-hidden messages-chip-input', name: 'addressees', value: option.id, checked: option.selected, dataset: { group: '' } });
        addresseeBoxes.push(box);
        box.addEventListener('change', schedulePreview);
        return h('label', { class: ['messages-chip', option.inactive && 'is-inactive'] },
          box, personMarker(option.person, { size: 'sm' }), h('span', { text: option.person.name }),
          option.inactive ? h('span', { class: 'messages-chip-note', text: t('messages.addresseeInactive') }) : null,
          icon('check-lg', { class: 'messages-chip-check' }));
      }))
      : h('p', { class: 'messages-none' }, h('span', { text: `${t('messages.addresseesNoPersons')} ` }),
        h('a', { href: ctx.href('persons'), text: t('messages.addresseesPersonsLink') })));
  const addresseeGroup = group({
    title: t('messages.addressees'),
    footer: t('messages.addresseesHint'),
    children: h('div', { class: 'messages-card' }, addressees),
  });
  const checkedAddressees = () => addresseeBoxes.filter((b) => b.checked).map((b) => b.value);

  // ------------------------------------------------------------------ schedule
  const schedule = message && message.schedule ? message.schedule : null;
  const scheduledField = checkbox({ name: 'scheduled', label: t('messages.schedule.enable'), checked: Boolean(schedule), switch: true });
  const fromField = field({ name: 'from', label: t('messages.schedule.from'), type: 'date', value: schedule?.from ?? '' });
  const untilField = field({
    name: 'until', label: t('messages.schedule.until'), type: 'date', value: schedule?.until ?? '', hint: t('messages.schedule.untilHint'),
    validate: (v) => (v && fromField.control.value && v < fromField.control.value ? t('messages.schedule.problem.order') : null),
  });
  const days = weekdayPicker({ name: 'days', label: t('messages.schedule.days'), value: schedule?.days ?? [] });
  const startField = timeField({ name: 'start', label: t('messages.schedule.start'), value: schedule?.start ?? '' });
  const endField = timeField({ name: 'end', label: t('messages.schedule.end'), value: schedule?.end ?? '', allow24: true, hint: t('messages.schedule.endHint') });
  const summary = h('p', { class: 'messages-summary', 'aria-live': 'polite' });
  const scheduleBody = h('div', { class: 'messages-schedule-body ui-stack' },
    h('div', { class: 'ui-fields-2' }, fromField, untilField),
    days,
    h('div', { class: 'ui-fields-2' }, startField, endField),
    summary);
  function syncSchedule() {
    const on = scheduledField.control.checked;
    scheduleBody.hidden = !on;
    const s = {
      from: fromField.control.value || null,
      until: untilField.control.value || null,
      days: days.getValue(),
      start: startField.getValue() || null,
      end: endField.getValue() || null,
    };
    summary.replaceChildren(icon('clock'), h('span', { text: t('messages.schedule.summary', { text: scheduleSummary(on ? s : null, { fmt: ctx.fmt, t }) }) }));
  }
  const scheduleGroup = group({
    title: t('messages.group.schedule'),
    footer: t('messages.schedule.hint'),
    children: h('div', { class: 'messages-card ui-stack' }, scheduledField, scheduleBody),
  });
  for (const ev of ['input', 'change', 'ui-reset']) scheduleGroup.addEventListener(ev, syncSchedule);
  syncSchedule();

  // ------------------------------------------------------------------ danger zone
  const danger = id ? dangerZone({
    actions: [{
      label: t('messages.delete'),
      description: t('messages.deleteHint'),
      confirm: {
        title: t('messages.deleteTitle'),
        message: t('messages.deleteConfirm', { title: message.title }),
        confirmLabel: t('messages.delete'),
      },
      run: async () => {
        await ctx.api.request('DELETE', `${API}/${enc(id)}`);
        bar.reset();
        toast(t('messages.deleted', { title: titleField.control.value.trim() || message.title }), { kind: 'success' });
        await ctx.back(ctx.href('messages'));
      },
    }],
  }) : null;

  // ------------------------------------------------------------------ layout
  // phones: one column in this order (the preview right under the text); desktop: the preview sticks in a second
  // column next to the form (messages.css)
  // a new message has no danger zone: append only real nodes (append(null) would add the text "null")
  form.append(...[h('div', { class: 'messages-layout' }, textGroup, previewGroup, detailsGroup, addresseeGroup, scheduleGroup), danger].filter(Boolean));
  body.append(form);

  // ------------------------------------------------------------------ preview rendering
  function schedulePreview() {
    clearTimeout(previewTimer);
    previewTimer = setTimeout(renderPreview, PREVIEW_DELAY_MS);
  }

  function showWarnings(list) {
    const texts = warningTexts(list, t);
    warnings.replaceChildren(...texts.map((text) => h('p', { class: 'messages-warning' }, icon('exclamation-triangle-fill'), h('span', { text }))));
    return texts.length;
  }

  async function renderPreview() {
    clearTimeout(previewTimer);
    if (!form.isConnected || ctx.signal.aborted) return;
    const model = editor.getModel();
    if (isBlank(model)) {
      previewImg.hidden = true;
      previewState.textContent = t('messages.preview.empty');
      return;
    }
    previewAbort?.abort();
    const abort = new AbortController();
    previewAbort = abort;
    previewFrame.setAttribute('aria-busy', 'true');
    previewState.textContent = t('messages.preview.rendering');
    try {
      const { url, headers } = await fetchPng(ctx, 'POST', `${API}/preview.png`, {
        body: previewBody({ content: model, lang: ctx.lang, addressees: checkedAddressees(), size: sizeField.control.value, targets }),
        signal: abort.signal,
      });
      if (abort.signal.aborted || ctx.signal.aborted) {
        URL.revokeObjectURL(url);
        return;
      }
      if (previewUrl) URL.revokeObjectURL(previewUrl);
      previewUrl = url;
      previewImg.src = url;
      previewImg.hidden = false;
      previewState.textContent = '';
      showWarnings(warningsFromHeaders(headers));
    } catch (err) {
      if (err?.name === 'AbortError' || abort.signal.aborted) return;
      previewState.textContent = `${t('messages.preview.failed')} ${errorText(err)}`;
    } finally {
      if (previewAbort === abort) previewFrame.removeAttribute('aria-busy');
    }
  }

  // ------------------------------------------------------------------ save
  function values() {
    return {
      title: titleField.control.value,
      enabled: enabledField.control.checked,
      tags: tagsField.control.value,
      addressees: checkedAddressees(),
      scheduled: scheduledField.control.checked,
      from: fromField.control.value,
      until: untilField.control.value,
      days: days.getValue(),
      start: startField.getValue() ?? startField.control.value,
      end: endField.getValue() ?? endField.control.value,
      content: editor.getModel(),
    };
  }

  const controlOf = (name) => (name ? form.querySelector(`[name="${CSS.escape(name)}"]`) : null);

  /** Shows problems ({name, text}) inline; returns false (the save bar stays). */
  function showProblems(problems) {
    const rest = [];
    let first = null;
    for (const p of problems) {
      if (p.name === 'content') {
        showContentError(p.text);
        first ??= editor.area;
        continue;
      }
      const control = controlOf(p.name);
      if (control && control.type !== 'hidden') {
        setFieldError(control, p.text);
        first ??= control;
      } else if (p.name === 'days') {
        setFieldError(days.querySelector('button'), p.text);
        first ??= days.querySelector('button');
      } else rest.push(p.text);
    }
    formAlert(form, rest.length ? rest.join(' ') : null);
    if (first) first.focus();
    else form.querySelector('.ui-form-alert')?.scrollIntoView({ block: 'center' });
    return false;
  }

  async function save() {
    showContentError(null);
    const { body: payload, problems } = buildPayload(values(), persons, version);
    const local = Object.entries(problems).map(([name, key]) => ({ name, text: t(key, { max: name === 'title' ? MAX_TITLE : MAX_CHARACTERS, tag: '' }) }));
    if (local.length) return showProblems(local);
    let saved;
    try {
      saved = id
        ? await ctx.api.request('PUT', `${API}/${enc(id)}`, { body: payload, query: { zone: ctx.timeZone } })
        : await ctx.api.request('POST', API, { body: payload, query: { zone: ctx.timeZone } });
    } catch (err) {
      if (err?.kind === 'validation' && err.fields && Object.keys(err.fields).length) {
        clearErrors(form);
        return showProblems(serverProblems(err).map((p) => ({
          name: p.name,
          text: p.key ? t(p.key, { max: p.name === 'title' ? MAX_TITLE : MAX_CHARACTERS, tag: '' }) : `${t('common.validation.invalid')} (${p.text})`,
        })));
      }
      if (err?.kind === 'conflict' && err.current) {
        toast(t('messages.conflict'), {
          kind: 'error',
          action: { label: t('messages.conflictReload'), run: () => {
            bar.reset();
            ctx.rerender();
          } },
        });
        return false;
      }
      if (err?.kind === 'not_found') {
        toast(t('messages.gone'), { kind: 'error' });
        return false;
      }
      throw err;
    }
    version = saved.version;
    const warned = (saved.warnings ?? []).length && warningTexts(saved.warnings, t).length;
    if (!id) {
      id = String(saved.id);
      bar.reset();
      if (warned) {
        toast(t('messages.savedWithWarnings'), { kind: 'info' });
        await ctx.go(ctx.href('messages', id));
      } else {
        await ctx.back(ctx.href('messages'));
      }
      return true;
    }
    // what the server stored (normalized tags, the document as it will be drawn)
    titleField.control.value = saved.title;
    tagsField.control.value = formatTags(saved.tags);
    drawSuggestions();
    editor.setModel(saved.content);
    syncContent(false);
    showWarnings(saved.warnings);
    ctx.current()?.setTitle(saved.title);
    if (warned) toast(t('messages.savedWithWarnings'), { kind: 'info' });
    schedulePreview();
    return true;
  }

  const bar = saveBar({ form, ctx, onSave: save, onDiscard: () => {
    clearErrors(form);
    showContentError(null);
    syncSchedule();
  } });
  syncContent(false);
  bar.reset();

  ctx.onCleanup(() => {
    clearTimeout(previewTimer);
    previewAbort?.abort();
    if (previewUrl) URL.revokeObjectURL(previewUrl);
  });

  if (message && message.warnings) showWarnings(message.warnings);
  renderPreview();
  if (!id) titleField.control.focus({ preventScroll: true });
}
