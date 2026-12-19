// Pointer drag reorder for one list of open to-dos (mouse, touch and pen through Pointer Events). The drag starts only
// on the handle (`[data-grip]`, touch-action: none), so scrolling the list with a finger keeps working. The row moves
// with the pointer; when its centre passes a neighbour's centre the rows swap in the DOM. On release `onDrop(newIds,
// oldIds, id)` runs (it saves the order; the list is drawn again afterwards). Escape or pointercancel restores the
// old order. Keyboard and screen reader users reorder with "Nach oben / Nach unten" in the item sheet (WCAG 2.5.7).
//
// Near the top or bottom edge of the visible part of the page (`edges()`: below the app bar, above the quick-add bar
// and the tab bar) the page scrolls while the row is held, so a long list can be reordered in one gesture on a phone
// (the handle has touch-action: none, the finger cannot scroll itself). Positions are kept in page coordinates, so
// the swaps stay right while the page scrolls.
//
// Possible promotion candidate for components/ (photos and playlists reorder too).

/** Height (px) of the zone at each edge in which the page scrolls during a drag, and the fastest step per frame. */
export const EDGE_ZONE = 72;
export const EDGE_MAX_STEP = 18;

/**
 * Scroll step (px per frame) for a pointer at viewport y while dragging: negative near the top edge, positive near
 * the bottom edge, faster the deeper in the zone (and beyond the edge), 0 in between. Pure, unit tested.
 * @param {number} y pointer clientY
 * @param {{top: number, bottom: number}} edges visible part of the viewport (clientY of its top and bottom)
 */
export function edgeScrollStep(y, { top, bottom }, zone = EDGE_ZONE, max = EDGE_MAX_STEP) {
  if (!Number.isFinite(y) || !(bottom > top)) return 0;
  const z = Math.min(zone, (bottom - top) / 3);
  const speed = (depth) => Math.max(1, Math.round(max * Math.min(1, depth / z)));
  if (y < top + z) return -speed(top + z - y);
  if (y > bottom - z) return speed(y - (bottom - z));
  return 0;
}

/**
 * @param {HTMLElement} listEl the <ul>; rows are its <li> children with data-id
 * @param {{onDrop: (newIds: string[], oldIds: string[], id: string) => void, signal?: AbortSignal,
 *   edges?: () => {top: number, bottom: number}}} o edges: the visible part of the viewport (default: all of it)
 * @returns {() => void} detach
 */
export function enableDragReorder(listEl, o) {
  let drag = null;
  const win = listEl.ownerDocument.defaultView;
  const edges = () => o.edges?.() ?? { top: 0, bottom: win.innerHeight };
  const ids = () => [...listEl.children].map((li) => li.dataset.id).filter(Boolean);

  function finish(commit) {
    if (!drag) return;
    const d = drag;
    drag = null;
    if (d.raf) win.cancelAnimationFrame(d.raf);
    d.li.classList.remove('is-dragging');
    d.li.style.removeProperty('transform');
    listEl.classList.remove('is-reordering');
    d.doc.removeEventListener('keydown', onKey, true);
    if (!commit) {
      // back to the old order
      for (const id of d.oldIds) {
        const li = [...listEl.children].find((x) => x.dataset.id === id);
        if (li) listEl.append(li);
      }
      return;
    }
    const newIds = ids();
    if (newIds.join('\n') !== d.oldIds.join('\n')) o.onDrop(newIds, d.oldIds, d.li.dataset.id);
  }

  function onKey(e) {
    if (e.key === 'Escape' && drag) {
      e.preventDefault();
      e.stopPropagation();
      finish(false);
    }
  }

  function onDown(e) {
    const grip = e.target.closest?.('[data-grip]');
    if (!grip || !listEl.contains(grip) || drag) return;
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    const li = grip.closest('li');
    if (!li || li.parentElement !== listEl) return;
    e.preventDefault();
    try {
      grip.setPointerCapture?.(e.pointerId);
    } catch {
      // a synthetic or already released pointer: the events still bubble to the list
    }
    const r = li.getBoundingClientRect();
    // page coordinates (clientY + scrollY): they stay valid while the page scrolls under the held row
    drag = { li, grip, pointerId: e.pointerId, startY: e.clientY + win.scrollY, centre: r.top + win.scrollY + r.height / 2, offset: 0,
      clientY: e.clientY, raf: 0, oldIds: ids(), doc: listEl.ownerDocument };
    li.classList.add('is-dragging');
    listEl.classList.add('is-reordering');
    drag.doc.addEventListener('keydown', onKey, true);
  }

  /** Moves the held row to the pointer (drag.clientY) and swaps it with a passed neighbour. */
  function follow() {
    const dy = drag.clientY + win.scrollY - drag.startY;
    const { li } = drag;
    // swap with the neighbour whose centre the dragged row's centre passed
    const centre = drag.centre + dy;
    const prev = li.previousElementSibling;
    const next = li.nextElementSibling;
    const mid = (el) => {
      const r = el.getBoundingClientRect();
      return r.top + win.scrollY + r.height / 2;
    };
    if (prev && centre < mid(prev)) {
      const h = prev.getBoundingClientRect().height;
      listEl.insertBefore(li, prev);
      drag.offset -= h;
    } else if (next && centre > mid(next)) {
      const h = next.getBoundingClientRect().height;
      listEl.insertBefore(next, li);
      drag.offset += h;
    }
    li.style.setProperty('transform', `translateY(${Math.round(dy - drag.offset)}px)`);
  }

  /** One frame of edge scrolling; runs while the pointer stays in an edge zone and the page can still scroll. */
  function scrollFrame() {
    if (!drag) return;
    drag.raf = 0;
    const step = edgeScrollStep(drag.clientY, edges());
    if (!step) return;
    const before = win.scrollY;
    win.scrollBy(0, step);
    if (win.scrollY === before) return;
    follow();
    drag.raf = win.requestAnimationFrame(scrollFrame);
  }

  function onMove(e) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    e.preventDefault();
    drag.clientY = e.clientY;
    follow();
    if (!drag.raf && edgeScrollStep(drag.clientY, edges())) drag.raf = win.requestAnimationFrame(scrollFrame);
  }

  function onUp(e) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    finish(e.type === 'pointerup');
  }

  listEl.addEventListener('pointerdown', onDown);
  listEl.addEventListener('pointermove', onMove);
  listEl.addEventListener('pointerup', onUp);
  listEl.addEventListener('pointercancel', onUp);
  const detach = () => {
    finish(false);
    listEl.removeEventListener('pointerdown', onDown);
    listEl.removeEventListener('pointermove', onMove);
    listEl.removeEventListener('pointerup', onUp);
    listEl.removeEventListener('pointercancel', onUp);
  };
  o.signal?.addEventListener('abort', detach, { once: true });
  return detach;
}
