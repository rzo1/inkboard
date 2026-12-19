// The header for pages outside the /ui/ shell (core/chrome.js): self-contained, so the layout editor can show the
// Inkboard chrome without ui/index.html's DOM and without Bootstrap (adversary finding "two CSS worlds").
import { ok, equal, skip } from './assert.js';
import { createChromeHeader, LOGO } from '../core/chrome.js';

export const tests = {
  'the logo path is absolute and points at the iB monogram'() {
    ok(LOGO.endsWith('/icons/icon.svg'), LOGO);
    ok(LOGO.startsWith('/'));
  },
  'DOM: builds back link, logo, title and actions without the shell document'() {
    if (typeof document === 'undefined') skip('needs a DOM');
    const action = document.createElement('button');
    action.textContent = 'Vorschau';
    const header = createChromeHeader({ title: '<b>Küche</b>', back: { href: '../ui/#/editor', label: 'Inkboard' }, actions: [action] });
    const el = header.element;
    equal(el.tagName, 'HEADER');
    ok(el.classList.contains('ui-chrome'));
    equal(el.querySelector('h1 .ui-chrome-title').textContent, '<b>Küche</b>', 'the title is text, never HTML');
    equal(el.querySelector('h1 b'), null);
    equal(el.querySelector('a.ui-chrome-back').getAttribute('href'), '../ui/#/editor');
    equal(el.querySelector('a.ui-chrome-back').textContent, 'Inkboard');
    equal(el.querySelector('img.ui-chrome-logo').getAttribute('alt'), '');
    ok(el.querySelector('.ui-chrome-end').contains(action));
    header.setTitle('Flur');
    equal(el.querySelector('.ui-chrome-title').textContent, 'Flur');
    header.setBack(null);
    equal(el.querySelector('a.ui-chrome-back'), null);
    header.setActions([]);
    equal(el.querySelector('.ui-chrome-end').children.length, 0);
  },
};
