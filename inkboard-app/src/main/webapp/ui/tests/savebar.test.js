import { ok, equal, deepEqual, skip } from './assert.js';
import { createDirtyTracker, readForm, saveBar } from '../components/savebar.js';
import { createGuards } from '../core/router.js';

export const tests = {
  'tracker: clean after reset, dirty on any changed key, clean again when changed back'() {
    const values = { name: 'Küche', rotation: '0' };
    const t = createDirtyTracker(() => ({ ...values }));
    ok(!t.isDirty());
    values.name = 'Flur';
    ok(t.isDirty());
    deepEqual(t.changed(), ['name']);
    values.name = 'Küche';
    ok(!t.isDirty(), 'typing back the old value is not a change');
    values.rotation = '90';
    values.name = 'Bad';
    equal(t.changed().length, 2);
    t.reset();
    ok(!t.isDirty());
    equal(t.original('name'), 'Bad');
  },
  'tracker: added and removed keys count; markChanged for non-form changes'() {
    let values = { a: '1' };
    const t = createDirtyTracker(() => values);
    values = { a: '1', b: 'x' };
    deepEqual(t.changed(), ['b']);
    values = { a: '1' };
    ok(!t.isDirty());
    t.markChanged('focal');
    deepEqual(t.changed(), ['focal']);
    t.reset();
    ok(!t.isDirty());
  },
  'DOM: readForm reads text, checkbox, checkbox groups, radios, selects'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const form = document.createElement('form');
    const add = (tag, attrs) => {
      const el = document.createElement(tag);
      Object.assign(el, attrs);
      form.append(el);
      return el;
    };
    add('input', { name: 'title', value: 'Hallo' });
    add('input', { type: 'checkbox', name: 'active', checked: true });
    add('input', { type: 'checkbox', name: 'days', value: 'MON', checked: true });
    add('input', { type: 'checkbox', name: 'days', value: 'TUE' });
    add('input', { type: 'checkbox', name: 'days', value: 'FRI', checked: true });
    add('input', { type: 'radio', name: 'mode', value: 'a' });
    add('input', { type: 'radio', name: 'mode', value: 'b', checked: true });
    const sel = add('select', { name: 'slot' });
    for (const v of ['x', 'y']) sel.append(Object.assign(document.createElement('option'), { value: v, textContent: v }));
    sel.value = 'y';
    add('input', { name: 'ignored', disabled: true, value: 'z' });
    deepEqual(readForm(form), { title: 'Hallo', active: 'true', days: 'FRI,MON', mode: 'b', slot: 'y' });
  },
  async 'DOM: the save bar appears on a change, saves, hides; discard restores; the guard blocks while dirty'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const form = document.createElement('form');
    const input = Object.assign(document.createElement('input'), { name: 'name', value: 'Küche' });
    const box = Object.assign(document.createElement('input'), { type: 'checkbox', name: 'on', checked: false });
    form.append(input, box);
    document.body.append(form);
    const guards = createGuards();
    const cleanups = [];
    const ctx = { guard: (fn) => guards.add(fn), onCleanup: (fn) => cleanups.push(fn) };
    let saved = null;
    const bar = saveBar({ form, ctx, onSave: async () => {
      saved = input.value;
    } });
    try {
      ok(!bar.element.classList.contains('is-visible'));
      ok(bar.element.inert, 'hidden bar is inert');
      ok(!guards.blocked());
      input.value = 'Flur';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      ok(bar.element.classList.contains('is-visible'));
      ok(!bar.element.inert);
      ok(guards.blocked(), 'leaving asks while dirty');
      ok(/1/.test(bar.element.querySelector('.ui-savebar-text').textContent));
      box.checked = true;
      box.dispatchEvent(new Event('change', { bubbles: true }));
      ok(/2/.test(bar.element.querySelector('.ui-savebar-text').textContent));
      // discard
      bar.element.querySelector('.ui-btn.is-plain').click();
      equal(input.value, 'Küche');
      equal(box.checked, false);
      ok(!bar.isDirty());
      // save
      input.value = 'Bad';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      ok(await bar.save());
      equal(saved, 'Bad');
      ok(!bar.isDirty());
      ok(!guards.blocked());
      ok(!bar.element.classList.contains('is-visible'));
    } finally {
      cleanups.forEach((fn) => fn());
      form.remove();
      document.querySelectorAll('.ui-toast').forEach((t) => t.remove());
    }
    ok(!bar.element.isConnected, 'the page cleanup removes the bar');
  },
  async 'DOM: a failing save keeps the changes and shows the server error inline'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const form = document.createElement('form');
    const input = Object.assign(document.createElement('input'), { name: 'name', value: 'A', id: 'sb-name' });
    form.append(input);
    document.body.append(form);
    const bar = saveBar({ form, onSave: async () => {
      throw Object.assign(new Error('v'), { kind: 'validation', fields: { name: 'duplicate' } });
    } });
    try {
      input.value = 'B';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      ok(!(await bar.save()));
      ok(bar.isDirty());
      equal(input.getAttribute('aria-invalid'), 'true');
    } finally {
      bar.destroy();
      form.remove();
    }
  },
};
