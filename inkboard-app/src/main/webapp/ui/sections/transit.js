// Section "Abfahrten" (transit): commutes of the transit module and the providers they use.
//
//   #/transit                          list: per commute persons (Kindle markers), name, state (jetzt aktiv / inaktiv /
//                                      keine Zeitfenster), stop and walking time, display windows as chips; an amber card
//                                      when a provider fails; "+" opens the add sheet; a row to "Anbieter"; attribution
//   #/transit/:id                      detail: state, live preview of the departures (as the Kindle shows them, with
//                                      attribution), the form (Allgemein, Haltestelle with provider stop search,
//                                      Zeitfenster with the window sheet and the own time field, Anzeige, Filter,
//                                      Aktualisierung) behind one save bar, Gefahrenzone (delete)
//   #/transit/providers                providers: state chip, kind, server, stored key; resolver guard; data notes
//   #/transit/providers/:providerId    provider detail: fetch status, name, server, credentials (EFA key + header name,
//                                      DB OpenBoards client id + API key; never shown, "remove stored credentials"),
//                                      active switch, Gefahrenzone (delete; refused while a commute uses it)
//
// Feature parity with the old view (js/transit.js): list with live preview, create, edit every field (name, persons,
// provider, stop search and stop id, destinations, via, lines, platforms, products, walking time, number of
// departures, windows with weekdays and 24:00, lead, refresh, active), delete; providers: create (EFA / DB
// OpenBoards), edit (name, base URL, header name, API key, client id, remove credentials, active), delete, fetch
// status with backoff; resolver-guard state; attribution. Secrets are stored encrypted by the server as before.

import {
  h, tr, icon, uid, button, busy, group, list, row, card, field, checkbox, help, openSheet, toast, saveBar, readForm,
  segmented, weekdayPicker, timeField, personMarker, emptyState, loadInto, dangerZone, applyServerErrors, errorText,
  errorState, setFieldError, formAlert, parseTime,
} from '../components/index.js';
import {
  API, PRODUCTS, LIMITS, DEFAULTS, DEFAULT_WINDOW, KIND_DEFAULT_URL, parseLines, linesProblem, normalizeWindow,
  windowProblem, isOvernight, windowTimes, windowLabel, sortWindows, commuteBody, sortCommutes, commutePersons,
  commuteState, providerState, hostOf, baseUrlProblem, headerProblem, providerProblems, providerBody, leaveInfo, delayOf,
  platformOf, providerErrorKey, serverMessages, serverNames,
} from './transit/model.js';

const enc = encodeURIComponent;
const PROVIDER_STATE = {
  ok: { tone: 'ok', icon: 'check-circle-fill' },
  never: { tone: 'muted', icon: 'clock' },
  failing: { tone: 'warn', icon: 'exclamation-triangle-fill' },
  disabled: { tone: 'muted', icon: 'dash-circle' },
};
/** Two columns on the detail page (same breakpoint as .transit-cols in transit.css). */
const WIDE = '(min-width: 1024px)';
const COMMUTE_BADGE = { active: 'ok', disabled: null, noWindows: 'warn', idle: null };

// ------------------------------------------------------------------ data

/**
 * The household's persons, or null when they could not be loaded (busy, offline, …). null is not "no persons": the
 * pages then show that the riders are unknown, and a save leaves the stored riders alone (no personIds in the body).
 */
async function loadPersons(ctx) {
  try {
    return await ctx.data.persons();
  } catch (err) {
    if (err?.name === 'AbortError') throw err;
    return null;
  }
}

/** The zone the server computes "active" and the next window in (the household's, as on the list). */
const zoneQuery = (ctx) => (ctx.timeZone ? { zone: ctx.timeZone } : {});
const getCommutes = (ctx) => ctx.api.request('GET', `${API}/commutes`, { query: zoneQuery(ctx), signal: ctx.signal });
const getProviders = (ctx) => ctx.api.request('GET', `${API}/providers`, { signal: ctx.signal });

/** Applies server field errors to a form with the section's names and messages. */
function showServerErrors(form, err) {
  applyServerErrors(form, err, { names: serverNames(err), messages: serverMessages(err, (k, p) => tr(k, p)) });
}

// ------------------------------------------------------------------ small building blocks

/** Status chip of a provider: icon + text, never colour alone. */
export function providerChip(ctx, state) {
  const s = PROVIDER_STATE[state] ?? PROVIDER_STATE.never;
  return h('span', { class: ['ui-status', `is-${s.tone}`, 'transit-state'], dataset: { state } },
    icon(s.icon), h('span', { text: ctx.t(`transit.provider.state.${state}`) }));
}

/** The markers of the commute's persons (at most three, then "+n"), or the household marker. */
function peopleLead(people) {
  if (!people.length) return h('span', { class: 'transit-people' }, personMarker(null));
  const shown = people.slice(0, 3).map((p) => personMarker(p));
  const more = people.length > 3 ? h('span', { class: 'transit-people-more', 'aria-hidden': 'true', text: `+${people.length - 3}` }) : null;
  return h('span', { class: ['transit-people', people.length > 1 && 'is-many'] }, shown, more);
}

/** Who rides: "Anna, Ben" or "Haushalt"; "Personen nicht geladen" when the persons are unknown (persons null). */
function peopleText(ctx, people, c, persons) {
  if (persons === null && c?.personIds?.length) return ctx.t('transit.persons.unknown');
  return people.length ? people.map((p) => p.name).join(', ') : ctx.t('common.person.shared');
}

/** The windows of a commute as static chips ("Mo–Fr 06:30–08:00"). */
function windowChips(ctx, windows) {
  if (!windows?.length) return h('span', { class: 'transit-chips' }, h('span', { class: 'ui-chip is-warn', text: ctx.t('transit.windows.none') }));
  return h('span', { class: 'transit-chips' }, sortWindows(windows.map(normalizeWindow)).map((w) => h('span', { class: 'ui-chip', text: windowLabel(w, ctx.fmt.weekdays) })));
}

/** "Mo, 21.12. 06:15" */
function whenText(ctx, iso) {
  return `${ctx.fmt.date(iso, 'dayShort')} ${ctx.fmt.time(iso)}`;
}

function commuteBadge(ctx, c) {
  const state = commuteState(c);
  if (state === 'idle') return null;
  return { text: ctx.t(`transit.state.${state}`), tone: COMMUTE_BADGE[state] ?? undefined };
}

/**
 * A toggle chip (checkbox) for multi choices (persons, products): the native checkbox stays in the form (tracked by
 * the save bar, read by readForm), the label is the 44 px chip.
 */
function toggleChip({ name, value, label, checked, lead }) {
  const id = uid(`transit-${name}`);
  return h('span', { class: 'transit-toggle' },
    h('input', { type: 'checkbox', class: 'visually-hidden transit-toggle-input', id, name, value, checked: !!checked }),
    h('label', { class: 'transit-toggle-label', for: id }, lead ?? null, h('span', { text: label }),
      icon('check-lg', { class: 'transit-toggle-check' })));
}

/**
 * Persons choice: one toggle per person (active ones, plus inactive ones that are selected). Empty = household.
 * persons null (could not be loaded): no toggles, a warning instead; personIdsOf() then answers null.
 */
function personsPicker(ctx, persons, selected) {
  const ids = (selected ?? []).map(String);
  const legendId = uid('transit-persons');
  if (persons === null) {
    return h('fieldset', { class: 'transit-choice transit-persons', dataset: { persons: 'unknown' }, 'aria-labelledby': legendId, 'aria-describedby': `${legendId}-hint` },
      h('legend', { class: 'ui-label', id: legendId, text: ctx.t('transit.persons.label') }),
      h('p', { class: 'ui-hint transit-persons-failed', id: `${legendId}-hint`, role: 'status' }, icon('exclamation-triangle-fill'),
        h('span', { text: ctx.t('transit.persons.loadFailed') })));
  }
  const visible = persons.filter((p) => p.active !== false || ids.includes(String(p.id)));
  return h('fieldset', { class: 'transit-choice transit-persons', dataset: { persons: 'loaded' }, 'aria-labelledby': legendId, 'aria-describedby': `${legendId}-hint` },
    h('legend', { class: 'ui-label', id: legendId, text: ctx.t('transit.persons.label') }),
    visible.length
      ? h('div', { class: 'transit-toggles' }, visible.map((p) => toggleChip({ name: 'personIds', value: String(p.id), label: p.name, checked: ids.includes(String(p.id)), lead: personMarker(p, { size: 'sm' }) })))
      : null,
    h('p', { class: 'ui-hint', id: `${legendId}-hint`, text: visible.length ? ctx.t('transit.persons.hint') : ctx.t('transit.persons.none') }));
}

/**
 * The checked person ids of a form's persons picker (a list, also with a single toggle: readForm reads a lone
 * checkbox as "true"/"false"), or null when the persons could not be loaded (the stored riders stay as they are).
 */
export function personIdsOf(form) {
  const picker = form.querySelector('.transit-persons');
  if (!picker || picker.dataset.persons !== 'loaded') return null;
  return [...picker.querySelectorAll('input[name="personIds"]')].filter((c) => c.checked && !c.disabled).map((c) => c.value);
}

/** The form values for commuteBody: readForm plus the person ids as a list (or none, see personIdsOf). */
function commuteValues(form) {
  const v = readForm(form);
  delete v.personIds;
  const ids = personIdsOf(form);
  if (ids) v.personIds = ids;
  return v;
}

/** Products filter: one toggle per product. Empty = all. */
function productsPicker(ctx, selected) {
  const legendId = uid('transit-products');
  return h('fieldset', { class: 'transit-choice', 'aria-labelledby': legendId, 'aria-describedby': `${legendId}-hint` },
    h('legend', { class: 'ui-label', id: legendId, text: ctx.t('transit.products.label') }),
    h('div', { class: 'transit-toggles' }, PRODUCTS.map((p) => toggleChip({ name: 'products', value: p, label: ctx.t(`transit.product.${p}`), checked: (selected ?? []).includes(p) }))),
    h('p', { class: 'ui-hint', id: `${legendId}-hint`, text: ctx.t('transit.products.hint') }));
}

/** The provider select (enabled providers, plus the current one even when it is switched off). */
function providerSelect(ctx, providers, value) {
  const options = providers.filter((p) => p.enabled !== false || p.id === value)
    .map((p) => ({ value: p.id, label: p.enabled === false ? ctx.t('transit.provider.optionOff', { name: p.name }) : p.name }));
  return field({ name: 'providerId', label: ctx.t('transit.provider.label'), as: 'select', options, value, required: true, hint: ctx.t('transit.provider.hint') });
}

/** A filter list: a textarea with one value per line. */
function linesField(ctx, name, values, placeholder) {
  return field({
    name, as: 'textarea', label: ctx.t(`transit.filter.${name}`), value: (values ?? []).join('\n'), hint: ctx.t(`transit.filter.${name}Hint`),
    attrs: { rows: Math.max(2, Math.min(6, (values ?? []).length + 1)), autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', placeholder },
    validate: (v) => {
      const p = linesProblem(v);
      return p ? ctx.t(`transit.validation.${p}`, { max: LIMITS.filterItems, length: LIMITS.filterLength }) : null;
    },
  });
}

function numberField(ctx, name, value, [min, max], o = {}) {
  return field({
    name, type: 'number', label: ctx.t(`transit.${name}.label`), value, required: true, hint: ctx.t(`transit.${name}.hint`, { min, max }),
    attrs: { min, max, step: 1, inputmode: 'numeric', class: 'ui-input transit-number', ...(o.attrs ?? {}) },
  });
}

// ------------------------------------------------------------------ stop search

/**
 * Stop choice: a search field (stop name) that asks the provider after 3 characters and 400 ms without typing, a
 * result list (a pick sets name and id) and the stop id itself (typed for DB OpenBoards, which has no search).
 * @param {object} ctx
 * @param {{providerOf: () => object|null, stopId?: string, stopName?: string}} o
 */
function stopPicker(ctx, o) {
  const name = field({
    name: 'stopName', label: ctx.t('transit.stop.label'), type: 'search', value: o.stopName ?? '', hint: ' ',
    attrs: { maxlength: LIMITS.stopName, autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', enterkeyhint: 'search', placeholder: ctx.t('transit.stop.placeholder') },
  });
  const id = field({
    name: 'stopId', label: ctx.t('transit.stop.id'), value: o.stopId ?? '', required: true, hint: ' ',
    attrs: { maxlength: LIMITS.stopId, autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', class: 'ui-input transit-mono' },
  });
  const nameHint = name.querySelector('.ui-hint');
  const idHint = id.querySelector('.ui-hint');
  const resultsId = uid('transit-stops');
  const results = h('ul', { class: 'transit-stop-results', id: resultsId, 'aria-label': ctx.t('transit.stop.results'), hidden: true });
  name.control.setAttribute('aria-controls', resultsId);
  const status = h('p', { class: 'transit-stop-status', role: 'status', 'aria-live': 'polite' });
  let timer = null;
  let generation = 0;

  const providerKind = () => o.providerOf()?.kind ?? 'efa';

  function update() {
    const searchable = providerKind() !== 'openboards';
    nameHint.textContent = searchable ? ctx.t('transit.stop.hint', { min: LIMITS.searchMin }) : ctx.t('transit.stop.hintNoSearch');
    idHint.textContent = searchable ? ctx.t('transit.stop.idHint') : ctx.t('transit.stop.idHintOpenBoards');
    if (!searchable) clearResults();
  }

  function clearResults() {
    generation += 1;
    clearTimeout(timer);
    results.replaceChildren();
    results.hidden = true;
  }

  function pick(stop) {
    name.control.value = stop.name;
    id.control.value = stop.id;
    for (const c of [name.control, id.control]) {
      setFieldError(c, null);
      c.dispatchEvent(new Event('input', { bubbles: true }));
    }
    clearResults();
    status.textContent = ctx.t('transit.stop.chosen', { name: stop.name, id: stop.id });
    name.control.focus();
  }

  async function search() {
    const text = name.control.value.trim();
    const mine = ++generation;
    const provider = o.providerOf();
    if (!provider || provider.kind === 'openboards') return;
    if (text.length < LIMITS.searchMin) {
      results.replaceChildren();
      results.hidden = true;
      status.textContent = '';
      return;
    }
    status.textContent = ctx.t('transit.stop.searching');
    try {
      const stops = await ctx.api.request('GET', `${API}/providers/${enc(provider.id)}/stops`, { query: { q: text.slice(0, LIMITS.searchMax) } });
      if (mine !== generation || !name.isConnected) return;
      status.textContent = stops.length ? ctx.tn('transit.stop.found', stops.length) : ctx.t('transit.stop.none');
      results.hidden = !stops.length;
      results.replaceChildren(...stops.slice(0, 12).map((s) => h('li', {},
        h('button', { type: 'button', class: 'transit-stop-option', dataset: { stopId: s.id }, on: { click: () => pick(s) } },
          icon('geo-alt'),
          h('span', { class: 'transit-stop-main' }, h('span', { class: 'transit-stop-name', text: s.name }),
            h('span', { class: 'transit-stop-sub', text: [s.place && !s.name.startsWith(s.place) ? s.place : null, s.id].filter(Boolean).join(' · ') }))))));
    } catch (err) {
      if (mine !== generation || !name.isConnected) return;
      results.replaceChildren();
      results.hidden = true;
      if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') {
        status.textContent = '';
        return;
      }
      status.textContent = err?.code === 'provider_error' ? ctx.t('transit.stop.providerError')
        : err?.code === 'not_supported' ? ctx.t('transit.stop.hintNoSearch') : errorText(err);
    }
  }

  name.control.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(search, 400);
  });
  name.control.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter') return;
    e.preventDefault(); // Enter searches now; it never submits the form
    clearTimeout(timer);
    search();
  });
  ctx.onCleanup(() => clearTimeout(timer));

  return {
    nodes: [name, h('div', { class: 'transit-stop-box' }, results, status), id],
    update,
    clear: () => {
      clearResults();
      status.textContent = '';
    },
  };
}

// ------------------------------------------------------------------ windows

/**
 * Sheet: one display window (weekdays with Mo–Fr / Sa–So / Alle, "von", "bis" with 24:00). Resolves the window,
 * 'remove' or null.
 */
async function windowSheet(ctx, w, { canRemove }) {
  const initial = w ?? { ...DEFAULT_WINDOW, days: [...DEFAULT_WINDOW.days] };
  let days;
  let start;
  let end;
  const summary = h('p', { class: 'transit-window-summary', 'aria-live': 'polite' });
  const refresh = () => {
    const cur = { days: days.getValue(), start: start.getValue() ?? start.control.value, end: end.getValue() ?? end.control.value };
    if (windowProblem(cur)) {
      summary.textContent = '';
      return;
    }
    summary.textContent = isOvernight(cur)
      ? ctx.t('transit.window.summaryOvernight', { label: windowLabel(cur, ctx.fmt.weekdays) })
      : ctx.t('transit.window.summary', { label: windowLabel(cur, ctx.fmt.weekdays) });
  };
  return openSheet({
    title: w ? ctx.t('transit.window.edit') : ctx.t('transit.window.add'),
    class: 'transit-sheet transit-window-sheet',
    content: (form) => {
      days = weekdayPicker({ name: 'days', label: ctx.t('transit.window.days'), value: initial.days, onChange: refresh });
      start = timeField({ name: 'start', label: ctx.t('transit.window.start'), value: initial.start, required: true });
      end = timeField({ name: 'end', label: ctx.t('transit.window.end'), value: initial.end, required: true, allow24: true });
      form.addEventListener('input', refresh);
      form.addEventListener('focusout', refresh);
      queueMicrotask(refresh);
      return [days, h('div', { class: 'transit-times' }, start, end), summary, help(ctx.t('transit.window.help'))];
    },
    extraActions: canRemove ? [{ label: ctx.t('transit.window.remove'), kind: 'danger-plain', icon: 'trash3', run: () => 'remove' }] : [],
    onSubmit: (form) => {
      const value = { days: days.getValue(), start: parseTime(start.control.value).value, end: parseTime(end.control.value, { allow24: true }).value };
      const problem = windowProblem(value);
      if (problem === 'days') {
        formAlert(form, ctx.t('transit.window.noDays'));
        days.querySelector('button')?.focus();
        return false;
      }
      if (problem === 'same') {
        setFieldError(end.control, ctx.t('transit.window.same'));
        end.control.focus();
        return false;
      }
      if (problem) return false; // the time fields show their own message
      return value;
    },
  });
}

/**
 * The display windows of a commute: a list (tap = window sheet), "Zeitfenster hinzufügen" (at most 8). The value
 * lives in a hidden input `windows` (JSON) so the save bar tracks it and "Verwerfen" restores it.
 */
function windowsEditor(ctx, initial) {
  let windows = (initial ?? []).map(normalizeWindow);
  const hidden = h('input', { type: 'hidden', name: 'windows', value: JSON.stringify(windows) });
  const slot = h('div', { class: 'transit-windows' });
  const wrapper = h('div', { class: 'ui-field transit-windows-field' }, slot, hidden);

  function set(next, { silent = false } = {}) {
    windows = next.map(normalizeWindow);
    hidden.value = JSON.stringify(windows);
    render();
    if (!silent) {
      setFieldError(hidden, null);
      hidden.dispatchEvent(new Event('input', { bubbles: true }));
      hidden.dispatchEvent(new Event('change', { bubbles: true }));
    }
  }

  async function edit(index) {
    const r = await windowSheet(ctx, index === null ? null : windows[index], { canRemove: index !== null });
    if (!r || !ctx.current()) return;
    if (r === 'remove') set(windows.filter((_, i) => i !== index));
    else if (index === null) set([...windows, r]);
    else set(windows.map((w, i) => (i === index ? r : w)));
    toast(ctx.t(r === 'remove' ? 'transit.window.removed' : 'transit.window.kept'), { kind: 'info' });
  }

  function render() {
    const rows = windows.map((w, i) => row({
      title: ctx.fmt.weekdays(w.days),
      value: windowTimes(w),
      sub: isOvernight(w) ? ctx.t('transit.window.overnight') : null,
      icon: { name: 'clock', tone: 'blue' },
      onClick: () => edit(i),
      class: 'transit-window-row',
      attrs: { 'aria-label': ctx.t('transit.window.editLabel', { label: windowLabel(w, ctx.fmt.weekdays) }) },
    }));
    if (!windows.length) {
      rows.push(h('div', { class: 'ui-row is-static transit-windows-empty' },
        h('span', { class: 'ui-lead is-amber', 'aria-hidden': 'true' }, icon('exclamation-triangle')),
        h('span', { class: 'ui-row-main' }, h('span', { class: 'ui-row-title', text: ctx.t('transit.windows.none') }),
          h('span', { class: 'ui-row-sub', text: ctx.t('transit.windows.noneHint') }))));
    }
    if (windows.length < LIMITS.windows) {
      rows.push(row({ title: ctx.t('transit.window.add'), icon: { name: 'plus-lg', tone: 'accent' }, onClick: () => edit(null), chevron: false, class: 'transit-window-add', attrs: { 'data-window-add': '' } }));
    }
    const nodes = [list(rows, { lead: true, label: ctx.t('transit.windows.title') })];
    if (windows.length >= LIMITS.windows) nodes.push(h('p', { class: 'ui-hint', text: ctx.t('transit.windows.max', { max: LIMITS.windows }) }));
    slot.replaceChildren(...nodes);
  }

  hidden.addEventListener('ui-reset', () => {
    try {
      windows = JSON.parse(hidden.value || '[]').map(normalizeWindow);
    } catch {
      windows = [];
    }
    render();
  });
  render();
  return { node: wrapper, get: () => windows.map((w) => ({ ...w, days: [...w.days] })), set };
}

// ------------------------------------------------------------------ list

async function listPage(ctx) {
  const body = ctx.page({
    title: ctx.t('nav.transit'),
    actions: [{ icon: 'plus-lg', label: ctx.t('transit.add'), onClick: () => addFlow(ctx), attrs: { id: 'transit-add' } }],
  });
  await loadInto(body, () => Promise.all([getCommutes(ctx), loadPersons(ctx), getProviders(ctx)]),
    ([commutes, persons, providers]) => body.append(...renderList(ctx, sortCommutes(commutes, ctx.lang), persons, providers)),
    { signal: ctx.signal, rows: 4 });
}

function renderList(ctx, commutes, persons, providers) {
  const out = [];
  const failing = providers.filter((p) => providerState(p) === 'failing');
  if (failing.length) {
    out.push(card({
      warn: true, icon: 'exclamation-triangle-fill', class: 'transit-alert', title: ctx.tn('transit.alert.title', failing.length),
      children: [
        h('p', { class: 'transit-alert-text', text: ctx.t('transit.alert.text') }),
        list(failing.map((p) => ({ title: p.name, sub: providerFailure(ctx, p), href: ctx.href('transit', 'providers', p.id) }))),
      ],
    }));
  }
  if (!commutes.length) {
    out.push(emptyState({
      icon: 'bus-front', title: ctx.t('transit.empty.title'), text: ctx.t('transit.empty.text'),
      action: { label: ctx.t('transit.empty.action'), icon: 'plus-lg', onClick: () => addFlow(ctx) },
    }));
  } else {
    out.push(group({
      title: ctx.t('transit.list.title'),
      class: 'transit-commutes',
      footer: ctx.t('transit.list.footer'),
      children: list([
        ...commutes.map((c) => {
          const people = commutePersons(c, persons);
          const next = c.enabled !== false && !c.active && c.nextWindowStart ? ctx.t('transit.next', { when: whenText(ctx, c.nextWindowStart) }) : null;
          return row({
            title: c.name,
            badge: commuteBadge(ctx, c),
            sub: h('span', { class: 'transit-row-sub' },
              h('span', { text: [peopleText(ctx, people, c, persons), c.stopName, ctx.t('transit.walking', { minutes: c.walkingMinutes })].join(' · ') }),
              windowChips(ctx, c.windows),
              next ? h('span', { class: 'transit-row-next', text: next }) : null),
            lead: peopleLead(people),
            href: ctx.href('transit', c.id),
            class: ['transit-row', c.enabled === false && 'transit-is-off'],
            attrs: { dataset: { id: c.id } },
          });
        }),
        row({ title: ctx.t('transit.add'), icon: { name: 'plus-lg', tone: 'accent' }, onClick: () => addFlow(ctx), chevron: false, class: 'transit-add-row' }),
      ], { lead: true, label: ctx.t('transit.list.title') }),
    }));
  }
  const enabled = providers.filter((p) => p.enabled !== false);
  out.push(group({
    title: ctx.t('transit.providers.group'),
    footer: ctx.t('transit.attribution'),
    class: 'transit-providers-link',
    children: list([row({
      title: ctx.t('transit.providers.title'),
      sub: providers.length ? `${ctx.tn('transit.providers.count', providers.length)} · ${enabled.map((p) => p.name).join(', ') || ctx.t('transit.providers.noneActive')}` : ctx.t('transit.providers.empty'),
      icon: { name: 'server', tone: failing.length ? 'amber' : 'gray' },
      href: ctx.href('transit', 'providers'),
      attrs: { id: 'transit-providers' },
    })], { lead: true }),
  }));
  return out;
}

function providerFailure(ctx, p) {
  const st = p.status ?? {};
  const what = ctx.t(providerErrorKey(st.lastErrorKind));
  return st.lastFailure ? ctx.t('transit.provider.failedAt', { time: whenText(ctx, st.lastFailure), error: what }) : what;
}

// ------------------------------------------------------------------ add flow (sheet)

/** "Pendelstrecke hinzufügen": name, persons, provider and stop; windows and the rest on the detail page. */
async function addFlow(ctx) {
  let persons;
  let providers;
  try {
    [persons, providers] = await Promise.all([loadPersons(ctx), ctx.api.request('GET', `${API}/providers`)]);
  } catch (err) {
    if (err?.name !== 'AbortError') ctx.handleError(err);
    return;
  }
  if (!ctx.current()) return;
  const usable = providers.filter((p) => p.enabled !== false);
  if (!usable.length) {
    toast(ctx.t('transit.add.noProvider'), { kind: 'error', action: { label: ctx.t('transit.providers.title'), run: () => ctx.current()?.go(ctx.href('transit', 'providers')) } });
    return;
  }
  let stop = null;
  let provider = null;
  const created = await openSheet({
    title: ctx.t('transit.add'),
    class: 'transit-sheet',
    size: 'wide',
    submitLabel: ctx.t('transit.add.submit'),
    content: (form) => {
      const name = field({ name: 'name', label: ctx.t('transit.name.label'), required: true, hint: ctx.t('transit.name.hint'), attrs: { maxlength: LIMITS.name, autocomplete: 'off' } });
      provider = providerSelect(ctx, usable, usable[0].id);
      stop = stopPicker(ctx, { providerOf: () => usable.find((p) => p.id === provider.control.value) ?? null });
      provider.control.addEventListener('change', () => {
        stop.clear();
        stop.update();
      });
      return [
        h('div', { class: 'transit-step' }, h('h3', { class: 'transit-step-title', text: ctx.t('transit.section.general') }), name, personsPicker(ctx, persons, [])),
        h('div', { class: 'transit-step' }, h('h3', { class: 'transit-step-title', text: ctx.t('transit.section.stop') }), provider, ...stop.nodes),
        h('p', { class: 'ui-hint transit-step-note', text: ctx.t('transit.add.note', { window: windowLabel(DEFAULT_WINDOW, ctx.fmt.weekdays) }) }),
      ];
    },
    onOpen: () => stop?.update(),
    onSubmit: async (form) => {
      const v = commuteValues(form);
      try {
        return await ctx.api.request('POST', `${API}/commutes`, { query: zoneQuery(ctx), body: commuteBody({ ...v, enabled: 'true' }, [DEFAULT_WINDOW]) });
      } catch (err) {
        if (err?.kind !== 'validation') throw err;
        showServerErrors(form, err);
        return false;
      }
    },
  });
  if (!created || !created.id) return;
  toast(ctx.t('transit.added', { name: created.name }), { kind: 'success' });
  const live = ctx.current();
  if (live) live.go(live.href('transit', created.id));
}

// ------------------------------------------------------------------ commute detail

async function notFound(ctx, body, kind) {
  ctx.setTitle(ctx.t(`transit.${kind}.notFoundTitle`));
  body.replaceChildren(emptyState({
    icon: 'bus-front', title: ctx.t(`transit.${kind}.notFoundTitle`), text: ctx.t('transit.notFound.text'),
    action: { label: ctx.t('transit.notFound.back'), href: kind === 'provider' ? ctx.href('transit', 'providers') : ctx.href('transit') },
  }));
}

/** Loads the data of a detail page; shows not-found / error states itself and returns null then. */
async function loadDetail(ctx, body, load, kind) {
  body.replaceChildren(h('div', { class: 'ui-skeleton', 'aria-busy': 'true' }, h('span', { class: 'visually-hidden', text: ctx.t('common.loading') })));
  try {
    const data = await load();
    return ctx.signal.aborted ? null : data;
  } catch (err) {
    if (ctx.signal.aborted || err?.name === 'AbortError') return null;
    if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') return null;
    if (err?.kind === 'not_found') {
      notFound(ctx, body, kind);
      return null;
    }
    if (!err?.kind) console.error(err);
    body.replaceChildren(errorState({ error: err, onRetry: () => ctx.rerender() }));
    return null;
  }
}

async function detailPage(ctx) {
  const body = ctx.page({ title: ctx.t('transit.detail.title') });
  const id = ctx.params.id;
  const data = await loadDetail(ctx, body, () => Promise.all([
    ctx.api.request('GET', `${API}/commutes/${enc(id)}`, { query: zoneQuery(ctx), signal: ctx.signal }), loadPersons(ctx), getProviders(ctx),
  ]), 'commute');
  if (!data) return;
  renderDetail(ctx, body, ...data);
}

function renderDetail(ctx, body, commute, persons, providers) {
  ctx.setTitle(commute.name);
  const c = commute;
  const summarySlot = h('div', { class: 'transit-summary-slot' });
  const form = h('form', { class: 'transit-form', novalidate: true, 'aria-label': ctx.t('transit.detail.form') });
  form.addEventListener('submit', (e) => e.preventDefault());

  const name = field({ name: 'name', label: ctx.t('transit.name.label'), value: c.name, required: true, attrs: { maxlength: LIMITS.name, autocomplete: 'off' } });
  const enabled = checkbox({ name: 'enabled', label: ctx.t('transit.enabled.label'), checked: c.enabled !== false, switch: true, hint: ctx.t('transit.enabled.hint') });
  const provider = providerSelect(ctx, providers, c.providerId);
  const providerOf = () => providers.find((p) => p.id === provider.control.value) ?? null;
  const stop = stopPicker(ctx, { providerOf, stopId: c.stopId, stopName: c.stopName });
  provider.control.addEventListener('change', () => {
    stop.clear();
    stop.update();
  });
  const windows = windowsEditor(ctx, c.windows);
  const walking = numberField(ctx, 'walkingMinutes', c.walkingMinutes ?? DEFAULTS.walkingMinutes, LIMITS.walking);
  const rows = numberField(ctx, 'maxRows', c.maxRows ?? DEFAULTS.maxRows, LIMITS.rows);
  const lead = numberField(ctx, 'leadMinutes', c.leadMinutes ?? DEFAULTS.leadMinutes, LIMITS.lead);
  const refresh = numberField(ctx, 'refreshMinutes', c.refreshMinutes ?? DEFAULTS.refreshMinutes, LIMITS.refresh);
  const filterCount = () => ['destinations', 'via', 'lines', 'platforms'].reduce((n, k) => n + parseLines(form.querySelector(`[name="${k}"]`)?.value).length, 0)
    + form.querySelectorAll('input[name="products"]:checked').length;
  const filterSummary = h('span', { class: 'transit-filter-sub' });
  const filters = h('details', { class: 'transit-filters', open: false },
    h('summary', {}, icon('funnel'), h('span', { class: 'transit-filter-title' }, h('span', { text: ctx.t('transit.filter.title') }), filterSummary),
      icon('chevron-down', { class: 'transit-filter-chev' })),
    h('div', { class: 'transit-filter-body' },
      h('p', { class: 'ui-hint', text: ctx.t('transit.filter.hint') }),
      linesField(ctx, 'destinations', c.destinations, ctx.t('transit.filter.destinationsPlaceholder')),
      linesField(ctx, 'via', c.via, ctx.t('transit.filter.viaPlaceholder')),
      linesField(ctx, 'lines', c.lines, 'RE1\nRB2'),
      linesField(ctx, 'platforms', c.platforms, '2\nHp2'),
      productsPicker(ctx, c.products)));
  const updateFilterSummary = () => {
    const n = filterCount();
    filterSummary.textContent = n ? ctx.tn('transit.filter.active', n) : ctx.t('transit.filter.noneActive');
  };
  form.addEventListener('input', updateFilterSummary);
  form.addEventListener('change', updateFilterSummary);
  form.addEventListener('ui-reset', () => {
    updateFilterSummary();
    stop.update();
  });

  const preview = previewCard(ctx, c, () => bar.isDirty());
  // The live preview is a primary element: on phones and tablets (one column) it comes right after the summary, on
  // wide screens it heads the second column. The node moves in the DOM, so focus order follows the visual order.
  const previewTop = h('div', { class: 'transit-preview-top' });
  const previewSide = h('div', { class: 'transit-preview-side' });

  form.append(previewTop, h('div', { class: 'transit-cols' },
    h('div', { class: 'transit-col' },
      group({ title: ctx.t('transit.section.general'), children: h('div', { class: 'ui-fields' }, name, personsPicker(ctx, persons, c.personIds), enabled) }),
      group({ title: ctx.t('transit.section.stop'), children: h('div', { class: 'ui-fields' }, provider, ...stop.nodes) }),
      group({ title: ctx.t('transit.windows.title'), footer: ctx.t('transit.windows.footer'), children: windows.node })),
    h('div', { class: 'transit-col' },
      previewSide,
      group({ title: ctx.t('transit.section.display'), children: h('div', { class: 'ui-fields' }, h('div', { class: 'ui-fields-2' }, walking, rows), filters) }),
      group({ title: ctx.t('transit.section.refresh'), footer: ctx.t('transit.section.refreshFooter'), children: h('div', { class: 'ui-fields' }, h('div', { class: 'ui-fields-2' }, lead, refresh)) }))));

  const bar = saveBar({
    form,
    ctx,
    onSave: async () => {
      const v = commuteValues(form);
      let updated;
      try {
        updated = await ctx.api.request('PUT', `${API}/commutes/${enc(c.id)}`, { query: zoneQuery(ctx), body: commuteBody(v, windows.get(), { version: c.version }) });
      } catch (err) {
        if (err?.kind === 'conflict') {
          formAlert(form, ctx.t('transit.conflict.text'));
          toast(ctx.t('transit.conflict.toast'), { kind: 'error', action: { label: ctx.t('transit.conflict.reload'), run: () => {
            bar.reset();
            ctx.current()?.rerender();
          } } });
          return false;
        }
        if (err?.kind === 'validation') {
          showServerErrors(form, err);
          return false;
        }
        throw err;
      }
      Object.assign(c, updated);
      windows.set(updated.windows ?? [], { silent: true });
      ctx.setTitle(updated.name);
      renderSummary();
      return true;
    },
  });

  function renderSummary() {
    summarySlot.replaceChildren(summaryCard(ctx, c, commutePersons(c, persons), providers, persons));
  }

  body.replaceChildren(
    summarySlot,
    form,
    dangerZone({ actions: [{
      label: ctx.t('transit.delete.label'), description: ctx.t('transit.delete.description'),
      confirm: { title: ctx.t('transit.delete.title', { name: c.name }), message: ctx.t('transit.delete.message', { name: c.name }), confirmLabel: ctx.t('transit.delete.confirm') },
      run: async () => {
        await ctx.api.request('DELETE', `${API}/commutes/${enc(c.id)}`);
        bar.reset();
        toast(ctx.t('transit.deleted', { name: c.name }), { kind: 'success' });
        await ctx.go(ctx.href('transit'));
      },
    }] }),
  );
  const wide = typeof window.matchMedia === 'function' ? window.matchMedia(WIDE) : null;
  const placePreview = () => {
    const slot = wide?.matches ? previewSide : previewTop;
    if (preview.node.parentNode !== slot) slot.append(preview.node);
  };
  placePreview();
  wide?.addEventListener?.('change', placePreview);
  ctx.onCleanup(() => wide?.removeEventListener?.('change', placePreview));
  stop.update();
  updateFilterSummary();
  renderSummary();
  bar.reset();
}

/** State of a commute: active now / next window / switched off / no windows, persons, provider, refresh in windows. */
function summaryCard(ctx, c, people, providers, persons) {
  const state = commuteState(c);
  const prov = providers.find((p) => p.id === c.providerId);
  const chips = [];
  if (state === 'active') chips.push(h('span', { class: 'ui-status is-ok' }, icon('check-circle-fill'), h('span', { text: ctx.t('transit.state.active') })));
  if (state === 'disabled') chips.push(h('span', { class: 'ui-status is-muted' }, icon('dash-circle'), h('span', { text: ctx.t('transit.state.disabled') })));
  if (state === 'noWindows') chips.push(h('span', { class: 'ui-status is-warn' }, icon('exclamation-triangle-fill'), h('span', { text: ctx.t('transit.state.noWindows') })));
  if (state === 'idle') chips.push(h('span', { class: 'ui-status is-muted' }, icon('clock'), h('span', { text: ctx.t('transit.state.idle') })));
  const facts = [];
  const fact = (label, value) => facts.push(h('div', { class: 'transit-fact' }, h('dt', { text: label }), h('dd', {}, value)));
  fact(ctx.t('transit.summary.who'), h('span', { class: 'transit-who' }, peopleLead(people), h('span', { text: peopleText(ctx, people, c, persons) })));
  fact(ctx.t('transit.summary.stop'), c.stopName || c.stopId);
  if (state !== 'disabled' && c.nextWindowStart && !c.active) fact(ctx.t('transit.summary.next'), whenText(ctx, c.nextWindowStart));
  fact(ctx.t('transit.summary.provider'), prov ? prov.name : c.providerId);
  if (prov && providerState(prov) === 'failing') {
    fact(ctx.t('transit.summary.providerState'), h('a', { href: ctx.href('transit', 'providers', prov.id), class: 'transit-link', text: providerFailure(ctx, prov) }));
  }
  return card({
    title: ctx.t('transit.summary.title'), class: 'transit-summary', warn: state === 'noWindows' || (prov && providerState(prov) === 'failing'),
    children: [h('div', { class: 'transit-summary-head' }, chips), h('dl', { class: 'transit-facts' }, facts)],
  });
}

// ------------------------------------------------------------------ live preview

/** "Live-Vorschau": fetches the stop now (rate limited by the server) and shows the board like the widget. */
function previewCard(ctx, c, isDirty) {
  const slot = h('div', { class: 'transit-preview-slot', 'aria-live': 'polite' });
  const note = h('p', { class: 'ui-hint transit-preview-note' });
  const btn = button({ label: ctx.t('transit.preview.button'), icon: 'arrow-clockwise', kind: 'secondary', attrs: { id: 'transit-preview' } });
  btn.addEventListener('click', async () => {
    note.textContent = isDirty() ? ctx.t('transit.preview.saved') : '';
    slot.replaceChildren(h('p', { class: 'transit-preview-busy' }, icon('hourglass-split'), h('span', { text: ctx.t('transit.preview.loading') })));
    try {
      const r = await busy(btn, () => ctx.api.request('POST', `${API}/commutes/${enc(c.id)}/preview`));
      if (!slot.isConnected) return;
      slot.replaceChildren(...renderPreview(ctx, r, c));
    } catch (err) {
      if (!slot.isConnected || err?.name === 'AbortError') return;
      if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') {
        slot.replaceChildren();
        return;
      }
      slot.replaceChildren(errorState({ error: err }));
    }
  });
  return {
    node: card({
      title: ctx.t('transit.preview.title'), icon: 'bus-front', class: 'transit-preview',
      children: [h('p', { class: 'transit-preview-intro', text: ctx.t('transit.preview.intro') }), h('div', { class: 'transit-preview-actions' }, btn), note, slot],
    }),
  };
}

/** The preview result: meta line, provider error, departures, attribution. */
export function renderPreview(ctx, r, c) {
  const out = [];
  const meta = [];
  if (r?.fetchedAt) meta.push(ctx.t('transit.preview.fetched', { time: ctx.fmt.time(r.fetchedAt) }));
  if (r?.stale) meta.push(ctx.t('transit.preview.stale'));
  if (meta.length) out.push(h('p', { class: ['transit-preview-meta', r.stale && 'is-stale'] }, r.stale ? icon('exclamation-triangle-fill') : icon('clock'), h('span', { text: meta.join(' · ') })));
  if (r?.error) {
    out.push(h('div', { class: 'transit-preview-error', role: 'alert' },
      icon('exclamation-triangle-fill'),
      h('div', {},
        h('p', { class: 'transit-preview-error-title', text: ctx.t(providerErrorKey(r.error.kind)) }),
        r.error.message ? h('p', { class: 'transit-detail ui-mono', text: r.error.message }) : null)));
  }
  const deps = Array.isArray(r?.departures) ? r.departures : [];
  if (!deps.length && !r?.error) out.push(h('p', { class: 'transit-preview-empty', text: ctx.t('transit.preview.empty', { total: r?.total ?? 0 }) }));
  if (deps.length) {
    out.push(h('ul', { class: 'transit-deps', 'aria-label': ctx.t('transit.preview.listLabel', { stop: c.stopName || c.stopId }) }, deps.map((d) => departureRow(ctx, d))));
  }
  if (r?.attribution) {
    out.push(h('p', { class: 'transit-attribution' },
      h('span', { text: r.attribution.full || r.attribution.short }),
      r.attribution.licenseUrl ? [h('a', { href: r.attribution.licenseUrl, target: '_blank', rel: 'noopener noreferrer', class: 'transit-link', text: ctx.t('transit.preview.license') })] : null));
  }
  return out;
}

function departureRow(ctx, d) {
  const leave = leaveInfo(d);
  const delay = delayOf(d);
  const platform = platformOf(d);
  const cancelled = leave.status === 'CANCELLED';
  const planned = ctx.fmt.time(d.plannedTime);
  return h('li', { class: ['transit-dep', cancelled && 'is-cancelled', leave.status === 'MISSED' && 'is-missed', leave.status === 'DEPARTED' && 'is-departed'] },
    h('span', { class: 'transit-dep-time' },
      h('span', { class: 'transit-dep-planned', text: planned }),
      delay ? h('span', { class: 'transit-dep-delay', text: ctx.t('transit.dep.delay', { minutes: delay }) }) : null,
      !delay && d.realtime && !cancelled ? h('span', { class: 'transit-dep-ontime', text: ctx.t('transit.dep.onTime') }) : null),
    h('span', { class: 'transit-dep-main' },
      h('span', { class: 'transit-dep-head' },
        h('span', { class: 'transit-line', text: d.label }),
        h('span', { class: 'transit-dep-dest', text: d.destination ?? '' })),
      h('span', { class: 'transit-dep-sub' },
        platform ? h('span', { class: ['transit-dep-platform', platform.changed && 'is-changed'] },
          platform.changed ? icon('exclamation-circle-fill') : null,
          h('span', { text: ctx.t(platform.changed ? 'transit.dep.platformChanged' : 'transit.dep.platform', { platform: platform.text }) })) : null,
        (d.remarks ?? []).slice(0, 2).map((rm) => h('span', { class: 'transit-dep-remark', text: rm })))),
    h('span', { class: ['transit-dep-leave', `is-${leave.status.toLowerCase().replace('_', '-')}`] },
      cancelled ? icon('x-circle') : null,
      h('span', { text: ctx.t(leave.key, leave.params) })));
}

// ------------------------------------------------------------------ providers

async function providersPage(ctx) {
  const body = ctx.page({
    title: ctx.t('transit.providers.title'),
    actions: [{ icon: 'plus-lg', label: ctx.t('transit.provider.add'), onClick: () => addProviderFlow(ctx), attrs: { id: 'transit-provider-add' } }],
  });
  await loadInto(body, () => Promise.all([ctx.api.request('GET', `${API}/status`, { signal: ctx.signal }), getCommutes(ctx)]),
    ([status, commutes]) => body.append(...renderProviders(ctx, status, commutes)), { signal: ctx.signal, rows: 3 });
}

function renderProviders(ctx, status, commutes) {
  const providers = status?.providers ?? [];
  const uses = (p) => commutes.filter((c) => c.providerId === p.id).length;
  const out = [group({
    title: ctx.t('transit.providers.listTitle'),
    class: 'transit-provider-list',
    footer: ctx.t('transit.providers.footer'),
    children: list([
      ...providers.map((p) => row({
        title: p.name,
        badge: p.enabled === false ? { text: ctx.t('transit.provider.off') } : null,
        sub: [ctx.t(`transit.kind.${p.kind}`), hostOf(p.baseUrl), p.hasApiKey || p.hasClientId ? ctx.t('transit.provider.keyStored') : null,
          ctx.tn('transit.provider.uses', uses(p))].filter(Boolean).join(' · '),
        icon: { name: p.kind === 'openboards' ? 'train-front' : 'bus-front', tone: providerState(p) === 'failing' ? 'amber' : 'blue' },
        trailing: providerChip(ctx, providerState(p)),
        href: ctx.href('transit', 'providers', p.id),
        class: 'transit-provider-row',
        attrs: { dataset: { id: p.id } },
      })),
      row({ title: ctx.t('transit.provider.add'), icon: { name: 'plus-lg', tone: 'accent' }, onClick: () => addProviderFlow(ctx), chevron: false }),
    ], { lead: true, label: ctx.t('transit.providers.listTitle') }),
  })];
  out.push(group({
    title: ctx.t('transit.guard.title'),
    children: list([row({
      title: ctx.t(status?.resolverGuard ? 'transit.guard.active' : 'transit.guard.inactive'),
      sub: ctx.t('transit.guard.text'),
      icon: { name: status?.resolverGuard ? 'shield-check' : 'exclamation-triangle', tone: status?.resolverGuard ? 'green' : 'amber' },
      attrs: { id: 'transit-guard' },
    })], { lead: true }),
  }));
  out.push(group({
    title: ctx.t('transit.data.title'),
    class: 'transit-data',
    children: h('div', { class: 'ui-fields transit-data-text' },
      h('p', { text: ctx.t('transit.data.efa') }),
      h('p', { text: ctx.t('transit.data.mobidata') }),
      h('p', { text: ctx.t('transit.data.openboards') }),
      h('p', { class: 'ui-hint', text: ctx.t('transit.attribution') })),
  }));
  return out;
}

/** "Anbieter hinzufügen": name, kind, server; the credentials on the detail page. */
async function addProviderFlow(ctx) {
  let kind = 'efa';
  let baseUrl = null;
  const created = await openSheet({
    title: ctx.t('transit.provider.add'),
    class: 'transit-sheet',
    submitLabel: ctx.t('transit.add.submit'),
    content: () => {
      const name = field({ name: 'name', label: ctx.t('transit.provider.name'), required: true, attrs: { maxlength: LIMITS.name, autocomplete: 'off' } });
      baseUrl = field({
        name: 'baseUrl', label: ctx.t('transit.provider.baseUrl'), type: 'url', hint: ctx.t('transit.provider.baseUrlNewHint', { url: KIND_DEFAULT_URL.efa }),
        attrs: { maxlength: LIMITS.baseUrl, autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', inputmode: 'url', placeholder: KIND_DEFAULT_URL.efa },
        validate: (v) => {
          const p = baseUrlProblem(v);
          return p ? ctx.t(p === 'urlExtra' ? 'transit.validation.urlExtra' : `common.validation.${p === 'tooLong' ? 'tooLong' : 'url'}`, { max: LIMITS.baseUrl }) : null;
        },
      });
      const kinds = segmented({
        name: 'kind', label: ctx.t('transit.provider.kind'), showLabel: true, value: kind,
        options: [{ value: 'efa', label: ctx.t('transit.kind.efa') }, { value: 'openboards', label: ctx.t('transit.kind.openboards') }],
        onChange: (v) => {
          kind = v;
          baseUrl.control.placeholder = KIND_DEFAULT_URL[v];
          baseUrl.querySelector('.ui-hint').textContent = ctx.t('transit.provider.baseUrlNewHint', { url: KIND_DEFAULT_URL[v] });
        },
      });
      return [name, kinds, h('p', { class: 'ui-hint', text: ctx.t('transit.provider.kindHint') }), baseUrl];
    },
    onSubmit: async (form) => {
      const v = readForm(form);
      try {
        return await ctx.api.request('POST', `${API}/providers`, { body: providerBody(v, null) });
      } catch (err) {
        if (err?.kind !== 'validation') throw err;
        showServerErrors(form, err);
        return false;
      }
    },
  });
  if (!created || !created.id) return;
  toast(ctx.t('transit.provider.added', { name: created.name }), { kind: 'success' });
  const live = ctx.current();
  if (live) live.go(live.href('transit', 'providers', created.id));
}

async function providerPage(ctx) {
  const body = ctx.page({ title: ctx.t('transit.provider.title') });
  const id = ctx.params.providerId;
  const data = await loadDetail(ctx, body, () => Promise.all([
    ctx.api.request('GET', `${API}/providers/${enc(id)}`, { signal: ctx.signal }), getCommutes(ctx),
  ]), 'provider');
  if (!data) return;
  renderProvider(ctx, body, ...data);
}

function renderProvider(ctx, body, provider, commutes) {
  const p = provider;
  ctx.setTitle(p.name);
  const statusSlot = h('div', { class: 'transit-status-slot' });
  const form = h('form', { class: 'transit-form', novalidate: true, 'aria-label': ctx.t('transit.provider.form') });
  form.addEventListener('submit', (e) => e.preventDefault());
  const problems = () => providerProblems(readForm(form), p, p.kind);
  const problemText = (key) => {
    const code = problems()[key];
    return code ? ctx.t(`transit.validation.${code}`) : null;
  };

  const name = field({ name: 'name', label: ctx.t('transit.provider.name'), value: p.name, required: true, attrs: { maxlength: LIMITS.name, autocomplete: 'off' } });
  const enabled = checkbox({ name: 'enabled', label: ctx.t('transit.provider.enabled'), checked: p.enabled !== false, switch: true, hint: ctx.t('transit.provider.enabledHint') });
  const baseUrl = field({
    name: 'baseUrl', label: ctx.t('transit.provider.baseUrl'), type: 'url', value: p.baseUrl, required: true,
    hint: ctx.t(p.kind === 'openboards' ? 'transit.provider.baseUrlHintOpenBoards' : 'transit.provider.baseUrlHint'),
    attrs: { maxlength: LIMITS.baseUrl, autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', inputmode: 'url', class: 'ui-input transit-mono' },
    validate: (v) => {
      const pr = baseUrlProblem(v, { required: true });
      if (!pr) return null;
      if (pr === 'required') return ctx.t('common.validation.required');
      return ctx.t(pr === 'urlExtra' ? 'transit.validation.urlExtra' : pr === 'tooLong' ? 'common.validation.tooLong' : 'common.validation.url', { max: LIMITS.baseUrl });
    },
  });
  const secretAttrs = (stored) => ({ maxlength: LIMITS.secret, autocomplete: 'new-password', autocapitalize: 'off', spellcheck: 'false', placeholder: stored ? ctx.t('transit.secret.stored') : undefined });
  const header = p.kind === 'efa' ? field({
    name: 'apiKeyHeader', label: ctx.t('transit.provider.header'), value: p.apiKeyHeader ?? '', hint: ctx.t('transit.provider.headerHint'),
    attrs: { maxlength: LIMITS.header, autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', class: 'ui-input transit-mono', placeholder: 'X-Api-Key' },
    validate: (v) => (headerProblem(v) ? ctx.t('transit.validation.header') : problemText('apiKeyHeader')),
  }) : null;
  const clientId = p.kind === 'openboards' ? field({
    name: 'clientId', label: ctx.t('transit.provider.clientId'), type: 'password', hint: ' ', attrs: secretAttrs(p.hasClientId),
    validate: () => problemText('clientId'),
  }) : null;
  const apiKey = field({
    name: 'apiKey', label: ctx.t(p.kind === 'openboards' ? 'transit.provider.apiKeyDb' : 'transit.provider.apiKey'), type: 'password', hint: ' ', attrs: secretAttrs(p.hasApiKey),
    validate: () => problemText('apiKey'),
  });
  const clear = checkbox({ name: 'clearSecrets', label: ctx.t('transit.secret.clear'), hint: ctx.t('transit.secret.clearHint') });

  function syncSecrets() {
    apiKey.control.placeholder = p.hasApiKey ? ctx.t('transit.secret.stored') : '';
    apiKey.querySelector('.ui-hint').textContent = ctx.t(p.hasApiKey ? 'transit.secret.keptHint' : (p.kind === 'openboards' ? 'transit.secret.newHintDb' : 'transit.secret.newHint'));
    if (clientId) {
      clientId.control.placeholder = p.hasClientId ? ctx.t('transit.secret.stored') : '';
      clientId.querySelector('.ui-hint').textContent = ctx.t(p.hasClientId ? 'transit.secret.keptHint' : 'transit.secret.newHintDb');
    }
    clear.hidden = !(p.hasApiKey || p.hasClientId);
  }

  form.append(h('div', { class: 'transit-cols' },
    h('div', { class: 'transit-col' },
      group({ title: ctx.t('transit.section.general'), children: h('div', { class: 'ui-fields' },
        name,
        h('div', { class: 'transit-kind' }, h('span', { class: 'ui-label', text: ctx.t('transit.provider.kind') }), h('span', { class: 'transit-kind-value', text: ctx.t(`transit.kind.${p.kind}`) }),
          h('span', { class: 'ui-hint', text: ctx.t('transit.provider.kindFixed') })),
        enabled) }),
      group({ title: ctx.t('transit.provider.server'), children: h('div', { class: 'ui-fields' }, baseUrl) })),
    h('div', { class: 'transit-col' },
      group({ title: ctx.t('transit.provider.access'), footer: ctx.t(p.kind === 'openboards' ? 'transit.provider.accessFooterDb' : 'transit.provider.accessFooter'),
        children: h('div', { class: 'ui-fields' }, header, clientId, apiKey, clear, h('p', { class: 'ui-hint transit-encrypted' }, icon('lock'), h('span', { text: ctx.t('transit.secret.encrypted') }))) }))));
  // the problems depend on several fields: re-check the related ones when any of them changes
  form.addEventListener('input', (e) => {
    if (!['apiKey', 'apiKeyHeader', 'clientId', 'baseUrl', 'clearSecrets'].includes(e.target?.name)) return;
    for (const c of [apiKey.control, header?.control, clientId?.control]) {
      if (c && c.getAttribute('aria-invalid') === 'true') setFieldError(c, c.uiValidate?.() ?? null);
    }
  });
  form.addEventListener('change', (e) => {
    if (e.target?.name === 'clearSecrets') for (const c of [apiKey.control, header?.control, clientId?.control]) if (c?.getAttribute('aria-invalid') === 'true') setFieldError(c, c.uiValidate?.() ?? null);
  });

  const bar = saveBar({
    form,
    ctx,
    onSave: async () => {
      let updated;
      try {
        updated = await ctx.api.request('PUT', `${API}/providers/${enc(p.id)}`, { body: providerBody(readForm(form), p) });
      } catch (err) {
        if (err?.kind === 'validation') {
          showServerErrors(form, err);
          return false;
        }
        throw err;
      }
      Object.assign(p, updated);
      if (!('apiKeyHeader' in updated)) delete p.apiKeyHeader;
      // stored now: the typed secrets and the "remove" box are cleared before the bar takes the clean state
      apiKey.control.value = '';
      if (clientId) clientId.control.value = '';
      clear.control.checked = false;
      baseUrl.control.value = updated.baseUrl;
      if (header) header.control.value = updated.apiKeyHeader ?? '';
      syncSecrets();
      ctx.setTitle(updated.name);
      renderStatus();
      return true;
    },
  });

  function renderStatus() {
    statusSlot.replaceChildren(providerStatusCard(ctx, p));
  }

  const used = commutes.filter((c) => c.providerId === p.id);
  body.replaceChildren(
    statusSlot,
    form,
    dangerZone({ actions: [{
      label: ctx.t('transit.provider.delete.label'),
      description: used.length ? ctx.tn('transit.provider.delete.inUse', used.length) : ctx.t('transit.provider.delete.description'),
      confirm: { title: ctx.t('transit.provider.delete.title', { name: p.name }), message: ctx.t('transit.provider.delete.message', { name: p.name }), confirmLabel: ctx.t('transit.provider.delete.confirm') },
      run: async () => {
        try {
          await ctx.api.request('DELETE', `${API}/providers/${enc(p.id)}`);
        } catch (err) {
          if (err?.code === 'in_use') {
            toast(ctx.t('transit.provider.inUse'), { kind: 'error' });
            return;
          }
          throw err;
        }
        bar.reset();
        toast(ctx.t('transit.provider.deleted', { name: p.name }), { kind: 'success' });
        await ctx.go(ctx.href('transit', 'providers'));
      },
    }] }),
  );
  syncSecrets();
  renderStatus();
  bar.reset();
}

/** Fetch status of a provider (amber when failing): last success, requests since the start, last error, pause. */
function providerStatusCard(ctx, p) {
  const state = providerState(p);
  const st = p.status ?? {};
  const facts = [];
  const fact = (label, value) => facts.push(h('div', { class: 'transit-fact' }, h('dt', { text: label }), h('dd', { text: value })));
  fact(ctx.t('transit.status.lastSuccess'), st.lastSuccess ? ctx.fmt.dateTime(st.lastSuccess) : ctx.t('transit.status.never'));
  if (st.lastAttempt && st.lastAttempt !== st.lastSuccess) fact(ctx.t('transit.status.lastAttempt'), ctx.fmt.dateTime(st.lastAttempt));
  fact(ctx.t('transit.status.requests'), ctx.fmt.number(Number(st.requests) || 0));
  const failure = state === 'failing' ? h('div', { class: 'transit-failure' },
    h('p', { class: 'transit-failure-title', text: providerFailure(ctx, p) }),
    st.backoff ? h('p', { class: 'transit-failure-hint', text: ctx.t('transit.status.backoff', { failures: st.backoff.failures, time: ctx.fmt.time(st.backoff.until) }) }) : null,
    st.lastError ? h('p', { class: 'transit-detail ui-mono', text: st.lastError }) : null) : null;
  return card({
    title: ctx.t('transit.status.title'), warn: state === 'failing', class: 'transit-status',
    children: [
      h('div', { class: 'transit-summary-head' }, providerChip(ctx, state), h('span', { class: 'transit-status-kind', text: ctx.t(`transit.kind.${p.kind}`) })),
      failure,
      h('dl', { class: 'transit-facts' }, facts),
      h('p', { class: 'ui-hint', text: state === 'never' ? ctx.t('transit.status.neverHint') : ctx.t('transit.status.hint') }),
    ],
  });
}

export const routes = {
  '': listPage,
  ':id': detailPage,
  providers: providersPage,
  'providers/:providerId': providerPage,
};
