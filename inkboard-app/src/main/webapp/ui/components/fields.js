// Form fields with visible labels, hints and inline validation (aria-describedby / aria-invalid), plus the mapping of
// server validation errors (ApiError.fields) onto the same slots. Inputs are >= 16 px (no iOS zoom) and 44 px high.

import { h, uid, icon } from '../core/dom.js';
import { tr, hasKey } from './base.js';
import { errorMessageKey } from '../../lib/api.js';

/**
 * A labelled field. Returns the wrapper (div.ui-field); the control is `wrapper.control`.
 *
 * @param {object} o
 * @param {string} o.name form name (also used to map server errors)
 * @param {string} o.label visible label
 * @param {string} [o.type] input type ('text', 'email', 'url', 'number', 'password', 'search', 'date', …)
 * @param {'input'|'textarea'|'select'} [o.as]
 * @param {Array<{value: string, label: string}>} [o.options] for selects
 * @param {string|number} [o.value]
 * @param {string} [o.hint] help text under the field
 * @param {boolean} [o.required]
 * @param {object} [o.attrs] more attributes for the control (placeholder, autocomplete, inputmode, maxlength, min, …)
 * @param {Function} [o.validate] (value, control) => message | null: custom check, run with the native ones
 */
export function field(o) {
  const id = o.id ?? uid(`f-${o.name}`);
  const hintId = o.hint ? `${id}-hint` : null;
  let control;
  const common = { id, name: o.name, required: o.required, 'aria-describedby': hintId ?? undefined, ...(o.attrs ?? {}) };
  if (o.as === 'textarea') {
    control = h('textarea', { class: 'ui-input', rows: 3, ...common });
    control.value = o.value ?? '';
  } else if (o.as === 'select') {
    control = h('select', { class: 'ui-input ui-select', ...common },
      (o.options ?? []).map((opt) => h('option', { value: opt.value, text: opt.label, disabled: opt.disabled })));
    if (o.value !== undefined && o.value !== null) control.value = String(o.value);
  } else {
    control = h('input', { class: 'ui-input', type: o.type ?? 'text', ...common });
    if (o.value !== undefined && o.value !== null) control.value = String(o.value);
  }
  if (o.validate) control.uiValidate = () => o.validate(control.value, control);
  const label = h('label', { class: 'ui-label', for: id }, o.label, o.required ? h('span', { class: 'ui-required', 'aria-hidden': 'true', text: ' *' }) : null);
  const wrapper = h('div', { class: ['ui-field', o.class] }, label, control,
    o.hint ? h('p', { class: 'ui-hint', id: hintId, text: o.hint }) : null);
  wrapper.control = control;
  return wrapper;
}

/** A checkbox with its label on one 44 px row (for forms; in lists use row({switch})). */
export function checkbox(o) {
  const id = o.id ?? uid(`c-${o.name}`);
  const input = h('input', { type: 'checkbox', class: o.switch ? 'ui-switch' : 'ui-check', role: o.switch ? 'switch' : undefined, id, name: o.name, checked: !!o.checked, ...(o.attrs ?? {}) });
  const wrapper = h('div', { class: 'ui-field is-check' },
    h('label', { class: 'ui-checkrow', for: id }, h('span', { text: o.label }), input),
    o.hint ? h('p', { class: 'ui-hint', id: `${id}-hint`, text: o.hint }) : null);
  if (o.hint) input.setAttribute('aria-describedby', `${id}-hint`);
  wrapper.control = input;
  return wrapper;
}

/** A collapsed help text behind an "i" disclosure (instead of long paragraphs above fields). */
export function help(text, label) {
  return h('details', { class: 'ui-help' },
    h('summary', {}, icon('info-circle'), h('span', { text: label ?? tr('common.help') })),
    h('p', { text }));
}

// ------------------------------------------------------------------ validation

function describedBy(control) {
  return (control.getAttribute('aria-describedby') ?? '').split(/\s+/).filter(Boolean);
}

/** Shows (message) or removes (null) the inline error of a control. */
export function setFieldError(control, message) {
  const errId = `${control.id || (control.id = uid('ctl'))}-error`;
  const wrapper = control.closest('.ui-field') ?? control.parentElement;
  let el = wrapper.querySelector(`#${CSS.escape(errId)}`);
  const ids = describedBy(control).filter((x) => x !== errId);
  if (message) {
    if (!el) {
      el = h('p', { class: 'ui-error', id: errId });
      const hint = wrapper.querySelector('.ui-hint');
      if (hint) hint.before(el);
      else wrapper.append(el);
    }
    el.replaceChildren(icon('exclamation-circle-fill'), h('span', { text: message }));
    control.setAttribute('aria-invalid', 'true');
    control.setAttribute('aria-describedby', [errId, ...ids].join(' '));
  } else {
    el?.remove();
    control.removeAttribute('aria-invalid');
    if (ids.length) control.setAttribute('aria-describedby', ids.join(' '));
    else control.removeAttribute('aria-describedby');
  }
}

/** The message of the first problem of a control (native constraints + `control.uiValidate`), or null. */
export function fieldProblem(control) {
  if (control.disabled || control.type === 'hidden') return null;
  if (typeof control.uiValidate === 'function') {
    const m = control.uiValidate();
    if (m) return m;
  }
  const v = control.validity;
  if (!v || v.valid) return null;
  if (v.valueMissing) return tr('common.validation.required');
  if (v.tooShort) return tr('common.validation.tooShort', { min: control.minLength });
  if (v.tooLong) return tr('common.validation.tooLong', { max: control.maxLength });
  if (v.rangeUnderflow) return tr('common.validation.min', { min: control.min });
  if (v.rangeOverflow) return tr('common.validation.max', { max: control.max });
  if (v.typeMismatch && control.type === 'email') return tr('common.validation.email');
  if (v.typeMismatch && control.type === 'url') return tr('common.validation.url');
  if (v.badInput || v.stepMismatch) return tr('common.validation.number');
  return tr('common.validation.invalid');
}

/** Controls of a form that take part in validation. */
function controls(form) {
  return [...form.querySelectorAll('input, select, textarea')].filter((c) => c.name && c.type !== 'hidden' && !c.closest('[hidden]'));
}

/**
 * Validates all fields, shows the messages inline and focuses the first invalid control.
 * @returns {boolean} true if valid
 */
export function validateForm(form) {
  let first = null;
  for (const c of controls(form)) {
    const m = fieldProblem(c);
    setFieldError(c, m);
    if (m && !first) first = c;
  }
  formAlert(form, null);
  first?.focus();
  return !first;
}

/**
 * Inline validation while typing: a field is checked on blur (after the user touched it) and re-checked on input once
 * it shows an error. Call once per form; use {@link validateForm} on submit.
 */
export function wireValidation(form) {
  form.noValidate = true;
  form.addEventListener('focusout', (e) => {
    const c = e.target;
    if (!c.name || !('validity' in c)) return;
    if (c.value === '' && !c.dataset.touched) return;
    c.dataset.touched = '1';
    setFieldError(c, fieldProblem(c));
  });
  form.addEventListener('input', (e) => {
    const c = e.target;
    if (c.getAttribute?.('aria-invalid') === 'true') setFieldError(c, fieldProblem(c));
  });
}

/** Removes all inline errors and the form alert. */
export function clearErrors(form) {
  for (const c of form.querySelectorAll('[aria-invalid="true"]')) setFieldError(c, null);
  formAlert(form, null);
}

/** Shows (message) or removes (null) the alert box at the top of a form (role=alert). */
export function formAlert(form, message) {
  let el = form.querySelector(':scope > .ui-form-alert');
  if (!message) {
    el?.remove();
    return;
  }
  if (!el) {
    el = h('div', { class: 'ui-form-alert', role: 'alert' });
    // below the form's own heading (and note), if it starts with one
    let anchor = null;
    for (const child of form.children) {
      if (child.matches('h1, h2, h3, .ui-auth-note')) anchor = child;
      else break;
    }
    if (anchor) anchor.after(el);
    else form.prepend(el);
  }
  el.replaceChildren(icon('exclamation-triangle-fill'), h('span', { text: message }));
}

/** User-facing text of an ApiError (error.<kind> of the common messages, plus "retry in N s" when known). */
export function errorText(err) {
  if (!err) return tr('error.unknown');
  if (!err.kind) return tr('error.unknown');
  const base = tr(errorMessageKey(err));
  return err.retryAfter ? `${base} ${tr('error.retryAfter', { s: err.retryAfter })}` : base;
}

/**
 * Puts the field errors of a server answer (ApiError kind 'validation', `fields: {name: code}`) under the matching
 * controls and focuses the first; everything else (unknown fields, other kinds) goes into the form alert.
 *
 * @param {HTMLFormElement} form
 * @param {object} err ApiError
 * @param {{names?: object, messages?: object}} [o] names: server field -> control name; messages: code -> text or
 *        i18n key (default `common.validation.<code>`, then the generic invalid text)
 * @returns {boolean} true if at least one field error was shown inline
 */
export function applyServerErrors(form, err, o = {}) {
  clearErrors(form);
  const fields = err && err.kind === 'validation' && err.fields && typeof err.fields === 'object' ? err.fields : {};
  let first = null;
  const unmatched = [];
  for (const [serverName, rawCode] of Object.entries(fields)) {
    const code = typeof rawCode === 'string' ? rawCode : rawCode?.code ?? 'invalid';
    const name = o.names?.[serverName] ?? serverName;
    const control = form.querySelector(`[name="${CSS.escape(name)}"]`);
    const msgKey = o.messages?.[code] ?? `common.validation.${code}`;
    const text = hasKey(msgKey) ? tr(msgKey) : (o.messages?.[code] ?? tr('common.validation.invalid'));
    if (control) {
      setFieldError(control, text);
      first ??= control;
    } else {
      unmatched.push(text);
    }
  }
  if (!first || unmatched.length) formAlert(form, unmatched.length ? unmatched.join(' ') : errorText(err));
  first?.focus();
  return Boolean(first);
}
