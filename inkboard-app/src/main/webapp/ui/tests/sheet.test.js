import { ok, equal } from './assert.js';
import { keyboardInset, followKeyboard, closeAllSheets } from '../components/sheet.js';

export const tests = {
  'keyboardInset: the part of the layout viewport under the keyboard, never negative'() {
    equal(keyboardInset({ innerHeight: 932, height: 932, offsetTop: 0 }), 0, 'no keyboard');
    equal(keyboardInset({ innerHeight: 932, height: 596, offsetTop: 0 }), 336, 'keyboard open');
    equal(keyboardInset({ innerHeight: 932, height: 596, offsetTop: 120 }), 216, 'visual viewport scrolled');
    equal(keyboardInset({ innerHeight: 800, height: 820, offsetTop: 0 }), 0, 'zoomed out');
    equal(keyboardInset({ innerHeight: NaN, height: 1, offsetTop: 0 }), 0);
  },
  'followKeyboard: sets --ui-kb on resize and stops on cleanup'() {
    const listeners = {};
    const vv = {
      height: 932, offsetTop: 0,
      addEventListener: (t, f) => (listeners[t] = f),
      removeEventListener: (t, f) => listeners[t] === f && delete listeners[t],
    };
    const props = {};
    const dialog = { style: { setProperty: (k, v) => (props[k] = v) } };
    const stop = followKeyboard(dialog, { innerHeight: 932, visualViewport: vv });
    equal(props['--ui-kb'], '0px');
    vv.height = 600;
    listeners.resize();
    equal(props['--ui-kb'], '332px');
    stop();
    ok(!listeners.resize && !listeners.scroll, 'listeners removed');
    // no visualViewport: a no-op
    followKeyboard(dialog, { innerHeight: 1 })();
  },
  'closeAllSheets closes every open sheet'() {
    const mk = (open) => ({ open, closed: 0, close() {
      this.closed += 1;
      this.open = false;
    } });
    const ds = [mk(true), mk(false), mk(true)];
    closeAllSheets({ querySelectorAll: () => ds });
    deepClosed(ds);
  },
};

function deepClosed(ds) {
  equal(ds.map((d) => d.closed).join(','), '1,0,1');
  ok(ds.every((d) => !d.open));
}
