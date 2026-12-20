// Browser runner of the editor's test suites (editor/tests.html): a file, not an inline script, so the page also runs
// under the server's CSP (scripts/browser-check-ui.mjs serves the webapp with it). Dev-only, not in the WAR.
import { suites } from './suites.js';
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
document.getElementById('context').textContent =
  `${location.origin} · isSecureContext=${window.isSecureContext} · ${navigator.userAgent}`;

const results = { passed: 0, failed: 0, skipped: 0, failures: [], secureContext: window.isSecureContext };
const root = document.getElementById('results');
for (const file of suites) {
  const section = document.createElement('section');
  const h = document.createElement('h2');
  h.textContent = file;
  h.style.fontSize = '1rem';
  const ul = document.createElement('ul');
  section.append(h, ul);
  root.append(section);
  let mod;
  try {
    mod = await import(`./${file}`);
  } catch (e) {
    results.failed++;
    results.failures.push({ name: `${file} (import)`, error: String(e && e.stack || e) });
    ul.innerHTML = `<li class="fail">import failed<pre></pre></li>`;
    ul.querySelector('pre').textContent = String(e && e.stack || e);
    continue;
  }
  for (const [name, fn] of Object.entries(mod.tests)) {
    const li = document.createElement('li');
    document.body.dataset.running = `${file} › ${name}`; // a hanging test is named by the browser check
    try {
      await fn(ctx);
      results.passed++;
      li.className = 'pass';
      li.textContent = `PASS ${name}`;
    } catch (e) {
      if (e instanceof SkipError) {
        results.skipped++;
        li.className = 'skip';
        li.textContent = `SKIP ${name}: ${e.message}`;
      } else {
        results.failed++;
        results.failures.push({ name: `${file} › ${name}`, error: String(e && e.stack || e) });
        li.className = 'fail';
        li.textContent = `FAIL ${name}`;
        const pre = document.createElement('pre');
        pre.textContent = String(e && e.stack || e);
        li.append(pre);
      }
    }
    ul.append(li);
  }
}
const summary = document.getElementById('summary');
summary.textContent = `${results.failed ? 'FAILED' : 'OK'}: ${results.passed} passed, ${results.failed} failed, ${results.skipped} skipped`;
summary.className = results.failed ? 'fail' : 'pass';
document.title = `${results.failed ? 'FAIL' : 'PASS'} Inkboard frontend tests`;
window.__testResults = results;
