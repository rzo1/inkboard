package dev.inkboard.mealplan.gallery;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.mealplan.demo.MealPlanDemoData;
import dev.inkboard.mealplan.testsupport.InMemoryWidgetData;
import dev.inkboard.mealplan.testsupport.Renders;
import dev.inkboard.mealplan.widget.MealWeekWidget;
import dev.inkboard.spi.render.RenderContext;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Screenshot gallery of the meal plan widget: Kindle PNGs of the demo data set
 * ({@link MealPlanDemoData}, clock Wednesday 2026-12-09 17:30 Europe/Berlin) through the production
 * renderer (the core's {@link PageRenderer} + {@link GrayImages#toPng}, as the Kindle endpoint), into
 * {@code inkboard-module-mealplan/target/gallery/} with an {@code index.html}. Not part of the normal
 * build (the class name does not match the surefire patterns):
 *
 * <pre>mvn -q -Pgallery -pl inkboard-module-mealplan -am test</pre>
 */
class MealPlanGalleryRender {

    private static final Path OUT = Path.of("target", "gallery");
    private static final String MEAL = MealWeekWidget.ID;

    /** One picture; {@code data} may change the demo data (empty plan, failing database). */
    record Shot(String group, String name, String locale, int rotation, List<WidgetData> widgets,
            Consumer<InMemoryWidgetData> data) {

        String file() {
            return name + ".png";
        }

        String orientation() {
            return rotation == 90 || rotation == 270 ? "landscape (" + rotation + "°)" : "portrait";
        }
    }

    @Test
    void renderGallery() throws IOException {
        Files.createDirectories(OUT);
        List<Shot> shots = shots();
        for (Shot shot : shots) {
            InMemoryWidgetData data = new InMemoryWidgetData(MealPlanDemoData.slots(), MealPlanDemoData.entries());
            shot.data().accept(data);
            PageRenderer renderer = Renders.renderer(new MealWeekWidget(data));
            TargetData target = Renders.target(shot.locale(), shot.rotation());
            RenderContext ctx = Renders.context(target, MealPlanDemoData.NOW);
            byte[] png = GrayImages.toPng(renderer.renderPage(shot.widgets(), ctx, FooterSettings.DEFAULT, true));
            Files.write(OUT.resolve(shot.file()), png);
        }
        Files.writeString(OUT.resolve("index.html"), index(shots), StandardCharsets.UTF_8);
        assertThat(OUT.resolve("index.html")).isRegularFile();
        System.out.println("Meal plan gallery: " + shots.size() + " images in " + OUT.toAbsolutePath().resolve("index.html"));
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        Consumer<InMemoryWidgetData> demo = data -> { };
        String[][] sizes = {{"small", "4", "5"}, {"medium", "6", "7"}, {"large", "12", "8"}, {"full-page", "12", "16"}};
        for (String[] size : sizes) {
            shots.add(new Shot("Widget alone (current week)", "mealplan-" + size[0], "de-DE", 0,
                    List.of(w(MEAL, 0, 0, Integer.parseInt(size[1]), Integer.parseInt(size[2]), "{}")), demo));
        }
        shots.add(new Shot("Widget alone (current week)", "mealplan-large-en", "en-GB", 0,
                List.of(w(MEAL, 0, 0, 12, 8, "{}")), demo));

        shots.add(new Shot("Options", "mealplan-next-7-days", "de-DE", 0,
                List.of(w(MEAL, 0, 0, 12, 8, "{\"range\":\"next-7-days\"}")), demo));
        shots.add(new Shot("Options", "mealplan-hide-empty-days", "de-DE", 0,
                List.of(w(MEAL, 0, 0, 12, 8, "{\"hideEmptyDays\":true}")), demo));
        shots.add(new Shot("Options", "mealplan-dinner-only", "de-DE", 0,
                List.of(w(MEAL, 0, 0, 6, 6, "{\"slots\":[\"dinner\"],\"hideEmptyDays\":true}")), demo));
        shots.add(new Shot("Options", "mealplan-list-style", "de-DE", 0,
                List.of(w(MEAL, 0, 0, 6, 10, "{\"style\":\"list\"}")), demo));
        shots.add(new Shot("Options", "mealplan-no-highlight-no-title-unlimited", "de-DE", 0,
                List.of(w(MEAL, 0, 0, 12, 8, "{\"highlightToday\":false,\"showTitle\":false,\"maxTextLength\":0}")),
                demo));

        shots.add(new Shot("Pages", "evening-page-portrait-de", "de-DE", 0, List.of(
                w(ClockWidget.ID, 0, 0, 12, 3, "{\"align\":\"center\"}"),
                w(MEAL, 0, 3, 12, 13, "{\"slots\":[\"lunch\",\"dinner\"]}")), demo));
        shots.add(new Shot("Pages", "evening-page-landscape-en", "en-GB", 90, List.of(
                w(ClockWidget.ID, 0, 0, 4, 3, "{}"),
                w(MEAL, 4, 0, 8, 9, "{}")), demo));

        shots.add(new Shot("Edge cases", "mealplan-empty-plan", "de-DE", 0,
                List.of(w(MEAL, 0, 0, 12, 6, "{}")),
                data -> data.entries.all().forEach(e -> data.entries.delete(e.date(), e.slotId()))));
        shots.add(new Shot("Edge cases", "mealplan-database-error", "de-DE", 0,
                List.of(w(MEAL, 0, 0, 12, 6, "{}")),
                data -> data.failure = new IllegalStateException("database not available")));
        return shots;
    }

    private static WidgetData w(String type, int x, int y, int width, int height, String config) {
        return Renders.widget(type, x, y, width, height, config);
    }

    private static String index(List<Shot> shots) {
        Map<String, List<Shot>> groups = shots.stream()
                .collect(Collectors.groupingBy(Shot::group, LinkedHashMap::new, Collectors.toList()));
        StringBuilder html = new StringBuilder("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><title>Inkboard gallery: meal plan</title>
                <style>
                body{font-family:system-ui,sans-serif;margin:1.5rem;background:#eee}
                section{margin-bottom:2rem}
                .grid{display:flex;flex-wrap:wrap;gap:1rem}
                figure{margin:0;background:#fff;padding:.5rem;border:1px solid #ccc;width:280px}
                img{width:100%;border:1px solid #999}
                figcaption{font-size:.8rem;line-height:1.35}
                </style></head><body>
                <h1>Inkboard gallery: meal plan</h1>
                """);
        html.append("<p>Clock: ").append(MealPlanDemoData.NOW)
                .append(" (Wed 09 Dec 2026 17:30 Europe/Berlin, ISO week 2026-W50). Device 1072 × 1448, 16 gray levels, ")
                .append("footer bottom right. Demo data: <code>MealPlanDemoData</code> (empty Saturday, Thursday without ")
                .append("breakfast, a very long Friday lunch). Rendered by the production renderer.</p>\n");
        for (var group : groups.entrySet()) {
            html.append("<section><h2>").append(escape(group.getKey())).append("</h2><div class=\"grid\">\n");
            for (Shot shot : group.getValue()) {
                String widgets = shot.widgets().stream()
                        .map(w -> w.type() + " " + w.w() + "×" + w.h() + " @" + w.x() + "," + w.y() + " " + w.config())
                        .collect(Collectors.joining("; "));
                html.append("<figure><a href=\"").append(shot.file()).append("\"><img src=\"").append(shot.file())
                        .append("\" alt=\"").append(escape(shot.name())).append("\"></a><figcaption><b>")
                        .append(escape(shot.name())).append("</b><br>Layout/widgets: ").append(escape(widgets))
                        .append("<br>Orientation: ").append(shot.orientation())
                        .append("<br>Language: ").append(shot.locale())
                        .append("<br>Clock: ").append(MealPlanDemoData.NOW).append("</figcaption></figure>\n");
            }
            html.append("</div></section>\n");
        }
        return html.append("</body></html>\n").toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
