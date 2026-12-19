// Generic config form generated from a ConfigSchema. Logic lives in form-model.js (tested);
// this file only builds accessible DOM: real <label>s, <fieldset>/<legend> for groups,
// aria-describedby for help and errors, aria-invalid, an error summary with links, no hover-only UI.

import { h, uid, clear } from './dom.js';
import {
  schemaToFormModel,
  mergeWithDefaults,
  coerceValue,
  validateValues,
  toneToGray,
  toneTextColor,
} from './form-model.js';

/** Visual person marker (decorative; the name is always next to it as text). */
export function personBadge(opt) {
  const marker = opt.marker || { tone: 8, style: 'outline' };
  const tone = marker.tone ?? 8;
  const style = marker.style || 'solid';
  return h(
    'span',
    {
      class: `person-badge person-badge-${style}`,
      'aria-hidden': 'true',
      style: { '--badge-bg': toneToGray(tone), '--badge-fg': toneTextColor(tone) },
    },
    opt.shortLabel || '?',
  );
}

/**
 * Renders a config form into `container`.
 * @param {HTMLElement} container
 * @param {object} o
 * @param {object} o.schema ConfigSchema
 * @param {object} o.values current config
 * @param {object[]} [o.persons]
 * @param {{t: Function, lang: string}} o.i18n
 * @param {(values: object, change: {key: string}) => void} [o.onChange]
 * @returns {{getValues(): object, validate(opts?): boolean, setValues(v: object): void, destroy(): void, element: HTMLElement}}
 */
export function renderConfigForm(container, o) {
  const { schema, i18n } = o;
  const t = i18n.t;
  const persons = o.persons || [];
  const prefix = uid('cfg');
  let values = mergeWithDefaults(schema, o.values);
  const schemaByKey = new Map((schema?.fields || []).map((f) => [f.key, f]));
  const fieldEls = new Map(); // key -> { wrapper, errorEl, focusTarget, inputs }
  let touched = new Set();

  const summary = h('div', { class: 'form-error-summary', role: 'alert', tabindex: '-1', hidden: true });
  const form = h('form', { class: 'config-form', novalidate: true, onsubmit: (e) => e.preventDefault() });

  function build() {
    clear(form);
    fieldEls.clear();
    form.append(summary);
    const model = schemaToFormModel(schema, { lang: i18n.lang, persons, values });
    if (model.fields.length === 0) form.append(h('p', { class: 'muted', text: t('form.noOptions') }));
    for (const f of model.fields) form.append(buildField(f));
  }

  function emit(key) {
    touched.add(key);
    const res = validateValues(schema, values, { persons });
    showError(key, res.errors[key]);
    if (!summary.hidden) renderSummary(res, false);
    if (o.onChange) o.onChange({ ...values }, { key });
  }

  function idFor(key, suffix = '') {
    return `${prefix}-${key}${suffix}`;
  }

  function describedBy(f) {
    return [f.help ? idFor(f.key, '-help') : null, idFor(f.key, '-error')].filter(Boolean).join(' ');
  }

  function buildField(f) {
    const errorEl = h('p', { id: idFor(f.key, '-error'), class: 'field-error', hidden: true });
    const helpEl = f.help ? h('p', { id: idFor(f.key, '-help'), class: 'field-help', text: f.help }) : null;
    const reqMark = f.required ? h('span', { class: 'required-mark', 'aria-hidden': 'true', text: ' *' }) : null;
    let wrapper;
    let focusTarget;
    let inputs = [];

    switch (f.control) {
      case 'text': {
        const attrs = {
          id: idFor(f.key),
          name: f.key,
          required: f.required,
          'aria-required': f.required ? 'true' : null,
          'aria-describedby': describedBy(f),
          maxlength: f.maxLength ?? null,
          minlength: f.minLength ?? null,
          placeholder: f.placeholder || null,
          value: values[f.key] ?? '',
          oninput: (e) => {
            values[f.key] = coerceValue(f, e.target.value);
            emit(f.key);
          },
        };
        const input = f.multiline ? h('textarea', { ...attrs, rows: 3 }) : h('input', { ...attrs, type: 'text', autocomplete: 'off' });
        if (f.multiline) input.value = values[f.key] ?? '';
        focusTarget = input;
        inputs = [input];
        wrapper = h('div', { class: 'field' }, h('label', { for: idFor(f.key) }, f.label, reqMark), input, helpEl, errorEl);
        break;
      }
      case 'number': {
        const input = h('input', {
          id: idFor(f.key),
          name: f.key,
          type: 'number',
          inputmode: f.integer ? 'numeric' : 'decimal',
          min: f.min ?? null,
          max: f.max ?? null,
          step: f.step,
          required: f.required,
          'aria-required': f.required ? 'true' : null,
          'aria-describedby': describedBy(f),
          value: values[f.key] ?? '',
          oninput: (e) => {
            // `valueAsNumber` is NaN for partial input; keep the raw text semantics via coerceValue
            values[f.key] = coerceValue(f, e.target.value === '' && e.target.validity?.badInput ? 'x' : e.target.value);
            emit(f.key);
          },
        });
        focusTarget = input;
        inputs = [input];
        const range = f.min != null || f.max != null ? h('span', { class: 'field-range', text: rangeText(f) }) : null;
        wrapper = h('div', { class: 'field' }, h('label', { for: idFor(f.key) }, f.label, reqMark, range), input, helpEl, errorEl);
        break;
      }
      case 'checkbox': {
        const input = h('input', {
          id: idFor(f.key),
          name: f.key,
          type: 'checkbox',
          checked: !!values[f.key],
          'aria-describedby': describedBy(f),
          onchange: (e) => {
            values[f.key] = e.target.checked;
            emit(f.key);
          },
        });
        focusTarget = input;
        inputs = [input];
        wrapper = h('div', { class: 'field field-checkbox' }, input, h('label', { for: idFor(f.key), text: f.label }), helpEl, errorEl);
        break;
      }
      case 'select':
      case 'person-select': {
        const isPerson = f.control === 'person-select';
        const select = h('select', {
          id: idFor(f.key),
          name: f.key,
          required: f.required,
          'aria-required': f.required ? 'true' : null,
          'aria-describedby': describedBy(f),
          onchange: (e) => {
            values[f.key] = coerceValue(f, e.target.value);
            emit(f.key);
          },
        });
        const current = values[f.key] === null || values[f.key] === undefined ? '' : String(values[f.key]);
        if (isPerson) {
          if (f.allowShared) select.append(h('option', { value: '', text: t('form.person.shared') }));
          else select.append(h('option', { value: '', text: t('form.choose'), disabled: f.required }));
        } else if (!f.options.some((opt) => opt.value === current)) {
          // the server accepts only option values (never null): a placeholder is shown only while the current value
          // is none of them (unset, or a stale album/photo), and it cannot be chosen
          select.append(h('option', { value: '', text: t('form.choose'), disabled: true }));
        }
        for (const opt of f.options) {
          select.append(h('option', { value: opt.value, text: isPerson ? personOptionText(opt, t) : opt.label }));
        }
        select.value = current;
        focusTarget = select;
        inputs = [select];
        wrapper = h('div', { class: 'field' }, h('label', { for: idFor(f.key) }, f.label, reqMark), select, helpEl, errorEl);
        break;
      }
      case 'checkbox-group':
      case 'person-checkbox-group': {
        const isPerson = f.control === 'person-checkbox-group';
        const selected = new Set((values[f.key] || []).map(String));
        const items = f.options.map((opt, optIndex) => {
          // index-based: option values may differ only in characters that are not valid in ids
          const cid = idFor(f.key, `-opt${optIndex}`);
          const cb = h('input', {
            id: cid,
            type: 'checkbox',
            name: f.key,
            value: opt.value,
            checked: selected.has(opt.value),
            onchange: () => {
              values[f.key] = coerceValue(
                f,
                inputs.filter((i) => i.checked).map((i) => i.value),
              );
              emit(f.key);
            },
          });
          inputs.push(cb);
          return h(
            'div',
            { class: 'check-item' },
            cb,
            h('label', { for: cid }, isPerson ? personBadge(opt) : null, ' ', isPerson ? personOptionText(opt, t) : opt.label),
          );
        });
        const empty = isPerson && f.options.length === 0 ? h('p', { class: 'muted', text: t('form.person.noPersons') }) : null;
        const emptyHint = isPerson ? h('p', { class: 'field-help', id: idFor(f.key, '-empty'), text: t(f.emptyMeans === 'none' ? 'form.person.emptyNone' : 'form.person.emptyAll') }) : null;
        const legend = h('legend', {}, f.label, reqMark);
        wrapper = h(
          'fieldset',
          {
            class: 'field field-group',
            id: idFor(f.key),
            'aria-describedby': [describedBy(f), emptyHint ? idFor(f.key, '-empty') : null].filter(Boolean).join(' '),
            'aria-required': f.required ? 'true' : null,
          },
          legend,
          items,
          empty,
          emptyHint,
          helpEl,
          errorEl,
        );
        focusTarget = inputs[0] || wrapper;
        break;
      }
      default: {
        const pre = h('code', { id: idFor(f.key), text: JSON.stringify(values[f.key] ?? null) });
        focusTarget = pre;
        wrapper = h('div', { class: 'field field-readonly' }, h('span', { class: 'field-label', text: `${f.label} (${f.type})` }), pre, h('p', { class: 'field-help', text: t('form.unsupported') }));
      }
    }
    fieldEls.set(f.key, { wrapper, errorEl, focusTarget, inputs });
    return wrapper;
  }

  function rangeText(f) {
    if (f.min != null && f.max != null) return ` (${f.min}–${f.max})`;
    if (f.min != null) return ` (≥ ${f.min})`;
    return ` (≤ ${f.max})`;
  }

  function showError(key, err) {
    const el = fieldEls.get(key);
    if (!el) return;
    const field = schemaByKey.get(key);
    if (err) {
      el.errorEl.textContent = errorText(err, field);
      el.errorEl.hidden = false;
      el.wrapper.classList.add('has-error');
      for (const i of el.inputs.length ? el.inputs : [el.wrapper]) i.setAttribute('aria-invalid', 'true');
    } else {
      el.errorEl.textContent = '';
      el.errorEl.hidden = true;
      el.wrapper.classList.remove('has-error');
      for (const i of el.inputs.length ? el.inputs : [el.wrapper]) i.removeAttribute('aria-invalid');
    }
  }

  function errorText(err, field) {
    return t(`form.error.${err.code}`, { ...(err.params || {}), label: field ? labelOf(field) : '' });
  }

  function labelOf(field) {
    return schemaToFormModel({ fields: [field] }, { lang: i18n.lang }).fields[0]?.label ?? field.key;
  }

  build();
  container.append(form);

  return {
    element: form,
    getValues: () => ({ ...values }),
    setValues(v) {
      values = mergeWithDefaults(schema, v);
      touched = new Set();
      build();
    },
    /** Validates all fields, shows errors and a summary. With {focus:true} moves focus to the summary. */
    validate({ focus = true } = {}) {
      const res = validateValues(schema, values, { persons });
      for (const key of fieldEls.keys()) showError(key, res.errors[key]);
      return renderSummary(res, focus);
    },
    destroy() {
      form.remove();
    },
  };

  /** Error summary with links to the fields; hidden when valid. Returns validity. */
  function renderSummary(res, focus) {
    clear(summary);
    if (res.valid) {
      summary.hidden = true;
      return true;
    }
    summary.hidden = false;
    summary.append(h('p', { text: t('form.errorSummary') }));
    const ul = h('ul');
    for (const [key, err] of Object.entries(res.errors)) {
      const el = fieldEls.get(key);
      const field = schemaByKey.get(key);
      ul.append(
        h(
          'li',
          {},
          h('a', {
            href: `#${idFor(key)}`,
            text: `${labelOf(field)}: ${errorText(err, field)}`,
            onclick: (e) => {
              e.preventDefault();
              el?.focusTarget?.focus();
            },
          }),
        ),
      );
    }
    summary.append(ul);
    if (focus) summary.focus();
    return false;
  }
}

function personOptionText(opt, t) {
  if (opt.shared) return t('form.person.shared');
  if (opt.unknown) return t('form.person.unknown', { id: opt.value });
  const base = `${opt.label} (${opt.shortLabel})`;
  return opt.inactive ? `${base}, ${t('form.person.inactive')}` : base;
}

