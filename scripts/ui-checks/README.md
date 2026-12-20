# Browser checks of the admin UI

One module per section (`<id>.mjs`, the section builder owns it) plus `shell.mjs` for the shell and the core
pages. `scripts/browser-check-ui.sh` discovers every module in this directory; nobody edits a list.

```js
export default {
  id: 'todos',                       // must match the file name
  pages: [
    { label: 'list', hash: '#/todos' },
    { label: 'empty', hash: '#/todos', query: 'fresh=1' },
    { label: 'sheet', hash: '#/todos', act: "document.querySelector('#todos-add').click(), true", wait: 600 },
  ],
  async check(page, c) { /* optional multi-step flows */ },
};
```

Page options:

| option | meaning |
|---|---|
| `label` | file name part of the screenshot |
| `hash` | route, e.g. `#/todos/td1` |
| `query` | extra URL flags of the mock (`fresh=1`, `auth=0`, `pwchange=1`, `now=…`, `fail=503`, `lang=en`, `latency=…`) |
| `act` | in-page expression run once the page is ready |
| `wait` | ms after `act` (default 450) |
| `expect(page, c)` | own assertions: `page.evaluate(expr)`, `page.waitFor(expr)`, `page.send(cdpMethod, params)`, `c.fail(msg)`, `c.vp`, `c.scheme` |
| `schemes` | default `['light', 'dark']` |
| `viewports` | subset of `pixel-6a`, `iphone-17-pro-max`, `desktop` |
| `full` | also a full-page screenshot |
| `mockOnly` | skip with `--base` (real server) |
| `mockData` | with `--base`: open and audit the page, but skip `act` and `expect` (they need the mock's data set or its fixed clock) |
| `allowConsole` | regular expressions of expected console messages |

`check(page, c)` additionally gets `c.url(hash, query)` (a fresh document in the current mode).

Every page is checked for console errors and exceptions, CSP violations, missing i18n keys, horizontal overflow,
safe areas, Bootstrap's default blue, contrast, accessible names, 44 px targets, duplicate ids and images without
`alt`. Screenshots: `target/ui-shots/<id>/<viewport>-<scheme>-<label>.png`. See `inkboard-app/src/main/webapp/ui/README.md`.
