// The Inkboard header for pages outside the /ui/ shell document (the layout editor at /editor/): back link, logo,
// title and an actions slot, styled by ui/chrome.css on the tokens of ui/tokens.css. It does not depend on the DOM
// of ui/index.html, on Bootstrap or on the admin UI's i18n: the caller passes translated labels. See ui/README.md
// "The layout editor".
//
//   import { createChromeHeader } from '../ui/core/chrome.js';
//   const header = createChromeHeader({ title: t('editor.title'), back: { href: '../ui/#/editor', label: 'Inkboard' } });
//   document.body.prepend(header.element);

import { h, icon, replace } from './dom.js';

/** URL path of the app logo (the iB monogram), resolved from this module so it works from any page. */
export const LOGO = new URL('../../icons/icon.svg', import.meta.url).pathname;

/**
 * @param {object} o
 * @param {string} o.title the page title (an h1)
 * @param {{href: string, label: string, ariaLabel?: string, onClick?: Function}|null} [o.back] the way back into the admin UI
 * @param {Node[]} [o.actions] controls at the end of the row (the page's own buttons, selects, …)
 * @param {string} [o.id] id of the header element
 * @returns {{element: HTMLElement, setTitle(text: string): void, setActions(nodes: Node[]): void, setBack(b: object|null): void}}
 */
export function createChromeHeader(o) {
  const start = h('div', { class: 'ui-chrome-start' });
  const title = h('span', { class: 'ui-chrome-title', text: o.title });
  const end = h('div', { class: 'ui-chrome-end' });
  const element = h('header', { class: 'ui-chrome', id: o.id },
    h('div', { class: 'ui-chrome-row' },
      start,
      h('h1', { class: 'ui-chrome-brand' }, h('img', { class: 'ui-chrome-logo', src: LOGO, alt: '', width: 28, height: 28 }), title),
      end));

  function setBack(b) {
    replace(start, b ? h('a', {
      class: 'ui-chrome-back', href: b.href, 'aria-label': b.ariaLabel, on: b.onClick ? { click: b.onClick } : undefined,
    }, chromeIcon('chevron-left'), h('span', { class: 'ui-chrome-back-label', text: b.label })) : null);
  }
  function setActions(nodes) {
    replace(end, ...(nodes ?? []));
  }
  function setTitle(text) {
    title.textContent = text;
  }
  setBack(o.back ?? null);
  setActions(o.actions);
  return { element, setTitle, setActions, setBack };
}

/** An icon from the shared sprite with the header's own class (shell.css's .ui-icon is not loaded on these pages). */
function chromeIcon(name) {
  const svg = icon(name);
  svg.setAttribute('class', 'ui-chrome-icon');
  return svg;
}
