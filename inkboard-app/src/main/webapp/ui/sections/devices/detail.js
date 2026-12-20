// Device detail (`#/devices/<id>`, AUDIT S4): Zustand, Seiten & Zeitplan (playlist), Vorschau (server PNG),
// Anzeige (name, rotation, image language, time zone, footer, location moved here from Wetter), Aktualisierung
// (refresh hint, quiet hours, battery estimate), Kindle einrichten, Erweitert (resolution, gray levels) and the
// Gefahrenzone (new access token, delete). One sticky save bar for the settings (PUT /api/admin/targets/{id});
// the playlist saves on its own. Everything the old Geräte and Status pages did for one device is here.

import {
  h, icon, group, field, checkbox, timeField, saveBar, toast, dangerZone, emptyState, errorState, button, busy,
  formAlert, applyServerErrors, row, list,
} from '../../components/index.js';
import { isTimeZone } from '../../core/format.js';
import { readForm } from '../../components/savebar.js';
import {
  FOOTER_CORNERS, ROTATIONS, formValues, localeOptions, locationProblem, refreshLabelParts, refreshOptions, unfitPages,
  updateBody,
} from './model.js';
import { stateCard } from './state.js';
import { playlistSection } from './playlist.js';
import { setupSection } from './setup.js';

const enc = encodeURIComponent;

/** "alle 30 Minuten" / "jede Stunde" … for a refresh hint in seconds. */
export function refreshText(ctx, seconds) {
  const { unit, amount } = refreshLabelParts(seconds);
  return ctx.tn(`devices.refresh.every.${unit}`, amount);
}

/** The battery estimate line of the refresh plan, or null. */
function planText(ctx, plan) {
  if (!plan || typeof plan.wakesPerDay !== 'number' || typeof plan.batteryDays !== 'number') return null;
  const days = Math.round(plan.batteryDays);
  const span = days >= 14 ? ctx.tn('devices.refresh.weeks', Math.floor(days / 7)) : ctx.tn('devices.refresh.days', days);
  return ctx.t('devices.refresh.plan', { wakes: ctx.fmt.number(Math.round(plan.wakesPerDay)), span });
}

let zoneList = null;
/** Time zone suggestions (Intl.supportedValuesOf where the browser has it). */
function zones() {
  zoneList ??= typeof Intl.supportedValuesOf === 'function' ? Intl.supportedValuesOf('timeZone') : ['Europe/Berlin', 'Europe/Vienna', 'Europe/Zurich', 'UTC'];
  return zoneList;
}

async function load(ctx, id) {
  const q = { signal: ctx.signal };
  const [target, pages, playlist, history] = await Promise.all([
    ctx.api.request('GET', `/api/admin/targets/${enc(id)}`, q),
    ctx.api.listPages(id),
    ctx.api.getPlaylist(id),
    ctx.api.request('GET', `/api/admin/targets/${enc(id)}/battery-history`, q).catch((e) => {
      if (e?.name === 'AbortError') throw e;
      return null;
    }),
  ]);
  return { target, pages, playlist, history };
}

/** The settings form (Anzeige, Standort, Aktualisierung, Erweitert) with the Kindle setup between them. */
function settingsForm(ctx, target, setupNode) {
  const v = formValues(target, ctx.lang);
  const form = h('form', { class: 'devices-form', id: 'devices-form', novalidate: true, 'aria-label': ctx.t('devices.form.label') });

  // ---- Anzeige
  const name = field({ name: 'name', label: ctx.t('devices.form.name'), value: v.name, required: true, attrs: { maxlength: 100, autocomplete: 'off' } });
  const rotation = field({ name: 'rotation', label: ctx.t('devices.form.rotation'), as: 'select', value: v.rotation,
    options: ROTATIONS.map((r) => ({ value: String(r), label: ctx.t(`devices.form.rotation.${r}`) })) });
  const locale = field({ name: 'locale', label: ctx.t('devices.form.locale'), as: 'select', value: v.locale, hint: ctx.t('devices.form.localeHint'),
    options: localeOptions(v.locale).map((tag) => ({ value: tag, label: ['de-DE', 'en-GB', 'en-US'].includes(tag) ? ctx.t(`devices.form.locale.${tag}`) : tag })) });
  const zoneListId = 'devices-zones';
  const timezone = field({ name: 'timezone', label: ctx.t('devices.form.timezone'), value: v.timezone, required: true, hint: ctx.t('devices.form.timezoneHint'),
    attrs: { list: zoneListId, autocomplete: 'off', autocapitalize: 'none', spellcheck: 'false', maxlength: 64 },
    validate: (value) => (isTimeZone(String(value).trim()) ? null : ctx.t('devices.form.timezoneInvalid')) });
  const datalist = h('datalist', { id: zoneListId }, zones().map((z) => h('option', { value: z })));
  const footer = checkbox({ name: 'footerEnabled', label: ctx.t('devices.form.footer'), checked: v.footerEnabled, switch: true, hint: ctx.t('devices.form.footerHint') });
  const corner = field({ name: 'footerCorner', label: ctx.t('devices.form.corner'), as: 'select', value: v.footerCorner,
    options: FOOTER_CORNERS.map((c) => ({ value: c, label: ctx.t(`devices.form.corner.${c}`) })) });
  const footerBattery = checkbox({ name: 'footerBattery', label: ctx.t('devices.form.footerBattery'), checked: v.footerBattery, switch: true });
  const footerDetails = h('div', { class: 'devices-sub-fields' }, corner, footerBattery);
  const syncFooter = () => {
    footerDetails.hidden = !footer.control.checked;
  };
  footer.control.addEventListener('change', syncFooter);
  footer.control.addEventListener('ui-reset', syncFooter);
  syncFooter();

  // ---- Standort
  const checkLocation = (which) => () => {
    const p = locationProblem(lat.control.value, lon.control.value);
    if (p === which) return ctx.t(`devices.form.${which}Invalid`);
    if (p === 'both' && which === (lat.control.value.trim() ? 'longitude' : 'latitude')) return ctx.t('devices.form.locationBoth');
    return null;
  };
  const lat = field({ name: 'latitude', label: ctx.t('devices.form.latitude'), value: v.latitude, attrs: { inputmode: 'decimal', autocomplete: 'off' }, validate: (val) => checkLocation('latitude')(val) });
  const lon = field({ name: 'longitude', label: ctx.t('devices.form.longitude'), value: v.longitude, attrs: { inputmode: 'decimal', autocomplete: 'off' }, validate: (val) => checkLocation('longitude')(val) });
  const station = h('div', { class: 'devices-station', hidden: true });

  // ---- Aktualisierung
  const refresh = field({ name: 'refreshSeconds', label: ctx.t('devices.refresh.interval'), as: 'select', value: v.refreshSeconds, hint: ctx.t('devices.refresh.intervalHint'),
    options: refreshOptions(v.refreshSeconds).map((s) => ({ value: String(s), label: refreshText(ctx, s) })) });
  const quiet = checkbox({ name: 'quietEnabled', label: ctx.t('devices.refresh.quiet'), checked: v.quietEnabled, switch: true, hint: ctx.t('devices.refresh.quietHint') });
  const quietStart = timeField({ name: 'quietStart', label: ctx.t('devices.refresh.quietStart'), value: v.quietStart, required: true });
  const quietEnd = timeField({ name: 'quietEnd', label: ctx.t('devices.refresh.quietEnd'), value: v.quietEnd, required: true });
  const quietTimes = h('div', { class: 'ui-fields-2 devices-sub-fields' }, quietStart, quietEnd);
  const syncQuiet = () => {
    quietTimes.hidden = !quiet.control.checked;
  };
  quiet.control.addEventListener('change', syncQuiet);
  quiet.control.addEventListener('ui-reset', syncQuiet);
  syncQuiet();
  const plan = h('p', { class: 'ui-group-foot devices-plan' });

  // ---- Erweitert
  const width = field({ name: 'width', label: ctx.t('devices.form.width'), type: 'number', value: v.width, required: true, attrs: { min: 100, max: 4096, step: 1, inputmode: 'numeric' } });
  const height = field({ name: 'height', label: ctx.t('devices.form.height'), type: 'number', value: v.height, required: true, attrs: { min: 100, max: 4096, step: 1, inputmode: 'numeric' } });
  const grays = field({ name: 'grayLevels', label: ctx.t('devices.form.grayLevels'), type: 'number', value: v.grayLevels, required: true, attrs: { min: 2, max: 256, step: 1, inputmode: 'numeric' }, hint: ctx.t('devices.form.grayHint') });
  const advancedSummary = h('span', { class: 'ui-row-sub' });
  const advanced = h('details', { class: 'devices-advanced', id: 'devices-advanced' },
    h('summary', { class: 'ui-row' },
      h('span', { class: 'ui-lead is-gray', 'aria-hidden': 'true' }, icon('sliders')),
      h('span', { class: 'ui-row-main' }, h('span', { class: 'ui-row-title', text: ctx.t('devices.advanced.title') }), advancedSummary),
      icon('chevron-down', { class: 'ui-chev devices-advanced-chev' })),
    h('div', { class: 'devices-advanced-body' },
      h('div', { class: 'ui-fields-2' }, width, height), grays,
      h('p', { class: 'ui-hint', text: ctx.t('devices.advanced.hint') }),
      h('p', { class: 'ui-hint' }, h('span', { text: `${ctx.t('devices.advanced.id')}: ` }), h('code', { class: 'ui-mono', text: target.id }))));

  form.append(
    group({ title: ctx.t('devices.display.title'), id: 'devices-display', children: h('div', { class: 'ui-fields' }, name, h('div', { class: 'ui-fields-2' }, rotation, locale), timezone, datalist, footer, footerDetails) }),
    group({ title: ctx.t('devices.location.title'), id: 'devices-location', footer: ctx.t('devices.location.foot'),
      children: h('div', { class: 'ui-fields' }, h('div', { class: 'ui-fields-2' }, lat, lon), station) }),
    group({ title: ctx.t('devices.refresh.title'), id: 'devices-refresh', children: [h('div', { class: 'ui-fields' }, refresh, quiet, quietTimes), plan] }),
    setupNode,
    h('section', { class: 'ui-group devices-advanced-group', 'aria-label': ctx.t('devices.advanced.title') }, h('div', { class: 'ui-list' }, advanced)),
  );

  return {
    form,
    station,
    plan,
    setSetup(node) {
      form.querySelector('#devices-setup')?.replaceWith(node);
    },
    /** Updates the read-only parts (estimate, advanced summary) after load or save. */
    show(t) {
      const text = planText(ctx, t.refreshPlan);
      plan.textContent = text ?? '';
      plan.hidden = !text;
      advancedSummary.textContent = ctx.t('devices.advanced.summary', { width: t.width, height: t.height, grays: t.grayLevels });
    },
    values() {
      const f = readForm(form);
      return { ...f, footerEnabled: f.footerEnabled === 'true', footerBattery: f.footerBattery === 'true', quietEnabled: f.quietEnabled === 'true' };
    },
    openAdvanced() {
      advanced.open = true;
    },
  };
}

/** The preview of one page as the Kindle shows it (server PNG, same renderer as the device). */
function previewGroup(ctx, target, pages) {
  if (!pages.length) return null;
  let url = null;
  const img = h('img', { class: 'devices-preview-img', alt: '' });
  const frame = h('div', { class: ['devices-preview-frame', target.rotation % 180 ? 'is-landscape' : null] }, img);
  const select = field({ name: 'previewPage', label: ctx.t('devices.preview.page'), as: 'select', value: pages[0].id,
    options: pages.map((p) => ({ value: p.id, label: p.name })), attrs: { 'data-untracked': '' } });
  const reload = button({ label: ctx.t('devices.preview.reload'), icon: 'arrow-clockwise', kind: 'plain', iconOnly: true });
  let seq = 0;
  async function show() {
    const mine = ++seq;
    const page = pages.find((p) => p.id === select.control.value) ?? pages[0];
    frame.setAttribute('aria-busy', 'true');
    frame.querySelector('.ui-error-state')?.remove();
    try {
      const next = await ctx.api.pagePreview(target.id, page.id, { view: 'device', signal: ctx.signal });
      if (mine !== seq || ctx.signal.aborted) {
        URL.revokeObjectURL(next);
        return;
      }
      if (url) URL.revokeObjectURL(url);
      url = next;
      img.src = url;
      img.alt = ctx.t('devices.preview.alt', { page: page.name, device: target.name });
      img.hidden = false;
    } catch (err) {
      if (err?.name === 'AbortError' || mine !== seq) return;
      img.hidden = true;
      frame.append(errorState({ error: err, onRetry: show }));
    } finally {
      if (mine === seq) frame.removeAttribute('aria-busy');
    }
  }
  select.control.addEventListener('change', show);
  reload.addEventListener('click', () => busy(reload, show));
  ctx.onCleanup(() => {
    seq += 1;
    if (url) URL.revokeObjectURL(url);
  });
  const node = group({
    title: ctx.t('devices.preview.title'), id: 'devices-preview', footer: ctx.t('devices.preview.foot'),
    children: h('div', { class: 'ui-fields' }, h('div', { class: 'devices-preview-bar' }, select, reload), frame),
  });
  node.refresh = show;
  node.setTarget = (t) => {
    target = t;
    frame.classList.toggle('is-landscape', t.rotation % 180 !== 0);
  };
  show();
  return node;
}

/** Shows the weather station of the device's location (weather module, optional: hidden when unavailable). */
async function showStation(ctx, id, slot) {
  try {
    const weather = await ctx.api.request('GET', '/api/admin/weather', { signal: ctx.signal });
    const entry = (weather?.targets ?? []).find((t) => t.targetId === id);
    if (ctx.signal.aborted) return;
    if (!entry || !entry.station) {
      slot.hidden = true;
      return;
    }
    const s = entry.station;
    const km = s.distanceKm === null || s.distanceKm === undefined ? null : ctx.t('devices.location.km', { km: ctx.fmt.number(s.distanceKm, { maximumFractionDigits: 1 }) });
    slot.replaceChildren(list([row({
      title: ctx.t(entry.source === 'OVERRIDE' ? 'devices.location.stationManual' : 'devices.location.station'),
      sub: [s.name, km].filter(Boolean).join(' · '),
      icon: { name: 'cloud-sun', tone: 'blue' },
      href: ctx.href('weather'),
    })], { lead: true }));
    slot.hidden = false;
  } catch {
    slot.hidden = true;
  }
}

export async function renderDetail(ctx) {
  const id = ctx.params.id;
  let data;
  try {
    data = await load(ctx, id);
  } catch (err) {
    if (err?.name === 'AbortError') return;
    const body = ctx.page({ title: ctx.t('nav.devices') });
    if (err?.kind === 'not_found') {
      body.append(emptyState({ icon: 'tablet', title: ctx.t('devices.detail.notFound'), text: ctx.t('devices.detail.notFoundText'),
        action: { label: ctx.t('devices.detail.toList'), href: ctx.href('devices') } }));
    } else {
      if (err?.kind !== 'unauthorized' && err?.kind !== 'password_change_required' && !err?.kind) console.error(err);
      body.append(errorState({ error: err, onRetry: () => ctx.rerender() }));
    }
    return;
  }
  let target = data.target;
  const setupOpen = ctx.query.get('setup') === '1';
  const body = ctx.page({ title: target.name });

  const stateSlot = h('div', { class: 'devices-state-slot' });
  const drawState = () => stateSlot.replaceChildren(stateCard(ctx, target, data.history, () => focusSetup()));
  drawState();

  const playlist = playlistSection(ctx, {
    target,
    pages: data.pages,
    playlist: data.playlist,
    reload: async () => {
      const [pages, pl] = await Promise.all([ctx.api.listPages(id), ctx.api.getPlaylist(id)]);
      return { pages, playlist: pl };
    },
  });
  const preview = previewGroup(ctx, target, data.pages);
  const settings = settingsForm(ctx, target, setupSection(ctx, target, { open: setupOpen }));
  settings.show(target);

  const danger = dangerZone({
    actions: [
      {
        label: ctx.t('devices.danger.token'), description: ctx.t('devices.danger.tokenText'), icon: 'key',
        confirm: { title: ctx.t('devices.danger.tokenTitle', { name: target.name }), message: ctx.t('devices.danger.tokenMessage', { name: target.name }), confirmLabel: ctx.t('devices.danger.tokenConfirm') },
        run: async () => {
          const updated = await ctx.api.request('POST', `/api/admin/targets/${enc(id)}/token`);
          if (ctx.signal.aborted) return;
          target = updated;
          settings.setSetup(setupSection(ctx, target, { open: true }));
          drawState();
          ctx.data.invalidate('targets');
          toast(ctx.t('devices.danger.tokenDone'), { kind: 'success', action: { label: ctx.t('devices.setup.title'), run: () => focusSetup() } });
        },
      },
      {
        label: ctx.t('devices.danger.delete'), description: ctx.t('devices.danger.deleteText'), icon: 'trash3',
        confirm: { title: ctx.t('devices.danger.deleteTitle', { name: target.name }), message: ctx.t('devices.danger.deleteMessage', { name: target.name, pages: data.pages.length }), confirmLabel: ctx.t('devices.danger.deleteConfirm') },
        run: async () => {
          await ctx.api.request('DELETE', `/api/admin/targets/${enc(id)}`);
          ctx.data.invalidate('targets');
          bar.reset();
          toast(ctx.t('devices.danger.deleted', { name: target.name }), { kind: 'success' });
          await ctx.go(ctx.href('devices'));
        },
      },
    ],
  });

  body.append(h('div', { class: 'devices-detail ui-grid-2' },
    h('div', { class: 'devices-col' }, stateSlot, playlist, preview),
    h('div', { class: 'devices-col' }, settings.form, danger)));

  const bar = saveBar({
    form: settings.form,
    ctx,
    onSave: async () => {
      const values = settings.values();
      const fixAdvanced = ['width', 'height', 'grayLevels'].some((n) => settings.form.querySelector(`[name="${n}"][aria-invalid="true"]`));
      if (fixAdvanced) settings.openAdvanced();
      let updated;
      try {
        updated = await ctx.api.request('PUT', `/api/admin/targets/${enc(id)}`, { body: updateBody(values, target.version) });
      } catch (err) {
        if (err?.kind === 'conflict' && !unfitPages(err)) {
          // changed elsewhere since the page was opened: never overwrite it silently
          formAlert(settings.form, ctx.t('devices.conflict.text'));
          toast(ctx.t('devices.conflict.toast'), { kind: 'error', action: { label: ctx.t('devices.conflict.reload'), run: () => {
            bar.reset();
            ctx.current()?.rerender();
          } } });
          return false;
        }
        const unfit = unfitPages(err);
        if (unfit) {
          settings.openAdvanced();
          formAlert(settings.form, ctx.t('devices.form.cannotFit', { pages: unfit.join(', ') }));
          settings.form.querySelector('.ui-form-alert')?.scrollIntoView({ block: 'center' });
          toast(ctx.t('devices.form.cannotFitShort'), { kind: 'error' });
          return false;
        }
        if (err?.kind === 'validation') {
          if (['width', 'height', 'grayLevels'].some((k) => err.fields && k in err.fields)) settings.openAdvanced();
          applyServerErrors(settings.form, err, { names: { quietHours: 'quietStart' } });
          return false;
        }
        throw err;
      }
      if (ctx.signal.aborted) return true;
      formAlert(settings.form, null);
      target = updated;
      ctx.setTitle(target.name);
      ctx.data.invalidate('targets');
      settings.show(target);
      drawState();
      preview?.setTarget(target);
      preview?.refresh();
      playlist.refresh();
      const adjusted = (updated.adjustedPages ?? []).map((p) => p.name);
      if (adjusted.length) toast(ctx.t('devices.form.adjusted', { pages: adjusted.join(', ') }), { kind: 'info' });
      return true;
    },
  });

  function focusSetup() {
    const steps = body.querySelector('#devices-steps');
    if (steps) steps.open = true;
    const section = body.querySelector('#devices-setup');
    section?.scrollIntoView({ block: 'start', behavior: 'auto' });
    steps?.querySelector('summary')?.focus({ preventScroll: true });
  }

  showStation(ctx, id, settings.station);
  if (setupOpen) requestAnimationFrame(() => focusSetup());
}
