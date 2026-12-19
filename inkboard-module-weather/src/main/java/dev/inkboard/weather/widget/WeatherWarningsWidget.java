package dev.inkboard.weather.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.spi.render.TextPainter.Align;
import dev.inkboard.weather.warnings.Warning;
import dev.inkboard.weather.warnings.WarningIconPainter;
import dev.inkboard.weather.warnings.WarningKind;
import dev.inkboard.weather.warnings.WarningSet;
import dev.inkboard.weather.warnings.WarningTexts;
import dev.inkboard.weather.warnings.WarningsMessages;
import dev.inkboard.weather.warnings.WarningsState;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Line2D;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;

/**
 * {@code weather.warnings}: the official DWD warnings for the target's location, active and upcoming, ordered by
 * level (highest first), then onset. Expired warnings are dropped at the render clock.
 *
 * <p>The four levels are told apart without color, in 16 grays:
 * <ul>
 *   <li>1 Wetterwarnung: thin gray frame, level digit in a thin ring;</li>
 *   <li>2 markante Wetterwarnung: thick black frame, digit in a thick ring;</li>
 *   <li>3 Unwetterwarnung: inverted banner (white on black);</li>
 *   <li>4 extremes Unwetter: inverted banner plus a hatched band around the box;</li>
 *   <li>a Vorabinformation has a dashed frame.</li>
 * </ul>
 * Large style: one box per warning with icon, event, level digit, level text and period ("Di 14:00 – Mi 06:00"),
 * optionally DWD's shortened advice. Compact style: one line per warning (level 3-4 lines inverted). What does
 * not fit is summed up as "+2 weitere"; text shrinks and is cut with "…", never overflowing. "Quelle: Deutscher
 * Wetterdienst" is always drawn, with the widget's own stale marker when the data is old (then also when the
 * widget would otherwise hide itself, so "no warnings" is never shown silently on old data).
 */
@ApplicationScoped
public class WeatherWarningsWidget implements WidgetType {

    public static final String ID = "weather.warnings";
    /** Id of the data source in the footer's stale marker. */
    static final String SOURCE_ID = "weather.warnings";

    /** Scale factors of the large layout, largest first. */
    private static final double[] SCALES = {1.3, 1.15, 1.0, 0.85, 0.72, 0.6};

    @Inject
    WarningsLookup lookup;

    public WeatherWarningsWidget() {
    }

    /** For tests and the gallery: a widget with its own data lookup. */
    public WeatherWarningsWidget(WarningsLookup lookup) {
        this.lookup = lookup;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return WarningsMessages.text("widget.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .select("minLevel", WarningsMessages.text("config.minLevel"), "1", List.of(
                        option("1", "config.minLevel.1"), option("2", "config.minLevel.2"),
                        option("3", "config.minLevel.3"), option("4", "config.minLevel.4")))
                .integer("maxItems", WarningsMessages.text("config.maxItems"), 4, 1, 10)
                .bool("showInstruction", WarningsMessages.text("config.showInstruction"), false)
                .bool("showArea", WarningsMessages.text("config.showArea"), false)
                .select("whenEmpty", WarningsMessages.text("config.whenEmpty"), "line", List.of(
                        option("line", "config.whenEmpty.line"), option("hide", "config.whenEmpty.hide")))
                .select("style", WarningsMessages.text("config.style"), "large", List.of(
                        option("large", "config.style.large"), option("compact", "config.style.compact")))
                .build();
    }

    private static ConfigOption option(String value, String key) {
        return new ConfigOption(value, WarningsMessages.text(key));
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(6, 4);
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        g.clip(bounds);
        Locale locale = ctx.locale();
        WarningsData data = lookup.lookup(ctx);
        if (!data.hasLocation()) {
            NoticeBox.paint(g, bounds, ctx, NoticeBox.Kind.INFO, WarningsMessages.get(locale, "notice.noLocation.title"),
                    WarningsMessages.get(locale, "notice.noLocation.text"));
            return;
        }
        WarningsState state = data.state();
        if (state.data().isEmpty()) {
            boolean failed = state.lastError() != null;
            String key = failed ? "unavailable" : data.scheduled() ? "loading" : "notScheduled";
            NoticeBox.paint(g, bounds, ctx, failed ? NoticeBox.Kind.ERROR : NoticeBox.Kind.INFO,
                    WarningsMessages.get(locale, "notice." + key + ".title"),
                    WarningsMessages.get(locale, "notice." + key + ".text"));
            return;
        }
        WarningSet set = state.data().get();
        ctx.reportData(SOURCE_ID, WarningsMessages.text("source.label"), set.fetchedAt(), data.staleAfter());
        Instant now = ctx.clock().instant();
        List<Warning> shown = visible(set, now, minLevel(config));
        boolean stale = set.fetchedAt().plus(data.staleAfter()).isBefore(now);
        if (shown.isEmpty() && "hide".equals(config.getString("whenEmpty")) && !stale) {
            return; // blank, no frame, no attribution
        }

        int pad = Math.max(1, ctx.px(6));
        Rectangle inner = new Rectangle(bounds.x + pad, bounds.y + pad, Math.max(1, bounds.width - 2 * pad),
                Math.max(1, bounds.height - 2 * pad));
        String staleText = stale
                ? WarningsMessages.get(locale, "stale", staleTime(set.fetchedAt(), now, ctx, locale)) : null;
        Rectangle content = WeatherWidgetBase.attribution(g, inner, ctx, staleText);

        String area = set.areaName();
        int maxItems = Math.max(1, config.getInt("maxItems"));
        if (config.getBoolean("showArea") && !area.isEmpty()
                && areaFits(content.height, Math.max(1, Math.min(maxItems, shown.size())), ctx)) {
            int h = areaHeight(content.height, ctx);
            g.setColor(ctx.palette().dark());
            WeatherWidgetBase.fitLine(g, WarningsMessages.get(locale, "area", area), ctx.fonts().regular(1f),
                    new Rectangle(content.x, content.y, content.width, h), h * 0.85f, Align.LEFT);
            int gap = Math.max(1, ctx.px(4));
            content = new Rectangle(content.x, content.y + h + gap, content.width,
                    Math.max(0, content.height - h - gap));
        }
        if (shown.isEmpty()) {
            int h = Math.max(10, Math.min(ctx.px(36), content.height));
            g.setColor(ctx.palette().dark());
            WeatherWidgetBase.fitLine(g, WarningsMessages.get(locale, "none"), ctx.fonts().regular(1f),
                    new Rectangle(content.x, content.y, content.width, h), h * 0.8f, Align.LEFT);
            return;
        }
        boolean compact = "compact".equals(config.getString("style"));
        if (compact || !large(g, content, shown, maxItems, config.getBoolean("showInstruction"), ctx)) {
            compact(g, content, shown, maxItems, ctx);
        }
    }

    /** Height of the "Warngebiet …" line. */
    private static int areaHeight(int room, RenderContext ctx) {
        return Math.max(10, Math.min(ctx.px(30), room / 5));
    }

    /**
     * Whether the low-priority "Warngebiet …" line has room: only if each of the {@code wanted} warnings would still
     * get a line at least as tall as the area line and at least a readable compact row; else it is left out, so the
     * area name is never bigger than the warnings.
     */
    static boolean areaFits(int room, int wanted, RenderContext ctx) {
        int h = areaHeight(room, ctx);
        int gap = Math.max(1, ctx.px(4));
        int rowGap = Math.max(1, ctx.px(6));
        int row = (room - h - gap - (wanted - 1) * rowGap) / wanted;
        return row >= Math.max(h, ctx.px(40));
    }

    /**
     * The current warnings at or above {@code minLevel}. A preliminary information (Vorabinformation Unwetter, CAP
     * severity Minor) announces an Unwetter, so it counts as level 3 for the filter: "ab Unwetterwarnung" still shows
     * it, only "extreme Unwetter" hides it.
     */
    static List<Warning> visible(WarningSet set, Instant now, int minLevel) {
        return set.current(now).stream().filter(w -> w.rank() >= minLevel).toList();
    }

    private static int minLevel(JsonObject config) {
        try {
            return Math.max(1, Math.min(4, Integer.parseInt(config.getString("minLevel"))));
        } catch (RuntimeException e) {
            return 1;
        }
    }

    /**
     * "13:30" when the data is from today (target's zone), else with weekday and date ("Sa 06.12. 13:30" /
     * "Sat 06 Dec 13:30"), so data of yesterday and of two days ago do not look the same (and not like today's).
     */
    static String staleTime(Instant fetchedAt, Instant now, RenderContext ctx, Locale locale) {
        ZonedDateTime time = fetchedAt.atZone(ctx.zone());
        String clock = hhmm(fetchedAt, ctx);
        if (time.toLocalDate().equals(now.atZone(ctx.zone()).toLocalDate())) {
            return clock;
        }
        boolean english = locale != null && "en".equals(locale.getLanguage());
        Locale language = english ? Locale.ENGLISH : Locale.GERMAN;
        String day = time.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, language);
        day = day.endsWith(".") ? day.substring(0, day.length() - 1) : day;
        String date = english
                ? String.format(Locale.ROOT, "%02d %s", time.getDayOfMonth(),
                        time.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH))
                : String.format(Locale.ROOT, "%02d.%02d.", time.getDayOfMonth(), time.getMonthValue());
        return day + " " + date + " " + clock;
    }

    private static String hhmm(Instant instant, RenderContext ctx) {
        ZonedDateTime time = instant.atZone(ctx.zone());
        return String.format(Locale.ROOT, "%02d:%02d", time.getHour(), time.getMinute());
    }

    // ------------------------------------------------------------------ large style

    /** Sizes of one box at a scale (reference pixels times scale, in target pixels). */
    private record BoxMetrics(int pad, int header, int info, int instructionLine, int gap, int more, int band) {

        static BoxMetrics of(RenderContext ctx, double scale) {
            return new BoxMetrics(Math.max(2, ctx.px(8 * scale)), Math.max(12, ctx.px(46 * scale)),
                    Math.max(10, ctx.px(32 * scale)), Math.max(9, ctx.px(26 * scale)),
                    Math.max(2, ctx.px(10 * scale)), Math.max(10, ctx.px(28 * scale)), Math.max(4, ctx.px(12 * scale)));
        }

        /**
         * Height of the box of a warning: hatched band (level 4), frame, header, info line, the advice lines if
         * shown and the warning has advice.
         */
        int height(Warning warning, Title title, boolean instruction, RenderContext ctx) {
            boolean advice = instruction && !WarningTexts.shortInstruction(warning).isEmpty();
            return (warning.rank() == 4 ? 2 * band : 0) + 2 * stroke(warning.rank(), ctx) + title.height(this) + pad
                    + pad / 2 + info + (advice ? 2 * instructionLine : 0) + pad;
        }

        /** Size of the icon and the level badge in the header (one title line high). */
        int iconSize() {
            return header;
        }

        /** Width of the title between icon and badge in a box of {@code boxWidth}. */
        int titleWidth(int boxWidth, Warning warning, RenderContext ctx) {
            int inside = boxWidth - (warning.rank() == 4 ? 2 * band : 0) - 2 * stroke(warning.rank(), ctx);
            return Math.max(0, inside - 4 * pad - 2 * iconSize());
        }
    }

    /** Lowest title size, relative to the normal one, before the title takes another line. */
    static final float TITLE_WRAP_AT = 0.85f;
    /** Lowest title size, relative to the normal one, at all (then the last line is cut with "…"). */
    static final float TITLE_MIN = 0.6f;
    /** Most lines of a title in the large style. */
    static final int TITLE_MAX_LINES = 3;

    /**
     * The title (event name) of a box: its lines and font. One line at the normal size if it fits, else the fewest
     * lines (up to {@value #TITLE_MAX_LINES}) at which it still fits at {@value #TITLE_WRAP_AT} of the normal size;
     * if none does, the line count with the largest size down to {@value #TITLE_MIN}, the last line cut with "…".
     * The header grows by a line per extra title line, so "Schweres Gewitter mit Orkanböen, heftigem Starkregen
     * und Hagel" stays as readable as "Sturmböen" instead of shrinking to a few pixels.
     */
    record Title(List<String> lines, Font font, int lineHeight) {

        int height(BoxMetrics m) {
            return Math.max(m.header(), lines.size() * lineHeight) + m.pad();
        }

        static Title of(Graphics2D g, String text, Font base, float normal, int width, Locale locale) {
            float min = Math.max(1f, normal * TITLE_MIN);
            float best = -1f;
            List<String> bestLines = null;
            for (int n = 1; n <= TITLE_MAX_LINES; n++) {
                for (float size = (float) Math.floor(normal); size >= min; size--) {
                    FontMetrics metrics = g.getFontMetrics(base.deriveFont(size));
                    List<String> lines = TextPainter.wrap(text, metrics, Math.max(1, width), locale);
                    if (lines.size() <= n && fits(lines, metrics, width)) {
                        if (size >= normal * TITLE_WRAP_AT) {
                            return of(base.deriveFont(size), lines, g);
                        }
                        if (size > best) {
                            best = size;
                            bestLines = lines;
                        }
                        break;
                    }
                }
            }
            if (bestLines != null) {
                return of(base.deriveFont(best), bestLines, g);
            }
            // not even at the smallest size on the most lines: those lines, the last one cut with "…"
            Font font = base.deriveFont(Math.max(1f, (float) Math.floor(normal * TITLE_MIN)));
            FontMetrics metrics = g.getFontMetrics(font);
            List<String> lines = TextPainter.wrap(text, metrics, Math.max(1, width), locale);
            List<String> kept = new java.util.ArrayList<>(lines.subList(0, Math.min(TITLE_MAX_LINES, lines.size())));
            if (lines.size() > TITLE_MAX_LINES) {
                kept.set(kept.size() - 1, TextPainter.truncated(kept.get(kept.size() - 1), metrics, width));
            }
            return of(font, kept, g);
        }

        private static boolean fits(List<String> lines, FontMetrics metrics, int width) {
            for (String line : lines) {
                if (TextPainter.width(metrics, line) > width) {
                    return false;
                }
            }
            return true;
        }

        private static Title of(Font font, List<String> lines, Graphics2D g) {
            return new Title(List.copyOf(lines), font, g.getFontMetrics(font).getHeight());
        }
    }

    private static int stroke(int level, RenderContext ctx) {
        return switch (level) {
            case 1 -> Math.max(1, ctx.px(2));
            case 2 -> Math.max(3, ctx.px(6));
            default -> Math.max(2, ctx.px(4));
        };
    }

    /**
     * Draws boxes at the largest scale at which the wanted number fits (the width also caps the scale).
     *
     * @return {@code false} if not even one box fits (the caller falls back to the compact style)
     */
    private static boolean large(Graphics2D g, Rectangle area, List<Warning> warnings, int maxItems,
            boolean instruction, RenderContext ctx) {
        int wanted = Math.min(maxItems, warnings.size());
        double widthCap = area.width / (double) Math.max(1, ctx.px(480));
        BoxMetrics chosen = null;
        int[] chosenHeights = null;
        Title[] chosenTitles = null;
        int count = 0;
        for (double scale : SCALES) {
            if (scale > widthCap && scale > SCALES[SCALES.length - 1]) {
                continue;
            }
            BoxMetrics metrics = BoxMetrics.of(ctx, scale);
            int[] heights = new int[wanted];
            Title[] titles = new Title[wanted];
            for (int i = 0; i < wanted; i++) {
                titles[i] = title(g, warnings.get(i), metrics, area.width, ctx);
                heights[i] = metrics.height(warnings.get(i), titles[i], instruction, ctx);
            }
            int fits = fitCount(area.height, heights, metrics.gap(), metrics.more(), warnings.size());
            if (fits > count) {
                chosen = metrics;
                chosenHeights = heights;
                chosenTitles = titles;
                count = fits;
            }
            if (fits == wanted) {
                break;
            }
        }
        if (chosen == null || count == 0 || area.width < ctx.px(120)) {
            return false;
        }
        int y = area.y;
        for (int i = 0; i < count; i++) {
            box(g, new Rectangle(area.x, y, area.width, chosenHeights[i]), warnings.get(i), chosenTitles[i],
                    instruction, chosen, ctx);
            y += chosenHeights[i] + chosen.gap();
        }
        more(g, new Rectangle(area.x, y, area.width, chosen.more()), warnings.size() - count, ctx);
        return true;
    }

    /** How many items of {@code height} fit, at most {@code wanted}, with room for "+n" when some are left out. */
    static int fitCount(int room, int height, int gap, int moreHeight, int total, int wanted) {
        int[] heights = new int[Math.max(0, wanted)];
        java.util.Arrays.fill(heights, height);
        return fitCount(room, heights, gap, moreHeight, total);
    }

    /** How many of the first items fit (at most {@code heights.length}), with room for "+n" when some are left out. */
    static int fitCount(int room, int[] heights, int gap, int moreHeight, int total) {
        for (int k = heights.length; k >= 1; k--) {
            long need = (long) (k - 1) * gap + (total > k ? gap + moreHeight : 0);
            for (int i = 0; i < k; i++) {
                need += heights[i];
            }
            if (need <= room) {
                return k;
            }
        }
        return 0;
    }

    private static Title title(Graphics2D g, Warning warning, BoxMetrics m, int boxWidth, RenderContext ctx) {
        Font base = ctx.fonts().bold(1f);
        String text = TextPainter.displayable(WarningTexts.event(warning, ctx.locale()), base);
        float normal = Math.min(m.header() * 0.72f, (m.header() + m.pad()) * 0.8f);
        return Title.of(g, text, base, normal, m.titleWidth(boxWidth, warning, ctx), ctx.locale());
    }

    private static void box(Graphics2D g, Rectangle r, Warning warning, Title title, boolean instruction,
            BoxMetrics m, RenderContext ctx) {
        Locale locale = ctx.locale();
        int level = warning.rank();
        boolean banner = level >= 3;
        Rectangle box = new Rectangle(r);
        g.setColor(ctx.palette().white());
        g.fill(r);
        if (level == 4) {
            box = inset(r, m.band());
            hatch(g, r, box, ctx.palette().black(), Math.max(3, m.band() * 3 / 4), Math.max(1.5f, m.band() / 4f));
        }
        int stroke = stroke(level, ctx);
        frame(g, box, stroke, level == 1 ? ctx.palette().dark() : ctx.palette().black(),
                warning.kind() == WarningKind.PRELIMINARY, ctx);

        Rectangle inside = inset(box, stroke);
        Rectangle header = new Rectangle(inside.x, inside.y, inside.width, Math.min(inside.height, title.height(m)));
        Color ink = banner ? ctx.palette().white() : ctx.palette().black();
        if (banner) {
            g.setColor(ctx.palette().black());
            g.fill(header);
        }
        int iconSize = Math.max(0, Math.min(m.iconSize(), header.height - m.pad()));
        int left = header.x + m.pad();
        int top = header.y + (header.height - iconSize) / 2;
        WarningIconPainter.paint(g, new Rectangle(left, top, iconSize, iconSize), warning.group(), ink);
        int badgeSize = iconSize;
        int badgeX = header.x + header.width - m.pad() - badgeSize;
        badge(g, new Rectangle(badgeX, top, badgeSize, badgeSize), warning, banner, ctx);
        int textX = left + iconSize + m.pad();
        Rectangle eventArea = new Rectangle(textX, header.y, Math.max(0, badgeX - m.pad() - textX), header.height);
        g.setColor(ink);
        g.setFont(title.font());
        int block = title.lines().size() * title.lineHeight();
        TextPainter.drawLines(g, title.lines(), new Rectangle(eventArea.x,
                eventArea.y + Math.max(0, (eventArea.height - block) / 2), eventArea.width,
                Math.min(block, eventArea.height)), Align.LEFT);

        int x = inside.x + m.pad();
        int width = Math.max(0, inside.width - 2 * m.pad());
        int y = header.y + header.height + m.pad() / 2;
        g.setColor(ctx.palette().black());
        String info = WarningTexts.level(warning, locale) + " · " + WarningTexts.period(warning, ctx.zone(), locale);
        WeatherWidgetBase.fitLine(g, info, ctx.fonts().regular(1f), new Rectangle(x, y, width, m.info()),
                m.info() * 0.78f, Align.LEFT);
        y += m.info();
        if (instruction) {
            String advice = WarningTexts.shortInstruction(warning);
            if (!advice.isEmpty()) {
                Font font = ctx.fonts().regular(m.instructionLine() * 0.74f);
                g.setFont(font);
                g.setColor(ctx.palette().dark());
                FontMetrics metrics = g.getFontMetrics();
                List<String> lines = TextPainter.wrap(TextPainter.displayable(advice, font), metrics, width, locale);
                int bottom = Math.min(inside.y + inside.height, y + 2 * m.instructionLine());
                TextPainter.drawLines(g, lines, new Rectangle(x, y, width, Math.max(0, bottom - y)), Align.LEFT);
            }
        }
    }

    /** The level digit in a ring: thin (1), thick (2); white disc with black digit on the banner (3, 4). */
    private static void badge(Graphics2D g, Rectangle r, Warning warning, boolean banner, RenderContext ctx) {
        if (r.width < 6) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            int ring = warning.rank() == 1 ? Math.max(1, r.width / 16) : Math.max(2, r.width / 7);
            double inset = ring / 2.0 + 0.5;
            java.awt.geom.Ellipse2D circle = new java.awt.geom.Ellipse2D.Double(r.x + inset, r.y + inset,
                    r.width - 2 * inset, r.height - 2 * inset);
            Color digit;
            if (banner) {
                g2.setColor(ctx.palette().white());
                g2.fill(circle);
                digit = ctx.palette().black();
            } else {
                g2.setColor(ctx.palette().black());
                g2.setStroke(warning.kind() == WarningKind.PRELIMINARY ? dashed(ring, ctx) : new BasicStroke(ring));
                g2.draw(circle);
                digit = ctx.palette().black();
            }
            g2.setColor(digit);
            WeatherWidgetBase.fitLine(g2, badgeText(warning), ctx.fonts().bold(1f),
                    new Rectangle(r.x + ring, r.y + ring, r.width - 2 * ring, r.height - 2 * ring), r.height * 0.62f,
                    Align.CENTER);
        } finally {
            g2.dispose();
        }
    }

    /**
     * The badge text: the level digit, for a preliminary information "!" (DWD: "Stufe ab 3", no fixed level; its CAP
     * level 1 would understate it).
     */
    static String badgeText(Warning warning) {
        return warning.kind() == WarningKind.PRELIMINARY ? "!" : Integer.toString(warning.rank());
    }

    // ------------------------------------------------------------------ compact style

    private static void compact(Graphics2D g, Rectangle area, List<Warning> warnings, int maxItems, RenderContext ctx) {
        int wanted = Math.min(maxItems, warnings.size());
        int gap = Math.max(1, ctx.px(6));
        int row = Math.max(12, Math.min(ctx.px(50), (area.height - (wanted - 1) * gap) / Math.max(1, wanted)));
        int more = Math.max(10, Math.min(ctx.px(28), row));
        int count = fitCount(area.height, row, gap, more, warnings.size(), wanted);
        if (count == 0) {
            // not even one line: as much of the first one as there is room for
            count = 1;
            row = Math.max(1, area.height);
        }
        int y = area.y;
        for (int i = 0; i < count; i++) {
            line(g, new Rectangle(area.x, y, area.width, row), warnings.get(i), ctx);
            y += row + gap;
        }
        more(g, new Rectangle(area.x, y, area.width, more), warnings.size() - count, ctx);
    }

    private static void line(Graphics2D g, Rectangle r, Warning warning, RenderContext ctx) {
        Locale locale = ctx.locale();
        int level = warning.rank();
        boolean banner = level >= 3;
        Rectangle box = new Rectangle(r);
        g.setColor(ctx.palette().white());
        g.fill(r);
        if (level == 4) {
            int band = Math.max(3, r.height / 8);
            box = inset(r, band);
            hatch(g, r, box, ctx.palette().black(), Math.max(3, band + 1), Math.max(1f, band / 3f));
        }
        if (banner) {
            g.setColor(ctx.palette().black());
            g.fill(box);
        }
        Color ink = banner ? ctx.palette().white() : ctx.palette().black();
        int pad = Math.max(1, box.height / 10);
        int size = Math.max(0, box.height - 2 * pad);
        int x = box.x + pad;
        // the level digit in a square: thin (1), thick (2), dashed (preliminary), white thick on the banner (3, 4)
        if (size >= 6) {
            int stroke = level == 1 ? Math.max(1, size / 14) : Math.max(2, size / 7);
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setColor(ink);
                g2.setStroke(warning.kind() == WarningKind.PRELIMINARY ? dashed(stroke, ctx) : new BasicStroke(stroke));
                double half = stroke / 2.0;
                g2.draw(new java.awt.geom.Rectangle2D.Double(x + half, box.y + pad + half, size - stroke,
                        size - stroke));
                WeatherWidgetBase.fitLine(g2, badgeText(warning), ctx.fonts().bold(1f),
                        new Rectangle(x + stroke, box.y + pad + stroke, size - 2 * stroke, size - 2 * stroke),
                        size * 0.66f, Align.CENTER);
            } finally {
                g2.dispose();
            }
            x += size + pad * 2;
            WarningIconPainter.paint(g, new Rectangle(x, box.y + pad, size, size), warning.group(), ink);
            x += size + pad * 2;
        }
        int right = box.x + box.width - pad;
        int room = right - x;
        if (room < 8) {
            return;
        }
        // text sizes from the whole line, so the hatched band of level 4 does not make its text smaller
        float periodSize = r.height * 0.42f;
        float eventSize = r.height * 0.5f;
        String period = WarningTexts.period(warning, ctx.zone(), locale);
        Font bold = ctx.fonts().bold(1f);
        String full = TextPainter.displayable(WarningTexts.event(warning, locale), bold);
        String head = TextPainter.displayable(WarningTexts.headEvent(warning, locale), bold);
        g.setColor(ink);

        // side by side: event left, period right
        g.setFont(ctx.fonts().regular(Math.max(8f, Math.min(periodSize, box.height * 0.8f))));
        int periodWidth = Math.min(TextPainter.width(g.getFontMetrics(), period), room / 2);
        int gap = Math.max(2, pad * 2);
        Rectangle eventArea = new Rectangle(x, box.y, Math.max(0, room - periodWidth - gap), box.height);
        float single = Math.min(eventSize, eventArea.height * 0.8f);
        EventText text = EventText.readable(g, full, head, bold, eventArea, single, locale);
        if (text == null && box.height >= 2 * Math.max(8, ctx.px(18))) {
            // stacked: the event over the whole width, the period below it
            int top = box.height * 11 / 20;
            Rectangle upper = new Rectangle(x, box.y, room, top);
            float stackedSize = Math.min(eventSize, upper.height * 0.8f);
            EventText stacked = EventText.readable(g, full, head, bold, upper, stackedSize, locale);
            if (stacked != null && stackedSize >= single * TITLE_MIN) {
                stacked.draw(g, upper);
                WeatherWidgetBase.fitLine(g, period, ctx.fonts().regular(1f),
                        new Rectangle(x, box.y + top, room, box.height - top), periodSize, Align.LEFT);
                return;
            }
        }
        WeatherWidgetBase.fitLine(g, period, ctx.fonts().regular(1f),
                new Rectangle(right - periodWidth, box.y, periodWidth, box.height), periodSize, Align.RIGHT);
        if (text == null) {
            text = EventText.cut(g, full, bold, eventArea, single, Math.max(1f, Math.min(8f, single * TITLE_MIN)),
                    locale);
        }
        if (text != null) {
            text.draw(g, eventArea);
        } else {
            WeatherWidgetBase.fitLine(g, full, bold, eventArea, eventSize, Align.LEFT);
        }
    }

    /**
     * The event name of a compact line as laid out: one or two lines in a font, readable before complete (the full
     * name on one line if it fits at {@value #TITLE_MIN} of the line's text size or more, else on two lines at that
     * size or more; else the same for the head of a composed event: "Schweres Gewitter" of "Schweres Gewitter mit
     * Orkanböen, heftigem Starkregen und Hagel"). So the name of the most severe warnings never shrinks to a few
     * pixels. If not even that works, the line falls back to a stacked layout, and only then to the full name as
     * large as two lines allow, cut with "…".
     */
    record EventText(List<String> lines, Font font) {

        static EventText readable(Graphics2D g, String full, String head, Font base, Rectangle area, float single,
                Locale locale) {
            float min = Math.max(1f, single * TITLE_MIN);
            EventText text = layout(g, full, base, area, single, min, false, locale);
            if (text == null && !head.equals(full)) {
                text = layout(g, head, base, area, single, min, false, locale);
            }
            return text;
        }

        static EventText cut(Graphics2D g, String text, Font base, Rectangle area, float single, float min,
                Locale locale) {
            return layout(g, text, base, area, single, min, true, locale);
        }

        /**
         * One line at {@code single} down to {@code min}, else two lines (the largest size from {@code single} down
         * to {@code min} at which two lines fit the height and the text fits two lines; with {@code cut} at
         * {@code min} even if it needs more lines, then drawn cut with "…"); {@code null} if none.
         */
        private static EventText layout(Graphics2D g, String text, Font base, Rectangle area, float single, float min,
                boolean cut, Locale locale) {
            if (text.isEmpty() || area.width < 4 || area.height < 4) {
                return null;
            }
            Font one = TextPainter.fit(g, base, text, area.width, single, min);
            if (TextPainter.width(g.getFontMetrics(one), text) <= area.width) {
                return new EventText(List.of(text), one);
            }
            for (float s = (float) Math.floor(single); s >= min; s--) {
                Font font = base.deriveFont(s);
                FontMetrics metrics = g.getFontMetrics(font);
                if (2 * metrics.getHeight() > area.height) {
                    continue;
                }
                List<String> lines = TextPainter.wrap(text, metrics, area.width, locale);
                if (lines.size() <= 2 || cut && s - 1 < min) {
                    return new EventText(lines, font);
                }
            }
            return null;
        }

        void draw(Graphics2D g, Rectangle area) {
            g.setFont(font);
            FontMetrics metrics = g.getFontMetrics();
            if (lines.size() == 1) {
                int baseline = area.y + (area.height + metrics.getAscent() - metrics.getDescent()) / 2;
                TextPainter.drawLine(g, TextPainter.ellipsize(lines.get(0), metrics, area.width), area.x, baseline,
                        area.width, Align.LEFT);
                return;
            }
            int block = 2 * metrics.getHeight();
            TextPainter.drawLines(g, lines, new Rectangle(area.x, area.y + (area.height - block) / 2, area.width,
                    block), Align.LEFT);
        }
    }

    // ------------------------------------------------------------------ shared drawing

    private static void more(Graphics2D g, Rectangle r, int hidden, RenderContext ctx) {
        if (hidden <= 0 || r.height < 6) {
            return;
        }
        g.setColor(ctx.palette().dark());
        WeatherWidgetBase.fitLine(g, WarningsMessages.get(ctx.locale(), "more", hidden), ctx.fonts().regular(1f), r,
                r.height * 0.85f, Align.LEFT);
    }

    /**
     * The frame as the band between {@code box} and {@code box} inset by {@code stroke}, filled on whole pixels: a
     * stroked rectangle on half-pixel centers is shifted by stroke normalization and left a mid-gray seam next to
     * the banner. A dashed frame is a dashed stroke clipped to the same band.
     */
    private static void frame(Graphics2D g, Rectangle box, int stroke, Color color, boolean dashed, RenderContext ctx) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setColor(color);
            Area band = new Area(box);
            band.subtract(new Area(inset(box, stroke)));
            if (!dashed) {
                g2.fill(band);
                return;
            }
            Shape clip = g2.getClip();
            if (clip != null) {
                band.intersect(new Area(clip));
            }
            g2.setClip(band);
            g2.setRenderingHint(java.awt.RenderingHints.KEY_STROKE_CONTROL,
                    java.awt.RenderingHints.VALUE_STROKE_PURE);
            g2.setStroke(dashed(2f * stroke + 2f, ctx));
            g2.draw(new java.awt.geom.Rectangle2D.Double(box.x, box.y, box.width, box.height));
        } finally {
            g2.dispose();
        }
    }

    private static BasicStroke dashed(float width, RenderContext ctx) {
        float dash = Math.max(3f, ctx.px(12));
        return new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                new float[] {dash, dash * 0.6f}, 0f);
    }

    /** Diagonal black stripes between {@code outer} and {@code inner}. */
    static void hatch(Graphics2D g, Rectangle outer, Rectangle inner, Color ink, int spacing, float width) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Area band = new Area(outer);
            band.subtract(new Area(inner));
            Shape clip = g2.getClip();
            if (clip != null) {
                band.intersect(new Area(clip));
            }
            g2.setClip(band);
            g2.setColor(ink);
            g2.setStroke(new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            int span = outer.width + outer.height;
            for (int d = -outer.height; d < span; d += Math.max(2, spacing)) {
                g2.draw(new Line2D.Double(outer.x + d, outer.y + outer.height, outer.x + d + outer.height, outer.y));
            }
        } finally {
            g2.dispose();
        }
    }

    private static Rectangle inset(Rectangle r, int by) {
        return new Rectangle(r.x + by, r.y + by, Math.max(0, r.width - 2 * by), Math.max(0, r.height - 2 * by));
    }
}
