import { ok, equal } from './assert.js';
import { createUiMock, routeKey } from '../core/mock.js';
import { SECTIONS } from '../sections/index.js';

export const tests = {
  'mock routes: param names do not matter for the identity of a route'() {
    equal(routeKey('GET', ['api', 'admin', 'x', ':id']), routeKey('GET', ['api', 'admin', 'x', ':targetId']));
    ok(routeKey('GET', ['api', 'x']) !== routeKey('POST', ['api', 'x']));
  },
  async 'mock routes: a second registration of the same method + path throws instead of shadowing'() {
    const mock = await createUiMock({ loadExtensions: false });
    mock.route('GET', '/api/admin/x/:id', () => 1);
    let err = null;
    try {
      mock.route('get', '/api/admin/x/:other', () => 2);
    } catch (e) {
      err = e;
    }
    ok(err, 'duplicate registration throws');
    ok(/already registered/.test(err.message), err.message);
    mock.route('POST', '/api/admin/x/:id', () => 3); // another method is another route
  },
  async 'mock routes: all section mocks install without clashes; every route is owned by a section'() {
    const mock = await createUiMock(); // throws on a clash between two sections
    const ids = new Set(SECTIONS.map((s) => s.id));
    for (const r of mock.routes) ok(ids.has(r.owner), `${r.method} /${r.pattern} has owner ${r.owner}`);
    equal(mock.ownerOf('GET', '/api/admin/__none__'), undefined);
  },
};
