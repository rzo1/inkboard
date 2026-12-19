// Grid geometry (rules G1–G3, the same as the server's; the server is authoritative). Pure, tested.
//
// G1  Widgets live in a content rectangle of the logical canvas (target size after rotation). Footer on: a full-width
//     band of max(24, round(0.025 × logicalHeight)) px is reserved at the bottom (bottom corners) or top (top corners).
// G2  rows = max(1, round(12 × content.height / content.width))  (Math.round = half-up for positive values)
// G3  column boundary i = content.x + floor(i × content.width / 12), row boundary j = content.y + floor(j × content.height / rows)
//
// The SERVER is authoritative: targets and layouts carry `grid {cols, rows, content, footer}` and the editor uses it as
// sent (`gridSpec`). `computeGrid` is the reference implementation of the server rules; the mock backend uses it and the
// tests pin it, so M1's Java code can be checked against the same numbers.

export const GRID_COLUMNS = 12;
export const DEFAULT_WIDTH = 1072;
export const DEFAULT_HEIGHT = 1448;
export const FOOTER_CORNERS = ['bottom-right', 'bottom-left', 'top-right', 'top-left'];
const ROTATIONS = [0, 90, 180, 270];

/** Normalizes a rotation to 0/90/180/270 (e.g. -90 -> 270, 450 -> 90). Throws on non-right angles. */
export function normalizeRotation(rotation) {
  const r = (((Math.round(Number(rotation) || 0)) % 360) + 360) % 360;
  if (!ROTATIONS.includes(r)) throw new RangeError(`rotation must be a multiple of 90, got ${rotation}`);
  return r;
}

/** Logical (content) size: native panel size, swapped for 90/270. */
export function logicalSize(target = {}) {
  const w = positiveInt(target.width, DEFAULT_WIDTH);
  const hgt = positiveInt(target.height, DEFAULT_HEIGHT);
  const r = normalizeRotation(target.rotation ?? 0);
  return r === 90 || r === 270 ? { width: hgt, height: w } : { width: w, height: hgt };
}

/** G1 footer band height for a logical canvas height. 1448 -> 36, 1072 -> 27, small screens -> 24. */
export function footerBandHeight(logicalHeight) {
  return Math.max(24, Math.round(logicalHeight * 0.025));
}

/** G2 rows of a content rectangle. */
export function rowsFor(content, columns = GRID_COLUMNS) {
  return Math.max(1, Math.round((columns * content.height) / content.width));
}

/**
 * Reference implementation of the server rules: target (with `footer {enabled, corner}`) -> grid object as sent by the
 * server: { cols, rows, content: {x, y, width, height}, footer: {enabled, position: 'top'|'bottom', height} }.
 * Footer defaults: on, bottom-right.
 */
export function computeGrid(target = {}) {
  const { width, height } = logicalSize(target);
  const enabled = target.footer?.enabled !== false;
  const corner = FOOTER_CORNERS.includes(target.footer?.corner) ? target.footer.corner : 'bottom-right';
  const position = corner.startsWith('top') ? 'top' : 'bottom';
  const band = enabled ? footerBandHeight(height) : 0;
  const content = { x: 0, y: position === 'top' ? band : 0, width, height: height - band };
  return {
    cols: GRID_COLUMNS,
    rows: rowsFor(content),
    content,
    footer: { enabled, position, height: band },
  };
}

/** Rows without a footer (full canvas); kept for quick checks: 1072x1448 portrait -> 16, landscape -> 9. */
export function gridRows(target = {}, columns = GRID_COLUMNS) {
  return rowsFor(logicalSize(target), columns);
}

/**
 * Client grid spec from the server's `grid` (layout grid wins over target grid). Without any server grid (should not
 * happen with a conforming server) the full canvas without footer is used; the client never derives a footer itself.
 */
export function gridSpec(target = {}, layoutGrid = null) {
  const { width, height } = logicalSize(target);
  const g = validGrid(layoutGrid) ? layoutGrid : validGrid(target.grid) ? target.grid : null;
  const content = g ? { ...g.content } : { x: 0, y: 0, width, height };
  const columns = g ? g.cols : GRID_COLUMNS;
  const rows = g ? g.rows : rowsFor(content, columns);
  const footer = g?.footer ? { ...g.footer } : { enabled: false, position: 'bottom', height: 0 };
  return {
    columns,
    rows,
    logicalWidth: width,
    logicalHeight: height,
    content,
    footer,
    aspect: height / width, // whole canvas (what the Kindle shows)
    contentAspect: content.height / content.width,
    rotation: normalizeRotation(target.rotation ?? 0),
    fromServer: !!g,
  };
}

function validGrid(g) {
  return !!g && g.cols > 0 && g.rows > 0 && g.content && g.content.width > 0 && g.content.height > 0;
}

/** G3 column boundary i (0..cols). Integer arithmetic: floor of an exact integer quotient. */
export function colBoundary(spec, i) {
  return spec.content.x + Math.floor((i * spec.content.width) / spec.columns);
}

/** G3 row boundary j (0..rows). */
export function rowBoundary(spec, j) {
  return spec.content.y + Math.floor((j * spec.content.height) / spec.rows);
}

/** Logical pixel rectangle of a widget (right/bottom exclusive), G3. */
export function widgetPixelRect(widget, spec) {
  const left = colBoundary(spec, widget.x);
  const right = colBoundary(spec, widget.x + widget.w);
  const top = rowBoundary(spec, widget.y);
  const bottom = rowBoundary(spec, widget.y + widget.h);
  return { x: left, y: top, width: right - left, height: bottom - top };
}

/** Footer band rectangle in logical pixels, or null. */
export function footerRect(spec) {
  if (!spec.footer?.enabled || !spec.footer.height) return null;
  const y = spec.footer.position === 'top' ? 0 : spec.logicalHeight - spec.footer.height;
  return { x: 0, y, width: spec.logicalWidth, height: spec.footer.height };
}

/**
 * On-screen layout of the canvas: fits the whole Kindle canvas into maxWidth × maxHeight (0 = unlimited) and returns
 * the scale plus the on-screen rectangles of canvas, content (grid) and footer band.
 */
export function screenLayout(maxWidthPx, maxHeightPx, spec) {
  let width = maxWidthPx;
  if (maxHeightPx > 0 && width * spec.aspect > maxHeightPx) width = maxHeightPx / spec.aspect;
  const scale = width / spec.logicalWidth;
  const f = footerRect(spec);
  return {
    scale,
    canvas: { width: Math.floor(width), height: Math.floor(spec.logicalHeight * scale) },
    content: {
      x: spec.content.x * scale,
      y: spec.content.y * scale,
      width: spec.content.width * scale,
      height: spec.content.height * scale,
    },
    footer: f ? { x: 0, y: f.y * scale, width: f.width * scale, height: f.height * scale } : null,
    cellHeight: (spec.content.height * scale) / spec.rows,
  };
}

/** On-screen cell height (px) for a content area rendered `contentWidthPx` wide. */
export function cellHeightPx(contentWidthPx, spec) {
  if (!(contentWidthPx > 0)) return 0;
  return (contentWidthPx * spec.contentAspect) / spec.rows;
}

/** Fits a box with the canvas aspect ratio into maxWidth × maxHeight. */
export function fitGrid(maxWidthPx, maxHeightPx, spec) {
  let width = maxWidthPx;
  let height = width * spec.aspect;
  if (maxHeightPx > 0 && height > maxHeightPx) {
    height = maxHeightPx;
    width = height / spec.aspect;
  }
  return { width: Math.floor(width), height: Math.floor(height) };
}

function positiveInt(v, fallback) {
  const n = Math.round(Number(v));
  return Number.isFinite(n) && n > 0 ? n : fallback;
}
