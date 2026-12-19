import { equal, deepEqual, ok } from './assert.js';
import { findFreeSpot, placeNewWidget, validateLayout, clampToGrid, snapshot, isDirty, nudge, withCids, overlaps } from '../layout-model.js';

const types = new Map([
  ['a', { id: 'a', minSize: { w: 2, h: 2 }, defaultSize: { w: 6, h: 4 } }],
  ['b', { id: 'b', minSize: { w: 4, h: 1 }, defaultSize: { w: 12, h: 2 }, maxSize: { w: 12, h: 3 } }],
]);

const W = (cid, x, y, w, h, type = 'a') => ({ cid, id: null, type, x, y, w, h, config: {} });

export const tests = {
  'overlap detection'() {
    ok(overlaps({ x: 0, y: 0, w: 2, h: 2 }, { x: 1, y: 1, w: 2, h: 2 }));
    ok(!overlaps({ x: 0, y: 0, w: 2, h: 2 }, { x: 2, y: 0, w: 2, h: 2 }));
    ok(!overlaps({ x: 0, y: 0, w: 2, h: 2 }, { x: 0, y: 2, w: 2, h: 2 }));
  },
  'findFreeSpot scans row by row'() {
    const ws = [W('1', 0, 0, 12, 2)];
    deepEqual(findFreeSpot(ws, 6, 4, 12, 16), { x: 0, y: 2, w: 6, h: 4 });
    deepEqual(findFreeSpot([W('1', 0, 0, 6, 4)], 6, 4, 12, 16), { x: 6, y: 0, w: 6, h: 4 });
    equal(findFreeSpot([], 13, 1, 12, 16), null);
    equal(findFreeSpot([W('1', 0, 0, 12, 16)], 1, 1, 12, 16), null);
  },
  'placeNewWidget uses default size, then shrinks to min size'() {
    deepEqual(placeNewWidget([], types.get('a'), 12, 16), { x: 0, y: 0, w: 6, h: 4 });
    // only a 3x2 hole left: default 6x4 does not fit, min 2x2 does
    const full = [W('1', 0, 0, 12, 14), W('2', 3, 14, 9, 2)];
    const p = placeNewWidget(full, types.get('a'), 12, 16);
    deepEqual(p, { x: 0, y: 14, w: 3, h: 2 });
    // a 1x2 hole is below the min size
    const fuller = [W('1', 0, 0, 12, 14), W('2', 1, 14, 11, 2)];
    equal(placeNewWidget(fuller, types.get('a'), 12, 16), null);
  },
  'validateLayout reports bounds, min size, max size, overlap, unknown type'() {
    const problems = validateLayout(
      [W('1', 0, 0, 1, 1), W('2', 11, 0, 2, 2), W('3', 0, 0, 12, 4, 'b'), W('4', 0, 10, 2, 2, 'zzz')],
      12,
      16,
      types,
    );
    const codes = problems.map((p) => `${p.cid}:${p.code}`).sort();
    deepEqual(codes, ['1:belowMinSize', '1:overlap', '2:outOfBounds', '2:overlap', '3:aboveMaxSize', '4:unknownType'].sort());
  },
  'validateLayout accepts a valid layout'() {
    deepEqual(validateLayout([W('1', 0, 0, 12, 2, 'b'), W('2', 0, 2, 6, 4)], 12, 16, types), []);
  },
  'clampToGrid fits a portrait layout into landscape rows'() {
    const ws = [W('1', 0, 0, 12, 2, 'b'), W('2', 0, 10, 6, 6)];
    const r = clampToGrid(ws, 12, 9, types);
    equal(r.unplaced.length, 0);
    const w2 = r.widgets.find((w) => w.cid === '2');
    ok(w2.y + w2.h <= 9, 'inside the grid');
    deepEqual(r.adjusted, ['2']);
    deepEqual(validateLayout(r.widgets, 12, 9, types), []);
  },
  'clampToGrid enforces min sizes and resolves overlaps'() {
    const ws = [W('1', 0, 0, 1, 1), W('2', 0, 0, 4, 4)];
    const r = clampToGrid(ws, 12, 16, types);
    deepEqual(validateLayout(r.widgets, 12, 16, types), []);
    equal(r.widgets.find((w) => w.cid === '1').w, 2);
  },
  'clampToGrid reports widgets that cannot be placed'() {
    const ws = [W('1', 0, 0, 12, 4), W('2', 0, 0, 12, 4)];
    const r = clampToGrid(ws, 12, 4, types);
    equal(r.widgets.length, 1);
    equal(r.unplaced.length, 1);
  },
  'snapshot ignores order and client ids, sees config changes'() {
    const a = [W('x', 0, 0, 2, 2), { ...W('y', 2, 0, 2, 2), config: { b: 1, a: [1, 2] } }];
    const b = [{ ...W('q', 2, 0, 2, 2), config: { a: [1, 2], b: 1 } }, W('r', 0, 0, 2, 2)];
    equal(snapshot(a), snapshot(b));
    ok(!isDirty(snapshot(a), b));
    b[0].config.b = 2;
    ok(isDirty(snapshot(a), b));
  },
  'nudge moves and resizes within bounds and without collisions'() {
    const ws = [W('1', 0, 0, 2, 2), W('2', 4, 0, 2, 2)];
    deepEqual(nudge(ws, '1', { dx: 1 }, 12, 16), { x: 1, y: 0, w: 2, h: 2 });
    equal(nudge(ws, '1', { dx: -1 }, 12, 16), null);
    equal(nudge(ws, '1', { dx: 3 }, 12, 16), null); // would overlap #2
    equal(nudge(ws, '1', { dw: -1 }, 12, 16, { w: 2, h: 2 }), null); // below min
    deepEqual(nudge(ws, '1', { dh: 1 }, 12, 16), { x: 0, y: 0, w: 2, h: 3 });
  },
  'withCids keeps existing cids and adds missing ones'() {
    const r = withCids([{ id: '1', type: 'a', x: 0, y: 0, w: 1, h: 1 }, { cid: 'keep', id: '2', type: 'a', x: 0, y: 0, w: 1, h: 1, config: { a: 1 } }]);
    ok(typeof r[0].cid === 'string' && r[0].cid.length > 0);
    deepEqual(r[0].config, {});
    equal(r[1].cid, 'keep');
  },
};
