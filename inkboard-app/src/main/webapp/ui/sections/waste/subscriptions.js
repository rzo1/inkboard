// Tab "Abo" and the subscription page of the section "Müllabfuhr": the ICS subscriptions of the municipal waste
// calendar. List rows: name, state chip, last fetch / last error, next refresh. Detail: status with "Jetzt abrufen",
// name, ICS address (stored encrypted on the server), interval, active; sign-in collapsed; "Verbindung testen" with
// the first 5 recognized pickups; delete. A password is never shown, only "stored".
import {
  h, icon, button, busy, group, list, row, field, checkbox, emptyState, loadInto, saveBar, dangerZone, toast,
  formAlert,
} from '../../components/index.js';
import {
  API, errorLabel, insecureBasicAuth, intervalChoices, samplePickups, subscriptionBody, subscriptionState, testBody,
  typeLabel, urlProblem,
} from './model.js';
import { itemList, typeTile } from './parts.js';

const enc = encodeURIComponent;
/** While a subscription waits for its first fetch the list asks again this often (the server fetches in seconds). */
export const PENDING_POLL_MS = 5000;
const PENDING_POLL_MAX = 12;

const STATE = {
  ok: { tone: 'ok', icon: 'check-circle-fill' },
  failing: { tone: 'danger', icon: 'exclamation-triangle-fill' },
  pending: { tone: 'muted', icon: 'hourglass-split' },
  off: { tone: 'muted', icon: 'eye-slash' },
};

/** State chip: icon plus text, never colour alone. */
export function stateChip(ctx, sub) {
  const state = subscriptionState(sub);
  const s = STATE[state];
  return h('span', { class: ['ui-chip', `is-${s.tone}`, 'waste-state'] }, icon(s.icon), h('span', { text: ctx.t(`waste.sub.state.${state}`) }));
}

/** "Zuletzt Fr., 18.12., 17:05 · 102 Abholungen" / "Fehler seit …: Server antwortet nicht" / "Noch nicht abgerufen". */
export function statusLine(ctx, sub) {
  const s = sub.status ?? {};
  const parts = [];
  const state = subscriptionState(sub);
  if (state === 'failing') {
    parts.push(ctx.t('waste.sub.failingSince', { time: ctx.fmt.dateTime(s.lastFailure ?? s.lastAttempt), error: errorLabel(s, ctx.lang) }));
  } else if (s.lastSuccess) {
    parts.push(ctx.t('waste.sub.last', { time: ctx.fmt.dateTime(s.lastSuccess) }), ctx.tn('waste.sub.pickups', s.pickupCount ?? 0));
  } else {
    parts.push(ctx.t('waste.sub.never'));
  }
  return parts.join(' · ');
}

/** "Nächster Abruf in 9 Std." / "Nächster Abruf in Kürze" / "Nicht abgerufen (inaktiv)". */
export function nextLine(ctx, sub) {
  if (!sub.enabled) return ctx.t('waste.sub.nextOff');
  if (!sub.nextRefresh || new Date(sub.nextRefresh).getTime() <= ctx.now().getTime()) return ctx.t('waste.sub.nextSoon');
  return ctx.t('waste.sub.next', { when: ctx.fmt.relative(sub.nextRefresh), time: ctx.fmt.dateTime(sub.nextRefresh) });
}

/** Toast text of POST …/refresh. */
function refreshMessage(ctx, result) {
  const sub = result?.subscription;
  switch (result?.result) {
    case 'updated': return { kind: 'success', text: ctx.tn('waste.refresh.updated', sub?.status?.pickupCount ?? 0) };
    case 'unchanged': return { kind: 'success', text: ctx.t('waste.refresh.unchanged') };
    case 'busy': return { kind: 'info', text: ctx.t('waste.refresh.busy') };
    case 'skipped': return { kind: 'info', text: ctx.t('waste.refresh.skipped') };
    default: return { kind: 'error', text: ctx.t('waste.refresh.failed', { error: errorLabel(sub?.status, ctx.lang) || '?' }) };
  }
}

// ------------------------------------------------------------------ the tab

export async function renderSubscriptions(ctx, panel) {
  let polls = 0;
  let timer = null;
  ctx.onCleanup(() => clearTimeout(timer));

  const load = () => ctx.api.request('GET', `${API}/subscriptions`, { signal: ctx.signal });

  function draw(subs) {
    clearTimeout(timer);
    if (!subs.length) {
      panel.replaceChildren(emptyState({
        icon: 'calendar-plus', title: ctx.t('waste.subs.empty.title'), text: ctx.t('waste.subs.empty.text'),
        action: { label: ctx.t('waste.subs.add'), href: ctx.href('waste', 'subscriptions', 'new'), icon: 'plus-lg' },
      }));
      return;
    }
    const rows = subs.map((sub) => h('a', { class: 'ui-row waste-sub-row', href: ctx.href('waste', 'subscriptions', sub.id), dataset: { id: sub.id } },
      h('span', { class: ['ui-lead', subscriptionState(sub) === 'failing' ? 'is-red' : 'is-green'], 'aria-hidden': 'true' }, icon('calendar-check')),
      h('span', { class: 'ui-row-main' },
        h('span', { class: 'ui-row-title', text: sub.name }),
        h('span', { class: 'ui-row-sub', text: statusLine(ctx, sub) }),
        h('span', { class: 'ui-row-sub', text: nextLine(ctx, sub) }),
        h('span', { class: 'waste-sub-chip' }, stateChip(ctx, sub))),
      icon('chevron-right', { class: 'ui-chev' })));
    const enabled = subs.filter((s) => s.enabled);
    const refreshAll = enabled.length
      ? button({ label: ctx.t(enabled.length > 1 ? 'waste.subs.refreshAll' : 'waste.subs.refreshOne'), icon: 'arrow-clockwise', kind: 'secondary', block: true, attrs: { id: 'waste-refresh-all' },
        onClick: (e) => busy(e.currentTarget, async () => {
          let last = null;
          for (const sub of enabled) {
            try {
              last = await ctx.api.request('POST', `${API}/subscriptions/${enc(sub.id)}/refresh`);
            } catch (err) {
              ctx.handleError(err);
            }
          }
          if (ctx.signal.aborted) return;
          if (enabled.length === 1 && last) {
            const m = refreshMessage(ctx, last);
            toast(m.text, { kind: m.kind });
          } else toast(ctx.t('waste.subs.refreshedAll'), { kind: 'success' });
          await reload();
        }) })
      : null;
    panel.replaceChildren(...[
      group({ title: ctx.t('waste.subs.title'), footer: ctx.t('waste.subs.foot'), children: itemList(rows) }),
      refreshAll].filter(Boolean));
    // a new subscription is fetched by the server within seconds: show its first result without a manual reload
    if (subs.some((s) => subscriptionState(s) === 'pending') && polls < PENDING_POLL_MAX) {
      timer = setTimeout(() => {
        polls += 1;
        reload();
      }, PENDING_POLL_MS);
    }
  }

  async function reload() {
    try {
      const subs = await load();
      if (!ctx.signal.aborted) draw(subs ?? []);
    } catch (err) {
      if (err?.name !== 'AbortError') ctx.handleError(err);
    }
  }

  await loadInto(panel, load, (subs) => draw(subs ?? []), { signal: ctx.signal, rows: 3 });
}

// ------------------------------------------------------------------ one subscription

/** The status of a saved subscription: state, last success, pickups, next refresh, last error, hints. */
function statusGroup(ctx, sub, onRefresh) {
  const s = sub.status ?? {};
  const rows = [
    row({ title: ctx.t('waste.sub.stateLabel'), trailing: stateChip(ctx, sub) }),
    row({ title: ctx.t('waste.sub.lastSuccess'), value: s.lastSuccess ? ctx.fmt.dateTime(s.lastSuccess) : ctx.t('waste.sub.neverShort') }),
    row({ title: ctx.t('waste.sub.pickupsLabel'), value: ctx.fmt.number(s.pickupCount ?? 0),
      sub: s.problemCount && !(s.problems ?? []).length ? ctx.tn('waste.sub.problems', s.problemCount) : null }),
    row({ title: ctx.t('waste.sub.nextLabel'), value: nextLine(ctx, sub) }),
  ];
  if (s.failing || s.lastErrorCode) {
    rows.push(row({
      title: ctx.t('waste.sub.lastError', { time: ctx.fmt.dateTime(s.lastFailure ?? s.lastAttempt) }),
      sub: [errorLabel(s, ctx.lang), s.lastError].filter(Boolean).join(' – '),
      class: 'waste-error-row',
    }));
  }
  const problems = (s.problems ?? []).length
    ? h('details', { class: 'ui-help waste-problems' },
      h('summary', {}, icon('info-circle'), h('span', { text: ctx.tn('waste.sub.problems', s.problems.length) })),
      h('ul', {}, s.problems.map((p) => h('li', { text: p }))))
    : null;
  return group({
    title: ctx.t('waste.sub.statusTitle'), class: 'waste-status',
    children: [list(rows), problems,
      sub.enabled ? button({ label: ctx.t('waste.sub.refresh'), icon: 'arrow-clockwise', kind: 'secondary', block: true, attrs: { id: 'waste-refresh' }, onClick: onRefresh, class: 'waste-gap' }) : null],
  });
}

/** Renders the result of POST /test into `out`. */
export function renderTest(ctx, out, result, types) {
  if (!result.ok) {
    const code = (result.codeText ? (result.codeText[ctx.lang] || result.codeText.de) : null) || result.code;
    out.replaceChildren(h('div', { class: 'waste-test-fail' },
      icon('exclamation-triangle-fill'),
      h('div', {},
        h('p', { class: 'waste-test-title', text: ctx.t('waste.test.failed', { error: code }) }),
        result.httpStatus ? h('p', { text: ctx.t('waste.test.http', { status: result.httpStatus }) }) : null,
        result.message ? h('p', { class: 'waste-mono', text: result.message }) : null)));
    return;
  }
  const sample = samplePickups(result, 5);
  out.replaceChildren(...[
    h('p', { class: 'waste-test-ok' }, icon('check-circle-fill'), h('span', { text: ctx.tn('waste.test.ok', result.pickupCount ?? 0) })),
    sample.length
      ? itemList(sample.map((p) => h('div', { class: 'ui-row is-static' },
        typeTile(p.types?.[0] ?? 'other'),
        h('span', { class: 'ui-row-main' },
          h('span', { class: 'ui-row-title', text: (p.types ?? []).filter((t) => t !== 'other').map((t) => typeLabel(types, t, ctx.lang)).join(' + ') || p.summary }),
          h('span', { class: 'ui-row-sub', text: `${ctx.fmt.date(p.date, 'dayShort')} · „${p.summary}“` })))), { label: ctx.t('waste.test.sampleLabel') })
      : h('p', { text: ctx.t('waste.test.none') }),
    result.problemCount ? h('p', { class: 'waste-muted', text: ctx.tn('waste.sub.problems', result.problemCount) }) : null,
  ].filter(Boolean));
}

/**
 * The page of one subscription (`id` null: a new one).
 */
export async function renderSubscription(ctx, id) {
  const listHref = `${ctx.href('waste')}?tab=subscriptions`;
  const back = { href: listHref, label: ctx.t(ctx.section.titleKey) };
  const body = ctx.page({ title: id ? ctx.t('waste.sub.title') : ctx.t('waste.sub.new'), back });
  body.classList.add('waste-page', 'waste-detail');
  const content = h('div');
  body.append(content);
  await loadInto(content, () => Promise.all([
    id ? ctx.api.request('GET', `${API}/subscriptions/${enc(id)}`, { signal: ctx.signal }) : null,
    ctx.api.request('GET', `${API}/types`, { signal: ctx.signal }).catch(() => []),
  ]), ([sub, types]) => {
    if (sub) ctx.setTitle(sub.name);
    drawDetail(ctx, content, sub, types ?? [], listHref);
  }, { signal: ctx.signal, rows: 6 });
}

function drawDetail(ctx, content, initial, types, listHref) {
  let sub = initial;
  const isNew = !sub;
  const form = h('form', { class: 'waste-sub-form', novalidate: true });

  const name = field({ name: 'name', label: ctx.t('waste.sub.name'), required: true, value: sub?.name ?? '', attrs: { maxlength: 100, autocomplete: 'off' } });
  const url = field({
    name: 'url', label: ctx.t('waste.sub.url'), type: 'url', required: true, value: sub?.url ?? '', hint: ctx.t('waste.sub.urlHint'),
    attrs: { maxlength: 2048, inputmode: 'url', autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', placeholder: 'https://…' },
    validate: (v) => (urlProblem(v) === 'scheme' ? ctx.t('waste.sub.urlInvalid') : null),
  });
  const hours = sub?.refreshHours ?? 24;
  const interval = field({
    name: 'refreshHours', label: ctx.t('waste.sub.interval'), as: 'select', value: String(hours),
    options: intervalChoices(hours).map((n) => ({ value: String(n), label: ctx.tn('waste.sub.every', n) })),
  });
  const enabled = checkbox({ name: 'enabled', label: ctx.t('waste.sub.enabled'), checked: sub ? sub.enabled : true, switch: true, hint: ctx.t('waste.sub.enabledHint') });

  const username = field({ name: 'username', label: ctx.t('waste.sub.username'), value: sub?.username ?? '', attrs: { maxlength: 200, autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false' } });
  const password = field({
    name: 'password', label: ctx.t('waste.sub.password'), type: 'password',
    hint: sub?.hasPassword ? ctx.t('waste.sub.passwordKept') : null,
    attrs: { maxlength: 1000, autocomplete: 'new-password' },
  });
  const clear = sub?.hasPassword ? checkbox({ name: 'clearPassword', label: ctx.t('waste.sub.clearPassword') }) : null;
  const insecure = h('p', { class: 'waste-warn', role: 'status', hidden: true }, icon('exclamation-triangle-fill'), h('span', { text: ctx.t('waste.sub.insecure') }));
  const authSummary = h('span', { class: 'ui-row-sub' });
  const syncAuth = () => {
    const stored = !!(sub?.hasPassword && !clear?.control.checked);
    insecure.hidden = !insecureBasicAuth(url.control.value, username.control.value, password.control.value !== '' || stored);
    const user = username.control.value.trim();
    authSummary.textContent = user
      ? ctx.t(stored || password.control.value ? 'waste.sub.authUserPw' : 'waste.sub.authUser', { user })
      : ctx.t('waste.sub.authNone');
  };
  for (const c of [url.control, username.control, password.control, clear?.control].filter(Boolean)) {
    c.addEventListener('input', syncAuth);
    c.addEventListener('change', syncAuth);
  }
  const auth = h('details', { class: 'waste-auth', open: insecureBasicAuth(sub?.url, sub?.username, sub?.hasPassword) || undefined },
    h('summary', { class: 'ui-row' },
      h('span', { class: ['ui-lead', 'is-gray'], 'aria-hidden': 'true' }, icon('key')),
      h('span', { class: 'ui-row-main' }, h('span', { class: 'ui-row-title', text: ctx.t('waste.sub.auth') }), authSummary),
      icon('chevron-down', { class: 'ui-chev waste-auth-chev' })),
    h('div', { class: 'waste-fields' }, h('p', { class: 'waste-muted', text: ctx.t('waste.sub.authHint') }), username, password, clear, insecure));
  syncAuth();

  const testOut = h('div', { class: 'waste-test-out', 'aria-live': 'polite' });
  const values = () => ({
    name: name.control.value, url: url.control.value, username: username.control.value, password: password.control.value,
    clearPassword: !!clear?.control.checked, refreshHours: interval.control.value, enabled: enabled.control.checked,
  });
  const testBtn = button({ label: ctx.t('waste.test.run'), icon: 'arrow-repeat', kind: 'secondary', block: true, attrs: { id: 'waste-test' },
    onClick: (e) => {
      const problem = urlProblem(url.control.value);
      if (problem) {
        url.control.focus();
        testOut.replaceChildren(h('p', { class: 'waste-test-fail' }, icon('exclamation-triangle-fill'), h('span', { text: ctx.t(problem === 'required' ? 'waste.test.needUrl' : 'waste.sub.urlInvalid') })));
        return;
      }
      testOut.replaceChildren(h('p', { class: 'waste-muted', text: ctx.t('waste.test.running') }));
      return busy(e.currentTarget, async () => {
        try {
          const result = await ctx.api.request('POST', `${API}/test`, { body: testBody(values(), sub) });
          if (!ctx.signal.aborted) renderTest(ctx, testOut, result, types);
        } catch (err) {
          if (ctx.signal.aborted) return;
          testOut.replaceChildren(h('p', { class: 'waste-test-fail' }, icon('exclamation-triangle-fill'), h('span', { text: ctx.t('waste.test.error') })));
          ctx.handleError(err);
        }
      });
    } });

  const statusSlot = h('div');
  const drawStatus = () => {
    if (!sub) return;
    statusSlot.replaceChildren(statusGroup(ctx, sub, (e) => busy(e.currentTarget, async () => {
      try {
        const result = await ctx.api.request('POST', `${API}/subscriptions/${enc(sub.id)}/refresh`);
        if (ctx.signal.aborted) return;
        if (result?.subscription) sub = result.subscription;
        const m = refreshMessage(ctx, result);
        toast(m.text, { kind: m.kind });
        drawStatus();
        statusSlot.querySelector('#waste-refresh')?.focus();
      } catch (err) {
        ctx.handleError(err);
      }
    })));
  };
  drawStatus();

  form.append(
    group({ title: ctx.t('waste.sub.calendar'), children: h('div', { class: 'waste-fields' }, name, url, interval, enabled) }),
    group({ title: ctx.t('waste.sub.authTitle'), children: h('div', { class: 'ui-list waste-auth-wrap' }, auth) }),
  );
  const testGroup = group({ title: ctx.t('waste.test.title'), footer: ctx.t('waste.test.foot'), children: [testBtn, testOut] });
  const danger = sub ? dangerZone({ actions: [{
    label: ctx.t('waste.sub.delete'), description: ctx.t('waste.sub.deleteHint'),
    confirm: { title: ctx.t('waste.sub.deleteTitle', { name: sub.name }), message: ctx.t('waste.sub.deleteMessage'), confirmLabel: ctx.t('waste.sub.delete') },
    run: async () => {
      await ctx.api.request('DELETE', `${API}/subscriptions/${enc(sub.id)}`);
      bar.reset();
      toast(ctx.t('waste.sub.deleted', { name: sub.name }), { kind: 'success' });
      await ctx.back(listHref);
    },
  }] }) : null;
  content.replaceChildren(...[statusSlot, form, testGroup, danger].filter(Boolean));

  const bar = saveBar({
    form, ctx,
    savedMessage: isNew ? ctx.t('waste.sub.created') : undefined,
    onSave: async () => {
      formAlert(form, null);
      const payload = subscriptionBody(values(), isNew);
      const saved = isNew
        ? await ctx.api.request('POST', `${API}/subscriptions`, { body: payload })
        : await ctx.api.request('PUT', `${API}/subscriptions/${enc(sub.id)}`, { body: payload });
      if (isNew) {
        // after the bar took the saved state (no "discard?" question): back to the list, which shows its first fetch
        setTimeout(() => ctx.back(listHref), 0);
        return true;
      }
      ctx.setTitle(saved.name);
      // redraw from the saved state (password field empty again, "remove stored password" only if one is stored),
      // after the bar took it as clean
      setTimeout(() => {
        if (ctx.signal.aborted) return;
        bar.destroy();
        drawDetail(ctx, content, saved, types, listHref);
        content.querySelector('input[name="name"]')?.focus({ preventScroll: true });
      }, 0);
      return true;
    },
  });
  if (isNew) name.control.focus({ preventScroll: true });
}
