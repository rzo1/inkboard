// Section "Start" (start): today at a glance. Greeting and date; the devices (status, battery, last seen, warnings;
// amber when something is wrong) linking to their detail; "Heute essen" (tap a slot → meal sheet); "Aufgaben heute"
// (one-tap check-off with undo, quick add); "Nächste Abholung"; quick actions. A new installation gets
// "Erste Schritte" (persons → device → first page → Kindle). Read-only aggregation of the existing endpoints of the
// core (status, pages), the meal plan, the to-dos and waste: every card loads on its own (sections/start/card.js), so
// one area that fails or is not installed never blanks the page. Phones: one column; >= 1024 px: two columns.
// The pure logic is in sections/start/model.js.

import { h } from '../components/index.js';
import { greetingKey, hourIn } from './start/model.js';
import * as api from './start/api.js';
import { loadCard } from './start/card.js';
import { renderDevices, renderSteps } from './start/devices.js';
import { mountMeals } from './start/meals.js';
import { mountTodos } from './start/todos.js';
import { mountWaste, renderQuick } from './start/misc.js';

export { greetingKey } from './start/model.js';

/** The start page reloads its cards when the app comes back to the foreground after this long (home-screen app). */
export const RESUME_REFRESH_MS = 60_000;

/** Areas of the page in phone order (DOM order = reading and focus order; CSS places them in two columns). */
export const AREAS = ['steps', 'devices', 'meals', 'todos', 'waste', 'quick'];

/** Number of pages of the first devices, stopping at the first that has one (a new installation has none). */
async function pageCount(ctx, targets) {
  for (const t of targets.slice(0, 5)) {
    try {
      const list = await api.pages(ctx.api, t.id, ctx.signal);
      if (Array.isArray(list) && list.length) return list.length;
    } catch (err) {
      if (err?.name === 'AbortError') throw err;
      return 1; // unknown: do not nag with "Erste Schritte" because of a failed request
    }
  }
  return 0;
}

/** Devices strip + "Erste Schritte" from GET /api/admin/status, the persons and the pages. */
function mountOverview(ctx, areas) {
  const load = async () => {
    const [st, persons] = await Promise.all([api.status(ctx.api, ctx.signal), ctx.data.persons().catch(() => [])]);
    const targets = Array.isArray(st?.targets) ? st.targets : [];
    const seen = targets.filter((t) => t.lastSeen).length;
    // the pages only matter while the installation is new (no device has fetched yet)
    const pages = targets.length && !seen ? await pageCount(ctx, targets) : targets.length ? 1 : 0;
    return { targets, counts: { persons: persons.length, devices: targets.length, pages, seen } };
  };
  const draw = ({ targets, counts }) => {
    renderSteps(ctx, areas.steps, counts);
    renderDevices(ctx, areas.devices, targets);
  };
  const refresh = (quiet = true) => loadCard(ctx, areas.devices, load, draw, { rows: 2, quiet });
  areas.devices.refresh = refresh;
  return refresh(false);
}

export const routes = {
  '': async (ctx) => {
    const now = ctx.now();
    const body = ctx.page({
      title: ctx.fmt.date(now, 'dayLong'),
      eyebrow: ctx.t(greetingKey(hourIn(now, ctx.timeZone))),
      back: null,
      actions: [{ icon: 'person-circle', label: ctx.t('nav.account'), href: '#/account' }],
    });
    const areas = Object.fromEntries(AREAS.map((id) => [id, h('div', { class: ['start-area', `start-area-${id}`], dataset: { area: id } })]));
    areas.steps.hidden = true;
    body.append(h('div', { class: 'start-grid' }, AREAS.map((id) => areas[id])));
    renderQuick(ctx, areas.quick, { onCopied: () => areas.meals.refresh?.() });

    const persons = await ctx.data.persons().catch(() => []);
    if (ctx.signal.aborted) return;

    const refreshAll = () => Promise.all(['devices', 'meals', 'todos', 'waste'].map((id) => areas[id].refresh?.()));
    // a home-screen web app stays open for days: coming back to it shows today's state, not yesterday's
    const shownDay = ctx.fmt.today();
    let hiddenAt = null;
    const onVisibility = () => {
      if (document.visibilityState === 'hidden') {
        hiddenAt = Date.now();
        return;
      }
      const away = hiddenAt === null ? 0 : Date.now() - hiddenAt;
      hiddenAt = null;
      if (away < RESUME_REFRESH_MS) return;
      // a new day: greeting, date and "today" change, so the whole page is drawn again
      if (ctx.fmt.today() !== shownDay) ctx.rerender();
      else refreshAll();
    };
    document.addEventListener('visibilitychange', onVisibility);
    ctx.onCleanup(() => document.removeEventListener('visibilitychange', onVisibility));

    await Promise.all([
      mountOverview(ctx, areas),
      mountMeals(ctx, areas.meals),
      mountTodos(ctx, areas.todos, persons),
      mountWaste(ctx, areas.waste),
    ]);
  },
};
