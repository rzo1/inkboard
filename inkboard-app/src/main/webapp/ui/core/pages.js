// Core pages of the shell (not sections): "Mehr" (every area of the IA, phones) and "Konto" (language, appearance,
// password, sign out; reached from Einstellungen and from the start page).

import { h } from './dom.js';
import { GROUPS, SECTIONS } from '../sections/index.js';
import { group, list } from '../components/list.js';
import { segmented } from '../components/choice.js';
import { openSheet } from '../components/sheet.js';
import { toast } from '../components/toast.js';
import { applyServerErrors } from '../components/fields.js';
import { passwordFields, checkPasswordForm, passwordMessages } from './auth.js';
import { themePreference, setThemePreference } from './theme.js';
import { installHintKind, isIos, isAndroid, isStandalone, isSecure } from '../../pwa/install.js';

/** How to put Inkboard on the home screen of this device (null: nothing to say, e.g. already a home-screen app). */
function installHint(t) {
  if (typeof window === 'undefined') return null;
  const kind = installHintKind({
    ios: isIos(navigator), android: isAndroid(navigator), secure: isSecure(window), standalone: isStandalone(window),
    hasPrompt: false, dismissed: false,
  });
  return kind ? t(`account.install.${kind === 'ios' ? 'ios' : 'android'}`) : null;
}

/** "Mehr": all groups of the IA as grouped lists with coloured icon tiles. */
export function renderMore(ctx) {
  const t = ctx.t;
  const body = ctx.page({ title: t('nav.tab.more'), back: null });
  for (const g of GROUPS) {
    const items = SECTIONS.filter((s) => s.group === g.id);
    body.append(group({
      title: g.titleKey ? t(g.titleKey) : null,
      class: `ui-more-${g.id}`,
      children: list(items.map((s) => ({ title: t(s.titleKey), href: `#/${s.route}`, icon: { name: s.icon, tone: s.tone }, attrs: { dataset: { nav: s.id } } })), { lead: true, label: g.titleKey ? t(g.titleKey) : t(items[0].titleKey) }),
    }));
  }
}

/**
 * "Konto": language, appearance, password change, sign out.
 * @param {object} ctx page context
 * @param {{setLanguage: (lang: string) => Promise<void>, changePassword: (current: string, next: string) => Promise<void>, logout: () => Promise<void>}} actions
 */
export function renderAccount(ctx, actions) {
  const t = ctx.t;
  const body = ctx.page({ title: t('account.title'), back: { href: '#/settings', label: t('nav.settings') } });
  body.append(
    group({
      title: t('account.language'),
      footer: t('account.languageHint'),
      children: segmented({
        name: 'language', label: t('account.language'), value: ctx.lang,
        options: [{ value: 'de', label: 'Deutsch', lang: 'de' }, { value: 'en', label: 'English', lang: 'en' }],
        onChange: async (l) => {
          // the switch re-renders the page (and focuses its title): a keyboard user stepping through the options with
          // the arrow keys keeps the focus on the language control
          const doc = ctx.view?.ownerDocument ?? document;
          const hadFocus = doc.activeElement?.name === 'language';
          await actions.setLanguage(l);
          if (hadFocus) doc.querySelector(`input[name="language"][value="${l}"]`)?.focus();
          toast(t('account.languageSet'), { kind: 'success' });
        },
      }),
    }),
    group({
      title: t('account.appearance'),
      children: segmented({
        name: 'theme', label: t('account.appearance'), value: themePreference(),
        options: [{ value: 'system', label: t('account.theme.system') }, { value: 'light', label: t('account.theme.light') }, { value: 'dark', label: t('account.theme.dark') }],
        onChange: (v) => setThemePreference(v),
      }),
    }),
    group({
      title: t('account.security'),
      children: list([
        { title: t('account.user'), value: ctx.session?.username ?? 'admin' },
        { title: t('auth.password.change'), icon: { name: 'key', tone: 'gray' }, onClick: () => changePasswordSheet(ctx, actions), attrs: { id: 'account-password' } },
      ]),
    }),
    group({
      children: list([{ title: t('auth.logout'), danger: true, onClick: () => actions.logout(), attrs: { id: 'account-logout' } }]),
    }),
  );
  const hint = installHint(t);
  if (hint) {
    body.append(group({ id: 'account-install', children: list([{ title: t('account.install.title'), sub: hint, icon: { name: 'phone', tone: 'accent' } }]) }));
  }
}

/** Voluntary password change in a sheet. */
export function changePasswordSheet(ctx, actions) {
  const t = ctx.t;
  return openSheet({
    title: t('auth.password.change'),
    content: () => [h('input', { type: 'text', name: 'username', autocomplete: 'username', value: 'admin', hidden: true, tabindex: '-1', dataset: { untracked: '' } }), ...passwordFields(t)],
    onSubmit: async (form) => {
      if (!checkPasswordForm(t, form)) return false;
      try {
        await actions.changePassword(form.elements.currentPassword.value, form.elements.newPassword.value);
      } catch (err) {
        if (err?.kind === 'validation') {
          applyServerErrors(form, err, { messages: passwordMessages(t) });
          return false;
        }
        throw err;
      }
      toast(t('auth.password.changed'), { kind: 'success' });
      return true;
    },
  });
}

/** Unknown route. */
export function renderNotFound(ctx) {
  const t = ctx.t;
  const body = ctx.page({ title: t('common.notFound.title'), back: { href: '#/start', label: t('nav.start') } });
  body.append(h('div', { class: 'ui-empty' },
    h('p', { text: t('common.notFound.text') }),
    h('a', { class: 'ui-btn is-primary', href: '#/start', text: t('common.notFound.home') })));
}
