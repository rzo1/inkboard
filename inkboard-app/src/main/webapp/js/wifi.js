// Wi-Fi ("WLAN"): the household's networks that the "Wi-Fi QR code" widget shows to guests. The password is
// write-only: it is never sent back by the server; an empty field keeps the stored one. WPA, SAE and WEP always need a
// password, so there is no "remove" switch: choosing "open" (nopass) removes the stored password.
import {api} from './api.js';
import {t, currentLanguage} from './i18n.js';
import {el, errorText, form, formsDirty, input} from './views.js';
import {setLeaveGuard} from './sections.js';
import {selectField} from './persons.js';

const SECURITY = ['WPA', 'SAE', 'WEP', 'nopass'];

/** UTF-8 length of a text (an SSID has at most 32 bytes; umlauts count twice). */
export function utf8Length(text) {
  return new TextEncoder().encode(String(text || '')).length;
}

/**
 * Whether Android would read a value differently from the code: it strips double quotes around a value (AOSP
 * addQuotationIfNeeded). Only a warning; the value is saved and encoded as typed.
 */
export function androidStripsQuotes(value) {
  const text = String(value || '');
  return text.length >= 2 && text.startsWith('"') && text.endsWith('"');
}

/**
 * The network the form continues from after a failed save: on a 409 edit conflict the server's current state (its
 * version makes the next save go through, deliberately over the other change); otherwise unchanged.
 */
export function afterConflict(network, error) {
  return error && error.status === 409 && error.code === 'conflict' && error.current && typeof error.current === 'object'
    ? error.current : network;
}

/**
 * The request body of the network form. A typed password is sent (set); an empty field is left out, which keeps the
 * stored one (a new network sends null, the server then asks for one). An open network sends null to remove a
 * stored password. The SSID is sent exactly as typed (spaces are part of a network name).
 */
export function networkBody(values, existing) {
  const data = {name: values.name.trim(), ssid: values.ssid, security: values.security, hidden: values.hidden};
  if (values.security === 'nopass') {
    if (existing && existing.hasPassword) {
      data.password = null;
    }
  } else if (values.password) {
    data.password = values.password;
  } else if (!existing) {
    data.password = null;
  }
  return data;
}

function checkbox(id, label, checked) {
  const box = el('input', {type: 'checkbox', id, checked});
  return {field: box, node: el('label', {class: 'check', for: id}, box, el('span', {text: label}))};
}

function networkForm(loaded, onSaved, onCancel) {
  let network = loaded;
  const n = network || {security: 'WPA', hidden: false};
  const id = n.id || 'new';
  const name = input('wifi-name-' + id, t('wifi.name'), 'text', {maxlength: 100, value: n.name || '',
    placeholder: t('wifi.namePlaceholder')});
  const ssid = input('wifi-ssid-' + id, t('wifi.ssid'), 'text', {maxlength: 32, value: n.ssid || '',
    autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false'});
  const ssidHint = el('p', {class: 'hint'});
  const security = selectField('wifi-security-' + id, t('wifi.security'),
    SECURITY.map((value) => [value, t('wifi.security.' + value)]), n.security);
  const password = input('wifi-password-' + id, t('wifi.password'), 'password', {maxlength: 64,
    autocomplete: 'new-password', autocapitalize: 'off', spellcheck: 'false',
    placeholder: n.hasPassword ? t('wifi.passwordKept') : ''});
  const reveal = checkbox('wifi-reveal-' + id, t('wifi.showPassword'), false);
  const hidden = checkbox('wifi-hidden-' + id, t('wifi.hidden'), n.hidden);
  const passwordPart = el('div', {class: 'stack'}, password.node,
    el('p', {class: 'hint', text: t('wifi.passwordHint')}), reveal.node);
  const openHint = el('p', {class: 'hint', text: t('wifi.openHint')});
  const ssidQuotes = el('p', {class: 'message', text: t('wifi.quotesSsid')});
  const passwordQuotes = el('p', {class: 'message', text: t('wifi.quotesPassword')});
  const conflictBox = el('div', {class: 'message', role: 'status'});
  conflictBox.hidden = true;

  const sync = () => {
    passwordPart.hidden = security.field.value === 'nopass';
    openHint.hidden = security.field.value !== 'nopass' || !(network && network.hasPassword);
    password.field.type = reveal.field.checked ? 'text' : 'password';
    const bytes = utf8Length(ssid.field.value);
    ssidHint.textContent = t('wifi.ssidHint', {bytes});
    ssidHint.className = bytes > 32 ? 'message' : 'hint';
    ssidQuotes.hidden = !androidStripsQuotes(ssid.field.value);
    passwordQuotes.hidden = security.field.value === 'nopass' || !androidStripsQuotes(password.field.value);
  };
  for (const field of [security.field, reveal.field, ssid.field, password.field]) {
    field.addEventListener('change', sync);
    field.addEventListener('input', sync);
  }
  sync();

  passwordPart.append(passwordQuotes);
  const fields = [conflictBox, name.node, ssid.node, ssidHint, ssidQuotes, security.node,
    el('p', {class: 'hint', text: t('wifi.securityHint')}), passwordPart, openHint,
    hidden.node,
    onCancel ? el('div', {class: 'actions'}, el('button', {type: 'button', class: 'link', text: t('common.cancel'),
      onclick: onCancel})) : null];
  return form(network ? t('wifi.edit', {name: network.name}) : t('wifi.create'), fields, t('common.save'),
    async () => {
      const body = networkBody({name: name.field.value, ssid: ssid.field.value, security: security.field.value,
        password: password.field.value, hidden: hidden.field.checked}, network);
      if (network) {
        // the version the form was loaded with: a network changed elsewhere meanwhile is a 409 conflict. The form
        // then shows what is stored now and takes over its version, so saving again applies these values on purpose.
        try {
          await api('PUT', '/admin/wifi/networks/' + encodeURIComponent(network.id), {...body, version: network.version});
        } catch (error) {
          const current = afterConflict(network, error);
          if (current !== network) {
            network = current;
            conflictBox.replaceChildren(el('p', {text: t('wifi.conflict')}), el('p', {text: t('wifi.conflictStored', {
              name: current.name, ssid: current.ssid, security: t('wifi.security.short.' + current.security),
              password: current.hasPassword ? t('wifi.passwordStored') : t('wifi.noPassword')})}));
            conflictBox.hidden = false;
            password.field.placeholder = current.hasPassword ? t('wifi.passwordKept') : '';
            sync();
          }
          throw error;
        }
      } else {
        await api('POST', '/admin/wifi/networks', body);
        name.field.value = '';
        ssid.field.value = '';
      }
      password.field.value = '';
      reveal.field.checked = false;
      sync();
      await onSaved();
    });
}

function previewPath(network) {
  return `/api/admin/wifi/networks/${encodeURIComponent(network.id)}/preview.png?w=6&h=5&lang=${currentLanguage()}`
    + `&v=${encodeURIComponent(network.version)}`;
}

export async function renderWifi(root) {
  const list = el('ul', {class: 'subscriptions'});
  const message = el('p', {class: 'message', role: 'alert'});
  const createSlot = el('div');

  const card = (network) => {
    const item = el('li', {class: 'card subscription'});
    const previewSlot = el('div', {class: 'wifi-preview'});
    const togglePreview = (event) => {
      if (previewSlot.childElementCount) {
        previewSlot.replaceChildren();
        event.target.textContent = t('wifi.preview');
        return;
      }
      const image = el('img', {src: previewPath(network), alt: t('wifi.previewAlt', {name: network.name}),
        width: 536, height: 440});
      image.addEventListener('error', () => {
        previewSlot.replaceChildren(el('p', {class: 'message', text: t('wifi.previewFailed')}));
      });
      previewSlot.replaceChildren(image, el('p', {class: 'hint', text: t('wifi.previewHint')}));
      event.target.textContent = t('wifi.previewHide');
    };
    const show = () => item.replaceChildren(
      el('div', {class: 'person-head'}, el('h2', {text: network.name}),
        el('span', {class: 'badge', text: t('wifi.security.short.' + network.security)}),
        network.hidden ? el('span', {class: 'badge', text: t('wifi.badge.hidden')}) : null),
      el('p', {class: 'hint', text: t('wifi.ssidLine', {ssid: network.ssid}) + ' · '
        + (network.hasPassword ? t('wifi.passwordStored') : t('wifi.noPassword'))}),
      previewSlot,
      el('div', {class: 'actions'},
        el('button', {type: 'button', class: 'link', text: t('wifi.preview'), onclick: togglePreview}),
        el('button', {type: 'button', class: 'link', text: t('common.edit'),
          onclick: () => item.replaceChildren(networkForm(network, reload, show))}),
        el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: async () => {
          if (confirm(t('wifi.deleteConfirm', {name: network.name}))) {
            try {
              await api('DELETE', '/admin/wifi/networks/' + encodeURIComponent(network.id));
              await reload();
            } catch (error) {
              // 409: changed meanwhile (look at it again before deleting), 404: already gone; both reload the list
              const text = error && error.status === 409 ? t('wifi.deleteConflict') : errorText(error);
              if (error && (error.status === 409 || error.status === 404)) {
                await reload();
              }
              message.textContent = text;
            }
          }
        }})));
    show();
    return item;
  };

  async function reload() {
    try {
      const networks = await api('GET', '/admin/wifi/networks');
      message.textContent = '';
      list.replaceChildren(...(networks.length ? networks.map(card)
        : [el('li', {class: 'empty', text: t('wifi.none')})]));
      createSlot.replaceChildren(networkForm(null, reload, null));
    } catch (error) {
      message.textContent = errorText(error);
    }
  }

  root.replaceChildren(
    el('section', {}, el('h1', {text: t('wifi.title')}), el('p', {class: 'hint', text: t('wifi.intro')}), message,
      list),
    createSlot,
    el('p', {class: 'hint', text: t('wifi.widgetHint')}));
  setLeaveGuard(() => formsDirty(root));
  await reload();
}
