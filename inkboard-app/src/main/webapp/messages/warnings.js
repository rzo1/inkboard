// Warnings of the messages API (content accepted, but changed or not fully drawable) as texts for the
// editor. Pure functions: the same list comes from a saved message's "warnings" and from the draft
// preview's response headers.

/**
 * Characters the bundled font cannot draw, from the preview header: clusters separated by commas,
 * code points of one cluster by spaces ("U+1F389,U+0041 U+0301" -> ["🎉", "Á"]).
 */
export function clustersOf(header) {
  return (header || '').split(',').map((cluster) => cluster.trim().split(/\s+/)
    .filter((code) => /^U\+[0-9A-F]{4,6}$/i.test(code))
    .map((code) => String.fromCodePoint(Number.parseInt(code.substring(2), 16))).join(''))
    .filter(Boolean);
}

/** The warnings a draft preview reports in its headers, in the API's warning shape. */
export function warningsFromHeaders(headers) {
  const warnings = [];
  const missing = clustersOf(headers && headers.get('X-Inkboard-Unsupported-Characters'));
  if (missing.length) warnings.push({code: 'unsupported_characters', characters: missing});
  const trimmed = headers && headers.get('X-Inkboard-Marks-Trimmed');
  if (trimmed) {
    const max = Number.parseInt(trimmed, 10);
    warnings.push({code: 'combining_marks_trimmed', max: Number.isFinite(max) ? max : 4});
  }
  return warnings;
}

/**
 * The texts to show for API warnings, in order. Codes the editor does not explain (for example
 * symbols drawn by the renderer itself) are informational and produce no text.
 */
export function warningTexts(warnings, t) {
  const texts = [];
  for (const warning of Array.isArray(warnings) ? warnings : []) {
    if (!warning || typeof warning.code !== 'string') continue;
    if (warning.code === 'unsupported_characters') {
      const characters = Array.isArray(warning.characters) ? warning.characters.join(' ') : '';
      texts.push(t('messages.unsupported', {characters}));
    } else if (warning.code === 'combining_marks_trimmed') {
      texts.push(t('messages.marksTrimmed', {max: String(Number.isFinite(warning.max) ? warning.max : 4)}));
    }
  }
  return texts;
}
