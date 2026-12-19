// Layout model: placement, clamping, validation, dirty tracking. Pure, tested.
// Widget (client model): { cid, id, type, x, y, w, h, config }. `cid` is a client-only key
// (stable across saves for gridstack), `id` the server id (null for unsaved widgets).

let cidCounter = 0;
export function newCid() {
  cidCounter += 1;
  return `w${Date.now().toString(36)}${cidCounter}`;
}

/** Adds client ids to server widgets. */
export function withCids(widgets) {
  return widgets.map((w) => ({ ...w, cid: w.cid ?? newCid(), config: w.config ?? {} }));
}

export function overlaps(a, b) {
  return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
}

export function isAreaFree(widgets, rect, ignoreCid = null) {
  return widgets.every((w) => w.cid === ignoreCid || !overlaps(w, rect));
}

/** First free position (row by row, left to right) for a w×h block, or null. */
export function findFreeSpot(widgets, w, h, columns, rows) {
  if (w > columns || h > rows) return null;
  for (let y = 0; y + h <= rows; y += 1) {
    for (let x = 0; x + w <= columns; x += 1) {
      if (isAreaFree(widgets, { x, y, w, h })) return { x, y, w, h };
    }
  }
  return null;
}

/**
 * Position for a newly added widget of `type`: default size, else shrinking towards the min size.
 * @returns {{x,y,w,h}|null}
 */
export function placeNewWidget(widgets, type, columns, rows) {
  const min = type.minSize || { w: 1, h: 1 };
  const def = type.defaultSize || min;
  const dw = Math.min(def.w, columns);
  const dh = Math.min(def.h, rows);
  // try default first, then all sizes between default and min (largest area first)
  const candidates = [];
  for (let w = dw; w >= min.w; w -= 1) for (let h = dh; h >= min.h; h -= 1) candidates.push({ w, h });
  candidates.sort((a, b) => b.w * b.h - a.w * a.h || b.w - a.w);
  for (const c of candidates) {
    const spot = findFreeSpot(widgets, c.w, c.h, columns, rows);
    if (spot) return spot;
  }
  return null;
}

/**
 * Validates a layout. Returns a list of problems:
 *   { cid, code: 'unknownType' | 'outOfBounds' | 'belowMinSize' | 'aboveMaxSize' | 'overlap', other? }
 */
export function validateLayout(widgets, columns, rows, typesById) {
  const problems = [];
  widgets.forEach((w, i) => {
    const type = typesById.get(w.type);
    if (!type) problems.push({ cid: w.cid, code: 'unknownType' });
    if (!(Number.isInteger(w.x) && Number.isInteger(w.y) && Number.isInteger(w.w) && Number.isInteger(w.h))
      || w.x < 0 || w.y < 0 || w.w < 1 || w.h < 1 || w.x + w.w > columns || w.y + w.h > rows) {
      problems.push({ cid: w.cid, code: 'outOfBounds' });
    }
    if (type && (w.w < type.minSize.w || w.h < type.minSize.h)) problems.push({ cid: w.cid, code: 'belowMinSize' });
    if (type?.maxSize && (w.w > type.maxSize.w || w.h > type.maxSize.h)) problems.push({ cid: w.cid, code: 'aboveMaxSize' });
    for (let j = i + 1; j < widgets.length; j += 1) {
      if (overlaps(w, widgets[j])) problems.push({ cid: w.cid, code: 'overlap', other: widgets[j].cid });
    }
  });
  return problems;
}

/**
 * Makes a loaded layout fit the grid (e.g. after the target's rotation changed):
 * enforces min sizes, shrinks to the grid, then moves overlapping/outside widgets to free spots.
 * Widgets that cannot be placed are returned in `unplaced`.
 */
export function clampToGrid(widgets, columns, rows, typesById) {
  const placed = [];
  const adjusted = [];
  const unplaced = [];
  const sorted = widgets.slice().sort((a, b) => a.y - b.y || a.x - b.x);
  for (const orig of sorted) {
    const type = typesById.get(orig.type);
    const min = type?.minSize || { w: 1, h: 1 };
    const w = { ...orig };
    w.w = clamp(Math.max(w.w, min.w), 1, columns);
    w.h = clamp(Math.max(w.h, min.h), 1, rows);
    w.x = clamp(w.x, 0, columns - w.w);
    w.y = clamp(w.y, 0, rows - w.h);
    if (!isAreaFree(placed, w)) {
      const spot = findFreeSpot(placed, w.w, w.h, columns, rows)
        || (type ? placeNewWidget(placed, type, columns, rows) : null);
      if (!spot) {
        unplaced.push(orig);
        continue;
      }
      Object.assign(w, spot);
    }
    if (w.x !== orig.x || w.y !== orig.y || w.w !== orig.w || w.h !== orig.h) adjusted.push(w.cid);
    placed.push(w);
  }
  // keep the original order
  const order = new Map(widgets.map((w, i) => [w.cid, i]));
  placed.sort((a, b) => order.get(a.cid) - order.get(b.cid));
  return { widgets: placed, adjusted, unplaced };
}

/** Order-independent, stable serialization for dirty tracking (ignores `cid`). */
export function snapshot(widgets) {
  const norm = widgets
    .map((w) => ({ id: w.id ?? null, type: w.type, x: w.x, y: w.y, w: w.w, h: w.h, config: sortKeys(w.config ?? {}) }))
    .sort((a, b) => a.y - b.y || a.x - b.x || String(a.type).localeCompare(String(b.type)) || String(a.id).localeCompare(String(b.id)));
  return JSON.stringify(norm);
}

export function isDirty(baseSnapshot, widgets) {
  return baseSnapshot !== snapshot(widgets);
}

/** Moves/resizes by keyboard: returns the new rect, or null when it would leave the grid or collide. */
export function nudge(widgets, cid, { dx = 0, dy = 0, dw = 0, dh = 0 }, columns, rows, minSize = { w: 1, h: 1 }) {
  const w = widgets.find((x) => x.cid === cid);
  if (!w) return null;
  const r = { x: w.x + dx, y: w.y + dy, w: w.w + dw, h: w.h + dh };
  if (r.w < minSize.w || r.h < minSize.h) return null;
  if (r.x < 0 || r.y < 0 || r.x + r.w > columns || r.y + r.h > rows) return null;
  if (!isAreaFree(widgets, r, cid)) return null;
  return r;
}

function clamp(v, lo, hi) {
  return Math.max(lo, Math.min(hi, Math.round(Number(v) || 0)));
}

function sortKeys(v) {
  if (Array.isArray(v)) return v.map(sortKeys);
  if (v && typeof v === 'object') {
    const out = {};
    for (const k of Object.keys(v).sort()) out[k] = sortKeys(v[k]);
    return out;
  }
  return v;
}
