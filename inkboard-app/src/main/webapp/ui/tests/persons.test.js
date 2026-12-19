// Unit tests of the section "Personen" (persons): the pure model (marker set, labels, reorder math, error mapping,
// request bodies), the mock backend (same rules as the server's PersonResource) and, in a browser, the marker
// picker, the Kindle preview and the reorder controller. Runs under node (scripts/test-frontend.sh) and in the
// browser (ui/tests/index.html); DOM tests skip under node.
import { ok, equal, deepEqual, skip } from './assert.js';
import { routes, showServerErrors, guardDeleteSheet, atLimit, markerTakenError } from '../sections/persons.js';
import {
  allMarkers, markerKey, parseMarkerKey, codePoints, defaultShortLabel, shortLabelProblem, nameProblem, groupMarkers,
  takenByOther, freeMarkers, sortPersons, moveItem, dropIndex, localized, serverFieldCodes, updateBody, createBody,
  usageTotal, MAX_PERSONS,
} from '../sections/persons/model.js';
import { markerPicker, kindlePreview } from '../sections/persons/markers.js';
import { makeReorderable, edgeScrollSpeed } from '../sections/persons/reorder.js';
import { createUiMock } from '../core/mock.js';

const needsDom = () => {
  if (typeof document === 'undefined') skip('needs a DOM');
};

/** A mock with an authenticated session and a tiny JSON client (CSRF header like lib/api.js). */
async function mockClient(flags = '') {
  const mock = await createUiMock({ params: new URLSearchParams(flags) });
  const call = async (method, path, body) => {
    const res = await mock.fetch(path, {
      method,
      headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': mock.session.csrfToken },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    return { status: res.status, body: text ? JSON.parse(text) : null };
  };
  return { mock, call };
}

export const tests = {
  'the section has a list page and a detail page'() {
    equal(typeof routes[''], 'function');
    equal(typeof routes[':id'], 'function');
  },

  // ---------------------------------------------------------------- model
  'the marker set mirrors the server: 33 markers, unique, in suggestion order (PersonMarker.all())'() {
    const all = allMarkers();
    equal(all.length, 33);
    equal(new Set(all.map(markerKey)).size, 33, 'no duplicates');
    deepEqual(all.slice(0, 7).map(markerKey), ['solid:3', 'solid:9', 'solid:0', 'solid:6', 'solid:12', 'solid:15', 'outline:0']);
    deepEqual(all.slice(-4).map(markerKey), ['striped:0', 'striped:6', 'dotted:0', 'dotted:6']);
    ok(all.every((m) => m.tone >= 0 && m.tone <= 15));
  },
  'marker keys round-trip and reject garbage'() {
    deepEqual(parseMarkerKey('square-ring:9'), { style: 'square-ring', tone: 9 });
    equal(markerKey({ style: 'solid', tone: 3 }), 'solid:3');
    equal(parseMarkerKey('solid'), null);
    equal(parseMarkerKey('solid:3;x'), null);
    equal(parseMarkerKey(null), null);
  },
  'short labels count code points like the server: an emoji is one character'() {
    equal(codePoints('😀'), 1);
    equal(codePoints('A😀B'), 3);
    equal(shortLabelProblem('A😀B'), null);
    equal(shortLabelProblem('ABCD'), 'tooLong');
    equal(shortLabelProblem('  AB  '), null, 'trimmed');
    equal(shortLabelProblem(''), null, 'optional when adding');
    equal(shortLabelProblem(' ', { required: true }), 'required');
    equal(nameProblem(''), 'required');
    equal(nameProblem('x'.repeat(101)), 'tooLong');
    equal(nameProblem('Anna'), null);
  },
  'the default short label is the first two letters in upper case (PersonData.defaultShortLabel)'() {
    equal(defaultShortLabel('Anna'), 'AN');
    equal(defaultShortLabel('Opa Karl'), 'OP');
    equal(defaultShortLabel('Ölaf'), 'ÖL');
    equal(defaultShortLabel('7'), '7');
    equal(defaultShortLabel('★'), '★', 'no letter: the first character');
    equal(defaultShortLabel(''), '');
  },
  'markers are grouped by style in picker order; unknown styles go last'() {
    const groups = groupMarkers([{ style: 'zigzag', tone: 1, takenBy: null }, ...allMarkers().reverse().map((m) => ({ ...m, takenBy: null }))]);
    deepEqual(groups.map((g) => g.style), ['solid', 'outline', 'square', 'diamond', 'half', 'square-ring', 'striped', 'dotted', 'zigzag']);
    equal(groups[0].markers.length, 6);
    equal(groupMarkers(null).length, 0);
  },
  'taken markers: own marker counts as free'() {
    const markers = [{ style: 'solid', tone: 3, takenBy: '1' }, { style: 'solid', tone: 9, takenBy: null }];
    ok(takenByOther(markers, { style: 'solid', tone: 3 }, '2'));
    ok(!takenByOther(markers, { style: 'solid', tone: 3 }, '1'));
    ok(!takenByOther(markers, { style: 'solid', tone: 9 }, '2'));
    equal(freeMarkers(markers, '2').length, 1);
    equal(freeMarkers(markers, '1').length, 2);
  },
  'persons sort like the server: sort order, then name, then id'() {
    const out = sortPersons([{ id: '3', name: 'B', sortOrder: 1 }, { id: '2', name: 'A', sortOrder: 1 }, { id: '1', name: 'Z', sortOrder: 0 }]);
    deepEqual(out.map((p) => p.id), ['1', '2', '3']);
  },
  'moveItem moves and clamps; dropIndex counts the midpoints above the pointer'() {
    deepEqual(moveItem(['a', 'b', 'c'], 0, 2), ['b', 'c', 'a']);
    deepEqual(moveItem(['a', 'b', 'c'], 2, -5), ['c', 'a', 'b']);
    deepEqual(moveItem(['a', 'b'], 7, 0), ['a', 'b'], 'unknown index: unchanged');
    equal(dropIndex(5, [10, 30, 50]), 0);
    equal(dropIndex(31, [10, 30, 50]), 2);
    equal(dropIndex(99, [10, 30, 50]), 3);
  },
  'localized server texts: the UI language, German as fallback'() {
    equal(localized({ de: 'Aufgaben', en: 'to-dos' }, 'en'), 'to-dos');
    equal(localized({ de: 'Aufgaben' }, 'en'), 'Aufgaben');
    equal(localized('plain', 'en'), 'plain');
    equal(localized(null, 'de'), '');
  },
  'server validation texts map to translated messages per field'() {
    deepEqual(serverFieldCodes({
      marker: 'already used by Anna', shortLabel: 'must have at most 3 characters', name: 'required',
    }), { marker: 'persons.error.markerTaken', shortLabel: 'persons.error.shortLabelLong', name: 'common.validation.required' });
    deepEqual(serverFieldCodes({ 'marker.tone': 'style solid allows the tones 0, 3' }), { marker: 'persons.error.markerInvalid' });
    deepEqual(serverFieldCodes({ marker: 'every marker is taken; choose one explicitly' }), { marker: 'persons.error.markersFull' });
    deepEqual(serverFieldCodes({ name: 'must contain a visible character' }), { name: 'persons.error.visible' });
    deepEqual(serverFieldCodes({ personIds: 'must list every person exactly once' }), { '': 'persons.error.orderStale' });
    deepEqual(serverFieldCodes(null), {});
  },
  'request bodies: trimmed; an empty short label is left to the server; the marker as {tone, style}'() {
    deepEqual(createBody({ name: ' Anna ', shortLabel: ' ' }), { name: 'Anna' });
    deepEqual(createBody({ name: 'Anna', shortLabel: 'an' }), { name: 'Anna', shortLabel: 'an' });
    deepEqual(updateBody({ name: 'Ben ', shortLabel: 'BE', active: false, marker: 'half:6' }),
      { name: 'Ben', active: false, shortLabel: 'BE', marker: { style: 'half', tone: 6 } });
    deepEqual(updateBody({ name: 'Ben', shortLabel: '', active: true, marker: '' }), { name: 'Ben', active: true });
    equal(usageTotal([{ count: 2 }, { count: '3' }, {}]), 5);
  },

  // ---------------------------------------------------------------- mock (same rules as the server)
  async 'mock: lists persons by sort order with markers of the server set'() {
    const { call, mock } = await mockClient();
    const r = await call('GET', '/api/admin/persons');
    equal(r.status, 200);
    ok(r.body.length >= 2);
    const keys = new Set(allMarkers().map(markerKey));
    ok(r.body.every((p) => keys.has(markerKey(p.marker))), 'every marker is one of the 33');
    deepEqual(r.body.map((p) => p.id), sortPersons(r.body).map((p) => p.id));
    equal(mock.state.persons, mock.persons, 'mock.state.persons is the shared list');
  },
  async 'mock: ?fresh=1 has no persons; the first person gets the first suggested marker and a derived label'() {
    const { call } = await mockClient('fresh=1');
    deepEqual((await call('GET', '/api/admin/persons')).body, []);
    deepEqual((await call('GET', '/api/admin/persons/markers/suggestion')).body, { tone: 3, style: 'solid' });
    const r = await call('POST', '/api/admin/persons', { name: 'Mia' });
    equal(r.status, 201);
    equal(r.body.shortLabel, 'MI');
    deepEqual(r.body.marker, { tone: 3, style: 'solid' });
    equal(r.body.active, true);
    deepEqual((await call('GET', '/api/admin/persons/markers/suggestion')).body, { tone: 9, style: 'solid' }, 'next suggestion');
  },
  async 'mock: rejects a long short label, an empty name and a taken marker like the server'() {
    const { call } = await mockClient();
    const list = (await call('GET', '/api/admin/persons')).body;
    let r = await call('POST', '/api/admin/persons', { name: 'Test', shortLabel: 'ABCD' });
    equal(r.status, 400);
    ok(/at most 3/.test(r.body.fields.shortLabel));
    r = await call('POST', '/api/admin/persons', { name: '  ' });
    equal(r.body.fields.name, 'required');
    r = await call('PUT', `/api/admin/persons/${list[1].id}`, { marker: list[0].marker });
    equal(r.status, 400);
    ok(/already used/.test(r.body.fields.marker));
    r = await call('PUT', `/api/admin/persons/${list[1].id}`, { marker: { style: 'solid', tone: 2 } });
    equal(r.status, 400, 'a tone the style does not allow');
    r = await call('PUT', '/api/admin/persons/nope', { name: 'x' });
    equal(r.status, 404);
  },
  async 'mock: update changes only the given properties; markers list who has which'() {
    const { call } = await mockClient();
    const [first] = (await call('GET', '/api/admin/persons')).body;
    const r = await call('PUT', `/api/admin/persons/${first.id}`, { active: false });
    equal(r.body.active, false);
    equal(r.body.name, first.name);
    const markers = (await call('GET', '/api/admin/persons/markers')).body;
    equal(markers.length, 33);
    equal(markers.find((m) => markerKey(m) === markerKey(first.marker)).takenBy, first.id);
    const free = markers.find((m) => m.takenBy === null);
    const moved = await call('PUT', `/api/admin/persons/${first.id}`, { marker: { tone: free.tone, style: free.style } });
    equal(moved.status, 200);
    const after = (await call('GET', '/api/admin/persons/markers')).body;
    equal(after.find((m) => markerKey(m) === markerKey(first.marker)).takenBy, null, 'the old marker is free again');
  },
  async 'mock: the order must name every person once'() {
    const { call } = await mockClient();
    const ids = (await call('GET', '/api/admin/persons')).body.map((p) => p.id);
    let r = await call('PUT', '/api/admin/persons/order', { personIds: ids.slice(1) });
    equal(r.status, 400);
    r = await call('PUT', '/api/admin/persons/order', { personIds: [...ids].reverse() });
    equal(r.status, 200);
    deepEqual(r.body.map((p) => p.id), [...ids].reverse());
    deepEqual((await call('GET', '/api/admin/persons')).body.map((p) => p.id), [...ids].reverse());
  },
  async 'mock: usage and delete with ?items=shared|delete; the person is gone afterwards'() {
    const { call } = await mockClient();
    const [first] = (await call('GET', '/api/admin/persons')).body;
    const usage = (await call('GET', `/api/admin/persons/${first.id}/usage`)).body;
    equal(usage.person.id, first.id);
    ok(Array.isArray(usage.usage));
    ok(usage.usage.every((u) => u.what.de && u.what.en && u.whenDeleted.de && Number.isInteger(u.count)));
    equal((await call('DELETE', `/api/admin/persons/${first.id}?items=bogus`)).status, 400);
    equal((await call('DELETE', `/api/admin/persons/${first.id}?items=delete`)).status, 204);
    equal((await call('GET', `/api/admin/persons/${first.id}`)).status, 404);
    ok(!(await call('GET', '/api/admin/persons')).body.some((p) => p.id === first.id));
  },
  async 'mock: at most 30 persons (409 limit_reached)'() {
    const { call } = await mockClient('fresh=1');
    for (let i = 0; i < MAX_PERSONS; i += 1) equal((await call('POST', '/api/admin/persons', { name: `P${i}` })).status, 201);
    const r = await call('POST', '/api/admin/persons', { name: 'one too many' });
    equal(r.status, 409);
    equal(r.body.code, 'limit_reached');
  },
  async 'mock: CSRF is checked on writes'() {
    const { mock } = await mockClient();
    const res = await mock.fetch('/api/admin/persons', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{"name":"X"}' });
    equal(res.status, 403);
  },

  'drag auto-scroll: 0 in the middle, negative near the top, positive near the bottom, faster at the edge'() {
    equal(edgeScrollSpeed(400, 0, 800), 0);
    ok(edgeScrollSpeed(10, 0, 800) < 0, 'up near the top');
    ok(edgeScrollSpeed(790, 0, 800) > 0, 'down near the bottom');
    ok(edgeScrollSpeed(799, 0, 800) > edgeScrollSpeed(700, 0, 800), 'faster towards the edge');
    equal(edgeScrollSpeed(800 - 121, 0, 800), 0, 'the zone is at most 120 px');
    ok(edgeScrollSpeed(915 - 100, 0, 915) > 0, 'the zone reaches above a phone tab bar (about 84 px)');
    ok(edgeScrollSpeed(-50, 0, 800) >= -18 && edgeScrollSpeed(2000, 0, 800) <= 18, 'bounded outside the area');
    equal(edgeScrollSpeed(100, 100, 100), 0, 'no visible area');
  },
  'the add limit: "+" explains the limit at 30 persons instead of opening the sheet'() {
    equal(MAX_PERSONS, 30);
    equal(atLimit(null), false, 'unknown count: ask the server');
    equal(atLimit(29), false);
    equal(atLimit(30), true);
    equal(atLimit(31), true);
  },
  'a marker taken meanwhile is recognised (then the picker is reloaded)'() {
    ok(markerTakenError({ kind: 'validation', fields: { marker: 'already used by Ben' } }));
    ok(!markerTakenError({ kind: 'validation', fields: { shortLabel: 'must have at most 3 characters' } }));
    ok(!markerTakenError({ kind: 'conflict' }));
    ok(!markerTakenError(null));
  },

  // ---------------------------------------------------------------- DOM
  'DOM: the marker picker offers the 33 markers; others are disabled with the owner label; own one checked'() {
    needsDom();
    const markers = allMarkers().map((m) => ({ ...m, takenBy: markerKey(m) === 'solid:3' ? '1' : markerKey(m) === 'outline:0' ? '2' : null }));
    const persons = [{ id: '1', name: 'Anna', shortLabel: 'AN', marker: { style: 'solid', tone: 3 } }, { id: '2', name: 'Ben', shortLabel: 'BE', marker: { style: 'outline', tone: 0 } }];
    let changed = null;
    const picker = markerPicker({ markers, person: persons[0], persons, onChange: (m) => (changed = m) });
    const radios = [...picker.querySelectorAll('input[type=radio][name=marker]')];
    equal(radios.length, 33);
    equal(picker.querySelectorAll('fieldset').length, 8);
    equal(radios.filter((r) => r.checked).map((r) => r.value).join(), 'solid:3');
    deepEqual(radios.filter((r) => r.disabled).map((r) => r.value), ['outline:0']);
    const taken = picker.querySelector('.persons-swatch.is-taken');
    equal(taken.querySelector('.ui-person-label').textContent, 'BE', 'the owner label is shown');
    ok(radios.every((r) => picker.querySelector(`label[for="${r.id}"]`)), 'every radio has a label');
    picker.setLabel('XY');
    equal(picker.querySelector('input[value="solid:9"] + label .ui-person-label').textContent, 'XY');
    equal(taken.querySelector('.ui-person-label').textContent, 'BE', 'taken swatches keep the owner label');
    const half = radios.find((r) => r.value === 'half:6');
    half.checked = true;
    half.dispatchEvent(new Event('change', { bubbles: true }));
    deepEqual(changed, { style: 'half', tone: 6 });
    deepEqual(picker.value(), { style: 'half', tone: 6 });
  },
  'DOM: a marker outside the set (older data) stays selectable'() {
    needsDom();
    const person = { id: '1', name: 'Anna', shortLabel: 'AN', marker: { style: 'solid', tone: 2 } };
    const picker = markerPicker({ markers: allMarkers().map((m) => ({ ...m, takenBy: null })), person, persons: [person] });
    equal(picker.querySelectorAll('input[name=marker]').length, 34);
    equal(picker.querySelector('input:checked').value, 'solid:2');
  },
  'DOM: the Kindle preview highlights the marker tone on the 16-step gray scale'() {
    needsDom();
    const p = kindlePreview({ name: 'Anna', shortLabel: 'AN', marker: { style: 'solid', tone: 3 } });
    const steps = [...p.querySelectorAll('.persons-scale-step')];
    equal(steps.length, 16);
    equal(steps.findIndex((s) => s.classList.contains('is-current')), 3);
    p.update({ marker: { style: 'dotted', tone: 6 }, shortLabel: 'XY' });
    equal(steps.findIndex((s) => s.classList.contains('is-current')), 6);
    ok(p.querySelector('.ui-person.is-dotted'), 'the style is drawn');
    equal(p.querySelector('.ui-person-label').textContent, 'XY');
    equal(p.querySelector('.ui-person').getAttribute('aria-label'), 'Anna');
  },
  'DOM: reorder by keyboard and handle tap; each move reports the new order once'() {
    needsDom();
    const ul = document.createElement('ul');
    for (const id of ['a', 'b', 'c']) {
      const li = document.createElement('li');
      li.dataset.id = id;
      const b = document.createElement('button');
      b.className = 'grip';
      li.append(b);
      ul.append(li);
    }
    document.body.append(ul);
    const moves = [];
    const taps = [];
    const ctrl = makeReorderable({ list: ul, handle: '.grip', onMove: (ids, id) => moves.push(`${id}:${ids.join('')}`), onTap: (li) => taps.push(li.dataset.id) });
    try {
      const grip = (id) => ul.querySelector(`li[data-id="${id}"] .grip`);
      grip('a').dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
      deepEqual(ctrl.ids(), ['b', 'a', 'c']);
      grip('a').dispatchEvent(new KeyboardEvent('keydown', { key: 'End', bubbles: true }));
      deepEqual(ctrl.ids(), ['b', 'c', 'a']);
      grip('b').dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowUp', bubbles: true }));
      deepEqual(ctrl.ids(), ['b', 'c', 'a'], 'the first cannot move up');
      ctrl.move('a', 0);
      deepEqual(moves, ['a:bac', 'a:bca', 'a:abc']);
      grip('c').click();
      deepEqual(taps, ['c']);
    } finally {
      ctrl.destroy();
      ul.remove();
    }
  },
  'DOM: server errors are translated inline; a marker error goes to the picker slot'() {
    needsDom();
    const form = document.createElement('form');
    const input = document.createElement('input');
    input.name = 'shortLabel';
    input.id = 'persons-test-label';
    const wrap = document.createElement('div');
    wrap.className = 'ui-field';
    wrap.append(input);
    form.append(wrap);
    document.body.append(form);
    try {
      const ctx = { t: (k, p) => (p ? `${k}${JSON.stringify(p)}` : k) };
      let marker = 'unset';
      showServerErrors(ctx, form, { kind: 'validation', fields: { shortLabel: 'must have at most 3 characters', marker: 'already used by Anna' } }, { onMarker: (t) => (marker = t) });
      equal(marker, 'persons.error.markerTaken');
      equal(input.getAttribute('aria-invalid'), 'true');
      showServerErrors(ctx, form, { kind: 'limit_reached' }, { onMarker: (t) => (marker = t) });
      equal(marker, null, 'cleared');
      ok(form.querySelector('.ui-form-alert').textContent.includes('persons.error.limit'));
      ok(!input.hasAttribute('aria-invalid'), 'old field errors are cleared');
    } finally {
      form.remove();
    }
  },
  'DOM: the delete sheet focuses "Abbrechen" and Enter on a radio does not submit (no single key deletes)'() {
    needsDom();
    const dialog = document.createElement('dialog');
    const form = document.createElement('form');
    const radio = Object.assign(document.createElement('input'), { type: 'radio', name: 'items', value: 'shared' });
    const text = Object.assign(document.createElement('input'), { type: 'text', name: 'x' });
    const foot = document.createElement('div');
    foot.className = 'ui-sheet-foot';
    const cancel = Object.assign(document.createElement('button'), { type: 'button' });
    cancel.dataset.cancel = '';
    foot.append(cancel);
    form.append(radio, text, foot);
    dialog.append(form);
    document.body.append(dialog);
    try {
      guardDeleteSheet(dialog, form);
      equal(dialog.querySelector('[autofocus]'), cancel, 'openSheet focuses [autofocus] first');
      const enter = (el) => {
        const e = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true });
        el.dispatchEvent(e);
        return e.defaultPrevented;
      };
      ok(enter(radio), 'Enter on a radio is swallowed (no implicit submit)');
      ok(!enter(text), 'other keys and controls are untouched');
    } finally {
      dialog.remove();
    }
  },
  'DOM: refresh() redraws taken markers; a choice taken meanwhile falls back to the own marker'() {
    needsDom();
    const anna = { id: '1', name: 'Anna', shortLabel: 'AN', marker: { style: 'solid', tone: 3 } };
    const ben = { id: '2', name: 'Ben', shortLabel: 'BE', marker: { style: 'outline', tone: 0 } };
    const state = (taken) => allMarkers().map((m) => ({ ...m, takenBy: taken[markerKey(m)] ?? null }));
    const picker = markerPicker({ markers: state({ 'solid:3': '1', 'outline:0': '2' }), person: anna, persons: [anna, ben] });
    picker.setLabel('XY');
    const radio = (key) => picker.querySelector(`input[name=marker][value="${key}"]`);
    radio('half:6').checked = true;
    // Ben took half:6 in another tab
    const ben2 = { ...ben, marker: { style: 'half', tone: 6 } };
    const chosen = picker.refresh(state({ 'solid:3': '1', 'half:6': '2' }), [anna, ben2]);
    deepEqual(chosen, { style: 'solid', tone: 3 }, 'back to the own marker');
    ok(radio('half:6').disabled, 'the marker taken meanwhile cannot be picked');
    ok(!radio('half:6').checked);
    ok(!radio('outline:0').disabled, 'a marker freed meanwhile can be picked');
    equal(radio('half:6').closest('.persons-swatch').querySelector('.ui-person-label').textContent, 'BE', 'owner label');
    equal(radio('solid:9').nextElementSibling.querySelector('.ui-person-label').textContent, 'XY', 'free swatches keep the edited label');
    // a choice that is still free stays
    radio('dotted:0').checked = true;
    deepEqual(picker.refresh(state({ 'solid:3': '1', 'half:6': '2' }), [anna, ben2]), { style: 'dotted', tone: 0 });
  },
};
