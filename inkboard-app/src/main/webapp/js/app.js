// Inkboard PWA shell: login, forced password change, and the signed-in sections.
import {api, setCsrfToken, setSessionExpiredHandler} from './api.js';
import {initialLanguage, setLanguage, t, currentLanguage} from './i18n.js';
import {renderLogin, renderChangePassword, renderTargets} from './views.js';
import {hasUnsavedChanges, mayLeave, nextPath, resolveSection, sectionHref, setLeaveGuard} from './sections.js';
import {safeNextPath} from '../lib/api.js';
import {registerServiceWorker, setupInstallHint} from '../pwa/install.js';
import {renderMealPlan} from './mealplan.js';
import {weekFromHash} from './mealplan-model.js';
import {renderWeather} from './weather.js';
import {renderMessageList, renderMessageEditor} from '../messages/messages-view.js';
import {renderPersons} from './persons.js';
import {renderCalendars} from './calendars.js';
import {renderTodos} from './todos.js';
import {renderStatus} from './status.js';
import {renderTransit} from './transit.js';
import {renderSettings} from './settings.js';
import {renderWifi} from './wifi.js';
import {renderWaste} from './waste.js';
import {renderPhotos} from './photos.js';

const root = document.getElementById('app');
const languageSelect = document.getElementById('language');
const logoutButton = document.getElementById('logout');
const nav = document.getElementById('nav');
const installHint = document.getElementById('install-hint');
// redraws after a language switch (the install hint)
const languageListeners = [];

// Section registry of the signed-in app, in nav order; the first entry is the default.
// A module adds ONE line here (plus its import and a 'nav.<name>' key in i18n/de.json and en.json):
//   [name, (root, sub) => render…(root, …)]  — reached at '#/<name>', sub = the rest after '#/<name>/' or null.
// The nav links are generated from this list; index.html has no per-section markup.
const SECTIONS = new Map([
  ['targets', (root) => renderTargets(root)],
  ['persons', (root) => renderPersons(root)],
  ['calendars', (root) => renderCalendars(root)],
  ['todos', (root) => renderTodos(root)],
  ['meals', (root) => renderMealPlan(root, weekFromHash(location.hash))],
  ['weather', (root) => renderWeather(root)],
  ['transit', (root) => renderTransit(root)],
  ['waste', (root) => renderWaste(root)],
  // '#/messages' list, '#/messages/new' and '#/messages/<id>' editor
  ['messages', (root, sub) => sub
    ? renderMessageEditor(root, sub === 'new' ? null : decodeURIComponent(sub))
    : renderMessageList(root)],
  ['wifi', (root) => renderWifi(root)],
  ['photos', (root) => renderPhotos(root)],
  ['status', (root) => renderStatus(root)],
  ['settings', (root) => renderSettings(root)],
]);

// Links to pages outside the shell, after the sections: [message key suffix, href].
const PAGES = [['editor', 'editor/index.html']];

for (const name of SECTIONS.keys()) {
  const link = document.createElement('a');
  link.href = sectionHref(name);
  link.dataset.section = name;
  nav.append(link);
}
for (const [name, href] of PAGES) {
  const link = document.createElement('a');
  link.href = href;
  link.dataset.page = name;
  nav.append(link);
}

/** Shows the nav only when signed in (never on login or the forced password change) and marks the current section. */
function renderNav(visible, current) {
  nav.hidden = !visible;
  for (const link of nav.querySelectorAll('a[data-section]')) {
    link.textContent = t('nav.' + link.dataset.section);
    if (visible && link.dataset.section === current) {
      link.setAttribute('aria-current', 'page');
    } else {
      link.removeAttribute('aria-current');
    }
  }
  for (const link of nav.querySelectorAll('a[data-page]')) {
    link.textContent = t('nav.' + link.dataset.page);
  }
}

let session = {authenticated: false};
// the hash of the screen shown now: restored when the user stays on a view with unsaved changes
let shownHash = location.hash;
// login shown over a section whose session expired (the section and its inputs stay, hidden, underneath)
let reloginBox = null;

async function refreshSession() {
  session = await api('GET', '/admin/session');
  setCsrfToken(session.csrfToken);
}

const confirmDiscard = () => confirm(t('common.unsavedConfirm'));

/**
 * After a login (or the forced password change) the layout editor's return path '?next=…' wins over the shell:
 * true if the browser is sent there.
 */
function followNext() {
  if (session.passwordChangeRequired) {
    return false;
  }
  const next = nextPath(location.search, safeNextPath);
  if (next) {
    location.assign(next);
    return true;
  }
  return false;
}

function closeRelogin() {
  if (reloginBox) {
    reloginBox.remove();
    reloginBox = null;
    root.hidden = false;
  }
}

/**
 * A request was answered 401 (the session expired or ended elsewhere): show the login above the current section
 * instead of leaving it on "please log in again". The section keeps its DOM and inputs; after the login the user
 * continues there (e.g. saves the draft again).
 */
function onSessionExpired() {
  if (!session.authenticated || reloginBox) {
    return;
  }
  session = {authenticated: false};
  setCsrfToken(null);
  logoutButton.hidden = true;
  renderNav(false, null);
  reloginBox = document.createElement('div');
  root.before(reloginBox);
  root.hidden = true;
  renderLogin(reloginBox, async (password) => {
    session = await api('POST', '/admin/login', {username: 'admin', password});
    setCsrfToken(session.csrfToken);
    if (session.passwordChangeRequired) {
      closeRelogin();
      await route();
      return;
    }
    closeRelogin();
    logoutButton.hidden = false;
    renderNav(true, resolveSection(SECTIONS, location.hash).name);
  });
  reloginBox.prepend(Object.assign(document.createElement('p'), {className: 'hint', textContent: t('login.expired')}));
}

/** Decides the screen from the session state; every screen calls back here after a change. */
export async function route() {
  closeRelogin();
  setLeaveGuard(null); // the next view registers its own
  shownHash = location.hash;
  logoutButton.textContent = t('nav.logout');
  logoutButton.hidden = !session.authenticated;
  const section = resolveSection(SECTIONS, location.hash);
  renderNav(session.authenticated && !session.passwordChangeRequired, section.name);
  if (!session.authenticated) {
    renderLogin(root, async (password) => {
      session = await api('POST', '/admin/login', {username: 'admin', password});
      setCsrfToken(session.csrfToken);
      if (!followNext()) {
        await route();
      }
    });
  } else if (session.passwordChangeRequired) {
    renderChangePassword(root, async (currentPassword, newPassword) => {
      session = await api('POST', '/admin/password', {currentPassword, newPassword});
      setCsrfToken(session.csrfToken);
      if (!followNext()) {
        await route();
      }
    });
  } else {
    await SECTIONS.get(section.name)(root, section.sub);
  }
}

setSessionExpiredHandler(onSessionExpired);

window.addEventListener('hashchange', () => {
  if (!mayLeave(confirmDiscard)) {
    // stay on the view with the draft; replaceState does not fire another hashchange
    history.replaceState(null, '', shownHash || location.pathname + location.search);
    return;
  }
  route();
});

// reload, closing the tab or leaving for the layout editor while a view has unsaved changes
window.addEventListener('beforeunload', (event) => {
  if (hasUnsavedChanges()) {
    event.preventDefault();
    event.returnValue = '';
  }
});

languageSelect.addEventListener('change', async () => {
  // a language switch re-renders the view (and re-reads its data): ask first if it has unsaved changes
  if (!mayLeave(confirmDiscard)) {
    languageSelect.value = currentLanguage();
    return;
  }
  await setLanguage(languageSelect.value);
  languageListeners.forEach((listener) => listener());
  await route();
});

logoutButton.addEventListener('click', async () => {
  if (!mayLeave(confirmDiscard)) {
    return;
  }
  await api('POST', '/admin/logout');
  session = {authenticated: false};
  await refreshSession();
  await route();
});

async function start() {
  await setLanguage(initialLanguage());
  languageSelect.value = currentLanguage();
  try {
    await refreshSession();
  } catch (e) {
    session = {authenticated: false};
  }
  await route();
  // "Add to Home Screen" hint on phones: works over plain HTTP (manifest, icons, iOS web clip tags)
  setupInstallHint(installHint, {t, onChange: (listener) => languageListeners.push(listener)});
  // Inkboard normally runs over plain HTTP on the LAN. A service worker only exists in a secure
  // context (HTTPS behind a reverse proxy, or localhost); it is an optional enhancement there.
  // One worker for the shell and the layout editor (/sw.js, see pwa/README.md); a new version waits for the user.
  registerServiceWorker('/sw.js', '/', {
    onUpdateAvailable: (apply) => {
      if (!hasUnsavedChanges() && confirm(t('pwa.updateConfirm'))) {
        apply();
      }
    },
  });
}

start();
