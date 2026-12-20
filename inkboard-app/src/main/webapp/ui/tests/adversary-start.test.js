// Adversary tests of the start section (round 1). Browser only (the meal sheet needs <dialog>).
import { ok, equal, skip } from './assert.js';

function fakeCtx(calls) {
  return {
    lang: 'de',
    t: (k, p) => (p ? `${k}:${JSON.stringify(p)}` : k),
    tn: (k, n) => `${k}:${n}`,
    fmt: { date: () => 'Sa., 19.12.' },
    handleError: () => {},
    api: {
      request: async (method, path, opts = {}) => {
        calls.push({ method, path, opts });
        if (path.includes('/suggestions')) return [];
        return { date: '2026-12-19', slotId: 'dinner', text: opts.body?.text ?? '', notes: null };
      },
    },
  };
}

async function openAndSubmit(entry, text) {
  const { openMealSheet } = await import('../sections/start/meals.js');
  const calls = [];
  const done = openMealSheet(fakeCtx(calls), { date: '2026-12-19', slot: { id: 'dinner', name: { de: 'Abendessen' } }, entry, onSaved: () => {} });
  const dialog = document.querySelector('dialog.start-meal-sheet');
  ok(dialog, 'sheet opened');
  const input = dialog.querySelector('input[name=text]');
  input.value = text;
  dialog.querySelector('form').requestSubmit();
  await done;
  return { calls, input };
}

export const tests = {
  'ADVERSARY: saving into an EMPTY slot is create-only (If-None-Match: *), never a blind overwrite'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    return (async () => {
      const { calls } = await openAndSubmit(null, 'Linsensuppe');
      const put = calls.find((c) => c.method === 'PUT');
      ok(put, 'a PUT was sent');
      // the old UI (js/mealplan.js:185) sends If-None-Match: * when the slot looked empty, so a meal another phone
      // saved meanwhile becomes a 409 conflict instead of being silently replaced
      equal(put.opts?.headers?.['If-None-Match'], '*', 'empty-slot save must be create-only');
    })();
  },
  'ADVERSARY: meal text field allows 200 code points (emoji = 2 UTF-16 units), like the server'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    return (async () => {
      const { openMealSheet } = await import('../sections/start/meals.js');
      const p = openMealSheet(fakeCtx([]), { date: '2026-12-19', slot: { id: 'dinner', name: 'Abendessen' }, entry: null });
      const dialog = document.querySelector('dialog.start-meal-sheet');
      const max = Number(dialog.querySelector('input[name=text]').getAttribute('maxlength'));
      dialog.close();
      await p;
      ok(max >= 400, `maxlength ${max} cuts emoji-containing text below the server's 200 code points (js/text-limits.js inputMaxLength)`);
    })();
  },
};
