// Section "Kalender" (calendar): CalDAV and ICS subscriptions of the calendar module.
//
//   #/calendar       list: per subscription name, owner (person marker), Kindle gray, status (last fetch / error);
//                    an amber card when a calendar fails; "+" opens the add sheet; the calendars' time zone (sheet)
//   #/calendar/:id   detail: fetch status with "Jetzt abrufen", the form (Allgemein, Quelle with "Anmeldung (optional)"
//                    collapsed and "Verbindung testen" with the result inline, Anzeige auf dem Kindle, Abruf) behind
//                    one save bar, the next cached events, Gefahrenzone (delete)
//
// Feature parity with the old view (js/calendars.js): list with fetch status, create with test, edit every field
// (name, kind, URL, user, password incl. "remove stored password", owner, gray tone, interval, active), test
// connection (also with the stored password), refresh now, delete, calendar time zone, http:// credential warning.
// Passwords are never shown, only "gespeichert"; they are stored encrypted by the server as before.

import {
  h, icon, uid, button, busy, group, list, row, card, field, checkbox, help, openSheet, toast, saveBar, readForm,
  segmented, personMarker, toneColor, emptyState, loadInto, dangerZone, applyServerErrors, errorState, wireValidation,
} from '../components/index.js';
import { isTimeZone } from '../core/format.js';
import {
  API, LIMITS, subscriptionState, STATE_TONE, failureText, failureKey, insecureBasicAuth, effectiveTone, subscriptionBody,
  testBody, testOutcome, refreshKey, refreshKind, sortSubscriptions, ownerOf, nextEvents, needsPasswordAgain, urlHasCredentials,
  serverFieldMessage,
} from './calendar/model.js';

const STATE_ICON = { ok: 'check-circle-fill', problems: 'exclamation-circle-fill', failing: 'exclamation-triangle-fill', never: 'clock', disabled: 'dash-circle' };

// ------------------------------------------------------------------ small building blocks

/** Status chip of a subscription: icon + text, never colour alone. */
export function stateChip(ctx, state) {
  return h('span', { class: ['ui-status', `is-${STATE_TONE[state]}`, 'calendar-state'], dataset: { state } },
    icon(STATE_ICON[state]), h('span', { text: ctx.t(`calendar.state.${state}`) }));
}

/** The Kindle gray of a calendar as a small bar (decorative; the tone is named in the form). */
function swatch(tone, cls = 'calendar-swatch') {
  return h('span', { class: cls, 'aria-hidden': 'true', style: { '--calendar-tone': toneColor(tone) } });
}

function kindLabel(ctx, kind) {
  return ctx.t(kind === 'caldav' ? 'calendar.kind.caldav' : 'calendar.kind.ics');
}

/**
 * Shows a validation answer of the calendar API in the form. Its field problems are English sentences, not codes:
 * each known one is mapped to a localized text (serverFieldMessage), so "enter the password again" or "no user:pw@ in
 * the URL" reach the user instead of the generic "Dieser Wert ist ungültig.". A field inside the collapsed
 * "Anmeldung" is revealed and focused.
 */
export function showServerErrors(ctx, form, err) {
  const messages = {};
  for (const raw of Object.values(err?.fields ?? {})) {
    const text = typeof raw === 'string' ? raw : null;
    const m = text ? serverFieldMessage(text) : null;
    if (m) messages[text] = ctx.t(m.key, m.params ?? {});
  }
  applyServerErrors(form, err, { messages });
  revealInvalid(form);
}

/** Opens a collapsed <details> that holds the first invalid control and focuses it. */
function revealInvalid(form) {
  const first = form.querySelector('[aria-invalid="true"]');
  const details = first?.closest('details');
  if (details && !details.open) {
    details.open = true;
    first.focus();
  }
}

/** One line about the fetch state for the list (the chip next to it names the state). */
export function statusLine(ctx, sub) {
  const state = subscriptionState(sub);
  const st = sub.status ?? {};
  if (state === 'disabled') return '';
  if (state === 'never') return ctx.t('calendar.line.never');
  if (state === 'failing') return failureText(st, ctx.lang, ctx.t);
  return `${ctx.fmt.relative(st.lastSuccess)} · ${ctx.tn('calendar.events', Number(st.eventCount) || 0)}`;
}

async function loadPersons(ctx) {
  try {
    return await ctx.data.persons();
  } catch (err) {
    if (err?.name === 'AbortError') throw err;
    return []; // the owner list falls back to "Haushalt"; the subscription itself still loads
  }
}

// ------------------------------------------------------------------ list

async function listPage(ctx) {
  const body = ctx.page({
    title: ctx.t('nav.calendar'),
    actions: [{ icon: 'plus-lg', label: ctx.t('calendar.add'), onClick: () => addFlow(ctx), attrs: { id: 'calendar-add' } }],
  });
  await loadInto(body, () => Promise.all([
    ctx.api.request('GET', `${API}/subscriptions`, { signal: ctx.signal }),
    loadPersons(ctx),
    ctx.api.request('GET', `${API}/settings`, { signal: ctx.signal }),
  ]), ([subs, persons, settings]) => {
    body.append(...renderList(ctx, sortSubscriptions(subs, ctx.lang), persons, settings));
  }, { signal: ctx.signal, rows: 4 });
}

function renderList(ctx, subs, persons, settings) {
  const out = [];
  const failing = subs.filter((s) => subscriptionState(s) === 'failing');
  if (failing.length) {
    out.push(card({
      warn: true, icon: 'exclamation-triangle-fill', class: 'calendar-alert', title: ctx.tn('calendar.alert.title', failing.length),
      children: [
        h('p', { class: 'calendar-alert-text', text: ctx.t('calendar.alert.text') }),
        list(failing.map((s) => ({ title: s.name, sub: failureText(s.status, ctx.lang, ctx.t), href: ctx.href('calendar', s.id) }))),
      ],
    }));
  }
  if (!subs.length) {
    out.push(emptyState({
      icon: 'calendar3', title: ctx.t('calendar.empty.title'), text: ctx.t('calendar.empty.text'),
      action: { label: ctx.t('calendar.empty.action'), icon: 'plus-lg', onClick: () => addFlow(ctx) },
    }));
  } else {
    out.push(group({
      title: ctx.t('calendar.list.title'),
      class: 'calendar-subs',
      footer: ctx.t('calendar.list.footer'),
      children: list([
        ...subs.map((s) => {
          const owner = ownerOf(s, persons);
          const state = subscriptionState(s);
          return row({
            title: s.name,
            sub: [owner ? owner.name : ctx.t('common.person.shared'), statusLine(ctx, s)].filter(Boolean).join(' · '),
            lead: h('span', { class: 'calendar-lead' }, personMarker(owner), swatch(s.tone)),
            trailing: stateChip(ctx, state),
            href: ctx.href('calendar', s.id),
            class: ['calendar-row', s.enabled === false && 'calendar-is-off'],
            attrs: { dataset: { id: s.id } },
          });
        }),
        row({ title: ctx.t('calendar.add'), icon: { name: 'plus-lg', tone: 'accent' }, onClick: () => addFlow(ctx), chevron: false, class: 'calendar-add-row' }),
      ], { lead: true, label: ctx.t('calendar.list.title') }),
    }));
  }
  out.push(group({
    title: ctx.t('calendar.settings.title'),
    footer: ctx.t('calendar.settings.timezoneHint'),
    children: list([row({
      title: ctx.t('calendar.settings.timezone'), value: settings?.timezone ?? '', icon: { name: 'globe', tone: 'gray' },
      onClick: () => timeZoneSheet(ctx, settings?.timezone ?? ''), attrs: { id: 'calendar-timezone' },
    })], { lead: true }),
  }));
  return out;
}

/** Sheet: the calendars' time zone (events without a zone, day boundaries of the cache). */
async function timeZoneSheet(ctx, current) {
  const zones = typeof Intl.supportedValuesOf === 'function' ? Intl.supportedValuesOf('timeZone') : [];
  const listId = uid('calendar-zones');
  const zone = field({
    name: 'timezone', label: ctx.t('calendar.settings.timezone'), value: current, required: true, hint: ctx.t('calendar.settings.timezoneHint'),
    attrs: { maxlength: 64, autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', list: zones.length ? listId : undefined },
    validate: (v) => (v.trim() && !isTimeZone(v.trim()) ? ctx.t('calendar.settings.timezoneInvalid') : null),
  });
  const saved = await openSheet({
    title: ctx.t('calendar.settings.timezoneTitle'),
    class: 'calendar-sheet',
    content: [zone, zones.length ? h('datalist', { id: listId }, zones.map((z) => h('option', { value: z }))) : null],
    onSubmit: async () => {
      const r = await ctx.api.request('PUT', `${API}/settings`, { body: { timezone: zone.control.value.trim() } });
      return r ?? true;
    },
  });
  if (!saved) return;
  toast(ctx.t('calendar.settings.saved'), { kind: 'success' });
  ctx.current()?.rerender();
}

// ------------------------------------------------------------------ shared form parts (add sheet and detail)

/** Owner choice: "Haushalt" + every person, each with the marker the Kindle draws. Radios named ownerPersonId. */
function ownerPicker(ctx, persons, value) {
  const legendId = uid('calendar-owner');
  const name = 'ownerPersonId';
  const option = (id, person, inactive) => {
    const inputId = uid('calendar-owner-opt');
    return h('div', { class: 'calendar-choice' },
      h('input', { type: 'radio', class: 'visually-hidden calendar-choice-input', id: inputId, name, value: id, checked: String(value ?? '') === id }),
      h('label', { for: inputId, class: 'calendar-choice-label' },
        h('span', { class: 'calendar-radio', 'aria-hidden': 'true' }),
        personMarker(person),
        h('span', { class: 'calendar-choice-text', text: person ? person.name : ctx.t('calendar.owner.shared') }),
        inactive ? h('span', { class: 'ui-badge', text: ctx.t('calendar.owner.inactive') }) : null));
  };
  const visible = persons.filter((p) => p.active !== false || String(p.id) === String(value ?? ''));
  // an owner that is not in the list (persons could not be loaded): keep it selectable, so a save never moves the
  // calendar to the household by accident
  const unknown = value && !persons.some((p) => String(p.id) === String(value))
    ? option(String(value), { name: ctx.t('calendar.owner.unknown'), shortLabel: '?', marker: { tone: 8, style: 'outline' } }, false) : null;
  return h('fieldset', { class: 'calendar-owner', 'aria-labelledby': legendId },
    h('legend', { id: legendId, class: 'ui-label', text: ctx.t('calendar.owner.label') }),
    option('', null, false),
    visible.map((p) => option(String(p.id), p, p.active === false)),
    unknown,
    h('p', { class: 'ui-hint', text: ctx.t('calendar.owner.hint') }));
}

/** Gray tone choice: "Automatisch" + the 16 grays of the Kindle. Radios named grayTone ('' = automatic). */
function tonePicker(ctx, sub) {
  const legendId = uid('calendar-tone');
  const auto = effectiveTone(null, sub.color);
  const current = sub.grayTone === null || sub.grayTone === undefined ? '' : String(sub.grayTone);
  const opt = (value, content, cls, label) => {
    const id = uid('calendar-tone-opt');
    return h('span', { class: ['calendar-tone-opt', cls] },
      h('input', { type: 'radio', class: 'visually-hidden calendar-tone-input', id, name: 'grayTone', value, checked: current === value }),
      h('label', { for: id, class: 'calendar-tone', title: label }, content, cls === 'is-auto' ? null : h('span', { class: 'visually-hidden', text: label })));
  };
  const autoLabel = ctx.t('calendar.tone.auto', { tone: auto });
  return h('fieldset', { class: 'calendar-tones', 'aria-labelledby': legendId },
    h('legend', { id: legendId, class: 'ui-label', text: ctx.t('calendar.tone.label') }),
    h('div', { class: 'calendar-tone-grid' },
      opt('', [swatch(auto, 'calendar-tone-chip'), h('span', { class: 'calendar-tone-auto-text', text: autoLabel })], 'is-auto', autoLabel),
      Array.from({ length: 16 }, (_, tone) => opt(String(tone), [swatch(tone, 'calendar-tone-chip'), icon('check-lg', { class: 'calendar-tone-check' })], null,
        ctx.t(tone === 0 ? 'calendar.tone.black' : tone === 15 ? 'calendar.tone.white' : 'calendar.tone.n', { tone })))),
    h('p', { class: 'ui-hint', text: sub.color ? ctx.t('calendar.tone.hintColor', { color: sub.color, tone: auto }) : ctx.t('calendar.tone.hint') }));
}

/**
 * The source part of a subscription: kind, address, "Anmeldung (optional)" (collapsed unless a user is stored),
 * the http:// credential warning and "Verbindung testen" with its result inline.
 * @param {object} ctx
 * @param {HTMLFormElement} form the form the fields live in (read for the test)
 * @param {object|null} sub existing subscription (null = new)
 */
function sourceFields(ctx, form, sub) {
  const s = sub ?? { kind: 'ics', url: '', username: null, hasPassword: false };
  const kind = segmented({
    name: 'kind', label: ctx.t('calendar.kind.label'), showLabel: true, value: s.kind,
    options: [{ value: 'ics', label: ctx.t('calendar.kind.ics') }, { value: 'caldav', label: ctx.t('calendar.kind.caldav') }],
    onChange: () => updateKind(),
  });
  const url = field({
    name: 'url', label: ctx.t('calendar.url.label'), type: 'url', value: s.url ?? '', required: true, hint: ' ',
    attrs: { maxlength: LIMITS.url, autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', inputmode: 'url', placeholder: 'https://…' },
    // the server refuses user:password@ in the address (SubscriptionInput.url); say why before sending
    validate: (v) => (urlHasCredentials(v) ? ctx.t('calendar.error.urlCredentials') : null),
  });
  const urlHint = url.querySelector('.ui-hint');
  const username = field({
    name: 'username', label: ctx.t('calendar.auth.username'), value: s.username ?? '',
    attrs: { maxlength: LIMITS.username, autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false' },
    validate: (v) => (v.includes(':') ? ctx.t('calendar.auth.usernameColon') : null),
  });
  const password = field({
    name: 'password', label: ctx.t('calendar.auth.password'), type: 'password',
    hint: s.hasPassword ? ctx.t('calendar.auth.passwordKept') : ctx.t('calendar.auth.passwordHint'),
    attrs: { maxlength: LIMITS.password, autocomplete: 'new-password', autocapitalize: 'off', spellcheck: 'false',
      placeholder: s.hasPassword ? ctx.t('calendar.auth.passwordStored') : undefined },
    // the server's origin rule (SubscriptionService.update): a stored password is never sent to another server, so a
    // URL on another server needs it typed again. Checked here so the reason is shown before saving; the collapsed
    // "Anmeldung" opens so the field can take the focus.
    validate: (v) => {
      if (!sub || !needsPasswordAgain(s, { ...values(), password: v })) return null;
      auth.open = true;
      return ctx.t('calendar.error.passwordAgain');
    },
  });
  // always present (hidden while nothing is stored), so it appears as soon as a first password was saved
  const clear = sub ? checkbox({ name: 'clearPassword', label: ctx.t('calendar.auth.clear') }) : null;
  if (clear) clear.hidden = !s.hasPassword;
  const insecure = h('p', { class: 'calendar-insecure', role: 'alert', hidden: true },
    icon('exclamation-triangle-fill'), h('span', { text: ctx.t('calendar.auth.insecure') }));
  const authSummaryText = h('span', { class: 'calendar-auth-sub' });
  const auth = h('details', { class: 'calendar-auth', open: Boolean(s.username) },
    h('summary', {}, icon('key'), h('span', { class: 'calendar-auth-title' },
      h('span', { text: ctx.t('calendar.auth.title') }), authSummaryText), icon('chevron-down', { class: 'calendar-auth-chev' })),
    h('div', { class: 'calendar-auth-body' }, username, password, clear, h('p', { class: 'ui-hint', text: ctx.t('calendar.auth.encrypted') })));

  const result = h('div', { class: 'calendar-test-result', role: 'status', 'aria-live': 'polite' });
  const testBtn = button({ label: ctx.t('calendar.test.button'), icon: 'plug', kind: 'secondary', class: 'calendar-test-btn', attrs: { 'data-test': '' } });
  testBtn.addEventListener('click', () => runTest());

  function values() {
    return readForm(form);
  }

  function updateKind() {
    const k = values().kind;
    urlHint.textContent = ctx.t(k === 'caldav' ? 'calendar.url.hintCaldav' : 'calendar.url.hintIcs');
  }

  function updateAuth() {
    const v = values();
    const stored = Boolean(s.hasPassword) && v.clearPassword !== 'true';
    insecure.hidden = !insecureBasicAuth(v.url, v.username, Boolean(v.password) || stored);
    const user = String(v.username ?? '').trim();
    authSummaryText.textContent = user
      ? ctx.t(v.password || stored ? 'calendar.auth.summaryUserPw' : 'calendar.auth.summaryUser', { user })
      : ctx.t('calendar.auth.summaryNone');
  }

  async function runTest() {
    const v = values();
    result.replaceChildren(h('p', { class: 'calendar-test-busy' }, icon('hourglass-split'), h('span', { text: ctx.t('calendar.test.running') })));
    try {
      const r = await busy(testBtn, () => ctx.api.request('POST', `${API}/test`, { body: testBody(v, sub) }));
      if (!form.isConnected) return;
      showTestResult(ctx, result, testOutcome(r, v.kind), () => {
        const ics = form.querySelector('input[name="kind"][value="ics"]');
        if (ics) {
          ics.checked = true;
          ics.dispatchEvent(new Event('change', { bubbles: true }));
          updateKind();
          result.replaceChildren(h('p', { class: 'calendar-test-busy' }, icon('info-circle'), h('span', { text: ctx.t('calendar.test.switched') })));
          ics.focus();
        }
      });
    } catch (err) {
      if (err?.name === 'AbortError' || !form.isConnected) return;
      if (err?.kind === 'validation') {
        showServerErrors(ctx, form, err);
        result.replaceChildren();
        return;
      }
      if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') {
        result.replaceChildren();
        return;
      }
      result.replaceChildren(errorState({ error: err }));
    }
  }

  form.addEventListener('input', updateAuth);
  form.addEventListener('change', updateAuth);
  form.addEventListener('ui-reset', () => {
    updateKind();
    updateAuth();
  });

  const nodes = [
    kind,
    url,
    help(ctx.t('calendar.url.help')),
    auth,
    insecure,
    h('div', { class: 'calendar-test' }, testBtn, result),
  ];
  return {
    nodes,
    /** Call once the nodes are in the form. */
    init() {
      updateKind();
      updateAuth();
    },
    /** After a save: the stored password state may have changed. */
    setStored(hasPassword) {
      s.hasPassword = hasPassword;
      if (clear) {
        clear.control.checked = false;
        clear.hidden = !hasPassword;
      }
      password.control.placeholder = hasPassword ? ctx.t('calendar.auth.passwordStored') : '';
      const hint = password.querySelector('.ui-hint');
      if (hint) hint.textContent = hasPassword ? ctx.t('calendar.auth.passwordKept') : ctx.t('calendar.auth.passwordHint');
      updateAuth();
    },
  };
}

/** Renders the interpreted connection test into `box`. */
function showTestResult(ctx, box, outcome, onUseIcs) {
  if (outcome.ok) {
    box.replaceChildren(h('div', { class: 'calendar-test-ok' },
      icon('check-circle-fill'),
      h('div', {},
        h('p', { class: 'calendar-test-title', text: ctx.tn(outcome.textKey, outcome.params.count) }),
        outcome.hintKey ? h('p', { class: 'calendar-test-hint', text: ctx.tn('calendar.problems', outcome.params.problems) }) : null)));
    return;
  }
  const status = outcome.params.status;
  box.replaceChildren(h('div', { class: 'calendar-test-fail' },
    icon('exclamation-triangle-fill'),
    h('div', {},
      h('p', { class: 'calendar-test-title', text: status ? ctx.t('calendar.test.failedStatus', { text: ctx.t(outcome.textKey), status }) : ctx.t(outcome.textKey) }),
      outcome.hintKey ? h('p', { class: 'calendar-test-hint', text: ctx.t(outcome.hintKey, { status }) }) : null,
      outcome.suggestIcs ? button({ label: ctx.t('calendar.test.useIcs'), kind: 'secondary', small: true, icon: 'arrow-left-right', onClick: onUseIcs, attrs: { 'data-use-ics': '' } }) : null,
      outcome.detail ? h('p', { class: 'calendar-detail ui-mono', text: outcome.detail }) : null)));
}

// ------------------------------------------------------------------ add flow (sheet)

/** "Kalender hinzufügen": a sheet with the source (test included), the name and the owner; the rest on the detail page. */
async function addFlow(ctx) {
  let persons = [];
  try {
    persons = await loadPersons(ctx);
  } catch {
    return;
  }
  if (!ctx.current()) return;
  let source = null;
  const created = await openSheet({
    title: ctx.t('calendar.add'),
    class: 'calendar-sheet',
    size: 'wide',
    submitLabel: ctx.t('calendar.addSubmit'),
    content: (form) => {
      source = sourceFields(ctx, form, null);
      const name = field({ name: 'name', label: ctx.t('calendar.name.label'), required: true, hint: ctx.t('calendar.name.hint'),
        attrs: { maxlength: LIMITS.name, autocomplete: 'off' } });
      return [
        h('div', { class: 'calendar-step' }, h('h3', { class: 'calendar-step-title', text: ctx.t('calendar.section.source') }), ...source.nodes),
        h('div', { class: 'calendar-step' }, h('h3', { class: 'calendar-step-title', text: ctx.t('calendar.section.general') }), name, ownerPicker(ctx, persons, '')),
      ];
    },
    onOpen: () => source?.init(),
    onSubmit: async (form) => {
      const v = readForm(form);
      try {
        return await ctx.api.request('POST', `${API}/subscriptions`, { body: subscriptionBody({ ...v, enabled: 'true' }, { create: true }) });
      } catch (err) {
        if (err?.kind !== 'validation') throw err;
        showServerErrors(ctx, form, err);
        return false; // the sheet stays open with the reasons under the fields
      }
    },
  });
  if (!created || !created.id) return;
  toast(ctx.t('calendar.added', { name: created.name }), { kind: 'success' });
  const live = ctx.current();
  if (live) live.go(live.href('calendar', created.id));
}

// ------------------------------------------------------------------ detail

async function detailPage(ctx) {
  const body = ctx.page({ title: ctx.t('calendar.detail.title') });
  const id = ctx.params.id;
  let data;
  body.replaceChildren(h('div', { class: 'ui-skeleton', 'aria-busy': 'true' }, h('span', { class: 'visually-hidden', text: ctx.t('common.loading') })));
  try {
    data = await Promise.all([ctx.api.request('GET', `${API}/subscriptions/${encodeURIComponent(id)}`, { signal: ctx.signal }), loadPersons(ctx)]);
  } catch (err) {
    if (ctx.signal.aborted || err?.name === 'AbortError') return;
    if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') return;
    if (err?.kind === 'not_found') {
      ctx.setTitle(ctx.t('calendar.detail.title'));
      body.replaceChildren(emptyState({ icon: 'calendar3', title: ctx.t('calendar.notFound.title'), text: ctx.t('calendar.notFound.text'),
        action: { label: ctx.t('calendar.notFound.back'), href: ctx.href('calendar') } }));
      return;
    }
    body.replaceChildren(errorState({ error: err, onRetry: () => ctx.rerender() }));
    return;
  }
  if (ctx.signal.aborted) return;
  const [sub, persons] = data;
  renderDetail(ctx, body, sub, persons);
}

function renderDetail(ctx, body, sub, persons) {
  ctx.setTitle(sub.name);
  const statusSlot = h('div', { class: 'calendar-status-slot' });
  const form = h('form', { class: 'calendar-form', novalidate: true, 'aria-label': ctx.t('calendar.detail.form') });
  const source = sourceFields(ctx, form, sub);
  const name = field({ name: 'name', label: ctx.t('calendar.name.label'), value: sub.name, required: true, attrs: { maxlength: LIMITS.name, autocomplete: 'off' } });
  const enabled = checkbox({ name: 'enabled', label: ctx.t('calendar.enabled.label'), checked: sub.enabled !== false, switch: true, hint: ctx.t('calendar.enabled.hint') });
  const refresh = field({
    name: 'refreshMinutes', label: ctx.t('calendar.refreshMinutes.label'), type: 'number', value: sub.refreshMinutes ?? LIMITS.refreshDefault, required: true,
    hint: ctx.t('calendar.refreshMinutes.hint', { min: LIMITS.refreshMin, max: LIMITS.refreshMax }),
    attrs: { min: LIMITS.refreshMin, max: LIMITS.refreshMax, step: 1, inputmode: 'numeric' },
  });
  const tones = tonePicker(ctx, sub);

  form.append(h('div', { class: 'ui-grid-2 calendar-cols' },
    h('div', { class: 'calendar-col' },
      group({ title: ctx.t('calendar.section.general'), children: h('div', { class: 'ui-fields' }, name, ownerPicker(ctx, persons, sub.ownerPersonId ?? ''), enabled) }),
      group({ title: ctx.t('calendar.section.source'), children: h('div', { class: 'ui-fields' }, ...source.nodes) })),
    h('div', { class: 'calendar-col' },
      group({ title: ctx.t('calendar.section.display'), children: h('div', { class: 'ui-fields' }, tones) }),
      group({ title: ctx.t('calendar.section.fetch'), children: h('div', { class: 'ui-fields' }, refresh) }))));

  const bar = saveBar({
    form,
    ctx,
    onSave: async () => {
      const v = readForm(form);
      let updated;
      try {
        updated = await ctx.api.request('PUT', `${API}/subscriptions/${encodeURIComponent(sub.id)}`, { body: subscriptionBody(v) });
      } catch (err) {
        if (err?.kind !== 'validation') throw err;
        showServerErrors(ctx, form, err);
        return false; // stays dirty, the reasons are under the fields
      }
      Object.assign(sub, updated);
      // the password is stored (or removed) now: clear the typed one and the "remove" box before the bar takes the clean state
      const pw = form.querySelector('input[name="password"]');
      if (pw) pw.value = '';
      source.setStored(Boolean(updated.hasPassword));
      ctx.setTitle(updated.name);
      renderStatus();
      return true;
    },
  });

  const eventsSlot = h('div', { class: 'calendar-events-slot' });

  function renderStatus({ focusRefresh = false } = {}) {
    statusSlot.replaceChildren(statusCard(ctx, sub, (updated) => {
      Object.assign(sub, updated);
      // the card (with the button the user just pressed) is replaced: keep the focus on the new button (WCAG 2.4.3)
      renderStatus({ focusRefresh: true });
      loadEvents();
    }));
    if (focusRefresh) statusSlot.querySelector('#calendar-refresh')?.focus({ preventScroll: true });
  }

  function loadEvents() {
    loadInto(eventsSlot, () => ctx.api.request('GET', `${API}/events`, { query: { from: ctx.fmt.today(), days: 14, subscriptions: sub.id }, signal: ctx.signal }),
      (r) => eventsSlot.append(eventsGroup(ctx, nextEvents(r?.events ?? [], 5))), { signal: ctx.signal, rows: 2 });
  }

  body.replaceChildren(
    statusSlot,
    form,
    eventsSlot,
    dangerZone({ actions: [{
      label: ctx.t('calendar.delete.label'), description: ctx.t('calendar.delete.description'),
      confirm: { title: ctx.t('calendar.delete.title', { name: sub.name }), message: ctx.t('calendar.delete.message', { name: sub.name }), confirmLabel: ctx.t('calendar.delete.confirm') },
      run: async () => {
        await ctx.api.request('DELETE', `${API}/subscriptions/${encodeURIComponent(sub.id)}`);
        bar.reset();
        toast(ctx.t('calendar.deleted', { name: sub.name }), { kind: 'success' });
        await ctx.go(ctx.href('calendar'));
      },
    }] }),
  );
  // errors clear while typing (as in the sheets), e.g. "enter the password again" once it is typed
  wireValidation(form);
  source.init();
  renderStatus();
  loadEvents();
  bar.reset();
}

/** Fetch status of one subscription with "Jetzt abrufen" (amber when the last fetch failed). */
function statusCard(ctx, sub, onUpdated) {
  const state = subscriptionState(sub);
  const st = sub.status ?? {};
  const facts = [];
  const fact = (label, value) => facts.push(h('div', { class: 'calendar-fact' }, h('dt', { text: label }), h('dd', { text: value })));
  if (st.lastSuccess) fact(ctx.t('calendar.status.lastSuccess'), ctx.fmt.dateTime(st.lastSuccess));
  else fact(ctx.t('calendar.status.lastSuccess'), ctx.t('calendar.status.never'));
  if (st.lastAttempt && st.lastAttempt !== st.lastSuccess) fact(ctx.t('calendar.status.lastAttempt'), ctx.fmt.dateTime(st.lastAttempt));
  fact(ctx.t('calendar.status.events'), ctx.fmt.number(Number(st.eventCount) || 0));
  if (Number(st.problemCount) > 0) fact(ctx.t('calendar.status.problems'), ctx.fmt.number(Number(st.problemCount)));
  fact(ctx.t('calendar.status.interval'), ctx.t('calendar.status.every', { minutes: sub.refreshMinutes }));

  const failure = state === 'failing' ? h('div', { class: 'calendar-failure' },
    h('p', { class: 'calendar-failure-title', text: ctx.t('calendar.status.failedAt', { time: ctx.fmt.dateTime(st.lastFailure ?? st.lastAttempt), error: failureText(st, ctx.lang, ctx.t) }) }),
    failureKey(st.lastErrorCode) && st.lastErrorCode !== 'INTERNAL' && st.lastErrorCode !== 'INTERRUPTED'
      ? h('p', { class: 'calendar-failure-hint', text: ctx.t(`calendar.hint.${st.lastErrorCode}`, { status: '' }) }) : null,
    st.consecutiveFailures > 1 ? h('p', { class: 'calendar-failure-hint', text: ctx.tn('calendar.status.failures', Number(st.consecutiveFailures)) }) : null,
    st.lastError ? h('p', { class: 'calendar-detail ui-mono', text: st.lastError }) : null) : null;

  const problems = Array.isArray(st.problems) && st.problems.length && state !== 'failing'
    ? h('details', { class: 'calendar-problems' }, h('summary', {}, icon('info-circle'), h('span', { text: ctx.tn('calendar.problems', st.problems.length) })),
      h('ul', {}, st.problems.slice(0, 10).map((p) => h('li', { class: 'ui-mono', text: p }))))
    : null;

  const refreshBtn = sub.enabled === false ? null : button({ label: ctx.t('calendar.refresh.button'), icon: 'arrow-clockwise', kind: 'secondary', attrs: { id: 'calendar-refresh' } });
  refreshBtn?.addEventListener('click', async () => {
    try {
      const r = await busy(refreshBtn, () => ctx.api.request('POST', `${API}/subscriptions/${encodeURIComponent(sub.id)}/refresh`));
      toast(ctx.t(refreshKey(r?.result)), { kind: refreshKind(r?.result) });
      if (r?.subscription && ctx.current()) onUpdated(r.subscription);
    } catch (err) {
      ctx.handleError(err);
    }
  });

  return card({
    title: ctx.t('calendar.status.title'), warn: state === 'failing', class: 'calendar-status',
    children: [
      h('div', { class: 'calendar-status-head' }, stateChip(ctx, state), h('span', { class: 'calendar-status-kind', text: kindLabel(ctx, sub.kind) })),
      failure,
      h('dl', { class: 'calendar-facts' }, facts),
      problems,
      sub.enabled === false
        ? h('p', { class: 'ui-hint calendar-status-off', text: ctx.t('calendar.status.disabledHint') })
        : h('div', { class: 'calendar-status-actions' }, refreshBtn, h('span', { class: 'ui-hint', text: ctx.t('calendar.refresh.hint') })),
    ],
  });
}

function eventsGroup(ctx, events) {
  if (!events.length) {
    return group({ title: ctx.t('calendar.events.title'), children: h('p', { class: 'calendar-events-empty', text: ctx.t('calendar.events.none') }) });
  }
  return group({
    title: ctx.t('calendar.events.title'),
    footer: ctx.t('calendar.events.footer'),
    children: list(events.map((e) => row({
      title: e.title || ctx.t('calendar.events.untitled'),
      sub: e.allDay ? `${ctx.fmt.date(e.start, 'dayShort')} · ${ctx.t('calendar.events.allDay')}` : ctx.fmt.dateTime(e.start),
      value: e.location || null,
    }))),
  });
}

export const routes = {
  '': listPage,
  ':id': detailPage,
};
