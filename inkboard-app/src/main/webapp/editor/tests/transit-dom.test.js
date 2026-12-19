// Transit commute cards: no literal "null" text (verifier gate M5: DOM replaceChildren(null) inserts "null").
// Runs in the browser against the real DOM and under node against a minimal DOM stand-in with the same
// replaceChildren/append semantics (non-node arguments become text).
import { ok, equal } from './assert.js';

class FakeNode {
  constructor(tag) {
    this.tagName = tag.toUpperCase();
    this.childNodes = [];
    this.attributes = {};
    this.ownText = '';
    this.style = { setProperty() {} };
  }
  set textContent(value) {
    this.childNodes = [];
    this.ownText = String(value);
  }
  get textContent() {
    return this.ownText + this.childNodes.map((c) => c.textContent).join('');
  }
  setAttribute(name, value) {
    this.attributes[name] = String(value);
  }
  getAttribute(name) {
    return this.attributes[name] ?? null;
  }
  addEventListener() {}
  append(...children) {
    // DOM semantics: anything that is not a node is converted to a string (null -> "null")
    for (const child of children) {
      this.childNodes.push(child instanceof FakeNode ? child : new FakeText(String(child)));
    }
  }
  replaceChildren(...children) {
    this.childNodes = [];
    this.ownText = '';
    this.append(...children);
  }
}

class FakeText extends FakeNode {
  constructor(text) {
    super('#text');
    this.ownText = text;
  }
}

async function withDom(fn) {
  const installed = typeof document === 'undefined';
  if (installed) {
    globalThis.document = {
      createElement: (tag) => new FakeNode(tag),
      documentElement: { lang: 'de' },
    };
  }
  try {
    return await fn();
  } finally {
    if (installed) {
      delete globalThis.document;
    }
  }
}

const persons = [{ id: 'p1', name: 'Anna', shortLabel: 'AN', marker: { tone: 2, style: 'solid' } }];
const providers = [{ id: 'efa', name: 'EFA-BW' }];
const base = {
  id: 'c1', name: 'Anna Heilbronn', personIds: ['p1'], providerId: 'efa', stopName: 'Lauffen (Neckar), Bahnhof',
  walkingMinutes: 8, enabled: true, windows: [{ days: ['MON'], start: '06:30', end: '08:00' }],
};

async function render(commute) {
  return withDom(async () => {
    const { commuteSummary } = await import('../../js/transit.js');
    const item = document.createElement('li');
    // exactly as the card's show(): the summary goes straight into replaceChildren
    item.replaceChildren(...commuteSummary(commute, persons, providers), document.createElement('div'));
    return item;
  });
}

export const tests = {
  async 'an active commute card has no "null" text'() {
    const item = await render({ ...base, active: true, nextWindowStart: null });
    ok(!item.textContent.includes('null'), item.textContent);
    ok(item.textContent.includes('Anna Heilbronn'));
  },
  async 'an inactive and a disabled commute card have no "null" text'() {
    const inactive = await render({ ...base, active: false, nextWindowStart: '2026-12-07T05:30:00Z' });
    ok(!inactive.textContent.includes('null'), inactive.textContent);
    const disabled = await render({ ...base, enabled: false, active: false, personIds: [], nextWindowStart: null });
    ok(!disabled.textContent.includes('null'), disabled.textContent);
  },
  async 'nodes() drops null, undefined and false and flattens'() {
    const { nodes } = await import('../../js/transit.js');
    equal(nodes(null, ['a', [undefined, 'b']], false, 'c').join(''), 'abc');
  },
};
