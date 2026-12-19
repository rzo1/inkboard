// WYSIWYG editor for message content: a contenteditable area with a toolbar (B/I/U, sizes S/M/L/XL,
// alignment, bullet list, clear formatting), keyboard shortcuts, a toolbar state that follows the
// selection, and paste/drop sanitizing. The DOM is only the editing surface: getModel() converts it
// to the document model (rich-model.js), and the server only ever receives that model, never HTML.
//
// Inline formatting (bold, italic, underline, size) and lists use document.execCommand: deprecated
// on paper, but the only way that keeps the browser's undo history, and supported by Chrome and
// Safari. Whatever markup the browser produces is normalized by domToModel() (the same whitelist as
// for pasted content). The app's Content-Security-Policy forbids inline styles, so nothing here may
// depend on style attributes: alignment is a data-align attribute on the block, set by this code
// (execCommand('justify...') would write a blocked style attribute), and pasted content is spliced
// into the model and re-rendered (no insertHTML). No secure-context APIs (plain HTTP).
import {
  ALIGNS, MARKER, SIZES, domToModel, formatAt, modelFromText, modelToDom, spliceAtMarker,
} from './rich-model.js';

const BLOCK_NAMES = new Set(['P', 'DIV', 'LI', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'BLOCKQUOTE', 'PRE']);

const FONT_SIZE = { S: '2', M: '3', L: '5', XL: '6' };

function button(label, title, command, extra = {}) {
  const node = document.createElement('button');
  node.type = 'button';
  node.className = 'rt-button' + (extra.className ? ' ' + extra.className : '');
  node.textContent = label;
  node.title = title;
  node.setAttribute('aria-label', title);
  node.dataset.command = command;
  if (extra.value) node.dataset.value = extra.value;
  if (extra.pressable !== false) node.setAttribute('aria-pressed', 'false');
  // keep the selection in the editor when the button is tapped
  node.addEventListener('mousedown', (event) => event.preventDefault());
  return node;
}

function isMac() {
  return /Mac|iPhone|iPad/.test(navigator.platform || navigator.userAgent || '');
}

/**
 * Creates the editor. t: i18n function. onChange: called (debounced by the caller) after every
 * change. Returns {element, getModel(), setModel(model), focus()}.
 */
export function createRichEditor({ t, onChange = () => {}, label = '' }) {
  const mod = isMac() ? '⌘' : 'Ctrl+';
  const toolbar = document.createElement('div');
  toolbar.className = 'rt-toolbar';
  toolbar.setAttribute('role', 'toolbar');
  toolbar.setAttribute('aria-label', t('messages.editor.toolbar'));

  const groups = [
    [
      button('B', `${t('messages.editor.bold')} (${mod}B)`, 'bold', { className: 'rt-bold' }),
      button('I', `${t('messages.editor.italic')} (${mod}I)`, 'italic', { className: 'rt-italic' }),
      button('U', `${t('messages.editor.underline')} (${mod}U)`, 'underline', { className: 'rt-underline' }),
    ],
    SIZES.map((size) => button(size, t('messages.editor.size.' + size), 'size', { value: size, className: 'rt-size' })),
    [
      button('⇤', t('messages.editor.align.left'), 'align', { value: 'left', className: 'rt-align' }),
      button('↔', t('messages.editor.align.center'), 'align', { value: 'center', className: 'rt-align' }),
      button('⇥', t('messages.editor.align.right'), 'align', { value: 'right', className: 'rt-align' }),
    ],
    [
      button('•', `${t('messages.editor.bullet')} (${mod}⇧8)`, 'bullet', { className: 'rt-bullet' }),
      button('⌫', t('messages.editor.clear'), 'clear', { pressable: false, className: 'rt-clear' }),
    ],
  ];
  for (const group of groups) {
    const node = document.createElement('div');
    node.className = 'rt-group';
    node.append(...group);
    toolbar.append(node);
  }

  const area = document.createElement('div');
  area.className = 'rt-area';
  area.contentEditable = 'true';
  area.spellcheck = true;
  area.setAttribute('role', 'textbox');
  area.setAttribute('aria-multiline', 'true');
  if (label) area.setAttribute('aria-label', label);

  const element = document.createElement('div');
  element.className = 'rt-editor';
  element.append(toolbar, area);

  const exec = (command, value = null) => {
    try {
      document.execCommand('styleWithCSS', false, false);
      document.execCommand('defaultParagraphSeparator', false, 'p');
    } catch (e) {
      /* older engines: defaults are fine */
    }
    document.execCommand(command, false, value);
  };

  function selectionInside() {
    const selection = document.getSelection();
    if (!selection || selection.rangeCount === 0) return null;
    const range = selection.getRangeAt(0);
    return area.contains(range.commonAncestorContainer) ? range : null;
  }

  function changed() {
    updateToolbar();
    onChange();
  }

  function apply(command, value) {
    if (!selectionInside()) {
      area.focus();
    }
    const state = currentFormat();
    switch (command) {
      case 'bold':
      case 'italic':
      case 'underline':
        exec(command);
        break;
      case 'size':
        // M is the base size: removing a size would also remove other formatting, so set it explicitly
        exec('fontSize', FONT_SIZE[value]);
        break;
      case 'align':
        setAlign(ALIGNS.includes(value) ? value : 'left');
        break;
      case 'bullet':
        exec('insertUnorderedList');
        break;
      case 'clear':
        exec('removeFormat');
        if (state.align !== 'left') setAlign('left');
        if (state.bullet) exec('insertUnorderedList');
        break;
      default:
        return;
    }
    normalizeArea();
    changed();
  }

  /** Browsers sometimes leave a bare text node or <div>s directly in the area; that is fine for the model. */
  function normalizeArea() {
    if (area.childNodes.length === 0) {
      setModel({ paragraphs: [] });
    }
  }

  /** Wraps text and inline nodes lying directly in the area into paragraphs; keeps the selection. */
  function wrapLooseInline() {
    const selection = document.getSelection();
    const range = selectionInside();
    const saved = range ? [range.startContainer, range.startOffset, range.endContainer, range.endOffset] : null;
    let paragraph = null;
    for (const node of Array.from(area.childNodes)) {
      const block = node.nodeType === 1 && (BLOCK_NAMES.has(node.nodeName) || node.nodeName === 'UL' || node.nodeName === 'OL');
      if (block) {
        paragraph = null;
        continue;
      }
      if (paragraph === null) {
        paragraph = document.createElement('p');
        area.insertBefore(paragraph, node);
      }
      paragraph.appendChild(node);
    }
    if (saved && saved[0].isConnected && saved[2].isConnected) {
      const restored = document.createRange();
      restored.setStart(saved[0], saved[1]);
      restored.setEnd(saved[2], saved[3]);
      selection.removeAllRanges();
      selection.addRange(restored);
    }
  }

  /** The paragraphs (blocks and list items) the selection touches. */
  function selectedBlocks(range) {
    const blocks = [];
    const visit = (parent) => {
      for (const node of Array.from(parent.children)) {
        if (node.nodeName === 'UL' || node.nodeName === 'OL') {
          visit(node);
        } else if (BLOCK_NAMES.has(node.nodeName) && range.intersectsNode(node)) {
          const nested = Array.from(node.children).some((child) => BLOCK_NAMES.has(child.nodeName)
            || child.nodeName === 'UL' || child.nodeName === 'OL');
          if (nested) visit(node); else blocks.push(node);
        }
      }
    };
    visit(area);
    return blocks;
  }

  function setAlign(value) {
    wrapLooseInline();
    const range = selectionInside();
    if (!range) return;
    for (const block of selectedBlocks(range)) {
      if (value === 'left') block.removeAttribute('data-align');
      else block.setAttribute('data-align', value);
      block.removeAttribute('style');
      block.removeAttribute('align');
    }
  }

  function currentFormat() {
    const range = selectionInside();
    if (!range) return { bold: false, italic: false, underline: false, size: 'M', align: 'left', bullet: false };
    return formatAt(range.startContainer, area);
  }

  function updateToolbar() {
    const state = currentFormat();
    for (const node of toolbar.querySelectorAll('button[aria-pressed]')) {
      const { command, value } = node.dataset;
      let pressed = false;
      if (command === 'bold' || command === 'italic' || command === 'underline') pressed = state[command];
      else if (command === 'size') pressed = state.size === value;
      else if (command === 'align') pressed = state.align === value;
      else if (command === 'bullet') pressed = state.bullet;
      node.setAttribute('aria-pressed', pressed ? 'true' : 'false');
    }
  }

  toolbar.addEventListener('click', (event) => {
    const target = event.target.closest('button[data-command]');
    if (target) apply(target.dataset.command, target.dataset.value);
  });

  area.addEventListener('keydown', (event) => {
    const modKey = isMac() ? event.metaKey : event.ctrlKey;
    if (!modKey || event.altKey) return;
    const key = event.key.toLowerCase();
    let command = null;
    if (!event.shiftKey && key === 'b') command = 'bold';
    else if (!event.shiftKey && key === 'i') command = 'italic';
    else if (!event.shiftKey && key === 'u') command = 'underline';
    else if (event.shiftKey && (key === '8' || key === '*')) command = 'bullet';
    else if (event.shiftKey && key === 'l') command = 'align:left';
    else if (event.shiftKey && key === 'e') command = 'align:center';
    else if (event.shiftKey && key === 'r') command = 'align:right';
    if (command) {
      event.preventDefault();
      const [name, value] = command.split(':');
      apply(name, value);
    }
  });

  /**
   * Pasted content goes into the model, not through the browser's HTML insertion: a marker at the
   * caret, the editor's model, the pasted model spliced in at the marker, re-rendered, caret after
   * the inserted content. (The browser's undo does not cover a paste; Ctrl+Z still undoes typing.)
   */
  function insertModel(pasted) {
    let range = selectionInside();
    if (!range) {
      area.focus();
      range = document.createRange();
      range.selectNodeContents(area);
      range.collapse(false);
    }
    range.deleteContents();
    // no U+FFFC may be left in the text, or the splice would take it for the caret
    removeMarkers();
    range.insertNode(document.createTextNode(MARKER));
    const spliced = spliceAtMarker(domToModel(area, { keepMarker: true }), pasted);
    area.replaceChildren();
    modelToDom(spliced, document, area, { keepMarker: true });
    updateToolbar();
    placeCaretAtMarker();
    changed();
  }

  function removeMarkers() {
    const walker = document.createTreeWalker(area, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const node = walker.currentNode;
      if (node.nodeValue.includes(MARKER)) node.nodeValue = node.nodeValue.split(MARKER).join('');
    }
  }

  function placeCaretAtMarker() {
    const walker = document.createTreeWalker(area, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const node = walker.currentNode;
      const at = node.nodeValue.indexOf(MARKER);
      if (at >= 0) {
        node.deleteData(at, 1);
        const caret = document.createRange();
        caret.setStart(node, at);
        caret.collapse(true);
        const selection = document.getSelection();
        selection.removeAllRanges();
        selection.addRange(caret);
        return;
      }
    }
  }

  /** Pasted or dropped content goes through the same whitelist; HTML is parsed in an inert document. */
  function sanitizedTransfer(data) {
    const html = data.getData('text/html');
    if (html) {
      // parsed in a separate document without a browsing context: inert (no image loads, no event
      // handlers, no scripts); only the whitelist is read from it
      const inert = document.implementation.createHTMLDocument('');
      inert.body.innerHTML = html;
      return domToModel(inert.body, { collapse: true, ownSizes: false });
    }
    return modelFromText(data.getData('text/plain') || '');
  }

  area.addEventListener('paste', (event) => {
    if (!event.clipboardData) return;
    event.preventDefault();
    insertModel(sanitizedTransfer(event.clipboardData));
  });

  area.addEventListener('drop', (event) => {
    event.preventDefault();
    if (event.dataTransfer) {
      area.focus();
      // at the drop position where the browser can tell (Chrome, Safari)
      const at = document.caretRangeFromPoint ? document.caretRangeFromPoint(event.clientX, event.clientY) : null;
      if (at && area.contains(at.startContainer)) {
        const selection = document.getSelection();
        selection.removeAllRanges();
        selection.addRange(at);
      }
      insertModel(sanitizedTransfer(event.dataTransfer));
    }
  });

  area.addEventListener('input', changed);
  let mounted = false;
  const onSelectionChange = () => {
    if (area.isConnected) {
      mounted = true;
      if (selectionInside()) updateToolbar();
    } else if (mounted) {
      document.removeEventListener('selectionchange', onSelectionChange); // the view was left
    }
  };
  document.addEventListener('selectionchange', onSelectionChange);

  function getModel() {
    return domToModel(area);
  }

  function setModel(model) {
    area.replaceChildren();
    modelToDom(model, document, area);
    updateToolbar();
  }

  return { element, area, getModel, setModel, focus: () => area.focus() };
}
