// Regression tests of the verification findings, round 3 (admin UI refresh). Node-safe parts run everywhere, DOM
// parts only in the browser runner. Browser checks: scripts/ui-checks/verification-r3.mjs (gallery capture, toast
// focus ring), zoom-200.mjs (200 % zoom on every route), adversary-a11y-r3.mjs, adversary-mobile-r3.mjs.
import { ok, equal, skip } from './assert.js';
import { h } from '../core/dom.js';
import { segmented } from '../components/choice.js';
import { toast } from '../components/toast.js';
import { updateBody } from '../sections/devices/model.js';
import { createUiMock } from '../core/mock.js';
import { createApi } from '../../lib/api.js';

const isDom = typeof document !== 'undefined' && typeof HTMLDialogElement !== 'undefined';

function tab(shift = false) {
  const ev = new KeyboardEvent('keydown', { key: 'Tab', shiftKey: shift, bubbles: true, cancelable: true });
  (document.activeElement ?? document.body).dispatchEvent(ev);
  return ev.defaultPrevented;
}

export const tests = {
  'devices: the PUT body carries the settings version the form is based on (optimistic lock)'() {
    const v = { name: 'Küche', rotation: '0', locale: 'de-DE', timezone: 'Europe/Berlin', footerCorner: 'bottom-right', refreshSeconds: '900', width: '1072', height: '1448', grayLevels: '16' };
    equal(updateBody(v, 4).version, 4);
    equal(updateBody(v, 0).version, 0);
    ok(!('version' in updateBody(v)), 'no version: no lock (old clients)');
    ok(!('version' in updateBody(v, null)));
  },

  async 'devices: a stale version is a 409 conflict with the current target, the fresh one saves and counts up'() {
    const mock = await createUiMock({ params: new URLSearchParams('') });
    const api = createApi({ fetch: mock.fetch, onUnauthorized: () => {}, onPasswordChangeRequired: () => {} });
    const [first] = await api.request('GET', '/api/admin/targets');
    ok(Number.isInteger(first.version), 'the target carries a version');
    const elsewhere = await api.request('PUT', `/api/admin/targets/${first.id}`, { body: { name: 'Flur Extern', version: first.version } });
    equal(elsewhere.version, first.version + 1);
    let err = null;
    try {
      await api.request('PUT', `/api/admin/targets/${first.id}`, { body: { footerCorner: 'top-left', name: first.name, version: first.version } });
    } catch (e) {
      err = e;
    }
    ok(err, 'the stale save is rejected');
    equal(err.status, 409);
    equal(err.kind, 'conflict');
    equal(err.current.name, 'Flur Extern');
    const after = await api.request('GET', `/api/admin/targets/${first.id}`);
    equal(after.name, 'Flur Extern', 'the name changed elsewhere is not reverted');
  },

  'segmented: an option label in another language carries its lang (WCAG 3.1.2)'() {
    if (!isDom) return skip('DOM only');
    const el = segmented({ name: 'r3lang', label: 'Sprache', value: 'de', options: [{ value: 'de', label: 'Deutsch', lang: 'de' }, { value: 'en', label: 'English', lang: 'en' }, { value: 'x', label: 'X' }] });
    const spans = [...el.querySelectorAll('label span')];
    equal(spans[0].getAttribute('lang'), 'de');
    equal(spans[1].getAttribute('lang'), 'en');
    equal(spans[2].hasAttribute('lang'), false);
  },

  'toast: the first Tab reaches "Rückgängig", Shift+Tab goes back, Tab continues after the anchor (WCAG 2.2.1)'() {
    if (!isDom) return skip('DOM only');
    const host = h('div', { id: 'r3-host' },
      h('button', { type: 'button', id: 'r3-a', text: 'a' }),
      h('button', { type: 'button', id: 'r3-b', text: 'b' }),
      h('button', { type: 'button', id: 'r3-c', text: 'c' }));
    document.body.prepend(host);
    let undone = 0;
    const close = toast('„Müsli“ gelöscht', { undo: true, onUndo: () => { undone += 1; } });
    try {
      document.getElementById('r3-b').focus();
      ok(tab(), 'first Tab is taken over');
      ok(document.activeElement?.classList.contains('ui-toast-action'), 'focus on the undo action');
      ok(tab(true), 'Shift+Tab from the action');
      equal(document.activeElement?.id, 'r3-b', 'back where the focus was');
      ok(!tab(), 'the second Tab is a normal one (offered once per toast)');
      // back to the action: Tab from there continues with the control after the anchor
      document.querySelector('.ui-toast-action').focus();
      ok(tab());
      equal(document.activeElement?.id, 'r3-c');
      document.querySelector('.ui-toast-action').focus();
      document.querySelector('.ui-toast-action').click();
      equal(undone, 1);
      equal(document.activeElement?.id, 'r3-b', 'after the undo the focus returns to the anchor');
    } finally {
      close();
      host.remove();
    }
  },

  'toast: without an action toast the Tab key is left alone'() {
    if (!isDom) return skip('DOM only');
    const b = h('button', { type: 'button', text: 'x' });
    document.body.prepend(b);
    const close = toast('Gespeichert');
    try {
      b.focus();
      equal(tab(), false);
    } finally {
      close();
      b.remove();
    }
  },
};
