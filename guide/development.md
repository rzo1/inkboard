# Development

Part of the [Inkboard documentation](../README.md#documentation).

Requirements: JDK 25, Maven 3.9 and a running Docker engine.

```sh
mvn -q verify                       # unit, component (ApplicationComposer) and end-to-end (tomee-embedded) tests
scripts/test-frontend.sh            # web application unit tests (Node)
scripts/run-local.sh -DskipTests    # http://localhost:8080 with its own PostgreSQL container
scripts/smoke.sh                    # smoke test against the running server (second terminal)
scripts/gallery.sh [--pwa]          # screenshot gallery in target/gallery/final/
```

## Tests

The component and end-to-end tests start one PostgreSQL container (`postgres:18-alpine`, Testcontainers) per test
JVM and give each test class its own database. An existing PostgreSQL server can replace Testcontainers:
`-Dinkboard.test.postgres.url=jdbc:postgresql://host:5432/postgres -Dinkboard.test.postgres.user=…
-Dinkboard.test.postgres.password=…` (the user needs `CREATEDB`).

`INKBOARD_OUTBOUND_ALLOW_LOOPBACK=true` (development and tests only, logged at WARN) allows outbound requests to
stubs on 127.0.0.1, which the SSRF guard otherwise refuses.

The Kindle scripts have their own suite, `kindle/test/run.sh` (see [Tests](../kindle/README.md#tests)).

## Local run

`scripts/run-local.sh` starts a PostgreSQL container (data in the Docker volume `inkboard-run-local-pgdata`) and
removes it when TomEE ends. With `INKBOARD_DB_URL` set it uses that database; `mvn -pl inkboard-app -am tomee:run`
works the same way.

## Browser checks

The browser checks use headless Chrome at the Pixel 6a, iPhone 17 Pro Max and desktop viewports over plain HTTP, in
light and dark mode.

- `scripts/browser-check-ui.sh` serves the web application from the source tree in demo mode (`?mock=1`, synthetic
  data, fixed clock, no server or database) and checks every section: console and CSP errors, missing strings,
  overflow, safe areas, contrast, labels, 44 px targets. Screenshots go to `target/ui-shots/`. With
  `--base <url> --password <password>` it checks a running server.
- `scripts/browser-check-frontend.sh` and `scripts/browser-check-editor.sh` cover the remaining pages.

Each script documents its parameters in its header. The demo mode exists only in the source tree; the WAR excludes
it. The structure of the web application and the rules for new sections are described in
[`inkboard-app/src/main/webapp/ui/README.md`](../inkboard-app/src/main/webapp/ui/README.md).

## Screenshot gallery

`scripts/gallery.sh` renders every widget in several sizes, both orientations and both languages, and the Kindle
images of the demo data set at fixed clocks, through the production renderer into `target/gallery/final/`. It checks
size, 8-bit gray, at most 16 gray values and rotation; the output is byte-for-byte reproducible. `--pwa`
additionally starts a server with a temporary database and captures the web application (requires Docker, Node 20
or later and Chrome or Chromium).
