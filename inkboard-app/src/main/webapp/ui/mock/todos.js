// Mock endpoints of the section "Aufgaben" (todos) for ?mock=1: the TODO module's admin API
// (dev.inkboard.todo.web.TodoApi) with its JSON shapes, versions (If-Match, `version` in the body or, for DELETE, the
// query) and 409 conflicts with the current item. Synthetic data only (the editor mock's persons Anna, Ben, Clara,
// Opa Karl). Respects mock.fresh (?fresh=1: no to-dos) and uses mock.now() as the clock.
//
// Shared state for other sections (the start page): mock.state.todos = { items } with items in the server's Todo
// shape ({id, personId, title, notes, due: {date, time} | null, priority, done, doneAt, createdAt, version}), in list
// order per owner. Read it, never mock these endpoints elsewhere.

import { addDays, isoDay } from '../core/format.js';

const MAX_TITLE = 200;
const MAX_NOTES = 2000;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

/** The demo items relative to `today` ('YYYY-MM-DD' in the household's zone). */
export function demoItems(today, nowIso) {
  const at = (days, hhmm) => `${addDays(today, days)}T${hhmm}:00Z`;
  let n = 0;
  const item = (personId, title, o = {}) => {
    n += 1;
    return {
      id: `td${n}`, personId, title, notes: o.notes ?? null, due: o.due ?? null, priority: o.priority ?? 'normal',
      done: !!o.doneAt, doneAt: o.doneAt ?? null, createdAt: o.createdAt ?? at(-10, '08:00'), version: o.version ?? 0,
    };
  };
  const due = (days, time = null) => ({ date: addDays(today, days), time });
  return [
    item('p1', 'Geschenk für Oma besorgen', { due: due(0), priority: 'high', version: 2 }),
    item('p1', 'Bibliotheksbücher zurückgeben', { due: due(-2) }),
    item('p1', 'Weihnachtskarten schreiben', { due: due(3), notes: 'Adressen stehen im roten Notizbuch.\nBriefmarken sind in der Schublade.' }),
    item('p1', 'Zahnarzttermin vereinbaren', { doneAt: at(-1, '15:10') }),
    item('p2', 'Fahrrad aufpumpen', { due: due(0, '18:00') }),
    item('p2', 'Mathe-Hausaufgaben', { due: due(2) }),
    item('p2', 'Zimmer aufräumen', { doneAt: nowIso ?? at(0, '06:55') }),
    item('p3', 'Flöte üben'),
    item('p3', 'Turnbeutel packen', { due: due(2, '07:15') }),
    item('p4', 'Hörgerät-Batterien bestellen'),
    item(null, 'Altglas wegbringen', { due: due(-1) }),
    item(null, 'Batterien kaufen'),
    item(null, 'Weihnachtsbaum kaufen', { due: due(1), priority: 'high' }),
    item(null, 'Adventskranz-Kerzen tauschen', { doneAt: at(-8, '17:30') }),
  ];
}

/** Code points of a string. */
function length(s) {
  return [...String(s)].length;
}

/** {title, notes, due, priority} of a body, or {problems} like the server's validation (field -> code). */
export function parseContent(body) {
  const problems = {};
  const b = body && typeof body === 'object' ? body : {};
  const title = typeof b.title === 'string' ? b.title.replace(/\s+/g, ' ').trim() : '';
  if (!title) problems.title = 'required';
  else if (length(title) > MAX_TITLE) problems.title = 'tooLong';
  let notes = typeof b.notes === 'string' ? b.notes.trim() : null;
  if (notes === '') notes = null;
  if (notes && length(notes) > MAX_NOTES) problems.notes = 'tooLong';
  let due = null;
  if (b.due !== null && b.due !== undefined) {
    if (typeof b.due !== 'object' || !DATE.test(String(b.due.date ?? ''))) problems['due.date'] = 'invalid';
    else if (b.due.time !== null && b.due.time !== undefined && b.due.time !== '' && !TIME.test(String(b.due.time))) problems['due.time'] = 'invalid';
    else due = { date: b.due.date, time: b.due.time || null };
  }
  const priority = b.priority === undefined || b.priority === null ? 'normal' : b.priority;
  if (priority !== 'normal' && priority !== 'high') problems.priority = 'invalid';
  return Object.keys(problems).length ? { problems } : { title, notes, due, priority };
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const today = isoDay(mock.now(), mock.timeZone);
  const items = mock.fresh ? [] : demoItems(today, new Date(mock.now().getTime() - 47 * 60000).toISOString());
  const state = (mock.state.todos = { items });
  let nextId = items.length + 1;

  const ownerOf = (personId) => (personId === null || personId === undefined ? null : String(personId));
  const find = (id) => state.items.find((i) => i.id === id);
  const invalid = (fields) => mock.error(400, 'validation_failed', { fields });
  const notFound = () => mock.error(404, 'not_found');
  const conflict = (current) => mock.json(409, { code: 'conflict', message: 'The to-do was changed or deleted elsewhere', current: current ? { ...current } : null });

  /** The version the client sent (If-Match, body.version or ?version=), or a Response (428 / 400). */
  function expected({ headers, body, query }) {
    const ifMatch = headers['if-match'];
    if (ifMatch) {
      const m = String(ifMatch).trim().match(/^(?:W\/)?"?(\d{1,18})"?$/);
      return m ? Number(m[1]) : invalid({ 'If-Match': 'invalid' });
    }
    if (body && typeof body === 'object' && 'version' in body) {
      return Number.isInteger(body.version) && body.version >= 0 ? body.version : invalid({ version: 'invalid' });
    }
    if (query && query.version !== undefined) {
      return /^\s*\d{1,18}\s*$/.test(query.version) ? Number(query.version) : invalid({ version: 'invalid' });
    }
    return mock.error(428, 'precondition_required');
  }

  const personExists = (id) => mock.persons.some((p) => String(p.id) === String(id));
  /** The owner's list in order (all statuses). */
  const listOf = (owner) => state.items.filter((i) => ownerOf(i.personId) === owner);
  /** Re-inserts `item` at the end of its owner's list (as the server appends). */
  function moveToEnd(item) {
    state.items.splice(state.items.indexOf(item), 1);
    state.items.push(item);
  }
  const statusOk = (item, status) => !status || status === 'all' || (status === 'open') === !item.done;
  const ownersInOrder = () => [
    ...[...mock.persons].sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0)).map((p) => String(p.id)),
    null,
  ];

  mock.route('GET', '/api/admin/todos', ({ query }) => {
    const wanted = query.person ? String(query.person).split(',') : null;
    const owners = ownersInOrder().filter((o) => !wanted || wanted.includes(o ?? 'shared'));
    return owners.flatMap((o) => listOf(o).filter((i) => statusOk(i, query.status))).map((i) => ({ ...i }));
  });

  mock.route('GET', '/api/admin/todos/lists', ({ query }) => ownersInOrder().map((o) => {
    const all = listOf(o);
    return {
      personId: o,
      open: all.filter((i) => !i.done).length,
      done: all.filter((i) => i.done).length,
      items: all.filter((i) => statusOk(i, query.status)).map((i) => ({ ...i })),
    };
  }));

  mock.route('POST', '/api/admin/todos', ({ body }) => {
    const c = parseContent(body);
    const owner = ownerOf(body?.personId);
    if (c.problems) return invalid(c.problems);
    if (owner !== null && !personExists(owner)) return invalid({ personId: 'unknown_person' });
    const created = {
      id: `td${nextId++}`, personId: owner, title: c.title, notes: c.notes, due: c.due, priority: c.priority,
      done: false, doneAt: null, createdAt: mock.now().toISOString(), version: 0,
    };
    state.items.push(created);
    return mock.json(201, { ...created }, { ETag: '"0"' });
  });

  mock.route('GET', '/api/admin/todos/:id', ({ params }) => {
    const item = find(params.id);
    return item ? { ...item } : notFound();
  });

  mock.route('PUT', '/api/admin/todos/:id', (req) => {
    const item = find(req.params.id);
    const v = expected(req);
    if (v instanceof Response) return v;
    const c = parseContent(req.body);
    if (c.problems) return invalid(c.problems);
    if (!item) return notFound();
    if (item.version !== v) return conflict(item);
    const reassign = 'personId' in req.body ? ownerOf(req.body.personId) : undefined;
    if (reassign !== undefined && reassign !== null && !personExists(reassign)) return invalid({ personId: 'unknown_person' });
    Object.assign(item, { title: c.title, notes: c.notes, due: c.due, priority: c.priority, version: item.version + 1 });
    if (reassign !== undefined && reassign !== ownerOf(item.personId)) {
      item.personId = reassign;
      moveToEnd(item);
    }
    return { ...item };
  });

  mock.route('PUT', '/api/admin/todos/:id/done', (req) => {
    const item = find(req.params.id);
    const v = expected(req);
    if (v instanceof Response) return v;
    if (typeof req.body?.done !== 'boolean') return invalid({ done: 'required' });
    if (!item) return notFound();
    if (item.version !== v) return conflict(item);
    if (item.done !== req.body.done) {
      item.done = req.body.done;
      item.doneAt = item.done ? mock.now().toISOString() : null;
      item.version += 1;
    }
    return { ...item };
  });

  mock.route('PUT', '/api/admin/todos/:id/position', (req) => {
    const item = find(req.params.id);
    const v = expected(req);
    if (v instanceof Response) return v;
    const { move, anchorId } = req.body ?? {};
    if (!['top', 'bottom', 'before', 'after'].includes(move)) return invalid({ move: 'invalid' });
    const needsAnchor = move === 'before' || move === 'after';
    if (needsAnchor !== (anchorId !== undefined && anchorId !== null)) return invalid({ anchorId: needsAnchor ? 'required' : 'invalid' });
    if (!item) return notFound();
    if (item.version !== v) return conflict(item);
    const owner = ownerOf(item.personId);
    const list = listOf(owner);
    const anchor = needsAnchor ? list.find((i) => i.id === anchorId) : null;
    if (needsAnchor && (!anchor || anchor === item)) return invalid({ anchorId: 'invalid' });
    // reorder within the owner's slots of the global array (moves do not change the content version)
    const slots = state.items.map((i, idx) => (ownerOf(i.personId) === owner ? idx : -1)).filter((i) => i >= 0);
    const order = list.filter((i) => i !== item);
    const at = move === 'top' ? 0 : move === 'bottom' ? order.length : order.indexOf(anchor) + (move === 'after' ? 1 : 0);
    order.splice(at, 0, item);
    slots.forEach((slot, k) => {
      state.items[slot] = order[k];
    });
    return { item: { ...item }, items: listOf(owner).map((i) => ({ ...i })) };
  });

  mock.route('DELETE', '/api/admin/todos/:id', (req) => {
    const v = expected(req);
    if (v instanceof Response) return v;
    const item = find(req.params.id);
    if (!item) return null; // already gone: 204
    if (item.version !== v) return conflict(item);
    state.items.splice(state.items.indexOf(item), 1);
    return null;
  });
}
