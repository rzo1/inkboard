// Mock of the section "Start" (start) for ?mock=1. Synthetic data only.
//
// The start page has no endpoint of its own: it reads the endpoints of other areas (status, meal plan, to-dos,
// waste), which their sections mock (rule 7: one owner per endpoint): ui/mock/settings.js, meals.js, todos.js and
// waste.js. This file registers nothing.

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  mock.state.start = {};
}
