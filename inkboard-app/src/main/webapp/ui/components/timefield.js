// Own time field (HH:mm, 24 h) that can hold "24:00" as the end of a day (native <input type=time> cannot, and it
// follows the browser language instead of the app language). A text input with a numeric keyboard; it accepts
// "7", "730", "7:30", "07.30", "24" and normalizes to "07:30" / "24:00" on blur.
//
// parseTime/formatMinutes are pure (unit tested under node, ui/tests/timefield.test.js).

import { h, uid } from '../core/dom.js';
import { tr } from './base.js';

/**
 * Parses a time typed by a user.
 * @param {string} input
 * @param {{allow24?: boolean, required?: boolean}} [o] allow24: "24:00" is valid (end of a window)
 * @returns {{ok: true, value: string, minutes: number|null} | {ok: false, error: 'required'|'invalid'|'range'|'no24'}}
 */
export function parseTime(input, o = {}) {
  const s = String(input ?? '').trim().replace(/\s+/g, '').replace(/[.,h]/gi, ':');
  if (s === '') return o.required ? { ok: false, error: 'required' } : { ok: true, value: '', minutes: null };
  let hh;
  let mm;
  let m = s.match(/^(\d{1,2}):(\d{2})$/);
  if (m) {
    hh = Number(m[1]);
    mm = Number(m[2]);
  } else if ((m = s.match(/^(\d{1,2})$/))) {
    hh = Number(m[1]);
    mm = 0;
  } else if ((m = s.match(/^(\d{1,2})(\d{2})$/))) {
    hh = Number(m[1]);
    mm = Number(m[2]);
  } else if ((m = s.match(/^(\d{1,2}):$/))) {
    hh = Number(m[1]);
    mm = 0;
  } else {
    return { ok: false, error: 'invalid' };
  }
  if (hh === 24 && mm === 0) {
    return o.allow24 ? { ok: true, value: '24:00', minutes: 1440 } : { ok: false, error: 'no24' };
  }
  if (hh > 23 || mm > 59) return { ok: false, error: 'range' };
  return { ok: true, value: formatMinutes(hh * 60 + mm), minutes: hh * 60 + mm };
}

/** 450 -> "07:30", 1440 -> "24:00". */
export function formatMinutes(minutes) {
  const m = Math.max(0, Math.min(1440, Math.round(Number(minutes))));
  return `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`;
}

/** "07:30" -> 450, "24:00" -> 1440, invalid -> null. */
export function toMinutes(value) {
  const r = parseTime(value, { allow24: true });
  return r.ok ? r.minutes : null;
}

/**
 * A labelled time field. The control (`wrapper.control`) always holds the normalized value after blur; validation
 * messages appear inline (see fields.js), also on form submit (validateForm runs control.uiValidate).
 * @param {{name: string, label: string, value?: string, allow24?: boolean, required?: boolean, hint?: string, id?: string}} o
 */
export function timeField(o) {
  const id = o.id ?? uid(`t-${o.name}`);
  const hintId = `${id}-hint`;
  const input = h('input', {
    class: 'ui-input ui-time', id, name: o.name, type: 'text', inputmode: 'numeric', autocomplete: 'off', spellcheck: 'false',
    maxlength: 5, placeholder: tr('common.time.placeholder'), required: o.required, 'aria-describedby': hintId,
  });
  input.value = o.value ? (parseTime(o.value, { allow24: true }).ok ? parseTime(o.value, { allow24: true }).value : o.value) : '';
  input.uiValidate = () => {
    const r = parseTime(input.value, { allow24: !!o.allow24, required: !!o.required });
    if (r.ok) return null;
    if (r.error === 'required') return tr('common.validation.required');
    if (r.error === 'no24') return tr('common.time.no24');
    return tr('common.time.invalid');
  };
  input.addEventListener('blur', () => {
    const r = parseTime(input.value, { allow24: !!o.allow24 });
    if (r.ok && r.value !== input.value) {
      input.value = r.value;
      input.dispatchEvent(new Event('input', { bubbles: true }));
    }
  });
  const wrapper = h('div', { class: ['ui-field', 'is-time', o.class] },
    h('label', { class: 'ui-label', for: id }, o.label),
    input,
    h('p', { class: 'ui-hint', id: hintId, text: o.hint ?? tr(o.allow24 ? 'common.time.hint24' : 'common.time.hint') }));
  wrapper.control = input;
  /** Normalized value ('' when empty) or null when invalid. */
  wrapper.getValue = () => {
    const r = parseTime(input.value, { allow24: !!o.allow24 });
    return r.ok ? r.value : null;
  };
  return wrapper;
}
