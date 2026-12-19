package dev.inkboard.app.gallery;

import static org.assertj.core.api.Assertions.assertThat;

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
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.forecast.WeatherFailure;
import dev.inkboard.weather.warnings.Warning;
import dev.inkboard.weather.warnings.WarningMerger;
import dev.inkboard.weather.warnings.WarningSet;
import dev.inkboard.weather.warnings.WarningsParser;
import dev.inkboard.weather.warnings.WarningsState;
import dev.inkboard.weather.widget.WarningsData;
import dev.inkboard.weather.widget.WarningsLookup;
import dev.inkboard.weather.widget.WeatherWarningsWidget;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Screenshot gallery of the DWD warnings widget ({@code weather.warnings}): Kindle PNGs through the production
 * renderer ({@link PageRenderer} + {@link GrayImages#toPng}, what the Kindle endpoint does) with the demo fixture
 * (all four levels, a preliminary information, Lauffen am Neckar) at a fixed clock, into
 * {@code inkboard-app/target/gallery/warnings/}, plus an {@code index.html}. Covers both styles, both languages,
 * portrait and landscape, no warning (line and hidden), old data and the notices. Not part of the normal build.
 *
 * <pre>mvn -q -Pgallery -pl inkboard-app -am test</pre>
 */
class WarningsGalleryRender {

    /** Tuesday 8 December 2026, 13:30 in Berlin. */
    static final Instant CLOCK = Instant.parse("2026-12-08T12:30:00Z");
    /** Thursday 10 December 2026, 08:00 in Berlin: every demo warning is over. */
    static final Instant LATER = Instant.parse("2026-12-10T07:00:00Z");

    private static final Path OUT = Path.of("target", "gallery", "warnings");
    private static final Path FIXTURE = Path.of("..", "inkboard-module-weather", "src", "test", "resources", "dwd",
            "warnings", "wfs_demo_levels.json");
    private static final String W = WeatherWarningsWidget.ID;

    enum Data {
        FRESH("demo warnings, fetched 10 minutes before the clock"),
        STALE("demo warnings, last successful fetch 3 h before the clock, DWD unreachable since"),
        MISSING("never fetched, DWD unreachable"),
        NO_LOCATION("target without location");

        final String caption;

        Data(String caption) {
            this.caption = caption;
        }
    }

    record Shot(String group, String name, String locale, int rotation, Instant clock, Data data,
            List<WidgetData> widgets) {

        String orientation() {
            return rotation == 90 || rotation == 270 ? "landscape (" + rotation + "°)" : "portrait";
        }

        String file() {
            return name + ".png";
        }
    }

    @Test
    void renderGallery() throws Exception {
        Files.createDirectories(OUT);
        List<Warning> warnings = demoWarnings();
        List<Shot> shots = shots();
        for (Shot shot : shots) {
            Files.write(OUT.resolve(shot.file()), render(shot, warnings));
        }
        Files.writeString(OUT.resolve("index.html"), index(shots), StandardCharsets.UTF_8);
        assertThat(OUT.resolve("index.html")).isRegularFile();
        System.out.println("Warnings gallery: " + shots.size() + " images in "
                + OUT.toAbsolutePath().resolve("index.html"));
    }

    static List<Warning> demoWarnings() throws IOException {
        return WarningMerger.merge(WarningsParser.parse(Files.readAllBytes(FIXTURE)));
    }

    /** One picture as the Kindle endpoint renders it (production renderer, PNG). */
    static byte[] render(Shot shot, List<Warning> warnings) throws IOException {
        PageRenderer renderer = new PageRenderer(registry(lookup(shot, warnings)));
        TargetData defaults = TargetData.defaults(shot.name());
        boolean located = shot.data() != Data.NO_LOCATION;
        TargetData target = new TargetData(shot.name(), defaults.width(), defaults.height(), shot.rotation(),
                defaults.grayLevels(), shot.locale(), defaults.timezone(), located ? 49.07 : null,
                located ? 9.15 : null, defaults.refreshSeconds(), true, "bottom-right", false);
        RenderContext ctx = RenderService.context("gallery-target", target, 71, false,
                shot.clock().toEpochMilli(), Clock.fixed(shot.clock(), ZoneOffset.UTC));
        return GrayImages.toPng(renderer.renderPage(shot.widgets(), ctx, FooterSettings.DEFAULT));
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        String alone = "Warnings widget alone (small / medium / large)";
        int[][] sizes = {{4, 3}, {6, 6}, {12, 9}};
        String[] labels = {"small", "medium", "large"};
        for (int i = 0; i < 3; i++) {
            shots.add(new Shot(alone, "warnings-large-style-" + labels[i], "de-DE", 0, CLOCK, Data.FRESH,
                    List.of(w(W, 0, 0, sizes[i][0], sizes[i][1], "{\"showInstruction\":true,\"showArea\":true}"))));
            shots.add(new Shot(alone, "warnings-compact-" + labels[i], "de-DE", 0, CLOCK, Data.FRESH,
                    List.of(w(W, 0, 0, sizes[i][0], Math.max(2, sizes[i][1] / 2), "{\"style\":\"compact\"}"))));
        }
        shots.add(new Shot(alone, "warnings-min-level-3", "de-DE", 0, CLOCK, Data.FRESH,
                List.of(w(W, 0, 0, 12, 6, "{\"minLevel\":\"3\",\"showInstruction\":true}"))));
        shots.add(new Shot(alone, "warnings-max-2", "en-GB", 0, CLOCK, Data.FRESH,
                List.of(w(W, 0, 0, 8, 6, "{\"maxItems\":2}"))));

        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            shots.add(new Shot("Page with warnings", "warnings-portrait-" + lang, locale, 0, CLOCK, Data.FRESH,
                    portrait()));
            shots.add(new Shot("Page with warnings", "warnings-landscape-" + lang, locale, 90, CLOCK, Data.FRESH,
                    landscape()));
        }
        shots.add(new Shot("No warning", "warnings-none-line", "de-DE", 0, LATER, Data.FRESH, portrait()));
        shots.add(new Shot("No warning", "warnings-none-hidden", "de-DE", 0, LATER, Data.FRESH, List.of(
                w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                w(W, 0, 3, 12, 6, "{\"whenEmpty\":\"hide\"}"),
                w(TextWidget.ID, 0, 9, 12, 3, "{\"text\":\"Darunter: hier bleibt die Fläche leer, wenn keine "
                        + "Warnung vorliegt.\",\"border\":true}"))));
        shots.add(new Shot("Old data and errors", "warnings-stale-de", "de-DE", 0, CLOCK, Data.STALE, portrait()));
        shots.add(new Shot("Old data and errors", "warnings-missing-de", "de-DE", 0, CLOCK, Data.MISSING, portrait()));
        shots.add(new Shot("Old data and errors", "warnings-no-location-en", "en-GB", 0, CLOCK, Data.NO_LOCATION,
                portrait()));
        return shots;
    }

    /** Portrait: 12 columns x 16 rows. */
    private static List<WidgetData> portrait() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                w(W, 0, 3, 12, 8, "{\"showInstruction\":true,\"showArea\":true}"),
                w(W, 0, 11, 12, 5, "{\"style\":\"compact\",\"minLevel\":\"2\",\"maxItems\":3}"));
    }

    /** Landscape: 12 columns x 9 rows. */
    private static List<WidgetData> landscape() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 5, 3, "{}"),
                w(BatteryWidget.ID, 0, 3, 5, 1, "{}"),
                w(W, 0, 4, 5, 5, "{\"style\":\"compact\"}"),
                w(W, 5, 0, 7, 9, "{\"showInstruction\":true}"));
    }

    private static WarningsLookup lookup(Shot shot, List<Warning> warnings) {
        Duration staleAfter = Duration.ofMinutes(30);
        return switch (shot.data()) {
            case FRESH -> ctx -> WarningsData.of(WarningsState.of(new WarningSet(
                    ctx.clock().instant().minus(Duration.ofMinutes(10)), warnings)), staleAfter);
            case STALE -> ctx -> WarningsData.of(new WarningsState(Optional.of(new WarningSet(
                    ctx.clock().instant().minus(Duration.ofHours(3)), warnings)), ctx.clock().instant(), "HTTP 503",
                    WeatherFailure.HTTP_STATUS), staleAfter);
            case MISSING -> ctx -> WarningsData.of(new WarningsState(Optional.empty(), ctx.clock().instant(),
                    "HTTP 503", WeatherFailure.HTTP_STATUS), staleAfter);
            case NO_LOCATION -> ctx -> WarningsData.noLocation();
        };
    }

    private static ModuleRegistry registry(WarningsLookup lookup) {
        List<WidgetType> widgets = List.of(new ClockWidget(), new TextWidget(), new BatteryWidget(),
                new WeatherWarningsWidget(lookup));
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), new WeatherModule()), widgets,
                location -> true);
        assertThat(result.problems()).isEmpty();
        return new ModuleRegistry(result.catalog());
    }

    private static WidgetData w(String type, int x, int y, int width, int height, String config) {
        return new WidgetData(type + "@" + x + "," + y, type, x, y, width, height, config);
    }

    private static String index(List<Shot> shots) {
        Map<String, List<Shot>> groups = shots.stream()
                .collect(Collectors.groupingBy(Shot::group, LinkedHashMap::new, Collectors.toList()));
        StringBuilder html = new StringBuilder("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><title>Inkboard gallery: weather warnings</title>
                <style>
                body{font-family:system-ui,sans-serif;margin:1.5rem;background:#eee}
                section{margin-bottom:2rem}
                .grid{display:flex;flex-wrap:wrap;gap:1rem}
                figure{margin:0;background:#fff;padding:.5rem;border:1px solid #ccc;width:280px}
                img{width:100%;border:1px solid #999;image-rendering:auto}
                figcaption{font-size:.8rem;line-height:1.35}
                </style></head><body>
                <h1>Inkboard gallery: DWD weather warnings</h1>
                """);
        html.append("<p>Data: synthetic fixture in the shape of DWD's GeoServer WFS layer dwd:Warnungen_Gemeinden ")
                .append("(Lauffen am Neckar, levels 1-4 and a Vorabinformation). Quelle: Deutscher Wetterdienst. ")
                .append("Device 1072 × 1448, 16 gray levels, footer bottom right. Rendered by the production ")
                .append("renderer.</p>\n");
        for (var group : groups.entrySet()) {
            html.append("<section><h2>").append(escape(group.getKey())).append("</h2><div class=\"grid\">\n");
            for (Shot shot : group.getValue()) {
                String widgets = shot.widgets().stream()
                        .map(w -> w.type() + " " + w.w() + "×" + w.h() + " @" + w.x() + "," + w.y()
                                + ("{}".equals(w.config()) ? "" : " " + w.config()))
                        .collect(Collectors.joining("; "));
                html.append("<figure><a href=\"").append(shot.file()).append("\"><img src=\"").append(shot.file())
                        .append("\" alt=\"").append(escape(shot.name())).append("\"></a><figcaption><b>")
                        .append(escape(shot.name())).append("</b><br>Layout/widgets: ").append(escape(widgets))
                        .append("<br>Orientation: ").append(shot.orientation())
                        .append("<br>Language: ").append(shot.locale())
                        .append("<br>Data: ").append(escape(shot.data().caption))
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
