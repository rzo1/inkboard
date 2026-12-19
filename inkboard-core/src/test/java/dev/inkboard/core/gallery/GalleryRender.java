package dev.inkboard.core.gallery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.FooterSettings.Corner;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.spi.render.RenderContext;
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
 * Screenshot gallery: renders Kindle PNGs of a fixed demo data set with a fixed clock through the
 * production renderer ({@link PageRenderer} + {@link GrayImages#toPng}, exactly what
 * {@link RenderService} does) into {@code inkboard-core/target/gallery/}, plus an {@code index.html}
 * overview. Not part of the normal build (the class name does not match the surefire patterns).
 *
 * <pre>mvn -q -Pgallery -pl inkboard-core -am test</pre>
 *
 * <p>Extend {@link #shots()} to add pictures.
 */
class GalleryRender {

    /** Saturday, 6 December 2025, 13:52 in Berlin. */
    static final Instant CLOCK = Instant.parse("2025-12-06T12:52:00Z");

    private static final Path OUT = Path.of("target", "gallery");
    private static final String LONG_TEXT = "Übermorgen früh: Müllabfuhr (Gelber Sack). Bitte vorher die Größe der "
            + "Säcke prüfen – Jürgen bringt die Äpfel, Öl und Brötchen für das Frühstück mit. Grüße aus der Küche! "
            + "Donaudampfschifffahrtsgesellschaftskapitänsmütze passt nicht in eine Zeile und wird umbrochen.";

    /**
     * One picture.
     *
     * @param battery percent, or null if the device never reported it
     */
    record Shot(String group, String name, String locale, int rotation, FooterSettings footer, Integer battery,
            Boolean charging, List<WidgetData> widgets) {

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
        PageRenderer renderer = new PageRenderer(registry());
        List<Shot> shots = shots();
        for (Shot shot : shots) {
            TargetData defaults = TargetData.defaults(shot.name());
            TargetData target = new TargetData(shot.name(), defaults.width(), defaults.height(), shot.rotation(),
                    defaults.grayLevels(), shot.locale(), defaults.timezone(), null, null, defaults.refreshSeconds(),
                    shot.footer().enabled(), shot.footer().corner().id(), shot.footer().showBattery());
            RenderContext ctx = RenderService.context(target, shot.battery(), shot.charging(), CLOCK.toEpochMilli(),
                    Clock.fixed(CLOCK, ZoneOffset.UTC));
            byte[] png = GrayImages.toPng(renderer.renderPage(shot.widgets(), ctx, shot.footer()));
            Files.write(OUT.resolve(shot.file()), png);
        }
        Files.writeString(OUT.resolve("index.html"), index(shots), StandardCharsets.UTF_8);
        assertThat(OUT.resolve("index.html")).isRegularFile();
        System.out.println("Gallery: " + shots.size() + " images in " + OUT.toAbsolutePath().resolve("index.html"));
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        FooterSettings footer = FooterSettings.DEFAULT;
        String[][] sizes = {{"small", "3", "2"}, {"medium", "6", "3"}, {"large", "12", "6"}};
        Map<String, String> configs = new LinkedHashMap<>();
        configs.put(ClockWidget.ID, "{}");
        configs.put(BatteryWidget.ID, "{\"showLastSeen\":true}");
        configs.put(TextWidget.ID, "{\"text\":\"Einkaufen: Äpfel, Öl, Brötchen\",\"size\":\"large\"}");
        for (var widget : configs.entrySet()) {
            for (String[] size : sizes) {
                shots.add(new Shot("Core widgets alone", widget.getKey().substring(5) + "-" + size[0], "de-DE", 0,
                        footer, 64, false, List.of(w(widget.getKey(), 0, 0, Integer.parseInt(size[1]),
                                Integer.parseInt(size[2]), widget.getValue()))));
            }
        }

        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            shots.add(new Shot("Combined page", "combined-portrait-" + lang, locale, 0, footer, 71, false,
                    combined(14)));
            shots.add(new Shot("Combined page", "combined-landscape-" + lang, locale, 90, footer, 71, false,
                    landscape()));
        }
        shots.add(new Shot("Footer", "footer-off", "de-DE", 0, FooterSettings.OFF, 71, false, combined(14)));
        shots.add(new Shot("Footer", "footer-top-left-battery", "de-DE", 0,
                new FooterSettings(true, Corner.TOP_LEFT, true), 57, true, combined(14)));
        shots.add(new Shot("Footer", "footer-bottom-right-battery-en", "en-GB", 0,
                new FooterSettings(true, Corner.BOTTOM_RIGHT, true), 57, false, combined(14)));
        for (String locale : List.of("de-DE", "en-GB")) {
            shots.add(new Shot("Stale data", "stale-weather-" + locale.substring(0, 2), locale, 0, footer, 71, false,
                    List.of(w(ClockWidget.ID, 0, 0, 12, 4, "{}"),
                            w(DemoWidgets.Weather.ID, 0, 4, 12, 5, "{\"ageMinutes\":190}"))));
        }
        shots.add(new Shot("Battery", "battery-low", "de-DE", 0, new FooterSettings(true, Corner.BOTTOM_RIGHT, true),
                9, false, List.of(w(BatteryWidget.ID, 0, 0, 6, 3, "{\"showLastSeen\":true}"),
                        w(ClockWidget.ID, 0, 3, 12, 4, "{}"))));
        shots.add(new Shot("Battery", "battery-unknown", "en-GB", 0, footer, null, null,
                List.of(w(BatteryWidget.ID, 0, 0, 6, 3, "{}"))));
        for (String locale : List.of("de-DE", "en-GB")) {
            shots.add(new Shot("Error box", "error-box-" + locale.substring(0, 2), locale, 0, footer, 71, false,
                    List.of(w(ClockWidget.ID, 0, 0, 12, 4, "{}"), w(DemoWidgets.Broken.ID, 0, 4, 6, 4, "{}"),
                            w("nope.missing", 6, 4, 6, 4, "{}"))));
        }
        shots.add(new Shot("Text", "long-umlaut-text", "de-DE", 0, footer, 71, false,
                List.of(w(TextWidget.ID, 0, 0, 12, 10, "{\"text\":\"" + LONG_TEXT + "\",\"size\":\"large\"}"),
                        w(TextWidget.ID, 0, 10, 6, 4, "{\"text\":\"" + LONG_TEXT + "\",\"size\":\"small\","
                                + "\"border\":true}"))));
        return shots;
    }

    private static List<WidgetData> combined(int rows) {
        return List.of(
                w(ClockWidget.ID, 0, 0, 12, 4, "{\"align\":\"center\"}"),
                w(TextWidget.ID, 0, 4, 8, rows - 8, "{\"text\":\"Heute: Zahnarzt 16:30\\nMorgen: Müll rausbringen\","
                        + "\"size\":\"medium\",\"border\":true}"),
                w(BatteryWidget.ID, 8, 4, 4, 2, "{}"),
                w(TextWidget.ID, 0, rows - 4, 12, 4, "{\"text\":\"Schönes Wochenende!\",\"size\":\"xlarge\","
                        + "\"align\":\"center\",\"bold\":true}"));
    }

    /** Landscape: 12 columns x 9 rows. */
    private static List<WidgetData> landscape() {
        return List.of(
                w(ClockWidget.ID, 0, 0, 7, 4, "{}"),
                w(BatteryWidget.ID, 7, 0, 5, 2, "{}"),
                w(TextWidget.ID, 0, 4, 7, 5, "{\"text\":\"Heute: Zahnarzt 16:30\\nMorgen: Müll rausbringen\","
                        + "\"size\":\"medium\",\"border\":true}"),
                w(TextWidget.ID, 7, 2, 5, 7, "{\"text\":\"Schönes Wochenende!\",\"size\":\"xlarge\","
                        + "\"align\":\"center\",\"bold\":true}"));
    }

    private static WidgetData w(String type, int x, int y, int width, int height, String config) {
        return new WidgetData(type + "@" + x + "," + y, type, x, y, width, height, config);
    }

    private static ModuleRegistry registry() {
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), DemoWidgets.MODULE),
                List.of(new ClockWidget(), new TextWidget(), new BatteryWidget(), new DemoWidgets.Weather(),
                        new DemoWidgets.Broken()),
                location -> true);
        assertThat(result.problems()).isEmpty();
        return new ModuleRegistry(result.catalog());
    }

    private static String index(List<Shot> shots) {
        Map<String, List<Shot>> groups = shots.stream()
                .collect(Collectors.groupingBy(Shot::group, LinkedHashMap::new, Collectors.toList()));
        StringBuilder html = new StringBuilder("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><title>Inkboard gallery</title>
                <style>
                body{font-family:system-ui,sans-serif;margin:1.5rem;background:#eee}
                section{margin-bottom:2rem}
                .grid{display:flex;flex-wrap:wrap;gap:1rem}
                figure{margin:0;background:#fff;padding:.5rem;border:1px solid #ccc;width:280px}
                img{width:100%;border:1px solid #999;image-rendering:auto}
                figcaption{font-size:.8rem;line-height:1.35}
                </style></head><body>
                <h1>Inkboard gallery</h1>
                """);
        html.append("<p>Clock: ").append(CLOCK).append(" (Sat 06 Dec 2025 13:52 Europe/Berlin). Device 1072 × 1448, ")
                .append("16 gray levels. Rendered by the production renderer.</p>\n");
        for (var group : groups.entrySet()) {
            html.append("<section><h2>").append(escape(group.getKey())).append("</h2><div class=\"grid\">\n");
            for (Shot shot : group.getValue()) {
                String widgets = shot.widgets().stream()
                        .map(w -> w.type() + " " + w.w() + "×" + w.h() + " @" + w.x() + "," + w.y())
                        .collect(Collectors.joining("; "));
                String footer = shot.footer().enabled()
                        ? shot.footer().corner().id() + (shot.footer().showBattery() ? ", with battery" : "")
                        : "off";
                html.append("<figure><a href=\"").append(shot.file()).append("\"><img src=\"").append(shot.file())
                        .append("\" alt=\"").append(escape(shot.name())).append("\"></a><figcaption><b>")
                        .append(escape(shot.name())).append("</b><br>Layout/widgets: ").append(escape(widgets))
                        .append("<br>Orientation: ").append(shot.orientation())
                        .append("<br>Language: ").append(shot.locale())
                        .append("<br>Footer: ").append(escape(footer))
                        .append("<br>Battery: ").append(shot.battery() == null ? "unknown" : shot.battery() + " %"
                                + (Boolean.TRUE.equals(shot.charging()) ? " (charging)" : ""))
                        .append("<br>Clock: ").append(CLOCK).append("</figcaption></figure>\n");
            }
            html.append("</div></section>\n");
        }
        return html.append("</body></html>\n").toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
