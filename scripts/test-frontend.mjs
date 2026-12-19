// Runs the frontend logic tests (inkboard-app/src/main/webapp/editor/tests/*.test.js) under `node --test`.
// Same test modules as editor/tests.html; DOM-only tests are reported as skipped.
// No npm packages. Started by scripts/test-frontend.sh.
import { test } from 'node:test';
import { readFile } from 'node:fs/promises';

const webapp = new URL('../inkboard-app/src/main/webapp/', import.meta.url);
const { suites } = await import(new URL('editor/tests/suites.js', webapp));
const { SkipError } = await import(new URL('editor/tests/assert.js', webapp));

const ctx = {
  env: 'node',
  readText: (rel) => readFile(new URL(rel, webapp), 'utf8'),
};

for (const file of suites) {
  const mod = await import(new URL(`editor/tests/${file}`, webapp));
  for (const [name, fn] of Object.entries(mod.tests)) {
    test(`${file} › ${name}`, async (t) => {
      try {
        await fn(ctx);
      } catch (e) {
        if (e instanceof SkipError) {
          t.skip(e.message);
          return;
        }
        throw e;
      }
    });
  }
}
