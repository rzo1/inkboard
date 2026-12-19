// Section "Layout-Editor" (editor). STUB from the UI foundation: the layout editor stays its own page
// (editor/index.html, unchanged behaviour); the section builder turns this page into the entry point (device list ->
// editor) and gives /editor/ the Inkboard header through ui/core/chrome.js + ui/chrome.css + ui/tokens.css
// (ui/README.md "The layout editor"; never Bootstrap or the shell CSS on the editor page).
import { emptyState } from '../components/index.js';

export const routes = {
  '': (ctx) => {
    const body = ctx.page({ title: ctx.t('nav.editor') });
    body.append(emptyState({ icon: 'columns-gap', title: ctx.t('editor.stub.title'), text: ctx.t('editor.stub.text'),
      action: { label: ctx.t('editor.stub.open'), href: '../editor/', icon: 'box-arrow-up-right' } }));
  },
};
