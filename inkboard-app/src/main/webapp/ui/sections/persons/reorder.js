// Reordering of a list by a handle: pointer drag (mouse, pen, touch), arrow keys on the focused handle, and a tap
// on the handle for an action sheet (Nach oben / Nach unten / An den Anfang / Ans Ende). Local to the persons
// section (a promotion candidate for the shared components: the to-dos and the playlist need the same).
//
// The list is a <ul> whose <li> carry data-id and contain one handle button (selector `handle`). The controller
// moves the <li> in the DOM and calls `onMove(ids, movedId)` once per finished move with the new order.

const DRAG_THRESHOLD = 6;
const MAX_SCROLL_STEP = 18; // px per frame at the very edge

/**
 * Auto-scroll speed while dragging: px per frame, negative = up. Within an edge zone (15 % of the visible height,
 * 48..120 px; deep enough for the bottom tab bar on phones) the speed grows towards the edge; 0 elsewhere.
 * @param {number} y pointer position (viewport px)
 * @param {number} top visible top of the scroll area
 * @param {number} bottom visible bottom of the scroll area
 */
export function edgeScrollSpeed(y, top, bottom) {
  const height = bottom - top;
  if (!(height > 0)) return 0;
  const zone = Math.max(48, Math.min(120, height * 0.15));
  const depth = y < top + zone ? -(top + zone - y) : y > bottom - zone ? y - (bottom - zone) : 0;
  if (!depth) return 0;
  const step = Math.max(2, Math.ceil(MAX_SCROLL_STEP * Math.min(1, Math.abs(depth) / zone)));
  return Math.sign(depth) * step;
}

/** The element that scrolls the list: the nearest scrollable ancestor, else the document. */
function scrollerOf(el) {
  for (let p = el.parentElement; p && p !== document.body && p !== document.documentElement; p = p.parentElement) {
    const oy = getComputedStyle(p).overflowY;
    if ((oy === 'auto' || oy === 'scroll') && p.scrollHeight > p.clientHeight) return p;
  }
  return document.scrollingElement ?? document.documentElement;
}

/**
 * @param {object} o
 * @param {HTMLElement} o.list the <ul>
 * @param {string} o.handle selector of the handle inside an item
 * @param {(ids: string[], movedId: string) => void} o.onMove after a move (drag end, key, sheet action)
 * @param {(item: HTMLElement) => void} [o.onTap] tap/click on a handle without dragging
 * @returns {{destroy: Function, move: (id: string, to: number) => void, ids: () => string[]}}
 */
export function makeReorderable(o) {
  const { list } = o;
  const items = () => [...list.children].filter((li) => li.dataset.id !== undefined);
  const ids = () => items().map((li) => li.dataset.id);
  let drag = null;
  let suppressClick = false;

  function move(id, to) {
    const all = items();
    const from = all.findIndex((li) => li.dataset.id === id);
    if (from < 0) return;
    const target = Math.max(0, Math.min(all.length - 1, to));
    if (target === from) return;
    const li = all[from];
    const rest = all.filter((x) => x !== li);
    if (target >= rest.length) list.append(li);
    else list.insertBefore(li, rest[target]);
    o.onMove(ids(), id);
  }

  function onPointerDown(e) {
    const handle = e.target.closest?.(o.handle);
    if (!handle || !list.contains(handle) || e.button > 0 || drag) return;
    const li = handle.closest('li');
    drag = { li, handle, pointerId: e.pointerId, startY: e.clientY, anchorY: e.clientY, y: e.clientY, active: false, before: ids(), frame: 0 };
    try {
      handle.setPointerCapture(e.pointerId);
    } catch {
      // capture is best effort (synthetic events in tests)
    }
  }

  function onPointerMove(e) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    const y = e.clientY;
    if (!drag.active) {
      if (Math.abs(y - drag.startY) < DRAG_THRESHOLD) return;
      drag.active = true;
      drag.li.classList.add('is-dragging');
      list.classList.add('is-sorting');
    }
    e.preventDefault();
    drag.y = y;
    reposition();
    if (!drag.frame) drag.frame = requestAnimationFrame(autoScroll);
  }

  // Near the top or bottom edge the list scrolls on its own (also while the finger rests there), so a row can be
  // dragged to any position of a list longer than the screen.
  function autoScroll() {
    if (!drag?.active) return;
    drag.frame = 0;
    const scroller = scrollerOf(list);
    const doc = scroller === document.scrollingElement || scroller === document.documentElement;
    const r = doc ? { top: 0, bottom: window.innerHeight } : scroller.getBoundingClientRect();
    const top = Math.max(0, r.top);
    const bottom = Math.min(window.innerHeight, r.bottom);
    const speed = edgeScrollSpeed(drag.y, top, bottom);
    if (!speed) return;
    const before = scroller.scrollTop;
    scroller.scrollTop = before + speed;
    const delta = scroller.scrollTop - before;
    if (delta) {
      // the row's untransformed place moved with the content: keep it under the pointer
      drag.anchorY -= delta;
      reposition();
    }
    drag.frame = requestAnimationFrame(autoScroll);
  }

  function reposition() {
    const y = drag.y;
    // swap with a neighbour once the pointer passes its middle; keep the row under the finger
    for (;;) {
      const li = drag.li;
      const top = li.offsetTop;
      const prev = li.previousElementSibling;
      const next = li.nextElementSibling;
      if (prev && y < rectMid(prev)) {
        list.insertBefore(li, prev);
      } else if (next && y > rectMid(next)) {
        list.insertBefore(next, li);
      } else {
        break;
      }
      drag.anchorY += li.offsetTop - top;
    }
    drag.li.style.transform = `translateY(${Math.round(y - drag.anchorY)}px)`;
  }

  function rectMid(el) {
    const r = el.getBoundingClientRect();
    return r.top + r.height / 2;
  }

  function finish(cancelled) {
    if (!drag) return;
    const d = drag;
    drag = null;
    if (d.frame) cancelAnimationFrame(d.frame);
    try {
      d.handle.releasePointerCapture(d.pointerId);
    } catch {
      // already released
    }
    d.li.style.removeProperty('transform');
    if (!d.li.getAttribute('style')) d.li.removeAttribute('style');
    d.li.classList.remove('is-dragging');
    list.classList.remove('is-sorting');
    if (!d.active) return;
    suppressClick = true;
    setTimeout(() => {
      suppressClick = false;
    }, 0);
    if (cancelled) {
      // back to the order before the drag
      const byId = new Map(items().map((li) => [li.dataset.id, li]));
      for (const id of d.before) list.append(byId.get(id));
      return;
    }
    const now = ids();
    if (now.join('\u0000') !== d.before.join('\u0000')) o.onMove(now, d.li.dataset.id);
    d.handle.focus({ preventScroll: true });
  }

  const onPointerUp = (e) => drag && e.pointerId === drag.pointerId && finish(false);
  const onPointerCancel = (e) => drag && e.pointerId === drag.pointerId && finish(true);

  function onClick(e) {
    const handle = e.target.closest?.(o.handle);
    if (!handle || !list.contains(handle)) return;
    if (suppressClick) {
      e.preventDefault();
      return;
    }
    o.onTap?.(handle.closest('li'));
  }

  function onKeyDown(e) {
    const handle = e.target.closest?.(o.handle);
    if (!handle || !list.contains(handle) || e.altKey || e.ctrlKey || e.metaKey) return;
    const li = handle.closest('li');
    const index = items().indexOf(li);
    const last = items().length - 1;
    const to = { ArrowUp: index - 1, ArrowDown: index + 1, Home: 0, End: last }[e.key];
    if (to === undefined) return;
    e.preventDefault();
    if (to < 0 || to > last || to === index) return;
    move(li.dataset.id, to);
    li.querySelector(o.handle)?.focus({ preventScroll: false });
  }

  list.addEventListener('pointerdown', onPointerDown);
  list.addEventListener('pointermove', onPointerMove);
  list.addEventListener('pointerup', onPointerUp);
  list.addEventListener('pointercancel', onPointerCancel);
  list.addEventListener('click', onClick);
  list.addEventListener('keydown', onKeyDown);
  return {
    move,
    ids,
    destroy() {
      finish(true);
      list.removeEventListener('pointerdown', onPointerDown);
      list.removeEventListener('pointermove', onPointerMove);
      list.removeEventListener('pointerup', onPointerUp);
      list.removeEventListener('pointercancel', onPointerCancel);
      list.removeEventListener('click', onClick);
      list.removeEventListener('keydown', onKeyDown);
    },
  };
}
