// Addressee persons of a message: the pure part of the editor's multi-person picker (no DOM).
// The server sends and accepts person ids as strings ("2"), like the PERSONS fields of widget configs.

/**
 * The persons the picker offers, in the household's order: every active person, plus inactive ones that
 * are already selected (so they can be deselected). Ids of persons that no longer exist are not offered.
 *
 * @param {Array<{id: string|number, name: string, shortLabel?: string, marker?: object, active?: boolean}>} persons
 * @param {Iterable<string|number>} selected
 * @returns {Array<{person: object, id: string, selected: boolean, inactive: boolean}>}
 */
export function addresseeOptions(persons, selected) {
  const chosen = new Set([...(selected || [])].map(String));
  return (persons || [])
    .filter((person) => person.active !== false || chosen.has(String(person.id)))
    .map((person) => ({
      person,
      id: String(person.id),
      selected: chosen.has(String(person.id)),
      inactive: person.active === false,
    }));
}

/**
 * The ids to send: the selected ones that are still persons of the household, as strings, in the
 * household's order. Empty = the message is for everybody.
 */
export function addresseePayload(persons, selected) {
  const chosen = new Set([...(selected || [])].map(String));
  return (persons || []).map((person) => String(person.id)).filter((id) => chosen.has(id));
}

/** Toggles one id in a selection (returns a new Set). */
export function toggleAddressee(selected, id, on) {
  const next = new Set([...(selected || [])].map(String));
  if (on) next.add(String(id));
  else next.delete(String(id));
  return next;
}

/** The selected persons, in the household's order (for badges in the message list). */
export function addresseePersons(persons, selected) {
  const chosen = new Set([...(selected || [])].map(String));
  return (persons || []).filter((person) => chosen.has(String(person.id)));
}
