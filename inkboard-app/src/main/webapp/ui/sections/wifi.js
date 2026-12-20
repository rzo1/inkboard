// Section "WLAN für Gäste" (wifi): the household's networks that the widget "WLAN-QR-Code" shows to guests.
//
//   #/wifi       list: name, SSID · security · password state, "versteckt" badge; "+" opens the add sheet
//   #/wifi/<id>  detail: the QR code as the Kindle shows it (server-rendered widget preview), name, SSID (byte
//                counter, Android quote warning), hidden switch, security, password (write-only, reveal toggle for
//                the typed text), save bar with the edit-conflict handling, "WLAN löschen" in the danger zone
//
// The password is stored encrypted and never sent back by the server (`hasPassword` only): an empty field keeps it,
// "Offen" removes it. API (inkboard-module-wifi WifiResource): GET/POST /api/admin/wifi/networks,
// GET/PUT/DELETE /api/admin/wifi/networks/{id} (PUT with `version`, 409 {current}), GET …/{id}/preview.png.
import {
  h, icon, uid, group, list, row, card, emptyState, errorState, skeleton, loadInto, openSheet, field, checkbox, help,
  toast, saveBar, dangerZone, setFieldError, clearErrors, formAlert, errorText, wireValidation, button,
} from '../components/index.js';
import {
  SECURITY, MAX_NAME, MAX_NETWORKS, androidStripsQuotes, afterConflict, nameProblem, networkBody, passwordProblem,
  previewPath, previewQuery, problemKey, serverProblems, ssidProblem, utf8Length, MAX_SSID_BYTES, MAX_PASSWORD,
} from './wifi/model.js';
import { fetchPng } from './wifi/png.js';

const BASE = '/api/admin/wifi/networks';
const enc = encodeURIComponent;

export const routes = {
  '': listPage,
  ':id': detailPage,
};

const sessionError = (err) => err?.kind === 'unauthorized' || err?.kind === 'password_change_required';

/** "SSID · WPA · Passwort gespeichert" (user strings are only ever put in as text). */
export function networkSummary(t, n) {
  return t('wifi.row.sub', {
    ssid: n.ssid,
    security: t(`wifi.security.short.${n.security}`),
    password: t(n.hasPassword ? 'wifi.passwordStored' : 'wifi.noPassword'),
  });
}

/**
 * Shows a failed save inline, translated: validation problems under their fields, everything else (limit, not
 * found, server) in the form alert.
 */
export function showServerErrors(ctx, form, err) {
  clearErrors(form);
  if (err?.kind === 'limit_reached') {
    formAlert(form, ctx.t('wifi.error.limit', { max: MAX_NETWORKS }));
    return;
  }
  if (err?.kind === 'not_found') {
    formAlert(form, ctx.t('wifi.error.gone'));
    return;
  }
  if (err?.kind !== 'validation') {
    formAlert(form, errorText(err));
    return;
  }
  const problems = serverProblems(err.fields);
  let first = null;
  const other = [];
  for (const [name, code] of Object.entries(problems)) {
    const control = form.querySelector(`[name="${CSS.escape(name)}"]`);
    const text = ctx.t(problemKey(name, code));
    if (control && !control.closest('[hidden]')) {
      setFieldError(control, text);
      first ??= control;
    } else other.push(text);
  }
  if (!first || other.length) formAlert(form, other.length ? other.join(' ') : errorText(err));
  first?.focus();
}

// ------------------------------------------------------------------ the network fields (sheet and detail)

/**
 * The fields of a network: name, SSID, security, password (with reveal toggle), hidden. Live hints: SSID bytes,
 * Android's quote stripping, what "Offen" does to a stored password.
 *
 * @param {object} ctx
 * @param {object|null} network the stored network (null: a new one)
 * @returns {{network: Node, security: Node, values: () => object, setStored: (n: object) => void,
 *   clearPassword: () => void, sync: () => void, controls: object}}
 */
export function networkFields(ctx, network) {
  const t = ctx.t;
  let stored = network;
  const nameField = field({
    name: 'name', label: t('wifi.name'), required: true, value: network?.name ?? '',
    attrs: { maxlength: MAX_NAME, autocomplete: 'off', autocapitalize: 'sentences', placeholder: t('wifi.namePlaceholder'), enterkeyhint: 'next' },
    validate: (v) => {
      const p = nameProblem(v);
      return p ? t(problemKey('name', p)) : null;
    },
  });
  const ssidField = field({
    name: 'ssid', label: t('wifi.ssid'), required: true, value: network?.ssid ?? '',
    hint: t('wifi.ssidHint', { bytes: 0, max: MAX_SSID_BYTES }),
    attrs: { maxlength: MAX_SSID_BYTES, autocomplete: 'off', autocapitalize: 'off', autocorrect: 'off', spellcheck: 'false', enterkeyhint: 'next' },
    validate: (v) => {
      const p = ssidProblem(v);
      return p ? t(problemKey('ssid', p)) : null;
    },
  });
  const ssidHint = ssidField.querySelector('.ui-hint');
  const ssidQuotes = warning(t('wifi.quotesSsid'));
  ssidField.append(ssidQuotes);

  const hiddenField = checkbox({ name: 'hidden', label: t('wifi.hidden'), checked: !!network?.hidden, switch: true, hint: t('wifi.hiddenHint') });

  const securityField = field({
    name: 'security', label: t('wifi.security'), as: 'select', value: network?.security ?? 'WPA',
    options: SECURITY.map((s) => ({ value: s, label: t(`wifi.security.${s}`) })),
  });
  securityField.append(help(t('wifi.securityHint'), t('wifi.securityHelp')));
  const security = securityField.control;

  const passwordField = field({
    name: 'password', label: t('wifi.password'), type: 'password', hint: ' ',
    attrs: { maxlength: MAX_PASSWORD, autocomplete: 'new-password', autocapitalize: 'off', autocorrect: 'off', spellcheck: 'false', enterkeyhint: 'done' },
    validate: (v) => {
      const p = passwordProblem(security.value, v, { hasStored: !!stored?.hasPassword });
      return p ? t(problemKey('password', p)) : null;
    },
  });
  const password = passwordField.control;
  const passwordHint = passwordField.querySelector('.ui-hint');
  const reveal = h('button', {
    type: 'button', class: 'wifi-reveal', 'aria-pressed': 'false', 'aria-controls': password.id, 'aria-label': t('wifi.reveal.show'),
  }, icon('eye'));
  const secret = h('div', { class: 'wifi-secret' });
  password.replaceWith(secret);
  secret.append(password, reveal);
  const setReveal = (on) => {
    password.type = on ? 'text' : 'password';
    reveal.setAttribute('aria-pressed', String(on));
    reveal.setAttribute('aria-label', t(on ? 'wifi.reveal.hide' : 'wifi.reveal.show'));
    reveal.replaceChildren(icon(on ? 'eye-slash' : 'eye'));
  };
  reveal.addEventListener('click', () => setReveal(password.type === 'password'));
  const passwordQuotes = warning(t('wifi.quotesPassword'));
  passwordField.append(passwordQuotes, help(t('wifi.passwordRules'), t('wifi.passwordHelp')));
  const passwordPart = h('div', { class: 'wifi-password' }, passwordField);
  const openHint = h('p', { class: ['ui-hint', 'wifi-open-hint'], role: 'note', text: t('wifi.openHint') });

  const sync = () => {
    const open = security.value === 'nopass';
    passwordPart.hidden = open;
    openHint.hidden = !open || !stored?.hasPassword;
    const bytes = utf8Length(ssidField.control.value);
    ssidHint.textContent = t('wifi.ssidHint', { bytes, max: MAX_SSID_BYTES });
    ssidHint.classList.toggle('wifi-over', bytes > MAX_SSID_BYTES);
    ssidQuotes.hidden = !androidStripsQuotes(ssidField.control.value);
    passwordQuotes.hidden = open || !androidStripsQuotes(password.value);
    password.placeholder = stored?.hasPassword ? t('wifi.passwordKept') : '';
    passwordHint.textContent = stored?.hasPassword ? t('wifi.passwordStoredHint') : t('wifi.passwordNewHint');
  };
  for (const c of [security, ssidField.control, password]) {
    c.addEventListener('input', sync);
    c.addEventListener('change', sync);
  }
  // a changed type may make the typed (or the stored) password invalid: re-check a shown error
  security.addEventListener('change', () => {
    if (password.getAttribute('aria-invalid') === 'true') setFieldError(password, password.uiValidate());
  });
  sync();

  return {
    network: [nameField, ssidField, hiddenField],
    security: [securityField, passwordPart, openHint],
    controls: { name: nameField.control, ssid: ssidField.control, security, password, hidden: hiddenField.control, reveal },
    values: () => ({
      name: nameField.control.value, ssid: ssidField.control.value, security: security.value,
      password: password.value, hidden: hiddenField.control.checked,
    }),
    setStored(n) {
      stored = n;
      sync();
    },
    clearPassword() {
      password.value = '';
      setReveal(false);
      sync();
    },
    sync,
  };
}

function warning(text) {
  return h('p', { class: 'wifi-warn', role: 'note', hidden: true }, icon('exclamation-triangle-fill'), h('span', { text }));
}

// ------------------------------------------------------------------ list

async function listPage(ctx) {
  const t = ctx.t;
  let count = 0;
  const body = ctx.page({
    title: t('nav.wifi'),
    actions: [{ icon: 'plus-lg', label: t('wifi.add'), onClick: () => addNetwork(ctx, count), attrs: { id: 'wifi-add' } }],
  });
  await loadInto(body, () => ctx.api.request('GET', BASE, { signal: ctx.signal }), (networks) => {
    count = networks?.length ?? 0;
    const widgetHint = h('div', { class: 'wifi-widget-hint' },
      icon('qr-code-scan'),
      h('p', {}, h('span', { text: t('wifi.widgetHint') }), ' ',
        h('a', { class: 'wifi-editor-link', href: ctx.href('editor') }, h('span', { text: t('wifi.openEditor') }), icon('chevron-right'))));
    if (!count) {
      body.append(emptyState({
        icon: 'qr-code', title: t('wifi.empty.title'), text: t('wifi.empty.text'),
        action: { label: t('wifi.empty.action'), icon: 'plus-lg', onClick: () => addNetwork(ctx, 0) },
      }), widgetHint);
      return;
    }
    body.append(
      group({
        title: t('wifi.list.title'),
        class: 'wifi-group',
        footer: t('wifi.intro'),
        children: list(networks.map((n) => row({
          title: n.name,
          badge: n.hidden ? { text: t('wifi.badge.hidden') } : null,
          sub: networkSummary(t, n),
          href: ctx.href('wifi', n.id),
          icon: { name: n.security === 'nopass' ? 'unlock' : 'wifi', tone: 'accent' },
          class: 'wifi-row',
        })), { lead: true, label: t('wifi.list.title'), class: 'wifi-list' }),
      }),
      widgetHint);
  }, { signal: ctx.signal, rows: 3 });
}

// ------------------------------------------------------------------ add

async function addNetwork(ctx, count) {
  const t = ctx.t;
  if (count >= MAX_NETWORKS) {
    toast(t('wifi.error.limit', { max: MAX_NETWORKS }), { kind: 'error' });
    return;
  }
  let fields;
  const created = await openSheet({
    title: t('wifi.add.title'),
    class: 'wifi-sheet',
    submitLabel: t('wifi.add.submit'),
    content: () => {
      fields = networkFields(ctx, null);
      fields.controls.name.autofocus = true;
      return [...fields.network, ...fields.security];
    },
    onSubmit: async (form, { dialog }) => {
      try {
        return await ctx.api.request('POST', BASE, { body: networkBody(fields.values(), null) });
      } catch (err) {
        if (sessionError(err)) throw err;
        showServerErrors(ctx, form, err);
        dialog.dataset.dirty = '';
        return false;
      }
    },
  });
  if (!created) return;
  const live = ctx.current();
  toast(t('wifi.add.created', { name: created.name }), { kind: 'success' });
  live?.go(ctx.href('wifi', created.id));
}

// ------------------------------------------------------------------ detail

async function detailPage(ctx) {
  const t = ctx.t;
  const id = ctx.params.id;
  const body = ctx.page({ title: t('nav.wifi') });
  body.replaceChildren(skeleton({ rows: 6 }));
  let network;
  try {
    network = await ctx.api.request('GET', `${BASE}/${enc(id)}`, { signal: ctx.signal });
  } catch (err) {
    if (ctx.signal.aborted || err?.name === 'AbortError' || sessionError(err)) return;
    if (err?.kind === 'not_found') {
      body.replaceChildren(emptyState({
        icon: 'wifi-off', title: t('common.notFound.title'), text: t('wifi.detail.notFound'),
        action: { label: t('wifi.detail.back'), href: ctx.href('wifi') },
      }));
      return;
    }
    if (!err?.kind) console.error(err);
    body.replaceChildren(errorState({ error: err, onRetry: () => ctx.rerender() }));
    return;
  }
  if (ctx.signal.aborted) return;
  ctx.setTitle(network.name);
  body.replaceChildren();

  // ---- QR preview (the stored network, as the Kindle shows it)
  const qr = qrPreview(ctx);
  qr.load(network);

  // ---- form
  const fields = networkFields(ctx, network);
  const conflictBox = h('div', { class: 'wifi-conflict', role: 'status', hidden: true });
  const form = h('form', { class: 'wifi-form', novalidate: true },
    conflictBox,
    group({ title: t('wifi.detail.network'), children: h('div', { class: 'ui-fields' }, fields.network) }),
    group({ title: t('wifi.detail.security'), footer: t('wifi.detail.securityFoot'), children: h('div', { class: 'ui-fields' }, fields.security) }));
  wireValidation(form);

  const showConflict = (current) => {
    conflictBox.replaceChildren(
      icon('exclamation-triangle-fill'),
      h('div', {},
        h('p', { class: 'wifi-conflict-title', text: t('wifi.conflict') }),
        h('p', { text: t('wifi.conflictStored', {
          name: current.name, ssid: current.ssid, security: t(`wifi.security.short.${current.security}`),
          password: t(current.hasPassword ? 'wifi.passwordStored' : 'wifi.noPassword'),
        }) })));
    conflictBox.hidden = false;
    conflictBox.scrollIntoView?.({ block: 'nearest' });
  };

  const bar = saveBar({
    form, ctx,
    onSave: async () => {
      const payload = { ...networkBody(fields.values(), network), version: network.version };
      try {
        const saved = await ctx.api.request('PUT', `${BASE}/${enc(network.id)}`, { body: payload });
        network = saved;
        conflictBox.hidden = true;
        fields.setStored(saved);
        fields.clearPassword();
        fields.controls.name.value = saved.name;
        ctx.setTitle(saved.name);
        qr.load(saved);
        setTimeout(syncDraft, 0); // after the save bar took the new state as saved
        return true;
      } catch (err) {
        if (sessionError(err)) return false;
        const current = afterConflict(network, err);
        if (current !== network) {
          // changed elsewhere: show what is stored now and take over its version, so saving again applies the
          // typed values on purpose (the inputs stay as they are)
          network = current;
          fields.setStored(current);
          showConflict(current);
          ctx.setTitle(current.name);
          qr.load(current);
          clearErrors(form);
          return false;
        }
        showServerErrors(ctx, form, err);
        return false;
      }
    },
    onDiscard: () => {
      clearErrors(form);
      fields.clearPassword();
      fields.sync();
    },
  });
  const draftNote = qr.draftNote;
  const syncDraft = () => {
    draftNote.hidden = !bar.isDirty();
  };
  form.addEventListener('input', syncDraft);
  form.addEventListener('change', syncDraft);
  bar.element.addEventListener('click', () => setTimeout(syncDraft, 0));

  const danger = dangerZone({
    actions: [{
      label: t('wifi.delete.action'),
      description: t('wifi.delete.description'),
      confirm: {
        title: t('wifi.delete.title', { name: network.name }),
        message: t('wifi.deleteConfirm', { name: network.name }),
        confirmLabel: t('wifi.delete.submit'),
      },
      run: () => deleteNetwork(ctx, network, bar),
    }],
  });
  danger.querySelector('button')?.setAttribute('id', 'wifi-delete');

  const editorHint = h('p', { class: 'wifi-widget-hint' }, icon('qr-code-scan'),
    h('span', {}, h('span', { text: t('wifi.widgetHint') }), ' ',
      h('a', { class: 'wifi-editor-link', href: ctx.href('editor') }, h('span', { text: t('wifi.openEditor') }), icon('chevron-right'))));

  body.append(qr.element, form, editorHint, danger);
  bar.reset();
  syncDraft();
}

async function deleteNetwork(ctx, network, bar) {
  const t = ctx.t;
  try {
    await ctx.api.request('DELETE', `${BASE}/${enc(network.id)}`);
  } catch (err) {
    if (sessionError(err)) return;
    if (err?.kind === 'conflict' || err?.kind === 'busy') {
      // changed meanwhile: look at it again before deleting
      toast(t('wifi.deleteConflict'), { kind: 'error' });
      bar.reset();
      ctx.current()?.rerender();
      return;
    }
    if (err?.kind !== 'not_found') throw err; // already gone: same outcome
  }
  bar.reset();
  toast(t('wifi.delete.done', { name: network.name }), { kind: 'success' });
  ctx.current()?.back(ctx.href('wifi'));
}

/** The QR card: loads the server-rendered widget of the stored network; revokes its object URLs. */
function qrPreview(ctx) {
  const t = ctx.t;
  const paper = h('div', { class: 'wifi-paper' });
  const draftNote = h('p', { class: ['ui-hint', 'wifi-draft'], role: 'note', hidden: true, text: t('wifi.preview.draft') });
  const captionId = uid('wifi-qr');
  const element = card({
    title: t('wifi.preview.title'), icon: 'qr-code', class: 'wifi-qr',
    children: [paper, h('p', { class: 'ui-hint', id: captionId, text: t('wifi.previewHint') }), draftNote],
  });
  let url = null;
  let request = 0;
  const revoke = () => {
    if (url) URL.revokeObjectURL(url);
    url = null;
  };
  ctx.onCleanup(revoke);

  async function load(network) {
    const mine = ++request;
    paper.classList.add('is-loading');
    paper.setAttribute('aria-busy', 'true');
    if (!paper.querySelector('img')) paper.replaceChildren(h('span', { class: 'visually-hidden', text: t('common.loading') }));
    try {
      const next = await fetchPng(ctx, previewPath(network), { query: previewQuery(network, ctx.lang), signal: ctx.signal });
      if (mine !== request || ctx.signal.aborted) {
        URL.revokeObjectURL(next);
        return;
      }
      const img = h('img', { class: 'wifi-qr-img', src: next, alt: t('wifi.previewAlt', { name: network.name }), 'aria-describedby': captionId });
      revoke();
      url = next;
      paper.replaceChildren(img);
    } catch (err) {
      if (mine !== request || ctx.signal.aborted || err?.name === 'AbortError') return;
      if (sessionError(err)) return;
      paper.replaceChildren(h('div', { class: 'wifi-qr-error', role: 'alert' },
        icon('exclamation-triangle-fill'),
        h('p', { text: `${t('wifi.previewFailed')} ${errorText(err)}` }),
        button({ label: t('common.retry'), kind: 'secondary', icon: 'arrow-clockwise', small: true, onClick: () => load(network) })));
    } finally {
      if (mine === request) {
        paper.classList.remove('is-loading');
        paper.removeAttribute('aria-busy');
      }
    }
  }
  return { element, load, draftNote };
}
