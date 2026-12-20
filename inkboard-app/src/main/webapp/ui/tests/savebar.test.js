import { ok, equal, deepEqual, skip } from './assert.js';
import { createDirtyTracker, readForm, restoreForm, saveBar } from '../components/savebar.js';
import { createGuards } from '../core/router.js';

/** A form double for readForm/restoreForm under node: named controls with value/checked and events. */
function fakeForm(controls) {
  const els = controls.map((c) => ({ type: 'text', tagName: 'INPUT', disabled: false, dataset: {}, checked: false, value: '', events: 0, ...c,
    dispatchEvent() {
      this.events += 1;
      return true;
    } }));
  return { els, querySelectorAll: () => els };
}

export const tests = {
  'readForm: a lone checkbox marked data-group reads as the list of checked values (one-person picker)'() {
    const f = fakeForm([
      { name: 'persons', type: 'checkbox', value: '7', checked: true, dataset: { group: '' } },
      { name: 'enabled', type: 'checkbox', checked: true },
    ]);
    deepEqual(readForm(f), { persons: '7', enabled: 'true' });
    f.els[0].checked = false;
    equal(readForm(f).persons, '');
    restoreForm(f, { persons: '7' });
    ok(f.els[0].checked);
  },
  'restoreForm: text fields that share a name get their own value back (discard of repeated names)'() {
    const f = fakeForm([{ name: 'title', value: 'A' }, { name: 'slot', value: 'Frühstück' }, { name: 'slot', value: 'Mittag' }, { name: 'slot', value: '', disabled: true }]);
    const t = createDirtyTracker(() => readForm(f));
    f.els[1].value = 'Brunch';
    f.els[2].value = 'Abend';
    ok(t.isDirty());
    restoreForm(f, t.snapshot);
    t.reset();
    deepEqual(f.els.map((e) => e.value), ['A', 'Frühstück', 'Mittag', ''], 'each field by index, the disabled one untouched');
    ok(!t.isDirty());
    deepEqual(readForm(f), { title: 'A', slot: 'Frühstück\u0000Mittag' });
    ok(f.els[1].events >= 1, 'ui-reset fired');
  },
  'restoreForm: checkbox groups, single checkbox, radios'() {
    const f = fakeForm([
      { name: 'on', type: 'checkbox', checked: true },
      { name: 'days', type: 'checkbox', value: 'MON', checked: true },
      { name: 'days', type: 'checkbox', value: 'TUE' },
      { name: 'mode', type: 'radio', value: 'a', checked: true },
      { name: 'mode', type: 'radio', value: 'b' },
    ]);
    const snap = readForm(f);
    f.els[0].checked = false;
    f.els[1].checked = false;
    f.els[2].checked = true;
    f.els[3].checked = false;
    f.els[4].checked = true;
    restoreForm(f, snap);
    deepEqual(readForm(f), snap);
  },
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
