// gridstack wrapper. The editor's widget array is the source of truth; this view mirrors it and reports
// geometry changes. Grid: 12 columns, fixed rows from the target aspect ratio, cell height from the frame width.

import { h, render } from '../lib/dom.js';
import { screenLayout } from './grid-math.js';
import { nudge } from './layout-model.js';

/**
 * @param {object} o
 * @param {HTMLElement} o.gridEl  the .grid-stack element
 * @param {HTMLElement} o.frameEl wrapper whose width/height limit the canvas
 * @param {HTMLElement} o.canvasEl the Kindle canvas (contains the grid and the footer band)
 * @param {HTMLElement} o.footerEl the footer band (reserved area, G1)
 * @param {Function} o.GridStack  window.GridStack (vendored)
 * @param {object} o.i18n
 * @param {(cid: string) => object|undefined} o.getWidget
 * @param {() => object[]} o.getWidgets
 * @param {(typeId: string) => object|undefined} o.getType
 * @param {(changes: {cid, x, y, w, h}[]) => void} o.onGeometry
 * @param {(cid: string|null) => void} o.onSelect
 * @param {(cid: string) => void} o.onRemove
 * @param {(typeId: string, rect: {x,y,w,h}) => void} o.onDropNew
 * @param {() => boolean} [o.limitHeight] fit the grid into the viewport height (desktop)
 */
export function createGridView(o) {
  const { gridEl, frameEl, GridStack, i18n } = o;
  let spec = null;
  let grid = null;
  let selected = null;
  let suppress = false;
  const t = i18n.t;

  function init(newSpec) {
    spec = newSpec;
    if (grid) {
      grid.destroy(false);
      render(gridEl);
    }
    grid = GridStack.init(
      {
        column: spec.columns,
        row: spec.rows,
        maxRow: spec.rows,
        minRow: spec.rows,
        cellHeight: 40,
        margin: 2,
        mode: 'float',
        animate: false,
        acceptWidgets: (el) => el.classList.contains('palette-draggable'),
        handle: '.widget-grip',
        alwaysShowResizeHandle: true,
        resizable: { handles: 'se' },
        draggable: { handle: '.widget-grip', scroll: true },
      },
      gridEl,
    );
    grid.on('change', (_e, nodes) => {
      if (suppress || !nodes) return;
      const changes = nodes
        .filter((n) => n.el?.dataset.cid)
        .map((n) => ({ cid: n.el.dataset.cid, x: n.x, y: n.y, w: n.w, h: n.h }));
      if (changes.length) o.onGeometry(changes);
      for (const c of changes) updateLabel(c.cid);
    });
    grid.on('dropped', (_e, _prev, node) => {
      const el = node?.el;
      const typeId = el?.dataset.type;
      const rect = node ? { x: node.x, y: node.y, w: node.w, h: node.h } : null;
      // replace gridstack's clone of the palette button by a real widget
      setTimeout(() => {
        if (el) {
          suppress = true;
          grid.removeWidget(el, true, false);
          suppress = false;
        }
        if (typeId && rect) o.onDropNew(typeId, rect);
      }, 0);
    });
    resize();
  }

  function resize() {
    if (!grid || !spec) return;
    const BORDER = 4; // canvas border, left + right
    const maxW = frameEl.clientWidth - BORDER;
    const top = frameEl.getBoundingClientRect().top;
    const maxH = o.limitHeight && o.limitHeight() ? Math.max(240, window.innerHeight - top - 24 - BORDER) : 0;
    // the canvas has the Kindle's proportions; the grid covers only the content rectangle, the footer band is reserved
    const L = screenLayout(maxW, maxH, spec);
    const { canvasEl, footerEl } = o;
    canvasEl.style.width = `${L.canvas.width}px`;
    canvasEl.style.height = `${L.canvas.height}px`;
    Object.assign(gridEl.style, {
      position: 'absolute',
      left: `${L.content.x}px`,
      top: `${L.content.y}px`,
      width: `${L.content.width}px`,
    });
    if (L.footer) {
      footerEl.hidden = false;
      Object.assign(footerEl.style, { top: `${L.footer.y}px`, height: `${L.footer.height}px` });
      footerEl.dataset.position = spec.footer.position;
    } else {
      footerEl.hidden = true;
    }
    grid.cellHeight(L.cellHeight);
  }

  function itemOptions(w) {
    const type = o.getType(w.type);
    const min = type?.minSize ?? { w: 1, h: 1 };
    const max = type?.maxSize ?? null;
    return {
      id: w.cid,
      x: w.x,
      y: w.y,
      w: w.w,
      h: w.h,
      minW: Math.min(min.w, spec.columns),
      minH: Math.min(min.h, spec.rows),
      maxW: max ? Math.min(max.w, spec.columns) : spec.columns,
      maxH: max ? Math.min(max.h, spec.rows) : spec.rows,
    };
  }

  function fillContent(el, w) {
    el.dataset.cid = w.cid;
    const content = el.querySelector('.grid-stack-item-content');
    const type = o.getType(w.type);
    const name = type ? i18n.pick(type.name) : t('grid.unknownType', { type: w.type });
    // The grip is a small overlay in the top-left corner (not a strip), so even a 1-row widget keeps a tappable body.
    // Tapping the grip without moving selects the widget too.
    const grip = h('div', { class: 'widget-grip', 'aria-hidden': 'true', title: t('grid.dragHandle') }, h('span', { class: 'grip-dots' }));
    let down = null;
    let pressTimer = 0;
    const endPress = () => {
      clearTimeout(pressTimer);
      el.classList.remove('long-press-ready');
    };
    grip.addEventListener('pointerdown', (e) => {
      down = { x: e.clientX, y: e.clientY };
      // touch drag starts after a long press (~300 ms): show when it is armed
      if (e.pointerType === 'touch') pressTimer = setTimeout(() => el.classList.add('long-press-ready'), 300);
    });
    grip.addEventListener('pointermove', (e) => {
      if (down && !el.classList.contains('long-press-ready') && (Math.abs(e.clientX - down.x) >= 6 || Math.abs(e.clientY - down.y) >= 6)) endPress();
    });
    grip.addEventListener('pointerup', (e) => {
      if (down && Math.abs(e.clientX - down.x) < 6 && Math.abs(e.clientY - down.y) < 6) o.onSelect(w.cid);
      down = null;
      endPress();
    });
    grip.addEventListener('pointercancel', () => {
      down = null;
      endPress();
    });
    render(
      content,
      grip,
      h(
        'div',
        {
          class: 'widget-body',
          role: 'button',
          tabindex: '0',
          'aria-pressed': String(selected === w.cid),
          'aria-describedby': 'grid-help',
          'aria-description': t('grid.touchHelp'),
          onclick: () => o.onSelect(w.cid),
          onkeydown: (e) => onKey(e, w.cid),
        },
        h('span', { class: 'widget-name', text: name }),
        h('span', { class: 'widget-size' }),
      ),
      h('button', {
        type: 'button',
        class: 'widget-remove',
        'aria-label': t('grid.removeNamed', { name }),
        title: t('grid.remove'),
        text: '×',
        onclick: (e) => {
          e.stopPropagation();
          o.onRemove(w.cid);
        },
      }),
    );
    el.classList.toggle('is-unknown', !type);
    el.classList.toggle('is-selected', selected === w.cid);
    updateLabel(w.cid);
  }

  function updateLabel(cid) {
    const el = elFor(cid);
    const w = o.getWidget(cid);
    if (!el || !w) return;
    const type = o.getType(w.type);
    const name = type ? i18n.pick(type.name) : t('grid.unknownType', { type: w.type });
    const body = el.querySelector('.widget-body');
    const size = el.querySelector('.widget-size');
    if (size) size.textContent = `${w.w}×${w.h}`;
    if (body) body.setAttribute('aria-label', t('grid.widgetLabel', { name, x: w.x + 1, y: w.y + 1, w: w.w, h: w.h }));
  }

  function elFor(cid) {
    return gridEl.querySelector(`.grid-stack-item[data-cid="${CSS.escape(cid)}"]`);
  }

  function onKey(e, cid) {
    const delta = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key];
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      o.onSelect(cid);
      return;
    }
    if (e.key === 'Delete' || e.key === 'Backspace') {
      e.preventDefault();
      o.onRemove(cid);
      return;
    }
    if (!delta) return;
    e.preventDefault();
    const w = o.getWidget(cid);
    const type = o.getType(w.type);
    const move = e.shiftKey ? { dw: delta[0], dh: delta[1] } : { dx: delta[0], dy: delta[1] };
    const r = nudge(o.getWidgets(), cid, move, spec.columns, spec.rows, type?.minSize);
    if (!r) {
      o.onBlocked?.(cid);
      return;
    }
    update(cid, r);
    o.onGeometry([{ cid, ...r }]);
    updateLabel(cid);
    elFor(cid)?.querySelector('.widget-body')?.focus();
  }

  function load(widgets) {
    suppress = true;
    // remove one by one: removeAll() inside a batch left stale items behind (gridstack 14.1.1)
    for (const el of grid.getGridItems()) grid.removeWidget(el, true, false);
    for (const el of gridEl.querySelectorAll('.grid-stack-item')) el.remove();
    grid.batchUpdate();
    for (const w of widgets) add(w, { inBatch: true });
    grid.batchUpdate(false);
    suppress = false;
  }

  function add(w, { inBatch = false } = {}) {
    if (!inBatch) suppress = true;
    const el = grid.addWidget(itemOptions(w));
    fillContent(el, w);
    if (!inBatch) suppress = false;
    return el;
  }

  function update(cid, rect) {
    const el = elFor(cid);
    if (!el) return;
    suppress = true;
    grid.update(el, rect);
    suppress = false;
  }

  function remove(cid) {
    const el = elFor(cid);
    if (!el) return;
    suppress = true;
    grid.removeWidget(el, true, false);
    suppress = false;
  }

  function select(cid) {
    selected = cid;
    for (const el of gridEl.querySelectorAll('.grid-stack-item')) {
      const on = el.dataset.cid === cid;
      el.classList.toggle('is-selected', on);
      el.querySelector('.widget-body')?.setAttribute('aria-pressed', String(on));
    }
  }

  /** Re-renders labels (language switch) without touching geometry. */
  function relabel() {
    for (const w of o.getWidgets()) {
      const el = elFor(w.cid);
      if (el) fillContent(el, w);
    }
  }

  /** Reads the geometry gridstack actually applied (it may have pushed widgets). */
  function readGeometry() {
    return grid.engine.nodes.filter((n) => n.el?.dataset.cid).map((n) => ({ cid: n.el.dataset.cid, x: n.x, y: n.y, w: n.w, h: n.h }));
  }

  return {
    init,
    resize,
    load,
    add,
    update,
    remove,
    select,
    relabel,
    readGeometry,
    focusWidget: (cid) => elFor(cid)?.querySelector('.widget-body')?.focus(),
    setupDragIn(selector) {
      GridStack.setupDragIn(selector, { appendTo: 'body', helper: 'clone' });
    },
    get spec() {
      return spec;
    },
  };
}
