// Mock endpoints of the section "Personen" (persons) for ?mock=1. Same paths, shapes and validation as the server's
// PersonResource (inkboard-core): ids are strings, markers come from the fixed set of 33 (PersonMarker), two persons
// never share a marker, the short label has at most 3 code points. Synthetic data only.
//
// The persons themselves are the editor mock's list (mock.persons, also read by every other section and by the mock
// preview renderer); this section owns it, so mock.state.persons is that same array.
import { allMarkers, codePoints, defaultShortLabel, markerKey, sortPersons, MAX_NAME, MAX_PERSONS, MAX_SHORT_LABEL } from '../sections/persons/model.js';

const L = (de, en) => ({ de, en });

/** Synthetic usage per person (what the modules' PersonDeletionHooks would report). */
const USAGE = {
  p1: [
    { module: 'calendar', what: L('Kalender-Abos', 'calendar subscriptions'), count: 1, whenDeleted: L('werden gemeinsam (Haushalt)', 'become shared (household)') },
    { module: 'todo', what: L('Aufgaben', 'to-dos'), count: 4, whenDeleted: L('werden gemeinsam (Haushalt) oder gelöscht, je nach Auswahl', 'become shared (household) or are deleted, as chosen') },
  ],
  p2: [
    { module: 'todo', what: L('Aufgaben', 'to-dos'), count: 2, whenDeleted: L('werden gemeinsam (Haushalt) oder gelöscht, je nach Auswahl', 'become shared (household) or are deleted, as chosen') },
    { module: 'transit', what: L('Pendelstrecken', 'commutes'), count: 1, whenDeleted: L('werden gemeinsam oder mit „Einträge löschen“ gelöscht, wenn niemand sonst sie nutzt', 'become shared, or are deleted with "delete items" if nobody else uses them') },
  ],
  p4: [
    { module: 'messages', what: L('Nachrichten (als Empfänger)', 'messages (as addressee)'), count: 1, whenDeleted: L('verlieren diesen Empfänger, die Nachrichten bleiben', 'lose this addressee, the messages stay') },
  ],
};

/** The editor mock's markers are not all in the server's set: snap them to the nearest allowed tone of the style. */
function snap(marker) {
  const set = allMarkers().filter((m) => m.style === marker?.style);
  if (!set.length) return { tone: 3, style: 'solid' };
  const tone = set.map((m) => m.tone).sort((a, b) => Math.abs(a - marker.tone) - Math.abs(b - marker.tone) || a - b)[0];
  return { tone, style: marker.style };
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const persons = mock.persons;
  if (mock.fresh) persons.splice(0, persons.length);
  for (const p of persons) p.marker = snap(p.marker);
  mock.state.persons = persons;
  const usage = new Map(Object.entries(USAGE).map(([id, u]) => [id, u.map((x) => ({ ...x }))]));
  let nextId = 1;
  const newId = () => {
    let id;
    do id = `p${100 + nextId++}`; while (persons.some((p) => p.id === id));
    return id;
  };

  const ordered = () => sortPersons(persons);
  const find = (id) => persons.find((p) => p.id === String(id));
  const notFound = () => mock.error(404, 'not_found');
  const invalid = (fields) => mock.error(400, 'validation_failed', { fields });

  function textProblem(value, max) {
    if (typeof value !== 'string' || !value.trim()) return 'required';
    if (/[\u0000-\u001f\u007f-\u009f]/.test(value)) return 'must not contain control characters or line breaks';
    if (!/[\p{L}\p{N}\p{So}\p{Po}\p{Sm}]/u.test(value)) return 'must contain a visible character';
    if (codePoints(value.trim()) > max) return `must have at most ${max} characters`;
    return null;
  }

  function markerProblem(marker) {
    if (!marker || typeof marker !== 'object') return 'must be an object {tone, style}';
    if (!allMarkers().some((m) => markerKey(m) === markerKey(marker))) return `style ${marker.style} does not allow tone ${marker.tone}`;
    return null;
  }

  /** Merges `body` into `base` like PersonData.merge; returns {data} or {error: Response}. */
  function merge(base, body, selfId) {
    const fields = {};
    const data = base ? { ...base, marker: { ...base.marker } } : { name: null, shortLabel: null, marker: null, sortOrder: null, active: true };
    if (!base || 'name' in body) {
      const p = textProblem(body.name, MAX_NAME);
      if (p) fields.name = p;
      else data.name = body.name.trim();
    }
    if ('shortLabel' in body && body.shortLabel !== null) {
      const p = textProblem(body.shortLabel, MAX_SHORT_LABEL);
      if (p) fields.shortLabel = p;
      else data.shortLabel = body.shortLabel.trim();
    } else if (!base && data.name) {
      data.shortLabel = defaultShortLabel(data.name);
    }
    if ('marker' in body && body.marker !== null) {
      const p = markerProblem(body.marker);
      if (p) fields.marker = p;
      else data.marker = { tone: Number(body.marker.tone), style: body.marker.style };
    }
    if ('active' in body) {
      if (typeof body.active !== 'boolean') fields.active = 'must be true or false';
      else data.active = body.active;
    }
    if (Object.keys(fields).length) return { error: invalid(fields) };
    if (!data.marker) {
      const taken = new Set(persons.map((p) => markerKey(p.marker)));
      const free = allMarkers().find((m) => !taken.has(markerKey(m)));
      if (!free) return { error: invalid({ marker: 'every marker is taken; choose one explicitly' }) };
      data.marker = free;
    }
    const other = persons.find((p) => p.id !== selfId && markerKey(p.marker) === markerKey(data.marker));
    if (other) return { error: invalid({ marker: `already used by ${other.name}` }) };
    return { data };
  }

  mock.route('GET', '/api/admin/persons', () => ordered());
  mock.route('POST', '/api/admin/persons', ({ body }) => {
    if (persons.length >= MAX_PERSONS) return mock.error(409, 'limit_reached');
    const r = merge(null, body ?? {}, null);
    if (r.error) return r.error;
    const sortOrder = persons.reduce((m, p) => Math.max(m, Number(p.sortOrder) || 0), -1) + 1;
    const created = { id: newId(), name: r.data.name, shortLabel: r.data.shortLabel, marker: r.data.marker, sortOrder, active: r.data.active };
    persons.push(created);
    return mock.json(201, created);
  });
  mock.route('PUT', '/api/admin/persons/order', ({ body }) => {
    const ids = body?.personIds;
    if (!Array.isArray(ids) || ids.length !== persons.length || new Set(ids.map(String)).size !== ids.length
      || !ids.every((id) => find(id))) {
      return invalid({ personIds: 'must list every person exactly once' });
    }
    ids.forEach((id, i) => {
      find(id).sortOrder = i;
    });
    return ordered();
  });
  mock.route('GET', '/api/admin/persons/markers/suggestion', () => {
    const taken = new Set(persons.map((p) => markerKey(p.marker)));
    const free = allMarkers().find((m) => !taken.has(markerKey(m)));
    return free ?? mock.error(409, 'limit_reached');
  });
  mock.route('GET', '/api/admin/persons/markers', () => allMarkers().map((m) => {
    const owner = persons.find((p) => markerKey(p.marker) === markerKey(m));
    return { ...m, takenBy: owner ? owner.id : null };
  }));
  mock.route('GET', '/api/admin/persons/:id', ({ params }) => find(params.id) ?? notFound());
  mock.route('PUT', '/api/admin/persons/:id', ({ params, body }) => {
    const person = find(params.id);
    if (!person) return notFound();
    const r = merge(person, body ?? {}, person.id);
    if (r.error) return r.error;
    Object.assign(person, { name: r.data.name, shortLabel: r.data.shortLabel, marker: r.data.marker, active: r.data.active });
    return person;
  });
  mock.route('GET', '/api/admin/persons/:id/usage', ({ params }) => {
    const person = find(params.id);
    if (!person) return notFound();
    return { person, usage: usage.get(person.id) ?? [] };
  });
  mock.route('DELETE', '/api/admin/persons/:id', ({ params, query }) => {
    const i = persons.findIndex((p) => p.id === String(params.id));
    if (i < 0) return notFound();
    if (query.items && !['shared', 'delete'].includes(query.items)) return invalid({ items: 'must be shared or delete' });
    persons.splice(i, 1);
    usage.delete(String(params.id));
    return null;
  });
}
