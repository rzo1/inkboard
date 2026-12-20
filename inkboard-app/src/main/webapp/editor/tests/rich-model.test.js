// Messages editor: DOM <-> document model round trip, paste sanitizing, toolbar state.
// Runs in the browser (real DOM, DOMParser) and under node (fake DOM and parser), same assertions.
import { deepEqual, equal, ok } from './assert.js';
import { fakeDocument, parseHtml, serialize } from './fake-dom.js';
import {
  MARKER, characterCount, cleanText, domToModel, formatAt, isBlank, modelFromText, modelToDom, spliceAtMarker,
  normalizeModel, plainText,
} from '../../messages/rich-model.js';
import { formatDays, scheduleFromForm, summary } from '../../messages/schedule.js';
import { clustersOf, warningTexts, warningsFromHeaders } from '../../messages/warnings.js';

const browser = typeof document !== 'undefined' && typeof DOMParser !== 'undefined';
const doc = browser ? document : fakeDocument;

/** Pasted HTML, parsed into an inert document like the editor does. */
function html(source) {
  return browser ? new DOMParser().parseFromString(source, 'text/html').body : parseHtml(source);
}

function editorDom(model) {
  return modelToDom(model, doc, doc.createElement('div'));
}

function roundTrip(model) {
  return domToModel(editorDom(model));
}

const RICH = {
  version: 1,
  paragraphs: [
    { align: 'center', runs: [{ text: 'Willkommen ', bold: true, size: 'XL' }, { text: 'zuhause ♥', italic: true, size: 'XL' }] },
    { runs: [{ text: 'Schön, dass ' }, { text: 'du', underline: true }, { text: ' da bist.\nZweite Zeile' }] },
    { runs: [] },
    { bullet: true, runs: [{ text: 'Schuhe aus', size: 'S' }] },
    { bullet: true, align: 'right', runs: [{ text: 'WLAN: ' }, { text: 'Gäste', bold: true, italic: true, underline: true, size: 'L' }] },
    { runs: [{ text: 'Ende mit Umbruch\n' }] },
    { align: 'right', runs: [{ text: '– Anna & Ben 😀 🎉 <b>' }] },
  ],
};

export const tests = {
  'model -> editor DOM -> model is the identity'() {
    deepEqual(roundTrip(RICH), normalizeModel(RICH));
    deepEqual(roundTrip(normalizeModel(RICH)), normalizeModel(RICH));
  },

  'the canonical form matches the server (key order, defaults omitted)'() {
    const model = normalizeModel({ paragraphs: [{ align: 'left', bullet: false, runs: [
      { text: 'a', bold: false, size: 'M' }, { text: 'b' }, { text: 'c', size: 'XL', underline: true, italic: true, bold: true }] }] });
    equal(JSON.stringify(model),
      '{"version":1,"paragraphs":[{"runs":[{"text":"ab"},{"text":"c","bold":true,"italic":true,"underline":true,"size":"XL"}]}]}');
  },

  'the editor DOM is built from text nodes and whitelisted tags only'() {
    const dom = editorDom(RICH);
    equal(serialize(dom),
      '<p data-align="center"><font size="6"><b>Willkommen </b></font><font size="6"><i>zuhause ♥</i></font></p>'
      + '<p>Schön, dass <u>du</u> da bist.<br>Zweite Zeile</p>'
      + '<p><br></p>'
      + '<ul><li><font size="2">Schuhe aus</font></li>'
      + '<li data-align="right">WLAN: <font size="5"><b><i><u>Gäste</u></i></b></font></li></ul>'
      + '<p>Ende mit Umbruch<br><br></p>'
      + '<p data-align="right">– Anna &amp; Ben 😀 🎉 &lt;b&gt;</p>');
    // an empty document still has a paragraph to type into
    equal(serialize(editorDom({ paragraphs: [] })), '<p><br></p>');
  },

  'what browsers make of editing is read back the same'() {
    const model = domToModel(html('<div>Hallo <strong>fett</strong> <span style="font-weight: 700">auch</span></div>'
      + '<div style="text-align:center"><em>kursiv</em> <span style="text-decoration: underline;">unter</span></div>'
      + '<div align="right"><font size="7">riesig</font><font size="1">klein</font><span data-size="L">groß</span></div>'
      + '<div><br></div>'
      + '<ul><li>eins</li><li><b>zwei</b><br></li></ul>'
      + '<div>a<br>b<br></div>'));
    deepEqual(model, { version: 1, paragraphs: [
      { runs: [{ text: 'Hallo ' }, { text: 'fett', bold: true }, { text: ' ' }, { text: 'auch', bold: true }] },
      { align: 'center', runs: [{ text: 'kursiv', italic: true }, { text: ' ' }, { text: 'unter', underline: true }] },
      { align: 'right', runs: [{ text: 'riesig', size: 'XL' }, { text: 'klein', size: 'S' }, { text: 'groß', size: 'L' }] },
      { runs: [] },
      { bullet: true, runs: [{ text: 'eins' }] },
      { bullet: true, runs: [{ text: 'zwei', bold: true }] },
      { runs: [{ text: 'a\nb' }] },
    ] });
  },

  'paste: scripts, styles, images, links, colors and handlers are dropped, text stays text'() {
    const model = domToModel(html('<meta charset="utf-8"><style>p{color:red}</style>'
      + '<p onclick="alert(1)" class="x" style="color:red;background:url(javascript:alert(1))">Hi '
      + '<a href="javascript:alert(1)">Link</a><img src=x onerror="alert(1)"><script>alert(2)</script>'
      + '<iframe src="https://evil"></iframe><svg><text>svg</text></svg>&lt;img src=x&gt;</p>'
      + '<!-- comment --><template><b>t</b></template><noscript>n</noscript>'), { collapse: true, ownSizes: false });
    deepEqual(model, { version: 1, paragraphs: [{ runs: [{ text: 'Hi Link<img src=x>' }] }] });
    // markup characters stay text in the editor DOM
    equal(serialize(editorDom(model)), '<p>Hi Link&lt;img src=x&gt;</p>');
  },

  'paste: Google Docs, Word and web pages'() {
    // Google Docs wraps everything in <b style="font-weight:normal">
    const docs = domToModel(html('<meta charset="utf-8"><b style="font-weight:normal;" id="docs-internal-guid-1">'
      + '<p dir="ltr"><span style="font-weight:700;font-size:26pt;color:#ff0000">Titel</span></p>'
      + '<p dir="ltr"><span style="font-style:italic">schräg</span><span style="font-weight:400"> normal</span></p></b>'),
    { collapse: true, ownSizes: false });
    deepEqual(docs, { version: 1, paragraphs: [
      { runs: [{ text: 'Titel', bold: true }] },
      { runs: [{ text: 'schräg', italic: true }, { text: ' normal' }] },
    ] });
    // Word: o:p elements, mso styles, line breaks and runs of white space in the source
    const word = domToModel(html('<p class=MsoNormal style="mso-margin-top-alt:auto">Erste\n   Zeile<o:p></o:p></p>\n'
      + '<p class=MsoNormal><b><span style="font-size:14pt">Fett</span></b>&nbsp;&nbsp;Text<o:p>&nbsp;</o:p></p>'),
    { collapse: true, ownSizes: false });
    deepEqual(word, { version: 1, paragraphs: [
      { runs: [{ text: 'Erste Zeile' }] },
      { runs: [{ text: 'Fett', bold: true }, { text: '  Text' }] },
    ] });
    // headings, lists, tables, a hr, hidden content
    const web = domToModel(html('<h1>Gruß</h1><ol><li>a</li><li>b</li></ol><hr>'
      + '<table><tr><td>x</td><td>y</td></tr></table><div hidden>geheim</div>'
      + '<span style="display:none">weg</span><center>Mitte</center>'), { collapse: true, ownSizes: false });
    deepEqual(web, { version: 1, paragraphs: [
      { runs: [{ text: 'Gruß', bold: true, size: 'XL' }] },
      { bullet: true, runs: [{ text: 'a' }] },
      { bullet: true, runs: [{ text: 'b' }] },
      { runs: [{ text: 'x y' }] },
      { align: 'center', runs: [{ text: 'Mitte' }] },
    ] });
    // pasted font sizes are not taken over (no size soup), the editor's own are
    deepEqual(domToModel(html('<font size="7">x</font>'), { collapse: true, ownSizes: false }).paragraphs[0].runs,
      [{ text: 'x' }]);
  },

  'paste: plain text becomes one paragraph per line'() {
    deepEqual(modelFromText('Zeile 1\r\nZeile 2\n\nZeile\t4'), { version: 1, paragraphs: [
      { runs: [{ text: 'Zeile 1' }] }, { runs: [{ text: 'Zeile 2' }] }, { runs: [] }, { runs: [{ text: 'Zeile 4' }] },
    ] });
    equal(serialize(editorDom(modelFromText('a <b>\nc'))), '<p>a &lt;b&gt;</p><p>c</p>');
  },

  'controls, bidi overrides, lone surrogates and private use are removed; RTL text and zero width joiners stay'() {
    equal(cleanText('a\u0000b\u0007c\u202ed\u2066e\u200ff\ud800g\udc00h\ue000i\u0085j'), 'abcdefghij');
    // emoji with ZWJ sequence and variation selector, Hebrew and Arabic letters, combining marks
    const text = '👩\u200d👩\u200d👧 ❤\ufe0f שלום مرحبا e\u0301';
    equal(cleanText(text), text);
    const model = domToModel(html(`<p>${text}\u202e</p>`), { collapse: true });
    equal(plainText(model), text);
  },

  'pathological input does not break the editor'() {
    // deep nesting: content below the depth limit is ignored, no stack overflow
    const deep = '<span>'.repeat(5000) + 'tief' + '</span>'.repeat(5000);
    const model = domToModel(html(`<p>oben</p>${deep}`), { collapse: true });
    equal(model.paragraphs[0].runs[0].text, 'oben');
    // a huge paste is converted (the server enforces the limits and says so)
    const huge = domToModel(html('<p>' + 'x'.repeat(100000) + '</p>'.repeat(1)), { collapse: true });
    equal(characterCount(huge), 100000);
  },

  'counting, blank detection and plain text'() {
    const model = normalizeModel({ paragraphs: [{ runs: [{ text: 'ä😀' }] }, { runs: [{ text: 'b' }] }] });
    equal(characterCount(model), 4); // ä, 😀 (one code point), paragraph break, b
    ok(isBlank({ paragraphs: [{ runs: [{ text: ' \u200b ' }] }, { runs: [] }] }));
    ok(!isBlank(model));
    equal(plainText(model), 'ä😀\nb');
    // leading and trailing empty paragraphs are not part of the document
    deepEqual(normalizeModel({ paragraphs: [{ runs: [] }, { runs: [{ text: 'x' }] }, { runs: [{ text: ' ' }] }] }).paragraphs,
      [{ runs: [{ text: 'x' }] }]);
  },

  'toolbar state follows the formatting at the caret'() {
    const root = editorDom(RICH);
    const find = (node, text) => {
      for (const child of Array.from(node.childNodes)) {
        if (child.nodeType === 3 && child.nodeValue.includes(text)) return child;
        const found = child.nodeType === 1 ? find(child, text) : null;
        if (found) return found;
      }
      return null;
    };
    deepEqual(formatAt(find(root, 'Willkommen'), root),
      { bold: true, italic: false, underline: false, size: 'XL', align: 'center', bullet: false });
    deepEqual(formatAt(find(root, 'Gäste'), root),
      { bold: true, italic: true, underline: true, size: 'L', align: 'right', bullet: true });
    deepEqual(formatAt(find(root, 'Schön'), root),
      { bold: false, italic: false, underline: false, size: 'M', align: 'left', bullet: false });
  },

  'schedule summary and form values'() {
    const de = { always: 'immer', from: 'ab', until: 'bis', dayName: (d) => ({ MON: 'Mo', TUE: 'Di', WED: 'Mi', THU: 'Do', FRI: 'Fr', SAT: 'Sa', SUN: 'So' })[d] };
    equal(summary(null, de), 'immer');
    equal(summary({ from: null, until: null, days: [], start: null, end: null }, de), 'immer');
    equal(summary({ days: ['MON', 'TUE', 'WED', 'THU', 'FRI'], start: '06:00', end: '09:00' }, de), 'Mo–Fr · 06:00–09:00');
    equal(summary({ days: ['SAT', 'MON', 'SUN'], start: '22:00', end: '02:00', from: '2026-12-01', until: '2026-12-24' }, de),
      'Mo, Sa, So · 22:00–02:00 · 01.12.2026 – 24.12.2026');
    equal(summary({ from: '2026-12-24' }, de, 'en'), 'ab 24/12/2026');
    equal(formatDays(['MON', 'TUE'], de.dayName), 'Mo, Di');
    equal(formatDays(['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'], de.dayName), '');

    deepEqual(scheduleFromForm({ enabled: false, start: 'x' }), { schedule: null, problems: {} });
    deepEqual(scheduleFromForm({ enabled: true, days: ['FRI', 'MON'], start: '18:00', end: '24:00' }), {
      schedule: { from: null, until: null, days: ['MON', 'FRI'], start: '18:00', end: '24:00' }, problems: {} });
    // switched on but nothing restricted: no schedule
    deepEqual(scheduleFromForm({ enabled: true, days: [] }).schedule, null);
    deepEqual(scheduleFromForm({ enabled: true, start: '24:00', end: '6:00' }).problems,
      { 'schedule.start': 'time', 'schedule.end': 'time' });
    deepEqual(scheduleFromForm({ enabled: true, start: '06:00' }).problems, { 'schedule.end': 'both' });
    deepEqual(scheduleFromForm({ enabled: true, start: '06:00', end: '06:00' }).problems, { 'schedule.end': 'same' });
    deepEqual(scheduleFromForm({ enabled: true, from: '2026-12-24', until: '2026-12-01' }).problems, { 'schedule.until': 'order' });
  },

  async 'every UI string of the rich-text editor exists in German and English'(ctx) {
    // the editor lives in messages/rich-editor.js and is used by the admin UI's messages section; its strings are in
    // ui/messages/messages.<lang>.json (the section's own keys are checked by ui/tests/messages.test.js)
    const de = JSON.parse(await ctx.readText('ui/messages/messages.de.json'));
    const en = JSON.parse(await ctx.readText('ui/messages/messages.en.json'));
    const used = new Set();
    for (const file of ['messages/rich-editor.js', 'messages/warnings.js', 'messages/schedule.js']) {
      const source = await ctx.readText(file);
      for (const m of source.matchAll(/t\('(messages\.[\w.]*\w)'/g)) used.add(m[1]);
    }
    for (const prefix of ['messages.editor.size.', 'messages.editor.align.']) {
      for (const key of Object.keys(de)) if (key.startsWith(prefix)) used.add(key);
    }
    ok(used.size > 8, `found the keys (${used.size})`);
    for (const key of used) {
      ok(typeof de[key] === 'string' && de[key] !== '', `de: ${key}`);
      ok(typeof en[key] === 'string' && en[key] !== '', `en: ${key}`);
    }
    deepEqual(Object.keys(de).sort(), Object.keys(en).sort(), 'same keys in both languages');
  },

  'paste is spliced into the document at the caret marker'() {
    const doc = { paragraphs: [
      { align: 'center', runs: [{ text: 'Hal' }, { text: `lo${MARKER} Welt`, bold: true }] },
      { runs: [{ text: 'Ende' }] },
    ] };
    // one pasted paragraph joins the caret's paragraph; the marker follows the inserted text in its style
    deepEqual(spliceAtMarker(doc, { paragraphs: [{ runs: [{ text: 'X', italic: true }] }] }).paragraphs, [
      { align: 'center', runs: [{ text: 'Hal' }, { text: 'lo', bold: true }, { text: `X${MARKER}`, italic: true }, { text: ' Welt', bold: true }] },
      { runs: [{ text: 'Ende' }] },
    ]);
    // several paragraphs split it: the first joins the head, the last takes the tail
    deepEqual(spliceAtMarker(doc, { paragraphs: [{ runs: [{ text: 'A' }] }, { bullet: true, runs: [{ text: 'B' }] }, { runs: [{ text: 'C' }] }] }).paragraphs, [
      { align: 'center', runs: [{ text: 'Hal' }, { text: 'lo', bold: true }, { text: 'A' }] },
      { bullet: true, runs: [{ text: 'B' }] },
      { runs: [{ text: `C${MARKER}` }, { text: ' Welt', bold: true }] },
      { runs: [{ text: 'Ende' }] },
    ]);
    // markers inside the pasted content are dropped; without a marker in the document it is appended
    deepEqual(spliceAtMarker({ paragraphs: [{ runs: [{ text: 'a' }] }] }, { paragraphs: [{ runs: [{ text: `b${MARKER}c` }] }] }).paragraphs,
      [{ runs: [{ text: 'a' }] }, { runs: [{ text: `bc${MARKER}` }] }]);
    // an empty paste keeps the document and the caret
    deepEqual(spliceAtMarker(doc, { paragraphs: [] }), normalizeModel(doc, { keepMarker: true }));
    // the editor DOM with the marker reads back as the same model
    const spliced = spliceAtMarker(doc, modelFromText('eins\nzwei'));
    const dom = browser ? document : fakeDocument; // 'doc' is the model in this test
    const withMarker = modelToDom(spliced, dom, dom.createElement('div'), { keepMarker: true });
    deepEqual(domToModel(withMarker, { keepMarker: true }), spliced);
  },

  async 'API warnings become editor texts: trimmed marks, unsupported characters'(ctx) {
    const headers = (values) => ({ get: (name) => (name in values ? values[name] : null) });
    // the draft preview's headers
    deepEqual(warningsFromHeaders(headers({})), []);
    deepEqual(warningsFromHeaders(headers({
      'X-Inkboard-Unsupported-Characters': 'U+1F389,U+0041 U+0301',
      'X-Inkboard-Marks-Trimmed': '4',
    })), [
      { code: 'unsupported_characters', characters: ['\u{1F389}', 'A\u0301'] },
      { code: 'combining_marks_trimmed', max: 4 },
    ]);
    deepEqual(clustersOf('nonsense, U+0041'), ['A']);
    // texts, with the real DE and EN message files
    for (const lang of ['de', 'en']) {
      const bundle = JSON.parse(await ctx.readText(`ui/messages/messages.${lang}.json`));
      const t = (key, params = {}) => {
        ok(typeof bundle[key] === 'string', `${lang} ${key} missing`);
        return bundle[key].replace(/\{(\w+)\}/g, (_, name) => String(params[name]));
      };
      const texts = warningTexts([
        { code: 'combining_marks_trimmed', max: 4 },
        { code: 'unsupported_characters', characters: ['\u{1F389}'] },
        { code: 'symbols_drawn', characters: ['\u2665'] },
        { code: 42 }, null,
      ], t);
      equal(texts.length, 2);
      ok(texts[0].includes('4') && !texts[0].includes('{'), texts[0]);
      ok(texts[1].includes('\u{1F389}'), texts[1]);
      ok(typeof bundle['messages.savedWithWarnings'] === 'string', `${lang} savedWithWarnings`);
    }
    deepEqual(warningTexts(undefined, () => 'x'), []);
  },

  'a stray U+FFFC in the content is no text and cannot capture a paste'() {
    // the object replacement character is dropped everywhere except while the editor marks the caret
    equal(cleanText(`a${MARKER}b`), 'ab');
    equal(cleanText(`a${MARKER}b`, { keepMarker: true }), `a${MARKER}b`);
    deepEqual(normalizeModel({ paragraphs: [{ runs: [{ text: `x${MARKER}y` }] }] }).paragraphs, [{ runs: [{ text: 'xy' }] }]);
    equal(serialize(editorDom({ paragraphs: [{ runs: [{ text: `x${MARKER}y` }] }] })), '<p>xy</p>');
    deepEqual(domToModel(html(`<p>x${MARKER}y</p>`), { collapse: true }).paragraphs, [{ runs: [{ text: 'xy' }] }]);
  },
};
