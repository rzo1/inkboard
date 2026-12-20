# Admin UI (served at `/`)

The admin interface of Inkboard. Vanilla ES modules, no build step, no npm. It runs over plain HTTP on the LAN
(no secure-context APIs on required paths) and is designed for Pixel 6a (Chrome), iPhone 17 Pro Max (Safari and
home-screen web clip, safe areas) and desktop. Its shell document is the webapp's root `index.html` (absolute asset
paths `/ui/…`, `/vendor/…`, `/icons/…`); the layout editor stays at `/editor/`.

It replaced the old admin app (`js/`, `css/`, `i18n/`, `messages/messages-view.js`). Old addresses keep working:
`/ui/` (the address during the migration) is a redirect stub (`ui/index.html` + `ui/redirect.js`, query and hash
kept), and old deep links are translated by `core/router.js` `legacyRedirect()` (`#/targets` → `#/devices`,
`#/calendars` → `#/calendar`, `#/status` → `#/settings/sources`, `#/meals/2026-W50` → `#/meals?week=2026-W50`,
`#/login` / `#/change-password` → `#/start`; the session decides whether the login shows). After a login the shell
follows a validated `?next=` (`nextTarget()`), so the layout editor's "log in again" returns to the editor.

Layout by width: phones (< 768 px) have a top app bar and a bottom tab bar (Start, Essen, Aufgaben, Geräte, Mehr);
tablets (768–1023 px) an icon rail; desktops (>= 1024 px) a 240 px sidebar that can be collapsed to the rail.
Visual style "Calm paper": warm paper background, ink text, muted teal accent, amber cards for devices with
problems, system font, 17 px base size, light and dark mode.

## Files

```
ui/
├── index.html              redirect stub of the old /ui/ address (the shell document is ../index.html; no inline
│                           script or style anywhere: the CSP has no 'unsafe-inline')
├── redirect.js             /ui/?q#h -> /?q#h
├── theme-init.js           sets light/dark before the first paint (localStorage 'inkboard.theme')
├── tokens.css              design tokens (--ui-*) in light and dark; custom properties only
├── theme.css               Bootstrap variable mapping, base rules, overrides of Bootstrap's blue (needs tokens.css)
├── chrome.css              the Inkboard header for pages outside the shell (layout editor), scoped to .ui-chrome
├── shell.css               app bar, tab bar, rail, sidebar, auth screens
├── components.css          all components (prefix ui-)
├── app.js                  boot: i18n, API client or mock, session, shell, router
├── core/                   dom.js (h(), icon()), i18n.js, format.js, router.js, shell.js, page.js, auth.js,
│                           pages.js ("Mehr", "Konto", not found), theme.js, chrome.js (header factory), mock.js
├── components/             component library (import from components/index.js)
├── sections/index.js       the section registry (static)
├── sections/<id>.js        one module per section            ┐
├── sections/<id>.css       its styles, loaded on demand       │
├── messages/<id>.de.json   its strings (German, default)      │ owned by the section
├── messages/<id>.en.json   its strings (English)              │ builder; nobody else
├── mock/<id>.js            its mock endpoints (?mock=1)       │ edits these files
├── tests/<id>.test.js      its unit tests                     ┘
├── messages/common.*.json  shared strings (nav, buttons, validation, status, auth, account, errors)
└── tests/                  core tests, browser runner (tests/index.html)
scripts/ui-checks/<id>.mjs  its headless browser check (owned by the section builder as well)
```

`ui/tests/`, `ui/mock/` and `ui/core/mock.js` are not shipped in the WAR (`inkboard.war.excludes` in
`inkboard-app/pom.xml`). In the shipped app `?mock=1` only shows a message.

## The parallel-work contract

Every section of the information architecture exists from the start, so section builders work in parallel
without touching shared files:

| id | route | tab | group |
|---|---|---|---|
| start | `#/start` | yes | – |
| meals | `#/meals` | yes | Inhalte |
| todos | `#/todos` | yes | Inhalte |
| photos | `#/photos` | | Inhalte |
| messages | `#/messages` | | Inhalte |
| calendar | `#/calendar` | | Inhalte |
| devices | `#/devices` | yes | Anzeige |
| editor | `#/editor` | | Anzeige |
| persons | `#/persons` | | Haushalt |
| waste | `#/waste` | | Haushalt |
| transit | `#/transit` | | Haushalt |
| weather | `#/weather` | | Haushalt |
| wifi | `#/wifi` | | Haushalt |
| settings | `#/settings` | | – |

Core pages (not sections): `#/more` ("Mehr", every area as a grouped list) and `#/account` ("Konto": language,
appearance, password change, sign out; linked from Einstellungen and the start page).

Rules:

1. A section owns exactly its six files (module, CSS, two message files, mock, test) plus
   `scripts/ui-checks/<id>.mjs`. The `editor` section additionally owns the layout editor's own document,
   `editor/**` and `scripts/browser-check-editor.*` (see "The layout editor" below). Shared files (`core/`, `components/`, `common.*.json`, `sections/index.js`,
   `theme.css`, `shell.css`, `components.css`) change only in the foundation. If a section needs a shared
   component, it builds it inside its own module first; it can be promoted later.
2. Every key in `messages/<id>.*.json` starts with `<id>.` and both languages have the same keys
   (`tests/contract.test.js` checks this). Shared strings come from `common.*.json`: `common.save`,
   `common.cancel`, `common.validation.*` and so on.
3. CSS in `sections/<id>.css` is scoped: in every selector a class starting with `<id>-` or
   `[data-section="<id>"]` (the content element carries the section id) is in the subject's ancestor chain: in the
   subject or in a compound followed by a descendant or child combinator. It does not count inside
   `:not()`/`:is()`/`:where()`/`:has()` or before `~`/`+` (`body:has(.<id>-x)` or `.<id>-a ~ .ui-tabbar` would
   restyle the app). `@keyframes` names start with `<id>-` (they are global).
   No `:root`, `body`, bare element or shared `ui-` selectors, no `@font-face`/`@import`. The file loads when the
   section opens and stays loaded, so `tests/contract.test.js` rejects every unscoped selector. Sheets live in
   `body`, outside `[data-section]`: give them a class with `openSheet({class: '<id>-…'})` and style that.
4. Nothing writes HTML strings into the DOM (`innerHTML`, `insertAdjacentHTML`, `outerHTML`; the contract test
   rejects them). Build DOM with `h()`; user strings go in as `text`. Inline `style` attributes are blocked by the
   CSP; `h()` sets `style` through the CSSOM (allowed), e.g. `h('div', { style: { '--tone': c } })`.
5. Mock data is synthetic (no real names, addresses, credentials or photos). Screenshots are taken in mock mode.
6. Dates and times are shown with `ctx.fmt` (Intl, in the UI language), never as ISO strings. ISO values are for
   API parameters only.
7. A mock endpoint (method + path) belongs to one section. `mock.route()` throws when a method + path is
   registered twice (param names do not count: `:id` and `:targetId` are the same path). A section that shows
   another section's data (the start page shows meals, todos, waste, devices) reads `mock.state.<id>`, which
   the owning section fills, and never mocks that section's endpoints itself. Every route records its owner
   (`mock.routes`, `mock.ownerOf(method, path)`).
8. The icon sprite (`vendor/bootstrap-icons/sprite.svg`) is generated and shared. A section that needs an icon
   that is not in it uses the closest existing one for now and names the wanted icon in its report; the
   foundation adds it to the list in `scripts/build-icon-sprite.mjs` and regenerates the sprite
   (`node scripts/build-icon-sprite.mjs <unpacked bootstrap-icons package>`). Sections never edit the sprite.
9. Everything a page starts (intervals, pollers, listeners on `window`/`document`, nodes appended to `body`) is
   stopped or removed in `ctx.onCleanup`. The cleanups run on every navigation and also when the app leaves the
   shell (sign out, expired session, forced password change).
10. Sheets and confirm dialogs belong to the page that opened them. Every navigation to another page (link,
    Back, iOS edge swipe, Alt+Left, typed hash) closes them as cancelled (`openSheet` resolves `null`,
    `confirmDialog` `false`), so an `onSubmit` never runs against the next page. `ctx.rerender()` and `ctx.go()` to
    the hash on screen keep them open (an `onSubmit` may refresh the page behind its sheet): the `ctx` a sheet
    captured keeps working after such a refresh (`rerender`, `go`, `back`, `setTitle`, `guard`, `handleError` act
    on the page on screen, any number of times), and `ctx.current()` returns the live context of the page (its
    `view`, `signal`, `page()`) or `null` once the user has left. A sheet with typed input (an `input`/`change`
    event in its form, cleared by a successful save) is a leave guard: Back or the edge swipe asks "Änderungen
    verwerfen?" first. The session re-login (`openSheet({persistent: true})`) survives navigation.
11. A page the user has left cannot reach the screen: once `ctx.signal` is aborted, `ctx.page()` throws an
    `AbortError` (the router ignores it; also after a rerender, so an older render cannot draw over the newer one),
    and once the user has left, `ctx.setTitle()`, `ctx.go()`, `ctx.back()`, `ctx.rerender()` and `ctx.guard()` do
    nothing. So a handler may `await` data before `ctx.page()`. Render into the body that
    `ctx.page()` returned, never into `ctx.view` after an `await`.

## Section module

```js
// ui/sections/todos.js
import { group, list, emptyState, loadInto, openSheet, field, toast } from '../components/index.js';

export const routes = {
  // '#/todos'
  '': async (ctx) => {
    const body = ctx.page({
      title: ctx.t('nav.todos'),
      actions: [{ icon: 'plus-lg', label: ctx.t('todos.add'), onClick: () => addTodo(ctx) }],
    });
    await loadInto(body, () => ctx.api.request('GET', '/api/admin/todos'), (items) =>
      items.length
        ? group({ children: list(items.map((it) => ({ title: it.title, href: ctx.href('todos', it.id) }))) })
        : emptyState({ icon: 'check2-square', title: ctx.t('todos.empty.title'), text: ctx.t('todos.empty.text') }),
    { signal: ctx.signal });
  },
  // '#/todos/<id>': a detail page; its default back link goes to '#/todos'
  ':id': async (ctx) => {
    const body = ctx.page({ title: ctx.t('todos.detail') });
    // ctx.params.id
  },
  // static parts win over params: '#/todos/archive' does not match ':id'
  archive: (ctx) => { /* … */ },
};
```

A handler may return a cleanup function. The router calls it, and everything registered with `ctx.onCleanup`,
when the user leaves the page or the page is rendered again. The previous render's `ctx.signal` is aborted when
the user navigates away (or the page is rendered again): pass it to fetches and `loadInto`. After the abort,
`ctx.page()` throws `AbortError` and the other page-level calls do nothing (rule 11), so a late handler cannot
draw over the next page; an explicit `if (ctx.signal.aborted) return;` after an `await` still saves work.

### Page context (`ctx`)

| member | meaning |
|---|---|
| `page({title, subtitle?, eyebrow?, back?, actions?, large?})` | sets the app bar and renders the large title; returns the body element to fill. `back` undefined = default (parent path for sub pages; "Mehr" on phones for sections outside the tab bar), `null` = none, `{href, label}` = explicit. `actions`: `{icon, label, href or onClick, text?, kind?}` or nodes. `large: false` = no large title |
| `setTitle(text)` | changes the title once data has loaded (no-op after the user left the page) |
| `t(key, params)`, `tn(key, n, params)`, `lang` | strings; `tn` uses `<key>.one` / `<key>.other` |
| `fmt.date(v, style)`, `fmt.time`, `fmt.dateTime`, `fmt.relative`, `fmt.weekday(code)`, `fmt.weekdays(codes)`, `fmt.number`, `fmt.percent`, `fmt.today()` | Intl formatting in the UI language and the household's time zone. Date styles: `short` (19.12.2026), `medium`, `long`, `dayShort` (Sa, 19.12.), `dayLong` (Samstag, 19. Dezember), `weekday`, `month` |
| `api` | `lib/api.js` client: `request(method, path, {body, query})`, `listPersons()`, `listTargets()`, … (CSRF header, error kinds) |
| `data.persons()`, `data.targets()`, `data.invalidate(key)` | cached shared lists |
| `params`, `sub`, `path`, `query` | route parameters, sub segments, full path, query of the hash (`#/meals?week=…`) |
| `href(id, ...sub)`, `go(hash)`, `back(hash)`, `rerender()` | navigation. `go` asks the leave guards, also for the hash on screen (a "reload" of a dirty page asks "Änderungen verwerfen?"); `rerender` never asks. All no-ops once the page was left; after a rerender of the same page they keep working (rule 10) |
| `current()` | the live context of this page (itself, or the newer one after `rerender()`); `null` once the user left. For sheets that stay open across a refresh |
| `guard(fn)` | leave guard: `fn()` returns true when leaving needs a confirmation (`saveBar` registers one itself) |
| `onCleanup(fn)` | runs when the page goes |
| `handleError(err)` | error toast (ignores the session errors that the shell handles) |
| `now()`, `timeZone`, `mock`, `session`, `section`, `view`, `signal` | clock (fixed in mock mode), zone (the household's: the zone most targets use, loaded after login; the browser's when there is no target), mock backend or null, session, registry entry, content element, abort signal |

### Adding a route or a detail page

1. Add a pattern to `routes` in `sections/<id>.js`: `''` is the list, `':id'` a detail page, `'subs/:subId'` a
   deeper page. Static segments win over parameters, and the patterns must match the whole sub path.
2. Link to it with `href: ctx.href('<id>', item.id)` (a real link, so it can be opened in a new tab and works
   with the browser's back button). The default back link of `#/<id>/<x>` is `#/<id>`, labelled with the section
   title. Back links use `history.back()` when the target is the previous page, so scroll positions are kept.
3. Add the page to `scripts/ui-checks/<id>.mjs` and its strings to both message files.

Sheets are for short edits (a few fields); longer forms are pages with a save bar.

## The layout editor

The layout editor stays its own document at `/editor/` (gridstack, its DOM and behaviour unchanged). It is never
loaded inside the admin UI's document: Bootstrap (loaded by `index.html`) and the editor's own `.btn`, `.badge`, `.tabs` would
restyle each other. The `#/editor` section is the entry point (device list → editor), and the editor gets the
Inkboard look through files that work in any document:

- `ui/theme-init.js` (light/dark before the first paint) and `ui/tokens.css` (custom properties only; `editor.css`
  switches its colours to the `--ui-*` tokens),
- `ui/chrome.css` plus `ui/core/chrome.js`: `createChromeHeader({title, back: {href, label, ariaLabel?}, actions,
  id?})` returns `{element, setTitle, setActions, setBack}`, a header with back link, the iB logo, an `h1` title and
  an actions slot (the editor's device select, tabs, language). It does not use the admin UI's DOM, the shell,
  Bootstrap or the admin UI's i18n; the caller passes translated labels (the editor keeps
  `editor/messages/*.json`). Every rule of `chrome.css` is scoped to `.ui-chrome`.

The editor page never links Bootstrap, `ui/theme.css`, `ui/shell.css` or `ui/components.css`, and nothing in `ui/`
references `editor.css` (`tests/contract.test.js` checks both). The `editor` section builder owns `editor/**`
(index.html, editor.css, the modules, messages, tests, mock) and `scripts/browser-check-editor.*` in addition to
its six files; `ui/tokens.css`, `ui/chrome.css` and `ui/core/chrome.js` stay foundation files.

## Components (`components/index.js`)

All components return DOM elements, use the shared strings, and meet WCAG 2.2 AA (44 px targets, labels, visible
focus, reduced motion).

```js
import { h, icon, button, group, list, row, card, field, checkbox, help, openSheet, confirmDialog, actionSheet,
  toast, saveBar, segmented, filterChips, chip, weekdayPicker, timeField, personMarker, statusChip, warningChip,
  battery, emptyState, skeleton, errorState, loadInto, dangerZone, validateForm, applyServerErrors } from '../components/index.js';
```

**DOM.** `h(tag, props, ...children)`: props `class` (string or array, falsy entries dropped), `text`, `dataset`,
`style` (object, CSSOM), `aria` (`{label: 'x'}` sets `aria-label`), `on` (`{click: fn}`), any attribute; children
may be nodes, strings (as text), arrays, null. There is no `html` prop. `icon(name, {label?})` is an SVG from the
sprite (decorative unless labelled). `uid(prefix)` gives a unique id.

**Buttons.** `button({label, kind: 'primary'|'secondary'|'plain'|'danger'|'danger-plain', icon?, iconOnly?, href?,
onClick?, type?, block?, small?})`. `busy(btn, async () => …)` disables the button and marks it `aria-busy` while
it runs.

**Grouped lists.** `group({title?, action?: {label, href|onClick}, footer?, children})` is an inset group with a
section header. `list(rows, {lead?: true})` and `row({title, sub?, value?, href?|onClick?, icon?: {name, tone},
lead?, trailing?, badge?, switch?: {checked, name, onChange}, danger?, chevron?})`. A row is a link (`href`, with a
chevron), a button (`onClick`) or plain. Tones: `accent gray orange blue green red purple amber plain`.
`card({title, icon?, action?, warn?, children})`: `warn: true` is the amber card (for example, devices with
problems).

**Forms.** `field({name, label, type?, as?: 'input'|'textarea'|'select', options?, value?, hint?, required?,
attrs?, validate?: (value) => messageOrNull})` returns the wrapper; `wrapper.control` is the input. Errors are
shown inline under the field (`aria-invalid`, `aria-describedby`) after blur or submit, never by colour alone.
`validateForm(form)` validates everything and focuses the first error. `applyServerErrors(form, apiError,
{messages?: {code: text}})` maps the server's `fields` to the inputs (or shows a form alert). `checkbox({name,
label, checked})` and `help(text)` (a disclosure "Hilfe") are also available.

**Sheet and dialogs.** `await openSheet({title, content, onSubmit, submitLabel?, cancelLabel?, extraActions?,
dismissible?, size?, persistent?})` is a bottom sheet on phones and a centred dialog from 768 px. It uses the native `<dialog>`
(the page behind it is inert), traps focus, closes on Escape or the backdrop, returns focus to the opener, and puts
"Abbrechen" next to "Speichern". If the list behind the sheet was redrawn, focus goes to the control with the same
`data-focus-key` (or id, or class plus `data-*` attributes; see `restoreFocus`). If that control is gone, focus goes to
the large title. Focus never falls back to `<body>`, so give rows that open sheets a stable `data-focus-key`. With the
keyboard open the sheet stays above it at every width (`--ui-kb`). When height is short (phone landscape, 200 % zoom,
keyboard; `compactSheet`), the extra actions move to the end of the scrolling form, and Abbrechen and Speichern stay
pinned side by side. `onSubmit(form)` runs after inline validation; return `false` to stay open. A
thrown API error is shown in the sheet. The promise resolves with the result, or `null` when the sheet was
cancelled. `await confirmDialog({title, message, confirmLabel, danger?})` returns true or false; the message
names the object and the consequence ("Die 12 Aufgaben von Ben werden dem Haushalt zugeordnet."), and focus starts
on "Abbrechen". `actionSheet({title, actions: [{label, icon?, danger?, run}]})` shows a list of actions, for
example behind a "⋯" button. Leaving the page closes every open sheet as cancelled (rule 10); a sheet with typed
input asks first.

**Feedback.** `toast(message, {kind?: 'success'|'error'|'info', undo?: true, onUndo?, action?: {label, run}})`
shows a short message in a polite live region. A toast with an action stays for 8 s, and pointer or focus keeps it
open. Prefer undo over a confirmation for reversible deletes. Form errors stay inline.

**Save bar.** `saveBar({form, onSave: async () => …, onDiscard?, ctx})` adds a sticky bar ("2 ungespeicherte
Änderungen · Verwerfen · Speichern") that appears when the form differs from its saved state. Changing a value
back counts as clean. The bar registers a leave guard (the router asks "Änderungen verwerfen?" and the browser
warns on unload) and removes itself on cleanup. Call `bar.reset()` after loading data into the form, and
`bar.markChanged(key)` for changes outside form controls. The pure logic is `createDirtyTracker(read)` and
`readForm(form)`.

**Choices.** `segmented({name, label, options: [{value, label}], value, onChange})` uses native radios inside a
fieldset. `filterChips({label, options, value, multiple?, scroll?, onChange})` uses `aria-pressed` buttons and
offers `getValue()` and `setValue()`. `chip({text, icon?, tone?: 'accent'|'warn'|'danger'|'ok'|'muted'})` is a
static chip. `weekdayPicker({name, label, value: ['MON', …], onChange, presets?})` shows seven day toggles plus
"Mo–Fr / Sa–So / Alle" and keeps the value in a hidden input as `MON,TUE`.

**Time field.** `timeField({name, label, value?, allow24?, required?, hint?})` is a text field with
`inputmode=numeric`, not `<input type=time>`, which cannot show 24:00. It accepts `7`, `730`, `7:30`, `07.30` and
normalises the input to `07:30` on blur. With `allow24` (for the end of a time window) it also accepts `24` and
`24:00`. `parseTime(text, {allow24, required})` returns `{ok, value, minutes}` or `{ok: false, error}`.
`formatMinutes` and `toMinutes` convert between the two forms.

**Display.**
- `personMarker(person|null, {size?: 'sm'|'md'|'lg', label?})` draws the Kindle's marker (tone 0–15 and style
  solid, outline, striped, dotted, square, diamond, square-ring, half). `null` means the household. The marker is
  decorative unless `label` is set.
- `statusChip('ONLINE'|'LATE'|'OFFLINE'|'NEVER_SEEN')` and `warningChip('batteryLow'|'scriptOutdated'|'resolutionMismatch')`
  pair an icon with text, so the state is never shown by colour alone.
- `battery({level, charging?, low?})` shows the battery level.
- `emptyState({icon, title, text, action?: {label, href|onClick, icon?}})` describes an empty list.
- `skeleton({rows})` is a loading placeholder, and `errorState({error, onRetry})` an error with a retry button.
- `loadInto(container, load, render, {signal})` combines them: it shows the skeleton, then the rendered result, or
  the error with a retry button.
- `dangerZone({title?, actions: [{label, description, confirm: {title, message, confirmLabel}, run}]})` lists
  destructive actions; each one asks for confirmation first.

**Requests that are not JSON.** `fetchRaw(ctx, method, path, {accept, body?, query?, signal?})` resolves with the
`Response` (downloads, plain texts), `fetchPng(ctx, method, path, o)` with `{url, headers}` (an object URL the caller
revokes), and `saveBlob(blob, name)` saves through an object URL. Same rules as `lib/api.js` (Accept-Language, CSRF
header with one retry, ApiError, a lost session goes to the shell's re-login); they use the mock in `?mock=1`.

**Small helpers.** `codePoints(text)` and `inputMaxLength(max)` for the server's code-point limits; `latestOnly(fn)`
delivers only the latest call's answer (search fields). A lone checkbox is read by `readForm` as a switch
(`"true"`/`"false"`); mark checkboxes of a multi-choice group with `dataset: {group: ''}` so a group with one option
still reads as the list of checked values. Extra actions of a sheet run like `onSubmit`: the sheet is busy (no
second tap, no cancel) until they finish.

**Formatting** without `ctx`: `formatDate(v, {lang, timeZone, style})`, `formatTime`, `formatRelative(v, now,
{lang})`, `formatWeekdays(['MON', …], {lang})` (gives "Mo–Fr" or "Mo, Mi, Fr–So"), `isoDay(v, timeZone)` and
`addDays(isoDay, n)`.

## Offline (optional, HTTPS only)

`app.js` registers the one service worker (`/sw.js`, scope `/`, rules in `pwa/sw-routes.js`) only in a secure context
(HTTPS behind a reverse proxy, or localhost; `pwa/install.js` returns without doing anything over plain HTTP). It
precaches the shell (`/`, `index.html`, the CSS, `app.js`, `core/`, `components/`, `sections/index.js`,
`messages/common.*.json`, the Bootstrap CSS, the icon sprite, the manifest and icons, the layout editor; a contract
test keeps the list complete) and caches every section module when it is opened. Without network any navigation
falls back to `/` (also an old `/ui/…` address) and `/editor/…` to the editor. A new worker waits until the user taps
"Neu laden" in the update toast (`common.update.*`). A new file in `core/` or `components/` needs an entry in
`PRECACHE` (and a bump of `VERSION`).

The "Konto" page tells phone users how to add Inkboard to the home screen (`account.install.*`, iOS Safari: Share →
"Zum Home-Bildschirm"; Android: browser menu); it is hidden once Inkboard runs as a home-screen app.

## Strings

`core/i18n.js` loads `messages/common.<lang>.json` at start and `messages/<id>.<lang>.json` when a section opens.
German is always loaded as the fallback; a key missing in English shows the German text and is reported
(`window.__inkboardUi.missingKeys`; the browser check fails on any missing key). Placeholders use `{name}`. Plurals
use `<key>.one` and `<key>.other` with `ctx.tn(key, n)`. The language is stored per device
(`localStorage 'inkboard.language'`, the same key as the layout editor), and `?lang=en` overrides it for one visit.

## Mock mode

`/?mock=1` runs without a server on an in-memory backend: the layout editor's mock (`editor/mock-api.js`:
session, targets Küche/Flur, persons Anna/Ben/Clara/Opa Karl, pages, layouts, playlists, previews) plus every
section's `mock/<id>.js`:

```js
// ui/mock/todos.js
export default function install(mock) {
  const items = (mock.state.todos = mock.fresh ? [] : [{ id: 'td1', title: 'Fahrrad aufpumpen', personId: 'p2' }]);
  mock.route('GET', '/api/admin/todos', () => items);
  mock.route('POST', '/api/admin/todos', ({ body }) => {
    const created = { id: `td${items.length + 1}`, ...body };
    items.push(created);
    return mock.json(201, created);
  });
  mock.route('DELETE', '/api/admin/todos/:id', ({ params }) => {
    items.splice(items.findIndex((i) => i.id === params.id), 1);
    return null; // 204
  });
}
```

The mock checks authentication, CSRF and the forced password change before a handler runs.
`mock.error(status, code, extra)` answers like the server, for example
`mock.error(400, 'validation_failed', {fields: {title: 'required'}})`.

URL flags:
- `auth=0`: signed out (password `admin`).
- `pwchange=1`: forced password change (current password `bootstrap`).
- `fresh=1`: an empty installation.
- `now=<ISO>`: the clock (default Sat 19.12.2026 07:42, Europe/Berlin).
- `latency=<ms>`: delays every answer.
- `fail=<status>`: every section endpoint answers with that status.
- `lang=en`: the language.
- `theme=dark`: the colour scheme.

## Tests and checks

- `scripts/test-frontend.sh` runs every `ui/tests/*.test.js` (and the editor's suites) under `node --test`. Tests
  that need a DOM are skipped there.
- `ui/tests/index.html` runs the core suites and every section's `<id>.test.js` in a browser, including the DOM
  tests. It works from any static server.
- `scripts/browser-check-ui.sh` opens every page of every `scripts/ui-checks/*.mjs` in headless Chrome. It runs
  at Pixel 6a, iPhone 17 Pro Max (with safe areas) and desktop, in light and dark mode, over plain HTTP on a
  non-localhost name. It fails on any of the following:
  - console errors or uncaught exceptions
  - CSP violations (with the server's CSP)
  - missing i18n keys
  - horizontal overflow
  - content inside the safe areas
  - Bootstrap's default blue
  - text contrast below 4.5:1 (3:1 for large text)
  - controls without an accessible name
  - targets smaller than 44 px
  - duplicate ids or images without `alt`

  It also runs `ui/tests/index.html` and `editor/tests.html`, and checks that `/ui/` and old deep links reach their
  new routes. Screenshots go to `target/ui-shots/<id>/<viewport>-<scheme>-<label>.png`.
  The options are `--only <id>[,<id>]`, `--no-shots`, and `--base http://host:8080 --password …` to check a
  running server instead of the mock.

A check module:

```js
// scripts/ui-checks/todos.mjs
export default {
  id: 'todos',
  pages: [
    { label: 'list', hash: '#/todos' },
    { label: 'empty', hash: '#/todos', query: 'fresh=1' },
    { label: 'add-sheet', hash: '#/todos', act: "document.querySelector('#todos-add').click(), true" },
    { label: 'detail', hash: '#/todos/td1', expect: async (page, c) => {
      const title = await page.evaluate("document.querySelector('#ui-view h1').textContent");
      if (title !== 'Fahrrad aufpumpen') c.fail(`title ${title}`);
    } },
  ],
  // optional flows across several steps: page.evaluate / waitFor / send (DevTools), c.url(hash, query), c.fail(msg)
  async check(page, c) {},
};
```

The page options are:
- `query`: extra URL flags.
- `act`: an in-page expression that runs after the page is ready.
- `wait`: milliseconds to wait after `act`.
- `expect(page, c)`: own assertions.
- `schemes`: for example `['light']`.
- `viewports`: names of the viewports to run.
- `full`: a full-page screenshot.
- `mockOnly`: skipped against a real server.
- `allowConsole`: regular expressions of expected console messages.

## Theme

`theme.css` defines the tokens (`--ui-paper`, `--ui-surface`, `--ui-ink`, `--ui-muted`, `--ui-accent`,
`--ui-warn*`, `--ui-danger*`, `--ui-ok*`, tile colours, sizes) for light and dark mode. It maps Bootstrap's
variables onto them, so Bootstrap CSS can be used where it helps (for example utilities). Bootstrap JS is not
used. The components use their own `ui-` classes, so they do not clash with the layout editor's `.btn` and
`.badge`. The appearance (system, light or dark) is chosen on the Konto page and stored per device.
