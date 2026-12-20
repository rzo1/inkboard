package dev.inkboard.app.gallery;

import dev.inkboard.app.gallery.FinalShots.Shot;
import dev.inkboard.calendar.CalendarModule;
import dev.inkboard.core.CoreModule;
import dev.inkboard.core.module.ModuleCatalog;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.GrayImages;
import dev.inkboard.core.render.PageRenderer;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.mealplan.MealPlanModule;
import dev.inkboard.messages.MessagesModule;
import dev.inkboard.photo.PhotoModule;
import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.todo.TodoModule;
import dev.inkboard.transit.TransitModule;
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.wifi.WifiModule;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;

/**
 * The final screenshot gallery (M9): renders every {@link FinalShots} picture of the {@link FinalDemo} data set
 * exactly as the Kindle endpoint does ({@link PageRenderer#renderPage} + {@link GrayImages#toPng}, the body of
 * {@link RenderService#pagePng}), checks every PNG (device size, 8-bit grayscale, at most 16 gray values of the
 * target's palette, rotation) and writes the {@code index.html} overview.
 *
 * <p>Writing: {@link FinalGalleryRender} ({@code scripts/gallery.sh}). Checking only: {@link FinalGalleryTest}
 * (normal build).
 */
final class FinalGallery {

    static final int WIDTH = TargetData.DEFAULT_WIDTH;
    static final int HEIGHT = TargetData.DEFAULT_HEIGHT;
    static final int GRAY_LEVELS = TargetData.DEFAULT_GRAY_LEVELS;

    /** The admin UI screens {@code scripts/gallery-pwa.mjs} takes, in index order: [file part, caption]. */
    static final List<String[]> PWA_SCREENS = List.of(
            new String[] {"login", "Login"},
            new String[] {"start", "Start (today: devices, meals, to-dos)"},
            new String[] {"meals", "Meal plan (week view)"},
            new String[] {"todos", "To-dos (per-person lists)"},
            new String[] {"devices", "Devices (status, battery, last seen)"},
            new String[] {"device", "Device detail (state, pages and schedule, preview)"},
            new String[] {"editor", "Layout editor (morning page, live preview)"},
            new String[] {"playlist", "Layout editor: schedule (time windows and weekdays)"},
            new String[] {"more", "More (all sections)"},
            new String[] {"calendar", "Calendars"},
            new String[] {"weather", "Weather (stations, warnings)"},
            new String[] {"transit", "Transit (commutes)"},
            new String[] {"messages", "Messages (list)"},
            new String[] {"photos", "Photos (upload and list)"},
            new String[] {"settings", "Settings"},
            new String[] {"sources", "Settings: data sources (last fetch, errors)"});
    /** Light and dark: [file suffix, caption]. */
    static final List<String[]> PWA_SCHEMES = List.of(new String[] {"", "light"}, new String[] {"-dark", "dark"});
    static final List<String[]> PWA_VIEWPORTS = List.of(
            new String[] {"pixel-6a", "Pixel 6a (Chrome), 412 × 915 CSS px"},
            new String[] {"iphone-17-pro-max", "iPhone 17 Pro Max (Safari), 440 × 956 CSS px"});

    /** A rendered picture. */
    record Rendered(Shot shot, byte[] png, BufferedImage logical) {
    }

    private FinalGallery() {
    }

    /** Renders a picture like the Kindle endpoint: device orientation, quantized, 8-bit grayscale PNG. */
    static Rendered render(Shot shot) {
        PageRenderer renderer = new PageRenderer(registry(shot));
        TargetData target = target(shot);
        RenderContext ctx = RenderService.context("final-gallery", target, shot.battery(), shot.charging(),
                shot.clock().minus(Duration.ofMinutes(5)).toEpochMilli(), Clock.fixed(shot.clock(), ZoneOffset.UTC),
                FinalDemo.persons());
        byte[] png = GrayImages.toPng(renderer.renderPage(shot.widgets(), ctx, target.footer()));
        BufferedImage logical = renderer.renderPage(shot.widgets(), ctx, target.footer(), false);
        return new Rendered(shot, png, logical);
    }

    static TargetData target(Shot shot) {
        boolean located = shot.data().located();
        return new TargetData("Küche", WIDTH, HEIGHT, shot.rotation(), GRAY_LEVELS, shot.locale(),
                FinalDemo.ZONE.getId(), located ? FinalDemo.LATITUDE : null, located ? FinalDemo.LONGITUDE : null,
                TargetData.DEFAULT_REFRESH_SECONDS, shot.footer().enabled(), shot.footer().corner().id(),
                shot.footer().showBattery());
    }

    private static ModuleRegistry registry(Shot shot) {
        ModuleCatalog.Result result = ModuleCatalog.build(List.of(new CoreModule(), new CalendarModule(),
                new WeatherModule(), new MealPlanModule(), new TodoModule(), new TransitModule(), new MessagesModule(),
                new WifiModule(), new dev.inkboard.waste.WasteModule(), new PhotoModule()),
                FinalDemo.widgets(shot.data(), shot.clock()), location -> true);
        if (!result.problems().isEmpty()) {
            throw new IllegalStateException("module catalog: " + result.problems());
        }
        return new ModuleRegistry(result.catalog());
    }

    /**
     * The automatic checks of a Kindle PNG: the device's size (1072 × 1448 in every orientation), an 8-bit
     * grayscale PNG (color type 0), at most 16 distinct gray values and only values of the 16-level palette,
     * more than one value (not blank), and the rotation: the PNG is the logical page turned by the target's
     * rotation, and the logical page is landscape exactly for 90/270 degrees.
     *
     * @return the problems, empty if the picture passes
     */
    static List<String> check(Rendered rendered) {
        Shot shot = rendered.shot();
        List<String> problems = new ArrayList<>();
        byte[] png = rendered.png();
        // IHDR: bit depth at byte 24, color type at byte 25
        if (png.length < 26 || png[24] != 8 || png[25] != 0) {
            problems.add(shot.name() + ": not an 8-bit grayscale PNG");
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(png));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (image == null) {
            problems.add(shot.name() + ": PNG cannot be decoded");
            return problems;
        }
        if (image.getWidth() != WIDTH || image.getHeight() != HEIGHT) {
            problems.add(shot.name() + ": size " + image.getWidth() + "×" + image.getHeight() + ", expected "
                    + WIDTH + "×" + HEIGHT);
        }
        if (image.getType() != BufferedImage.TYPE_BYTE_GRAY) {
            problems.add(shot.name() + ": decoded image type " + image.getType() + " is not 8-bit gray");
            return problems;
        }
        byte[] pixels = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
        TreeSet<Integer> values = new TreeSet<>();
        for (byte pixel : pixels) {
            values.add(pixel & 0xff);
        }
        GrayPalette palette = new GrayPalette(GRAY_LEVELS);
        List<Integer> allowed = new ArrayList<>();
        for (int i = 0; i < GRAY_LEVELS; i++) {
            allowed.add(palette.value(i));
        }
        if (values.size() > GRAY_LEVELS) {
            problems.add(shot.name() + ": " + values.size() + " distinct gray values");
        }
        if (!allowed.containsAll(values)) {
            problems.add(shot.name() + ": gray values outside the 16-level palette: " + values);
        }
        if (values.size() < 2) {
            problems.add(shot.name() + ": blank image");
        }
        BufferedImage logical = rendered.logical();
        boolean landscape = logical.getWidth() > logical.getHeight();
        if (landscape != shot.landscape()) {
            problems.add(shot.name() + ": logical page is " + logical.getWidth() + "×" + logical.getHeight()
                    + " for rotation " + shot.rotation());
        }
        byte[] turned = ((DataBufferByte) GrayImages.rotate(logical, shot.rotation()).getRaster().getDataBuffer())
                .getData();
        if (!Arrays.equals(turned, pixels)) {
            problems.add(shot.name() + ": the PNG is not the logical page turned by " + shot.rotation() + "°");
        }
        return problems;
    }

    /** The gray values of a PNG (index caption). */
    static int grayCount(byte[] png) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            byte[] pixels = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
            boolean[] seen = new boolean[256];
            int count = 0;
            for (byte pixel : pixels) {
                if (!seen[pixel & 0xff]) {
                    seen[pixel & 0xff] = true;
                    count++;
                }
            }
            return count;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ index.html

    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("EEE dd MMM yyyy HH:mm", Locale.ENGLISH);

    static String clockText(java.time.Instant clock) {
        return LOCAL.format(clock.atZone(FinalDemo.ZONE)) + " Europe/Berlin";
    }

    /**
     * The overview: Kindle pictures by section and group, captioned with layout, widgets, orientation, language,
     * clock and data; then the PWA screenshots (a fixed list, so the index does not depend on whether they were
     * taken already).
     *
     * @param grays number of distinct gray values per file name
     * @param pwaDir directory of the PWA screenshots, to mark missing ones
     */
    static String index(List<Shot> shots, Map<String, Integer> grays, Path pwaDir) {
        StringBuilder html = new StringBuilder("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Inkboard: final screenshot gallery</title>
                <style>
                body{font-family:system-ui,sans-serif;margin:1.5rem;background:#eee;color:#111}
                h2{margin-top:2.5rem;border-bottom:2px solid #999}
                h3{margin:1.5rem 0 .5rem}
                nav a{margin-right:1rem}
                .grid{display:flex;flex-wrap:wrap;gap:1rem;align-items:flex-start}
                figure{margin:0;background:#fff;padding:.5rem;border:1px solid #ccc;width:300px}
                figure.wide{width:405px}
                figure.phone{width:220px}
                img{width:100%;border:1px solid #999}
                figcaption{font-size:.78rem;line-height:1.35}
                figcaption code{font-size:.72rem;word-break:break-word}
                .missing{padding:2rem .5rem;text-align:center;color:#777;border:1px dashed #999}
                </style></head><body>
                <h1>Inkboard: final screenshot gallery (M9)</h1>
                """);
        html.append("<p>Kindle PNGs rendered by the production renderer of the Kindle endpoint from one fixed demo ")
                .append("data set: household Anna (AN, dark badge) and Ben (BE, lighter badge); calendars with weekly ")
                .append("series, EXDATE and all-day events; DWD MOSMIX_L of station Q246 Neckarwestheim (run ")
                .append("2026-12-06 09 UTC; its values for the demo day, presented as a run issued 3 h and fetched ")
                .append("20 min before the clock); meal plan 2026-W49–W51; ")
                .append("MEX12/MEX18 from Lauffen (Neckar) to Heilbronn (Anna) and Stuttgart (Ben) plus bus 664 ")
                .append("(household); to-dos; messages. Clocks on Wednesday 9 December 2026 (Europe/Berlin). Device ")
                .append("Kindle Paperwhite 3: 1072 × 1448, 16 gray levels; battery 71 % unless a picture says ")
                .append("otherwise. Every PNG is checked automatically: size 1072 × 1448, 8-bit grayscale, at most ")
                .append("16 gray values of the palette, rotation.</p>\n")
                .append("<p>Regenerate: <code>scripts/gallery.sh</code> (Kindle PNGs and this page), ")
                .append("<code>scripts/gallery.sh --pwa</code> (also the web app screens, needs Docker, Node and ")
                .append("Chrome).</p>\n<nav>");
        Map<String, Map<String, List<Shot>>> sections = new LinkedHashMap<>();
        for (Shot shot : shots) {
            sections.computeIfAbsent(shot.section(), s -> new LinkedHashMap<>())
                    .computeIfAbsent(shot.group(), g -> new ArrayList<>()).add(shot);
        }
        for (String section : sections.keySet()) {
            html.append("<a href=\"#").append(anchor(section)).append("\">").append(escape(section)).append(" (")
                    .append(sections.get(section).values().stream().mapToInt(List::size).sum()).append(")</a>");
        }
        html.append("<a href=\"#pwa\">Web app (").append(PWA_SCREENS.size() * PWA_VIEWPORTS.size() * 2 * PWA_SCHEMES.size())
                .append(")</a></nav>\n");
        for (var section : sections.entrySet()) {
            html.append("<h2 id=\"").append(anchor(section.getKey())).append("\">").append(escape(section.getKey()))
                    .append("</h2>\n");
            for (var group : section.getValue().entrySet()) {
                html.append("<h3>").append(escape(group.getKey())).append("</h3><div class=\"grid\">\n");
                for (Shot shot : group.getValue()) {
                    figure(html, shot, grays.getOrDefault(shot.file(), 0));
                }
                html.append("</div>\n");
            }
        }
        pwa(html, pwaDir);
        return html.append("</body></html>\n").toString();
    }

    private static void figure(StringBuilder html, Shot shot, int grays) {
        String src = "kindle/" + shot.file();
        String widgets = shot.widgets().stream().map(FinalGallery::widget).collect(Collectors.joining("; "));
        String footer = shot.footer().enabled()
                ? "on, " + shot.footer().corner().id() + (shot.footer().showBattery() ? ", with battery" : "")
                : "off";
        // landscape pages are shown upright (the logical page); the link and the check are the device PNG
        String shown = shot.landscape() ? "kindle/upright/" + shot.file() : src;
        html.append("<figure").append(shot.landscape() ? " class=\"wide\"" : "").append("><a href=\"").append(src)
                .append("\"><img loading=\"lazy\" src=\"").append(shown).append("\" alt=\"")
                .append(escape(shot.name())).append("\"></a><figcaption><b>")
                .append(escape(shot.name())).append("</b>")
                .append(shot.landscape() ? " (shown upright; the image links to the device PNG, turned "
                        + shot.rotation() + "°)" : "")
                .append("<br>").append(escape(shot.caption()))
                .append("<br><b>Layout:</b> ").append(escape(shot.layout()))
                .append("<br><b>Widgets:</b> <code>").append(escape(widgets)).append("</code>")
                .append("<br><b>Orientation:</b> ").append(shot.orientation())
                .append("<br><b>Language:</b> ").append(shot.locale())
                .append("<br><b>Clock:</b> ").append(clockText(shot.clock()))
                .append("<br><b>Data:</b> ").append(escape(shot.data().caption()))
                .append("<br><b>Device:</b> battery ").append(shot.battery()).append(" %")
                .append(shot.charging() ? " (charging)" : "").append(", footer ").append(footer)
                .append("<br><b>Check:</b> 1072 × 1448, ").append(grays).append(" gray values")
                .append("</figcaption></figure>\n");
    }

    private static String widget(WidgetData w) {
        return w.type() + " " + w.w() + "×" + w.h() + " @" + w.x() + "," + w.y()
                + ("{}".equals(w.config()) ? "" : " " + w.config());
    }

    private static void pwa(StringBuilder html, Path pwaDir) {
        html.append("<h2 id=\"pwa\">Web app</h2>\n<p>Headless Chrome over plain HTTP (insecure context, like ")
                .append("<code>http://truenas:8080</code>) against <code>scripts/run-local.sh</code> seeded with the ")
                .append("demo household by <code>scripts/gallery-pwa.mjs</code>. Phone viewports with their safe ")
                .append("areas; the files have half the device resolution and are cut at 2400 CSS px. ICS calendars and ")
                .append("EFA departures come from local stubs (hence \"Daten: 127.0.0.1\"), weather from DWD. The ")
                .append("server runs on the real clock, so dates in these screens are those of the day they were ")
                .append("taken.</p>\n");
        for (String[] screen : PWA_SCREENS) {
            html.append("<h3>").append(escape(screen[1])).append("</h3><div class=\"grid\">\n");
            for (String lang : List.of("de", "en")) {
                for (String[] scheme : PWA_SCHEMES) {
                    for (String[] viewport : PWA_VIEWPORTS) {
                        pwaFigure(html, pwaDir, screen[0], viewport, lang, scheme);
                    }
                }
            }
            html.append("</div>\n");
        }
    }

    private static void pwaFigure(StringBuilder html, Path pwaDir, String screen, String[] viewport, String lang,
            String[] scheme) {
        String file = viewport[0] + "-" + screen + "-" + lang + scheme[0] + ".png";
        html.append("<figure class=\"phone\">");
        if (Files.isRegularFile(pwaDir.resolve(file))) {
            html.append("<a href=\"pwa/").append(file).append("\"><img loading=\"lazy\" src=\"pwa/")
                    .append(file).append("\" alt=\"").append(file).append("\"></a>");
        } else {
            html.append("<div class=\"missing\">not generated yet<br><code>scripts/gallery.sh --pwa")
                    .append("</code></div>");
        }
        html.append("<figcaption><b>").append(escape(screen)).append("</b><br>")
                .append(escape(viewport[1])).append("<br>Language: ").append(lang)
                .append(", ").append(scheme[1]).append("</figcaption></figure>\n");
    }

    private static String anchor(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static void writeIndex(Path dir, List<Shot> shots, Map<String, Integer> grays) throws IOException {
        Files.writeString(dir.resolve("index.html"), index(shots, grays, dir.resolve("pwa")), StandardCharsets.UTF_8);
    }
}
