// Calendar subscriptions (CalDAV / ICS): list with fetch status, add/edit with "test connection",
// refresh now, delete; the calendar time zone. Passwords are never shown, only "stored".
import {api} from './api.js';
import {t, formatDateTime, currentLanguage} from './i18n.js';
import {el, errorText, form, formsDirty, input} from './views.js';
import {setLeaveGuard} from './sections.js';
import {personBadge, selectField, sharedBadge, toneColor} from './persons.js';

/** A square in the calendar's gray (set through CSSOM: the CSP forbids inline style attributes). */
function toneSwatch(tone) {
  const swatch = el('span', {class: 'tone-swatch', 'aria-hidden': 'true'});
  swatch.style.setProperty('--badge-tone', toneColor(tone));
  return swatch;
}

function ownerOptions(persons) {
  return [['', t('calendars.shared')], ...persons.map((p) => [p.id, p.name])];
}

function toneOptions() {
  const options = [['', t('calendars.toneAuto')]];
  for (let tone = 0; tone <= 15; tone++) {
    options.push([tone, t('persons.tone', {tone})]);
  }
  return options;
}

/** The failure in the UI language; the technical detail (English) follows in small print. */
function failureText(status) {
  const lang = currentLanguage();
  const localized = status.lastErrorText ? (status.lastErrorText[lang] || status.lastErrorText.de) : null;
  return localized || (status.lastErrorCode ? t('calendars.failure.' + status.lastErrorCode) : status.lastError) || '?';
}

function statusLine(status) {
  if (!status || !status.lastAttempt) {
    return el('p', {class: 'hint', text: t('calendars.neverFetched')});
  }
  const parts = [el('span', {text: t('calendars.lastSuccess', {time: formatDateTime(status.lastSuccess)})}),
    el('span', {text: ' · ' + t('calendars.events', {count: status.eventCount})})];
  if (status.problemCount) {
    parts.push(el('span', {text: ' · ' + t('calendars.problems', {count: status.problemCount})}));
  }
  const nodes = [el('p', {class: 'hint'}, parts)];
  if (status.failing) {
    nodes.push(el('p', {class: 'message', text: t('calendars.lastError', {time: formatDateTime(status.lastFailure),
      error: failureText(status)})}));
    if (status.lastError) {
      nodes.push(el('p', {class: 'hint detail', text: status.lastError}));
    }
  }
  return el('div', {class: 'fetch-status'}, ...nodes);
}

/**
 * True when the form would send Basic auth credentials over plain HTTP: an http:// URL (webcal:// becomes https://)
 * together with a user name or a password (typed or stored).
 */
export function insecureBasicAuth(url, username, hasPassword) {
  return /^http:\/\//i.test(String(url || '').trim()) && (String(username || '').trim() !== '' || hasPassword === true);
}

function subscriptionForm(subscription, persons, onSaved, onCancel) {
  const s = subscription || {kind: 'ics', enabled: true, refreshMinutes: 30, ownerPersonId: null, grayTone: null};
  const id = s.id || 'new';
  const name = input('cal-name-' + id, t('calendars.name'), 'text', {maxlength: 100, value: s.name || ''});
  const kind = selectField('cal-kind-' + id, t('calendars.kind'),
    [['ics', t('calendars.kind.ics')], ['caldav', t('calendars.kind.caldav')]], s.kind);
  const url = input('cal-url-' + id, t('calendars.url'), 'url', {maxlength: 2048, value: s.url || '',
    placeholder: 'https://…', autocapitalize: 'off',
    spellcheck: 'false'});
  const username = input('cal-user-' + id, t('calendars.username'), 'text', {maxlength: 200,
    value: s.username || '', autocomplete: 'off', autocapitalize: 'off'});
  const password = input('cal-password-' + id, t('calendars.password'), 'password', {maxlength: 1000,
    autocomplete: 'new-password', placeholder: s.hasPassword ? t('calendars.passwordKept') : ''});
  const clearPassword = el('input', {type: 'checkbox', id: 'cal-clear-' + id});
  const owner = selectField('cal-owner-' + id, t('calendars.owner'), ownerOptions(persons), s.ownerPersonId || '');
  const tone = selectField('cal-tone-' + id, t('calendars.tone'), toneOptions(),
    s.grayTone === null || s.grayTone === undefined ? '' : s.grayTone);
  const refresh = input('cal-refresh-' + id, t('calendars.refreshMinutes'), 'number',
    {min: 5, max: 1440, value: s.refreshMinutes});
  const enabled = el('input', {type: 'checkbox', id: 'cal-enabled-' + id, checked: s.enabled});
  const testResult = el('p', {class: 'hint', role: 'status'});
  const insecure = el('p', {class: 'message insecure-auth', role: 'alert', text: t('calendars.insecureAuth')});
  const checkInsecure = () => {
    const stored = Boolean(subscription && subscription.hasPassword && !clearPassword.checked);
    insecure.hidden = !insecureBasicAuth(url.field.value, username.field.value,
      password.field.value !== '' || stored);
  };
  for (const field of [url.field, username.field, password.field, clearPassword]) {
    field.addEventListener('input', checkInsecure);
    field.addEventListener('change', checkInsecure);
  }
  checkInsecure();

  const body = () => {
    const data = {name: name.field.value, kind: kind.field.value, url: url.field.value.trim(),
      username: username.field.value.trim() || null, ownerPersonId: owner.field.value || null,
      grayTone: tone.field.value === '' ? null : Number(tone.field.value),
      refreshMinutes: Number(refresh.field.value) || 30, enabled: enabled.checked};
    if (password.field.value) {
      data.password = password.field.value;
    } else if (clearPassword.checked || !subscription) {
      data.password = null;
    }
    return data;
  };

  const test = el('button', {type: 'button', class: 'link', text: t('calendars.test'), onclick: async () => {
    testResult.textContent = t('calendars.testing');
    test.disabled = true;
    try {
      const request = {kind: kind.field.value, url: url.field.value.trim(),
        username: username.field.value.trim() || null};
      if (password.field.value) {
        request.password = password.field.value;
      } else if (subscription && !clearPassword.checked) {
        request.subscriptionId = subscription.id;
      }
      const result = await api('POST', '/admin/calendar/test', request);
      testResult.textContent = result.ok
        ? t('calendars.testOk', {count: result.eventCount})
        : t('calendars.testFailed', {code: t('calendars.failure.' + result.code).startsWith('??')
          ? result.code : t('calendars.failure.' + result.code), message: result.message || ''});
    } catch (error) {
      testResult.textContent = errorText(error);
    } finally {
      test.disabled = false;
    }
  }});

  const fields = [name.node, kind.node, url.node, el('p', {class: 'hint', text: t('calendars.urlHint')}),
    username.node, password.node, insecure];
  if (subscription && subscription.hasPassword) {
    fields.push(el('label', {class: 'check', for: 'cal-clear-' + id}, clearPassword,
      el('span', {text: t('calendars.clearPassword')})));
  }
  fields.push(owner.node, tone.node, refresh.node,
    el('label', {class: 'check', for: 'cal-enabled-' + id}, enabled, el('span', {text: t('calendars.enabled')})),
    el('div', {class: 'actions'}, test,
      onCancel ? el('button', {type: 'button', class: 'link', text: t('common.cancel'), onclick: onCancel}) : null),
    testResult);
  return form(subscription ? t('calendars.edit', {name: subscription.name}) : t('calendars.create'), fields,
    t('common.save'), async () => {
      if (subscription) {
        await api('PUT', '/admin/calendar/subscriptions/' + encodeURIComponent(subscription.id), body());
      } else {
        await api('POST', '/admin/calendar/subscriptions', body());
        name.field.value = '';
        url.field.value = '';
        username.field.value = '';
      }
      password.field.value = '';
      await onSaved();
    });
}

function settingsForm(settings, onSaved) {
  const zone = input('cal-zone', t('calendars.timezone'), 'text', {maxlength: 64, value: settings.timezone,
    autocapitalize: 'off', spellcheck: 'false'});
  return form(t('calendars.settings'), [zone.node, el('p', {class: 'hint', text: t('calendars.timezoneHint')})],
    t('common.save'), async () => {
      await api('PUT', '/admin/calendar/settings', {timezone: zone.field.value.trim()});
      await onSaved();
    });
}

export async function renderCalendars(root) {
  const list = el('ul', {class: 'subscriptions'});
  const message = el('p', {class: 'message', role: 'alert'});
  const createSlot = el('div');
  const settingsSlot = el('div');
  let persons = [];

  const card = (subscription) => {
    const item = el('li', {class: 'card subscription' + (subscription.enabled ? '' : ' inactive')});
    const owner = persons.find((p) => p.id === subscription.ownerPersonId);
    const show = () => item.replaceChildren(
      el('div', {class: 'person-head'}, owner ? personBadge(owner) : sharedBadge(),
        toneSwatch(subscription.tone),
        el('h2', {text: subscription.name}),
        el('span', {class: 'badge', text: t('calendars.kind.' + subscription.kind)}),
        subscription.enabled ? null : el('span', {class: 'badge', text: t('calendars.disabled')})),
      el('p', {class: 'hint', text: (owner ? owner.name : t('calendars.shared')) + ' · '
        + t('calendars.every', {minutes: subscription.refreshMinutes})}),
      statusLine(subscription.status),
      el('div', {class: 'actions'},
        el('button', {type: 'button', class: 'link', text: t('calendars.refresh'), onclick: async (event) => {
          event.target.disabled = true;
          try {
            const result = await api('POST', '/admin/calendar/subscriptions/' + encodeURIComponent(subscription.id)
              + '/refresh');
            message.textContent = result.result === 'failed' || result.result === 'busy'
              ? t('calendars.refreshResult.' + result.result) : '';
            await reload();
          } catch (error) {
            message.textContent = errorText(error);
            event.target.disabled = false;
          }
        }}),
        el('button', {type: 'button', class: 'link', text: t('common.edit'),
          onclick: () => item.replaceChildren(subscriptionForm(subscription, persons, reload, show))}),
        el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: async () => {
          if (confirm(t('calendars.deleteConfirm', {name: subscription.name}))) {
            try {
              await api('DELETE', '/admin/calendar/subscriptions/' + encodeURIComponent(subscription.id));
              await reload();
            } catch (error) {
              message.textContent = errorText(error);
            }
          }
        }})));
    show();
    return item;
  };

  async function reload() {
    try {
      const [subscriptions, personList, settings] = await Promise.all([
        api('GET', '/admin/calendar/subscriptions'), api('GET', '/admin/persons'),
        api('GET', '/admin/calendar/settings')]);
      persons = personList;
      list.replaceChildren(...(subscriptions.length ? subscriptions.map(card)
        : [el('li', {class: 'empty', text: t('calendars.none')})]));
      createSlot.replaceChildren(subscriptionForm(null, persons, reload, null));
      settingsSlot.replaceChildren(settingsForm(settings, reload));
    } catch (error) {
      message.textContent = errorText(error);
    }
  }

  root.replaceChildren(el('section', {}, el('h1', {text: t('calendars.title')}), message, list), createSlot,
    settingsSlot);
  setLeaveGuard(() => formsDirty(root));
  await reload();
}
