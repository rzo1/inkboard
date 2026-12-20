// Adversary tests of the start section (round 2). Browser only (DOM).
import { ok, equal, skip } from './assert.js';

const TODAY = '2026-12-19';

export const tests = {
  // The real server answers 404 (TodoApi.handle: TodoNotFoundException -> ApiError.notFound) when a to-do was deleted
  // on another phone before it is checked off here. Only the mock answers 409 {current: null}. The start page must
  // treat both as "deleted meanwhile" (start.todos.gone), not as a generic error.
  'ADVERSARY r2: checking off a to-do that was DELETED elsewhere (real server: 404) shows "gone", no error'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    return (async () => {
      const { mountTodos } = await import('../sections/start/todos.js');
      const { ApiError } = await import('../../lib/api.js');
      const items = [{ id: 't0', title: 'Weg', personId: null, due: { date: TODAY, time: null }, priority: 'normal', done: false, version: 1 }];
      let deleted = false;
      const errors = [];
      const ctx = {
        lang: 'de', t: (k, p) => (p ? `${k}:${JSON.stringify(p)}` : k), tn: (k, n) => `${k}:${n}`,
        href: (id, ...sub) => `#/${[id, ...sub].join('/')}`, signal: new AbortController().signal,
        fmt: { today: () => TODAY, date: () => 'Sa., 19.12.' }, handleError: (e) => errors.push(e),
        api: { request: async (method, path) => {
          if (method === 'GET') return deleted ? [] : items.map((x) => ({ ...x }));
          if (method === 'PUT' && path.includes('/t0/done')) {
            deleted = true;
            throw new ApiError({ kind: 'not_found', status: 404, code: 'not_found', message: 'To-do not found' });
          }
          return null;
        } },
      };
      const area = document.createElement('div');
      document.body.append(area);
      try {
        await mountTodos(ctx, area, []);
        const check = area.querySelector('[data-todo=t0] input[type=checkbox]');
        check.checked = true;
        check.dispatchEvent(new Event('change'));
        for (let i = 0; i < 30 && area.querySelector('[data-todo=t0]'); i++) await new Promise((r) => setTimeout(r, 10));
        const toasts = [...document.querySelectorAll('.ui-toast')].map((t) => t.textContent);
        equal(errors.length, 0, `a deleted to-do is no error (got ${errors.map((e) => e.kind)})`);
        ok(toasts.some((t) => t.includes('start.todos.gone')), `info toast "gone" expected, got: ${toasts}`);
      } finally {
        area.remove();
        document.querySelectorAll('.ui-toast').forEach((t) => t.remove());
      }
    })();
  },
};
