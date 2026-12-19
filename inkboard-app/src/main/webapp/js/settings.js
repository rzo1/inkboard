// Settings section: voluntary password change and the database backup download.
// (Per-device settings are edited on the device cards of the "Geräte" section.)
import {api, apiBinary, setCsrfToken} from './api.js';
import {t} from './i18n.js';
import {el, errorText, input} from './views.js';

const FALLBACK_BACKUP_NAME = 'inkboard-backup.sql.gz';

/**
 * The file name of a Content-Disposition header (attachment; filename="inkboard-backup-….sql.gz"), reduced to a
 * plain file name; a fallback if there is none.
 */
export function backupFileName(disposition) {
  const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(String(disposition || ''));
  const name = match ? match[1].trim() : '';
  return /^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/.test(name) && !name.includes('..') ? name : FALLBACK_BACKUP_NAME;
}

function passwordCard() {
  const current = input('settings-current', t('password.current'), 'password', {autocomplete: 'current-password'});
  const next = input('settings-new', t('password.new'), 'password', {autocomplete: 'new-password', minlength: 8});
  const repeat = input('settings-repeat', t('password.repeat'), 'password', {autocomplete: 'new-password'});
  const message = el('p', {class: 'message', role: 'alert'});
  const info = el('p', {class: 'hint', role: 'status'});
  const button = el('button', {type: 'submit', text: t('password.submit')});
  const node = el('form', {class: 'card', novalidate: true},
    el('h2', {text: t('settings.password')}), current.node, next.node, repeat.node, message, info, button);
  node.addEventListener('submit', async (event) => {
    event.preventDefault();
    message.textContent = '';
    info.textContent = '';
    if (next.field.value !== repeat.field.value) {
      message.textContent = t('error.password_mismatch');
      return;
    }
    button.disabled = true;
    try {
      const session = await api('POST', '/admin/password',
        {currentPassword: current.field.value, newPassword: next.field.value});
      setCsrfToken(session.csrfToken);
      for (const field of [current.field, next.field, repeat.field]) {
        field.value = '';
      }
      info.textContent = t('settings.passwordChanged');
    } catch (error) {
      message.textContent = errorText(error, {auth: true});
    } finally {
      button.disabled = false;
    }
  });
  return node;
}

/**
 * Backup download (M6c). Fetched first and saved only when the answer is a backup: an error (409 a backup is
 * running, 401, 503, 500 backup_failed) is shown as a message instead of being saved as the "backup" file.
 */
function backupCard() {
  const message = el('p', {class: 'message', role: 'alert'});
  const info = el('p', {class: 'hint', role: 'status'});
  const button = el('button', {type: 'button', text: t('status.backupDownload')});
  button.addEventListener('click', async () => {
    button.disabled = true;
    message.textContent = '';
    info.textContent = t('settings.backupRunning');
    try {
      const {blob, headers} = await apiBinary('GET', '/admin/backup', undefined, undefined,
        {accept: 'application/gzip'});
      const name = backupFileName(headers.get('Content-Disposition'));
      const url = URL.createObjectURL(blob);
      const link = el('a', {href: url, download: name, hidden: true});
      document.body.append(link);
      link.click();
      link.remove();
      setTimeout(() => URL.revokeObjectURL(url), 60000);
      info.textContent = t('settings.backupDone', {name});
    } catch (error) {
      info.textContent = '';
      // 409 without `current` arrives as code 'busy': here it means another backup is being created
      message.textContent = error.code === 'busy' ? t('settings.backupBusy') : errorText(error);
    } finally {
      button.disabled = false;
    }
  });
  return el('div', {class: 'card'},
    el('h2', {text: t('status.backup')}),
    el('p', {class: 'hint', text: t('status.backupHint')}),
    message, info, el('div', {class: 'actions'}, button));
}

export function renderSettings(root) {
  root.replaceChildren(el('section', {}, el('h1', {text: t('settings.title')}), passwordCard(), backupCard()));
}
