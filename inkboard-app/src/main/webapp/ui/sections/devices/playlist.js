// Device detail, section "Seiten & Zeitplan": the playlist of a device (page order, enabled switch, time windows as
// chips, date range, exclusive pages) on the SAME API and rules as the layout editor's Playlist tab
// (GET/PUT /api/admin/targets/{id}/playlist through lib/api.js, validation from editor/playlist-model.js), so both
// stay consistent. Every change saves at once (with the playlist version: a 409 reloads the current playlist).
// A window sheet edits one window (own 24:00-capable time fields, weekday presets, refresh override) plus the
// page's date range and exclusive flag; reorder by dragging the grip, arrow keys on the grip, or its move menu.

import {
  h, icon, group, emptyState, openSheet, actionSheet, toast, field, checkbox, timeField, weekdayPicker,
  setFieldError, help, chip as baseChip,
} from '../../components/index.js';
import {
  normalizePlaylist, validateWindow, validateEntry, validatePlaylist, moveItem, isOvernight, isExpired, WEEKDAYS,
} from '../../../editor/playlist-model.js';
import { WINDOW_REFRESH_OPTIONS, applyWindow, editorHref, findWindow, wallTime, windowTimes } from './model.js';

const ERROR_KEYS = {
  invalidTime: 'devices.window.error.time',
  emptyWindow: 'devices.window.error.empty',
  noWeekdays: 'devices.window.error.days',
  invalidWeekday: 'devices.window.error.days',
  duplicateWeekday: 'devices.window.error.days',
  invalidRefresh: 'devices.window.error.refresh',
  invalidDate: 'devices.window.error.date',
  rangeInverted: 'devices.window.error.inverted',
  rangeTooLong: 'devices.window.error.tooLong',
};

/** The text of a window chip: "Mo–Fr 06:00–09:00" (+ " · alle 2 Min." with a refresh override). */
export function windowLabel(ctx, w) {
  const base = `${ctx.fmt.weekdays(w.days)} ${windowTimes(w)}`;
  return w.refreshMinutes ? `${base} · ${ctx.tn('devices.window.everyMinutes', w.refreshMinutes)}` : base;
}

/** The text of a date range chip: "19.12.2026–24.12.2026", "ab 19.12.2026", "bis 24.12.2026" or null. */
export function rangeLabel(ctx, entry) {
  const f = entry.validFrom ? ctx.fmt.date(entry.validFrom, 'short') : null;
  const u = entry.validUntil ? ctx.fmt.date(entry.validUntil, 'short') : null;
  if (f && u) return `${f}–${u}`;
  if (f) return ctx.t('devices.range.from', { date: f });
  if (u) return ctx.t('devices.range.until', { date: u });
  return null;
}

/**
 * @param {object} ctx page context
 * @param {{target: object, pages: object[], playlist: object, reload: () => Promise<{pages: object[], playlist: object}>}} o
 * @returns {HTMLElement} the group (with `.refresh()` to check "what shows now" again)
 */
export function playlistSection(ctx, o) {
  const target = o.target;
  let pages = o.pages;
  let pl = normalizePlaylist(o.playlist, pages);
  let showing = null; // the server's check: {pageIds, fallback, builtin}
  let focusKey = null; // the control to focus after the next draw (keys survive a redraw: page id + role)
  const helpId = 'devices-move-help';
  const listEl = h('ol', { class: 'devices-pages', 'aria-label': ctx.t('devices.pages.title') });
  const foot = h('div', { class: 'devices-pages-foot' });
  const root = group({
    title: ctx.t('devices.pages.title'),
    action: { label: ctx.t('devices.pages.openEditor'), href: editorHref(target.id, null, !!ctx.mock) },
    id: 'devices-pages',
    class: 'devices-pages-group',
    children: [h('p', { class: 'visually-hidden', id: helpId, text: ctx.t('devices.pages.moveHelp') }), listEl, foot],
  });

  const pageOf = (id) => pages.find((p) => p.id === id);
  const nameOf = (id) => pageOf(id)?.name ?? id;
  const clone = () => ({ version: pl.version, entries: pl.entries.map((e) => ({ ...e, windows: e.windows.map((w) => ({ ...w, days: [...w.days] })) })) });

  async function reload() {
    const fresh = await o.reload();
    pages = fresh.pages;
    pl = normalizePlaylist(fresh.playlist, pages);
    draw();
    check();
  }

  /** Saves `next` (a full playlist). A conflict or a changed page list reloads; the error is rethrown. */
  async function commit(next, message) {
    try {
      const saved = await ctx.api.savePlaylist(target.id, next);
      pl = normalizePlaylist(saved, pages);
      draw();
      check();
      if (message) toast(message, { kind: 'success' });
      return true;
    } catch (err) {
      if (err?.kind === 'conflict' && err.current) {
        pl = normalizePlaylist(err.current, pages);
        draw();
      } else if (err?.kind === 'validation' || err?.kind === 'not_found') {
        await reload().catch(() => {});
      }
      throw err;
    }
  }

  /** commit() for direct actions (switch, reorder): errors as toasts. */
  async function commitDirect(next, message) {
    try {
      return await commit(next, message);
    } catch (err) {
      ctx.handleError(err);
      draw();
      return false;
    }
  }

  async function check() {
    try {
      showing = await ctx.api.checkPlaylist(target.id, { at: wallTime(ctx.now(), target.timezone), signal: ctx.signal });
    } catch {
      showing = null;
    }
    if (!ctx.signal.aborted) draw();
  }

  // ---------------------------------------------------------------- rows

  function grip(entry, i) {
    const name = nameOf(entry.pageId);
    const btn = h('button', {
      type: 'button', class: 'devices-grip', 'aria-label': ctx.t('devices.pages.move', { name }), 'aria-describedby': helpId,
      dataset: { index: i, focusKey: `grip:${entry.pageId}` },
    }, icon('grip-vertical'));
    btn.addEventListener('keydown', (e) => {
      const delta = { ArrowUp: -1, ArrowDown: 1 }[e.key];
      if (!delta) return;
      e.preventDefault();
      move(i, i + delta, true);
    });
    btn.addEventListener('click', () => {
      if (btn.dataset.dragged) {
        delete btn.dataset.dragged;
        return;
      }
      moveMenu(i);
    });
    btn.addEventListener('pointerdown', (e) => startDrag(e, btn, i));
    return btn;
  }

  function moveMenu(i) {
    const name = nameOf(pl.entries[i].pageId);
    const n = pl.entries.length;
    actionSheet({
      title: ctx.t('devices.pages.moveTitle', { name }),
      actions: [
        i > 0 ? { label: ctx.t('devices.pages.moveTop'), icon: 'arrow-up', run: () => move(i, 0, true) } : null,
        i > 0 ? { label: ctx.t('devices.pages.moveUp'), icon: 'chevron-up', run: () => move(i, i - 1, true) } : null,
        i < n - 1 ? { label: ctx.t('devices.pages.moveDown'), icon: 'chevron-down', run: () => move(i, i + 1, true) } : null,
        i < n - 1 ? { label: ctx.t('devices.pages.moveBottom'), icon: 'arrow-down', run: () => move(i, n - 1, true) } : null,
      ].filter(Boolean),
    });
  }

  async function move(from, to, focus) {
    if (to < 0 || to >= pl.entries.length || from === to) return;
    const next = clone();
    next.entries = moveItem(next.entries, from, to);
    const name = nameOf(next.entries[to].pageId);
    if (focus) focusKey = `grip:${next.entries[to].pageId}`;
    await commitDirect(next, ctx.t('devices.pages.moved', { name, pos: to + 1 }));
  }

  /** After a sheet closed: its opener was redrawn, so focus the control with the same key (else the page stays). */
  function refocus(key) {
    const a = document.activeElement;
    if (key && (!a || a === document.body || !a.isConnected)) listEl.querySelector(`[data-focus-key="${CSS.escape(key)}"]`)?.focus({ preventScroll: true });
  }

  /** Pointer drag on the grip: the row follows the pointer across the midpoints of its neighbours. */
  function startDrag(e, btn, index) {
    if (e.button !== 0 || pl.entries.length < 2) return;
    const li = btn.closest('li');
    let moved = false;
    const startY = e.clientY;
    btn.setPointerCapture?.(e.pointerId);
    const onMove = (ev) => {
      if (!moved && Math.abs(ev.clientY - startY) < 6) return;
      moved = true;
      li.classList.add('is-dragging');
      const siblings = [...listEl.children].filter((x) => x !== li);
      const before = siblings.find((s) => {
        const r = s.getBoundingClientRect();
        return ev.clientY < r.top + r.height / 2;
      });
      if (before) listEl.insertBefore(li, before);
      else listEl.append(li);
    };
    const onEnd = () => {
      btn.removeEventListener('pointermove', onMove);
      btn.removeEventListener('pointerup', onEnd);
      btn.removeEventListener('pointercancel', onEnd);
      li.classList.remove('is-dragging');
      if (!moved) return;
      btn.dataset.dragged = '1';
      setTimeout(() => delete btn.dataset.dragged, 400);
      const to = [...listEl.children].indexOf(li);
      if (to !== index) move(index, to, false);
      else draw();
    };
    btn.addEventListener('pointermove', onMove);
    btn.addEventListener('pointerup', onEnd);
    btn.addEventListener('pointercancel', onEnd);
  }

  function pageRow(entry, i) {
    const page = pageOf(entry.pageId);
    const name = nameOf(entry.pageId);
    const today = ctx.fmt.today();
    const expired = isExpired(entry, today);
    const now = showing?.pageIds?.includes(entry.pageId);
    const switchId = `devices-page-on-${i}`;
    const sw = h('input', {
      type: 'checkbox', role: 'switch', class: 'ui-switch', id: switchId, checked: entry.enabled, dataset: { focusKey: `switch:${entry.pageId}` },
      'aria-label': ctx.t('devices.pages.enabled', { name }),
      on: { change: async (e) => {
        const next = clone();
        next.entries[i].enabled = e.currentTarget.checked;
        await commitDirect(next, ctx.t(e.currentTarget.checked ? 'devices.pages.on' : 'devices.pages.off', { name }));
      } },
    });
    const badges = [
      now ? h('span', { class: 'ui-badge is-accent', text: ctx.t(showing.fallback ? 'devices.pages.nowFallback' : 'devices.pages.now') }) : null,
      entry.exclusive ? h('span', { class: 'ui-badge', text: ctx.t('devices.pages.exclusive') }) : null,
      expired ? h('span', { class: 'ui-badge is-warn', text: ctx.t('devices.pages.expired') }) : null,
      !entry.enabled ? h('span', { class: 'ui-badge', text: ctx.t('devices.pages.disabled') }) : null,
    ].filter(Boolean);
    const range = rangeLabel(ctx, entry);
    const chip = (o) => {
      const el = baseChip(o);
      if (o.key) el.dataset.focusKey = o.key;
      return el;
    };
    const chips = [
      ...entry.windows.map((w, wi) => chip({
        text: windowLabel(ctx, w), icon: 'clock', class: 'devices-window', key: `win:${entry.pageId}:${wi}`, label: ctx.t('devices.window.editNamed', { name, window: windowLabel(ctx, w) }),
        onClick: () => windowSheet(entry.pageId, wi),
      })),
      entry.windows.length ? null : chip({ text: ctx.t('devices.pages.always'), icon: 'clock', class: 'devices-always', key: `add:${entry.pageId}`, label: ctx.t('devices.window.addNamed', { name }), onClick: () => windowSheet(entry.pageId, -1) }),
      entry.windows.length ? chip({ text: ctx.t('devices.window.add'), icon: 'plus-lg', class: 'devices-add-window', key: `add:${entry.pageId}`, label: ctx.t('devices.window.addNamed', { name }), onClick: () => windowSheet(entry.pageId, -1) }) : null,
      chip({ text: range ?? ctx.t('devices.range.none'), icon: 'calendar-range', class: ['devices-range', !range && 'is-empty'], tone: expired ? 'warn' : undefined, key: `range:${entry.pageId}`,
        label: ctx.t('devices.range.editNamed', { name }), onClick: () => rangeSheet(entry.pageId) }),
    ];
    const widgets = page?.widgetCount ?? null;
    return h('li', { class: ['devices-page', !entry.enabled && 'is-off'], dataset: { pageId: entry.pageId } },
      h('div', { class: 'devices-page-head' },
        grip(entry, i),
        h('div', { class: 'devices-page-main' },
          h('span', { class: 'devices-page-name' }, h('span', { text: name }), badges.length ? ' ' : null, badges),
          h('span', { class: 'devices-page-sub' },
            widgets === null ? null : h('span', { class: 'ui-muted', text: ctx.tn('devices.pages.widgets', widgets) }),
            h('a', { class: 'devices-page-link', href: editorHref(target.id, entry.pageId, !!ctx.mock), aria: { label: ctx.t('devices.pages.layoutNamed', { name }) } },
              h('span', { text: ctx.t('devices.pages.layout') }), icon('chevron-right')))),
        h('label', { class: ['ui-checkrow', 'devices-switch'], for: switchId }, sw)),
      h('div', { class: 'devices-chips ui-chips' }, chips.filter(Boolean)));
  }

  function draw() {
    const active = document.activeElement;
    const key = focusKey ?? (active && listEl.contains(active) ? active.dataset.focusKey : null);
    focusKey = null;
    drawList();
    if (key) listEl.querySelector(`[data-focus-key="${CSS.escape(key)}"]`)?.focus({ preventScroll: true });
  }

  function drawList() {
    if (!pl.entries.length) {
      listEl.replaceChildren(h('li', { class: 'devices-pages-empty' }, emptyState({
        icon: 'columns-gap', title: ctx.t('devices.pages.emptyTitle'), text: ctx.t('devices.pages.emptyText'),
        action: { label: ctx.t('devices.pages.openEditor'), href: editorHref(target.id, null, !!ctx.mock), icon: 'columns-gap' },
      })));
      foot.replaceChildren();
      return;
    }
    listEl.replaceChildren(...pl.entries.map(pageRow));
    const v = validatePlaylist(pl, pages);
    const notes = [];
    // the "now" note says it more concretely than the general warning; one of them is enough
    if (showing?.builtin) notes.push(ctx.t('devices.pages.nowBuiltin'));
    else if (v.global.some((g) => g.code === 'noEnabledPage')) notes.push(ctx.t('devices.pages.noEnabled'));
    else if (v.global.some((g) => g.code === 'noFallbackPage')) notes.push(ctx.t('devices.pages.noFallback'));
    if (v.entries.some((e) => e.warnings.length)) notes.push(ctx.t('devices.pages.overlap'));
    foot.replaceChildren(
      ...notes.map((n) => h('p', { class: 'devices-note', role: 'note' }, icon('info-circle'), h('span', { text: n }))),
      h('p', { class: 'ui-group-foot', text: ctx.t('devices.pages.foot', { zone: target.timezone }) }));
  }

  // ---------------------------------------------------------------- sheets

  function entryFields(entry, open) {
    const from = field({ name: 'validFrom', label: ctx.t('devices.range.validFrom'), type: 'date', value: entry.validFrom ?? '' });
    const until = field({ name: 'validUntil', label: ctx.t('devices.range.validUntil'), type: 'date', value: entry.validUntil ?? '' });
    const excl = checkbox({ name: 'exclusive', label: ctx.t('devices.range.exclusive'), checked: entry.exclusive, switch: true, hint: ctx.t('devices.range.exclusiveHint') });
    const body = [h('div', { class: 'ui-fields-2' }, from, until), h('p', { class: 'ui-hint', text: ctx.t('devices.range.hint') }), excl];
    return { from, until, excl, node: open === null ? h('div', { class: 'devices-sheet-stack' }, body)
      : h('details', { class: 'devices-entry-details', open }, h('summary', {}, icon('calendar-range'), h('span', { text: ctx.t('devices.range.forPage') })), h('div', { class: 'devices-sheet-stack' }, body)) };
  }

  function showErrors(form, errors, controls) {
    let first = null;
    for (const c of Object.values(controls)) if (c.type === 'hidden' || c.getAttribute('aria-invalid') === 'true') setFieldError(c, null);
    for (const err of errors) {
      const control = controls[err.field];
      if (!control) continue;
      setFieldError(control, ctx.t(ERROR_KEYS[err.code] ?? 'devices.window.error.time'));
      first ??= control;
    }
    if (first) (first.type === 'hidden' ? form.querySelector('.ui-weekdays .ui-chip') : first)?.focus();
    return !first;
  }

  /** Window sheet: index -1 adds a window. Also edits the page's date range and exclusive flag. */
  function windowSheet(pageId, index) {
    const entry0 = pl.entries.find((e) => e.pageId === pageId);
    if (!entry0) return;
    const original = index >= 0 ? entry0.windows[index] : null;
    const w = original ?? { start: '06:00', end: '09:00', days: WEEKDAYS.slice(0, 5), refreshMinutes: null };
    const name = nameOf(pageId);
    const start = timeField({ name: 'start', label: ctx.t('devices.window.from'), value: w.start, required: true });
    const end = timeField({ name: 'end', label: ctx.t('devices.window.to'), value: w.end, required: true, allow24: true });
    const overnight = h('p', { class: 'ui-hint devices-overnight', 'aria-live': 'polite' });
    const days = weekdayPicker({ name: 'days', label: ctx.t('devices.window.days'), value: w.days });
    const refresh = field({
      name: 'refreshMinutes', label: ctx.t('devices.window.refresh'), as: 'select', value: w.refreshMinutes ?? '',
      hint: ctx.t('devices.window.refreshHint'),
      options: [{ value: '', label: ctx.t('devices.window.refreshDefault') },
        ...WINDOW_REFRESH_OPTIONS.map((m) => ({ value: String(m), label: ctx.tn('devices.window.everyMinutes', m) }))],
    });
    const entryPart = entryFields(entry0, !!(entry0.validFrom || entry0.validUntil || entry0.exclusive));
    const updateOvernight = () => {
      const s = start.getValue();
      const e = end.getValue();
      overnight.textContent = s && e && isOvernight({ start: s, end: e }) ? ctx.t('devices.window.overnight') : '';
    };
    start.control.addEventListener('input', updateOvernight);
    end.control.addEventListener('input', updateOvernight);
    updateOvernight();
    const read = () => ({
      win: { start: start.getValue() ?? start.control.value, end: end.getValue() ?? end.control.value, days: days.getValue(),
        refreshMinutes: refresh.control.value ? Number(refresh.control.value) : null },
      validFrom: entryPart.from.control.value || null,
      validUntil: entryPart.until.control.value || null,
      exclusive: entryPart.excl.control.checked,
    });
    const opener = index >= 0 ? `win:${pageId}:${index}` : `add:${pageId}`;
    return openSheet({
      title: ctx.t(index >= 0 ? 'devices.window.editTitle' : 'devices.window.addTitle', { name }),
      class: 'devices-sheet',
      content: [
        h('div', { class: 'ui-fields-2 devices-times' }, start, end), overnight,
        days, refresh, entryPart.node,
        help(ctx.t('devices.window.help')),
      ],
      extraActions: index >= 0 ? [{
        label: ctx.t('devices.window.delete'), kind: 'danger-plain', icon: 'trash3',
        run: async () => {
          const cur = pl.entries.findIndex((e) => e.pageId === pageId);
          if (cur < 0) return;
          const wi = findWindow(pl.entries[cur], original);
          if (wi < 0) return;
          const before = pl.entries[cur];
          const next = clone();
          next.entries[cur] = applyWindow(before, wi, null, { remove: true });
          try {
            await commit(next);
          } catch (err) {
            ctx.handleError(err);
            return false;
          }
          toast(ctx.t('devices.window.deleted'), { kind: 'success', action: { label: ctx.t('common.undo'), run: async () => {
            const i2 = pl.entries.findIndex((e) => e.pageId === pageId);
            if (i2 < 0) return;
            const again = clone();
            again.entries[i2] = applyWindow(pl.entries[i2], -1, original);
            await commitDirect(again, ctx.t('devices.window.restored'));
          } } });
          return true;
        },
      }] : [],
      onSubmit: async (form) => {
        const v = read();
        const errors = [...validateWindow(v.win), ...validateEntry(v)];
        if (!showErrors(form, errors, {
          start: start.control, end: end.control, days: days.control, refreshMinutes: refresh.control,
          validFrom: entryPart.from.control, validUntil: entryPart.until.control,
        })) return false;
        const cur = pl.entries.findIndex((e) => e.pageId === pageId);
        if (cur < 0) throw { kind: 'not_found' };
        const wi = original ? findWindow(pl.entries[cur], original) : -1;
        const next = clone();
        next.entries[cur] = applyWindow(pl.entries[cur], wi, v.win, { validFrom: v.validFrom, validUntil: v.validUntil, exclusive: v.exclusive });
        await commit(next, ctx.t('devices.window.saved'));
        return true;
      },
    }).then((r) => {
      refocus(opener);
      return r;
    });
  }

  /** Date range and exclusive flag of a page. */
  function rangeSheet(pageId) {
    const entry0 = pl.entries.find((e) => e.pageId === pageId);
    if (!entry0) return;
    const name = nameOf(pageId);
    const part = entryFields(entry0, null);
    return openSheet({
      title: ctx.t('devices.range.title', { name }),
      class: 'devices-sheet',
      content: [part.node],
      onSubmit: async (form) => {
        const v = { validFrom: part.from.control.value || null, validUntil: part.until.control.value || null, exclusive: part.excl.control.checked };
        if (!showErrors(form, validateEntry(v), { validFrom: part.from.control, validUntil: part.until.control })) return false;
        const cur = pl.entries.findIndex((e) => e.pageId === pageId);
        if (cur < 0) throw { kind: 'not_found' };
        const next = clone();
        next.entries[cur] = applyWindow(pl.entries[cur], -1, null, v);
        await commit(next, ctx.t('devices.range.saved'));
        return true;
      },
    }).then((r) => {
      refocus(`range:${pageId}`);
      return r;
    });
  }

  draw();
  check();
  root.refresh = check;
  /** For the browser check and tests: the playlist as shown. */
  root.playlist = () => pl;
  return root;
}
