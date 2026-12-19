// Section "Wetter / Weather": station per target (nearest or chosen by hand), searchable station picker,
// last successful fetch and last error per station, "refresh now". API: /api/admin/weather (weather module).
// User data is only ever set as text, never as HTML.
import {api} from './api.js';
import {t, formatDateTime, currentLanguage} from './i18n.js';
import {el, errorText} from './views.js';
import {warningsSection} from './weather-warnings.js';

function number(value, digits) {
  return new Intl.NumberFormat(currentLanguage() === 'de' ? 'de-DE' : 'en-GB',
    {maximumFractionDigits: digits}).format(value);
}

function stationText(station) {
  if (!station) {
    return t('weather.noStation');
  }
  let text = `${station.name} (${station.id})`;
  if (station.distanceKm !== undefined && station.distanceKm !== null) {
    text += ' · ' + t('weather.distance', {km: number(station.distanceKm, 1)});
  }
  return text;
}

function forecastState(forecast) {
  if (!forecast) {
    return [];
  }
  const items = [
    el('dt', {text: t('weather.lastSuccess')}), el('dd', {text: formatDateTime(forecast.fetchedAt)}),
    el('dt', {text: t('weather.run')}), el('dd', {text: forecast.issueTime ? formatDateTime(forecast.issueTime) : '–'}),
    el('dt', {text: t('weather.state')}),
    el('dd', {}, el('span', {class: 'badge badge-weather-' + forecast.status.toLowerCase(),
      text: t('weather.status.' + forecast.status) + (forecast.refreshing ? ' · ' + t('weather.refreshing') : '')}))
  ];
  if (forecast.lastError) {
    items.push(el('dt', {text: t('weather.lastError')}),
      el('dd', {class: 'error-text', text: forecast.lastError + ' (' + formatDateTime(forecast.lastAttempt) + ')'}));
  }
  return items;
}

/** Search field with result list; calls choose(station) when a station is picked. */
function stationPicker(target, choose, close) {
  const id = 'station-search-' + target.targetId;
  const field = el('input', {id, type: 'search', autocomplete: 'off', enterkeyhint: 'search',
    placeholder: t('weather.searchPlaceholder'), maxlength: 100});
  const results = el('ul', {class: 'station-results', role: 'listbox'});
  const message = el('p', {class: 'message', role: 'alert'});
  let timer = null;
  let sequence = 0;
  const search = async () => {
    const mine = ++sequence;
    const params = new URLSearchParams({limit: '15'});
    if (field.value.trim()) {
      params.set('q', field.value.trim());
    }
    if (target.latitude !== null && target.longitude !== null) {
      params.set('lat', String(target.latitude));
      params.set('lon', String(target.longitude));
    }
    try {
      const answer = await api('GET', '/admin/weather/stations?' + params.toString());
      if (mine !== sequence) {
        return; // a newer search is running
      }
      message.textContent = answer.catalogAvailable ? '' : t('weather.catalogMissing');
      results.replaceChildren(...(answer.stations.length ? answer.stations.map((station) =>
        el('li', {}, el('button', {type: 'button', class: 'link station-choice', role: 'option',
          text: stationText(station), onclick: () => choose(station)})))
        : [el('li', {class: 'empty', text: field.value.trim() ? t('weather.noResults') : t('weather.typeToSearch')})]));
    } catch (error) {
      message.textContent = errorText(error);
    }
  };
  field.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(search, 250);
  });
  const node = el('div', {class: 'picker'},
    el('label', {for: id}, el('span', {text: t('weather.search')}), field),
    message, results,
    el('div', {class: 'actions'}, el('button', {type: 'button', class: 'link', text: t('weather.cancel'), onclick: close})));
  search();
  setTimeout(() => field.focus(), 0);
  return node;
}

function locationForm(target, reload) {
  const lat = el('input', {id: 'lat-' + target.targetId, type: 'text', inputmode: 'decimal', autocomplete: 'off',
    value: target.latitude ?? '', placeholder: '49.07'});
  const lon = el('input', {id: 'lon-' + target.targetId, type: 'text', inputmode: 'decimal', autocomplete: 'off',
    value: target.longitude ?? '', placeholder: '9.15'});
  const message = el('p', {class: 'message', role: 'alert'});
  const parse = (text) => {
    const value = text.trim().replace(',', '.');
    return value === '' ? null : Number(value);
  };
  const form = el('form', {class: 'location', novalidate: true},
    el('div', {class: 'row'},
      el('label', {for: lat.id}, el('span', {text: t('weather.latitude')}), lat),
      el('label', {for: lon.id}, el('span', {text: t('weather.longitude')}), lon)),
    message,
    el('div', {class: 'actions'}, el('button', {type: 'submit', class: 'link', text: t('weather.saveLocation')})));
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const latitude = parse(lat.value);
    const longitude = parse(lon.value);
    if ((latitude === null) !== (longitude === null) || Number.isNaN(latitude) || Number.isNaN(longitude)) {
      message.textContent = t('weather.locationInvalid');
      return;
    }
    try {
      await api('PUT', '/admin/targets/' + encodeURIComponent(target.targetId), {latitude, longitude});
      await reload();
    } catch (error) {
      message.textContent = errorText(error);
    }
  });
  return form;
}

function targetCard(target, stationsById, reload) {
  const body = el('div', {});
  const message = el('p', {class: 'message', role: 'alert'});
  const station = target.station;
  const forecast = station && stationsById[station.id] ? stationsById[station.id].forecast : null;
  const sourceText = target.source === 'OVERRIDE' ? t('weather.sourceOverride')
    : target.source === 'NEAREST' ? t('weather.sourceNearest') : t('weather.problem.' + (target.problem || 'NO_LOCATION'));

  const choose = async (picked) => {
    try {
      await api('PUT', '/admin/weather/targets/' + encodeURIComponent(target.targetId) + '/station',
        {stationId: picked.id});
      await reload();
    } catch (error) {
      message.textContent = errorText(error);
    }
  };
  const showDetails = () => {
    const actions = [el('button', {type: 'button', class: 'link', text: t('weather.chooseStation'), onclick: () => {
      body.replaceChildren(stationPicker(target, choose, showDetails));
    }})];
    if (target.source === 'OVERRIDE') {
      actions.push(el('button', {type: 'button', class: 'link', text: t('weather.useNearest'), onclick: async () => {
        try {
          await api('DELETE', '/admin/weather/targets/' + encodeURIComponent(target.targetId) + '/station');
          await reload();
        } catch (error) {
          message.textContent = errorText(error);
        }
      }}));
    }
    body.replaceChildren(
      el('dl', {},
        el('dt', {text: t('weather.location')}),
        el('dd', {text: target.latitude === null ? t('weather.noLocation')
          : `${number(target.latitude, 4)} / ${number(target.longitude, 4)}`}),
        el('dt', {text: t('weather.station')}), el('dd', {text: stationText(station)}),
        el('dt', {text: t('weather.source')}), el('dd', {text: sourceText}),
        forecastState(forecast)),
      el('details', {class: 'location-details'}, el('summary', {text: t('weather.editLocation')}),
        locationForm(target, reload)),
      el('div', {class: 'actions'}, actions));
  };
  showDetails();
  return el('li', {class: 'card target'}, el('div', {class: 'target-head'}, el('h2', {text: target.name})),
    message, body);
}

export async function renderWeather(root) {
  const message = el('p', {class: 'message', role: 'alert'});
  const catalog = el('div', {class: 'card'});
  const list = el('ul', {class: 'targets'});
  const attribution = el('p', {class: 'hint attribution'});
  const reload = async () => {
    try {
      const data = await api('GET', '/admin/weather');
      const stationsById = {};
      for (const station of data.stations) {
        stationsById[station.id] = station;
      }
      const state = data.catalog;
      catalog.replaceChildren(el('h2', {text: t('weather.catalog')}), el('dl', {},
        el('dt', {text: t('weather.catalogState')}),
        el('dd', {text: state.available ? t('weather.catalogStations', {count: state.stations}) : t('weather.catalogMissing')}),
        el('dt', {text: t('weather.lastSuccess')}), el('dd', {text: formatDateTime(state.fetchedAt)}),
        state.lastError ? [el('dt', {text: t('weather.lastError')}), el('dd', {class: 'error-text', text: state.lastError})] : [],
        el('dt', {text: t('weather.interval')}),
        el('dd', {text: t('weather.intervalText', {minutes: data.refreshIntervalMinutes})})));
      list.replaceChildren(...(data.targets.length
        ? data.targets.map((target) => targetCard(target, stationsById, reload))
        : [el('li', {class: 'empty', text: t('targets.none')})]));
      attribution.textContent = data.attribution[currentLanguage()] || data.attribution.de;
      message.textContent = '';
    } catch (error) {
      message.textContent = errorText(error);
    }
  };
  const refresh = el('button', {type: 'button', text: t('weather.refresh'), onclick: async () => {
    refresh.disabled = true;
    try {
      await api('POST', '/admin/weather/refresh', {});
      // the refresh runs in the background on the server; look again a little later
      setTimeout(async () => {
        await reload();
        refresh.disabled = false;
      }, 2500);
    } catch (error) {
      message.textContent = errorText(error);
      refresh.disabled = false;
    }
  }});
  root.replaceChildren(el('section', {},
    el('div', {class: 'section-head'}, el('h1', {text: t('weather.title')}), refresh),
    message, catalog, list, attribution), warningsSection());
  await reload();
}
