// The server endpoints the start page reads and writes. All of them belong to other areas (core status, meal plan,
// to-dos, waste); the start page only aggregates them and never has an endpoint of its own.

const enc = (v) => encodeURIComponent(String(v));
const ZONE = /^([A-Za-z]+(\/[A-Za-z0-9_+-]+)+|UTC)$/;

/** GET /api/admin/status: {targets: [{id, name, state, flags, battery, charging, lastSeen, …}], dataSources}. */
export const status = (api, signal) => api.request('GET', '/api/admin/status', { signal });

/** Pages of a device (for the "Erste Schritte" progress). */
export const pages = (api, targetId, signal) => api.request('GET', `/api/admin/targets/${enc(targetId)}/pages`, { signal });

/** The meal plan's current week in the household's zone. */
export const mealWeek = (api, zone, signal) => api.request('GET', '/api/admin/mealplan/weeks/current',
  { query: zone && ZONE.test(zone) ? { zone } : undefined, signal });

export const saveMeal = (api, date, slotId, text, notes) =>
  api.request('PUT', `/api/admin/mealplan/entries/${enc(date)}/${enc(slotId)}`, { body: { text, notes: notes || null } });

export const deleteMeal = (api, date, slotId) => api.request('DELETE', `/api/admin/mealplan/entries/${enc(date)}/${enc(slotId)}`);

export const mealSuggestions = (api, q, signal) => api.request('GET', '/api/admin/mealplan/suggestions', { query: { q, limit: '6' }, signal });

/** Copies `from` onto `week` (policy fail | skip-existing | overwrite). */
export const copyWeek = (api, week, from, policy) =>
  api.request('POST', `/api/admin/mealplan/weeks/${enc(week)}/copy`, { body: { from, policy } });

/** Open to-dos of every person and the household. */
export const openTodos = (api, signal) => api.request('GET', '/api/admin/todos', { query: { status: 'open' }, signal });

export const setTodoDone = (api, item, done) =>
  api.request('PUT', `/api/admin/todos/${enc(item.id)}/done`, { body: { done, version: item.version } });

export const createTodo = (api, body) => api.request('POST', '/api/admin/todos', { body });

/** The next pickups (rules applied, hidden types left out). */
export const upcomingWaste = (api, lang, signal) => api.request('GET', '/api/admin/waste/upcoming', { query: { days: '14', locale: lang }, signal });
