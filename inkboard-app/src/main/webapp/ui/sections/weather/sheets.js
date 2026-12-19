// Sheets of the section "Wetter" (weather): the searchable station picker and the warnings interval.
// User and DWD strings only ever go in as text.

import { h, icon, uid, field, openSheet, toast, formAlert, errorText } from '../../components/index.js';
import { stationQuery, latestOnly, intervalProblem } from './model.js';

/** "Q4711 · 4,3 km entfernt · 172 m" for a station hit. */
export function stationLine(ctx, station) {
  const parts = [ctx.t('weather.station.idLabel', { id: station.id })];
  if (station.distanceKm !== undefined && station.distanceKm !== null) {
    parts.push(ctx.t('weather.distance', { km: ctx.fmt.number(station.distanceKm, { maximumFractionDigits: 1 }) }));
  }
  if (Number.isFinite(station.elevation)) parts.push(ctx.t('weather.station.elevation', { m: ctx.fmt.number(station.elevation) }));
  return parts.join(' · ');
}

/**
 * The station picker of one device: a search field (name or id) and a list of hits; without input the stations
 * nearest to the device. Picking one saves it at once (PUT …/station) and closes the sheet.
 * Resolves with the saved target JSON, or null when cancelled.
 * @param {object} ctx page context
 * @param {object} target entry of GET /api/admin/weather .targets
 */
export function stationPicker(ctx, target) {
  const searchId = uid('weather-search');
  const statusId = uid('weather-search-status');
  let saved = null;
  let timer = null;

  const input = h('input', {
    id: searchId, class: 'ui-input', type: 'search', name: 'q', autocomplete: 'off', enterkeyhint: 'search', maxlength: 100,
    spellcheck: 'false', placeholder: ctx.t('weather.picker.placeholder'), 'aria-describedby': statusId, 'aria-controls': `${searchId}-results`,
  });
  const status = h('p', { class: 'weather-picker-status ui-hint', id: statusId, role: 'status', 'aria-live': 'polite' });
  const results = h('ul', { class: 'ui-list weather-picker-results', id: `${searchId}-results`, 'aria-label': ctx.t('weather.picker.results') });

  const search = latestOnly((query) => ctx.api.request('GET', '/api/admin/weather/stations', { query }));

  function render(answer, typed) {
    const hits = answer.stations ?? [];
    if (!answer.catalogAvailable) status.textContent = ctx.t('weather.catalog.missing');
    else if (!hits.length) status.textContent = typed ? ctx.t('weather.picker.noResults') : ctx.t('weather.picker.typeToSearch');
    else status.textContent = typed ? ctx.tn('weather.picker.count', hits.length, { n: hits.length }) : ctx.t('weather.picker.nearest');
    results.replaceChildren(...hits.map((s) => {
      const current = target.station?.id === s.id;
      return h('li', {}, h('button', {
        type: 'button', class: ['ui-row', 'weather-pick'], dataset: { stationId: s.id }, 'aria-current': current ? 'true' : undefined,
        on: { click: (e) => choose(e.currentTarget, s) },
      },
      h('span', { class: 'ui-row-main' },
        h('span', { class: 'ui-row-title', text: s.name }),
        h('span', { class: 'ui-row-sub', text: stationLine(ctx, s) })),
      current ? h('span', { class: 'weather-pick-current' }, icon('check2'), h('span', { text: ctx.t('weather.picker.current') })) : null));
    }));
  }

  async function run() {
    const typed = input.value.trim();
    const query = stationQuery(typed, target);
    if (!query) {
      results.replaceChildren();
      status.textContent = ctx.t('weather.picker.typeToSearch');
      return;
    }
    results.setAttribute('aria-busy', 'true');
    try {
      const r = await search(query);
      if (r.stale || !input.isConnected) return;
      render(r.value, !!typed);
    } catch (err) {
      if (!input.isConnected) return;
      status.textContent = errorText(err);
    } finally {
      results.removeAttribute('aria-busy');
    }
  }

  let form;
  async function choose(btn, station) {
    if (btn.disabled) return;
    btn.disabled = true;
    btn.setAttribute('aria-busy', 'true');
    try {
      saved = await ctx.api.request('PUT', `/api/admin/weather/targets/${encodeURIComponent(target.targetId)}/station`, { body: { stationId: station.id } });
      clearTimeout(timer);
      form.closest('dialog')?.close();
    } catch (err) {
      formAlert(form, errorText(err));
      if (btn.isConnected) {
        btn.disabled = false;
        btn.removeAttribute('aria-busy');
      }
    }
  }

  // Typing a search term is not input that a navigation would lose: keep the sheet from counting as dirty
  // (openSheet marks a sheet dirty on any bubbling input/change event of its form).
  const stop = (e) => e.stopPropagation();
  input.addEventListener('input', (e) => {
    stop(e);
    clearTimeout(timer);
    timer = setTimeout(run, 250);
  });
  input.addEventListener('change', stop);
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      // Enter searches at once instead of submitting the sheet's form
      e.preventDefault();
      clearTimeout(timer);
      run();
    }
  });

  const p = openSheet({
    title: ctx.t('weather.picker.title', { name: target.name }),
    class: 'weather-picker',
    content: (f) => {
      form = f;
      return [
        h('div', { class: 'ui-field' }, h('label', { class: 'ui-label', for: searchId, text: ctx.t('weather.picker.search') }), input),
        status,
        results,
      ];
    },
    onOpen: () => run(),
  });
  return p.then(() => {
    clearTimeout(timer);
    return saved;
  });
}

/**
 * The sheet "Abrufintervall" of the DWD warnings. Resolves with the saved settings or null.
 * @param {object} ctx page context
 * @param {{intervalMinutes: number, minIntervalMinutes: number, maxIntervalMinutes: number, staleAfterMinutes: number}} settings
 */
export function intervalSheet(ctx, settings) {
  const min = settings.minIntervalMinutes;
  const max = settings.maxIntervalMinutes;
  const f = field({
    name: 'intervalMinutes', label: ctx.t('weather.warnings.intervalLabel'), type: 'text', value: settings.intervalMinutes, required: true,
    hint: ctx.t('weather.warnings.intervalHint', { min, max }),
    attrs: { inputmode: 'numeric', autocomplete: 'off', maxlength: 3, pattern: '[0-9]*' },
    validate: (value) => {
      const problem = intervalProblem(value, settings);
      return problem ? ctx.t(problem.key, problem.params) : null;
    },
  });
  return openSheet({
    title: ctx.t('weather.warnings.intervalTitle'),
    class: 'weather-interval',
    content: [f, h('p', { class: 'ui-hint', text: ctx.t('weather.warnings.staleAfterHint', { minutes: Math.max(30, settings.intervalMinutes * 3) }) })],
    onSubmit: async () => {
      const saved = await ctx.api.request('PUT', '/api/admin/weather/warnings/settings', { body: { intervalMinutes: Number(f.control.value.trim()) } });
      toast(ctx.t('weather.warnings.intervalSaved'), { kind: 'success' });
      return saved;
    },
  });
}

