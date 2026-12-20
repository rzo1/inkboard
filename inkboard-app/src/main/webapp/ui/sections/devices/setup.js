// Device detail, section "Kindle einrichten": the server URL the Kindle reaches Inkboard at, the downloads of the
// kindle-dash package (zip) and its two files (fetched first and saved only on success, so an error is shown instead
// of being saved as a file), the image URL with the access token (shown ONLY here, never on the list) and the five
// installation steps (collapsed once the device has been seen). Over plain HTTP: blob + object URL, no clipboard.

import { h, icon, group, button, busy, toast, setFieldError } from '../../components/index.js';
import { ApiError, mapError } from '../../../lib/api.js';
import { kindleDashPath, suggestedServerUrl, validServerUrl, stateOf } from './model.js';

/** Saves a blob under `name` through an object URL (works over plain HTTP). */
function saveBlob(blob, name) {
  const url = URL.createObjectURL(blob);
  const link = h('a', { href: url, download: name, hidden: true });
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}

/** GET of a binary admin resource with the session cookie (no CSRF needed for GET); errors as ApiError. */
async function fetchBinary(ctx, path, accept) {
  const doFetch = ctx.mock ? ctx.mock.fetch : (u, i) => fetch(u, i);
  let res;
  try {
    res = await doFetch(path, { method: 'GET', headers: { Accept: accept, 'Accept-Language': ctx.lang }, credentials: 'same-origin', cache: 'no-store', signal: ctx.signal });
  } catch (e) {
    if (e?.name === 'AbortError') throw e;
    throw new ApiError(mapError(0, null));
  }
  if (!res.ok) {
    let body = null;
    try {
      body = await res.json();
    } catch {
      body = null;
    }
    throw new ApiError(mapError(res.status, body, { retryAfter: res.headers?.get?.('Retry-After') ?? null }));
  }
  return res.blob();
}

/**
 * @param {object} ctx
 * @param {object} target GET /api/admin/targets/{id}
 * @param {{open?: boolean}} [o] open: show the steps expanded (new device, ?setup=1, a fix link)
 */
export function setupSection(ctx, target, o = {}) {
  const serverId = 'devices-server';
  const server = h('input', {
    class: 'ui-input', id: serverId, type: 'url', inputmode: 'url', autocapitalize: 'none', spellcheck: 'false', autocomplete: 'off',
    placeholder: 'http://truenas:8080', 'aria-describedby': `${serverId}-hint`, value: suggestedServerUrl(location.origin),
    // not part of the device settings: never tracked by the save bar, never submitted
    dataset: { untracked: '' },
  });
  server.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') e.preventDefault();
  });
  const serverField = h('div', { class: 'ui-field' },
    h('label', { class: 'ui-label', for: serverId, text: ctx.t('devices.setup.server') }),
    server,
    h('p', { class: 'ui-hint', id: `${serverId}-hint`, text: ctx.t('devices.setup.serverHint') }));

  const download = (file, label, kind) => {
    const isZip = file.endsWith('.zip');
    const btn = button({ label, kind, icon: 'download', class: 'devices-download', attrs: { 'data-file': file } });
    btn.addEventListener('click', () => busy(btn, async () => {
      if (!validServerUrl(server.value)) {
        setFieldError(server, ctx.t('devices.setup.serverInvalid'));
        server.focus();
        return;
      }
      setFieldError(server, null);
      try {
        const blob = await fetchBinary(ctx, kindleDashPath(target.id, file, server.value), isZip ? 'application/zip' : 'text/x-shellscript');
        const name = isZip ? `inkboard-kindle-${target.id}.zip` : file;
        saveBlob(blob, name);
        toast(ctx.t('devices.setup.downloaded', { file: name }), { kind: 'success' });
      } catch (err) {
        if (err?.name === 'AbortError') return;
        if (err?.kind === 'validation') {
          setFieldError(server, ctx.t('devices.setup.serverInvalid'));
          server.focus();
          return;
        }
        // a lost session: a JSON call lets the shell show the re-login
        if (err?.kind === 'unauthorized') await ctx.api.request('GET', `/api/admin/targets/${encodeURIComponent(target.id)}`).catch(() => {});
        ctx.handleError(err);
      }
    }));
    return btn;
  };

  const code = (text) => h('pre', { class: 'devices-code' }, h('code', { text }));
  const ext = (href, text) => h('a', { href, target: '_blank', rel: 'noopener noreferrer' }, h('span', { text }), icon('box-arrow-up-right'));
  const seen = stateOf(target) !== 'NEVER_SEEN';
  const steps = h('details', { class: 'devices-steps', id: 'devices-steps', open: o.open || !seen },
    h('summary', {}, h('span', { class: 'devices-steps-title', text: ctx.t('devices.setup.steps') }), icon('chevron-down', { class: 'devices-steps-chev' })),
    h('ol', {},
      h('li', { text: ctx.t('devices.setup.step1') }),
      h('li', { text: ctx.t('devices.setup.step2') }),
      h('li', {}, h('span', { text: ctx.t('devices.setup.step3') }), code('sh /mnt/us/inkboard-kindle/install.sh /mnt/us/dashboard')),
      h('li', {}, h('span', { text: ctx.t('devices.setup.step4') }), code('/mnt/us/dashboard/local/fetch-dashboard.sh /tmp/test.png && eips -g /tmp/test.png')),
      h('li', {}, h('span', { text: ctx.t('devices.setup.step5') }), code('/mnt/us/dashboard/stop.sh; /mnt/us/dashboard/start.sh\nrm -r /mnt/us/inkboard-kindle'))),
    h('p', { class: 'ui-small devices-links' }, h('span', { text: `${ctx.t('devices.setup.links')}: ` }),
      ext('https://kindlemodding.org/jailbreaking/index.html', 'Jailbreak'), ' · ',
      ext('https://kindlemodding.org/jailbreaking/Legacy/post-jailbreak/installing-kual-mrpi/', 'KUAL'), ' · ',
      ext('https://github.com/pascalw/kindle-dash', 'kindle-dash')));

  const imageUrl = target.tokenUnreadable
    ? h('p', { class: 'ui-form-alert', role: 'alert' }, icon('exclamation-triangle-fill'), h('span', { text: ctx.t('devices.setup.tokenUnreadable') }))
    : h('div', { class: 'ui-field devices-url' },
      h('span', { class: 'ui-label', id: 'devices-url-label', text: ctx.t('devices.setup.imageUrl') }),
      h('code', { class: 'ui-mono devices-url-value', 'aria-labelledby': 'devices-url-label', text: `${location.origin}${target.imagePath ?? ''}` }),
      h('p', { class: 'ui-hint', text: ctx.t('devices.setup.tokenWarning') }));

  const downloads = [
    download('inkboard-kindle.zip', ctx.t('devices.setup.zip'), 'primary'),
    download('fetch-dashboard.sh', ctx.t('devices.setup.fetch'), 'plain'),
    download('env.sh', ctx.t('devices.setup.env'), 'plain'),
  ];
  // without a readable token the package cannot work: regenerate it in the danger zone first
  if (target.tokenUnreadable) for (const b of downloads) b.disabled = true;
  return group({
    title: ctx.t('devices.setup.title'),
    id: 'devices-setup',
    class: ['devices-setup', o.open && 'is-highlight'],
    children: h('div', { class: 'ui-fields' },
      h('p', { class: 'ui-muted devices-intro', text: ctx.t('devices.setup.intro') }),
      serverField,
      h('div', { class: 'devices-downloads' }, downloads),
      imageUrl,
      steps),
  });
}
