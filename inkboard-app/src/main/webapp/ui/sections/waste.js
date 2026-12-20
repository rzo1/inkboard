// Section "Müllabfuhr" (waste): pickup dates of the municipal waste calendar for the Kindle's waste widget.
//   '#/waste'                         segmented Termine · Abo · Regeln; Termine (default): the next pickups by week,
//                                     one-off dates (add, edit, delete with undo)
//   '#/waste?tab=subscriptions'       Abo: the ICS subscriptions with status, "refresh all"
//   '#/waste?tab=rules'               Regeln: waste types (rename, show on the Kindle) and keyword rules, one save bar
//   '#/waste/subscriptions/new'       a new subscription
//   '#/waste/subscriptions/<id>'      a subscription: status, refresh now, name/URL/interval/active, sign-in
//                                     (collapsed), connection test with the first 5 pickups, delete
// The tabs are links (each tab has its own URL, so Back and deep links work; a tab with unsaved rules asks first).
// The time zone of the waste dates moved to Einstellungen (the Termine tab shows it and links there).
// User strings only ever go into the DOM as text.
import { h } from '../components/index.js';
import { TABS } from './waste/model.js';
import { renderDates } from './waste/dates.js';
import { renderSubscriptions, renderSubscription } from './waste/subscriptions.js';
import { renderRules } from './waste/rules.js';

/** The tab of a route: `?tab=` of '#/waste', or the alias '#/waste/subscriptions'. */
export function tabOf(query, sub = []) {
  if (sub[0] === 'subscriptions') return 'subscriptions';
  const q = query?.get?.('tab');
  return TABS.some((t) => t.id === q) ? q : 'dates';
}

/** Hash of a tab: '#/waste', '#/waste?tab=rules'. */
export function tabHref(ctx, tab) {
  const base = ctx.href('waste');
  return tab === 'dates' ? base : `${base}?tab=${tab}`;
}

/** The segmented control of the three tabs: links with aria-current (each tab is a page of its own). */
function tabsNav(ctx, active) {
  return h('nav', { class: 'waste-tabs', 'aria-label': ctx.t('waste.tabs.label') },
    h('ul', { class: 'waste-tabs-track' }, TABS.map((tab) => h('li', {},
      h('a', {
        class: 'waste-tab', href: tabHref(ctx, tab.id), id: `waste-tab-${tab.id}`,
        'aria-current': tab.id === active ? 'page' : undefined,
      }, h('span', { text: ctx.t(`waste.tab.${tab.id}`) }))))));
}

async function tabsPage(ctx, tab) {
  const panel = h('div', { class: 'waste-panel', id: 'waste-panel' });
  const actions = [];
  // the "+" of the app bar: what the tab adds (Einzeltermin, Abfuhrkalender)
  let addEntry = null;
  if (tab === 'dates') {
    actions.push({ icon: 'plus-lg', label: ctx.t('waste.entry.add'), onClick: () => addEntry?.(), attrs: { id: 'waste-add' } });
  } else if (tab === 'subscriptions') {
    actions.push({ icon: 'plus-lg', label: ctx.t('waste.subs.add'), href: ctx.href('waste', 'subscriptions', 'new'), attrs: { id: 'waste-add' } });
  }
  const body = ctx.page({ title: ctx.t(ctx.section.titleKey), actions });
  body.classList.add('waste-page');
  body.append(tabsNav(ctx, tab), panel);
  if (tab === 'dates') {
    addEntry = await renderDates(ctx, panel);
  } else if (tab === 'subscriptions') {
    await renderSubscriptions(ctx, panel);
  } else {
    await renderRules(ctx, panel);
  }
}

export const routes = {
  '': (ctx) => tabsPage(ctx, tabOf(ctx.query)),
  subscriptions: (ctx) => tabsPage(ctx, 'subscriptions'),
  'subscriptions/new': (ctx) => renderSubscription(ctx, null),
  'subscriptions/:id': (ctx) => renderSubscription(ctx, ctx.params.id),
};

