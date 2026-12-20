// Messages editor: the addressee persons picker (pure logic) and its texts in both languages.
import { deepEqual, equal, ok } from './assert.js';
import {
  addresseeOptions, addresseePayload, addresseePersons, toggleAddressee,
} from '../../messages/addressees.js';

const PERSONS = [
  { id: '2', name: 'Ben', shortLabel: 'BE', marker: { tone: 9, style: 'solid' }, active: true },
  { id: '1', name: 'Anna', shortLabel: 'AN', marker: { tone: 3, style: 'solid' }, active: true },
  { id: '3', name: 'Oma', shortLabel: 'OM', marker: { tone: 0, style: 'outline' }, active: false },
];

export const tests = {
  'the picker offers active persons in the household order, plus selected inactive ones'() {
    const options = addresseeOptions(PERSONS, []);
    deepEqual(options.map((o) => o.id), ['2', '1']);
    ok(options.every((o) => !o.selected && !o.inactive));
    const withInactive = addresseeOptions(PERSONS, [3, '1']);
    deepEqual(withInactive.map((o) => [o.id, o.selected, o.inactive]),
      [['2', false, false], ['1', true, false], ['3', true, true]]);
  },
  'the payload keeps existing persons only, as strings, in the household order'() {
    deepEqual(addresseePayload(PERSONS, ['1', 2, '99']), ['2', '1']);
    deepEqual(addresseePayload(PERSONS, []), []);
    deepEqual(addresseePayload(PERSONS, undefined), []);
    deepEqual(addresseePayload([], ['1']), []);
  },
  'toggling adds and removes one id without changing the old selection'() {
    const before = new Set(['1']);
    const added = toggleAddressee(before, 2, true);
    deepEqual([...added].sort(), ['1', '2']);
    deepEqual([...before], ['1']);
    deepEqual([...toggleAddressee(added, '1', false)], ['2']);
    deepEqual([...toggleAddressee(added, '5', false)].sort(), ['1', '2']);
  },
  'the list shows the addressees that still exist'() {
    deepEqual(addresseePersons(PERSONS, ['1', '42']).map((p) => p.name), ['Anna']);
    equal(addresseePersons(PERSONS, null).length, 0);
  },
  async 'the picker texts and the server\'s addressee problem exist in German and English'(ctx) {
    // the messages section of the admin UI (ui/sections/messages/), its strings in ui/messages/messages.<lang>.json
    const bundle = async (lang) => ({
      ...JSON.parse(await ctx.readText(`ui/messages/common.${lang}.json`)),
      ...JSON.parse(await ctx.readText(`ui/messages/messages.${lang}.json`)),
    });
    const de = await bundle('de');
    const en = await bundle('en');
    const source = await ctx.readText('ui/sections/messages/detail.js');
    const keys = [...source.matchAll(/t\('(messages\.addressee[\w.]*)'/g)].map((m) => m[1]);
    ok(keys.length >= 4, 'the view uses the addressee texts');
    for (const key of [...keys, 'messages.problem.addressees']) {
      ok(typeof de[key] === 'string' && de[key] !== '', `de: ${key}`);
      ok(typeof en[key] === 'string' && en[key] !== '', `en: ${key}`);
    }
    ok((await ctx.readText('ui/sections/messages/model.js')).includes('addressees: addresseePayload('), 'the save payload carries the addressees');
  },
};
