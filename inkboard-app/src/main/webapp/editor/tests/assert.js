// Tiny assertion library shared by the browser runner (editor/tests.html) and `node --test`
// (scripts/test-frontend.mjs). No dependencies.

export class AssertionError extends Error {
  constructor(message) {
    super(message);
    this.name = 'AssertionError';
  }
}

export class SkipError extends Error {
  constructor(reason) {
    super(reason);
    this.name = 'SkipError';
  }
}

export function skip(reason) {
  throw new SkipError(reason);
}

function show(v) {
  try {
    return JSON.stringify(v);
  } catch {
    return String(v);
  }
}

export function ok(value, message = 'expected truthy') {
  if (!value) throw new AssertionError(`${message} (got ${show(value)})`);
}

export function equal(actual, expected, message = '') {
  if (!Object.is(actual, expected)) throw new AssertionError(`${message ? `${message}: ` : ''}expected ${show(expected)}, got ${show(actual)}`);
}

export function deepEqual(actual, expected, message = '') {
  if (!isDeepEqual(actual, expected)) throw new AssertionError(`${message ? `${message}: ` : ''}expected ${show(expected)}, got ${show(actual)}`);
}

export function isDeepEqual(a, b) {
  if (Object.is(a, b)) return true;
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return false;
  if (Array.isArray(a) !== Array.isArray(b)) return false;
  const ka = Object.keys(a);
  const kb = Object.keys(b);
  if (ka.length !== kb.length) return false;
  return ka.every((k) => Object.prototype.hasOwnProperty.call(b, k) && isDeepEqual(a[k], b[k]));
}

export function throws(fn, predicate, message = 'expected an exception') {
  try {
    fn();
  } catch (e) {
    if (predicate && !predicate(e)) throw new AssertionError(`${message}: unexpected exception ${e}`);
    return e;
  }
  throw new AssertionError(message);
}

export async function rejects(fn, predicate, message = 'expected a rejection') {
  try {
    await fn();
  } catch (e) {
    if (predicate && !predicate(e)) throw new AssertionError(`${message}: unexpected rejection ${e && e.stack ? e.stack : e}`);
    return e;
  }
  throw new AssertionError(message);
}
