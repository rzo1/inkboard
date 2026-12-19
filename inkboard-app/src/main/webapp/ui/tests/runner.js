// Browser runner of the admin UI tests (ui/tests/index.html): the core suites plus `<id>.test.js` of every section
// of the registry, in a real DOM (DOM tests run here; under node they are skipped). Results go to the page and to
// window.__uiTestResults (read by scripts/browser-check-ui.mjs).
import { coreSuites } from './core-suites.js';
import { SECTIONS } from '../sections/index.js';
import { SkipError } from './assert.js';

const webappBase = new URL('../../', import.meta.url);
const ctx = {
  env: 'browser',
  async readText(rel) {
    const res = await fetch(new URL(rel, webappBase), { cache: 'no-store' });
    if (!res.ok) throw new Error(`${rel}: HTTP ${res.status}`);
    return res.text();
  },
};

const results = { passed: 0, failed: 0, skipped: 0, failures: [] };
const root = document.getElementById('results');
const files = [...coreSuites, ...SECTIONS.map((s) => `${s.id}.test.js`)];

for (const file of files) {
  const section = document.createElement('section');
  const h2 = document.createElement('h2');
  h2.textContent = file;
  const ul = document.createElement('ul');
  section.append(h2, ul);
  root.append(section);
  let mod;
  try {
    mod = await import(`./${file}`);
  } catch (e) {
    results.failed += 1;
    results.failures.push(`${file}: import failed: ${e}`);
    const li = document.createElement('li');
    li.className = 'fail';
    li.textContent = `import failed: ${e}`;
    ul.append(li);
    continue;
  }
  for (const [name, fn] of Object.entries(mod.tests ?? {})) {
    const li = document.createElement('li');
    try {
      await fn(ctx);
      results.passed += 1;
      li.className = 'pass';
      li.textContent = `✓ ${name}`;
    } catch (e) {
      if (e instanceof SkipError) {
        results.skipped += 1;
        li.className = 'skip';
        li.textContent = `– ${name} (skipped: ${e.message})`;
      } else {
        results.failed += 1;
        results.failures.push(`${file} › ${name}: ${e && e.message ? e.message : e}`);
        li.className = 'fail';
        li.textContent = `✗ ${name}: ${e && e.message ? e.message : e}`;
        const pre = document.createElement('pre');
        pre.textContent = e && e.stack ? e.stack : String(e);
        li.append(pre);
      }
    }
    ul.append(li);
  }
}

document.getElementById('summary').textContent = `${results.failed ? 'FAILED' : 'OK'}: ${results.passed} passed, ${results.failed} failed, ${results.skipped} skipped`;
window.__uiTestResults = results;
document.body.dataset.done = '1';
