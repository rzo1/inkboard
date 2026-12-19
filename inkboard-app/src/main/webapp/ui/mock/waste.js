// Mock endpoints of the section "Müllabfuhr" (waste) for ?mock=1 (ui/core/mock.js loads every section's file).
// Register the endpoints this section calls, with synthetic data only, e.g.
//   mock.route('GET', '/api/admin/waste/items', () => mock.state.waste.items);
// Respect mock.fresh (?fresh=1: an empty installation) and use mock.now() as the clock.

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  mock.state.waste = {};
}
