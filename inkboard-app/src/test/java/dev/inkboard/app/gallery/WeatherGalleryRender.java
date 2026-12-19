package dev.inkboard.app.gallery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.MosmixForecastSource;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.station.StationCatalog;
import dev.inkboard.weather.widget.CurrentWeatherWidget;
import dev.inkboard.weather.widget.ForecastWeatherWidget;
import dev.inkboard.weather.widget.HourlyWeatherWidget;
import dev.inkboard.weather.widget.WeatherData;
import dev.inkboard.weather.widget.WeatherLookup;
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
 * Screenshot gallery of the weather widgets: Kindle PNGs through the production renderer ({@link PageRenderer} +
 * {@link GrayImages#toPng}, what the Kindle endpoint does) with the real DWD fixture (station Q246
 * Neckarwestheim, nearest to Lauffen am Neckar, run of 2026-12-06 09 UTC) at a fixed clock, into
 * {@code inkboard-app/target/gallery/weather/}, plus an {@code index.html}. Includes stale data (DWD unreachable for
 * hours: footer marker) and the notices for missing data. Not part of the normal build.
 *
 * <pre>mvn -q -Pgallery -pl inkboard-app -am test</pre>
 */
class WeatherGalleryRender {

    /** Sunday 6 December 2026, 14:05 in Berlin. */
    static final Instant CLOCK = Instant.parse("2026-12-06T13:05:00Z");
    /** Sunday 6 December 2026, 22:10 in Berlin (night icons). */
    static final Instant NIGHT = Instant.parse("2026-12-06T21:10:00Z");

    private static final Path OUT = Path.of("target", "gallery", "weather");
    private static final Path FIXTURES = Path.of("..", "inkboard-module-weather", "src", "test", "resources", "dwd");
    private static final String CURRENT = CurrentWeatherWidget.ID;
    private static final String HOURLY = HourlyWeatherWidget.ID;
    private static final String FORECAST = ForecastWeatherWidget.ID;

    /** Which weather data the widgets of a picture get. */
    enum Data {
        FRESH("fetched 10:20 UTC, fresh"),
        STALE("last successful fetch 5 h before the clock, DWD unreachable since"),
        MISSING("never fetched, DWD unreachable"),
        NO_LOCATION("target without location and station"),
        CATALOG_MISSING("station list not loaded yet");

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
    void renderGallery() throws IOException {
        Files.createDirectories(OUT);
        Station q246 = StationCatalog.parse(Files.readAllBytes(FIXTURES.resolve("mosmix_stationskatalog.cfg")))
                .byId("Q246").orElseThrow();
        byte[] kmz = Files.readAllBytes(FIXTURES.resolve("MOSMIX_L_LATEST_Q246.kmz"));
        Forecast forecast = MosmixForecastSource.parse(q246, kmz, Instant.parse("2026-12-06T10:20:00Z"));

        List<Shot> shots = shots();
        for (Shot shot : shots) {
            Forecast shown = shot.data() == Data.STALE
                    ? forecast.withFetchedAt(shot.clock().minus(Duration.ofHours(5))) : forecast;
            PageRenderer renderer = new PageRenderer(registry(lookup(shot.data(), q246, shown)));
            TargetData defaults = TargetData.defaults(shot.name());
            boolean located = shot.data() != Data.NO_LOCATION;
            TargetData target = new TargetData(shot.name(), defaults.width(), defaults.height(), shot.rotation(),
                    defaults.grayLevels(), shot.locale(), defaults.timezone(), located ? 49.07 : null,
                    located ? 9.15 : null, defaults.refreshSeconds(), true, "bottom-right", false);
            RenderContext ctx = RenderService.context("gallery-target", target, 71, false,
                    shot.clock().toEpochMilli(), Clock.fixed(shot.clock(), ZoneOffset.UTC));
            byte[] png = GrayImages.toPng(renderer.renderPage(shot.widgets(), ctx, FooterSettings.DEFAULT));
            Files.write(OUT.resolve(shot.file()), png);
        }
        Files.writeString(OUT.resolve("index.html"), index(shots), StandardCharsets.UTF_8);
        assertThat(OUT.resolve("index.html")).isRegularFile();
        System.out.println("Weather gallery: " + shots.size() + " images in " + OUT.toAbsolutePath().resolve("index.html"));
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        String alone = "Weather widgets alone (small / medium / large)";
        Map<String, int[][]> sizes = new LinkedHashMap<>();
        sizes.put(CURRENT, new int[][] {{3, 2}, {6, 3}, {12, 5}});
        sizes.put(HOURLY, new int[][] {{4, 2}, {12, 3}, {12, 5}});
        sizes.put(FORECAST, new int[][] {{4, 3}, {12, 4}, {12, 8}});
        String[] labels = {"small", "medium", "large"};
        for (var widget : sizes.entrySet()) {
            for (int i = 0; i < 3; i++) {
                int[] size = widget.getValue()[i];
                shots.add(new Shot(alone, widget.getKey().substring(8) + "-" + labels[i], "de-DE", 0, CLOCK,
                        Data.FRESH, List.of(w(widget.getKey(), 0, 0, size[0], size[1], "{}"))));
            }
        }
        shots.add(new Shot(alone, "forecast-tall-rows", "de-DE", 0, CLOCK, Data.FRESH,
                List.of(w(FORECAST, 0, 0, 5, 10, "{\"days\":7}"))));
        shots.add(new Shot(alone, "hourly-every-3h-no-rain", "de-DE", 0, CLOCK, Data.FRESH,
                List.of(w(HOURLY, 0, 0, 12, 3, "{\"stepHours\":\"3\",\"showPrecipitation\":false}"))));
        shots.add(new Shot(alone, "current-with-station", "de-DE", 0, CLOCK, Data.FRESH,
                List.of(w(CURRENT, 0, 0, 6, 4, "{\"showStation\":true}"))));

        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            shots.add(new Shot("Combined weather page", "weather-portrait-" + lang, locale, 0, CLOCK, Data.FRESH,
                    portrait()));
            shots.add(new Shot("Combined weather page", "weather-landscape-" + lang, locale, 90, CLOCK, Data.FRESH,
                    landscape()));
        }
        shots.add(new Shot("Combined weather page", "weather-night-de", "de-DE", 0, NIGHT, Data.FRESH, portrait()));

        for (String locale : List.of("de-DE", "en-GB")) {
            shots.add(new Shot("Stale data (offline)", "weather-stale-" + locale.substring(0, 2), locale, 0, CLOCK,
                    Data.STALE, portrait()));
        }
        for (Data data : List.of(Data.MISSING, Data.NO_LOCATION, Data.CATALOG_MISSING)) {
            shots.add(new Shot("Errors and missing data", "weather-" + data.name().toLowerCase().replace('_', '-'),
                    "de-DE", 0, CLOCK, data, portrait()));
        }
        shots.add(new Shot("Errors and missing data", "weather-missing-en", "en-GB", 0, CLOCK, Data.MISSING,
                portrait()));
        return shots;
    }

    /** Portrait: 12 columns x 16 rows. */
    private static List<WidgetData> portrait() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 7, 3, "{}"),
                w(CURRENT, 7, 0, 5, 3, "{\"showDetails\":false}"),
                w(CURRENT, 0, 3, 6, 4, "{\"showStation\":true}"),
                w(FORECAST, 6, 3, 6, 7, "{\"days\":5}"),
                w(HOURLY, 0, 7, 6, 3, "{\"hours\":4,\"stepHours\":\"2\"}"),
                w(HOURLY, 0, 10, 12, 3, "{}"),
                w(FORECAST, 0, 13, 12, 3, "{\"days\":7,\"includeToday\":false,\"showPrecipitation\":false}"));
    }

    /** Landscape: 12 columns x 9 rows. */
    private static List<WidgetData> landscape() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 6, 2, "{}"),
                w(CURRENT, 6, 0, 6, 3, "{}"),
                w(HOURLY, 0, 3, 12, 3, "{\"hours\":10}"),
                w(FORECAST, 0, 6, 12, 3, "{\"days\":6}"),
                w(BatteryWidget.ID, 0, 2, 4, 1, "{}"));
    }

    private static WeatherLookup lookup(Data data, Station station, Forecast forecast) {
        RefreshPolicy policy = RefreshPolicy.defaults();
        return switch (data) {
            case FRESH -> ctx -> WeatherData.of(station, new ForecastSnapshot(Optional.of(forecast),
                    ForecastSnapshot.Status.FRESH, Duration.between(forecast.fetchedAt(), ctx.clock().instant()),
                    forecast.fetchedAt(), null, false), policy);
            case STALE -> ctx -> WeatherData.of(station, new ForecastSnapshot(Optional.of(forecast),
                    ForecastSnapshot.Status.STALE, Duration.between(forecast.fetchedAt(), ctx.clock().instant()),
                    ctx.clock().instant().minusSeconds(600), "HTTP 503", false), policy);
            case MISSING -> ctx -> WeatherData.of(station, new ForecastSnapshot(Optional.empty(),
                    ForecastSnapshot.Status.MISSING, null, ctx.clock().instant(), "HTTP 503", false), policy);
            case NO_LOCATION -> ctx -> WeatherData.problem(WeatherData.Problem.NO_LOCATION, policy);
            case CATALOG_MISSING -> ctx -> WeatherData.problem(WeatherData.Problem.CATALOG_MISSING, policy);
        };
    }

    private static ModuleRegistry registry(WeatherLookup lookup) {
        List<WidgetType> widgets = List.of(new ClockWidget(), new TextWidget(), new BatteryWidget(),
                new CurrentWeatherWidget(lookup), new HourlyWeatherWidget(lookup), new ForecastWeatherWidget(lookup));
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
                <html lang="en"><head><meta charset="utf-8"><title>Inkboard gallery: weather</title>
                <style>
                body{font-family:system-ui,sans-serif;margin:1.5rem;background:#eee}
                section{margin-bottom:2rem}
                .grid{display:flex;flex-wrap:wrap;gap:1rem}
                figure{margin:0;background:#fff;padding:.5rem;border:1px solid #ccc;width:280px}
                img{width:100%;border:1px solid #999;image-rendering:auto}
                figcaption{font-size:.8rem;line-height:1.35}
                </style></head><body>
                <h1>Inkboard gallery: weather module</h1>
                """);
        html.append("<p>Data: DWD MOSMIX_L fixture of station Q246 NECKARWESTHEIM KKW (nearest to Lauffen am Neckar, ")
                .append("run 2026-12-06 09 UTC). Quelle: Deutscher Wetterdienst. Device 1072 × 1448, 16 gray levels, ")
                .append("footer bottom right. Rendered by the production renderer.</p>\n");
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
