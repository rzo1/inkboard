import { equal, ok } from './assert.js';
import { installHintKind, isIos, isAndroid, isStandalone, isSecure, registerServiceWorker } from '../../pwa/install.js';

const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Mobile/15E148 Safari/604.1';
const PIXEL = 'Mozilla/5.0 (Linux; Android 16; Pixel 6a) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36';
const IPAD = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Safari/605.1.15';

export const tests = {
  'platform detection'() {
    ok(isIos({ userAgent: IPHONE }));
    ok(isIos({ userAgent: IPAD, maxTouchPoints: 5 }), 'iPadOS desktop UA with touch');
    ok(!isIos({ userAgent: IPAD, maxTouchPoints: 0 }), 'real Mac');
    ok(!isIos({ userAgent: PIXEL }));
    ok(isAndroid({ userAgent: PIXEL }));
    ok(!isAndroid({ userAgent: IPHONE }));
  },
  'iOS gets the manual hint over HTTP and HTTPS (no beforeinstallprompt)'() {
    equal(installHintKind({ ios: true, secure: false, standalone: false, hasPrompt: false, dismissed: false }), 'ios');
    equal(installHintKind({ ios: true, secure: true, standalone: false, hasPrompt: false, dismissed: false }), 'ios');
  },
  'Android: native prompt over HTTPS, manual hint over plain HTTP'() {
    equal(installHintKind({ ios: false, android: true, secure: true, standalone: false, hasPrompt: true, dismissed: false }), 'prompt');
    equal(installHintKind({ ios: false, android: true, secure: false, standalone: false, hasPrompt: false, dismissed: false }), 'android');
    equal(installHintKind({ ios: false, android: true, secure: true, standalone: false, hasPrompt: false, dismissed: false }), null);
  },
  'no hint when installed, dismissed or on desktop without prompt'() {
    equal(installHintKind({ ios: true, standalone: true, hasPrompt: false, dismissed: false }), null);
    equal(installHintKind({ ios: true, standalone: false, hasPrompt: false, dismissed: true }), null);
    equal(installHintKind({ ios: false, android: false, secure: false, standalone: false, hasPrompt: false, dismissed: false }), null);
  },
  'standalone and secure-context detection'() {
    ok(isStandalone({ navigator: { standalone: true } }));
    ok(isStandalone({ navigator: {}, matchMedia: () => ({ matches: true }) }));
    ok(!isStandalone({ navigator: {}, matchMedia: () => ({ matches: false }) }));
    ok(isSecure({ isSecureContext: true }));
    ok(!isSecure({ isSecureContext: false }));
    ok(!isSecure({}));
  },
  async 'service worker is not registered in an insecure context'(ctx) {
    if (ctx.env === 'browser' && window.isSecureContext) {
      // in a secure test context we only check the guard function itself above
      return;
    }
    equal(await registerServiceWorker('/service-worker.js'), null);
  },
};
