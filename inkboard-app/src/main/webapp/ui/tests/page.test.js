// The page context (core/page.js): once the user has left a page (ctx.signal aborted), nothing of that page may reach
// the screen. A handler that awaited something before ctx.page() must not draw over the next page (adversary probe C).
import { ok, equal, skip } from './assert.js';
import { createPageContext } from '../core/page.js';

/** A shell and router double: records what the page context does to the shared chrome. */
function fakeApp() {
  const calls = { setBar: [], replaced: 0, navigate: [], rerender: 0, back: [], guards: 0 };
  const view = {
    replaceChildren() {
      calls.replaced += 1;
    },
    querySelector: () => null,
  };
  const app = {
    i18n: { t: (k) => k, tn: (k) => k, lang: 'de' },
    router: {
      navigate: async (hh) => calls.navigate.push(hh),
      back: async (hh) => calls.back.push(hh),
      rerender: async () => {
        calls.rerender += 1;
      },
      guards: { add: () => {
        calls.guards += 1;
        return () => true;
      } },
    },
    shell: { view, setBar: (c) => calls.setBar.push(c), isPhone: () => false, onLayoutChange: () => () => {} },
    now: () => new Date('2026-12-19T06:42:00Z'),
    timeZone: 'Europe/Berlin',
  };
  return { app, calls, view };
}

const route = { kind: 'section', id: 'wifi', section: { id: 'wifi', route: 'wifi', titleKey: 'nav.wifi', tab: false }, sub: [], path: 'wifi', query: new URLSearchParams() };

export const tests = {
  'an aborted page context: page() throws AbortError and touches neither the view nor the app bar'() {
    const { app, calls } = fakeApp();
    const controller = new AbortController();
    const { ctx, dispose } = createPageContext({ app, route, signal: controller.signal });
    controller.abort(); // the user moved on while the handler awaited its data
    let err = null;
    try {
      ctx.page({ title: 'WLAN für Gäste' });
    } catch (e) {
      err = e;
    }
    ok(err, 'page() throws');
    equal(err.name, 'AbortError');
    equal(calls.replaced, 0, 'the view of the next page is untouched');
    equal(calls.setBar.length, 0, 'the app bar of the next page is untouched');
    ctx.setTitle('WLAN für Gäste');
    equal(calls.setBar.length, 0, 'setTitle() does nothing either');
    dispose();
  },
  async 'an aborted page context: go, back, rerender and guard do nothing'() {
    const { app, calls } = fakeApp();
    const controller = new AbortController();
    const { ctx } = createPageContext({ app, route, signal: controller.signal });
    controller.abort();
    await ctx.go('#/wifi/x');
    await ctx.back('#/more');
    await ctx.rerender();
    const off = ctx.guard(() => true);
    equal(calls.navigate.length, 0);
    equal(calls.back.length, 0);
    equal(calls.rerender, 0);
    equal(calls.guards, 0, 'no leave guard of a left page');
    equal(typeof off, 'function');
  },
  async 'a live page context navigates as before'() {
    const { app, calls } = fakeApp();
    const { ctx } = createPageContext({ app, route, signal: new AbortController().signal });
    await ctx.go('#/wifi/x');
    await ctx.rerender();
    ctx.guard(() => true);
    equal(calls.navigate[0], '#/wifi/x');
    equal(calls.rerender, 1);
    equal(calls.guards, 1);
  },
  'DOM: setTitle() after the abort leaves title and app bar of the next page alone'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const { app, calls } = fakeApp();
    const view = document.createElement('div');
    app.shell.view = view;
    const controller = new AbortController();
    const { ctx } = createPageContext({ app, route, signal: controller.signal });
    const body = ctx.page({ title: 'WLAN für Gäste' });
    ok(body instanceof HTMLElement);
    equal(view.querySelector('h1').textContent, 'WLAN für Gäste');
    equal(calls.setBar.length, 1);
    controller.abort();
    view.querySelector('h1').textContent = 'Konto'; // the next page took over the view
    ctx.setTitle('Late');
    equal(view.querySelector('h1').textContent, 'Konto');
    equal(calls.setBar.length, 1);
  },
  async 'a context replaced by a rerender of the same page keeps working through the live one (fix round 3)'() {
    const { app, calls } = fakeApp();
    const lineage = { left: false, live: null };
    const c1 = new AbortController();
    const first = createPageContext({ app, route, signal: c1.signal, lineage });
    lineage.live = first.ctx;
    equal(first.ctx.current(), first.ctx);
    // a sheet of the first render saves and refreshes: the router renders the same hash again
    await first.ctx.rerender();
    c1.abort();
    const second = createPageContext({ app, route, signal: new AbortController().signal, lineage });
    lineage.live = second.ctx;
    // the sheet is still open and saves again with the context it captured
    await first.ctx.rerender();
    equal(calls.rerender, 2, 'the second save refreshes the page too');
    first.ctx.guard(() => true);
    equal(calls.guards, 1);
    await first.ctx.go('#/wifi/x');
    equal(calls.navigate[0], '#/wifi/x');
    equal(first.ctx.current(), second.ctx, 'current() hands out the live context');
    let thrown = null;
    try {
      first.ctx.page({ title: 'old' });
    } catch (e) {
      thrown = e.name;
    }
    equal(thrown, 'AbortError', 'a stale render still cannot draw over the new one');
    // the user leaves the page: everything stops
    lineage.left = true;
    await first.ctx.rerender();
    await second.ctx.rerender();
    equal(calls.rerender, 2);
    equal(first.ctx.current(), null);
  },
};
