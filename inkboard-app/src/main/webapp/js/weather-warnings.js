// Part of the section "Wetter / Weather": the DWD weather warnings. Refresh interval (saved in the database), per
// location in use (targets with the widget "Wetterwarnungen") the last successful fetch, the last error and the
// current warnings, "refresh now". API: /api/admin/weather/warnings (weather module).
// User and DWD data are only ever set as text, never as HTML.
import {api} from './api.js';
import {t, formatDateTime, currentLanguage} from './i18n.js';
import {el, errorText} from './views.js';

function localized(text) {
  return text ? (text[currentLanguage()] || text.de) : '';
}

function intervalForm(settings, reload) {
  const id = 'warnings-interval';
  const field = el('input', {id, type: 'number', inputmode: 'numeric', min: settings.minIntervalMinutes,
    max: settings.maxIntervalMinutes, step: 1, value: settings.intervalMinutes, required: true});
  const message = el('p', {class: 'message', role: 'alert'});
  const form = el('form', {class: 'warnings-interval', novalidate: true},
    el('label', {for: id}, el('span', {text: t('warnings.interval', {min: settings.minIntervalMinutes,
      max: settings.maxIntervalMinutes})}), field),
    el('p', {class: 'hint', text: t('warnings.staleAfter', {minutes: settings.staleAfterMinutes})}),
    message,
    el('div', {class: 'actions'}, el('button', {type: 'submit', class: 'link', text: t('warnings.saveInterval')})));
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const minutes = Number(field.value);
    if (!Number.isInteger(minutes) || minutes < settings.minIntervalMinutes || minutes > settings.maxIntervalMinutes) {
      message.textContent = t('warnings.intervalInvalid', {min: settings.minIntervalMinutes,
        max: settings.maxIntervalMinutes});
      return;
    }
    try {
      await api('PUT', '/admin/weather/warnings/settings', {intervalMinutes: minutes});
      await reload();
    } catch (error) {
      message.textContent = errorText(error);
    }
  });
  return form;
}

function warningItem(warning) {
  // rank: the CAP level, at least 3 for a Vorabinformation (DWD "Stufe ab 3"), whose badge is "!"
  const rank = warning.rank ?? warning.level;
  return el('li', {class: 'warning-item warning-level-' + rank},
    el('span', {class: 'badge warning-badge', text: warning.kind === 'PRELIMINARY' ? '!' : String(rank),
      title: localized(warning.levelText)}),
    el('span', {class: 'warning-text'},
      el('strong', {text: localized(warning.event)}),
      el('span', {class: 'hint', text: ' · ' + localized(warning.levelText) + ' · ' + localized(warning.period)
        + (warning.active ? '' : ' · ' + t('warnings.upcoming'))})));
}

function locationCard(location) {
  const names = location.targets.map((target) => target.name).join(', ');
  const items = [
    el('dt', {text: t('warnings.targets')}), el('dd', {text: names}),
    el('dt', {text: t('weather.location')}), el('dd', {text: `${location.latitude} / ${location.longitude}`}),
    el('dt', {text: t('warnings.area')}), el('dd', {text: location.areaName || '–'}),
    el('dt', {text: t('weather.lastSuccess')}), el('dd', {text: formatDateTime(location.fetchedAt)})
  ];
  if (location.lastError) {
    items.push(el('dt', {text: t('weather.lastError')}),
      el('dd', {class: 'error-text', text: location.lastError + ' (' + formatDateTime(location.lastAttempt) + ')'}));
  }
  return el('li', {class: 'card'},
    el('dl', {}, items),
    location.warnings.length
      ? el('ul', {class: 'warning-list'}, location.warnings.map(warningItem))
      : el('p', {class: 'empty', text: location.fetchedAt ? t('warnings.none') : t('warnings.notYet')}));
}

/** The warnings part of the weather section; loads its data itself. */
export function warningsSection() {
  const message = el('p', {class: 'message', role: 'alert'});
  const settings = el('div', {class: 'card'});
  const list = el('ul', {class: 'targets warning-locations'});
  const without = el('p', {class: 'hint'});
  const attribution = el('p', {class: 'hint attribution'});
  const reload = async () => {
    try {
      const data = await api('GET', '/admin/weather/warnings');
      settings.replaceChildren(el('h3', {text: t('warnings.settings')}), intervalForm(data.settings, reload));
      list.replaceChildren(...(data.locations.length ? data.locations.map(locationCard)
        : [el('li', {class: 'empty', text: t('warnings.noLocations')})]));
      without.textContent = data.targetsWithoutLocation.length
        ? t('warnings.withoutLocation', {names: data.targetsWithoutLocation.map((target) => target.name).join(', ')})
        : '';
      attribution.textContent = data.attribution[currentLanguage()] || data.attribution.de;
      message.textContent = '';
    } catch (error) {
      message.textContent = errorText(error);
    }
  };
  const refresh = el('button', {type: 'button', text: t('warnings.refresh'), onclick: async () => {
    refresh.disabled = true;
    try {
      await api('POST', '/admin/weather/warnings/refresh', {});
      // the fetch runs in the background on the server; look again a little later
      setTimeout(async () => {
        await reload();
        refresh.disabled = false;
      }, 2500);
    } catch (error) {
      message.textContent = errorText(error);
      refresh.disabled = false;
    }
  }});
  reload();
  return el('section', {class: 'warnings', 'aria-labelledby': 'warnings-title'},
    el('div', {class: 'section-head'}, el('h2', {id: 'warnings-title', text: t('warnings.title')}), refresh),
    el('p', {class: 'hint', text: t('warnings.intro')}),
    message, settings, list, without, attribution);
}
