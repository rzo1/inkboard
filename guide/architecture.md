# Architecture

Part of the [Inkboard documentation](../README.md#documentation).

## Overview

```mermaid
flowchart LR
    K["Kindle<br/>(kindle-dash)"] -- "GET image.png?token=…&battery=…<br/>plain HTTP" --> S
    P["Phone / desktop<br/>web app"] -- "configuration, meal plan, TODOs, photos" --> S
    subgraph S["Inkboard server (Docker)"]
      R["Java2D renderer<br/>gray levels, rotation, footer"]
      M["Modules<br/>calendar · weather · transit · …"]
      C[("PostgreSQL<br/>configuration + caches")]
      M --> C --> R
    end
    M -- "background fetches,<br/>cached" --> D["CalDAV / ICS · DWD Open Data ·<br/>EFA-BW / DB OpenBoards · waste ICS"]
```

- **Runtime.** Java 25 on Apache TomEE 11.0.0-M2 (MicroProfile flavor): Jakarta REST, CDI, JSON-B, MicroProfile
  Config and Health (`/health/live`, `/health/ready`). Logging through Log4j2. No Spring.
- **Data.** PostgreSQL 18 through TomEE's JTA DataSource; JPA (OpenJPA) where it fits and a small JDBC helper for
  bulk or PostgreSQL-specific SQL. Flyway owns the schema, with one migration location per module.
- **Rendering.** Java2D and TwelveMonkeys ImageIO. Each widget draws into its grid cell; the pipeline adds the
  footer, quantizes to the target's gray levels and rotates. The layout editor's preview uses the same renderer.
- **Web application.** Vanilla JavaScript (ES modules) without a build step. Bootstrap 5.3 CSS, a Bootstrap Icons
  sprite and gridstack.js are vendored; strings are in German and English message files.

## Maven modules

| Module | Content |
|---|---|
| `inkboard-spi` | Module and widget SPI, render context, i18n and network helpers |
| `inkboard-core` | Authentication, settings, persons, targets, pages and layouts, playlist, render pipeline, Kindle endpoint, core widgets (clock, battery, text) |
| `inkboard-module-calendar`, `-weather`, `-mealplan`, `-transit`, `-todo`, `-messages`, `-photo`, `-waste`, `-wifi` | One module per feature |
| `inkboard-testsupport` | PostgreSQL test infrastructure |
| `inkboard-app` | WAR: wiring, `resources.xml`, web application, TomEE configuration, end-to-end tests. Also builds `inkboard-resolver.jar` (DNS guard against metadata and link-local addresses) and `inkboard-tomcat.jar` (startup guard) for TomEE's `lib/` |

## Writing a module

A feature module consists of an `InkboardModule` bean, Flyway migrations and `WidgetType` beans, discovered through
CDI; the core needs no changes:

```java
@ApplicationScoped
public class MyModule implements InkboardModule {
    public String id() { return "mymodule"; }
    public String migrationLocation() { return "db/migration/mymodule"; }  // Flyway SQL migrations
}

@ApplicationScoped
public class MyWidget implements WidgetType {           // id prefixed with the module id
    public String id() { return "mymodule.hello"; }
    // name(), configSchema() (drives the editor form), minSize(), defaultSize(), and:
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) { … }
}
```

At deployment, `dev.inkboard.core.module.InkboardExtension` collects all modules and widget types and refuses to
start on duplicate ids, widget types without a module, or a missing migration location. Widgets must render
deterministically for a given clock and data, report the age of their data through the `RenderContext`, and never
wait for the network. Modules may add JAX-RS resources and a JPA persistence unit. `inkboard-module-wifi` is a small,
complete example; a new module is added to the parent [`pom.xml`](../pom.xml) and as a dependency of `inkboard-app`.
