import { equal, deepEqual, ok, skip } from './assert.js';
import { parseTime, formatMinutes, toMinutes, timeField } from '../components/timefield.js';
import { validateForm } from '../components/fields.js';

export const tests = {
  'accepts the usual ways of typing a time'() {
    for (const [input, value] of [['7', '07:00'], ['07', '07:00'], ['730', '07:30'], ['0730', '07:30'], ['7:30', '07:30'],
      ['07.30', '07:30'], ['7,30', '07:30'], [' 7 : 30 ', '07:30'], ['23:59', '23:59'], ['0', '00:00'], ['00:00', '00:00'], ['18h', '18:00'], ['9:', '09:00']]) {
      const r = parseTime(input);
      ok(r.ok, `${input}: ${JSON.stringify(r)}`);
      equal(r.value, value, input);
    }
  },
  '24:00 only where allowed (end of a window)'() {
    deepEqual(parseTime('24:00', { allow24: true }), { ok: true, value: '24:00', minutes: 1440 });
    deepEqual(parseTime('24', { allow24: true }), { ok: true, value: '24:00', minutes: 1440 });
    deepEqual(parseTime('2400', { allow24: true }), { ok: true, value: '24:00', minutes: 1440 });
    equal(parseTime('24:00').ok, false);
    equal(parseTime('24:00').error, 'no24');
    equal(parseTime('24:01', { allow24: true }).error, 'range');
  },
  'rejects nonsense and out-of-range values'() {
    for (const s of ['25:00', '12:60', '7:5', 'abc', '1:2:3', '12345', '-1']) {
      equal(parseTime(s, { allow24: true }).ok, false, s);
    }
  },
  'empty: fine unless required'() {
    deepEqual(parseTime(''), { ok: true, value: '', minutes: null });
    equal(parseTime('  ', { required: true }).error, 'required');
  },
  'minutes <-> text'() {
    equal(formatMinutes(0), '00:00');
    equal(formatMinutes(450), '07:30');
    equal(formatMinutes(1440), '24:00');
    equal(toMinutes('24:00'), 1440);
    equal(toMinutes('06:15'), 375);
    equal(toMinutes('x'), null);
  },
  'DOM: normalizes on blur and validates inline (24:00 only with allow24)'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const form = document.createElement('form');
    const end = timeField({ name: 'end', label: 'Bis', allow24: true });
    const start = timeField({ name: 'start', label: 'Von', required: true });
    form.append(start, end);
    document.getElementById('fixture')?.append(form) ?? document.body.append(form);
    try {
      end.control.value = '24';
      end.control.dispatchEvent(new Event('blur'));
      equal(end.control.value, '24:00');
      equal(end.getValue(), '24:00');
      start.control.value = '24:00';
      ok(!validateForm(form));
      equal(start.control.getAttribute('aria-invalid'), 'true');
      const errId = start.control.getAttribute('aria-describedby').split(' ')[0];
      ok(document.getElementById(errId).textContent.length > 0, 'error text linked by aria-describedby');
      start.control.value = '6';
      start.control.dispatchEvent(new Event('blur'));
      equal(start.control.value, '06:00');
      ok(validateForm(form));
      equal(start.control.getAttribute('aria-invalid'), null);
      equal(start.control.getAttribute('inputmode'), 'numeric');
    } finally {
      form.remove();
    }
  },
};
