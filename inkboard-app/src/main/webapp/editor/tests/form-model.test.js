import { equal, deepEqual, ok } from './assert.js';
import {
  schemaToFormModel,
  defaultValues,
  mergeWithDefaults,
  coerceValue,
  validateValues,
  personOptions,
  toneToGray,
} from '../../lib/form-model.js';

const L = (de, en) => ({ de, en });
const schema = {
  fields: [
    { key: 'title', type: 'text', label: L('Titel', 'Title'), required: true, maxLength: 5, help: L('Hilfe', 'Help') },
    { key: 'days', type: 'number', label: L('Tage', 'Days'), integer: true, min: 1, max: 14, default: 7 },
    { key: 'allDay', type: 'boolean', label: L('Ganztägig', 'All day'), default: true },
    { key: 'fmt', type: 'select', label: L('Format', 'Format'), required: true, options: [{ value: 'a', label: L('A', 'A') }, { value: 'b', label: L('B', 'B') }] },
    { key: 'slots', type: 'multi-select', label: L('Slots', 'Slots'), minItems: 2, maxItems: 3, options: [{ value: 'x', label: 'X' }, { value: 'y', label: 'Y' }, { value: 'z', label: 'Z' }, { value: 'w', label: 'W' }] },
    { key: 'owner', type: 'person', label: L('Person', 'Person') },
    { key: 'who', type: 'multi-person', label: L('Personen', 'Persons'), emptyMeans: 'all' },
    { key: 'future', type: 'color', label: L('Farbe', 'Color') },
  ],
};
const persons = [
  { id: 'p2', name: 'Ben', shortLabel: 'BE', marker: { tone: 6, style: 'striped' }, sortOrder: 2, active: true },
  { id: 'p1', name: 'Anna', shortLabel: 'AN', marker: { tone: 2, style: 'solid' }, sortOrder: 1, active: true },
  { id: 'p3', name: 'Opa', shortLabel: 'OP', marker: { tone: 4, style: 'dotted' }, sortOrder: 3, active: false },
];

export const tests = {
  'model: controls, localized labels, help'() {
    const m = schemaToFormModel(schema, { lang: 'en', persons });
    deepEqual(m.fields.map((f) => f.control), ['text', 'number', 'checkbox', 'select', 'checkbox-group', 'person-select', 'person-checkbox-group', 'readonly']);
    equal(m.fields[0].label, 'Title');
    equal(m.fields[0].help, 'Help');
    equal(m.fields[0].required, true);
    equal(schemaToFormModel(schema, { lang: 'de' }).fields[0].label, 'Titel');
    equal(schemaToFormModel(schema, { lang: 'fr' }).fields[0].label, 'Titel', 'falls back to German');
  },
  'model: number has min/max/step'() {
    const f = schemaToFormModel(schema, { lang: 'de' }).fields[1];
    deepEqual([f.min, f.max, f.step, f.integer], [1, 14, 1, true]);
  },
  'model: person options are active persons by sort order'() {
    const f = schemaToFormModel(schema, { lang: 'de', persons }).fields[5];
    deepEqual(f.options.map((o) => o.value), ['p1', 'p2']);
    equal(f.allowShared, true);
  },
  'model: selected inactive and unknown persons stay visible'() {
    const opts = personOptions(persons, ['p3', 'gone']);
    deepEqual(opts.map((o) => [o.value, o.inactive, o.unknown]), [['p1', false, false], ['p2', false, false], ['p3', true, false], ['gone', false, true]]);
  },
  'defaults: schema defaults and neutral values'() {
    deepEqual(defaultValues(schema), { title: '', days: 7, allDay: true, fmt: 'a', slots: [], owner: null, who: [], future: null });
  },
  'mergeWithDefaults keeps unknown keys and existing values'() {
    deepEqual(mergeWithDefaults({ fields: [{ key: 'a', type: 'number', default: 1 }, { key: 'b', type: 'text' }] }, { a: 5, legacy: 'x' }), { a: 5, legacy: 'x', b: '' });
  },
  'coerceValue'() {
    equal(coerceValue({ type: 'number' }, '3,5'), 3.5);
    equal(coerceValue({ type: 'number' }, ''), null);
    ok(Number.isNaN(coerceValue({ type: 'number' }, 'abc')));
    equal(coerceValue({ type: 'boolean' }, 'on'), true);
    equal(coerceValue({ type: 'person' }, ''), null);
    deepEqual(coerceValue({ type: 'multi-person' }, [1, 2]), ['1', '2']);
  },
  'validate: valid config'() {
    const r = validateValues(schema, { title: 'Hi', days: 3, allDay: false, fmt: 'b', slots: ['x', 'y'], owner: 'p1', who: [] }, { persons });
    ok(r.valid, JSON.stringify(r.errors));
  },
  'validate: required, max length, number range and integer'() {
    const base = { title: 'Hi', days: 3, fmt: 'a' };
    deepEqual(validateValues(schema, { ...base, title: '  ' }).errors.title, { code: 'required' });
    deepEqual(validateValues(schema, { ...base, title: 'toolong' }).errors.title, { code: 'maxLength', params: { max: 5 } });
    deepEqual(validateValues(schema, { ...base, days: 0 }).errors.days, { code: 'min', params: { min: 1 } });
    deepEqual(validateValues(schema, { ...base, days: 15 }).errors.days, { code: 'max', params: { max: 14 } });
    deepEqual(validateValues(schema, { ...base, days: 2.5 }).errors.days, { code: 'notInteger' });
    deepEqual(validateValues(schema, { ...base, days: NaN }).errors.days, { code: 'notANumber' });
    ok(!validateValues(schema, { ...base, days: null }).errors.days, 'optional number may be empty');
  },
  'validate: select and multi-select options and counts'() {
    const base = { title: 'Hi', days: 3, fmt: 'a' };
    deepEqual(validateValues(schema, { ...base, fmt: null }).errors.fmt, { code: 'required' });
    deepEqual(validateValues(schema, { ...base, fmt: 'q' }).errors.fmt, { code: 'invalidOption' });
    deepEqual(validateValues(schema, { ...base, slots: ['x'] }).errors.slots, { code: 'minItems', params: { min: 2 } });
    deepEqual(validateValues(schema, { ...base, slots: ['x', 'y', 'z', 'w'] }).errors.slots, { code: 'maxItems', params: { max: 3 } });
    deepEqual(validateValues(schema, { ...base, slots: ['nope', 'x'] }).errors.slots, { code: 'invalidOption' });
    ok(!validateValues(schema, { ...base, slots: [] }).errors.slots, 'empty optional multi-select is fine');
  },
  'validate: deleted persons are reported, shared (null) is allowed'() {
    const base = { title: 'Hi', days: 3, fmt: 'a' };
    deepEqual(validateValues(schema, { ...base, owner: 'gone' }, { persons }).errors.owner, { code: 'unknownPerson' });
    deepEqual(validateValues(schema, { ...base, who: ['p1', 'gone'] }, { persons }).errors.who, { code: 'unknownPerson' });
    ok(validateValues(schema, { ...base, owner: null }, { persons }).valid);
    ok(validateValues(schema, { ...base, owner: 'p3' }, { persons }).valid, 'inactive person is still valid');
  },
  'validate: required person without shared option'() {
    const s = { fields: [{ key: 'p', type: 'person', required: true, allowShared: false }] };
    deepEqual(validateValues(s, { p: null }).errors.p, { code: 'required' });
  },
  'multi-person with allowShared: "shared" is the first choice, valid, never an unknown person'() {
    const s = { fields: [{ key: 'who', type: 'multi-person', label: L('Personen', 'Persons'), emptyMeans: 'all', allowShared: true }] };
    const f = schemaToFormModel(s, { lang: 'de', persons, values: { who: ['shared'] } }).fields[0];
    equal(f.allowShared, true);
    deepEqual(f.options.map((o) => [o.value, !!o.shared, o.unknown]), [['shared', true, false], ['p1', false, false], ['p2', false, false]]);
    ok(validateValues(s, { who: ['shared'] }, { persons }).valid);
    ok(validateValues(s, { who: ['shared', 'p1'] }, { persons }).valid);
    // without allowShared, "shared" is not a person
    const plain = { fields: [{ ...s.fields[0], allowShared: undefined }] };
    deepEqual(validateValues(plain, { who: ['shared'] }, { persons }).errors.who, { code: 'unknownPerson' });
    const plainModel = schemaToFormModel(plain, { lang: 'de', persons, values: { who: ['shared'] } }).fields[0];
    equal(plainModel.options.at(-1).unknown, true);
  },
  'unknown field types are ignored by validation'() {
    ok(validateValues({ fields: [{ key: 'c', type: 'color', required: true }] }, {}).valid);
  },
  'marker tones map to 16 gray levels'() {
    equal(toneToGray(0), 'rgb(0, 0, 0)');
    equal(toneToGray(15), 'rgb(255, 255, 255)');
    equal(toneToGray(1), 'rgb(17, 17, 17)');
    equal(toneToGray(99), 'rgb(255, 255, 255)');
  },
};
