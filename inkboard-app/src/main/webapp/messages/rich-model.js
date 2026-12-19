// Rich-text document model of the messages module, and the conversion between it and the DOM of the
// contenteditable editor. The model is what the server stores (it never receives HTML):
//
//   {version: 1, paragraphs: [{align?: 'left'|'center'|'right', bullet?: true,
//                              runs: [{text, bold?, italic?, underline?, size?: 'S'|'M'|'L'|'XL'}]}]}
//
// Line breaks inside a paragraph are '\n' in a run's text. Defaults (left, no bullet, not bold,
// size M) are omitted, like the server's canonical form.
//
// domToModel() is also the paste sanitizer: it walks any DOM (the editor's, or pasted HTML parsed
// into an inert document) and keeps only what the whitelist knows. Everything else (scripts,
// styles, images, links, colors, fonts, classes, event handlers) is dropped; only text survives.
//
// The code uses a minimal DOM interface (nodeType, nodeName, childNodes, nodeValue, getAttribute,
// parentNode; createElement, createTextNode, appendChild, setAttribute), so it runs in the browser
// and under node with the tests' fake DOM.

export const SIZES = ['S', 'M', 'L', 'XL'];
export const ALIGNS = ['left', 'center', 'right'];
/** Server limits (DocumentParser), mirrored for the counter; the server decides. */
export const MAX_CHARACTERS = 2000;
export const MAX_PARAGRAPHS = 100;

// <font size> of execCommand('fontSize') per size, and back
const FONT_SIZE_OF = { S: '2', M: '3', L: '5', XL: '6' };
const EMPTY_STYLE = Object.freeze({ bold: false, italic: false, underline: false, size: 'M' });

const SKIPPED = new Set(['SCRIPT', 'STYLE', 'TEMPLATE', 'HEAD', 'TITLE', 'META', 'LINK', 'IFRAME', 'FRAME',
  'OBJECT', 'EMBED', 'NOSCRIPT', 'IMG', 'PICTURE', 'VIDEO', 'AUDIO', 'CANVAS', 'SVG', 'MATH', 'INPUT', 'BUTTON',
  'SELECT', 'TEXTAREA', 'OPTION', 'RP', 'RT']);
const BLOCKS = new Set(['P', 'DIV', 'LI', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'BLOCKQUOTE', 'PRE', 'ADDRESS',
  'ARTICLE', 'SECTION', 'HEADER', 'FOOTER', 'ASIDE', 'NAV', 'MAIN', 'FIGURE', 'FIGCAPTION', 'DD', 'DT', 'DL',
  'UL', 'OL', 'TABLE', 'TBODY', 'THEAD', 'TFOOT', 'TR', 'TD', 'TH', 'CAPTION', 'HR', 'FORM', 'FIELDSET',
  'CENTER', 'BODY', 'HTML']);
const HEADING_SIZE = { H1: 'XL', H2: 'L', H3: 'L' };

/** An empty document: one empty paragraph. */
export function emptyModel() {
  return { version: 1, paragraphs: [] };
}

function nameOf(node) {
  return String(node.nodeName || '').toUpperCase();
}

function attr(node, name) {
  const value = node.getAttribute ? node.getAttribute(name) : null;
  return value === null || value === undefined ? null : String(value);
}

/** The declarations of a style attribute, lower-case property names: {"font-weight": "bold"}. */
export function parseStyle(text) {
  const result = {};
  if (!text) {
    return result;
  }
  for (const declaration of String(text).split(';')) {
    const colon = declaration.indexOf(':');
    if (colon > 0) {
      const property = declaration.slice(0, colon).trim().toLowerCase();
      const value = declaration.slice(colon + 1).replace(/!important/i, '').trim().toLowerCase();
      if (property && value) {
        result[property] = value;
      }
    }
  }
  return result;
}

function fontSizeToSize(value) {
  const n = Number.parseInt(value, 10);
  if (!Number.isFinite(n)) {
    return null;
  }
  if (n <= 2) return 'S';
  if (n === 3) return 'M';
  if (n <= 5) return 'L';
  return 'XL';
}

/**
 * The inline style an element gives its content, starting from the inherited one. Only bold,
 * italic, underline and the editor's own sizes are recognized; pasted font sizes are ignored
 * (they would turn every paste into a size soup), except headings.
 */
export function inlineStyle(node, inherited = EMPTY_STYLE, { ownSizes = true } = {}) {
  const name = nameOf(node);
  const style = { ...inherited };
  if (name === 'B' || name === 'STRONG') style.bold = true;
  if (name === 'I' || name === 'EM' || name === 'CITE' || name === 'DFN' || name === 'VAR') style.italic = true;
  if (name === 'U' || name === 'INS') style.underline = true;
  if (HEADING_SIZE[name]) {
    style.bold = true;
    style.size = HEADING_SIZE[name];
  }
  if (ownSizes) {
    if (name === 'FONT' && attr(node, 'size') !== null) {
      style.size = fontSizeToSize(attr(node, 'size')) || style.size;
    }
    const dataSize = attr(node, 'data-size');
    if (dataSize && SIZES.includes(dataSize.toUpperCase())) {
      style.size = dataSize.toUpperCase();
    }
  }
  const css = parseStyle(attr(node, 'style'));
  const weight = css['font-weight'];
  if (weight) {
    if (weight === 'bold' || weight === 'bolder') style.bold = true;
    else if (weight === 'normal' || weight === 'lighter') style.bold = false;
    else if (/^\d+$/.test(weight)) style.bold = Number(weight) >= 600;
  }
  const fontStyle = css['font-style'];
  if (fontStyle) {
    style.italic = fontStyle.startsWith('italic') || fontStyle.startsWith('oblique');
  }
  const decoration = css['text-decoration-line'] || css['text-decoration'];
  if (decoration) {
    if (decoration.includes('underline')) style.underline = true;
    else if (decoration === 'none') style.underline = false;
  }
  return style;
}

function blockAlign(node) {
  const own = attr(node, 'data-align');
  if (own && ALIGNS.includes(own)) return own;
  const css = parseStyle(attr(node, 'style'));
  const value = (css['text-align'] || attr(node, 'align') || '').toLowerCase();
  if (nameOf(node) === 'CENTER' || value === 'center' || value === '-webkit-center') return 'center';
  if (value === 'right' || value === 'end' || value === '-webkit-right') return 'right';
  if (value === 'left' || value === 'start' || value === 'justify' || value === '-webkit-left') return 'left';
  return null;
}

/**
 * Drops what the server refuses or strips: C0/C1 controls (line feeds stay), bidi controls,
 * unpaired surrogates, private-use characters and noncharacters (pasted text often carries
 * invisible marks; refusing the whole save for them would only confuse). Tabs and no-break
 * spaces become spaces. The server validates again (DocumentText).
 */
export function cleanText(text, { keepMarker = false } = {}) {
  const cleaned = String(text)
    .replace(/\r\n?/g, '\n')
    .replace(/[\u2028\u2029]/g, '\n')
    .replace(/[\t\u00a0\u202f]/g, ' ')
    // eslint-disable-next-line no-control-regex
    .replace(/[\u0000-\u0008\u000b-\u001f\u007f-\u009f]/g, '')
    .replace(/[\u202a-\u202e\u2066-\u2069\u200e\u200f\u061c]/g, '')
    .replace(/[\ud800-\udbff](?![\udc00-\udfff])|(?<![\ud800-\udbff])[\udc00-\udfff]/g, '')
    .replace(/[\ue000-\uf8ff\ufdd0-\ufdef\ufffe\uffff]/g, '')
    .replace(/[\udb80-\udbff][\udc00-\udfff]/g, '');
  // U+FFFC (object replacement) is no text; it only ever marks the caret while pasting
  return keepMarker ? cleaned : cleaned.replace(/\ufffc/g, '');
}

function sameStyle(a, b) {
  return a.bold === b.bold && a.italic === b.italic && a.underline === b.underline && a.size === b.size;
}

/**
 * The model of a DOM subtree (the children of root).
 * Options: collapse: true collapses white space like HTML does (pasted HTML); the editor uses
 * white-space: pre-wrap, so its text is taken as is.
 */
export function domToModel(root, { collapse = false, ownSizes = true, keepMarker = false } = {}) {
  const paragraphs = [];
  let current = null; // {align, bullet, runs: [{text, style}], trailingBreak}

  function open(align, bullet) {
    current = { align, bullet, runs: [], trailingBreak: false };
  }

  function flush() {
    if (current === null) {
      return;
    }
    const runs = current.runs;
    // a single trailing <br> is the browser's placeholder and shows nothing
    if (current.trailingBreak && runs.length > 0) {
      const last = runs[runs.length - 1];
      last.text = last.text.slice(0, -1);
      if (last.text === '') {
        runs.pop();
      }
    }
    if (collapse) {
      // leading and trailing white space of a block does not show in HTML
      while (runs.length && /^ /.test(runs[0].text)) {
        runs[0].text = runs[0].text.replace(/^ +/, '');
        if (runs[0].text === '') runs.shift(); else break;
      }
      while (runs.length && / $/.test(runs[runs.length - 1].text)) {
        const last = runs[runs.length - 1];
        last.text = last.text.replace(/ +$/, '');
        if (last.text === '') runs.pop(); else break;
      }
    }
    const paragraph = {};
    if (current.align && current.align !== 'left') paragraph.align = current.align;
    if (current.bullet) paragraph.bullet = true;
    paragraph.runs = runs.filter((run) => run.text !== '').map(toRun);
    paragraphs.push(paragraph);
    current = null;
  }

  function ensure(align, bullet) {
    if (current === null) {
      open(align, bullet);
    }
  }

  function append(text, style, block) {
    if (collapse && text.startsWith(' ')) {
      const last = current === null ? null : current.runs[current.runs.length - 1];
      if (!last || last.text.endsWith(' ') || last.text.endsWith('\n')) {
        text = text.replace(/^ +/, '');
      }
    }
    if (text === '') {
      return;
    }
    ensure(block.align, block.bullet);
    const runs = current.runs;
    current.trailingBreak = false;
    const last = runs[runs.length - 1];
    if (last && sameStyle(last.style, style)) {
      last.text += text;
    } else {
      runs.push({ text, style });
    }
  }

  function walk(node, style, block, depth) {
    if (depth > 200) {
      return; // pathological nesting: ignore the rest
    }
    for (const child of Array.from(node.childNodes || [])) {
      if (child.nodeType === 3) {
        // HTML white space collapses, no-break spaces do not
        const raw = collapse ? String(child.nodeValue || '').replace(/[ \t\n\r\f]+/g, ' ') : child.nodeValue || '';
        append(cleanText(raw, { keepMarker }), style, block);
        continue;
      }
      if (child.nodeType !== 1) {
        continue; // comments, processing instructions
      }
      const name = nameOf(child);
      if (SKIPPED.has(name) || attr(child, 'hidden') !== null || attr(child, 'aria-hidden') === 'true'
          || /display\s*:\s*none/i.test(attr(child, 'style') || '')) {
        continue;
      }
      if (name === 'BR') {
        ensure(block.align, block.bullet);
        append('\n', style, block);
        current.trailingBreak = true;
        continue;
      }
      const childStyle = inlineStyle(child, style, { ownSizes });
      if (!BLOCKS.has(name)) {
        walk(child, childStyle, block, depth + 1);
        continue;
      }
      const align = blockAlign(child) || block.align;
      let bullet = block.bullet;
      if (name === 'LI') bullet = true;
      if (name === 'UL' || name === 'OL') {
        // a list's own text belongs to its items
        flush();
        walk(child, childStyle, { align, bullet: false }, depth + 1);
        flush();
        continue;
      }
      if (name === 'HR') {
        flush();
        continue;
      }
      if (name === 'TD' || name === 'TH') {
        // cells of a row become one paragraph, separated by spaces
        walk(child, childStyle, { align, bullet }, depth + 1);
        append(' ', style, { align, bullet });
        continue;
      }
      flush();
      walk(child, childStyle, { align, bullet }, depth + 1);
      if (current !== null) {
        flush();
      } else if (!collapse && (name === 'P' || name === 'DIV' || name === 'LI')) {
        // an empty block is an empty line (<p><br></p> of the editor)
        open(align, bullet);
        flush();
      }
    }
  }

  walk(root, EMPTY_STYLE, { align: null, bullet: false }, 0);
  flush();
  return normalizeModel({ version: 1, paragraphs }, { keepMarker });
}

function toRun(run) {
  const result = { text: run.text };
  if (run.style.bold) result.bold = true;
  if (run.style.italic) result.italic = true;
  if (run.style.underline) result.underline = true;
  if (run.style.size && run.style.size !== 'M') result.size = run.style.size;
  return result;
}

function styleOfRun(run) {
  return {
    bold: run.bold === true,
    italic: run.italic === true,
    underline: run.underline === true,
    size: SIZES.includes(run.size) ? run.size : 'M',
  };
}

/**
 * Canonical form: known keys only, defaults omitted, empty runs dropped, neighbouring runs of the
 * same style merged, leading and trailing empty paragraphs dropped (they would not show anyway).
 */
export function normalizeModel(model, { keepMarker = false } = {}) {
  const source = model && Array.isArray(model.paragraphs) ? model.paragraphs : [];
  const paragraphs = source.map((p) => {
    const paragraph = {};
    if (p && ALIGNS.includes(p.align) && p.align !== 'left') paragraph.align = p.align;
    if (p && p.bullet === true) paragraph.bullet = true;
    const runs = [];
    for (const r of (p && Array.isArray(p.runs) ? p.runs : [])) {
      const text = cleanText(r && typeof r.text === 'string' ? r.text : '', { keepMarker });
      if (text === '') continue;
      const style = styleOfRun(r);
      const last = runs[runs.length - 1];
      if (last && sameStyle(styleOfRun(last), style)) {
        last.text += text;
      } else {
        runs.push(toRun({ text, style }));
      }
    }
    paragraph.runs = runs;
    return paragraph;
  });
  const blank = (p) => p.runs.every((r) => r.text.trim() === '');
  while (paragraphs.length && blank(paragraphs[0]) && !paragraphs[0].bullet) paragraphs.shift();
  while (paragraphs.length && blank(paragraphs[paragraphs.length - 1]) && !paragraphs[paragraphs.length - 1].bullet) {
    paragraphs.pop();
  }
  return { version: 1, paragraphs };
}

/** Plain text of a model (paragraphs separated by line feeds). */
export function plainText(model) {
  return normalizeModel(model).paragraphs.map((p) => p.runs.map((r) => r.text).join('')).join('\n');
}

/** Characters as the server counts them: code points, plus one per paragraph break. */
export function characterCount(model) {
  const paragraphs = normalizeModel(model).paragraphs;
  let count = Math.max(0, paragraphs.length - 1);
  for (const p of paragraphs) {
    for (const r of p.runs) count += Array.from(r.text).length;
  }
  return count;
}

/** True if the model has no visible text. */
export function isBlank(model) {
  return plainText(model).replace(/[\s\u200b-\u200d\u2060\ufeff]/g, '') === '';
}

/** A model from plain text: one paragraph per line. */
export function modelFromText(text) {
  const lines = cleanText(text).split('\n');
  return normalizeModel({ version: 1, paragraphs: lines.map((line) => ({ runs: [{ text: line }] })) });
}

function appendRun(doc, parent, run) {
  let target = parent;
  const wrap = (name, attributes = {}) => {
    const element = doc.createElement(name);
    for (const [key, value] of Object.entries(attributes)) element.setAttribute(key, value);
    target.appendChild(element);
    target = element;
  };
  if (run.size && run.size !== 'M') wrap('font', { size: FONT_SIZE_OF[run.size] });
  if (run.bold) wrap('b');
  if (run.italic) wrap('i');
  if (run.underline) wrap('u');
  const lines = run.text.split('\n');
  lines.forEach((line, i) => {
    if (i > 0) target.appendChild(doc.createElement('br'));
    if (line !== '') target.appendChild(doc.createTextNode(line));
  });
}

function fillBlock(doc, block, paragraph) {
  // an attribute, not a style: the app's Content-Security-Policy forbids inline styles
  if (paragraph.align && paragraph.align !== 'left') {
    block.setAttribute('data-align', paragraph.align);
  }
  for (const run of paragraph.runs) appendRun(doc, block, run);
  // an empty block, or one that ends with a line break, needs the placeholder <br> to show it
  const text = paragraph.runs.map((r) => r.text).join('');
  if (text === '' || text.endsWith('\n')) block.appendChild(doc.createElement('br'));
}

/**
 * The editor DOM of a model, appended to parent: <p> per paragraph, consecutive bullet
 * paragraphs as one <ul>; <b>/<i>/<u>/<font size> for the styles, <br> for line breaks.
 * Text goes into text nodes only, never through HTML parsing.
 */
export function modelToDom(model, doc, parent, { keepMarker = false } = {}) {
  const paragraphs = normalizeModel(model, { keepMarker }).paragraphs;
  let list = null;
  for (const paragraph of paragraphs) {
    if (paragraph.bullet) {
      if (list === null) {
        list = doc.createElement('ul');
        parent.appendChild(list);
      }
      const item = doc.createElement('li');
      fillBlock(doc, item, paragraph);
      list.appendChild(item);
    } else {
      list = null;
      const block = doc.createElement('p');
      fillBlock(doc, block, paragraph);
      parent.appendChild(block);
    }
  }
  if (paragraphs.length === 0) {
    const block = doc.createElement('p');
    block.appendChild(doc.createElement('br'));
    parent.appendChild(block);
  }
  return parent;
}

/**
 * Marks the caret while pasting: the editor puts it at the caret, reads the model, and splices
 * the pasted content in at the marker (spliceAtMarker). U+FFFC (object replacement character) is
 * not meaningful text, and pasted content is cleaned of it.
 */
export const MARKER = '\ufffc';

function withoutMarker(model) {
  return normalizeModel({
    paragraphs: normalizeModel(model).paragraphs.map((p) => ({
      ...p, runs: p.runs.map((r) => ({ ...r, text: r.text.split(MARKER).join('') })),
    })),
  });
}

/**
 * Inserts pasted content into a document at its marker (the first MARKER character; further ones
 * are dropped). The pasted runs keep their own (whitelisted) formatting. The first pasted paragraph
 * joins the paragraph at the caret, the last one takes the rest of it; paragraphs in between stay
 * paragraphs. The result has the MARKER right after the inserted content (where the caret goes).
 * Without a marker the content is appended.
 */
export function spliceAtMarker(model, pasted) {
  const source = normalizeModel(model, { keepMarker: true }).paragraphs;
  const insert = withoutMarker(pasted).paragraphs;
  let index = -1;
  let before = [];
  let after = [];
  for (let i = 0; i < source.length && index < 0; i += 1) {
    const runs = source[i].runs;
    for (let r = 0; r < runs.length; r += 1) {
      const at = runs[r].text.indexOf(MARKER);
      if (at >= 0) {
        index = i;
        before = [...runs.slice(0, r), { ...runs[r], text: runs[r].text.slice(0, at) }];
        after = [{ ...runs[r], text: runs[r].text.slice(at + 1) }, ...runs.slice(r + 1)];
        break;
      }
    }
  }
  const clean = (p) => ({ ...p, runs: p.runs.map((r) => ({ ...r, text: r.text.split(MARKER).join('') })) });
  const paragraphs = source.map(clean);
  if (index < 0) {
    index = paragraphs.length;
    paragraphs.push({ runs: [] });
    before = [];
    after = [];
  } else {
    before = before.map((r) => ({ ...r, text: r.text.split(MARKER).join('') }));
    after = after.map((r) => ({ ...r, text: r.text.split(MARKER).join('') }));
  }
  const host = paragraphs[index];
  const markerRun = (runs) => {
    const last = runs[runs.length - 1];
    return { ...(last || {}), text: MARKER };
  };
  let replacement;
  if (insert.length === 0) {
    replacement = [{ ...host, runs: [...before, markerRun(before), ...after] }];
  } else if (insert.length === 1) {
    const middle = insert[0].runs;
    replacement = [{ ...host, runs: [...before, ...middle, markerRun(middle.length ? middle : before), ...after] }];
  } else {
    const first = { ...host, runs: [...before, ...insert[0].runs] };
    const last = insert[insert.length - 1];
    const tail = { ...last, runs: [...last.runs, markerRun(last.runs), ...after] };
    replacement = [first, ...insert.slice(1, -1), tail];
  }
  paragraphs.splice(index, 1, ...replacement);
  return normalizeModel({ paragraphs }, { keepMarker: true });
}

/**
 * The formatting at a DOM node (the caret or the start of the selection), for the toolbar state:
 * {bold, italic, underline, size, align, bullet}. Walks up to (excluding) root.
 */
export function formatAt(node, root) {
  const chain = [];
  for (let n = node; n && n !== root; n = n.parentNode) {
    if (n.nodeType === 1) chain.push(n);
  }
  let style = EMPTY_STYLE;
  let align = null;
  let bullet = false;
  for (const element of chain.reverse()) {
    style = inlineStyle(element, style);
    const name = nameOf(element);
    if (BLOCKS.has(name)) {
      align = blockAlign(element) || align;
    }
    if (name === 'LI') bullet = true;
  }
  return { ...style, align: align || 'left', bullet };
}
