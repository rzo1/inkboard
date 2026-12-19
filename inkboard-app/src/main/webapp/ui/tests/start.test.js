// Unit tests of the section "Start" (start). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal } from './assert.js';
import { routes, greetingKey } from '../sections/start.js';

export const tests = {
  'the section has a list page'() {
    ok(typeof routes[''] === 'function');
    equal(typeof routes, 'object');
  },
  'greeting by the hour'() {
    equal(greetingKey(6), 'start.greeting.morning');
    equal(greetingKey(12), 'start.greeting.day');
    equal(greetingKey(20), 'start.greeting.evening');
  },
};
