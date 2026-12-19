// Install support. Inkboard runs over plain HTTP on the LAN by default (e.g. http://truenas:8080), which is
// NOT a secure context: no service worker, no `beforeinstallprompt`. What still works over HTTP is the
// home-screen shortcut ("Add to Home Screen" web clip on iOS, "Add to Home screen" in Chrome's menu), which
// uses the manifest, icons and iOS meta tags. So:
//  - iOS/iPadOS: always a manual hint (Safari never fires `beforeinstallprompt`).
//  - Android/Chrome over HTTPS: the native prompt when the browser offers it.
//  - Android/other over HTTP: a manual hint (browser menu, "Add to Home screen").
// The service worker is registered only in a secure context (optional HTTPS reverse-proxy setup).
// Pure detection helpers are exported for tests.

const DISMISS_KEY = 'inkboard.installHint.dismissed';

/** iPhone/iPad (incl. iPadOS that reports itself as Mac with touch). */
export function isIos(nav) {
  if (!nav) return false;
  const ua = nav.userAgent || '';
  return /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && (nav.maxTouchPoints || 0) > 1);
}

/** Running as installed app (standalone display mode or iOS home screen). */
export function isStandalone(win) {
  if (!win) return false;
  if (win.navigator && win.navigator.standalone === true) return true;
  return typeof win.matchMedia === 'function' && win.matchMedia('(display-mode: standalone)').matches;
}

/** Android phone/tablet. */
export function isAndroid(nav) {
  return !!nav && /Android/.test(nav.userAgent || '');
}

/**
 * Which hint to show: 'ios' (manual Add to Home Screen), 'prompt' (native prompt available),
 * 'android' (manual, via the browser menu; the case over plain HTTP), or null.
 * @param {{ios: boolean, android?: boolean, secure?: boolean, standalone: boolean, hasPrompt: boolean, dismissed: boolean}} s
 */
export function installHintKind(s) {
  if (s.standalone || s.dismissed) return null;
  if (s.ios) return 'ios';
  if (s.hasPrompt) return 'prompt';
  if (s.android && !s.secure) return 'android';
  return null;
}

/** True when secure-context-only APIs (service worker, crypto.subtle, clipboard) may be used. */
export function isSecure(win) {
  return !!win && win.isSecureContext === true;
}

/**
 * Registers the service worker, but only in a secure context (HTTPS or localhost); over plain HTTP on the LAN
 * it is skipped silently, the app works without it. The worker is served from the root (`/sw.js`, which imports
 * pwa/service-worker.js; see pwa/README.md) so its scope covers the whole app; the shell registers the same file.
 * Errors are logged, never thrown.
 */
export async function registerServiceWorker(url = '/sw.js', scope = '/', { onUpdateAvailable } = {}) {
  if (typeof window === 'undefined' || !isSecure(window)) return null;
  if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return null;
  try {
    const reg = await navigator.serviceWorker.register(url, { scope });
    // A new worker waits (no automatic skipWaiting). Tell the page; `apply()` activates it and reloads once.
    const offer = (worker) => {
      if (!worker || !navigator.serviceWorker.controller || !onUpdateAvailable) return;
      onUpdateAvailable(() => {
        navigator.serviceWorker.addEventListener('controllerchange', () => location.reload(), { once: true });
        worker.postMessage({ type: 'SKIP_WAITING' });
      });
    };
    if (reg.waiting) offer(reg.waiting);
    reg.addEventListener('updatefound', () => {
      const w = reg.installing;
      w?.addEventListener('statechange', () => {
        if (w.state === 'installed') offer(w);
      });
    });
    return reg;
  } catch (e) {
    console.warn('service worker registration failed', e);
    return null;
  }
}

/**
 * Renders the install hint into `slot` when appropriate.
 * @param {HTMLElement} slot
 * @param {{t: Function}} i18n
 */
export function setupInstallHint(slot, i18n) {
  if (!slot || typeof window === 'undefined') return;
  let deferred = null;
  const dismissed = () => {
    try {
      return localStorage.getItem(DISMISS_KEY) === '1';
    } catch {
      return false;
    }
  };
  const draw = () => {
    const kind = installHintKind({
      ios: isIos(navigator),
      android: isAndroid(navigator),
      secure: isSecure(window),
      standalone: isStandalone(window),
      hasPrompt: !!deferred,
      dismissed: dismissed(),
    });
    slot.replaceChildren();
    if (!kind) return;
    const t = i18n.t;
    const box = document.createElement('div');
    box.className = 'install-hint';
    box.setAttribute('role', 'note');
    const p = document.createElement('p');
    p.textContent = kind === 'ios' ? t('pwa.iosHint') : kind === 'android' ? t('pwa.androidHint') : t('pwa.installHint');
    box.append(p);
    const actions = document.createElement('div');
    actions.className = 'install-hint-actions';
    if (kind === 'prompt') {
      const install = document.createElement('button');
      install.type = 'button';
      install.className = 'btn btn-primary';
      install.textContent = t('pwa.install');
      install.addEventListener('click', async () => {
        const ev = deferred;
        deferred = null;
        if (ev) {
          ev.prompt();
          await ev.userChoice.catch(() => null);
        }
        draw();
      });
      actions.append(install);
    }
    const close = document.createElement('button');
    close.type = 'button';
    close.className = 'btn';
    close.textContent = t('pwa.dismiss');
    close.addEventListener('click', () => {
      try {
        localStorage.setItem(DISMISS_KEY, '1');
      } catch {
        /* ignore */
      }
      draw();
    });
    actions.append(close);
    box.append(actions);
    slot.append(box);
  };
  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    deferred = e;
    draw();
  });
  window.addEventListener('appinstalled', () => {
    deferred = null;
    draw();
  });
  if (i18n.onChange) i18n.onChange(draw);
  draw();
}

/**
 * HTTPS mode only: registers the worker and, when a new version is waiting, shows
 * "Update verfügbar / Update available" with a reload button in `slot`. Only that click activates the new worker
 * (SKIP_WAITING) and reloads. Over plain HTTP this does nothing and returns null.
 */
export async function setupServiceWorker(slot, i18n, url = '/sw.js', scope = '/') {
  return registerServiceWorker(url, scope, {
    onUpdateAvailable: (apply) => {
      if (!slot) return;
      const box = document.createElement('div');
      box.className = 'install-hint';
      box.setAttribute('role', 'status');
      const p = document.createElement('p');
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn btn-primary';
      const label = () => {
        p.textContent = i18n.t('pwa.updateAvailable');
        btn.textContent = i18n.t('pwa.updateReload');
      };
      label();
      if (i18n.onChange) i18n.onChange(label);
      btn.addEventListener('click', () => {
        btn.disabled = true;
        apply();
      });
      const actions = document.createElement('div');
      actions.className = 'install-hint-actions';
      actions.append(btn);
      box.append(p, actions);
      slot.append(box);
    },
  });
}
