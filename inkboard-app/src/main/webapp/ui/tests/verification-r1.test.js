// Regression tests of the verification findings, round 1 (admin UI refresh). Node-safe parts run everywhere,
// DOM / CSS parts only in the browser runner.
import { ok, equal, skip } from './assert.js';
import { createSectionCssLoader, sectionLoadError } from '../core/section-css.js';
import { ApiError } from '../../lib/api.js';
import { openSheet, confirmDialog, closeAllSheets } from '../components/sheet.js';
import { toast } from '../components/toast.js';

/** A document double: <link> elements whose load/error the test fires. */
function fakeDoc() {
  const head = {
    children: [],
    append(el) {
      el.parentNode = head;
      head.children.push(el);
    },
  };
  return {
    head,
    createElement() {
      const listeners = {};
      const el = {
        dataset: {},
        parentNode: null,
        addEventListener: (type, fn) => {
          (listeners[type] ??= []).push(fn);
        },
        fire: (type) => (listeners[type] ?? []).forEach((fn) => fn()),
        remove() {
          head.children = head.children.filter((c) => c !== el);
          el.parentNode = null;
        },
      };
      return el;
    },
  };
}

export const tests = {
  async 'section css: a failed load is not cached; the next call (Retry, next visit) loads it again'() {
    const doc = fakeDoc();
    const load = createSectionCssLoader({ doc, href: (id) => `/ui/sections/${id}.css`, timeoutMs: 10_000 });
    const origError = console.error;
    console.error = () => {};
    try {
      const first = load('meals');
      equal(doc.head.children.length, 1);
      const link1 = doc.head.children[0];
      equal(link1.href, '/ui/sections/meals.css');
      link1.fire('error');
      let rejected = null;
      await first.catch((e) => {
        rejected = e;
      });
      ok(rejected, 'a failed stylesheet rejects, so the page shows the error state with "Erneut versuchen"');
      equal(sectionLoadError(rejected).kind, 'network');
      equal(doc.head.children.length, 0, 'the broken <link> is removed');
      const second = load('meals');
      ok(second !== first, 'not the cached failure');
      equal(doc.head.children.length, 1, 'a fresh <link>');
      doc.head.children[0].fire('load');
      await second;
      ok(load('meals') === second, 'a loaded stylesheet stays cached');
      equal(doc.head.children.length, 1);
    } finally {
      console.error = origError;
    }
  },

  async 'section css: a slow stylesheet does not block the page beyond the timeout'() {
    const doc = fakeDoc();
    const load = createSectionCssLoader({ doc, href: (id) => id, timeoutMs: 5 });
    await load('todos'); // resolves by the timeout although neither load nor error fired
    ok(true);
  },

  'section load errors: fetch failures become the network error, others stay'() {
    const net = sectionLoadError(new TypeError('Failed to fetch dynamically imported module: /ui/sections/meals.js'));
    ok(net instanceof ApiError);
    equal(net.kind, 'network');
    const api = new ApiError({ kind: 'forbidden', status: 403 });
    ok(sectionLoadError(api) === api);
    const syntax = new SyntaxError('Unexpected token');
    ok(sectionLoadError(syntax) === syntax);
  },

  'toast in a confirm dialog: lives inside the modal dialog (not inert, painted above the backdrop)'() {
    if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
    return (async () => {
      const done = confirmDialog({ title: 'Probe', message: 'Wirklich?', confirmLabel: 'Löschen' });
      let close = () => {};
      try {
        close = toast('Fehler im Dialog', { kind: 'error' });
        const el = [...document.querySelectorAll('.ui-toast')].find((t) => t.textContent.includes('Fehler im Dialog'));
        ok(el?.closest('dialog[open]'), 'the toast is inside the open dialog');
        equal(el.closest('.ui-toasts').getAttribute('role'), 'status');
      } finally {
        close();
        closeAllSheets();
        await done;
      }
    })();
  },

  'toast in a sheet: is visible on screen (the topmost element at its centre) and moves to the page when the sheet closes'() {
    if (typeof document === 'undefined' || typeof HTMLDialogElement === 'undefined') skip('needs a DOM');
    return (async () => {
      const done = openSheet({ title: 'Probe', content: [], onSubmit: () => true });
      let close = () => {};
      try {
        close = toast('Löschen fehlgeschlagen', { kind: 'error', timeout: 60_000 });
        const el = [...document.querySelectorAll('.ui-toast')].find((t) => t.textContent.includes('Löschen fehlgeschlagen'));
        const r = el.getBoundingClientRect();
        ok(r.width > 0 && r.height > 0, 'rendered with a size');
        const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
        ok(hit && el.contains(hit), `covered by ${hit?.tagName}.${hit?.className}`);
        closeAllSheets();
        await done;
        ok(el.isConnected && !el.closest('dialog'), 'still shown, now in the page region');
      } finally {
        close();
        closeAllSheets();
        await done;
      }
    })();
  },

  async 'tab bar: five tabs fit 220 CSS px (200 % zoom on an iPhone 17 Pro Max): no fixed minimum width per tab'(ctx) {
    if (!ctx?.readText) skip('needs the files');
    const css = await ctx.readText('ui/shell.css');
    const tab = css.match(/\.ui-tab\s*\{([^}]*)\}/)[1];
    const m = tab.match(/min-width:\s*([^;]+);/);
    ok(!m || m[1].trim() === '0', `.ui-tab min-width ${m?.[1]} x 5 overflows a 220 px viewport`);
    ok(/@media \(max-width: 299\.98px\)[^{]*\{[^}]*\.ui-tab-label/.test(css), 'icon-only tabs below 300 px');
  },
};
