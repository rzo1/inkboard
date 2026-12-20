// Tab "Termine" of the section "Müllabfuhr": the next pickups grouped by week (as the Kindle's widget sees them:
// rules applied, hidden types left out), the one-off dates among them (tap: edit; trash: delete with undo), past
// one-off dates collapsed at the end, "show more", the time zone with a link to Einstellungen.
import { h, icon, button, group, emptyState, errorState, skeleton, field, openSheet, toast, formatDate, addDays } from '../../components/index.js';
import { API, HORIZON, buildAgenda, groupByWeek, relativeDay, typeOptions } from './model.js';
import { actionItem, badge, itemList, typeTile } from './parts.js';

const enc = encodeURIComponent;

/** "Diese Woche" / "Nächste Woche" / "KW 53 · 28. Dez. – 3. Jan.". */
export function weekTitle(ctx, week) {
  if (week.kind === 'this') return ctx.t('waste.week.this');
  if (week.kind === 'next') return ctx.t('waste.week.next');
  const opts = { lang: ctx.lang, options: { day: 'numeric', month: 'short' } };
  return ctx.t('waste.week.range', { week: week.week, from: formatDate(week.monday, opts), to: formatDate(week.sunday, opts) });
}

/** "Heute · Sa., 19.12." / "Di., 22.12.". */
export function dayText(ctx, date, today) {
  const rel = relativeDay(date, today);
  const day = ctx.fmt.date(date, 'dayShort');
  return rel ? ctx.t(`waste.day.${rel}`, { date: day }) : day;
}

/**
 * The sheet of a one-off date (new or existing). Resolves with the saved entry or null.
 * @param {object} ctx
 * @param {Array<object>} types
 * @param {object|null} entry
 * @param {{today: string, onDelete?: Function}} o
 */
export function entrySheet(ctx, types, entry, o) {
  const options = typeOptions(types, ctx.lang).map((opt) => ({
    value: opt.value, label: opt.hidden ? ctx.t('waste.entry.typeHidden', { name: opt.label }) : opt.label,
  }));
  return openSheet({
    title: entry ? ctx.t('waste.entry.edit') : ctx.t('waste.entry.add'),
    class: 'waste-sheet',
    submitLabel: entry ? ctx.t('common.save') : ctx.t('waste.entry.create'),
    content: () => {
      const date = field({
        name: 'date', label: ctx.t('waste.entry.date'), type: 'date', required: true,
        value: entry?.date ?? addDays(o.today, 1), attrs: { min: '2000-01-01', max: '2199-12-31' },
      });
      const type = field({ name: 'type', label: ctx.t('waste.entry.type'), as: 'select', options, value: entry?.type ?? 'bulky', required: true });
      const note = field({
        name: 'note', label: ctx.t('waste.entry.note'), value: entry?.note ?? '',
        hint: ctx.t('waste.entry.noteHint'), attrs: { maxlength: 100, autocomplete: 'off' },
        validate: (v) => (type.control.value === 'other' && !v.trim() ? ctx.t('waste.entry.noteRequired') : null),
      });
      const hiddenNote = h('p', { class: 'waste-note', role: 'status' });
      const sync = () => {
        const isOther = type.control.value === 'other';
        note.querySelector('label').firstChild.textContent = isOther ? ctx.t('waste.entry.noteOther') : ctx.t('waste.entry.note');
        note.control.required = isOther;
        const t = types.find((x) => x.id === type.control.value);
        hiddenNote.replaceChildren(...(t?.hidden ? [icon('eye-slash'), h('span', { text: ctx.t('waste.entry.hiddenType') })] : []));
        hiddenNote.hidden = !t?.hidden;
      };
      type.control.addEventListener('change', sync);
      sync();
      return [date, type, hiddenNote, note];
    },
    extraActions: entry && o.onDelete ? [{
      label: ctx.t('common.delete'), kind: 'danger-plain', icon: 'trash3',
      run: async () => {
        try {
          await o.onDelete();
          return 'deleted';
        } catch (err) {
          ctx.handleError(err);
          return false;
        }
      },
    }] : undefined,
    onSubmit: async (form) => {
      const body = { date: form.elements.date.value, type: form.elements.type.value, note: form.elements.note.value.trim() || null };
      return entry
        ? ctx.api.request('PUT', `${API}/entries/${enc(entry.id)}`, { body })
        : ctx.api.request('POST', `${API}/entries`, { body });
    },
  });
}

/**
 * Renders the tab into `panel`. Returns the "add a one-off date" function for the app bar's "+".
 */
export async function renderDates(ctx, panel) {
  let horizon = Number(ctx.query.get('days')) || HORIZON.initial;
  horizon = Math.min(HORIZON.max, Math.max(1, horizon));
  let data = null;
  const live = () => !ctx.signal.aborted;

  async function load() {
    const [upcoming, entries, types, subscriptions] = await Promise.all([
      ctx.api.request('GET', `${API}/upcoming`, { query: { days: horizon, locale: ctx.lang }, signal: ctx.signal }),
      ctx.api.request('GET', `${API}/entries`, { signal: ctx.signal }),
      ctx.api.request('GET', `${API}/types`, { signal: ctx.signal }),
      ctx.api.request('GET', `${API}/subscriptions`, { signal: ctx.signal }),
    ]);
    return { upcoming, entries: entries ?? [], types: types ?? [], subscriptions: subscriptions ?? [] };
  }

  /** Loads and draws; `focusKey`: the item that gets the focus afterwards (after an edit). */
  async function reload({ skeletonRows = 0, focus = null } = {}) {
    if (skeletonRows) panel.replaceChildren(skeleton({ rows: skeletonRows }));
    try {
      data = await load();
    } catch (err) {
      if (!live() || err?.name === 'AbortError') return;
      if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') return;
      if (data) {
        ctx.handleError(err);
        return;
      }
      panel.replaceChildren(errorState({ error: err, onRetry: () => reload({ skeletonRows: 4 }) }));
      return;
    }
    if (!live()) return;
    draw();
    if (focus) panel.querySelector(`[data-key="${CSS.escape(focus)}"]`)?.focus({ preventScroll: false });
  }

  async function add() {
    if (!data) return;
    const saved = await entrySheet(ctx, data.types, null, { today: data.upcoming.today });
    if (!saved || !live()) return;
    toast(ctx.t('waste.entry.created', { date: ctx.fmt.date(saved.date, 'dayShort') }), { kind: 'success' });
    await reload({ focus: `e:${saved.id}` });
  }

  async function edit(item) {
    let deleted = false;
    const saved = await entrySheet(ctx, data.types, item.entry, {
      today: data.upcoming.today,
      onDelete: async () => {
        await remove(item, { reloadAfter: false });
        deleted = true;
      },
    });
    if (!live()) return;
    if (deleted) {
      await reload();
      return;
    }
    if (!saved || saved === 'deleted') return;
    toast(ctx.t('waste.entry.saved'), { kind: 'success' });
    await reload({ focus: `e:${saved.id}` });
  }

  async function remove(item, { reloadAfter = true } = {}) {
    const entry = item.entry;
    await ctx.api.request('DELETE', `${API}/entries/${enc(entry.id)}`);
    toast(ctx.t('waste.entry.deleted', { name: item.label, date: ctx.fmt.date(entry.date, 'dayShort') }), {
      kind: 'success',
      onUndo: async () => {
        try {
          await ctx.api.request('POST', `${API}/entries`, { body: { date: entry.date, type: entry.type, note: entry.note ?? null } });
          if (live()) await reload();
        } catch (err) {
          ctx.handleError(err);
        }
      },
    });
    if (reloadAfter && live()) await reload();
  }

  function itemNode(item, today) {
    const manual = item.source === 'manual';
    const sourceText = manual ? ctx.t('waste.source.manual') : ctx.t('waste.source.subscription');
    const note = manual && item.entry?.note && item.type !== 'other' ? item.entry.note : null;
    const sub = [dayText(ctx, item.date, today), sourceText, note].filter(Boolean).join(' · ');
    return actionItem({
      lead: typeTile(item.type),
      title: item.label,
      badge: item.hidden ? badge(ctx.t('waste.hiddenBadge')) : null,
      sub,
      onClick: manual ? () => edit(item) : null,
      srHint: manual ? ctx.t('common.edit') : null,
      attrs: { dataset: { key: item.key } },
      action: manual ? {
        icon: 'trash3', danger: true,
        label: ctx.t('waste.entry.deleteItem', { name: item.label, date: ctx.fmt.date(item.date, 'dayLong') }),
        onClick: async (e) => {
          const btn = e.currentTarget;
          btn.disabled = true;
          try {
            await remove(item);
          } catch (err) {
            if (btn.isConnected) btn.disabled = false;
            if (err?.kind === 'not_found') reload();
            else ctx.handleError(err);
          }
        },
      } : null,
    });
  }

  function draw() {
    const { upcoming, entries, types, subscriptions } = data;
    const today = upcoming.today;
    const { items, past } = buildAgenda({ upcoming, entries, types, today, lang: ctx.lang });
    const nodes = [];
    nodes.push(button({ label: ctx.t('waste.entry.addLong'), icon: 'plus-lg', kind: 'secondary', block: true, onClick: add, attrs: { id: 'waste-add-inline' }, class: 'waste-add' }));

    if (!items.length && !subscriptions.length && !past.length) {
      nodes.push(emptyState({
        icon: 'recycle', title: ctx.t('waste.dates.empty.title'), text: ctx.t('waste.dates.empty.text'),
        action: { label: ctx.t('waste.subs.add'), href: ctx.href('waste', 'subscriptions', 'new'), icon: 'plus-lg' },
      }));
    } else if (!items.length) {
      nodes.push(h('p', { class: 'waste-none', text: ctx.t('waste.dates.none', { days: horizon }) }));
    }
    for (const week of groupByWeek(items, today)) {
      nodes.push(group({ title: weekTitle(ctx, week), class: 'waste-week', children: itemList(week.items.map((it) => itemNode(it, today))) }));
    }

    const until = addDays(today, horizon - 1);
    const foot = h('div', { class: 'waste-foot' },
      subscriptions.some((s) => s.enabled)
        ? h('p', { text: ctx.t('waste.dates.until', { date: ctx.fmt.date(until, 'medium') }) }) : null,
      horizon < HORIZON.max && subscriptions.some((s) => s.enabled)
        ? button({ label: ctx.t('waste.dates.more'), icon: 'chevron-down', kind: 'plain', attrs: { id: 'waste-more' }, onClick: async (e) => {
          horizon = Math.min(HORIZON.max, horizon + HORIZON.step);
          const btn = e.currentTarget;
          btn.disabled = true;
          await reload();
        } }) : null,
      h('p', { text: ctx.t('waste.dates.hint') }),
      h('p', { class: 'waste-zone' }, icon('globe'), h('span', { text: ctx.t('waste.dates.zone', { zone: upcoming.timezone }) }), ' ',
        h('a', { href: ctx.href('settings', 'advanced'), text: ctx.t('waste.dates.zoneLink') })));
    nodes.push(foot);

    if (past.length) {
      nodes.push(h('details', { class: 'waste-past' },
        h('summary', {}, icon('chevron-right', { class: 'waste-past-chev' }), h('span', { text: ctx.tn('waste.past', past.length) })),
        itemList(past.map((it) => itemNode(it, today)), { label: ctx.tn('waste.past', past.length) })));
    }
    panel.replaceChildren(...nodes);
  }

  await reload({ skeletonRows: 5 });
  return add;
}

