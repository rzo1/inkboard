// Screens of the PWA shell. DOM is built with el(); user data is only ever set as text, never as HTML.
import {api, apiBinary} from './api.js';
import {t, formatDateTime} from './i18n.js';
import {setLeaveGuard} from './sections.js';
import {FOOTER_CORNERS, ROTATIONS, kindleDashPath, localeOptions, refreshLabelParts, refreshOptions,
  refreshPlanParts, suggestedServerUrl, targetFormValues, targetUpdateBody, unfitPages} from './target-model.js';

/** An element with attributes (`text`, `on<event>`, booleans) and children; null, undefined and false are skipped. */
export function el(tag, attributes = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attributes)) {
    if (value === false || value === null || value === undefined) {
      continue;
    }
    if (key === 'text') {
      node.textContent = value;
    } else if (key.startsWith('on')) {
      node.addEventListener(key.substring(2), value);
    } else {
      node.setAttribute(key, value === true ? '' : value);
    }
  }
  for (const child of children.flat()) {
    if (child !== null && child !== undefined && child !== false) {
      node.append(child);
    }
  }
  return node;
}

/**
 * The user-facing text of an API error. {@code options.auth}: the request was a login or password change, whose 429
 * means "too many failed attempts"; any other 429 (e.g. the transit stop search) is "too many requests". The wait is
 * named only when the server sent Retry-After.
 */
export function errorText(error, options = {}) {
  // validation errors name the field: {fields: {newPassword: 'password_too_short'}}
  const fields = error.fields || {};
  for (const value of Object.values(fields)) {
    const text = t('error.' + value);
    if (!text.startsWith('??')) {
      return text;
    }
  }
  // free-text field problems of the module APIs ("url: must be an http ...")
  const named = Object.entries(fields).filter(([, value]) => value);
  if (error.code === 'validation_failed' && named.length) {
    return t('error.validation_failed') + ' ' + named.map(([key, value]) => key + ': ' + value).join('; ');
  }
  if (error.code === 'rate_limited') {
    const key = options.auth ? 'error.rate_limited' : 'error.rate_limited_request';
    const seconds = Number.parseInt(error.retryAfter, 10);
    return Number.isFinite(seconds) && seconds >= 0 ? t(key, {seconds}) : t(key + '_later');
  }
  const text = t('error.' + error.code);
  return text.startsWith('??') ? t('error.generic', {message: error.message}) : text;
}

// ---- unsaved input: forms remember their values when shown; a view guards with setLeaveGuard(() => formsDirty(root))

const shownValues = new WeakMap();

/** What the user entered in a form: the value (or checked state) of every field, in document order. */
export function formValues(node) {
  return JSON.stringify([...node.querySelectorAll('input, select, textarea')]
    .map((field) => (field.type === 'checkbox' || field.type === 'radio' ? field.checked : field.value)));
}

/** Remembers the current values of a form as "nothing to lose" (when it is shown and after it was saved). */
export function trackForm(node) {
  shownValues.set(node, formValues(node));
  return node;
}

/**
 * True when a tracked form under {@code root} has input that differs from what it showed: the leave guard of a
 * section (js/sections.js setLeaveGuard). A form that was saved or cancelled is re-rendered and no longer in the page.
 */
export function formsDirty(root) {
  return [...root.querySelectorAll('form')].some((node) => shownValues.has(node)
    && formValues(node) !== shownValues.get(node));
}

/**
 * A card form; tracked for the leave guard ({@link trackForm}), and again after a successful submit.
 * {@code options.auth}: a login or password form (see {@link errorText}).
 */
export function form(title, fields, submitLabel, onSubmit, options = {}) {
  const message = el('p', {class: 'message', role: 'alert'});
  const button = el('button', {type: 'submit', text: submitLabel});
  const node = el('form', {class: 'card', novalidate: true},
    el('h1', {text: title}), fields, message, button);
  node.addEventListener('submit', async (event) => {
    event.preventDefault();
    message.textContent = '';
    button.disabled = true;
    try {
      await onSubmit();
      trackForm(node);
    } catch (error) {
      message.textContent = errorText(error, {auth: options.auth === true});
    } finally {
      button.disabled = false;
    }
  });
  return trackForm(node);
}

export function input(id, label, type, extra = {}) {
  const field = el('input', {id, name: id, type, ...extra});
  return {field, node: el('label', {for: id}, el('span', {text: label}), field)};
}

export function renderLogin(root, login) {
  const password = input('password', t('login.password'), 'password', {autocomplete: 'current-password', required: true});
  root.replaceChildren(form(t('login.title'), [password.node], t('login.submit'),
    () => login(password.field.value), {auth: true}));
  password.field.focus();
}

export function renderChangePassword(root, change) {
  const current = input('current', t('password.current'), 'password', {autocomplete: 'current-password'});
  const next = input('new', t('password.new'), 'password', {autocomplete: 'new-password', minlength: 8});
  const repeat = input('repeat', t('password.repeat'), 'password', {autocomplete: 'new-password'});
  root.replaceChildren(form(t('password.title'),
    [el('p', {class: 'hint', text: t('password.forced')}), current.node, next.node, repeat.node],
    t('password.submit'), async () => {
      if (next.field.value !== repeat.field.value) {
        throw {code: 'password_mismatch', message: ''};
      }
      await change(current.field.value, next.field.value);
    }, {auth: true}));
  current.field.focus();
}

export function statusBadge(status) {
  const state = status ? status.state : 'NEVER_SEEN';
  const badges = [el('span', {class: 'badge badge-' + state.toLowerCase(), text: t('status.' + state)})];
  for (const flag of (status && status.flags) || []) {
    badges.push(el('span', {class: 'badge badge-flag', text: t('status.' + flag)}));
  }
  return badges;
}

export function battery(target) {
  const telemetry = target.telemetry || {};
  if (telemetry.battery === null || telemetry.battery === undefined) {
    return t('targets.batteryUnknown');
  }
  return telemetry.battery + ' %' + (telemetry.charging ? ' · ' + t('targets.charging') : '');
}

/** Wi-Fi signal and firmware as the device last reported them ("60 % · FW 5.16.2.1.1"), or "–". */
export function deviceInfo(target) {
  const telemetry = target.telemetry || {};
  const parts = [];
  if (telemetry.wifi !== null && telemetry.wifi !== undefined) parts.push(t('targets.wifi', {percent: telemetry.wifi}));
  if (telemetry.firmware) parts.push(t('targets.firmware', {version: telemetry.firmware}));
  return parts.length ? parts.join(' · ') : '–';
}

/** Refresh hint, quiet hours and the battery estimate of a target in one line. */
export function refreshSummary(target) {
  const {unit, amount} = refreshLabelParts(Number(target.refreshSeconds) || 1800);
  const parts = [t('targets.refreshEvery.' + unit, {n: amount})];
  parts.push(target.quietHours ? t('targets.quietSummary', {start: target.quietHours.start, end: target.quietHours.end})
    : t('targets.quietNone'));
  const plan = refreshPlanParts(target.refreshPlan);
  if (plan) {
    parts.push(t('targets.planSummary', {wakes: plan.wakes, days: plan.days}));
  }
  return parts.join(' · ');
}

function select(id, options, value) {
  return el('select', {id, name: id}, options.map(([optionValue, label]) =>
    el('option', {value: optionValue, text: label, selected: optionValue === value})));
}

function checkbox(id, label, checked) {
  const field = el('input', {id, name: id, type: 'checkbox', checked});
  return {field, node: el('label', {class: 'check', for: id}, field, el('span', {text: label}))};
}

/** Time zone suggestions for the datalist (Intl.supportedValuesOf where the browser has it). */
function zoneList(id) {
  const zones = typeof Intl.supportedValuesOf === 'function' ? Intl.supportedValuesOf('timeZone') : [];
  return el('datalist', {id}, zones.map((zone) => el('option', {value: zone})));
}

/**
 * The settings of one target (name, resolution, rotation, gray levels, image language, time zone, refresh hint,
 * footer); PUT /api/admin/targets/{id}. The location is edited in the weather section. A 409 names the pages whose
 * widgets do not fit into the new grid (nothing is saved then).
 */
export function targetEditForm(target, onSaved, onCancel) {
  const values = targetFormValues(target);
  const p = 'target-' + target.id + '-';
  // the server counts the name in UTF-16 units (String.length), like maxlength
  const name = input(p + 'name', t('targets.name'), 'text', {maxlength: 100, required: true, value: values.name});
  const width = input(p + 'width', t('targets.width'), 'number', {min: 100, max: 4096, step: 1, inputmode: 'numeric',
    value: values.width});
  const height = input(p + 'height', t('targets.height'), 'number', {min: 100, max: 4096, step: 1, inputmode: 'numeric',
    value: values.height});
  const rotation = select(p + 'rotation', ROTATIONS.map((degrees) => [String(degrees), degrees + '°']), values.rotation);
  const grays = input(p + 'grays', t('targets.grayLevels'), 'number', {min: 2, max: 256, step: 1, inputmode: 'numeric',
    value: values.grayLevels});
  const locale = select(p + 'locale', localeOptions(values.locale).map((tag) => {
    const label = t('targets.locale.' + tag);
    return [tag, label.startsWith('??') ? tag : label];
  }), values.locale);
  const zones = zoneList(p + 'zones');
  const timezone = input(p + 'timezone', t('targets.timezone'), 'text', {list: zones.id, autocomplete: 'off',
    autocapitalize: 'none', spellcheck: 'false', maxlength: 64, value: values.timezone});
  const refresh = select(p + 'refresh', refreshOptions(values.refreshSeconds).map((seconds) => {
    const {unit, amount} = refreshLabelParts(seconds);
    return [String(seconds), t('targets.refreshEvery.' + unit, {n: amount})];
  }), values.refreshSeconds);
  const quiet = checkbox(p + 'quiet', t('targets.quietEnabled'), values.quietEnabled);
  const quietStart = input(p + 'quiet-start', t('targets.quietStart'), 'time', {step: 60, value: values.quietStart});
  const quietEnd = input(p + 'quiet-end', t('targets.quietEnd'), 'time', {step: 60, value: values.quietEnd});
  const quietTimes = el('div', {class: 'field-row'}, quietStart.node, quietEnd.node);
  const showQuiet = () => {
    quietTimes.hidden = !quiet.field.checked;
  };
  quiet.field.addEventListener('change', showQuiet);
  showQuiet();
  const footer = checkbox(p + 'footer', t('targets.footerEnabled'), values.footerEnabled);
  const corner = select(p + 'corner', FOOTER_CORNERS.map((c) => [c, t('targets.footerCorner.' + c)]), values.footerCorner);
  const footerBattery = checkbox(p + 'footer-battery', t('targets.footerBattery'), values.footerBattery);
  const message = el('p', {class: 'message', role: 'alert'});
  const save = el('button', {type: 'submit', text: t('common.save')});
  const node = el('form', {class: 'target-edit', novalidate: true},
    el('h3', {text: t('targets.editTitle', {name: target.name})}),
    name.node,
    el('div', {class: 'field-row'}, width.node, height.node),
    el('label', {for: rotation.id}, el('span', {text: t('targets.rotation')}), rotation),
    grays.node,
    el('label', {for: locale.id}, el('span', {text: t('targets.locale')}), locale),
    timezone.node, zones,
    el('label', {for: refresh.id}, el('span', {text: t('targets.refresh')}), refresh),
    el('small', {class: 'hint', text: t('targets.refreshHint')}),
    quiet.node, quietTimes, el('small', {class: 'hint', text: t('targets.quietHint')}),
    footer.node,
    el('label', {for: corner.id}, el('span', {text: t('targets.footerCorner')}), corner),
    footerBattery.node,
    message,
    el('div', {class: 'actions'},
      el('button', {type: 'button', class: 'link', text: t('common.cancel'), onclick: onCancel}), save));
  node.addEventListener('submit', async (event) => {
    event.preventDefault();
    message.textContent = '';
    save.disabled = true;
    const body = targetUpdateBody({name: name.field.value, width: width.field.value, height: height.field.value,
      rotation: rotation.value, grayLevels: grays.field.value, locale: locale.value, timezone: timezone.field.value,
      refreshSeconds: refresh.value, footerEnabled: footer.field.checked, footerCorner: corner.value,
      footerBattery: footerBattery.field.checked, quietEnabled: quiet.field.checked,
      quietStart: quietStart.field.value, quietEnd: quietEnd.field.value});
    try {
      const updated = await api('PUT', '/admin/targets/' + encodeURIComponent(target.id), body);
      const adjusted = (updated.adjustedPages || []).map((page) => page.name);
      await onSaved(adjusted.length ? t('targets.adjusted', {pages: adjusted.join(', ')}) : t('targets.saved'));
    } catch (error) {
      const pages = unfitPages(error);
      message.textContent = pages ? t('targets.cannotFit', {pages: pages.join(', ')}) : errorText(error);
    } finally {
      save.disabled = false;
    }
  });
  return trackForm(node);
}

/** Saves a downloaded blob under `name` through an object URL (no secure-context API; works over plain HTTP). */
function saveBlob(blob, name) {
  const url = URL.createObjectURL(blob);
  const link = el('a', {href: url, download: name, hidden: true});
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}

/**
 * kindle-dash setup of one target: server URL for the Kindle, downloads of the package and the two files (fetched
 * first, saved only on success, so an error is shown instead of being saved), and the installation steps.
 */
export function kindleDashPanel(target, onClose) {
  const p = 'kindle-' + target.id + '-';
  const server = input(p + 'server', t('kindle.server'), 'url', {inputmode: 'url', autocapitalize: 'none',
    spellcheck: 'false', autocomplete: 'off', placeholder: 'http://truenas:8080',
    value: suggestedServerUrl(location.origin)});
  const message = el('p', {class: 'message', role: 'alert'});
  const info = el('p', {class: 'hint', role: 'status'});
  const download = (file, label) => {
    const button = el('button', {type: 'button', class: file.endsWith('.zip') ? null : 'link', text: label});
    button.addEventListener('click', async () => {
      message.textContent = '';
      info.textContent = '';
      button.disabled = true;
      try {
        const {blob} = await apiBinary('GET', kindleDashPath(target.id, file, server.field.value), undefined,
          undefined, {accept: file.endsWith('.zip') ? 'application/zip' : 'text/x-shellscript'});
        const name = file.endsWith('.zip') ? 'inkboard-kindle-' + target.id + '.zip' : file;
        saveBlob(blob, name);
        info.textContent = t('kindle.downloaded', {file: name});
      } catch (error) {
        message.textContent = errorText(error);
      } finally {
        button.disabled = false;
      }
    });
    return button;
  };
  const code = (text) => el('pre', {}, el('code', {text}));
  const link = (href, text) => el('a', {href, target: '_blank', rel: 'noopener noreferrer', text});
  return el('div', {class: 'kindle-dash'},
    el('h3', {text: t('kindle.title')}),
    el('p', {class: 'hint', text: t('kindle.intro')}),
    server.node, el('small', {class: 'hint', text: t('kindle.serverHint')}),
    el('div', {class: 'downloads'}, download('inkboard-kindle.zip', t('kindle.zip')),
      download('fetch-dashboard.sh', t('kindle.fetch')), download('env.sh', t('kindle.env'))),
    el('p', {class: 'hint', text: t('kindle.tokenWarning')}),
    message, info,
    el('p', {text: t('kindle.stepsTitle')}),
    el('ol', {},
      el('li', {text: t('kindle.step1')}),
      el('li', {text: t('kindle.step2')}),
      el('li', {}, t('kindle.step3'), code('sh /mnt/us/inkboard-kindle/install.sh /mnt/us/dashboard')),
      el('li', {}, t('kindle.step4'),
        code('/mnt/us/dashboard/local/fetch-dashboard.sh /tmp/test.png && eips -g /tmp/test.png')),
      el('li', {}, t('kindle.step5'),
        code('/mnt/us/dashboard/stop.sh; /mnt/us/dashboard/start.sh\nrm -r /mnt/us/inkboard-kindle'))),
    el('p', {class: 'hint'}, t('kindle.links') + ': ',
      link('https://kindlemodding.org/jailbreaking/index.html', 'Jailbreak'), ' · ',
      link('https://kindlemodding.org/jailbreaking/Legacy/post-jailbreak/installing-kual-mrpi/', 'KUAL'), ' · ',
      link('https://github.com/pascalw/kindle-dash', 'kindle-dash')),
    el('div', {class: 'actions'}, el('button', {type: 'button', class: 'link', text: t('kindle.close'),
      onclick: onClose})));
}

function targetCard(target, reload, editing, notice) {
  const remove = el('button', {type: 'button', class: 'link danger', text: t('targets.delete'), onclick: async () => {
    if (confirm(t('targets.deleteConfirm', {name: target.name}))) {
      try {
        await api('DELETE', '/admin/targets/' + encodeURIComponent(target.id));
        await reload();
      } catch (error) {
        notice(errorText(error));
      }
    }
  }});
  const token = el('button', {type: 'button', class: 'link', text: t('targets.token'), onclick: async () => {
    if (!confirm(t('targets.tokenConfirm', {name: target.name}))) {
      return;
    }
    try {
      const updated = await api('POST', '/admin/targets/' + encodeURIComponent(target.id) + '/token');
      await reload();
      notice(t('targets.tokenDone', {url: location.origin + updated.imagePath}), true);
    } catch (error) {
      notice(errorText(error));
    }
  }});
  const edit = el('button', {type: 'button', class: 'link', text: t('targets.edit'),
    onclick: () => editing.open(target.id)});
  const setup = el('button', {type: 'button', class: 'link', text: t('kindle.setup'),
    disabled: !!target.tokenUnreadable, onclick: () => editing.open(target.id, 'kindle')});
  let panel;
  if (editing.id === target.id && editing.mode === 'kindle') {
    panel = kindleDashPanel(target, () => editing.open(null));
  } else if (editing.id === target.id) {
    panel = targetEditForm(target, async (text) => {
      editing.id = null;
      await reload();
      notice(text, true);
    }, () => editing.open(null));
  } else {
    panel = el('div', {class: 'actions'},
      el('a', {class: 'button-link', href: 'editor/index.html?target=' + encodeURIComponent(target.id),
        text: t('targets.editLayout')}),
      setup, edit, token, remove);
  }
  return el('li', {class: 'card target'},
    el('div', {class: 'target-head'}, el('h2', {text: target.name}), statusBadge(target.status)),
    el('dl', {},
      el('dt', {text: t('targets.lastSeen')}), el('dd', {text: formatDateTime(target.lastSeen)}),
      el('dt', {text: t('targets.battery')}), el('dd', {text: battery(target)}),
      el('dt', {text: t('targets.device')}), el('dd', {text: deviceInfo(target)}),
      el('dt', {text: t('targets.refreshPlan')}), el('dd', {class: 'refresh-plan', text: refreshSummary(target)}),
      el('dt', {text: t('targets.resolution')}),
      el('dd', {text: `${target.width} × ${target.height}, ${target.rotation}°, ${target.grayLevels} ${t('targets.grays')}`}),
      el('dt', {text: t('targets.pages')}), el('dd', {text: String(target.pageCount)}),
      el('dt', {text: t('targets.imageUrl')}),
      target.tokenUnreadable
        ? el('dd', {class: 'message', role: 'alert', text: t('targets.tokenUnreadable')})
        : el('dd', {}, el('code', {class: 'url', text: location.origin + target.imagePath}))),
    panel);
}

export async function renderTargets(root) {
  const list = el('ul', {class: 'targets'});
  const message = el('p', {class: 'message', role: 'alert'});
  const info = el('p', {class: 'hint', role: 'status'});
  let targets = [];
  // which card shows its edit form (one at a time)
  // mode: 'edit' (settings form) or 'kindle' (kindle-dash setup)
  const editing = {id: null, mode: 'edit', open: (id, mode = 'edit') => {
    editing.id = id;
    editing.mode = mode;
    draw();
  }};
  const notice = (text, ok = false) => {
    message.textContent = ok ? '' : text;
    info.textContent = ok ? text : '';
  };
  const draw = () => {
    list.replaceChildren(...(targets.length
      ? targets.map((target) => targetCard(target, reload, editing, notice))
      : [el('li', {class: 'empty', text: t('targets.none')})]));
  };
  const reload = async () => {
    try {
      targets = await api('GET', '/admin/targets');
      draw();
    } catch (error) {
      message.textContent = errorText(error);
    }
  };
  const name = input('target-name', t('targets.name'), 'text', {maxlength: 100, required: true});
  const create = form(t('targets.create'), [name.node], t('targets.createSubmit'), async () => {
    await api('POST', '/admin/targets', {name: name.field.value, withDefaultPage: true});
    name.field.value = '';
    await reload();
  });
  root.replaceChildren(el('section', {}, el('h1', {text: t('targets.title')}), message, info, list), create);
  setLeaveGuard(() => formsDirty(root));
  await reload();
}
