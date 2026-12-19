// Section "Einstellungen" (settings): Konto (the core page '#/account', ui/core/pages.js: language, appearance,
// password, sign out), Datenquellen & Status (replaces the old status page), Sicherung (backup download and restore
// hint), Erweitert (time zones, photo upload limits, warning polling, meal slots, transit providers) and Über
// (version, modules, license texts). Feature parity with the old "Einstellungen" and "Status" pages.
//
//   #/settings                              the overview (grouped list)
//   #/settings/sources                      Datenquellen & Status
//   #/settings/backup                       Sicherung
//   #/settings/advanced                     Erweitert
//   #/settings/advanced/meal-slots          Mahlzeiten (meal plan slots)
//   #/settings/about                        Über
//   #/settings/about/licenses/<doc>         one license text (third-party, license, notice)

import { h, group, list, chip } from '../components/index.js';
import { loadStatus, sourcesPage } from './settings/sources.js';
import { statusSummary } from './settings/model.js';
import { backupPage } from './settings/backup.js';
import { advancedPage } from './settings/advanced.js';
import { slotsPage } from './settings/slots.js';
import { aboutPage, licensePage } from './settings/about.js';

/** The status line of the "Datenquellen & Status" row from GET /api/admin/status (null: all fine). */
export function statusLine(ctx, summary) {
  const parts = [];
  if (summary.failing) parts.push(ctx.tn('settings.sources.summaryFailing', summary.failing));
  if (summary.problems) parts.push(ctx.tn('settings.sources.summaryDevices', summary.problems));
  return parts.length ? parts.join(' · ') : null;
}

/** '#/settings' */
function indexPage(ctx) {
  const body = ctx.page({ title: ctx.t('nav.settings') });
  const statusSub = h('span', { class: 'settings-status-sub', text: ctx.t('settings.index.sourcesSub') });
  const statusTrail = h('span', { class: 'settings-status-trail' });
  body.append(
    group({
      class: 'settings-index-account',
      children: list([
        { title: ctx.t('nav.account'), sub: ctx.t('settings.index.accountSub'), icon: { name: 'person-circle', tone: 'gray' }, href: '#/account', attrs: { id: 'settings-account' } },
      ], { lead: true, label: ctx.t('nav.account') }),
    }),
    group({
      title: ctx.t('settings.index.system'),
      children: list([
        { title: ctx.t('settings.sources.pageTitle'), sub: statusSub, trailing: statusTrail, icon: { name: 'database', tone: 'blue' }, href: ctx.href('settings', 'sources'), attrs: { id: 'settings-sources' } },
        { title: ctx.t('settings.backup.title'), sub: ctx.t('settings.index.backupSub'), icon: { name: 'download', tone: 'green' }, href: ctx.href('settings', 'backup'), attrs: { id: 'settings-backup' } },
        { title: ctx.t('settings.advanced.title'), sub: ctx.t('settings.index.advancedSub'), icon: { name: 'sliders', tone: 'orange' }, href: ctx.href('settings', 'advanced'), attrs: { id: 'settings-advanced' } },
      ], { lead: true, label: ctx.t('settings.index.system') }),
    }),
    group({
      children: list([
        { title: ctx.t('settings.about.title'), sub: ctx.t('settings.index.aboutSub'), icon: { name: 'info-circle', tone: 'gray' }, href: ctx.href('settings', 'about'), attrs: { id: 'settings-about' } },
      ], { lead: true, label: ctx.t('settings.about.title') }),
    }),
  );
  // the status line arrives later; a failure keeps the neutral text (the page itself shows the error)
  loadStatus(ctx, ctx.signal).then((status) => {
    if (ctx.signal.aborted) return;
    const line = statusLine(ctx, statusSummary(status));
    if (line) {
      statusSub.textContent = line;
      statusTrail.replaceChildren(chip({ text: ctx.t('settings.index.attention'), icon: 'exclamation-triangle-fill', tone: 'warn' }));
    } else {
      statusSub.textContent = ctx.t('settings.index.allFine');
    }
  }).catch(() => {});
}

export const routes = {
  '': indexPage,
  sources: sourcesPage,
  backup: backupPage,
  advanced: advancedPage,
  'advanced/meal-slots': slotsPage,
  about: aboutPage,
  'about/licenses/:doc': licensePage,
};
