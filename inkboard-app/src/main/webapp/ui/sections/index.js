// Section registry of the admin UI: the information architecture (docs: ui/README.md "Sections").
// STATIC on purpose: every section exists from the start, so section builders never edit this file. A section is
// reached at '#/<route>[/<sub>…]' and implemented in ui/sections/<id>.js (+ <id>.css, messages/<id>.<lang>.json,
// mock/<id>.js, tests/<id>.test.js, scripts/ui-checks/<id>.mjs).
//
//   id        file name stem and i18n namespace (all keys of messages/<id>.*.json start with '<id>.')
//   route     first hash segment
//   group     IA group: 'start' | 'content' | 'display' | 'household' | 'settings'
//   icon      sprite icon (vendor/bootstrap-icons/sprite.svg)
//   tone      colour of the icon tile in "Mehr"
//   titleKey  title in the shell (common messages; the shell needs it before the section is loaded)
//   tab       shown in the phone tab bar (with tabKey as the short label)
//   legacy    hash of the old admin app ('/#/<legacy>'), for "open the old view" links during the migration

/** IA groups in display order (sidebar and "Mehr"). `titleKey` null = no heading (Start, Einstellungen). */
export const GROUPS = [
  { id: 'start', titleKey: null },
  { id: 'content', titleKey: 'nav.group.content' },
  { id: 'display', titleKey: 'nav.group.display' },
  { id: 'household', titleKey: 'nav.group.household' },
  { id: 'settings', titleKey: null },
];

export const SECTIONS = [
  { id: 'start', route: 'start', group: 'start', icon: 'house', tone: 'gray', titleKey: 'nav.start', tab: true, tabKey: 'nav.tab.start', legacy: null },
  { id: 'meals', route: 'meals', group: 'content', icon: 'cup-hot', tone: 'orange', titleKey: 'nav.meals', tab: true, tabKey: 'nav.tab.meals', legacy: 'meals' },
  { id: 'todos', route: 'todos', group: 'content', icon: 'check2-square', tone: 'blue', titleKey: 'nav.todos', tab: true, tabKey: 'nav.tab.todos', legacy: 'todos' },
  { id: 'photos', route: 'photos', group: 'content', icon: 'images', tone: 'purple', titleKey: 'nav.photos', tab: false, legacy: 'photos' },
  { id: 'messages', route: 'messages', group: 'content', icon: 'chat-heart', tone: 'red', titleKey: 'nav.messages', tab: false, legacy: 'messages' },
  { id: 'calendar', route: 'calendar', group: 'content', icon: 'calendar3', tone: 'red', titleKey: 'nav.calendar', tab: false, legacy: 'calendars' },
  { id: 'devices', route: 'devices', group: 'display', icon: 'tablet', tone: 'accent', titleKey: 'nav.devices', tab: true, tabKey: 'nav.tab.devices', legacy: 'targets' },
  { id: 'editor', route: 'editor', group: 'display', icon: 'columns-gap', tone: 'orange', titleKey: 'nav.editor', tab: false, legacy: null },
  { id: 'persons', route: 'persons', group: 'household', icon: 'people', tone: 'blue', titleKey: 'nav.persons', tab: false, legacy: 'persons' },
  { id: 'waste', route: 'waste', group: 'household', icon: 'recycle', tone: 'green', titleKey: 'nav.waste', tab: false, legacy: 'waste' },
  { id: 'transit', route: 'transit', group: 'household', icon: 'bus-front', tone: 'blue', titleKey: 'nav.transit', tab: false, legacy: 'transit' },
  { id: 'weather', route: 'weather', group: 'household', icon: 'cloud-sun', tone: 'blue', titleKey: 'nav.weather', tab: false, legacy: 'weather' },
  { id: 'wifi', route: 'wifi', group: 'household', icon: 'wifi', tone: 'accent', titleKey: 'nav.wifi', tab: false, legacy: 'wifi' },
  { id: 'settings', route: 'settings', group: 'settings', icon: 'gear', tone: 'gray', titleKey: 'nav.settings', tab: false, legacy: 'settings' },
];

/** The phone tab bar: the three daily sections, Geräte, and "Mehr" (a core page listing everything). */
export const TABS = [
  ...SECTIONS.filter((s) => s.tab).map((s) => ({ id: s.id, route: s.route, icon: s.icon, labelKey: s.tabKey })),
  { id: 'more', route: 'more', icon: 'grid', labelKey: 'nav.tab.more' },
];

/** Core pages of the shell (not sections): handled in ui/core/, never by a section. */
export const CORE_ROUTES = ['more', 'account'];

/** The default route. */
export const DEFAULT_ROUTE = 'start';

/** Section by id (undefined if unknown). */
export function sectionById(id) {
  return SECTIONS.find((s) => s.id === id);
}
