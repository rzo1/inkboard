// A minimal DOM for running the rich-text model tests under node (no jsdom, no npm), plus a small
// tolerant HTML parser for test inputs. In the browser the tests use the real DOM and DOMParser
// instead, so both are exercised by the same assertions.

class FakeNode {
  constructor(nodeType, nodeName) {
    this.nodeType = nodeType;
    this.nodeName = nodeName;
    this.childNodes = [];
    this.parentNode = null;
  }

  appendChild(child) {
    if (child.nodeType === 11) {
      for (const c of [...child.childNodes]) this.appendChild(c);
      child.childNodes = [];
      return child;
    }
    if (child.parentNode) {
      const siblings = child.parentNode.childNodes;
      siblings.splice(siblings.indexOf(child), 1);
    }
    child.parentNode = this;
    this.childNodes.push(child);
    return child;
  }

  get textContent() {
    if (this.nodeType === 3 || this.nodeType === 8) return this.nodeValue;
    return this.childNodes.map((c) => (c.nodeType === 8 ? '' : c.textContent)).join('');
  }
}

class FakeText extends FakeNode {
  constructor(text) {
    super(3, '#text');
    this.nodeValue = text;
  }
}

class FakeComment extends FakeNode {
  constructor(text) {
    super(8, '#comment');
    this.nodeValue = text;
  }
}

class FakeElement extends FakeNode {
  constructor(name) {
    super(1, name.toUpperCase());
    this.attributes = new Map();
  }

  getAttribute(name) {
    const key = name.toLowerCase();
    return this.attributes.has(key) ? this.attributes.get(key) : null;
  }

  setAttribute(name, value) {
    this.attributes.set(name.toLowerCase(), String(value));
  }
}

export const fakeDocument = {
  createElement: (name) => new FakeElement(name),
  createTextNode: (text) => new FakeText(String(text)),
  createComment: (text) => new FakeComment(String(text)),
  createDocumentFragment: () => new FakeNode(11, '#document-fragment'),
};

const VOID = new Set(['BR', 'HR', 'IMG', 'INPUT', 'META', 'LINK', 'WBR', 'AREA', 'BASE', 'COL', 'EMBED', 'SOURCE',
  'TRACK', 'PARAM']);
const RAW = new Set(['SCRIPT', 'STYLE', 'TEXTAREA', 'TITLE']);
const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0', hellip: '…', bdquo: '„',
  ldquo: '“', rdquo: '”', euro: '€', auml: 'ä', ouml: 'ö', uuml: 'ü', szlig: 'ß' };

function decode(text) {
  return text.replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (match, entity) => {
    if (entity[0] === '#') {
      const cp = entity[1] === 'x' || entity[1] === 'X' ? parseInt(entity.slice(2), 16) : parseInt(entity.slice(1), 10);
      return cp > 0 && cp <= 0x10ffff && !(cp >= 0xd800 && cp <= 0xdfff) ? String.fromCodePoint(cp) : '�';
    }
    return ENTITIES[entity.toLowerCase()] ?? match;
  });
}

/** Parses an HTML fragment into a <body> element of the fake DOM (good enough for test inputs). */
export function parseHtml(html) {
  const body = new FakeElement('body');
  const stack = [body];
  const top = () => stack[stack.length - 1];
  let i = 0;
  while (i < html.length) {
    if (html.startsWith('<!--', i)) {
      const end = html.indexOf('-->', i + 4);
      top().appendChild(new FakeComment(html.slice(i + 4, end < 0 ? html.length : end)));
      i = end < 0 ? html.length : end + 3;
      continue;
    }
    if (html[i] === '<' && /[a-zA-Z/!?]/.test(html[i + 1] || '')) {
      const end = html.indexOf('>', i);
      if (end < 0) break;
      const tag = html.slice(i + 1, end);
      i = end + 1;
      if (tag[0] === '!' || tag[0] === '?') continue;
      if (tag[0] === '/') {
        const name = tag.slice(1).trim().toUpperCase();
        for (let s = stack.length - 1; s > 0; s--) {
          if (stack[s].nodeName === name) {
            stack.length = s;
            break;
          }
        }
        continue;
      }
      const nameMatch = /^([a-zA-Z][\w:-]*)/.exec(tag);
      const element = new FakeElement(nameMatch[1]);
      const attributes = /([^\s=/]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?/g;
      attributes.lastIndex = nameMatch[1].length;
      let m;
      while ((m = attributes.exec(tag)) !== null) {
        element.setAttribute(m[1], decode(m[2] ?? m[3] ?? m[4] ?? ''));
      }
      // <p> and <li> close an open one of the same kind
      if ((element.nodeName === 'P' || element.nodeName === 'LI') && top().nodeName === element.nodeName) {
        stack.pop();
      }
      top().appendChild(element);
      if (RAW.has(element.nodeName)) {
        const close = html.toLowerCase().indexOf(`</${element.nodeName.toLowerCase()}`, i);
        const stop = close < 0 ? html.length : close;
        element.appendChild(new FakeText(html.slice(i, stop)));
        i = close < 0 ? html.length : html.indexOf('>', close) + 1;
        continue;
      }
      if (!VOID.has(element.nodeName) && !tag.endsWith('/')) stack.push(element);
      continue;
    }
    const next = html.indexOf('<', i + 1);
    const stop = next < 0 ? html.length : next;
    top().appendChild(new FakeText(decode(html.slice(i, stop))));
    i = stop;
  }
  return body;
}

/** Serializes a fake (or real) DOM subtree for assertions: tags lower case, attributes sorted. */
export function serialize(node) {
  let out = '';
  for (const child of Array.from(node.childNodes)) {
    if (child.nodeType === 3) {
      out += child.nodeValue.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    } else if (child.nodeType === 1) {
      const name = child.nodeName.toLowerCase();
      const names = child.attributes instanceof Map ? [...child.attributes.keys()]
        : Array.from(child.attributes).map((a) => a.name);
      const attrs = names.sort().map((a) => ` ${a}="${child.getAttribute(a)}"`).join('');
      out += VOID.has(child.nodeName) ? `<${name}${attrs}>` : `<${name}${attrs}>${serialize(child)}</${name}>`;
    }
  }
  return out;
}
