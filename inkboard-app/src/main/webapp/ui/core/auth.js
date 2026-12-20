// Login, forced first-login password change, the "starting" screen, and the re-login dialog for an expired session.
// Full-screen views render into #ui-auth (outside the shell); the re-login dialog keeps the current page and its
// unsaved inputs underneath.

import { h, replace, LOGO } from './dom.js';
import { field, validateForm, wireValidation, applyServerErrors, formAlert, errorText } from '../components/fields.js';
import { segmented } from '../components/choice.js';
import { openSheet } from '../components/sheet.js';

export const MIN_PASSWORD = 8;

function brand(t) {
  return h('div', { class: 'ui-auth-brand' },
    h('img', { src: LOGO, alt: '', width: 64, height: 64 }),
    h('span', { class: 'ui-auth-name', text: 'Inkboard' }),
    h('span', { class: 'ui-auth-tagline', text: t('auth.tagline') }));
}

function languageSwitch(i18n, onChange) {
  return segmented({
    name: 'ui-auth-lang', label: i18n.t('account.language'), value: i18n.lang, class: 'ui-auth-lang',
    options: [{ value: 'de', label: 'Deutsch', lang: 'de' }, { value: 'en', label: 'English', lang: 'en' }],
    onChange: async (l) => {
      await i18n.setLang(l);
      onChange();
    },
  });
}

/** Hidden user name field: password managers want one next to a password (the only account is 'admin'). */
function usernameField(username) {
  return h('input', { type: 'text', name: 'username', autocomplete: 'username', value: username ?? 'admin', hidden: true, tabindex: '-1', 'aria-hidden': 'true', dataset: { untracked: '' } });
}

/** Rules of a new password (server: PasswordPolicy) checked inline. */
export function newPasswordProblem(t, next, current, repeat) {
  if ([...String(next ?? '')].length < MIN_PASSWORD || !String(next ?? '').trim()) return { field: 'newPassword', message: t('auth.password.tooShort', { min: MIN_PASSWORD }) };
  if (next.length > 200) return { field: 'newPassword', message: t('auth.password.tooLong') };
  if (current !== undefined && next === current) return { field: 'newPassword', message: t('auth.password.unchanged') };
  if (repeat !== undefined && next !== repeat) return { field: 'repeatPassword', message: t('auth.password.mismatch') };
  return null;
}

/** Field error messages of the server's password codes. */
export function passwordMessages(t) {
  return {
    invalid_credentials: t('auth.password.wrongCurrent'),
    password_too_short: t('auth.password.tooShort', { min: MIN_PASSWORD }),
    password_too_long: t('auth.password.tooLong'),
    password_unchanged: t('auth.password.unchanged'),
    required: t('common.validation.required'),
  };
}

/** Message of a failed login. */
export function loginErrorText(t, err) {
  if (err?.kind === 'unauthorized' || err?.code === 'invalid_credentials') return t('auth.login.wrong');
  if (err?.kind === 'rate_limited') return err.retryAfter ? t('auth.login.rateLimitedFor', { s: err.retryAfter }) : t('auth.login.rateLimited');
  return errorText(err);
}

/** The password fields of a change form (current, new, repeat). */
export function passwordFields(t, { current = true } = {}) {
  const fields = [];
  if (current) fields.push(field({ name: 'currentPassword', label: t('auth.password.current'), type: 'password', required: true, attrs: { autocomplete: 'current-password' } }));
  fields.push(field({ name: 'newPassword', label: t('auth.password.new'), type: 'password', required: true, hint: t('auth.password.rule', { min: MIN_PASSWORD }), attrs: { autocomplete: 'new-password', minlength: MIN_PASSWORD, maxlength: 200 } }));
  fields.push(field({ name: 'repeatPassword', label: t('auth.password.repeat'), type: 'password', required: true, attrs: { autocomplete: 'new-password' } }));
  return fields;
}

/** Validates the change form beyond the native constraints; shows the problem inline. Returns true if fine. */
export function checkPasswordForm(t, form) {
  if (!validateForm(form)) return false;
  const v = (n) => form.elements[n]?.value;
  const p = newPasswordProblem(t, v('newPassword'), v('currentPassword'), v('repeatPassword'));
  if (p) {
    applyServerErrors(form, { kind: 'validation', fields: { [p.field]: 'custom' } }, { messages: { custom: p.message } });
    return false;
  }
  return true;
}

/**
 * Login screen.
 * @param {HTMLElement} root
 * @param {{i18n: object, onLogin: (password: string) => Promise<void>, expired?: boolean}} o
 */
export function renderLogin(root, o) {
  const { i18n } = o;
  const t = i18n.t;
  const draw = () => {
    const pw = field({ name: 'password', label: t('auth.login.password'), type: 'password', required: true, attrs: { autocomplete: 'current-password', autofocus: true } });
    const submit = h('button', { type: 'submit', class: 'ui-btn is-primary is-block', text: t('auth.login.submit') });
    const form = h('form', { class: 'ui-auth-form', novalidate: true, 'aria-labelledby': 'ui-auth-title' },
      h('h1', { id: 'ui-auth-title', class: 'ui-auth-title', text: t('auth.login.title') }),
      o.expired ? h('p', { class: 'ui-auth-note', text: t('auth.login.expired') }) : null,
      usernameField('admin'), pw, submit);
    wireValidation(form);
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      if (!validateForm(form)) return;
      submit.disabled = true;
      submit.setAttribute('aria-busy', 'true');
      try {
        await o.onLogin(form.elements.password.value);
      } catch (err) {
        formAlert(form, loginErrorText(t, err));
        form.elements.password.select();
        form.elements.password.focus();
      } finally {
        submit.disabled = false;
        submit.removeAttribute('aria-busy');
      }
    });
    replace(root, h('div', { class: 'ui-auth-card' }, brand(t), form, languageSwitch(i18n, draw)));
    pw.control.focus();
  };
  draw();
}

/**
 * Forced first-login password change (the bootstrap password must be replaced) or a voluntary change.
 * @param {HTMLElement} root
 * @param {{i18n: object, onChange: (current: string, next: string) => Promise<void>, onLogout: () => Promise<void>}} o
 */
export function renderPasswordChange(root, o) {
  const { i18n } = o;
  const t = i18n.t;
  const draw = () => {
    const submit = h('button', { type: 'submit', class: 'ui-btn is-primary is-block', text: t('auth.password.submit') });
    const form = h('form', { class: 'ui-auth-form', novalidate: true, 'aria-labelledby': 'ui-auth-title' },
      h('h1', { id: 'ui-auth-title', class: 'ui-auth-title', text: t('auth.password.forcedTitle') }),
      h('p', { class: 'ui-auth-note', text: t('auth.password.forced') }),
      usernameField('admin'), ...passwordFields(t), submit,
      h('button', { type: 'button', class: 'ui-btn is-plain is-block', text: t('auth.logout'), on: { click: () => o.onLogout() } }));
    wireValidation(form);
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      if (!checkPasswordForm(t, form)) return;
      submit.disabled = true;
      try {
        await o.onChange(form.elements.currentPassword.value, form.elements.newPassword.value);
      } catch (err) {
        if (err?.kind === 'validation') applyServerErrors(form, err, { messages: passwordMessages(t) });
        else formAlert(form, err?.kind === 'rate_limited' ? loginErrorText(t, err) : errorText(err));
      } finally {
        submit.disabled = false;
      }
    });
    replace(root, h('div', { class: 'ui-auth-card' }, brand(t), form, languageSwitch(i18n, draw)));
    form.elements.currentPassword.focus();
  };
  draw();
}

/** "Inkboard startet …" while the server answers 503 starting / database_unavailable; retries itself. */
export function renderStarting(root, { i18n, err, onRetry }) {
  const t = i18n.t;
  replace(root, h('div', { class: 'ui-auth-card', role: 'status' }, brand(t),
    h('p', { class: 'ui-auth-note', text: errorText(err) }),
    h('button', { type: 'button', class: 'ui-btn is-secondary is-block', text: t('common.retry'), on: { click: onRetry } })));
}

/**
 * The session expired while a page is open: ask for the password in a dialog (the page and its inputs stay).
 * @param {{i18n: object, onLogin: (password: string) => Promise<void>, onLogout: () => void}} o
 * @returns {Promise<'ok'|'logout'|null>} 'ok' after a successful login, 'logout' after "Abmelden", null when the
 *          dialog was closed otherwise (e.g. the Android back gesture's CloseWatcher): the session is still lost
 */
export async function reloginDialog(o) {
  const t = o.i18n.t;
  const r = await openSheet({
    title: t('auth.relogin.title'),
    dismissible: false,
    persistent: true,
    submitLabel: t('auth.login.submit'),
    content: () => [
      h('p', { class: 'ui-muted', text: t('auth.login.expired') }),
      usernameField('admin'),
      field({ name: 'password', label: t('auth.login.password'), type: 'password', required: true, attrs: { autocomplete: 'current-password', autofocus: true } }),
    ],
    extraActions: [{ label: t('auth.logout'), kind: 'plain', run: () => {
      o.onLogout();
      return 'logout';
    } }],
    onSubmit: async (form) => {
      try {
        await o.onLogin(form.elements.password.value);
        return 'ok';
      } catch (err) {
        formAlert(form, loginErrorText(t, err));
        form.elements.password.select();
        return false;
      }
    },
  });
  return r === 'ok' || r === 'logout' ? r : null;
}
