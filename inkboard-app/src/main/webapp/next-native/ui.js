// UI helpers of the "Native" prototype: escaped HTML templates, icons, toasts, bottom sheets, confirm dialogs and the
// sticky save bar. Native <dialog> only; no secure-context API anywhere.

export const SPRITE = new URL('../vendor/bootstrap-icons/sprite.svg', import.meta.url).pathname;

class Raw {
  constructor(s) {
    this.s = s;
  }
  toString() {
    return this.s;
  }
}
export const raw = (s) => new Raw(String(s));
const ESC = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
export const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ESC[c]);
function fmt(v) {
  if (v === null || v === undefined || v === false) return '';
  if (Array.isArray(v)) return v.map(fmt).join('');
  if (v instanceof Raw) return v.s;
  return esc(v);
}
/** Tagged template: interpolations are escaped unless they are `raw()` or nested `html` results. */
export function html(strings, ...vals) {
  let out = '';
  strings.forEach((s, i) => {
    out += s;
    if (i < vals.length) out += fmt(vals[i]);
  });
  return new Raw(out);
}

export const icon = (name, cls = '') => raw(`<svg class="nx-icon ${cls}" aria-hidden="true" focusable="false"><use href="${SPRITE}#${name}"></use></svg>`);

let uidN = 0;
export const uid = (p = 'nx') => `${p}-${++uidN}`;

export function setHtml(el, tpl) {
  el.innerHTML = fmt(tpl);
  return el;
}

// ---------------------------------------------------------------- toasts

/** A toast (role=status, polite). `action` = {label, run}; the action button gets focus only if the user tabs to it. */
export function toast(message, { action = null, timeout = 5000 } = {}) {
  const region = document.querySelector('.nx-toasts');
  const el = document.createElement('div');
  el.className = 'nx-toast';
  setHtml(el, html`<span>${message}</span>${action ? html`<button type="button" class="btn btn-sm">${action.label}</button>` : ''}`);
  let timer = null;
  const close = () => {
    clearTimeout(timer);
    el.remove();
  };
  if (action) {
    el.querySelector('button').addEventListener('click', () => {
      close();
      action.run();
    });
  }
  region.append(el);
  timer = setTimeout(close, timeout);
  el.addEventListener('focusin', () => clearTimeout(timer));
  return close;
}

// ---------------------------------------------------------------- sheets

/**
 * Opens a bottom sheet (phones) / centered dialog (>= 768 px) with a native <dialog>.
 * `body` is an html`` template, `actions` buttons rendered in the footer: {label, kind, value, run}.
 * `run(form, dialog)` may return false to keep the sheet open. Resolves with the closing value.
 */
export function sheet({ title, body, actions = [], closeLabel, onMount, alert = false, t }) {
  const opener = document.activeElement;
  const dlg = document.createElement('dialog');
  const titleId = uid('sheet-title');
  dlg.className = 'nx-sheet' + (alert ? ' is-alert' : '');
  dlg.setAttribute('aria-labelledby', titleId);
  setHtml(dlg, html`
    ${alert ? '' : html`<div class="nx-sheet-grip" aria-hidden="true"></div>`}
    <form method="dialog" novalidate>
      ${alert ? '' : html`<div class="nx-sheet-head"><span></span><h2 id="${titleId}">${title}</h2>
        <button type="button" class="btn btn-plain nx-iconbtn nx-sheet-close" data-close aria-label="${closeLabel ?? t('common.close')}">${icon('x-lg')}</button></div>`}
      <div class="nx-sheet-body">${alert ? html`<h2 id="${titleId}">${title}</h2>` : ''}${body}</div>
      ${actions.length ? html`<div class="nx-sheet-foot">${actions.map((a, i) => html`<button type="${a.submit ? 'submit' : 'button'}" class="btn ${a.kind ?? 'btn-tinted'}" data-action="${i}">${a.icon ? icon(a.icon) : ''}${a.label}</button>`)}</div>` : ''}
    </form>`);
  document.body.append(dlg);
  const form = dlg.querySelector('form');
  return new Promise((resolve) => {
    let value = null;
    const done = (v) => {
      value = v;
      dlg.close();
    };
    dlg.addEventListener('close', () => {
      dlg.remove();
      if (opener && opener.isConnected && typeof opener.focus === 'function') opener.focus();
      resolve(value);
    });
    dlg.addEventListener('click', (e) => {
      if (e.target === dlg) done('backdrop');
      if (e.target.closest('[data-close]')) done('close');
    });
    const runAction = async (a) => {
      const r = a.run ? await a.run(form, dlg) : undefined;
      if (r !== false) done(a.value ?? r ?? 'ok');
    };
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      const a = actions.find((x) => x.submit);
      if (a) runAction(a);
    });
    dlg.querySelectorAll('[data-action]').forEach((b) => {
      const a = actions[Number(b.dataset.action)];
      if (!a.submit) b.addEventListener('click', () => runAction(a));
    });
    onMount?.(dlg, form, done);
    dlg.showModal();
    const first = dlg.querySelector('[autofocus]') ?? dlg.querySelector('input, select, textarea') ?? dlg.querySelector('[data-action]');
    first?.focus();
  });
}

/** Confirm dialog that names the object and the consequence; resolves true/false. */
export async function confirmDialog({ title, message, confirmLabel, cancelLabel, danger = true, t }) {
  const v = await sheet({
    t, alert: true, title,
    body: html`<p class="nx-muted mb-0">${message}</p>`,
    actions: [
      { label: cancelLabel ?? t('common.cancel'), kind: 'btn-tinted', value: 'cancel' },
      { label: confirmLabel, kind: danger ? 'btn-danger' : 'btn-primary', value: 'confirm' },
    ],
  });
  return v === 'confirm';
}

// ---------------------------------------------------------------- save bar

/**
 * One sticky save bar per page. `track(root)` watches inputs inside `root`; the bar shows when anything differs from the
 * snapshot. Returns { isDirty, reset, destroy }.
 */
export function saveBar({ t, onSave, onDiscard, root }) {
  const bar = document.createElement('div');
  bar.className = 'nx-savebar';
  bar.setAttribute('role', 'region');
  bar.setAttribute('aria-label', t('nx.save.region'));
  setHtml(bar, html`<span class="nx-savebar-text" aria-live="polite"></span>
    <button type="button" class="btn btn-plain" data-discard>${t('nx.save.discard')}</button>
    <button type="button" class="btn btn-primary" data-save>${t('nx.save.save')}</button>`);
  document.body.append(bar);
  const fields = () => [...root.querySelectorAll('input, select, textarea')].filter((f) => f.name);
  const value = (f) => (f.type === 'checkbox' || f.type === 'radio' ? String(f.checked) : f.value);
  let snap = new Map();
  const snapshot = () => {
    snap = new Map(fields().map((f) => [f, value(f)]));
  };
  const changed = () => fields().filter((f) => snap.has(f) && snap.get(f) !== value(f)).length + extra;
  let extra = 0;
  const update = () => {
    const n = changed();
    const visible = n > 0;
    bar.classList.toggle('is-visible', visible);
    document.body.classList.toggle('nx-has-savebar', visible);
    bar.querySelector('.nx-savebar-text').textContent = visible ? t(n === 1 ? 'nx.save.one' : 'nx.save.many', { n }) : '';
    bar.inert = !visible;
  };
  root.addEventListener('input', update);
  root.addEventListener('change', update);
  bar.querySelector('[data-save]').addEventListener('click', async () => {
    if ((await onSave?.()) === false) return;
    extra = 0;
    snapshot();
    update();
  });
  bar.querySelector('[data-discard]').addEventListener('click', () => {
    for (const [f, v] of snap) {
      if (f.type === 'checkbox' || f.type === 'radio') f.checked = v === 'true';
      else f.value = v;
      f.dispatchEvent(new Event('nx-reset', { bubbles: true }));
    }
    extra = 0;
    onDiscard?.();
    update();
  });
  snapshot();
  update();
  return {
    isDirty: () => changed() > 0,
    reset: () => {
      extra = 0;
      snapshot();
      update();
    },
    /** Changes that are not form fields (e.g. a focal point). */
    bump: () => {
      extra += 1;
      update();
    },
    destroy: () => {
      bar.remove();
      document.body.classList.remove('nx-has-savebar');
    },
  };
}

// ---------------------------------------------------------------- formatting

export function fmtDate(lang, d, opts) {
  return new Intl.DateTimeFormat(lang === 'de' ? 'de-DE' : 'en-GB', { timeZone: 'Europe/Berlin', ...opts }).format(d);
}

/** "vor 3 Min." / "3 min ago" */
export function fmtAgo(lang, then, now) {
  const rtf = new Intl.RelativeTimeFormat(lang === 'de' ? 'de-DE' : 'en-GB', { numeric: 'auto', style: 'short' });
  const s = Math.round((then - now) / 1000);
  const abs = Math.abs(s);
  if (abs < 60) return rtf.format(0, 'minute');
  if (abs < 3600) return rtf.format(Math.round(s / 60), 'minute');
  if (abs < 86400) return rtf.format(Math.round(s / 3600), 'hour');
  return rtf.format(Math.round(s / 86400), 'day');
}

export const isoDay = (d) => {
  const p = new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin', year: 'numeric', month: '2-digit', day: '2-digit' }).format(d);
  return p;
};
export const addDays = (iso, n) => {
  const d = new Date(iso + 'T12:00:00Z');
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
};
export const dayDate = (iso) => new Date(iso + 'T12:00:00Z');
