import { equal, deepEqual, throws, ok } from './assert.js';
import {
  gridRows,
  gridSpec,
  computeGrid,
  footerBandHeight,
  logicalSize,
  normalizeRotation,
  cellHeightPx,
  fitGrid,
  screenLayout,
  widgetPixelRect,
  colBoundary,
  rowBoundary,
  footerRect,
} from '../grid-math.js';

const PW3 = { width: 1072, height: 1448, rotation: 0 };

export const tests = {
  'full canvas without footer: 12 columns, 16 rows (portrait), 9 (landscape)'() {
    equal(gridRows(PW3), 16);
    equal(gridRows({ ...PW3, rotation: 90 }), 9);
    equal(gridRows({ ...PW3, rotation: 270 }), 9);
    equal(gridRows({ ...PW3, rotation: 180 }), 16);
    deepEqual(logicalSize({ ...PW3, rotation: 90 }), { width: 1448, height: 1072 });
    deepEqual(logicalSize({}), { width: 1072, height: 1448 });
  },
  'G1 footer band height: max(24, round(0.025 × logicalHeight))'() {
    equal(footerBandHeight(1448), 36);
    equal(footerBandHeight(1072), 27);
    equal(footerBandHeight(800), 24);
    equal(footerBandHeight(600), 24);
  },
  'G1/G2 PW3 portrait, footer on (default bottom-right): content 1072x1412, 16 rows'() {
    deepEqual(computeGrid(PW3), {
      cols: 12,
      rows: 16,
      content: { x: 0, y: 0, width: 1072, height: 1412 },
      footer: { enabled: true, position: 'bottom', height: 36 },
    });
  },
  'G1 top corners reserve the band at the top'() {
    const g = computeGrid({ ...PW3, footer: { enabled: true, corner: 'top-left' } });
    deepEqual(g.content, { x: 0, y: 36, width: 1072, height: 1412 });
    equal(g.footer.position, 'top');
  },
  'G1 footer off: full canvas'() {
    const g = computeGrid({ ...PW3, footer: { enabled: false, corner: 'bottom-right' } });
    deepEqual(g.content, { x: 0, y: 0, width: 1072, height: 1448 });
    equal(g.rows, 16);
    deepEqual(g.footer, { enabled: false, position: 'bottom', height: 0 });
  },
  'G2 landscape with footer: band 27, content 1448x1045, 9 rows'() {
    const g = computeGrid({ ...PW3, rotation: 90 });
    deepEqual(g.content, { x: 0, y: 0, width: 1448, height: 1045 });
    equal(g.rows, 9); // 12 * 1045 / 1448 = 8.66
  },
  'G2 other resolutions'() {
    equal(computeGrid({ width: 758, height: 1024 }).rows, 16); // band 26, 12*998/758 = 15.8
    equal(computeGrid({ width: 600, height: 800 }).rows, 16); // band 24, 12*776/600 = 15.52
    equal(computeGrid({ width: 5000, height: 100, footer: { enabled: false } }).rows, 1);
  },
  'G3 boundaries use exact integer floor division'() {
    const s = gridSpec(PW3, computeGrid(PW3));
    // columns: floor(i * 1072 / 12) = floor(89.33 i)
    deepEqual([0, 1, 2, 3, 6, 11, 12].map((i) => colBoundary(s, i)), [0, 89, 178, 268, 536, 982, 1072]);
    // rows: floor(j * 1412 / 16) = floor(88.25 j)
    deepEqual([0, 1, 2, 3, 4, 15, 16].map((j) => rowBoundary(s, j)), [0, 88, 176, 264, 353, 1323, 1412]);
  },
  'G3 the .5 case of 1448/16 is floored, not rounded'() {
    const s = gridSpec(PW3, computeGrid({ ...PW3, footer: { enabled: false } }));
    equal(rowBoundary(s, 1), 90); // 90.5 -> 90 (half-up would give 91)
    equal(rowBoundary(s, 3), 271); // 271.5 -> 271
  },
  'G3 widget rects tile the content area without gaps and never touch the footer'() {
    const s = gridSpec(PW3, computeGrid(PW3));
    const a = widgetPixelRect({ x: 0, y: 0, w: 5, h: 3 }, s);
    const b = widgetPixelRect({ x: 5, y: 0, w: 7, h: 3 }, s);
    equal(a.x + a.width, b.x);
    equal(b.x + b.width, 1072);
    deepEqual(widgetPixelRect({ x: 0, y: 0, w: 12, h: 16 }, s), { x: 0, y: 0, width: 1072, height: 1412 });
    deepEqual(footerRect(s), { x: 0, y: 1412, width: 1072, height: 36 });
    const top = gridSpec(PW3, computeGrid({ ...PW3, footer: { enabled: true, corner: 'top-right' } }));
    deepEqual(widgetPixelRect({ x: 0, y: 0, w: 12, h: 1 }, top), { x: 0, y: 36, width: 1072, height: 88 });
    deepEqual(footerRect(top), { x: 0, y: 0, width: 1072, height: 36 });
  },
  'gridSpec uses the server grid as sent (layout grid wins over target grid)'() {
    const serverGrid = { cols: 12, rows: 20, content: { x: 0, y: 0, width: 1072, height: 1400 }, footer: { enabled: true, position: 'bottom', height: 48 } };
    const s = gridSpec({ ...PW3, grid: computeGrid(PW3) }, serverGrid);
    equal(s.rows, 20);
    equal(s.footer.height, 48);
    ok(s.fromServer);
    equal(gridSpec({ ...PW3, grid: serverGrid }).rows, 20);
  },
  'without a server grid the client does not invent a footer'() {
    const s = gridSpec(PW3);
    ok(!s.fromServer);
    equal(s.footer.enabled, false);
    deepEqual(s.content, { x: 0, y: 0, width: 1072, height: 1448 });
  },
  'rotation normalization'() {
    equal(normalizeRotation(-90), 270);
    equal(normalizeRotation(450), 90);
    equal(normalizeRotation('180'), 180);
    throws(() => normalizeRotation(45), (e) => e instanceof RangeError);
  },
  'screen layout keeps the Kindle proportions incl. the footer band'() {
    const s = gridSpec(PW3, computeGrid(PW3));
    const L = screenLayout(536, 0, s);
    equal(L.canvas.width, 536);
    equal(L.canvas.height, 724);
    ok(Math.abs(L.content.height - 706) < 1e-9);
    ok(Math.abs(L.footer.y - 706) < 1e-9 && Math.abs(L.footer.height - 18) < 1e-9);
    ok(Math.abs(L.cellHeight * 16 - L.content.height) < 1e-9);
    const limited = screenLayout(1000, 724, s);
    equal(limited.canvas.height, 724);
    equal(limited.canvas.width, 536);
    ok(Math.abs(cellHeightPx(536, s) - L.cellHeight) < 1e-9);
    equal(cellHeightPx(0, s), 0);
    deepEqual(fitGrid(1000, 724, s), { width: 536, height: 724 });
  },
};
