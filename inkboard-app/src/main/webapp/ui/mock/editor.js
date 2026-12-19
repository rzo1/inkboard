// Mock endpoints of the section "Layout-Editor" (editor) for ?mock=1 (ui/core/mock.js loads every section's file).
// The section only reads what the layout editor's own mock backend already serves (editor/mock-api.js: targets,
// pages, layouts, playlists, previews), so it registers no endpoints of its own. Its state lists what it shows.

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  mock.state.editor = {
    /** the targets whose pages the entry list shows (the editor backend's, synthetic: Küche, Flur) */
    get targets() {
      return mock.targets;
    },
  };
}
