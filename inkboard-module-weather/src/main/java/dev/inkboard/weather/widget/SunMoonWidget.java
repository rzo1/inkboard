package dev.inkboard.weather.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.weather.icon.SunMoonIcons;
import dev.inkboard.weather.sun.LunarPosition;
import dev.inkboard.weather.sun.SolarPosition;
import dev.inkboard.weather.sun.SunMoonDay;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * "Sonne &amp; Mond" / "Sun &amp; moon": sunrise, sunset, day length and its change since yesterday, optionally
 * civil twilight and solar noon; the moon's phase with a drawn phase icon, illuminated fraction, the next full
 * and new moon and optionally today's moonrise/moonset. Computed offline from the target's location and time zone
 * ({@link SunMoonDay}): no network, no data source, so nothing is reported for the footer's stale marker.
 *
 * <p>Layout {@code auto} puts the sun and the moon side by side when the widget is at least as wide as it is
 * tall (and each half keeps room for a line of text), else one above the other. Style {@code large} adds headings
 * and gives every value its own line. When the widget is small, optional lines (headings, solar noon, moonrise,
 * twilight, the later of the next full/new moon) are left out before the text gets smaller than readable.
 */
@ApplicationScoped
public class SunMoonWidget implements WidgetType {

    public static final String ID = "weather.sunmoon";

    /** Smallest text the widget draws, in pixels. */
    private static final float MIN_TEXT = 8f;
    /** Narrowest half (reference pixels) for which the automatic layout puts the sun and the moon side by side. */
    private static final int MIN_ROW_PANEL = 240;
    /** Below this size (reference pixels) optional lines are left out to make room. */
    private static final float READABLE_TEXT = 18f;

    public SunMoonWidget() {
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return WeatherMessages.text("widget.sunmoon.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .bool("showSun", WeatherMessages.text("config.sunmoon.showSun"), true)
                .bool("showMoon", WeatherMessages.text("config.sunmoon.showMoon"), true)
                .bool("showDayLengthChange", WeatherMessages.text("config.sunmoon.showDayLengthChange"), true)
                .bool("showTwilight", WeatherMessages.text("config.sunmoon.showTwilight"), false)
                .bool("showSolarNoon", WeatherMessages.text("config.sunmoon.showSolarNoon"), false)
                .bool("showMoonTimes", WeatherMessages.text("config.sunmoon.showMoonTimes"), false)
                .select("layout", WeatherMessages.text("config.sunmoon.layout"), "auto", List.of(
                        new ConfigOption("auto", WeatherMessages.text("config.sunmoon.layout.auto")),
                        new ConfigOption("row", WeatherMessages.text("config.sunmoon.layout.row")),
                        new ConfigOption("stacked", WeatherMessages.text("config.sunmoon.layout.stacked"))))
                .select("style", WeatherMessages.text("config.sunmoon.style"), "compact", List.of(
                        new ConfigOption("compact", WeatherMessages.text("config.sunmoon.style.compact")),
                        new ConfigOption("large", WeatherMessages.text("config.sunmoon.style.large"))))
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(6, 3);
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        Locale locale = ctx.locale();
        boolean showSun = config.getBoolean("showSun");
        boolean showMoon = config.getBoolean("showMoon");
        if (!ctx.target().hasLocation()) {
            NoticeBox.paint(g, bounds, ctx, NoticeBox.Kind.INFO,
                    WeatherMessages.get(locale, "notice.sunmoon.noLocation.title"),
                    WeatherMessages.get(locale, "notice.sunmoon.noLocation.text"));
            return;
        }
        if (!showSun && !showMoon) {
            NoticeBox.paint(g, bounds, ctx, NoticeBox.Kind.INFO,
                    WeatherMessages.get(locale, "notice.sunmoon.nothing.title"),
                    WeatherMessages.get(locale, "notice.sunmoon.nothing.text"));
            return;
        }
        double latitude = ctx.target().latitude();
        SunMoonDay day = SunMoonDay.compute(ctx.clock().instant(), ctx.zone(), latitude, ctx.target().longitude());
        boolean large = "large".equals(config.getString("style"));

        int pad = Math.max(1, ctx.px(6));
        Rectangle inner = new Rectangle(bounds.x + pad, bounds.y + pad, Math.max(1, bounds.width - 2 * pad),
                Math.max(1, bounds.height - 2 * pad));
        if (showSun && showMoon) {
            int gap = Math.max(2, ctx.px(16));
            boolean row = switch (config.getString("layout")) {
                case "row" -> true;
                case "stacked" -> false;
                // side by side when wide, unless the halves get too narrow for a line of text (3 x 2 cells)
                default -> inner.width >= inner.height && (inner.width - gap) / 2 >= ctx.px(MIN_ROW_PANEL);
            };
            int line = Math.max(1, ctx.px(2));
            Rectangle first;
            Rectangle second;
            g.setColor(ctx.palette().medium());
            if (row) {
                int w = (inner.width - gap) / 2;
                first = new Rectangle(inner.x, inner.y, w, inner.height);
                second = new Rectangle(inner.x + w + gap, inner.y, inner.width - w - gap, inner.height);
                g.fillRect(inner.x + w + (gap - line) / 2, inner.y, line, inner.height);
            } else {
                int h = (inner.height - gap) / 2;
                first = new Rectangle(inner.x, inner.y, inner.width, h);
                second = new Rectangle(inner.x, inner.y + h + gap, inner.width, inner.height - h - gap);
                g.fillRect(inner.x, inner.y + h + (gap - line) / 2, inner.width, line);
            }
            paintSun(g, first, config, ctx, day, large);
            paintMoon(g, second, config, ctx, day, large, latitude < 0);
        } else if (showSun) {
            paintSun(g, inner, config, ctx, day, large);
        } else {
            paintMoon(g, inner, config, ctx, day, large, latitude < 0);
        }
    }

    // ------------------------------------------------------------------ sun

    private void paintSun(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, SunMoonDay day,
            boolean large) {
        paintLines(g, area, sunLines(config, ctx, day, large), ctx, large ? ctx.px(40) : ctx.px(30));
    }

    /** The sun's lines: rise/set (or the polar text), day length and change, twilight, solar noon. */
    static List<Line> sunLines(JsonObject config, RenderContext ctx, SunMoonDay day, boolean large) {
        Locale locale = ctx.locale();
        SolarPosition.SunDay sun = day.sun();
        Color black = ctx.palette().black();
        Color dark = ctx.palette().dark();
        List<Line> lines = new ArrayList<>();
        if (large) {
            lines.add(Line.text(WeatherMessages.get(locale, "sunmoon.sun"), true, 0.9f, dark).droppable(4));
        }
        if (sun.polar()) {
            lines.add(Line.text(WeatherMessages.get(locale, sun.polarDay() ? "sunmoon.polarDay" : "sunmoon.polarNight"),
                    true, large ? 1.4f : 1.2f, black));
        } else {
            List<Seg> times = new ArrayList<>();
            times.add(Seg.icon(Icon.SUNRISE));
            times.add(Seg.text(sun.sunrise().map(t -> timeOn(sun, t)).orElse("–")));
            times.add(Seg.gap());
            times.add(Seg.icon(Icon.SUNSET));
            times.add(Seg.text(sun.sunset().map(t -> timeOn(sun, t)).orElse("–")));
            lines.add(new Line(times, true, large ? 2f : 1.6f, black));
            if (sun.oneEventOnly() && sun.polarDay()) {
                // edge of the midnight sun: say why one of the two times is missing
                lines.add(Line.text(WeatherMessages.get(locale,
                        sun.sunset().isEmpty() ? "sunmoon.noSunset" : "sunmoon.noSunrise"), false, 1f, dark));
            }
        }
        Optional<String> change = config.getBoolean("showDayLengthChange")
                ? day.dayLengthChange().map(SunMoonFormat::change) : Optional.empty();
        Optional<String> length = sun.dayLength().map(SunMoonFormat::duration);
        if (length.isPresent()) {
            String text = WeatherMessages.get(locale, "sunmoon.dayLength", length.get());
            if (large) {
                lines.add(Line.text(text, false, 1f, black));
                change.ifPresent(c -> lines.add(Line.text(
                        WeatherMessages.get(locale, "sunmoon.dayLengthChange", c), false, 1f, dark).droppable(1)));
            } else {
                lines.add(Line.text(change.map(c -> text + " (" + c + ")").orElse(text), false, 1f, black));
            }
        }
        if (config.getBoolean("showTwilight") && (sun.dawn().isPresent() || sun.dusk().isPresent())) {
            lines.add(Line.text(WeatherMessages.get(locale, "sunmoon.twilight",
                    sun.dawn().map(SunMoonFormat::time).orElse("–"), sun.dusk().map(SunMoonFormat::time).orElse("–")),
                    false, 1f, dark).droppable(2));
        }
        if (config.getBoolean("showSolarNoon")) {
            lines.add(Line.text(WeatherMessages.get(locale, "sunmoon.solarNoon", SunMoonFormat.time(sun.noon())),
                    false, 1f, dark).droppable(3));
        }
        return lines;
    }

    /** The time, with {@code "(+1)"}/{@code "(-1)"} if it falls on the next/previous local date (polar edge). */
    static String timeOn(SolarPosition.SunDay sun, ZonedDateTime time) {
        String text = SunMoonFormat.time(time);
        int days = time.plusSeconds(30).toLocalDate().compareTo(sun.date());
        return days == 0 ? text : text + (days > 0 ? " (+1)" : " (-1)");
    }

    // ------------------------------------------------------------------ moon

    private void paintMoon(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, SunMoonDay day,
            boolean large, boolean southern) {
        int iconSize = (int) Math.min(area.height, area.width * (large ? 0.38 : 0.32));
        int gap = Math.max(2, ctx.px(12));
        if (iconSize >= 8) {
            SunMoonIcons.paintMoon(g, new Rectangle(area.x, area.y + (area.height - iconSize) / 2, iconSize, iconSize),
                    day.illuminated(), day.waxing(), southern, ctx.palette());
        } else {
            iconSize = 0;
            gap = 0;
        }
        Rectangle text = new Rectangle(area.x + iconSize + gap, area.y, Math.max(1, area.width - iconSize - gap),
                area.height);
        paintLines(g, text, moonLines(config, ctx, day, large), ctx, large ? ctx.px(40) : ctx.px(30));
    }

    /** The moon's lines: phase name, illuminated fraction, next full and new moon, moonrise/moonset. */
    static List<Line> moonLines(JsonObject config, RenderContext ctx, SunMoonDay day, boolean large) {
        Locale locale = ctx.locale();
        Color black = ctx.palette().black();
        Color dark = ctx.palette().dark();
        List<Line> lines = new ArrayList<>();
        if (large) {
            lines.add(Line.text(WeatherMessages.get(locale, "sunmoon.moon"), true, 0.9f, dark).droppable(4));
        }
        lines.add(Line.text(WeatherMessages.get(locale, "sunmoon.phase." + day.phase().name()), true,
                large ? 1.5f : 1.3f, black));
        lines.add(Line.text(WeatherMessages.get(locale, "sunmoon.illuminated",
                SunMoonFormat.percent(day.illuminated())), false, 1f, black));
        // the next full and new moon in the order they come
        String full = WeatherMessages.get(locale, "sunmoon.nextFull",
                SunMoonFormat.date(day.nextFullMoon(), ctx.zone(), locale, large));
        String fresh = WeatherMessages.get(locale, "sunmoon.nextNew",
                SunMoonFormat.date(day.nextNewMoon(), ctx.zone(), locale, large));
        boolean fullFirst = day.nextFullMoon().isBefore(day.nextNewMoon());
        lines.add(Line.text(fullFirst ? full : fresh, false, 1f, dark).droppable(1));
        lines.add(Line.text(fullFirst ? fresh : full, false, 1f, dark).droppable(2));
        if (config.getBoolean("showMoonTimes")) {
            lines.add(moonTimes(day.moon(), locale, dark).droppable(3));
        }
        return lines;
    }

    /** Moonrise and moonset of today in the order they happen; a missing one as "kein Aufgang" at the end. */
    private static Line moonTimes(LunarPosition.MoonTimes times, Locale locale, Color color) {
        if (times.rise().isEmpty() && times.set().isEmpty()) {
            return Line.text(WeatherMessages.get(locale, times.alwaysUp() ? "sunmoon.moonAlwaysUp"
                    : "sunmoon.moonAlwaysDown"), false, 1f, color);
        }
        record Event(Optional<ZonedDateTime> time, Icon icon, String missingKey) {
        }
        List<Event> events = new ArrayList<>(List.of(new Event(times.rise(), Icon.MOONRISE, "sunmoon.noMoonrise"),
                new Event(times.set(), Icon.MOONSET, "sunmoon.noMoonset")));
        events.sort(Comparator.comparing((Event e) -> e.time().map(ZonedDateTime::toInstant).orElse(Instant.MAX)));
        List<Seg> segs = new ArrayList<>();
        for (Event event : events) {
            if (!segs.isEmpty()) {
                segs.add(Seg.gap());
            }
            segs.add(Seg.icon(event.icon()));
            segs.add(Seg.text(event.time().map(SunMoonFormat::time)
                    .orElseGet(() -> WeatherMessages.get(locale, event.missingKey()))));
        }
        return new Line(segs, false, 1f, color);
    }

    // ------------------------------------------------------------------ text lines with inline icons

    enum Icon {
        SUNRISE, SUNSET, MOONRISE, MOONSET
    }

    /** A piece of a line: text, an inline icon, or a wider gap between two groups. */
    record Seg(String text, Icon icon) {
        static Seg text(String text) {
            return new Seg(text, null);
        }

        static Seg icon(Icon icon) {
            return new Seg(null, icon);
        }

        static Seg gap() {
            return new Seg(null, null);
        }
    }

    /**
     * A line of segments; {@code weight} scales its font against the block's base size. {@code dropRank} 0: always
     * shown; higher: left out first when the widget is too small for readable text.
     */
    record Line(List<Seg> segs, boolean bold, float weight, Color color, int dropRank) {
        Line(List<Seg> segs, boolean bold, float weight, Color color) {
            this(segs, bold, weight, color, 0);
        }

        static Line text(String text, boolean bold, float weight, Color color) {
            return new Line(List.of(Seg.text(text)), bold, weight, color);
        }

        Line droppable(int rank) {
            return new Line(segs, bold, weight, color, rank);
        }

        /** The line as plain text, icons as {@code [SUNRISE]} etc. (tests, logs). */
        String plain() {
            StringBuilder out = new StringBuilder();
            for (Seg seg : segs) {
                if (!out.isEmpty()) {
                    out.append(' ');
                }
                out.append(seg.text() != null ? seg.text() : seg.icon() != null ? "[" + seg.icon() + "]" : "");
            }
            return out.toString().replaceAll(" +", " ").trim();
        }
    }

    private static final float LINE_SPACING = 1.25f;
    /** The smallest common scale of a line block; one long line does not make every line tiny. */
    private static final float COMMON_SHRINK = 0.75f;

    /**
     * Draws the lines left-aligned and vertically centred in {@code area}: a common base size from the height
     * (at most {@code maxBase}), each line in {@code base × weight}; if a line is too wide, all lines shrink by
     * the same factor (the hierarchy of sizes stays), but by at most {@link #COMMON_SHRINK}: a line that is still
     * too wide shrinks alone, down to {@link #MIN_TEXT}, below which it is ellipsized.
     * Optional lines ({@link Line#dropRank()}) are left out first while the text would be smaller than readable;
     * lines that do not fit the height even at the smallest size are left out from the end.
     */
    private static void paintLines(Graphics2D g, Rectangle area, List<Line> all, RenderContext ctx, float maxBase) {
        List<Line> lines = new ArrayList<>(all);
        // first the optional lines, highest drop rank first, while the text would be smaller than readable
        float readable = Math.max(MIN_TEXT, ctx.px(READABLE_TEXT));
        while (baseSize(area, lines, maxBase) * minWeight(lines) < readable) {
            Line drop = null;
            for (Line line : lines) {
                if (line.dropRank() > 0 && (drop == null || line.dropRank() >= drop.dropRank())) {
                    drop = line;
                }
            }
            if (drop == null) {
                break;
            }
            lines.remove(drop);
        }
        float base = 0;
        while (!lines.isEmpty()) {
            float weights = 0;
            for (Line line : lines) {
                weights += line.weight();
            }
            base = Math.min(maxBase, area.height / (weights * LINE_SPACING));
            if (base * minWeight(lines) >= MIN_TEXT || lines.size() == 1) {
                break;
            }
            lines.remove(lines.size() - 1);
        }
        if (lines.isEmpty() || area.width < 4 || area.height < 4) {
            return;
        }
        float scale = 1f;
        for (Line line : lines) {
            int width = width(g, font(ctx, line.bold(), base * line.weight()), line);
            if (width > area.width) {
                scale = Math.min(scale, area.width / (float) width);
            }
        }
        scale = Math.max(scale, COMMON_SHRINK);
        float[] sizes = new float[lines.size()];
        float[] fitted = new float[lines.size()];
        float total = 0;
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            sizes[i] = Math.max(MIN_TEXT, (float) Math.floor(base * line.weight() * scale));
            total += sizes[i] * LINE_SPACING;
            // a line still too wide after the common shrink shrinks alone
            float size = sizes[i];
            while (size > MIN_TEXT && width(g, font(ctx, line.bold(), size), line) > area.width) {
                size = Math.max(MIN_TEXT, size - 1);
            }
            fitted[i] = size;
        }
        // keep the hierarchy: a line never ends up larger than a line of greater weight (the bold phase name in
        // the narrow column next to the moon icon must not be smaller than "73 % beleuchtet")
        float[] capped = fitted.clone();
        for (int i = 0; i < lines.size(); i++) {
            for (int j = 0; j < lines.size(); j++) {
                if (lines.get(j).weight() > lines.get(i).weight()) {
                    capped[i] = Math.min(capped[i], fitted[j]);
                }
            }
            capped[i] = Math.max(MIN_TEXT, capped[i]);
        }
        float y = area.y + Math.max(0, (area.height - total) / 2);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            Font font = font(ctx, line.bold(), capped[i]);
            g.setFont(font);
            FontMetrics metrics = g.getFontMetrics();
            float height = sizes[i] * LINE_SPACING;
            int baseline = Math.round(y + (height + metrics.getAscent() - metrics.getDescent()) / 2);
            drawLine(g, line, area, baseline, metrics, ctx);
            y += height;
        }
    }

    private static float baseSize(Rectangle area, List<Line> lines, float maxBase) {
        float weights = 0;
        for (Line line : lines) {
            weights += line.weight();
        }
        return weights == 0 ? maxBase : Math.min(maxBase, area.height / (weights * LINE_SPACING));
    }

    private static float minWeight(List<Line> lines) {
        float min = Float.MAX_VALUE;
        for (Line line : lines) {
            min = Math.min(min, line.weight());
        }
        return min;
    }

    private static Font font(RenderContext ctx, boolean bold, float size) {
        return bold ? ctx.fonts().bold(size) : ctx.fonts().regular(size);
    }

    private static int iconSize(FontMetrics metrics) {
        return Math.round(metrics.getAscent() * 1.15f);
    }

    private static int space(FontMetrics metrics) {
        return Math.max(2, Math.round(metrics.getAscent() * 0.25f));
    }

    private static int width(Graphics2D g, Font font, Line line) {
        FontMetrics metrics = g.getFontMetrics(font);
        int width = 0;
        for (Seg seg : line.segs()) {
            if (seg.text() != null) {
                width += TextPainter.width(metrics, seg.text());
            } else if (seg.icon() != null) {
                width += iconSize(metrics) + space(metrics);
            } else {
                width += 3 * space(metrics);
            }
        }
        return width;
    }

    private static void drawLine(Graphics2D g, Line line, Rectangle area, int baseline, FontMetrics metrics,
            RenderContext ctx) {
        int x = area.x;
        int right = area.x + area.width;
        for (Seg seg : line.segs()) {
            if (seg.text() != null) {
                String text = TextPainter.ellipsize(seg.text(), metrics, right - x);
                g.setColor(line.color());
                TextPainter.drawString(g, text, x, baseline);
                x += TextPainter.width(metrics, text);
            } else if (seg.icon() != null) {
                int size = iconSize(metrics);
                if (x + size <= right) {
                    Rectangle square = new Rectangle(x, baseline + metrics.getDescent() / 3 - size, size, size);
                    SunMoonIcons.paintRiseSet(g, square, seg.icon() == Icon.SUNRISE || seg.icon() == Icon.MOONRISE,
                            seg.icon() == Icon.MOONRISE || seg.icon() == Icon.MOONSET, ctx.palette());
                }
                x += size + space(metrics);
            } else {
                x += 3 * space(metrics);
            }
            if (x >= right) {
                return;
            }
        }
    }
}
