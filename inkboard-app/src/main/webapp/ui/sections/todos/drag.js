// Pointer drag reorder for one list of open to-dos (mouse, touch and pen through Pointer Events). The drag starts only
// on the handle (`[data-grip]`, touch-action: none), so scrolling the list with a finger keeps working. The row moves
// with the pointer; when its centre passes a neighbour's centre the rows swap in the DOM. On release `onDrop(newIds,
// oldIds, id)` runs (it saves the order; the list is drawn again afterwards). Escape or pointercancel restores the
// old order. Keyboard and screen reader users reorder with "Nach oben / Nach unten" in the item sheet (WCAG 2.5.7).
//
// Possible promotion candidate for components/ (photos and playlists reorder too).

/**
 * @param {HTMLElement} listEl the <ul>; rows are its <li> children with data-id
 * @param {{onDrop: (newIds: string[], oldIds: string[], id: string) => void, signal?: AbortSignal}} o
 * @returns {() => void} detach
 */
export function enableDragReorder(listEl, o) {
  let drag = null;
  const ids = () => [...listEl.children].map((li) => li.dataset.id).filter(Boolean);

  function finish(commit) {
    if (!drag) return;
    const d = drag;
    drag = null;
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
    drag = { li, grip, pointerId: e.pointerId, startY: e.clientY, centre: r.top + r.height / 2, offset: 0, oldIds: ids(), doc: listEl.ownerDocument };
    li.classList.add('is-dragging');
    listEl.classList.add('is-reordering');
    drag.doc.addEventListener('keydown', onKey, true);
  }

  function onMove(e) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    e.preventDefault();
    const dy = e.clientY - drag.startY;
    const { li } = drag;
    // swap with the neighbour whose centre the dragged row's centre passed
    const centre = drag.centre + dy;
    const prev = li.previousElementSibling;
    const next = li.nextElementSibling;
    const mid = (el) => {
      const r = el.getBoundingClientRect();
      return r.top + r.height / 2;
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
