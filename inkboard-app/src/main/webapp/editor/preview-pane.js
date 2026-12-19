// Live preview of the server-rendered page PNG. Debounced refresh, abort of stale requests,
// cache busting (in lib/api.js), object URLs revoked after the next image has loaded.

import { h, render, debounce, uid } from '../lib/dom.js';
import { errorMessageKey } from '../lib/api.js';
import { wallToInstant } from '../lib/tz.js';

/**
 * @param {HTMLElement} container
 * @param {object} o
 * @param {object} o.i18n
 * @param {object} o.api
 * @param {() => {targetId, pageId, draft: object[]|null}|null} o.getRequest draft = unsaved widgets or null
 * @param {() => object} [o.getTarget] for the target time zone (P4)
 * @param {number} [o.delayMs]
 */
export function createPreviewPane(container, o) {
  const t = o.i18n.t;
  let url = null;
  let abort = null;
  let at = '';
  let seq = 0;
  const img = h('img', { class: 'page-preview-img', alt: '' });
  const status = h('p', { class: 'muted small', role: 'status', 'aria-live': 'polite' });
  const atId = uid('preview-at');
  let atInput;
  let refreshBtn;
  let atLabel;
  const tz = () => o.getTarget?.()?.timezone || 'Europe/Berlin';

  function build() {
    atLabel = h('label', { for: atId, text: t('preview.at', { tz: tz() }) });
    atInput = h('input', {
      id: atId,
      type: 'datetime-local',
      value: at,
      onchange: (e) => {
        at = e.target.value;
        refresh.flush();
        refresh();
      },
    });
    refreshBtn = h('button', { type: 'button', class: 'btn', text: t('preview.refresh'), onclick: () => refreshNow() });
    img.alt = t('preview.pageAlt');
    render(
      container,
      h('div', { class: 'preview-frame', 'aria-busy': 'false' }, img),
      status,
      h('div', { class: 'preview-controls' }, h('div', { class: 'field' }, atLabel, atInput, h('p', { class: 'field-help', text: t('preview.atHelp') })), refreshBtn),
    );
  }

  async function refreshNow() {
    const req = o.getRequest();
    if (!req) {
      img.removeAttribute('src');
      status.textContent = t('preview.noPage');
      return;
    }
    if (abort) abort.abort();
    abort = new AbortController();
    const mySeq = ++seq;
    const frame = container.querySelector('.preview-frame');
    frame?.setAttribute('aria-busy', 'true');
    status.textContent = t('preview.loading');
    try {
      const newUrl = await o.api.pagePreview(req.targetId, req.pageId, {
        view: 'logical',
        // P4: the entered value is a wall time of the TARGET (Kindle), not of this phone/PC
        at: at ? wallToInstant(at, tz())?.toISOString() : undefined,
        draft: req.draft || undefined,
        version: req.draft ? req.version : undefined,
        grid: req.draft ? req.grid : undefined,
        signal: abort.signal,
      });
      if (mySeq !== seq) {
        URL.revokeObjectURL(newUrl);
        return;
      }
      const old = url;
      url = newUrl;
      await new Promise((resolve) => {
        img.onload = resolve;
        img.onerror = resolve;
        img.src = newUrl;
      });
      if (old) URL.revokeObjectURL(old);
      status.textContent = req.draft ? t('preview.updatedDraft', { time: new Date().toLocaleTimeString(o.i18n.lang) }) : t('preview.updated', { time: new Date().toLocaleTimeString(o.i18n.lang) });
      container.dataset.loaded = String(mySeq);
    } catch (e) {
      if (e.name === 'AbortError') return;
      status.textContent = e.kind === 'validation' ? t('preview.invalidConfig') : e.kind === 'conflict' ? t('preview.stale') : t(errorMessageKey(e));
    } finally {
      if (mySeq === seq) frame?.setAttribute('aria-busy', 'false');
    }
  }

  const refresh = debounce(refreshNow, o.delayMs ?? 700);
  build();

  return {
    refresh,
    refreshNow,
    relabel: build,
  };
}
