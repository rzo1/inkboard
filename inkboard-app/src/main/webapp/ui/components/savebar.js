// Sticky save bar: appears when a form differs from its last saved state ("2 ungespeicherte Änderungen" +
// "Verwerfen" + "Speichern"), sits above the tab bar (safe-area aware), and makes the router ask before leaving the
// page with unsaved changes. One save bar per page.
//
// The dirty tracking is pure (createDirtyTracker, unit tested under node); the bar binds it to a form.

import { h } from '../core/dom.js';
import { tr, trn } from './base.js';
import { applyServerErrors, validateForm, errorText } from './fields.js';
import { toast } from './toast.js';

/**
 * Pure dirty tracking over a `read()` function that returns the current values as {key: string}.
 * @param {() => Record<string, string>} read
 */
export function createDirtyTracker(read) {
  let snapshot = { ...read() };
  const extra = new Set();
  return {
    /** Takes the current values as the new clean state (after load or save). */
    reset() {
      snapshot = { ...read() };
      extra.clear();
    },
    /** Keys whose value differs from the snapshot (plus keys marked by markChanged). */
    changed() {
      const now = read();
      const keys = new Set([...Object.keys(snapshot), ...Object.keys(now)]);
      const out = [...keys].filter((k) => (snapshot[k] ?? '') !== (now[k] ?? ''));
      for (const k of extra) if (!out.includes(k)) out.push(k);
      return out;
    },
    isDirty() {
      return this.changed().length > 0;
    },
    /** Marks a change that is not a form value (e.g. a focal point set by a tap, a reordered list). */
    markChanged(key = 'extra') {
      extra.add(key);
    },
    /** The value of a key in the clean state (for discard). */
    original(key) {
      return snapshot[key];
    },
    get snapshot() {
      return { ...snapshot };
    },
  };
}

/** The current values of the named controls of a form/container as {name: string} (checkbox groups joined). */
export function readForm(root) {
  const out = {};
  const groups = trackedGroups(root);
  for (const [name, els] of groups) {
    const first = els[0];
    if (first.type === 'radio') out[name] = (els.find((e) => e.checked)?.value) ?? '';
    else if (first.type === 'checkbox') out[name] = isSwitch(els) ? String(first.checked) : els.filter((e) => e.checked).map((e) => e.value).sort().join(',');
    else if (first.tagName === 'SELECT' && first.multiple) out[name] = [...first.selectedOptions].map((o) => o.value).sort().join(',');
    else out[name] = els.map((e) => e.value).join('\u0000');
  }
  return out;
}

/**
 * A lone checkbox is a switch (read as "true"/"false"), unless it is marked as part of a multi-choice group with
 * `data-group` (e.g. a persons picker that happens to offer one person): then it reads as the list of checked values.
 */
function isSwitch(els) {
  return els.length === 1 && els[0].dataset.group === undefined;
}

/** The tracked controls of a form grouped by name, in document order (the same selection as readForm). */
function trackedGroups(root) {
  const groups = new Map();
  for (const c of root.querySelectorAll('input[name], select[name], textarea[name]')) {
    if (c.disabled || c.dataset.untracked !== undefined) continue;
    if (!groups.has(c.name)) groups.set(c.name, []);
    groups.get(c.name).push(c);
  }
  return groups;
}

/**
 * Writes a snapshot of readForm() back into the form. Text controls (and single selects) that share a name were
 * joined with U+0000 in document order, so each one gets its own part back by index.
 */
export function restoreForm(root, snapshot) {
  for (const [name, els] of trackedGroups(root)) {
    if (!(name in snapshot)) continue;
    const v = snapshot[name] ?? '';
    const first = els[0];
    if (first.type === 'radio') for (const c of els) c.checked = c.value === v;
    else if (first.type === 'checkbox') {
      if (isSwitch(els)) first.checked = v === 'true';
      else {
        const on = v.split(',');
        for (const c of els) c.checked = on.includes(c.value);
      }
    } else if (first.tagName === 'SELECT' && first.multiple) {
      const on = v.split(',');
      for (const o of first.options) o.selected = on.includes(o.value);
    } else {
      const parts = v.split('\u0000');
      els.forEach((c, i) => {
        c.value = parts[i] ?? '';
      });
    }
    for (const c of els) c.dispatchEvent(new Event('ui-reset', { bubbles: true }));
  }
}

/**
 * Binds a save bar to a form.
 *
 * @param {object} o
 * @param {HTMLFormElement|HTMLElement} o.form the fields to track (named controls)
 * @param {(form) => Promise<any>} o.onSave saves; throw an ApiError to show it inline, return false to stay dirty
 * @param {Function} [o.onDiscard] after the fields were restored
 * @param {object} [o.ctx] the page context: registers the leave guard and removes the bar when the page goes
 * @param {string} [o.savedMessage] toast after saving (default "Gespeichert")
 * @returns {{isDirty: () => boolean, reset: Function, markChanged: Function, save: Function, destroy: Function, element: HTMLElement, tracker: object}}
 */
export function saveBar(o) {
  const form = o.form;
  const tracker = createDirtyTracker(() => readForm(form));
  const text = h('span', { class: 'ui-savebar-text', 'aria-live': 'polite' });
  const discardBtn = h('button', { type: 'button', class: 'ui-btn is-plain', text: tr('common.discard') });
  const saveBtn = h('button', { type: 'button', class: 'ui-btn is-primary', text: tr('common.save') });
  const bar = h('div', { class: 'ui-savebar', role: 'region', 'aria-label': tr('common.savebar.region') }, text, discardBtn, saveBtn);
  document.body.append(bar);
  let saving = false;

  function update() {
    const n = tracker.changed().length;
    const visible = n > 0 || saving;
    bar.classList.toggle('is-visible', visible);
    bar.inert = !visible;
    document.body.classList.toggle('ui-has-savebar', visible);
    text.textContent = saving ? tr('common.saving') : n > 0 ? trn('common.savebar.changes', n) : '';
  }

  async function save() {
    if (saving) return false;
    if (form.tagName === 'FORM' && !validateForm(form)) return false;
    saving = true;
    saveBtn.disabled = true;
    discardBtn.disabled = true;
    saveBtn.setAttribute('aria-busy', 'true');
    update();
    try {
      const r = await o.onSave(form);
      if (r === false) return false;
      tracker.reset();
      toast(o.savedMessage ?? tr('common.saved'), { kind: 'success' });
      return true;
    } catch (err) {
      if (err && err.kind && form.tagName === 'FORM') applyServerErrors(form, err);
      else toast(errorText(err), { kind: 'error' });
      if (!err?.kind) console.error(err);
      return false;
    } finally {
      saving = false;
      saveBtn.disabled = false;
      discardBtn.disabled = false;
      saveBtn.removeAttribute('aria-busy');
      update();
    }
  }

  const onChange = () => update();
  form.addEventListener('input', onChange);
  form.addEventListener('change', onChange);
  // Enter in a text field saves like the button
  const onSubmit = (e) => {
    e.preventDefault();
    save();
  };
  if (form.tagName === 'FORM') form.addEventListener('submit', onSubmit);
  saveBtn.addEventListener('click', save);
  discardBtn.addEventListener('click', () => {
    restoreForm(form, tracker.snapshot);
    tracker.reset();
    o.onDiscard?.();
    update();
  });

  const api = {
    element: bar,
    tracker,
    isDirty: () => tracker.isDirty(),
    reset() {
      tracker.reset();
      update();
    },
    markChanged(key) {
      tracker.markChanged(key);
      update();
    },
    save,
    destroy() {
      form.removeEventListener('input', onChange);
      form.removeEventListener('change', onChange);
      form.removeEventListener('submit', onSubmit);
      bar.remove();
      document.body.classList.remove('ui-has-savebar');
    },
  };
  if (o.ctx) {
    o.ctx.guard(() => tracker.isDirty());
    o.ctx.onCleanup(() => api.destroy());
  }
  update();
  return api;
}
