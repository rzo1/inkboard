package dev.inkboard.app.gallery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.CalendarModule;
import dev.inkboard.calendar.cache.CalendarSource;
import dev.inkboard.calendar.demo.CalendarDemoData;
import dev.inkboard.calendar.demo.InMemoryCalendarSource;
import dev.inkboard.calendar.widget.AgendaWidget;
import dev.inkboard.calendar.widget.TodayWidget;
import dev.inkboard.calendar.widget.WeekWidget;
import dev.inkboard.core.CoreModule;
import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.todo.TodoModule;
import dev.inkboard.todo.demo.TodoDemoData;
import dev.inkboard.todo.widget.TodoListWidget;
import dev.inkboard.transit.TransitModule;
import dev.inkboard.transit.demo.TransitDemoData;
import dev.inkboard.transit.widget.DeparturesWidget;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Screenshot gallery of the module widgets: Kindle PNGs of the modules' fixed demo data at a fixed
 * clock, rendered by the production renderer ({@link PageRenderer} + {@link GrayImages#toPng}, what
 * {@link RenderService} does for the Kindle endpoint), into {@code inkboard-app/target/gallery/} with
 * an {@code index.html}. The core widgets alone are in the core's gallery.
 *
 * <pre>mvn -q -Pgallery -pl inkboard-app -am test</pre>
 *
 * <p>Not part of the normal build (the class name does not match the surefire patterns). Modules add
 * their widgets and shots in {@link #widgets(Variant)} and {@link #shots()}.
 */
class ModuleGalleryRender {

    private static final Path OUT = Path.of("target", "gallery");

    /** Demo data variants the shots can ask for. */
    enum Variant {
        NORMAL, CALENDAR_FAILING, EMPTY, TODO_FAILING, TODO_LAYOUT, TRANSIT_STALE, TRANSIT_DOWN
    }

    record Shot(String group, String name, String caption, String locale, int rotation, Variant variant,
            List<WidgetData> widgets, Instant clock) {

        Shot(String group, String name, String caption, String locale, int rotation, Variant variant,
                List<WidgetData> widgets) {
            this(group, name, caption, locale, rotation, variant, widgets, CalendarDemoData.CLOCK);
        }

        String orientation() {
            return rotation == 90 || rotation == 270 ? "landscape (" + rotation + "°)" : "portrait";
        }

        String file() {
            return name + ".png";
        }
    }

    @Test
    void renderGallery() throws IOException {
        Files.createDirectories(OUT);
        List<Shot> shots = shots();
        for (Shot shot : shots) {
            PageRenderer renderer = new PageRenderer(registry(widgets(shot.variant())));
            TargetData defaults = TargetData.defaults(shot.name());
            TargetData target = new TargetData(shot.name(), defaults.width(), defaults.height(), shot.rotation(),
                    defaults.grayLevels(), shot.locale(), "Europe/Berlin", null, null, defaults.refreshSeconds(),
                    true, FooterSettings.DEFAULT.corner().id(), true);
            RenderContext ctx = RenderService.context(target, 71, false, shot.clock().toEpochMilli(),
                    Clock.fixed(shot.clock(), ZoneOffset.UTC), CalendarDemoData.persons());
            byte[] png = GrayImages.toPng(renderer.renderPage(shot.widgets(), ctx, target.footer()));
            Files.write(OUT.resolve(shot.file()), png);
        }
        Files.writeString(OUT.resolve("index.html"), index(shots), StandardCharsets.UTF_8);
        assertThat(OUT.resolve("index.html")).isRegularFile();
        System.out.println("Gallery: " + shots.size() + " images in " + OUT.toAbsolutePath().resolve("index.html"));
    }

    static List<WidgetType> widgets(Variant variant) {
        CalendarSource calendars = switch (variant) {
            case NORMAL, TRANSIT_STALE, TRANSIT_DOWN -> CalendarDemoData.source();
            case CALENDAR_FAILING -> CalendarDemoData.source(true);
            case EMPTY -> new InMemoryCalendarSource(List.of(), List.of());
            case TODO_FAILING, TODO_LAYOUT -> CalendarDemoData.source();
        };
        TodoListWidget todos = new TodoListWidget(switch (variant) {
            case TODO_FAILING -> TodoDemoData.failingSource();
            case TODO_LAYOUT -> TodoDemoData.layoutSource();
            default -> TodoDemoData.source();
        });
        TransitDemoData.Scenario transit = switch (variant) {
            case TRANSIT_STALE -> TransitDemoData.Scenario.STALE;
            case TRANSIT_DOWN -> TransitDemoData.Scenario.DOWN;
            default -> TransitDemoData.Scenario.FRESH;
        };
        return List.of(new ClockWidget(), new TextWidget(), new BatteryWidget(), new AgendaWidget(calendars),
                new TodayWidget(calendars), new WeekWidget(calendars), todos,
                new DeparturesWidget(TransitDemoData.source(transit)));
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            shots.add(new Shot("Calendar", "calendar-agenda-" + lang, "Agenda of the next 7 days, two persons' "
                    + "calendars (Anna: dark badge, Ben: lighter badge) and the shared household calendar (house), "
                    + "with location", locale, 0, Variant.NORMAL, List.of(
                            w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                            w(AgendaWidget.ID, 0, 3, 12, 13, "{\"showLocation\":true}"))));
            shots.add(new Shot("Calendar", "calendar-family-page-" + lang, "Today (all events of the day, "
                    + "long titles wrapped) next to the agenda, week overview in columns below", locale, 0,
                    Variant.NORMAL, List.of(
                            w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                            w(TodayWidget.ID, 0, 3, 6, 6, "{}"),
                            w(AgendaWidget.ID, 6, 3, 6, 6, "{\"daysAhead\":4,\"maxItems\":8}"),
                            w(WeekWidget.ID, 0, 9, 12, 7, "{}"))));
            shots.add(new Shot("Calendar", "calendar-landscape-" + lang, "Landscape: week as columns, agenda",
                    locale, 90, Variant.NORMAL, List.of(
                            w(WeekWidget.ID, 0, 0, 12, 5, "{}"),
                            w(AgendaWidget.ID, 0, 5, 12, 4, "{\"daysAhead\":3}"))));
        }
        shots.add(new Shot("Calendar", "calendar-week-rows-de", "Week as rows in a narrow column, today "
                + "highlighted; per-person filter (only Ben) next to it", "de-DE", 0, Variant.NORMAL, List.of(
                        w(WeekWidget.ID, 0, 0, 6, 16, "{}"),
                        w(AgendaWidget.ID, 6, 0, 6, 8, "{\"persons\":[\"2\"],\"includeShared\":false}"),
                        w(TodayWidget.ID, 6, 8, 6, 8, "{\"showPersonMarker\":false,\"showAllDay\":false}"))));
        shots.add(new Shot("Calendar", "calendar-today-minimal-de", "Today at the minimum height (2 rows): no "
                + "date heading, the next events one line each; 3, 6 and 12 columns", "de-DE", 0, Variant.NORMAL,
                List.of(
                        w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                        w(TodayWidget.ID, 0, 3, 3, 2, "{}"),
                        w(TodayWidget.ID, 3, 3, 6, 2, "{}"),
                        w(TodayWidget.ID, 0, 5, 12, 2, "{}"),
                        w(TodayWidget.ID, 0, 7, 12, 6, "{}"))));
        shots.add(new Shot("Calendar", "calendar-failing-de", "The shared calendar failed for 5 hours: "
                + "warning line in the widget and the footer's stale marker", "de-DE", 0, Variant.CALENDAR_FAILING,
                List.of(w(ClockWidget.ID, 0, 0, 12, 3, "{}"), w(AgendaWidget.ID, 0, 3, 12, 13, "{}"))));
        shots.add(new Shot("Calendar", "calendar-none-en", "No calendar set up yet: notice instead of an empty "
                + "or broken widget", "en-GB", 0, Variant.EMPTY, List.of(
                        w(ClockWidget.ID, 0, 0, 12, 3, "{}"), w(AgendaWidget.ID, 0, 3, 12, 6, "{}"))));
        todoShots(shots);
        shots.addAll(TransitShots.shots());
        return shots;
    }

    /** M6: the todo widget (demo data: Anna, Ben, shared; overdue, high priority, done, long titles). */
    private static void todoShots(List<Shot> shots) {
        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            shots.add(new Shot("TODOs", "todo-household-" + lang, "All open to-dos of both persons and the "
                    + "household (house symbol): overdue ones first with a gray band, black bar and inverted due "
                    + "label, then high priority (!), then by due date; recently done ones struck through at the end",
                    locale, 0, Variant.NORMAL, List.of(
                            w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                            w(TodoListWidget.ID, 0, 3, 12, 13, "{\"done\":\"recent\",\"maxItems\":20}"))));
        }
        shots.add(new Shot("TODOs", "todo-per-person-de", "One list per person side by side (person filter, "
                + "household excluded, small text), the shared household list below (filter on a person who does "
                + "not exist + household); long titles wrap to two lines and end with an ellipsis", "de-DE", 0,
                Variant.NORMAL, List.of(
                        w(TodoListWidget.ID, 0, 0, 6, 9, "{\"persons\":[\"1\"],\"includeShared\":false,"
                                + "\"textSize\":\"small\",\"done\":\"recent\"}"),
                        w(TodoListWidget.ID, 6, 0, 6, 9, "{\"persons\":[\"2\"],\"includeShared\":false,"
                                + "\"textSize\":\"small\"}"),
                        w(TodoListWidget.ID, 0, 9, 12, 7, "{\"persons\":[\"99\"],\"includeShared\":true}"))));
        shots.add(new Shot("TODOs", "todo-sizes-de", "Text sizes small / medium / large in widgets of "
                + "different sizes; only whole rows are drawn, the rest is counted in \"+ N weitere\"", "de-DE", 0,
                Variant.NORMAL, List.of(
                        w(TodoListWidget.ID, 0, 0, 4, 6, "{\"textSize\":\"small\"}"),
                        w(TodoListWidget.ID, 4, 0, 8, 6, "{\"textSize\":\"medium\",\"maxItems\":12}"),
                        w(TodoListWidget.ID, 0, 6, 12, 10, "{\"textSize\":\"large\",\"done\":\"recent\","
                                + "\"maxItems\":20}"))));
        shots.add(new Shot("TODOs", "todo-landscape-en", "Landscape: to-dos next to the agenda", "en-GB", 90,
                Variant.NORMAL, List.of(
                        w(AgendaWidget.ID, 0, 0, 6, 9, "{\"daysAhead\":3}"),
                        w(TodoListWidget.ID, 6, 0, 6, 9, "{\"textSize\":\"small\",\"maxItems\":15}"))));
        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            shots.add(new Shot("TODOs", "todo-narrow-" + lang, "Narrow widgets (3, 4, 6 columns; small, medium, "
                    + "large text): long words are hyphenated (\"Steuererklä-\" / \"rung\"); due labels shorten to "
                    + "a complete short form (\"überf. 2 T.\", \"Di 18:00\") or move to their own line under the "
                    + "title, never cut", locale, 0, Variant.TODO_LAYOUT, List.of(
                            w(TodoListWidget.ID, 0, 0, 3, 8, "{\"textSize\":\"medium\"}"),
                            w(TodoListWidget.ID, 3, 0, 4, 8, "{\"textSize\":\"large\"}"),
                            w(TodoListWidget.ID, 7, 0, 5, 8, "{\"textSize\":\"small\"}"),
                            w(TodoListWidget.ID, 0, 8, 3, 8, "{\"textSize\":\"large\"}"),
                            w(TodoListWidget.ID, 3, 8, 6, 8, "{\"textSize\":\"medium\"}"),
                            w(TodoListWidget.ID, 9, 8, 3, 8, "{\"textSize\":\"small\"}"))));
        }
        shots.add(new Shot("TODOs", "todo-failing-de", "The to-do table cannot be read: friendly error box "
                + "instead of the list", "de-DE", 0, Variant.TODO_FAILING, List.of(
                        w(ClockWidget.ID, 0, 0, 12, 3, "{}"), w(TodoListWidget.ID, 0, 3, 12, 6, "{}"))));
    }

    static WidgetData w(String type, int x, int y, int width, int height, String config) {
        return new WidgetData(type + "@" + x + "," + y, type, x, y, width, height, config);
    }

    private static ModuleRegistry registry(List<WidgetType> widgets) {
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), new CalendarModule(),
                new TodoModule(), new TransitModule()), widgets,
                location -> true);
        assertThat(result.problems()).isEmpty();
        return new ModuleRegistry(result.catalog());
    }

    private static String index(List<Shot> shots) {
        Map<String, List<Shot>> groups = shots.stream()
                .collect(Collectors.groupingBy(Shot::group, LinkedHashMap::new, Collectors.toList()));
        StringBuilder html = new StringBuilder("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><title>Inkboard module gallery</title>
                <style>
                body{font-family:system-ui,sans-serif;margin:1.5rem;background:#eee}
                section{margin-bottom:2rem}
                .grid{display:flex;flex-wrap:wrap;gap:1rem}
                figure{margin:0;background:#fff;padding:.5rem;border:1px solid #ccc;width:300px}
                img{width:100%;border:1px solid #999}
                figcaption{font-size:.8rem;line-height:1.35}
                </style></head><body>
                <h1>Inkboard module gallery</h1>
                """);
        html.append("<p>Clock: ").append(CalendarDemoData.CLOCK).append(" (Wed 09 Dec 2026 17:30 Europe/Berlin) ")
                .append("unless a shot names another one (transit: Mon 07 Dec 2026 06:32). ")
                .append("Device 1072 × 1448, 16 gray levels, footer bottom right with battery 71 %. ")
                .append("Persons: Anna (AN, dark solid badge), Ben (BE, lighter solid badge). ")
                .append("Rendered by the production renderer.</p>\n");
        for (var group : groups.entrySet()) {
            html.append("<section><h2>").append(escape(group.getKey())).append("</h2><div class=\"grid\">\n");
            for (Shot shot : group.getValue()) {
                String widgets = shot.widgets().stream()
                        .map(w -> w.type() + " " + w.w() + "×" + w.h() + " @" + w.x() + "," + w.y()
                                + ("{}".equals(w.config()) ? "" : " " + w.config()))
                        .collect(Collectors.joining("; "));
                html.append("<figure><a href=\"").append(shot.file()).append("\"><img src=\"").append(shot.file())
                        .append("\" alt=\"").append(escape(shot.name())).append("\"></a><figcaption><b>")
                        .append(escape(shot.name())).append("</b><br>").append(escape(shot.caption()))
                        .append("<br>Widgets: ").append(escape(widgets))
                        .append("<br>Orientation: ").append(shot.orientation())
                        .append("<br>Language: ").append(shot.locale())
                        .append("<br>Clock: ").append(shot.clock()).append("</figcaption></figure>\n");
            }
            html.append("</div></section>\n");
        }
        return html.append("</body></html>\n").toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
