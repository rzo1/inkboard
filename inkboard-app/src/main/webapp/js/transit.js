// Departures ("Abfahrten"): commutes (persons, stop picker, filters, display windows) with a live preview, and the
// providers (EFA-BW default, VVS, MobiData BW key, DB OpenBoards) with their fetch status. Secrets are never shown.
import {api} from './api.js';
import {t, formatDateTime} from './i18n.js';
import {el, errorText, form, formsDirty, input} from './views.js';
import {setLeaveGuard} from './sections.js';
import {personBadge, selectField, sharedBadge} from './persons.js';

const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const PRODUCTS = ['long-distance', 'regional', 's-bahn', 'u-bahn', 'tram', 'bus', 'ferry', 'other'];
const SEARCH_DELAY_MS = 400;
const SEARCH_MIN_CHARS = 3;
const TIME = /^(([01][0-9]|2[0-3]):[0-5][0-9]|24:00)$/;

/** One value per line (values may contain commas, e.g. "Stuttgart, Hbf"). */
function list(text) {
  return text.split(/\r?\n/).map((s) => s.trim()).filter((s) => s.length > 0);
}

/** A filter list: a textarea with one entry per line. */
function lineList(id, label, values, extra = {}) {
  const field = el('textarea', {id, name: id, rows: Math.max(2, values.length + 1), autocapitalize: 'off',
    spellcheck: 'false', ...extra});
  field.value = values.join('\n');
  return {field, node: el('label', {for: id}, el('span', {text: label}), field)};
}

function checkbox(id, label, checked) {
  const box = el('input', {type: 'checkbox', id, checked});
  return {field: box, node: el('label', {class: 'check', for: id}, box, el('span', {text: label}))};
}

function timeLabel(iso) {
  return new Intl.DateTimeFormat(undefined, {hour: '2-digit', minute: '2-digit'}).format(new Date(iso));
}

function windowText(w) {
  return w.days.map((d) => t('transit.day.' + d)).join(', ') + ' ' + w.start + '–' + w.end;
}

/** One display window: weekday toggles plus start/end (HH:mm, 24:00 allowed as end). */
function windowEditor(prefix, w, onRemove) {
  const days = DAYS.map((day) => checkbox(prefix + '-' + day, t('transit.day.' + day), w.days.includes(day)));
  const start = input(prefix + '-start', t('transit.windowStart'), 'text', {value: w.start, inputmode: 'numeric',
    pattern: '[0-9]{2}:[0-9]{2}', placeholder: '06:30', maxlength: 5, size: 5});
  const end = input(prefix + '-end', t('transit.windowEnd'), 'text', {value: w.end, inputmode: 'numeric',
    pattern: '[0-9]{2}:[0-9]{2}', placeholder: '08:00', maxlength: 5, size: 5});
  const node = el('fieldset', {class: 'window-editor'},
    el('legend', {text: t('transit.window')}),
    el('div', {class: 'day-toggles'}, days.map((d) => d.node)),
    el('div', {class: 'time-pair'}, start.node, end.node),
    el('button', {type: 'button', class: 'link danger', text: t('transit.windowRemove'), onclick: onRemove}));
  return {
    node,
    value: () => ({days: DAYS.filter((_, i) => days[i].field.checked), start: start.field.value.trim(),
      end: end.field.value.trim()}),
    valid: () => TIME.test(start.field.value.trim()) && start.field.value.trim() !== '24:00'
      && TIME.test(end.field.value.trim()) && days.some((d) => d.field.checked)
  };
}

/**
 * Stop picker: free text, searched at the provider after 3 characters and 400 ms without typing; a pick sets id
 * and name. The id can also be typed (DB OpenBoards has no stop search: EVA/stop id from the DB).
 */
function stopPicker(prefix, providerField, stop) {
  let selected = {id: stop.stopId || '', name: stop.stopName || ''};
  const query = input(prefix + '-stop', t('transit.stop'), 'search', {value: selected.name, autocomplete: 'off',
    autocapitalize: 'off', spellcheck: 'false', placeholder: t('transit.stopPlaceholder')});
  const id = input(prefix + '-stop-id', t('transit.stopId'), 'text', {value: selected.id, autocapitalize: 'off',
    spellcheck: 'false', maxlength: 100});
  const results = el('ul', {class: 'stop-results', role: 'listbox'});
  const state = el('p', {class: 'hint', role: 'status'});
  let timer = null;
  let generation = 0;

  const search = async () => {
    const text = query.field.value.trim();
    const mine = ++generation;
    if (text.length < SEARCH_MIN_CHARS) {
      results.replaceChildren();
      state.textContent = '';
      return;
    }
    state.textContent = t('transit.searching');
    try {
      const stops = await api('GET', '/admin/transit/providers/' + encodeURIComponent(providerField.value)
        + '/stops?q=' + encodeURIComponent(text));
      if (mine !== generation) {
        return;
      }
      state.textContent = stops.length ? '' : t('transit.noStops');
      results.replaceChildren(...stops.slice(0, 12).map((s) => el('li', {},
        el('button', {type: 'button', class: 'link stop-option', role: 'option', onclick: () => {
          selected = {id: s.id, name: s.name};
          query.field.value = s.name;
          id.field.value = s.id;
          results.replaceChildren();
          state.textContent = t('transit.stopChosen', {id: s.id});
        }}, el('span', {text: s.name}), el('span', {class: 'hint', text: ' ' + s.id})))));
    } catch (error) {
      if (mine === generation) {
        results.replaceChildren();
        state.textContent = errorText(error);
      }
    }
  };
  query.field.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(search, SEARCH_DELAY_MS);
  });
  return {
    nodes: [query.node, results, state, id.node],
    value: () => ({stopId: id.field.value.trim(), stopName: query.field.value.trim() || id.field.value.trim()})
  };
}

function commuteForm(commute, persons, providers, onSaved, onCancel) {
  const c = commute || {personIds: [], providerId: providers.length ? providers[0].id : 'efa-bw', destinations: [],
    via: [], lines: [], products: [], platforms: [], walkingMinutes: 5, maxRows: 5, leadMinutes: 10,
    refreshMinutes: 3, enabled: true, windows: [{days: ['MON', 'TUE', 'WED', 'THU', 'FRI'], start: '06:30',
      end: '08:00'}]};
  const id = c.id || 'new';
  const name = input('tr-name-' + id, t('transit.name'), 'text', {maxlength: 100, value: c.name || ''});
  const people = persons.map((p) => checkbox('tr-person-' + id + '-' + p.id, p.name, c.personIds.includes(p.id)));
  const provider = selectField('tr-provider-' + id, t('transit.provider'),
    providers.filter((p) => p.enabled || p.id === c.providerId).map((p) => [p.id, p.name]), c.providerId);
  const stop = stopPicker('tr-' + id, provider.field, c);
  const destinations = lineList('tr-dest-' + id, t('transit.destinations'), c.destinations,
    {placeholder: 'Heilbronn\nOsterburken'});
  const via = lineList('tr-via-' + id, t('transit.via'), c.via || [], {placeholder: 'Neckarsulm'});
  const lines = lineList('tr-lines-' + id, t('transit.lines'), c.lines, {placeholder: 'MEX12\nMEX18'});
  const platforms = lineList('tr-platforms-' + id, t('transit.platforms'), c.platforms, {placeholder: '2'});
  const products = PRODUCTS.map((p) => checkbox('tr-product-' + id + '-' + p, t('transit.product.' + p),
    c.products.includes(p)));
  const walking = input('tr-walk-' + id, t('transit.walkingMinutes'), 'number', {min: 0, max: 180,
    value: c.walkingMinutes});
  const rows = input('tr-rows-' + id, t('transit.maxRows'), 'number', {min: 1, max: 20, value: c.maxRows});
  const lead = input('tr-lead-' + id, t('transit.leadMinutes'), 'number', {min: 0, max: 120, value: c.leadMinutes});
  const refresh = input('tr-refresh-' + id, t('transit.refreshMinutes'), 'number', {min: 1, max: 30,
    value: c.refreshMinutes});
  const enabled = checkbox('tr-enabled-' + id, t('transit.enabled'), c.enabled);

  const windowSlot = el('div', {class: 'windows'});
  let windows = [];
  let counter = 0;
  const addWindow = (w) => {
    const editor = windowEditor('tr-win-' + id + '-' + (counter++), w, () => {
      windows = windows.filter((e) => e !== editor);
      editor.node.remove();
    });
    windows.push(editor);
    windowSlot.append(editor.node);
  };
  c.windows.forEach(addWindow);

  const body = () => ({
    name: name.field.value.trim(),
    personIds: persons.filter((_, i) => people[i].field.checked).map((p) => p.id),
    providerId: provider.field.value,
    ...stop.value(),
    destinations: list(destinations.field.value),
    via: list(via.field.value),
    lines: list(lines.field.value),
    platforms: list(platforms.field.value),
    products: PRODUCTS.filter((_, i) => products[i].field.checked),
    walkingMinutes: Number(walking.field.value),
    maxRows: Number(rows.field.value),
    leadMinutes: Number(lead.field.value),
    refreshMinutes: Number(refresh.field.value),
    enabled: enabled.field.checked,
    windows: windows.map((w) => w.value())
  });

  const fields = [name.node,
    el('fieldset', {class: 'choices'}, el('legend', {text: t('transit.persons')}),
      people.length ? people.map((p) => p.node) : el('p', {class: 'hint', text: t('transit.noPersons')})),
    provider.node, ...stop.nodes,
    el('details', {}, el('summary', {text: t('transit.filters')}),
      el('p', {class: 'hint', text: t('transit.filtersHint')}),
      destinations.node, via.node, lines.node, platforms.node,
      el('fieldset', {class: 'choices'}, el('legend', {text: t('transit.products')}), products.map((p) => p.node))),
    walking.node, rows.node,
    el('h2', {class: 'section-title', text: t('transit.windows')}),
    el('p', {class: 'hint', text: t('transit.windowsHint')}),
    windowSlot,
    el('div', {class: 'actions'}, el('button', {type: 'button', class: 'link', text: t('transit.windowAdd'),
      onclick: () => addWindow({days: ['MON', 'TUE', 'WED', 'THU', 'FRI'], start: '07:00', end: '08:00'})})),
    lead.node, refresh.node, enabled.node,
    onCancel ? el('div', {class: 'actions'}, el('button', {type: 'button', class: 'link', text: t('common.cancel'),
      onclick: onCancel})) : null];
  return form(commute ? t('transit.edit', {name: commute.name}) : t('transit.create'), fields, t('common.save'),
    async () => {
      if (windows.some((w) => !w.valid())) {
        throw {code: 'transit_window'};
      }
      if (commute) {
        // the version the form was loaded with: a commute changed elsewhere meanwhile is a 409 conflict, not overwritten
        await api('PUT', '/admin/transit/commutes/' + encodeURIComponent(commute.id), {...body(), version: commute.version});
      } else {
        await api('POST', '/admin/transit/commutes', body());
      }
      await onSaved();
    });
}

/** The departures as the Kindle would show them, fetched now. */
async function preview(commute, slot) {
  slot.replaceChildren(el('p', {class: 'hint', text: t('transit.previewLoading')}));
  try {
    const result = await api('POST', '/admin/transit/commutes/' + encodeURIComponent(commute.id) + '/preview');
    const nodes = [];
    if (result.error) {
      nodes.push(el('p', {class: 'message', text: t('transit.previewError', {message: result.error.message})}));
    }
    if (result.departures.length === 0 && !result.error) {
      nodes.push(el('p', {class: 'hint', text: t('transit.previewEmpty', {total: result.total})}));
    }
    if (result.departures.length) {
      nodes.push(el('table', {class: 'departures'},
        el('tbody', {}, result.departures.map((d) => el('tr', {class: d.cancelled ? 'cancelled' : ''},
          el('td', {text: timeLabel(d.plannedTime)}),
          el('td', {text: d.delayMinutes > 0 ? '+' + d.delayMinutes : ''}),
          el('td', {}, el('span', {class: 'line', text: d.label})),
          el('td', {text: d.destination || ''}),
          el('td', {class: d.platformChanged ? 'changed' : '', text: d.platform || d.plannedPlatform || ''}),
          el('td', {text: d.leave === 'CANCELLED' ? t('transit.cancelled')
            : d.leaveMinutes <= 0 ? t('transit.leaveNow') : t('transit.leaveIn', {minutes: d.leaveMinutes})}))))));
    }
    if (result.attribution) {
      nodes.push(el('p', {class: 'hint', text: result.attribution.full}));
    }
    slot.replaceChildren(...nodes);
  } catch (error) {
    slot.replaceChildren(el('p', {class: 'message', text: errorText(error)}));
  }
}

function providerStatus(status) {
  if (!status || !status.lastAttempt) {
    return el('p', {class: 'hint', text: t('transit.providerUnused')});
  }
  const nodes = [el('p', {class: 'hint', text: t('transit.providerLast', {time: formatDateTime(status.lastSuccess),
    count: status.requests})})];
  if (status.failing) {
    nodes.push(el('p', {class: 'message', text: t('transit.providerError', {time: formatDateTime(status.lastFailure),
      error: status.lastError || status.lastErrorKind || '?'})}));
  }
  if (status.backoff) {
    nodes.push(el('p', {class: 'hint', text: t('transit.providerBackoff', {failures: status.backoff.failures,
      time: timeLabel(status.backoff.until)})}));
  }
  return el('div', {class: 'fetch-status'}, ...nodes);
}

function providerForm(provider, onSaved, onCancel) {
  const p = provider || {kind: 'efa', enabled: true};
  const id = p.id || 'new';
  const name = input('tp-name-' + id, t('transit.providerName'), 'text', {maxlength: 100, value: p.name || ''});
  const kind = selectField('tp-kind-' + id, t('transit.providerKind'),
    [['efa', t('transit.kind.efa')], ['openboards', t('transit.kind.openboards')]], p.kind);
  if (provider) {
    kind.field.disabled = true;
  }
  const baseUrl = input('tp-url-' + id, t('transit.baseUrl'), 'url', {maxlength: 500, value: p.baseUrl || '',
    placeholder: 'https://www.efa-bw.de/nvbw', autocapitalize: 'off', spellcheck: 'false'});
  const header = input('tp-header-' + id, t('transit.apiKeyHeader'), 'text', {maxlength: 64,
    value: p.apiKeyHeader || '', autocapitalize: 'off', spellcheck: 'false'});
  const apiKey = input('tp-key-' + id, t('transit.apiKey'), 'password', {maxlength: 1000,
    autocomplete: 'new-password', placeholder: p.hasApiKey ? t('transit.secretKept') : ''});
  const clientId = input('tp-client-' + id, t('transit.clientId'), 'password', {maxlength: 1000,
    autocomplete: 'new-password', placeholder: p.hasClientId ? t('transit.secretKept') : ''});
  const clear = checkbox('tp-clear-' + id, t('transit.clearSecrets'), false);
  const enabled = checkbox('tp-enabled-' + id, t('transit.enabled'), p.enabled);
  const efaOnly = el('div', {class: 'stack'}, header.node);
  const openBoardsOnly = el('div', {class: 'stack'}, clientId.node);
  const sync = () => {
    efaOnly.hidden = kind.field.value !== 'efa';
    openBoardsOnly.hidden = kind.field.value !== 'openboards';
  };
  kind.field.addEventListener('change', sync);
  sync();

  const body = () => {
    const data = {name: name.field.value.trim(), enabled: enabled.field.checked};
    if (!provider) {
      data.kind = kind.field.value;
    }
    if (baseUrl.field.value.trim()) {
      data.baseUrl = baseUrl.field.value.trim();
    }
    if (kind.field.value === 'efa') {
      data.apiKeyHeader = header.field.value.trim() || null;
    }
    if (clear.field.checked) {
      data.apiKey = null;
      data.clientId = null;
      data.apiKeyHeader = null;
    }
    if (apiKey.field.value) {
      data.apiKey = apiKey.field.value;
    }
    if (clientId.field.value) {
      data.clientId = clientId.field.value;
    }
    return data;
  };
  const fields = [name.node, kind.node, baseUrl.node, el('p', {class: 'hint', text: t('transit.baseUrlHint')}),
    efaOnly, apiKey.node, openBoardsOnly, provider && (p.hasApiKey || p.hasClientId) ? clear.node : null,
    enabled.node,
    onCancel ? el('div', {class: 'actions'}, el('button', {type: 'button', class: 'link', text: t('common.cancel'),
      onclick: onCancel})) : null];
  return form(provider ? t('transit.providerEdit', {name: provider.name}) : t('transit.providerCreate'), fields,
    t('common.save'), async () => {
      if (provider) {
        await api('PUT', '/admin/transit/providers/' + encodeURIComponent(provider.id), body());
      } else {
        await api('POST', '/admin/transit/providers', body());
      }
      apiKey.field.value = '';
      clientId.field.value = '';
      await onSaved();
    });
}

/**
 * Children for replaceChildren/append: flattened, without null/undefined/false. DOM replaceChildren(null) would insert
 * the text "null" (verifier gate, M5); el() filters its own children, direct calls must go through this.
 */
export function nodes(...children) {
  return children.flat(Infinity).filter((child) => child !== null && child !== undefined && child !== false);
}

/** The read-only part of a commute card (head with badges, stop, windows, next window). */
export function commuteSummary(commute, persons, providers) {
  const people = commute.personIds.map((pid) => persons.find((p) => p.id === pid)).filter(Boolean);
  const providerName = (providers.find((p) => p.id === commute.providerId) || {name: commute.providerId}).name;
  return nodes(
    el('div', {class: 'person-head'}, people.length ? people.map(personBadge) : sharedBadge(),
      el('h2', {text: commute.name}),
      commute.active ? el('span', {class: 'badge badge-online', text: t('transit.activeNow')}) : null,
      commute.enabled ? null : el('span', {class: 'badge', text: t('transit.disabled')})),
    el('p', {class: 'hint', text: commute.stopName + ' · ' + providerName + ' · '
      + t('transit.walking', {minutes: commute.walkingMinutes})}),
    el('p', {class: 'hint', text: commute.windows.length ? commute.windows.map(windowText).join(' · ')
      : t('transit.noWindows')}),
    commute.nextWindowStart && !commute.active
      ? el('p', {class: 'hint', text: t('transit.next', {time: formatDateTime(commute.nextWindowStart)})}) : null);
}

export async function renderTransit(root) {
  const commuteList = el('ul', {class: 'subscriptions'});
  const providerList = el('ul', {class: 'subscriptions'});
  const message = el('p', {class: 'message', role: 'alert'});
  const createSlot = el('div');
  const providerSlot = el('div');
  const guard = el('p', {class: 'hint'});
  let persons = [];
  let providers = [];

  const commuteCard = (commute) => {
    const item = el('li', {class: 'card subscription' + (commute.enabled ? '' : ' inactive')});
    const previewSlot = el('div', {class: 'preview'});
    const show = () => item.replaceChildren(...nodes(
      commuteSummary(commute, persons, providers),
      previewSlot,
      el('div', {class: 'actions'},
        el('button', {type: 'button', class: 'link', text: t('transit.preview'), onclick: async (event) => {
          event.target.disabled = true;
          await preview(commute, previewSlot);
          event.target.disabled = false;
        }}),
        el('button', {type: 'button', class: 'link', text: t('common.edit'),
          onclick: () => item.replaceChildren(commuteForm(commute, persons, providers, reload, show))}),
        el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: async () => {
          if (confirm(t('transit.deleteConfirm', {name: commute.name}))) {
            try {
              await api('DELETE', '/admin/transit/commutes/' + encodeURIComponent(commute.id));
              await reload();
            } catch (error) {
              message.textContent = errorText(error);
            }
          }
        }}))));
    show();
    return item;
  };

  const providerCard = (provider) => {
    const item = el('li', {class: 'card subscription' + (provider.enabled ? '' : ' inactive')});
    const show = () => item.replaceChildren(...nodes(
      el('div', {class: 'person-head'}, el('h2', {text: provider.name}),
        el('span', {class: 'badge', text: t('transit.kind.' + provider.kind)}),
        provider.hasApiKey ? el('span', {class: 'badge', text: t('transit.keyStored')}) : null,
        provider.enabled ? null : el('span', {class: 'badge', text: t('transit.disabled')})),
      el('p', {class: 'hint', text: provider.baseUrl}),
      providerStatus(provider.status),
      el('div', {class: 'actions'},
        el('button', {type: 'button', class: 'link', text: t('common.edit'),
          onclick: () => item.replaceChildren(providerForm(provider, reload, show))}),
        el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: async () => {
          if (confirm(t('transit.providerDeleteConfirm', {name: provider.name}))) {
            try {
              await api('DELETE', '/admin/transit/providers/' + encodeURIComponent(provider.id));
              await reload();
            } catch (error) {
              message.textContent = errorText(error);
            }
          }
        }}))));
    show();
    return item;
  };

  async function reload() {
    try {
      const [commutes, personList, providerList_, status] = await Promise.all([
        api('GET', '/admin/transit/commutes'), api('GET', '/admin/persons'), api('GET', '/admin/transit/providers'),
        api('GET', '/admin/transit/status')]);
      persons = personList;
      providers = providerList_;
      commuteList.replaceChildren(...(commutes.length ? commutes.map(commuteCard)
        : [el('li', {class: 'empty', text: t('transit.none')})]));
      providerList.replaceChildren(...providers.map(providerCard));
      createSlot.replaceChildren(commuteForm(null, persons, providers, reload, null));
      providerSlot.replaceChildren(providerForm(null, reload, null));
      guard.textContent = status.resolverGuard ? t('transit.guardActive') : t('transit.guardInactive');
    } catch (error) {
      message.textContent = errorText(error);
    }
  }

  root.replaceChildren(
    el('section', {}, el('h1', {text: t('transit.title')}), message, commuteList), createSlot,
    el('section', {}, el('h1', {class: 'section-title', text: t('transit.providers')}), providerList, guard),
    providerSlot,
    el('p', {class: 'hint', text: t('transit.attribution')}));
  setLeaveGuard(() => formsDirty(root));
  await reload();
}
