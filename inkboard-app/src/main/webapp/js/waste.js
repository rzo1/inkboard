// Waste collection: the next pickups as the widget sees them, ICS subscriptions of the municipal waste calendar
// (with "test connection"), one-off pickups entered by hand, names and visibility of the waste types, the keyword
// rules that map an event's title to a type, and the time zone. Passwords are never shown, only "stored".
import {api} from './api.js';
import {t, formatDateTime, currentLanguage} from './i18n.js';
import {el, errorText, form, formsDirty, input} from './views.js';
import {setLeaveGuard} from './sections.js';
import {selectField} from './persons.js';
import {insecureBasicAuth} from './calendars.js';

/** Localized text of a {de, en} object from the server. */
function localized(text) {
  if (!text) {
    return '';
  }
  return text[currentLanguage()] || text.de || '';
}

/** The name shown for a type: the own label, else the built-in name. */
function typeLabel(types, id) {
  const type = types.find((candidate) => candidate.id === id);
  if (!type) {
    return id;
  }
  return type.customLabel || localized(type.name);
}

function typeOptions(types, withOther) {
  return types.filter((type) => withOther || type.id !== 'other').map((type) => [type.id, typeLabel(types, type.id)]);
}

/** The ISO date in the UI language, with the weekday: "Mi 16.12.2026" / "Wed 16/12/2026". */
export function formatPickupDate(iso) {
  const [year, month, day] = String(iso).split('-').map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  return new Intl.DateTimeFormat(currentLanguage() === 'de' ? 'de-DE' : 'en-GB',
    {weekday: 'short', day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'UTC'}).format(date);
}

function statusLine(status) {
  if (!status || !status.lastAttempt) {
    return el('p', {class: 'hint', text: t('waste.neverFetched')});
  }
  const parts = [t('waste.lastSuccess', {time: formatDateTime(status.lastSuccess)}),
    t('waste.pickups', {count: status.pickupCount})];
  if (status.problemCount) {
    parts.push(t('waste.problems', {count: status.problemCount}));
  }
  const nodes = [el('p', {class: 'hint', text: parts.join(' · ')})];
  if (status.failing) {
    nodes.push(el('p', {class: 'message', text: t('waste.lastError', {time: formatDateTime(status.lastFailure),
      error: localized(status.lastErrorText) || status.lastErrorCode || '?'})}));
    if (status.lastError) {
      nodes.push(el('p', {class: 'hint detail', text: status.lastError}));
    }
  }
  for (const problem of status.problems || []) {
    nodes.push(el('p', {class: 'hint detail', text: problem}));
  }
  return el('div', {class: 'fetch-status'}, ...nodes);
}

function subscriptionForm(subscription, types, onSaved, onCancel) {
  const s = subscription || {enabled: true, refreshHours: 24};
  const id = s.id || 'new';
  const name = input('waste-name-' + id, t('waste.name'), 'text', {maxlength: 100, value: s.name || ''});
  const url = input('waste-url-' + id, t('waste.url'), 'url', {maxlength: 2048, value: s.url || '',
    placeholder: 'https://…', autocapitalize: 'off', spellcheck: 'false'});
  const username = input('waste-user-' + id, t('waste.username'), 'text', {maxlength: 200,
    value: s.username || '', autocomplete: 'off', autocapitalize: 'off'});
  const password = input('waste-password-' + id, t('waste.password'), 'password', {maxlength: 1000,
    autocomplete: 'new-password', placeholder: s.hasPassword ? t('waste.passwordKept') : ''});
  const clearPassword = el('input', {type: 'checkbox', id: 'waste-clear-' + id});
  const refresh = input('waste-refresh-' + id, t('waste.refreshHours'), 'number', {min: 1, max: 168,
    value: s.refreshHours});
  const enabled = el('input', {type: 'checkbox', id: 'waste-enabled-' + id, checked: s.enabled});
  const testResult = el('div', {class: 'hint', role: 'status'});
  const insecure = el('p', {class: 'message insecure-auth', role: 'alert', text: t('waste.insecureAuth')});
  const checkInsecure = () => {
    const stored = Boolean(subscription && subscription.hasPassword && !clearPassword.checked);
    insecure.hidden = !insecureBasicAuth(url.field.value, username.field.value, password.field.value !== '' || stored);
  };
  for (const field of [url.field, username.field, password.field, clearPassword]) {
    field.addEventListener('input', checkInsecure);
    field.addEventListener('change', checkInsecure);
  }
  checkInsecure();

  const body = () => {
    const data = {name: name.field.value, url: url.field.value.trim(), username: username.field.value.trim() || null,
      refreshHours: Number(refresh.field.value) || 24, enabled: enabled.checked};
    if (password.field.value) {
      data.password = password.field.value;
    } else if (clearPassword.checked || !subscription) {
      data.password = null;
    }
    return data;
  };

  const test = el('button', {type: 'button', class: 'link', text: t('waste.test'), onclick: async () => {
    testResult.replaceChildren(el('p', {text: t('waste.testing')}));
    test.disabled = true;
    try {
      const request = {url: url.field.value.trim(), username: username.field.value.trim() || null};
      if (password.field.value) {
        request.password = password.field.value;
      } else if (subscription && !clearPassword.checked) {
        request.subscriptionId = subscription.id;
      }
      const result = await api('POST', '/admin/waste/test', request);
      if (!result.ok) {
        testResult.replaceChildren(el('p', {class: 'message', text: t('waste.testFailed', {
          code: localized(result.codeText) || result.code, message: result.message || ''})}));
        return;
      }
      const next = (result.next || []).map((pickup) => el('li', {text: formatPickupDate(pickup.date) + ' – '
        + pickup.summary + ' → ' + pickup.types.map((type) => typeLabel(types, type)).join(', ')}));
      testResult.replaceChildren(el('p', {text: t('waste.testOk', {count: result.pickupCount})}),
        next.length ? el('ul', {class: 'waste-sample'}, ...next) : el('p', {text: t('waste.testNone')}));
    } catch (error) {
      testResult.replaceChildren(el('p', {class: 'message', text: errorText(error)}));
    } finally {
      test.disabled = false;
    }
  }});

  const fields = [name.node, url.node, el('p', {class: 'hint', text: t('waste.urlHint')}), username.node,
    password.node, insecure];
  if (subscription && subscription.hasPassword) {
    fields.push(el('label', {class: 'check', for: 'waste-clear-' + id}, clearPassword,
      el('span', {text: t('waste.clearPassword')})));
  }
  fields.push(refresh.node,
    el('label', {class: 'check', for: 'waste-enabled-' + id}, enabled, el('span', {text: t('waste.enabled')})),
    el('div', {class: 'actions'}, test,
      onCancel ? el('button', {type: 'button', class: 'link', text: t('common.cancel'), onclick: onCancel}) : null),
    testResult);
  return form(subscription ? t('waste.edit', {name: subscription.name}) : t('waste.create'), fields,
    t('common.save'), async () => {
      if (subscription) {
        await api('PUT', '/admin/waste/subscriptions/' + encodeURIComponent(subscription.id), body());
      } else {
        await api('POST', '/admin/waste/subscriptions', body());
        name.field.value = '';
        url.field.value = '';
        username.field.value = '';
      }
      password.field.value = '';
      await onSaved();
    });
}

function entryForm(types, onSaved) {
  const date = input('waste-entry-date', t('waste.entryDate'), 'date', {required: true});
  const type = selectField('waste-entry-type', t('waste.entryType'), typeOptions(types, true), 'bulky');
  const note = input('waste-entry-note', t('waste.entryNote'), 'text', {maxlength: 100});
  return form(t('waste.entryCreate'), [date.node, type.node, note.node,
    el('p', {class: 'hint', text: t('waste.entryHint')})], t('waste.entryAdd'), async () => {
    await api('POST', '/admin/waste/entries', {date: date.field.value, type: type.field.value,
      note: note.field.value.trim() || null});
    date.field.value = '';
    note.field.value = '';
    await onSaved();
  });
}

function typesForm(types, onSaved) {
  const rows = types.map((type) => {
    const label = input('waste-type-label-' + type.id, localized(type.name), 'text', {maxlength: 40,
      value: type.customLabel || '', placeholder: localized(type.name)});
    const hidden = el('input', {type: 'checkbox', id: 'waste-type-hidden-' + type.id, checked: type.hidden});
    return {type, label, hidden, node: el('div', {class: 'waste-type-row'}, label.node,
      el('label', {class: 'check', for: 'waste-type-hidden-' + type.id}, hidden,
        el('span', {text: t('waste.typeHidden')})))};
  });
  return form(t('waste.types'), [el('p', {class: 'hint', text: t('waste.typesHint')}), ...rows.map((r) => r.node)],
    t('common.save'), async () => {
      for (const row of rows) {
        const label = row.label.field.value.trim() || null;
        if (label !== (row.type.customLabel || null) || row.hidden.checked !== row.type.hidden) {
          await api('PUT', '/admin/waste/types/' + encodeURIComponent(row.type.id),
            {label, hidden: row.hidden.checked});
        }
      }
      await onSaved();
    });
}

/**
 * The keyword rules. {@code onConflict}: the rules were changed elsewhere (409); the caller shows the current
 * version with the conflict message instead of keeping the stale revision (every later save would conflict again).
 */
function rulesForm(ruleSet, types, onSaved, onConflict) {
  const list = el('ol', {class: 'waste-rules'});
  let counter = 0;
  const addRow = (rule) => {
    const index = counter++;
    const keyword = el('input', {type: 'text', id: 'waste-rule-keyword-' + index, maxlength: 60,
      value: rule.keyword, 'aria-label': t('waste.ruleKeyword')});
    const type = el('select', {id: 'waste-rule-type-' + index, 'aria-label': t('waste.ruleType')},
      typeOptions(types, false).map(([value, text]) => el('option', {value, text, selected: value === rule.type})));
    const row = el('li', {class: 'waste-rule'}, keyword, type,
      el('button', {type: 'button', class: 'link danger', text: t('waste.ruleRemove'), onclick: () => row.remove()}));
    list.append(row);
  };
  ruleSet.rules.forEach(addRow);
  const collect = () => [...list.querySelectorAll('li')].map((row) => ({
    keyword: row.querySelector('input').value.trim(), type: row.querySelector('select').value,
  })).filter((rule) => rule.keyword !== '');
  const add = el('button', {type: 'button', class: 'link', text: t('waste.ruleAdd'), onclick: () => {
    addRow({keyword: '', type: 'residual'});
    list.lastElementChild.querySelector('input').focus();
  }});
  const reset = el('button', {type: 'button', class: 'link', text: t('waste.rulesReset'), onclick: async () => {
    if (confirm(t('waste.rulesResetConfirm'))) {
      try {
        await api('POST', '/admin/waste/rules/reset', {revision: ruleSet.revision});
      } catch (error) {
        if (error.status === 409) {
          await onConflict();
          return;
        }
        alert(errorText(error));
      }
      await onSaved();
    }
  }});
  return form(t('waste.rules'), [el('p', {class: 'hint', text: t('waste.rulesHint')}), list,
    el('div', {class: 'actions'}, add, reset)], t('common.save'), async () => {
    try {
      await api('PUT', '/admin/waste/rules', {revision: ruleSet.revision, rules: collect()});
    } catch (error) {
      if (error.status === 409) {
        await onConflict();
        return;
      }
      throw error;
    }
    await onSaved();
  });
}

function settingsForm(settings, onSaved) {
  const zone = input('waste-zone', t('waste.timezone'), 'text', {maxlength: 64, value: settings.timezone,
    autocapitalize: 'off', spellcheck: 'false'});
  return form(t('waste.settings'), [zone.node, el('p', {class: 'hint', text: t('waste.timezoneHint')})],
    t('common.save'), async () => {
      await api('PUT', '/admin/waste/settings', {timezone: zone.field.value.trim()});
      await onSaved();
    });
}

export async function renderWaste(root) {
  const message = el('p', {class: 'message', role: 'alert'});
  const upcoming = el('ul', {class: 'waste-upcoming'});
  const list = el('ul', {class: 'subscriptions'});
  const entries = el('ul', {class: 'waste-entries'});
  const createSlot = el('div');
  const entrySlot = el('div');
  const typesSlot = el('div');
  const rulesSlot = el('div');
  const settingsSlot = el('div');
  let types = [];
  let shownRulesRevision = null;

  /** Shows a rule set in the rules form, optionally with a message in it. */
  const showRules = (ruleSet, notice) => {
    const node = rulesForm(ruleSet, types, reload, reloadRules);
    rulesSlot.replaceChildren(node);
    shownRulesRevision = ruleSet.revision;
    if (notice) {
      node.querySelector('.message').textContent = notice;
    }
  };

  /** After a 409: the current rules from the server, with the conflict message. */
  async function reloadRules() {
    try {
      showRules(await api('GET', '/admin/waste/rules'), t('waste.rulesConflict'));
    } catch (error) {
      message.textContent = errorText(error);
    }
  }

  const card = (subscription) => {
    const item = el('li', {class: 'card subscription' + (subscription.enabled ? '' : ' inactive')});
    const show = () => item.replaceChildren(
      el('div', {class: 'person-head'}, el('h2', {text: subscription.name}),
        subscription.enabled ? null : el('span', {class: 'badge', text: t('waste.disabled')})),
      el('p', {class: 'hint', text: t('waste.every', {hours: subscription.refreshHours})}),
      statusLine(subscription.status),
      el('div', {class: 'actions'},
        el('button', {type: 'button', class: 'link', text: t('waste.refresh'), onclick: async (event) => {
          event.target.disabled = true;
          try {
            const result = await api('POST', '/admin/waste/subscriptions/' + encodeURIComponent(subscription.id)
              + '/refresh');
            message.textContent = result.result === 'failed' || result.result === 'busy'
              ? t('waste.refreshResult.' + result.result) : '';
            await reload();
          } catch (error) {
            message.textContent = errorText(error);
            event.target.disabled = false;
          }
        }}),
        el('button', {type: 'button', class: 'link', text: t('common.edit'),
          onclick: () => item.replaceChildren(subscriptionForm(subscription, types, reload, show))}),
        el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: async () => {
          if (confirm(t('waste.deleteConfirm', {name: subscription.name}))) {
            try {
              await api('DELETE', '/admin/waste/subscriptions/' + encodeURIComponent(subscription.id));
              await reload();
            } catch (error) {
              message.textContent = errorText(error);
            }
          }
        }})));
    show();
    return item;
  };

  const entryItem = (entry) => el('li', {class: 'waste-entry'},
    el('span', {text: formatPickupDate(entry.date) + ' – ' + typeLabel(types, entry.type)
      + (entry.note ? ' (' + entry.note + ')' : '')}),
    el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: async () => {
      try {
        await api('DELETE', '/admin/waste/entries/' + encodeURIComponent(entry.id));
        await reload();
      } catch (error) {
        message.textContent = errorText(error);
      }
    }}));

  const dayItem = (day) => el('li', {class: 'waste-day'},
    el('strong', {text: day.relative}),
    el('span', {text: ' ' + day.items.map((item) => item.label).join(', ')}));

  async function reload() {
    try {
      const [subscriptions, typeList, entryList, ruleSet, settings, next] = await Promise.all([
        api('GET', '/admin/waste/subscriptions'), api('GET', '/admin/waste/types'),
        api('GET', '/admin/waste/entries'), api('GET', '/admin/waste/rules'), api('GET', '/admin/waste/settings'),
        api('GET', '/admin/waste/upcoming?days=30&locale=' + encodeURIComponent(currentLanguage()))]);
      types = typeList;
      upcoming.replaceChildren(...(next.days.length ? next.days.map(dayItem)
        : [el('li', {class: 'empty', text: t('waste.upcomingNone')})]));
      list.replaceChildren(...(subscriptions.length ? subscriptions.map(card)
        : [el('li', {class: 'empty', text: t('waste.none')})]));
      entries.replaceChildren(...(entryList.length ? entryList.map(entryItem)
        : [el('li', {class: 'empty', text: t('waste.entriesNone')})]));
      createSlot.replaceChildren(subscriptionForm(null, types, reload, null));
      entrySlot.replaceChildren(entryForm(types, reload));
      typesSlot.replaceChildren(typesForm(types, reload));
      // keep unsaved rule edits when another form of the section was saved and the rules did not change
      if (ruleSet.revision !== shownRulesRevision || !formsDirty(rulesSlot)) {
        showRules(ruleSet);
      }
      settingsSlot.replaceChildren(settingsForm(settings, reload));
    } catch (error) {
      message.textContent = errorText(error);
    }
  }

  root.replaceChildren(
    el('section', {}, el('h1', {text: t('waste.title')}), message,
      el('section', {class: 'card'}, el('h2', {text: t('waste.upcoming')}), upcoming,
        el('p', {class: 'hint', text: t('waste.upcomingHint')}))),
    el('section', {}, el('h2', {text: t('waste.subscriptions')}), list), createSlot,
    el('section', {}, el('h2', {text: t('waste.entries')}), entries), entrySlot,
    typesSlot, rulesSlot, settingsSlot);
  setLeaveGuard(() => formsDirty(root));
  await reload();
}
