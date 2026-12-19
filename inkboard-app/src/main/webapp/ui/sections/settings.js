// Section "Einstellungen" (settings). STUB from the UI foundation: the section builder adds Datenquellen & Status,
// Sicherung, Erweitert and Über. The row "Konto" (core page '#/account', implemented in ui/core/pages.js) must stay.
import { group, list } from '../components/index.js';

export const routes = {
  '': (ctx) => {
    const body = ctx.page({ title: ctx.t('nav.settings') });
    body.append(
      group({ children: list([{ title: ctx.t('nav.account'), icon: { name: 'person-circle', tone: 'gray' }, href: '#/account', attrs: { id: 'settings-account' } }], { lead: true }) }),
      group({ title: ctx.t('settings.stub.title'), footer: ctx.t('common.stub.text'), children: list([
        { title: ctx.t('common.legacy.open'), icon: { name: 'box-arrow-up-right', tone: 'gray' }, href: '../#/settings' },
      ], { lead: true }) }),
    );
  },
};
