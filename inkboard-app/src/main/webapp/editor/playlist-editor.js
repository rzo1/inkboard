// Playlist editor: page order, enabled flag, date range, exclusive mode, multiple time windows per page (weekday
// checkboxes, optional refresh interval), validation, dirty tracking, 409 handling and a "which page shows at …" check.

import { h, render, announce, debounce } from '../lib/dom.js';
import { ApiError, errorMessageKey } from '../lib/api.js';
import {
  WEEKDAYS,
  validatePlaylist,
  normalizePlaylist,
  moveItem,
  newWindow,
  eligiblePages,
  isOvernight,
  isAllDay,
  isExpired,
  normalizeTimeInput,
  todayIn,
  MIN_REFRESH,
  MAX_REFRESH,
} from './playlist-model.js';
import { wallParts } from '../lib/tz.js';

/**
 * @param {HTMLElement} container
 * @param {object} o
 * @param {object} o.i18n
 * @param {object} o.api
 * @param {() => object} o.getTarget
 * @param {() => object[]} o.getPages
 * @param {(dirty: boolean) => void} [o.onDirty]
 * @param {(pageIds: string[]) => void} [o.onSaved] page order after save
 */
export function createPlaylistEditor(container, o) {
  const t = o.i18n.t;
  let playlist = null;
  let base = '';
  let showErrors = false;
  let message = null; // { kind: 'error'|'ok'|'conflict', text, current? }
  let checkAt = '';
  let busy = false;
  // Sticky merge conflict: the version the user's edits are based on, kept until the user resolves the conflict
  // (reload/discard, or a successful save after the 409 dialog). While set, saves go out with it and answer 409.
  let conflictVersion = null;

  const isDirty = () => playlist !== null && JSON.stringify(playlist) !== base;

  async function load() {
    const target = o.getTarget();
    if (!target) return;
    try {
      const pl = await o.api.getPlaylist(target.id);
      setPlaylist(pl);
      message = null;
    } catch (e) {
      message = { kind: 'error', text: t(errorMessageKey(e)) };
    }
    draw();
  }

  function setPlaylist(pl) {
    playlist = normalizePlaylist(pl, o.getPages());
    base = JSON.stringify(playlist);
    conflictVersion = null;
    showErrors = false;
    o.onDirty?.(false);
    if (checkAt) runServerCheckSoon();
  }

  function changed() {
    o.onDirty?.(isDirty());
    draw();
    if (checkAt) runServerCheckSoon();
  }

  async function save(force = false) {
    if (!playlist) {
      // nothing loaded (e.g. the load failed): nothing to save; try loading again
      message = { kind: 'error', text: t('playlist.notLoaded') };
      draw();
      return false;
    }
    const res = validatePlaylist(playlist, o.getPages());
    if (!res.valid) {
      showErrors = true;
      message = { kind: 'error', text: t('playlist.fixErrors') };
      draw();
      container.querySelector('[aria-invalid="true"]')?.focus();
      return false;
    }
    busy = true;
    draw();
    try {
      const toSave = force && message?.current ? { ...playlist, version: message.current.version } : playlist;
      const saved = await o.api.savePlaylist(o.getTarget().id, toSave);
      setPlaylist(saved);
      message = { kind: 'ok', text: t('playlist.saved') };
      announce(t('playlist.saved'));
      o.onSaved?.(saved.entries.map((e) => e.pageId));
      return true;
    } catch (e) {
      if (e instanceof ApiError && e.kind === 'conflict') {
        message = { kind: 'conflict', text: t('playlist.conflict'), current: e.current };
      } else {
        message = { kind: 'error', text: e.kind === 'validation' ? t('playlist.serverValidation') : t(errorMessageKey(e)) };
      }
      return false;
    } finally {
      busy = false;
      draw();
    }
  }

  function pageName(id) {
    return o.getPages().find((p) => p.id === id)?.name ?? id;
  }

  function draw() {
    const focusedId = container.contains(document.activeElement) ? document.activeElement.id : null;
    drawInner();
    if (focusedId) document.getElementById(focusedId)?.focus();
  }

  function drawInner() {
    if (!playlist) {
      render(container, h('p', { class: 'muted', text: message?.text ?? t('playlist.loading') }));
      return;
    }
    const validation = validatePlaylist(playlist, o.getPages());
    const n = playlist.entries.length;
    const entries = playlist.entries.map((entry, i) => drawEntry(entry, i, n, validation.entries[i]));
    const dirty = isDirty();
    render(
      container,
      h(
        'div',
        { class: 'playlist-head' },
        h('h2', { text: t('playlist.heading', { target: o.getTarget()?.name ?? '' }) }),
        h('p', { class: 'muted small', text: t('playlist.help') }),
      ),
      message ? drawMessage() : null,
      validation.global.some((g) => g.code === 'noEnabledPage') ? h('p', { class: 'warning', role: 'note', text: t('playlist.noEnabledPage') }) : null,
      validation.global.some((g) => g.code === 'noFallbackPage') ? h('p', { class: 'warning', role: 'note', text: t('playlist.noFallbackPage') }) : null,
      n ? h('ol', { class: 'playlist-list' }, entries) : h('p', { class: 'muted', text: t('pages.empty') }),
      h(
        'div',
        { class: 'playlist-actions' },
        h('span', { class: 'dirty-status', role: 'status', text: dirty ? t('editor.unsaved') : t('editor.allSaved') }),
        h('button', { type: 'button', class: 'btn', disabled: !dirty || busy, text: t('playlist.discard'), onclick: () => { setPlaylist(JSON.parse(base)); message = null; draw(); } }),
        h('button', { type: 'button', class: 'btn btn-primary', disabled: !dirty || busy, text: busy ? t('editor.saving') : t('playlist.save'), onclick: () => save() }),
      ),
      drawChecker(),
    );
  }

  function drawMessage() {
    const cls = message.kind === 'ok' ? 'banner banner-ok' : 'banner';
    const actions =
      message.kind === 'conflict'
        ? h(
            'div',
            { class: 'banner-actions' },
            h('button', { type: 'button', class: 'btn', text: t('conflict.reload'), onclick: () => { setPlaylist(message.current); message = null; draw(); } }),
            h('button', { type: 'button', class: 'btn btn-danger', text: t('conflict.overwrite'), onclick: () => save(true) }),
          )
        : null;
    return h('div', { class: cls, role: message.kind === 'ok' ? 'status' : 'alert' }, h('p', { text: message.text }), actions);
  }

  function today() {
    try {
      return todayIn(o.getTarget()?.timezone || 'Europe/Berlin');
    } catch {
      return todayIn('UTC');
    }
  }

  /** Date range ("Zeitraum") and exclusive mode of an entry. */
  function drawRules(entry, i, val) {
    const err = (field) => (showErrors ? val.errors.find((e) => e.field === field) : null);
    const dateField = (field, label) => {
      const id = `pl-${i}-${field}`;
      const e = err(field);
      return h(
        'div',
        { class: e ? 'field has-error' : 'field' },
        h('label', { for: id, text: label }),
        h('input', {
          id,
          type: 'date',
          value: entry[field] ?? '',
          'aria-invalid': e ? 'true' : null,
          'aria-describedby': e ? `${id}-err` : `pl-${i}-range-help`,
          onchange: (ev) => {
            entry[field] = ev.target.value || null;
            changed();
          },
        }),
        e ? h('p', { id: `${id}-err`, class: 'field-error', text: t(`playlist.error.${e.code}`) }) : null,
      );
    };
    const modeId = `pl-${i}-mode`;
    return h(
      'div',
      { class: 'entry-rules' },
      h(
        'fieldset',
        { class: 'date-range' },
        h('legend', { text: t('playlist.dateRange') }),
        h('div', { class: 'window-times' }, dateField('validFrom', t('playlist.validFrom')), dateField('validUntil', t('playlist.validUntil'))),
        h('p', { id: `pl-${i}-range-help`, class: 'muted small', text: t('playlist.dateRangeHelp') }),
      ),
      h(
        'div',
        { class: 'field' },
        h('label', { for: modeId, text: t('playlist.mode') }),
        h(
          'select',
          {
            id: modeId,
            onchange: (ev) => {
              entry.exclusive = ev.target.value === 'exclusive';
              changed();
            },
          },
          h('option', { value: 'normal', selected: !entry.exclusive, text: t('playlist.mode.normal') }),
          h('option', { value: 'exclusive', selected: entry.exclusive === true, text: t('playlist.mode.exclusive') }),
        ),
      ),
    );
  }

  function drawEntry(entry, i, n, val) {
    const name = pageName(entry.pageId);
    const enId = `pl-${i}-en`;
    const windows = entry.windows.map((win, wi) => drawWindow(entry, i, win, wi, val.windows[wi] || []));
    const expired = isExpired(entry, today());
    const classes = ['playlist-entry'];
    if (!entry.enabled) classes.push('is-disabled');
    if (expired) classes.push('is-expired');
    return h(
      'li',
      { class: classes.join(' ') },
      h(
        'div',
        { class: 'entry-head' },
        h('span', { class: 'entry-pos', 'aria-hidden': 'true', text: `${i + 1}.` }),
        h('h3', { class: 'entry-name', text: name }),
        expired ? h('span', { class: 'badge badge-expired', title: t('playlist.expiredHint'), text: t('playlist.expired') }) : null,
        entry.exclusive ? h('span', { class: 'badge badge-exclusive', text: t('playlist.exclusiveBadge') }) : null,
        h(
          'span',
          { class: 'field-checkbox' },
          h('input', {
            id: enId,
            type: 'checkbox',
            checked: entry.enabled,
            onchange: (e) => {
              entry.enabled = e.target.checked;
              changed();
            },
          }),
          h('label', { for: enId, text: t('playlist.enabled') }),
        ),
        h(
          'span',
          { class: 'page-actions' },
          h('button', { type: 'button', class: 'icon-btn', 'aria-label': t('pages.moveUpNamed', { name }), title: t('pages.moveUpNamed', { name }), disabled: i === 0, onclick: () => move(i, -1) }, h('span', { 'aria-hidden': 'true', text: '↑' })),
          h('button', { type: 'button', class: 'icon-btn', 'aria-label': t('pages.moveDownNamed', { name }), title: t('pages.moveDownNamed', { name }), disabled: i === n - 1, onclick: () => move(i, 1) }, h('span', { 'aria-hidden': 'true', text: '↓' })),
        ),
      ),
      drawRules(entry, i, val),
      expired ? h('p', { class: 'muted small', role: 'note', text: t('playlist.expiredHint') }) : null,
      entry.windows.length === 0 ? h('p', { class: 'muted small', text: t('playlist.always') }) : h('ul', { class: 'window-list' }, windows),
      val.warnings.length ? h('p', { class: 'warning small', text: t('playlist.overlapWarning') }) : null,
      h('button', {
        type: 'button',
        id: `pl-${i}-addwin`,
        class: 'btn btn-small',
        text: t('playlist.addWindow'),
        'aria-label': t('playlist.addWindowNamed', { name }),
        onclick: () => {
          entry.windows.push(newWindow());
          changed();
          document.getElementById(`pl-${i}-w${entry.windows.length - 1}-start`)?.focus();
        },
      }),
    );
  }

  function drawWindow(entry, i, win, wi, errors) {
    const wid = `pl-${i}-w${wi}`;
    const err = (field) => (showErrors ? errors.find((e) => e.field === field) : null);
    const errText = (e) => (e ? t(`playlist.error.${e.code}`) : '');
    const allDay = isAllDay(win);
    const timeField = (field, label) => {
      const e = err(field);
      // own time field (text, numeric keyboard, 24 h in every browser language): <input type="time"> cannot show the
      // end of day 24:00 (it showed 18:00–00:00). An all-day window (P3) shows read-only 00:00 / 24:00.
      const input = allDay
        ? h('input', { id: `${wid}-${field}`, type: 'text', disabled: true, value: win[field], 'aria-describedby': `${wid}-allday-label` })
        : h('input', {
          id: `${wid}-${field}`,
          class: 'time-input',
          type: 'text',
          inputmode: 'numeric',
          autocomplete: 'off',
          spellcheck: 'false',
          maxlength: 5,
          placeholder: t('playlist.timePlaceholder'),
          required: true,
          value: win[field],
          'aria-invalid': e ? 'true' : null,
          'aria-describedby': e ? `${wid}-${field}-err` : null,
          onchange: (ev) => {
            const norm = normalizeTimeInput(ev.target.value, { allow24: field === 'end' });
            // an invalid entry stays as typed, so validation names it (playlist.error.invalidTime)
            win[field] = norm ?? ev.target.value.trim();
            if (norm) ev.target.value = norm;
            changed();
          },
        });
      return h(
        'div',
        { class: e ? 'field has-error' : 'field' },
        h('label', { for: `${wid}-${field}`, text: label }),
        input,
        e ? h('p', { id: `${wid}-${field}-err`, class: 'field-error', text: errText(e) }) : null,
      );
    };
    const allDayToggle = h(
      'span',
      { class: 'field-checkbox all-day' },
      h('input', {
        id: `${wid}-allday`,
        type: 'checkbox',
        checked: allDay,
        onchange: (ev) => {
          if (ev.target.checked) {
            win.start = '00:00';
            win.end = '24:00';
          } else {
            const d = newWindow();
            win.start = d.start;
            win.end = d.end;
          }
          changed();
        },
      }),
      h('label', { for: `${wid}-allday`, id: `${wid}-allday-label`, text: t('playlist.allDay') }),
    );
    const refreshErr = err('refreshMinutes');
    const refreshField = h(
      'div',
      { class: refreshErr ? 'field field-refresh has-error' : 'field field-refresh' },
      h('label', { for: `${wid}-refresh`, text: t('playlist.refresh') }),
      h('input', {
        id: `${wid}-refresh`,
        type: 'number',
        inputmode: 'numeric',
        min: MIN_REFRESH,
        max: MAX_REFRESH,
        step: 1,
        placeholder: t('playlist.refreshPlaceholder'),
        value: win.refreshMinutes ?? '',
        'aria-invalid': refreshErr ? 'true' : null,
        'aria-describedby': refreshErr ? `${wid}-refresh-err` : `${wid}-refresh-help`,
        onchange: (ev) => {
          const v = ev.target.value.trim();
          win.refreshMinutes = v === '' ? null : Number(v);
          changed();
        },
      }),
      refreshErr
        ? h('p', { id: `${wid}-refresh-err`, class: 'field-error', text: errText(refreshErr) })
        : h('p', { id: `${wid}-refresh-help`, class: 'muted small', text: t('playlist.refreshHelp') }),
    );
    const dayErr = err('days');
    const dayBoxes = WEEKDAYS.map((d) => {
      const cid = `${wid}-${d}`;
      return h(
        'span',
        { class: 'day-check' },
        h('input', {
          id: cid,
          type: 'checkbox',
          checked: win.days.includes(d),
          onchange: (ev) => {
            const set = new Set(win.days);
            if (ev.target.checked) set.add(d);
            else set.delete(d);
            win.days = WEEKDAYS.filter((x) => set.has(x));
            changed();
          },
        }),
        h('label', { for: cid }, h('abbr', { title: t(`weekday.long.${d}`), text: t(`weekday.short.${d}`) })),
      );
    });
    const preset = (key, days) =>
      h('button', {
        type: 'button',
        id: `${wid}-preset-${key.split('.').pop()}`,
        class: 'btn btn-small',
        text: t(key),
        onclick: () => {
          win.days = days;
          changed();
        },
      });
    return h(
      'li',
      { class: 'window' },
      h(
        'div',
        { class: 'window-times' },
        timeField('start', t('playlist.from')),
        timeField('end', t('playlist.to')),
        allDayToggle,
        isOvernight(win) ? h('p', { class: 'muted small', text: t('playlist.overnight') }) : null,
      ),
      refreshField,
      h(
        'fieldset',
        { class: dayErr ? 'days has-error' : 'days', 'aria-describedby': dayErr ? `${wid}-days-err` : null, 'aria-invalid': dayErr ? 'true' : null },
        h('legend', { text: t('playlist.weekdays') }),
        h('div', { class: 'day-row' }, dayBoxes),
        h('div', { class: 'day-presets' }, preset('playlist.weekdaysPreset', WEEKDAYS.slice(0, 5)), preset('playlist.weekendPreset', WEEKDAYS.slice(5)), preset('playlist.allDaysPreset', [...WEEKDAYS])),
        dayErr ? h('p', { id: `${wid}-days-err`, class: 'field-error', text: errText(dayErr) }) : null,
      ),
      h('button', {
        type: 'button',
        id: `${wid}-remove`,
        class: 'btn btn-small btn-danger',
        text: t('playlist.removeWindow'),
        onclick: () => {
          entry.windows.splice(wi, 1);
          changed();
          document.getElementById(`pl-${i}-addwin`)?.focus();
        },
      }),
    );
  }

  function move(i, delta) {
    playlist.entries = moveItem(playlist.entries, i, i + delta);
    changed();
    announce(t('playlist.moved', { name: pageName(playlist.entries[i + delta].pageId), pos: i + delta + 1 }));
    const btns = container.querySelectorAll('.playlist-entry')[i + delta]?.querySelectorAll('.page-actions .icon-btn');
    const btn = btns?.[delta < 0 ? 0 : 1];
    (btn && !btn.disabled ? btn : btns?.[delta < 0 ? 1 : 0])?.focus();
  }

  // The server's answer for the current check (same rules as the Kindle endpoint, incl. the DST gap). Until it
  // arrives (or if the call fails) the local model answers, so the result appears at once and works offline.
  let serverCheck = null; // { key, res }
  let checkSeq = 0;
  const checkKey = () => JSON.stringify([o.getTarget()?.id, checkAt, playlist?.entries]);

  async function runServerCheck() {
    if (!checkAt || !playlist || typeof o.api.checkPlaylist !== 'function' || !o.getTarget()) return;
    const key = checkKey();
    const seq = ++checkSeq;
    try {
      const res = await o.api.checkPlaylist(o.getTarget().id, { at: checkAt, entries: playlist.entries });
      if (seq !== checkSeq || key !== checkKey()) return;
      serverCheck = { key, res };
      draw();
    } catch {
      /* keep the local result */
    }
  }
  const runServerCheckSoon = debounce(runServerCheck, 300);

  function drawChecker() {
    const id = 'pl-check';
    const target = o.getTarget();
    let result = null;
    if (checkAt && playlist) {
      // P4: the entered value is a wall time of the TARGET's zone; windows are wall-time rules (P2), so no conversion
      const parts = wallParts(checkAt);
      const at = parts ? { ...parts, date: checkAt.slice(0, 10) } : null;
      const server = serverCheck && serverCheck.key === checkKey() ? serverCheck.res : null;
      const res = server ?? (at ? eligiblePages(playlist, at) : null);
      if (res) {
        const names = res.pageIds.map(pageName).join(', ') || '–';
        const text = res.builtin
          ? t('playlist.checkBuiltin')
          : res.fallback
            ? t('playlist.checkFallback', { pages: names })
            : t('playlist.checkResult', { pages: names });
        result = h(
          'div',
          { class: 'checker-box' },
          h('p', { role: 'status', class: 'checker-result', text }),
          res.exclusive ? h('p', { class: 'muted small checker-note', text: t('playlist.checkExclusive') }) : null,
          server?.gap ? h('p', { class: 'muted small checker-note', text: t('playlist.checkGap', { local: server.local?.replace('T', ' ') ?? '' }) }) : null,
          server?.overlap ? h('p', { class: 'muted small checker-note', text: t('playlist.checkOverlap') }) : null,
          server ? h('p', { class: 'muted small checker-source', text: t('playlist.checkServer') }) : null,
        );
      }
    }
    return h(
      'section',
      { class: 'playlist-checker', 'aria-labelledby': `${id}-h` },
      h('h3', { id: `${id}-h`, text: t('playlist.checkHeading') }),
      h('label', { for: id, text: t('playlist.checkAt', { tz: target?.timezone ?? '' }) }),
      h('input', {
        id,
        type: 'datetime-local',
        value: checkAt,
        onchange: (e) => {
          checkAt = e.target.value;
          draw();
          runServerCheck();
        },
      }),
      result,
      h('p', { class: 'muted small', text: t('playlist.checkHelp') }),
    );
  }

  return {
    load,
    save,
    isDirty,
    /** After pages were added/removed/reordered elsewhere. */
    async syncPages() {
      if (!playlist || !isDirty()) return load();
      // Three-way merge per entry (base = what the user started from, local, fresh server state):
      // - entries changed only locally keep the local edit,
      // - entries changed only on the server (or new pages) take the server state,
      // - entries changed on both sides are a real conflict: keep the local edit AND the old base version, so the
      //   next save answers 409 and shows the conflict dialog instead of silently overwriting the other change.
      try {
        const order = o.getPages().map((p) => p.id); // one order: the page order
        const fresh = normalizePlaylist(await o.api.getPlaylist(o.getTarget().id), o.getPages());
        const server = { ...fresh, entries: fresh.entries.slice().sort((x, y) => order.indexOf(x.pageId) - order.indexOf(y.pageId)) };
        const baseById = new Map(JSON.parse(base).entries.map((e) => [e.pageId, e]));
        const localById = new Map(playlist.entries.map((e) => [e.pageId, e]));
        const same = (a, b) =>
          !!a && !!b && JSON.stringify([a.enabled, a.windows, a.validFrom, a.validUntil, a.exclusive]) === JSON.stringify([b.enabled, b.windows, b.validFrom, b.validUntil, b.exclusive]);
        let conflict = false;
        const entries = server.entries.map((s) => {
          const b = baseById.get(s.pageId);
          const l = localById.get(s.pageId);
          if (!l || !b || same(l, b)) return s; // no local edit
          if (!same(s, b)) conflict = true; // edited on both sides
          return { ...l };
        });
        if (conflict && conflictVersion === null) conflictVersion = playlist.version;
        base = JSON.stringify(server);
        playlist = { ...server, entries, version: conflictVersion ?? server.version };
        if (conflictVersion !== null && message?.kind !== 'conflict') message = { kind: 'error', text: t('playlist.mergeConflict') };
        o.onDirty?.(isDirty());
      } catch (e) {
        message = { kind: 'error', text: t(errorMessageKey(e)) };
      }
      draw();
    },
    relabel: draw,
  };
}
