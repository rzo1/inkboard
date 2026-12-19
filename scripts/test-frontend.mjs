// Runs the frontend logic tests under `node --test`: the layout editor's suites (editor/tests/suites.js) and every
// `*.test.js` of the admin UI (ui/tests/, discovered by listing the directory, so section builders never edit a list).
// Same test modules as editor/tests.html and ui/tests/index.html; DOM-only tests are reported as skipped.
// No npm packages. Started by scripts/test-frontend.sh.
import { test } from 'node:test';
import { readFile, readdir } from 'node:fs/promises';

const webapp = new URL('../inkboard-app/src/main/webapp/', import.meta.url);
const { suites } = await import(new URL('editor/tests/suites.js', webapp));
const { SkipError } = await import(new URL('editor/tests/assert.js', webapp));

const ctx = {
  env: 'node',
  readText: (rel) => readFile(new URL(rel, webapp), 'utf8'),
};

const uiSuites = (await readdir(new URL('ui/tests/', webapp))).filter((f) => f.endsWith('.test.js')).sort();
const files = [...suites.map((f) => `editor/tests/${f}`), ...uiSuites.map((f) => `ui/tests/${f}`)];

for (const file of files) {
  const mod = await import(new URL(file, webapp));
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
