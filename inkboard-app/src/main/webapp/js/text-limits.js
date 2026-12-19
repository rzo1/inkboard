// Text limits of the server are counted in Unicode code points (TextSanitizer, DocumentText); the browser's
// maxlength counts UTF-16 code units, where an emoji is two. Inputs therefore get twice the limit as maxlength and the
// views check the code points themselves with a dedicated message (the server's 400 stays the last word).
// Pure, tested by editor/tests/review-fe.test.js and mealplan.test.js.

/** maxlength (UTF-16 code units) for an input of {@code max} code points: room for surrogate pairs. */
export function inputMaxLength(max) {
  return String(max * 2);
}

/** Length in code points, as the server counts it. */
export function codePointLength(text) {
  return [...String(text ?? '')].length;
}
