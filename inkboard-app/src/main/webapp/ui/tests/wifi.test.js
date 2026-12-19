// Unit tests of the section "WLAN für Gäste" (wifi). Same format as editor/tests: export `tests` = { name: (ctx) => … }.
// Runs under node (scripts/test-frontend.sh) and in the browser (ui/tests/index.html); DOM-only tests call
// skip('needs a DOM') when `typeof document === 'undefined'`.
import { ok, equal } from './assert.js';
import { routes } from '../sections/wifi.js';

export const tests = {
  'the section has a list page'() {
    ok(typeof routes[''] === 'function');
    equal(typeof routes, 'object');
  },
};
