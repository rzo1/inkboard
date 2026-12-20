/* The one Inkboard service worker (optional, HTTPS mode only), registered by the admin UI (ui/app.js) and the layout
 * editor (pwa/install.js) at '/sw.js' with scope '/'. It lives at the root so its scope covers the whole app; the
 * worker itself and its routing rules are pwa/service-worker.js and pwa/sw-routes.js (unit tested). */
/* global importScripts */
importScripts('/pwa/service-worker.js');
