// A card of the start page that loads its own data: skeleton while loading, the card's content, or an error with
// "Erneut versuchen". Every card loads on its own, so one failing area (a module that is down) never blanks the page.
// A 404 means the area is not installed: the card is left out.

import { h, icon, skeleton, errorState } from '../../components/index.js';

/**
 * The frame of a card: heading with icon and a link at the right, and the body to fill.
 * @param {{id: string, title: string, icon: string, link?: {href: string, label: string, ariaLabel?: string}, class?: string}} o
 * @returns {{section: HTMLElement, body: HTMLElement}}
 */
export function cardFrame(o) {
  const headId = `${o.id}-title`;
  const body = h('div', { class: 'start-card-body' });
  const section = h('section', { class: ['ui-card', 'start-card', o.class], id: o.id, 'aria-labelledby': headId },
    h('div', { class: 'ui-card-head' },
      h('h2', { id: headId, tabindex: '-1' }, icon(o.icon), h('span', { text: o.title })),
      o.link ? h('a', { href: o.link.href, class: 'start-card-link', 'aria-label': o.link.ariaLabel }, h('span', { text: o.link.label }), icon('chevron-right')) : null),
    body);
  return { section, body };
}

/**
 * Loads `load()` into `body` and draws it with `draw(data)`.
 * @param {object} ctx page context (its signal ends the load when the user leaves)
 * @param {HTMLElement} body
 * @param {() => Promise<any>} load
 * @param {(data: any) => any} draw
 * @param {{rows?: number, onMissing?: Function, quiet?: boolean}} [o] quiet: keep the current content while reloading
 * @returns {Promise<boolean>} true when drawn
 */
export async function loadCard(ctx, body, load, draw, o = {}) {
  if (ctx.signal.aborted) {
    // a late refresh (undo in a toast, a sheet that stayed open) of a render that ctx.rerender() replaced (a new
    // day): this card is gone, so the page on screen is drawn again; a page the user has left stays untouched
    const live = ctx.current?.();
    if (live && live !== ctx) await live.rerender();
    return false;
  }
  if (!o.quiet || !body.childElementCount) body.replaceChildren(skeleton({ rows: o.rows ?? 2 }));
  body.setAttribute('aria-busy', 'true');
  try {
    const data = await load();
    if (ctx.signal.aborted) return false;
    // a reload must not throw the keyboard focus out of the card: refocus the control with the same id
    const active = body.ownerDocument.activeElement;
    const focusId = active && body.contains(active) && active.id ? active.id : null;
    body.replaceChildren();
    await draw(data);
    if (focusId) {
      const again = body.querySelector(`#${CSS.escape(focusId)}`);
      (again ?? body.closest('.start-card')?.querySelector('.ui-card-head h2'))?.focus?.({ preventScroll: true });
    }
    return true;
  } catch (err) {
    if (ctx.signal.aborted || err?.name === 'AbortError') return false;
    if (err?.kind === 'unauthorized' || err?.kind === 'password_change_required') return false;
    if (err?.kind === 'not_found' && o.onMissing) {
      o.onMissing();
      return false;
    }
    if (!err?.kind) console.error(err);
    body.replaceChildren(errorState({ error: err, onRetry: () => loadCard(ctx, body, load, draw, { ...o, quiet: false }) }));
    return false;
  } finally {
    body.removeAttribute('aria-busy');
  }
}
