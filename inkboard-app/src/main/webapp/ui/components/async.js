// Small async helpers shared by the sections.

/**
 * Wraps an async function so that only the result of the latest call is delivered: a slow answer to an older search
 * never replaces the hits of a newer one (station search, meal suggestions). `run(...args)` resolves
 * `{stale: true}` for superseded calls, else `{stale: false, value}`; errors of the latest call are thrown, errors of
 * older calls are swallowed.
 */
export function latestOnly(fn) {
  let seq = 0;
  return async (...args) => {
    const mine = ++seq;
    try {
      const value = await fn(...args);
      return mine === seq ? { stale: false, value } : { stale: true };
    } catch (err) {
      if (mine !== seq) return { stale: true };
      throw err;
    }
  };
}
