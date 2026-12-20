// Text limits as the server counts them: in code points (an emoji counts once), not UTF-16 units. Shared by the
// sections whose fields have server-side length limits (meal plan, to-dos, persons, messages, start page).

/** Length in code points. */
export function codePoints(text) {
  return [...String(text ?? '')].length;
}

/**
 * maxlength (UTF-16 code units) for a field the server limits to `max` code points: room for surrogate pairs, so the
 * code-point check with its own message decides, never a silent cut-off by the browser.
 */
export function inputMaxLength(max) {
  return String(max * 2);
}
