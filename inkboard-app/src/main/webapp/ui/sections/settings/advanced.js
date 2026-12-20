// Einstellungen › Erweitert: the household-wide settings the backend has, moved here from the sections (AUDIT §5):
// the time zones of calendars and waste collection, the photo upload limits, the polling interval of the weather
// warnings, a link to the meal slots (managed at '#/meals/slots') and a link to the transit providers. Every group loads on its own, so one
// module that is missing or failing never hides the others. Each value is edited in a sheet (Abbrechen/Speichern).

import { h, group, list, field, openSheet, toast, loadInto, skeleton, errorText, applyServerErrors, setFieldError } from '../../components/index.js';
import { isTimeZone, knownTimeZones, PHOTO_LIMITS, wholeNumber, localized } from './model.js';

const API = {
  calendar: '/api/admin/calendar/settings',
  waste: '/api/admin/waste/settings',
  photo: '/api/admin/photo/settings',
  warnings: '/api/admin/weather/warnings',
  warningsSettings: '/api/admin/weather/warnings/settings',
  slots: '/api/admin/mealplan/slots',
};

let datalistCounter = 0;

/** Sheet: one IANA time zone (text field with the browser's zones as suggestions). */
export function timeZoneSheet(ctx, { title, hint, value, path }) {
  const listId = `settings-tzlist-${(datalistCounter += 1)}`;
  const zone = field({
    name: 'timezone', label: ctx.t('settings.advanced.timezone'), value, required: true, hint,
    attrs: { list: listId, autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', maxlength: '64', inputmode: 'text' },
    validate: (v) => (v.trim() && !isTimeZone(v) ? ctx.t('settings.advanced.timezoneInvalid') : null),
  });
  return openSheet({
    title,
    class: 'settings-sheet',
    content: [zone, h('datalist', { id: listId }, knownTimeZones().map((z) => h('option', { value: z })))],
    onSubmit: async (form) => {
      try {
        const saved = await ctx.api.request('PUT', path, { body: { timezone: zone.control.value.trim() } });
        toast(ctx.t('common.saved'), { kind: 'success' });
        return saved;
      } catch (err) {
        if (err?.kind === 'validation') {
          // the server explains in an English sentence ("must be a time zone id such as Europe/Berlin"), e.g. for
          // ids the browser accepts but Java does not ('EST'): show the localized reason under the field
          if (err.fields?.timezone) {
            setFieldError(zone.control, ctx.t('settings.advanced.timezoneInvalid'));
            zone.control.focus();
            return false;
          }
          applyServerErrors(form, err, { names: { timezone: 'timezone' } });
          if (!form.querySelector('[aria-invalid="true"]')) throw err;
          return false;
        }
        throw err;
      }
    },
  });
}

/** Sheet: photo upload limits (MB, megapixels). */
export function photoSheet(ctx, current) {
  const num = (name, label, hint) => field({
    name, label, type: 'text', value: current?.[name] ?? '', required: true, hint,
    attrs: { inputmode: 'numeric', autocomplete: 'off', maxlength: '3' },
    validate: (v) => (v.trim() && wholeNumber(v, PHOTO_LIMITS[name].min, PHOTO_LIMITS[name].max) === null
      ? ctx.t('settings.advanced.range', PHOTO_LIMITS[name]) : null),
  });
  const mb = num('maxUploadMb', ctx.t('settings.advanced.photoUpload'), ctx.t('settings.advanced.photoUploadHint', PHOTO_LIMITS.maxUploadMb));
  const mp = num('maxMegapixels', ctx.t('settings.advanced.photoPixels'), ctx.t('settings.advanced.photoPixelsHint', PHOTO_LIMITS.maxMegapixels));
  return openSheet({
    title: ctx.t('settings.advanced.photoTitle'),
    class: 'settings-sheet',
    content: [mb, mp],
    onSubmit: async (form) => {
      const body = {
        maxUploadMb: wholeNumber(mb.control.value, PHOTO_LIMITS.maxUploadMb.min, PHOTO_LIMITS.maxUploadMb.max),
        maxMegapixels: wholeNumber(mp.control.value, PHOTO_LIMITS.maxMegapixels.min, PHOTO_LIMITS.maxMegapixels.max),
      };
      try {
        const saved = await ctx.api.request('PUT', API.photo, { body });
        toast(ctx.t('common.saved'), { kind: 'success' });
        return saved;
      } catch (err) {
        if (err?.kind === 'validation' && applyServerErrors(form, err)) return false;
        throw err;
      }
    },
  });
}

/** Sheet: polling interval of the weather warnings (minutes). */
export function warningsSheet(ctx, settings) {
  const min = settings?.minIntervalMinutes ?? 10;
  const max = settings?.maxIntervalMinutes ?? 60;
  const minutes = field({
    name: 'intervalMinutes', label: ctx.t('settings.advanced.warningsInterval'), value: settings?.intervalMinutes ?? '', required: true,
    hint: ctx.t('settings.advanced.warningsHint', { min, max }),
    attrs: { inputmode: 'numeric', autocomplete: 'off', maxlength: '3' },
    validate: (v) => (v.trim() && wholeNumber(v, min, max) === null ? ctx.t('settings.advanced.range', { min, max }) : null),
  });
  return openSheet({
    title: ctx.t('settings.advanced.warningsTitle'),
    class: 'settings-sheet',
    content: [minutes],
    onSubmit: async (form) => {
      try {
        const saved = await ctx.api.request('PUT', API.warningsSettings, { body: { intervalMinutes: wholeNumber(minutes.control.value, min, max) } });
        toast(ctx.t('common.saved'), { kind: 'success' });
        return saved;
      } catch (err) {
        if (err?.kind === 'validation') {
          applyServerErrors(form, err, { names: { intervalMinutes: 'intervalMinutes' } });
          return false;
        }
        throw err;
      }
    },
  });
}

/** A group whose rows come from one endpoint; an error shows inside the group (with retry), not for the page. */
function loadingGroup(ctx, o) {
  const holder = h('div', { class: 'settings-group-body' });
  const g = group({ title: o.title, id: o.id, footer: o.footer, children: holder });
  const load = () => loadInto(holder, () => ctx.api.request('GET', o.path, { signal: ctx.signal }),
    (data) => holder.replaceChildren(list(o.rows(data, load), { lead: true, label: o.title })), { signal: ctx.signal, rows: o.rowCount ?? 1 });
  load();
  return g;
}

/**
 * The time zones of calendars and waste collection in one group: both load in parallel, and a module that does not
 * answer shows "nicht verfügbar" in its row (tap = try again) while the other row works.
 */
function zonesGroup(ctx, zoneRow) {
  const holder = h('div', { class: 'settings-group-body' });
  const g = group({ title: ctx.t('settings.advanced.zones'), id: 'settings-zones', footer: ctx.t('settings.advanced.zonesFoot'), children: holder });
  const load = async () => {
    holder.replaceChildren(skeleton({ rows: 2 }));
    const results = await Promise.allSettled([API.calendar, API.waste].map((p) => ctx.api.request('GET', p, { signal: ctx.signal })));
    if (ctx.signal.aborted) return;
    const rows = ['calendar', 'waste'].map((key, i) => {
      const r = results[i];
      if (r.status === 'fulfilled') return zoneRow(key, r.value, load, key === 'calendar' ? API.calendar : API.waste);
      if (r.reason?.name === 'AbortError') return null;
      return { title: ctx.t(`settings.advanced.zone.${key}`), value: ctx.t('settings.advanced.unavailable'), sub: errorText(r.reason),
        icon: { name: 'arrow-clockwise', tone: 'gray' }, onClick: load, attrs: { id: `settings-zone-${key}`, dataset: { failed: '1' } } };
    });
    holder.replaceChildren(list(rows, { lead: true, label: ctx.t('settings.advanced.zones') }));
  };
  load();
  return g;
}

/** Reloads one group after a sheet saved (the live page, also when the page was rendered again meanwhile). */
function after(ctx, reload) {
  return (saved) => {
    if (saved !== null && ctx.current()) reload();
  };
}

/** '#/settings/advanced' */
export function advancedPage(ctx) {
  const body = ctx.page({ title: ctx.t('settings.advanced.title') });
  const zoneRow = (key, data, reload, path) => ({
    title: ctx.t(`settings.advanced.zone.${key}`),
    value: data?.timezone ?? '–',
    icon: { name: key === 'calendar' ? 'calendar3' : 'recycle', tone: key === 'calendar' ? 'red' : 'green' },
    attrs: { id: `settings-zone-${key}` },
    onClick: () => timeZoneSheet(ctx, {
      title: ctx.t(`settings.advanced.zoneTitle.${key}`), hint: ctx.t(`settings.advanced.zoneHint.${key}`), value: data?.timezone ?? '', path,
    }).then(after(ctx, reload)),
  });
  body.append(
    zonesGroup(ctx, zoneRow),
    loadingGroup(ctx, {
      title: ctx.t('settings.advanced.photos'), id: 'settings-photos', path: API.photo, rowCount: 2,
      footer: ctx.t('settings.advanced.photosFoot'),
      rows: (d, reload) => {
        const open = () => photoSheet(ctx, d).then(after(ctx, reload));
        return [
          { title: ctx.t('settings.advanced.photoUpload'), value: ctx.t('settings.advanced.mb', { n: ctx.fmt.number(d.maxUploadMb) }), icon: { name: 'upload', tone: 'purple' }, onClick: open, attrs: { id: 'settings-photo-upload' } },
          { title: ctx.t('settings.advanced.photoPixels'), value: ctx.t('settings.advanced.mp', { n: ctx.fmt.number(d.maxMegapixels) }), icon: { name: 'aspect-ratio', tone: 'purple' }, onClick: open, attrs: { id: 'settings-photo-pixels' } },
        ];
      },
    }),
    loadingGroup(ctx, {
      title: ctx.t('settings.advanced.warnings'), id: 'settings-warnings', path: API.warnings,
      footer: ctx.t('settings.advanced.warningsFoot'),
      rows: (d, reload) => [{
        title: ctx.t('settings.advanced.warningsInterval'),
        value: ctx.t('settings.advanced.everyMinutes', { n: d?.settings?.intervalMinutes ?? '–' }),
        icon: { name: 'exclamation-triangle', tone: 'amber' },
        attrs: { id: 'settings-warnings-interval' },
        onClick: () => warningsSheet(ctx, d?.settings).then(after(ctx, reload)),
      }],
    }),
    loadingGroup(ctx, {
      title: ctx.t('settings.advanced.meals'), id: 'settings-meals', path: API.slots,
      rows: (slots) => [{
        title: ctx.t('settings.slots.title'),
        sub: (slots ?? []).filter((s) => s.active).map((s) => localized(s.name, ctx.lang, s.id)).join(', ') || ctx.t('settings.slots.none'),
        icon: { name: 'cup-hot', tone: 'orange' },
        href: ctx.href('meals', 'slots'),
        attrs: { id: 'settings-meal-slots' },
      }],
    }),
    group({
      title: ctx.t('settings.advanced.transit'), id: 'settings-transit', footer: ctx.t('settings.advanced.transitFoot'),
      children: list([{ title: ctx.t('settings.advanced.transitProviders'), icon: { name: 'bus-front', tone: 'blue' }, href: ctx.href('transit', 'providers'), attrs: { id: 'settings-transit-providers' } }], { lead: true }),
    }),
    group({
      title: ctx.t('settings.advanced.devices'), id: 'settings-device-settings', footer: ctx.t('settings.advanced.devicesFoot'),
      children: list([{ title: ctx.t('settings.advanced.devicesLink'), icon: { name: 'tablet', tone: 'accent' }, href: ctx.href('devices') }], { lead: true }),
    }),
  );
}
