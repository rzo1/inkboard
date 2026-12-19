// DOM tests for the generic config form (browser only; skipped under node).
import { equal, ok, deepEqual, skip } from './assert.js';

const L = (de, en) => ({ de, en });
const schema = {
  fields: [
    { key: 'title', type: 'text', label: L('Titel', 'Title'), required: true, help: L('Kurz', 'Short') },
    { key: 'days', type: 'number', label: L('Tage', 'Days'), integer: true, min: 1, max: 14, default: 7 },
    { key: 'show', type: 'boolean', label: L('Anzeigen', 'Show'), default: true },
    { key: 'owner', type: 'person', label: L('Person', 'Person') },
    { key: 'who', type: 'multi-person', label: L('Personen', 'Persons') },
  ],
};
const persons = [
  { id: 'p1', name: 'Anna', shortLabel: 'AN', marker: { tone: 2, style: 'solid' }, sortOrder: 1, active: true },
  { id: 'p2', name: 'Ben', shortLabel: 'BE', marker: { tone: 6, style: 'striped' }, sortOrder: 2, active: true },
];
const i18n = { lang: 'de', t: (k, p) => (p ? `${k} ${JSON.stringify(p)}` : k) };

async function mount(values = {}) {
  if (typeof document === 'undefined') skip('needs a DOM');
  const { renderConfigForm } = await import('../../lib/forms.js');
  const box = document.createElement('div');
  document.body.append(box);
  const changes = [];
  const form = renderConfigForm(box, { schema, values, persons, i18n, onChange: (v, c) => changes.push([v, c]) });
  return { box, form, changes, cleanup: () => box.remove() };
}

export const tests = {
  async 'every control has a label; help and error are referenced'() {
    const { box, cleanup } = await mount();
    try {
      for (const input of box.querySelectorAll('input:not([type="checkbox"]), select, textarea')) {
        ok(box.querySelector(`label[for="${input.id}"]`), `label for ${input.name}`);
      }
      for (const cb of box.querySelectorAll('input[type="checkbox"]')) ok(box.querySelector(`label[for="${cb.id}"]`), `label for checkbox ${cb.id}`);
      const title = box.querySelector('input[name="title"]');
      const ids = title.getAttribute('aria-describedby').split(' ');
      equal(ids.length, 2);
      ok(ids.every((id) => document.getElementById(id)), 'describedby targets exist');
      equal(title.getAttribute('aria-required'), 'true');
      ok(box.querySelector('fieldset legend'), 'multi-person is a fieldset with legend');
    } finally {
      cleanup();
    }
  },
  async 'defaults are shown and changes are reported'() {
    const { box, form, changes, cleanup } = await mount({ title: 'Hi' });
    try {
      equal(box.querySelector('input[name="days"]').value, '7');
      ok(box.querySelector('input[name="show"]').checked);
      const sel = box.querySelector('select[name="owner"]');
      deepEqual([...sel.options].map((o) => o.value), ['', 'p1', 'p2']);
      sel.value = 'p2';
      sel.dispatchEvent(new Event('change'));
      equal(form.getValues().owner, 'p2');
      const cb = box.querySelector('input[name="who"][value="p1"]');
      cb.checked = true;
      cb.dispatchEvent(new Event('change'));
      deepEqual(form.getValues().who, ['p1']);
      equal(changes.length, 2);
    } finally {
      cleanup();
    }
  },
  async 'validate() marks invalid fields and shows a focusable summary'() {
    const { box, form, cleanup } = await mount({ title: '', days: 99 });
    try {
      equal(form.validate({ focus: true }), false);
      const summary = box.querySelector('.form-error-summary');
      ok(!summary.hidden);
      equal(document.activeElement, summary);
      equal(summary.querySelectorAll('li').length, 2);
      equal(box.querySelector('input[name="title"]').getAttribute('aria-invalid'), 'true');
      equal(box.querySelector('input[name="days"]').getAttribute('aria-invalid'), 'true');
      // clicking a summary link focuses the field
      summary.querySelector('a').click();
      equal(document.activeElement, box.querySelector('input[name="title"]'));
      const title = box.querySelector('input[name="title"]');
      title.value = 'Ok';
      title.dispatchEvent(new Event('input'));
      equal(title.getAttribute('aria-invalid'), null);
    } finally {
      cleanup();
    }
  },
};
