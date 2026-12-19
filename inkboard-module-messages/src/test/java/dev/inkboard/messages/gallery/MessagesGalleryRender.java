package dev.inkboard.messages.gallery;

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
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.messages.MessagesModule;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.messages.widget.RefreshCounter;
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
 * Screenshot gallery of the messages widget: Kindle PNGs through the production renderer of the
 * core ({@link PageRenderer} + {@link GrayImages#toPng}, what the Kindle endpoint does) into
 * {@code inkboard-module-messages/target/gallery/}, with an {@code index.html}. Not part of the
 * normal build (the class name does not match the surefire patterns).
 *
 * <pre>mvn -q -Pgallery -pl inkboard-module-messages -am test</pre>
 */
class MessagesGalleryRender {

    /** Saturday, 6 December 2025, 13:52 in Berlin (the clock of the core gallery). */
    static final Instant CLOCK = Instant.parse("2025-12-06T12:52:00Z");

    private static final Path OUT = Path.of("target", "gallery");

    record Shot(String group, String name, String locale, int rotation, List<WidgetData> widgets, String caption) {
    }

    @Test
    void renderGallery() throws IOException {
        Files.createDirectories(OUT);
        List<Message> messages = List.of(
                DemoMessages.message("11111111-1111-1111-1111-111111111111", "Willkommen", DemoMessages.welcomeDe()),
                DemoMessages.message("22222222-2222-2222-2222-222222222222", "Welcome", DemoMessages.welcomeEn()),
                DemoMessages.message("33333333-3333-3333-3333-333333333333", "Geburtstag", DemoMessages.greeting(true)),
                DemoMessages.message("44444444-4444-4444-4444-444444444444", "Birthday", DemoMessages.greeting(false)),
                DemoMessages.message("55555555-5555-5555-5555-555555555555", "Wochenplan", DemoMessages.longText()),
                DemoMessages.message("66666666-6666-6666-6666-666666666666", "Symbole", DemoMessages.symbols()),
                DemoMessages.message("77777777-7777-7777-7777-777777777777", "Viel Erfolg", DemoMessages.goodLuck(true),
                        List.of(2L)),
                DemoMessages.message("88888888-8888-8888-8888-888888888888", "Good luck", DemoMessages.goodLuck(false),
                        List.of(1L, 2L)));
        MessageWidget widget = new MessageWidget(DemoMessages.service(messages), new RefreshCounter());
        ModuleCatalog.Result catalog = ModuleCatalog.build(List.of(new CoreModule(), new MessagesModule()),
                List.of(new ClockWidget(), widget), location -> true);
        assertThat(catalog.problems()).isEmpty();
        PageRenderer renderer = new PageRenderer(new ModuleRegistry(catalog.catalog()));

        List<Shot> shots = shots();
        for (Shot shot : shots) {
            TargetData defaults = TargetData.defaults(shot.name());
            TargetData target = new TargetData(shot.name(), defaults.width(), defaults.height(), shot.rotation(),
                    defaults.grayLevels(), shot.locale(), defaults.timezone(), null, null, defaults.refreshSeconds(),
                    true, FooterSettings.DEFAULT.corner().id(), false);
            RenderContext ctx = RenderService.context(target, 80, false, CLOCK.toEpochMilli(),
                    Clock.fixed(CLOCK, ZoneOffset.UTC), DemoMessages.persons());
            byte[] png = GrayImages.toPng(renderer.renderPage(shot.widgets(), ctx, FooterSettings.DEFAULT));
            Files.write(OUT.resolve(shot.name() + ".png"), png);
        }
        Files.writeString(OUT.resolve("index.html"), index(shots), StandardCharsets.UTF_8);
        System.out.println("Gallery: " + shots.size() + " images in " + OUT.toAbsolutePath().resolve("index.html"));
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        Map<String, int[]> sizes = new LinkedHashMap<>();
        sizes.put("small", new int[] {4, 2});
        sizes.put("medium", new int[] {6, 4});
        sizes.put("large", new int[] {12, 7});
        String[][] variants = {
            {"welcome-de", "de-DE", "11111111-1111-1111-1111-111111111111", "Welcome text with mixed styles (DE)"},
            {"welcome-en", "en-GB", "22222222-2222-2222-2222-222222222222", "Welcome text with mixed styles (EN)"},
            {"greeting-de", "de-DE", "33333333-3333-3333-3333-333333333333", "Centered greeting with ♥ (DE)"},
            {"greeting-en", "en-GB", "44444444-4444-4444-4444-444444444444", "Centered greeting with ♥ (EN)"},
            {"long-text", "de-DE", "55555555-5555-5555-5555-555555555555", "Long text, shrinks to fit"},
        };
        for (String[] variant : variants) {
            for (var size : sizes.entrySet()) {
                shots.add(new Shot(variant[3], variant[0] + "-" + size.getKey(), variant[1], 0,
                        List.of(message(0, 0, size.getValue()[0], size.getValue()[1], fixed(variant[2], "", false))),
                        "messages.message " + size.getValue()[0] + "×" + size.getValue()[1] + " (" + size.getKey() + ")"));
            }
        }
        shots.add(new Shot("Long text, shrinks to fit", "long-text-tiny-ellipsis", "de-DE", 0,
                List.of(message(0, 0, 3, 1, fixed("55555555-5555-5555-5555-555555555555", "", false))),
                "messages.message 3×1: below the minimum size the last line ends with …"));
        shots.add(new Shot("Symbols and glyph coverage", "symbols", "de-DE", 0,
                List.of(message(0, 0, 12, 4, fixed("66666666-6666-6666-6666-666666666666", "", true))),
                "Vector fallbacks for ♥ ★ ☀ …; 🎉 👍🏽 and Hebrew are drawn as the placeholder"));
        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            String greeting = lang.equals("de") ? "33333333-3333-3333-3333-333333333333"
                    : "44444444-4444-4444-4444-444444444444";
            String welcome = lang.equals("de") ? "11111111-1111-1111-1111-111111111111"
                    : "22222222-2222-2222-2222-222222222222";
            shots.add(new Shot("Page with clock and messages", "page-portrait-" + lang, locale, 0, List.of(
                    new WidgetData("clock", ClockWidget.ID, 0, 0, 12, 4, "{\"align\":\"center\"}"),
                    message(0, 4, 12, 7, fixed(welcome, "", true)),
                    message(0, 11, 12, 5, fixed(greeting, "", false))),
                    "core.clock 12×4, messages.message 12×7 with border, 12×5"));
            shots.add(new Shot("Page with clock and messages", "page-landscape-" + lang, locale, 90, List.of(
                    new WidgetData("clock", ClockWidget.ID, 0, 0, 5, 4, "{}"),
                    message(5, 0, 7, 9, fixed(welcome, "", true)),
                    message(0, 4, 5, 5, fixed(greeting, "", false))),
                    "landscape (90°): clock 5×4, message 7×9, greeting 5×5"));
        }
        shots.add(new Shot("Addressees", "addressee-wide-de", "de-DE", 0, List.of(
                new WidgetData("clock", ClockWidget.ID, 0, 0, 12, 4, "{\"align\":\"center\"}"),
                message(0, 4, 12, 3, fixed("77777777-7777-7777-7777-777777777777", "", false)),
                message(0, 7, 6, 6, fixed("88888888-8888-8888-8888-888888888888", "", true)),
                message(6, 7, 6, 6, "{\"mode\":\"fixed\",\"message\":\"88888888-8888-8888-8888-888888888888\","
                        + "\"showAddressee\":false,\"border\":true}"),
                message(0, 13, 4, 3, fixed("77777777-7777-7777-7777-777777777777", "", false)),
                message(4, 13, 8, 3, "{\"persons\":[\"1\"],\"includeEveryone\":false,\"vertical\":\"top\"}")),
                "Addressee markers: 12×3 for Ben (wide: marker column on the left), 6×6 for Anna and Ben (tall: "
                        + "marker row on top), the same with showAddressee off, 4×3 for Ben, 8×3 filtered on Anna "
                        + "(only the message addressed to her)"));
        shots.add(new Shot("Alignment override", "override-left", "de-DE", 0,
                List.of(message(0, 0, 12, 6, fixed("33333333-3333-3333-3333-333333333333", "left", true))),
                "Greeting with the widget's alignment override \"left\""));
        shots.add(new Shot("Nothing eligible", "fallback-text", "de-DE", 0,
                List.of(message(0, 0, 12, 4, "{\"mode\":\"fixed\",\"message\":\"\",\"empty\":\"fallback\","
                        + "\"fallbackText\":\"Heute keine Nachricht\",\"border\":true}")),
                "Fixed mode without a message, empty → fallback text"));
        return shots;
    }

    private static String fixed(String id, String align, boolean border) {
        return "{\"mode\":\"fixed\",\"message\":\"" + id + "\"" + (align.isEmpty() ? "" : ",\"align\":\"" + align + "\"")
                + (border ? ",\"border\":true" : "") + "}";
    }

    private static WidgetData message(int x, int y, int w, int h, String config) {
        return new WidgetData("m" + x + "-" + y, MessageWidget.ID, x, y, w, h, config);
    }

    private static String index(List<Shot> shots) {
        Map<String, List<Shot>> groups = shots.stream()
                .collect(Collectors.groupingBy(Shot::group, LinkedHashMap::new, Collectors.toList()));
        StringBuilder html = new StringBuilder("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><title>Inkboard gallery: messages</title>
                <style>
                body{font-family:system-ui,sans-serif;margin:1.5rem;background:#eee}
                section{margin-bottom:2rem}
                .grid{display:flex;flex-wrap:wrap;gap:1rem}
                figure{margin:0;background:#fff;padding:.5rem;border:1px solid #ccc;width:280px}
                img{width:100%;border:1px solid #999}
                figcaption{font-size:.8rem;line-height:1.35}
                </style></head><body>
                <h1>Inkboard gallery: messages module</h1>
                """);
        html.append("<p>Clock: ").append(CLOCK).append(" (Sat 06 Dec 2025 13:52 Europe/Berlin). Device 1072 × 1448, ")
                .append("16 gray levels. Rendered by the production renderer of the core.</p>\n");
        for (var group : groups.entrySet()) {
            html.append("<section><h2>").append(escape(group.getKey())).append("</h2><div class=\"grid\">\n");
            for (Shot shot : group.getValue()) {
                html.append("<figure><a href=\"").append(shot.name()).append(".png\"><img src=\"").append(shot.name())
                        .append(".png\" alt=\"").append(escape(shot.name())).append("\"></a><figcaption><b>")
                        .append(escape(shot.name())).append("</b><br>").append(escape(shot.caption()))
                        .append("<br>language ").append(shot.locale()).append(", ")
                        .append(shot.rotation() == 0 ? "portrait" : "landscape (" + shot.rotation() + "°)")
                        .append("</figcaption></figure>\n");
            }
            html.append("</div></section>\n");
        }
        return html.append("</body></html>\n").toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
