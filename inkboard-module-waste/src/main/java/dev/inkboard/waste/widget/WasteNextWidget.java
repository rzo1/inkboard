package dev.inkboard.waste.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.Hyphenator;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.waste.store.SubscriptionView;
import dev.inkboard.waste.type.WasteType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * {@code waste.next}: the next pickup days with icon and name per waste type ("Heute", "Morgen", "Mo 22.12."). The
 * evening before a pickup (from {@code eveningFrom}) until the morning of the pickup day ({@code morningUntil}) a
 * black banner says what to put out ("Heute Abend rausstellen: Gelber Sack").
 *
 * <p>Styles: {@code large} (banner, then one row per day) and {@code compact} (the banner text, or the next
 * pickup day, on one line where it fits).
 *
 * <p>Narrow sizes degrade through whole forms, never mid-word: day labels "Fr 25.12." → "25.12." → "Fr" ("Heute" and
 * "Morgen" stay whole), type names "Gelber Sack" → "Gelb" (the icon carries the meaning), rows of two lines (day,
 * then icons and names) when not even the shortest day labels leave room for the short names, the banner's phrase
 * "Heute Abend rausstellen" → "Heute Abend" and its names over several lines; in a flat banner the names win over
 * the phrase. Empty and warning texts wrap or take a shorter whole form. Only an own label (a raw summary or a name
 * set in the web UI, which has no shorter form) can be cut with "…", as the very last resort. Reads only the module's tables (never the network). The age of the shown data is reported for the
 * footer's stale marker; a source that fails without any data yet becomes an error box, one that fails with older
 * data a small warning line under the list.
 */
@ApplicationScoped
public class WasteNextWidget implements WidgetType {

    public static final String ID = "waste.next";
    /** Source id of the data report (one for all subscriptions: the stalest one decides). */
    public static final String SOURCE_ID = "waste";

    public static final int DEFAULT_MAX_ITEMS = 6;
    public static final int DEFAULT_DAYS_AHEAD = 21;
    public static final String DEFAULT_EVENING_FROM = "15:00";
    public static final String DEFAULT_MORNING_UNTIL = "09:00";

    private static final Logger LOG = LogManager.getLogger(WasteNextWidget.class);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    @Inject
    WasteSource source;

    public WasteNextWidget() {
    }

    /** For the gallery and render tests. */
    public WasteNextWidget(WasteSource source) {
        this.source = source;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return WasteMessages.text("widget.next.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 1);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(6, 3);
    }

    @Override
    public ConfigSchema configSchema() {
        List<ConfigOption> types = Arrays.stream(WasteType.values())
                .map(type -> new ConfigOption(type.id(), type.label())).toList();
        return ConfigSchema.builder()
                .multiSelect("types", WasteMessages.text("config.types"), List.of(), types)
                .integer("maxItems", WasteMessages.text("config.maxItems"), DEFAULT_MAX_ITEMS, 1, 30)
                .integer("daysAhead", WasteMessages.text("config.daysAhead"), DEFAULT_DAYS_AHEAD, 1, 366)
                .select("style", WasteMessages.text("config.style"), "large", List.of(
                        new ConfigOption("large", WasteMessages.text("config.style.large")),
                        new ConfigOption("compact", WasteMessages.text("config.style.compact"))))
                .bool("highlight", WasteMessages.text("config.highlight"), true)
                .select("eveningFrom", WasteMessages.text("config.eveningFrom"), DEFAULT_EVENING_FROM,
                        times(LocalTime.NOON, LocalTime.of(23, 30)))
                .select("morningUntil", WasteMessages.text("config.morningUntil"), DEFAULT_MORNING_UNTIL,
                        times(LocalTime.MIDNIGHT, LocalTime.NOON))
                .bool("showHeading", WasteMessages.text("config.showHeading"), true)
                .build();
    }

    /** Half hours from {@code from} to {@code to}, inclusive. */
    private static List<ConfigOption> times(LocalTime from, LocalTime to) {
        List<ConfigOption> options = new ArrayList<>();
        for (LocalTime time = from; !time.isAfter(to); time = time.plusMinutes(30)) {
            String text = time.format(HH_MM);
            options.add(new ConfigOption(text, LocalizedText.same(text)));
            if (time.equals(LocalTime.of(23, 30))) {
                break; // plusMinutes wraps around midnight
            }
        }
        return options;
    }

    /** The widget configuration, every value clamped to its allowed range. */
    record Config(Set<WasteType> types, int maxItems, int daysAhead, boolean compact, boolean highlight,
            LocalTime eveningFrom, LocalTime morningUntil, boolean showHeading) {

        static Config of(JsonObject json) {
            Set<WasteType> types = EnumSet.noneOf(WasteType.class);
            if (json.get("types") instanceof JsonArray array) {
                for (JsonValue value : array) {
                    if (value instanceof JsonString text) {
                        WasteType.parse(text.getString()).ifPresent(types::add);
                    }
                }
            }
            return new Config(types, clamp(json, "maxItems", DEFAULT_MAX_ITEMS, 1, 30),
                    clamp(json, "daysAhead", DEFAULT_DAYS_AHEAD, 1, 366),
                    "compact".equals(string(json, "style", "large")), bool(json, "highlight", true),
                    time(json, "eveningFrom", DEFAULT_EVENING_FROM), time(json, "morningUntil", DEFAULT_MORNING_UNTIL),
                    bool(json, "showHeading", true));
        }

        private static int clamp(JsonObject json, String key, int fallback, int min, int max) {
            int value = json.get(key) instanceof jakarta.json.JsonNumber number ? number.intValue() : fallback;
            return Math.max(min, Math.min(max, value));
        }

        private static String string(JsonObject json, String key, String fallback) {
            return json.get(key) instanceof JsonString text ? text.getString() : fallback;
        }

        private static boolean bool(JsonObject json, String key, boolean fallback) {
            JsonValue value = json.get(key);
            return value == JsonValue.TRUE || (value != JsonValue.FALSE && fallback);
        }

        private static LocalTime time(JsonObject json, String key, String fallback) {
            try {
                return LocalTime.parse(string(json, key, fallback), HH_MM);
            } catch (DateTimeException e) {
                return LocalTime.parse(fallback, HH_MM);
            }
        }
    }

    /** What the widget shows, computed from data, configuration and time (no drawing). */
    record View(List<UpcomingPickups.Day> days, Optional<Highlight> highlight, LocalDate today, int daysAhead,
            boolean failingWithData, Instant oldestData) {
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject json, RenderContext ctx) {
        draw(g, bounds, json, ctx);
    }

    /**
     * Renders like {@link #render} and returns every text drawn with the room the layout gave it (layout tests:
     * nothing cut where a shorter form exists, the banner names every waste type it is about).
     */
    List<Drawn> draw(Graphics2D g, Rectangle bounds, JsonObject json, RenderContext ctx) {
        Pen pen = new Pen(g);
        Locale locale = ctx.locale();
        Config config = Config.of(json);
        LocalDate today = ctx.today();
        LocalDate last = today.plusDays(config.daysAhead() - 1L);
        // tomorrow is always read: the evening banner needs it even with daysAhead = 1
        LocalDate readTo = last.isAfter(today) ? last : today.plusDays(1);
        WasteData data;
        try {
            data = source.read(today, readTo);
        } catch (RuntimeException e) {
            LOG.warn("Waste widget cannot read its data: {}", e.toString());
            pen.notice(bounds, ctx, NoticeBox.Kind.ERROR, WasteMessages.get(locale, "error.title"),
                    WasteMessages.get(locale, "error.detail"));
            return pen.drawn;
        }
        List<SubscriptionView> enabled = data.enabled();
        List<SubscriptionView> withData = enabled.stream().filter(sub -> sub.state().hasData()).toList();
        reportStalest(withData, ctx);

        List<UpcomingPickups.Day> all = UpcomingPickups.days(data, today, readTo, config.types(), locale);
        if (enabled.isEmpty() && !data.anyManualEntries()) {
            pen.notice(bounds, ctx, NoticeBox.Kind.INFO, WasteMessages.get(locale, "noSources.title"),
                    WasteMessages.get(locale, "noSources.detail"));
            return pen.drawn;
        }
        if (all.isEmpty() && !enabled.isEmpty() && withData.isEmpty()) {
            Optional<SubscriptionView> failing = enabled.stream().filter(sub -> sub.state().failing()).findFirst();
            if (failing.isPresent()) {
                pen.notice(bounds, ctx, NoticeBox.Kind.ERROR, WasteMessages.get(locale, "unreachable.title"),
                        WasteMessages.failure(failing.get().state().lastErrorCode()).get(locale));
            } else {
                pen.notice(bounds, ctx, NoticeBox.Kind.INFO, WasteMessages.get(locale, "loading.title"),
                        WasteMessages.get(locale, "loading.detail"));
            }
            return pen.drawn;
        }
        Optional<Highlight> highlight = config.highlight()
                ? Highlight.at(all, ctx.now().toLocalDateTime(), config.eveningFrom(), config.morningUntil())
                : Optional.empty();
        List<UpcomingPickups.Day> days = all.stream().filter(day -> !day.date().isAfter(last)).toList();
        boolean failingWithData = withData.stream().anyMatch(sub -> sub.state().failing());
        Instant oldest = withData.stream().map(sub -> sub.state().dataTime()).min(Comparator.naturalOrder())
                .orElse(null);
        View view = new View(days, highlight, today, config.daysAhead(), failingWithData, oldest);
        if (config.compact()) {
            paintCompact(pen, bounds, ctx, view);
        } else {
            paintLarge(pen, bounds, ctx, config, view);
        }
        return pen.drawn;
    }

    /** One report for all subscriptions: the one whose data gets stale first. */
    private static void reportStalest(List<SubscriptionView> withData, RenderContext ctx) {
        withData.stream()
                .min(Comparator.comparing((SubscriptionView sub) -> sub.state().dataTime().plus(sub.maxDataAge())))
                .ifPresent(sub -> ctx.reportData(SOURCE_ID, WasteMessages.text("source.label"), sub.state().dataTime(),
                        sub.maxDataAge()));
    }

    // ---- recorded drawing -----------------------------------------------------------------

    /** Which part of the widget a drawn text belongs to. */
    enum Part {
        HEADING, DAY, TYPES, PHRASE, BANNER_TYPES, EMPTY, MORE, FAILING, NOTICE
    }

    /**
     * A text the widget drew.
     *
     * @param x        left edge of the text
     * @param width    drawn width of the text
     * @param left     left edge of the room the layout gave it
     * @param room     width of that room
     * @param types    for {@link Part#TYPES} and {@link Part#BANNER_TYPES}: the items it names
     */
    record Drawn(Part part, String text, int x, int baseline, int width, int left, int room,
            List<UpcomingPickups.Item> types) {

        Drawn {
            types = List.copyOf(types);
        }
    }

    /** Draws texts and remembers them. */
    static final class Pen {

        final Graphics2D g;
        final List<Drawn> drawn = new ArrayList<>();

        Pen(Graphics2D g) {
            this.g = g;
        }

        FontMetrics metrics(Font font) {
            return g.getFontMetrics(font);
        }

        int width(Font font, String text) {
            return TextPainter.width(g.getFontMetrics(font), text);
        }

        void text(Part part, String text, Font font, Color color, int x, int baseline, int left, int room) {
            text(part, text, font, color, x, baseline, left, room, List.of());
        }

        void text(Part part, String text, Font font, Color color, int x, int baseline, int left, int room,
                List<UpcomingPickups.Item> types) {
            if (text.isEmpty()) {
                return;
            }
            g.setFont(font);
            g.setColor(color);
            TextPainter.drawString(g, text, x, baseline);
            drawn.add(new Drawn(part, text, x, baseline, width(font, text), left, room, types));
        }

        /** A notice box (it wraps its texts itself); recorded with its title. */
        void notice(Rectangle bounds, RenderContext ctx, NoticeBox.Kind kind, String title, String detail) {
            NoticeBox.paint(g, bounds, ctx, kind, title, detail);
            drawn.add(new Drawn(Part.NOTICE, title, bounds.x, bounds.y, 0, bounds.x, bounds.width, List.of()));
        }
    }

    /** Index of the first (longest) form that is at most {@code width} wide, or -1. */
    static int firstFit(List<String> forms, FontMetrics metrics, int width) {
        for (int i = 0; i < forms.size(); i++) {
            if (TextPainter.width(metrics, forms.get(i)) <= width) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The items' text in the room: all full names, else all short names ("Gelb, Rest"), else, only if an item has
     * no shorter form (an own label), the short names cut with "…"; {@code ""} if not even that fits.
     */
    static String typesText(UpcomingPickups.Day day, FontMetrics metrics, int room) {
        int fit = firstFit(List.of(day.labels(), day.shortLabels()), metrics, room);
        if (fit >= 0) {
            return fit == 0 ? day.labels() : day.shortLabels();
        }
        return TextPainter.ellipsize(day.shortLabels(), metrics, room);
    }

    private static List<WasteType> typesOf(UpcomingPickups.Day day) {
        return day.items().stream().map(UpcomingPickups.Item::type).distinct().toList();
    }

    /** Width of {@code count} icons of {@code size} with their gaps (including the gap after the last). */
    private static int iconsWidth(int count, int size, RenderContext ctx) {
        return count * (size + ctx.px(6));
    }

    private static void paintIcons(Graphics2D g, List<WasteType> types, int x, int top, int size,
            RenderContext ctx, boolean onBlack) {
        for (WasteType type : types) {
            if (onBlack) {
                g.setColor(ctx.palette().white());
                int arc = ctx.px(10);
                g.fillRoundRect(x, top, size, size, arc, arc);
                WasteIcons.paint(g, type, x + size / 10, top + size / 10, size - 2 * (size / 10), ctx.palette());
            } else {
                WasteIcons.paint(g, type, x, top, size, ctx.palette());
            }
            x += size + ctx.px(6);
        }
    }

    // ---- large ----------------------------------------------------------------------------

    static void paintLarge(Pen pen, Rectangle bounds, RenderContext ctx, Config config, View view) {
        Graphics2D g = pen.g;
        Locale locale = ctx.locale();
        Font regular = ctx.fonts().regular(ctx.px(30));
        Font bold = ctx.fonts().bold(ctx.px(30));
        FontMetrics regularMetrics = g.getFontMetrics(regular);
        FontMetrics boldMetrics = g.getFontMetrics(bold);
        int lineHeight = Math.max(regularMetrics.getHeight(), boldMetrics.getHeight());
        int rowHeight = Math.max(lineHeight, ctx.px(44));
        int gap = ctx.px(10);
        int y = bounds.y;
        int bottom = bounds.y + bounds.height;

        // the warning line under the list takes its room first
        Font small = ctx.fonts().regular(ctx.px(22));
        FontMetrics smallMetrics = g.getFontMetrics(small);
        if (view.failingWithData() && bottom - smallMetrics.getHeight() - gap >= y + rowHeight) {
            bottom -= smallMetrics.getHeight() + gap / 2;
            paintFailing(pen, bounds.x, bottom + gap / 2, bounds.width, small, ctx, view);
        }

        Highlight highlight = view.highlight().orElse(null);
        BannerLayout banner = highlight == null ? null
                : bannerLayout(pen, bounds.width, ctx, highlight, bold, regular);
        if (banner != null && y + banner.height() > bottom) {
            // too flat for the banner: the compact form (one or two lines) in the whole widget
            paintCompact(pen, bounds, ctx, view);
            return;
        }
        List<UpcomingPickups.Day> rows = new ArrayList<>(view.days());
        if (highlight != null) {
            // the banner shows the kerbside items of its day; the rest of that day (hazardous, other) stays a row
            rows.replaceAll(day -> day.date().equals(highlight.day().date())
                    ? new UpcomingPickups.Day(day.date(), day.items().stream()
                            .filter(item -> !highlight.day().items().contains(item)).toList())
                    : day);
            rows.removeIf(day -> day.items().isEmpty());
        }
        List<UpcomingPickups.Day> limited = rows.subList(0, Math.min(rows.size(), config.maxItems()));
        RowPlan plan = limited.isEmpty() ? null
                : planRows(pen, limited, bounds.width, rowHeight, lineHeight, view.today(), ctx, regular, bold);
        if (banner == null && plan != null && plan.stacked() && y + plan.rowHeight() > bottom) {
            // not even one row fits the narrow widget: the compact form shows the next day whole
            paintCompact(pen, bounds, ctx, view);
            return;
        }

        if (config.showHeading()) {
            Font headingFont = ctx.fonts().bold(ctx.px(34));
            FontMetrics headingMetrics = g.getFontMetrics(headingFont);
            int headingHeight = headingMetrics.getHeight() + ctx.px(2) + gap;
            int next = banner != null ? banner.height() : plan != null ? plan.rowHeight() : lineHeight;
            String heading = WasteMessages.get(locale, "heading");
            // the heading is a nicety: shown whole or not at all
            if (y + headingHeight + next <= bottom && TextPainter.width(headingMetrics, heading) <= bounds.width) {
                pen.text(Part.HEADING, heading, headingFont, ctx.palette().black(), bounds.x,
                        y + headingMetrics.getAscent(), bounds.x, bounds.width);
                y += headingMetrics.getHeight();
                g.setColor(ctx.palette().medium());
                g.fillRect(bounds.x, y, bounds.width, ctx.px(2));
                y += ctx.px(2) + gap;
            }
        }

        if (banner != null) {
            paintBanner(pen, new Rectangle(bounds.x, y, bounds.width, banner.height()), ctx, highlight, banner);
            y += banner.height() + gap;
        }

        if (limited.isEmpty()) {
            if (banner == null) {
                paintEmpty(pen, new Rectangle(bounds.x, y, bounds.width, bottom - y),
                        List.of(regular, ctx.fonts().regular(ctx.px(24))), false, ctx,
                        view);
            }
            return;
        }
        int height = plan.rowHeight();
        int fit = 0;
        while (fit < limited.size() && y + (fit + 1) * (height + gap) - gap <= bottom) {
            fit++;
        }
        if (fit > 0 && fit < limited.size()) {
            // the day labels only need to fit the rows that are shown
            RowPlan visible = planRows(pen, limited.subList(0, fit), bounds.width, rowHeight, lineHeight,
                    view.today(), ctx, regular, bold);
            if (visible.rowHeight() == height) {
                plan = visible;
            }
        }
        // room for the "+ N weitere" line when rows are cut by the space, but never below two rows of two lines
        if (fit < limited.size() && fit > (plan.stacked() ? 2 : 1) && y + fit * (height + gap) + lineHeight > bottom) {
            fit--;
        }
        for (int i = 0; i < fit; i++) {
            UpcomingPickups.Day day = limited.get(i);
            if (plan.stacked()) {
                paintStackedRow(pen, bounds.x, y, bounds.width, plan, day, view.today(), ctx, regular, bold);
            } else {
                paintRow(pen, bounds.x, y, bounds.width, plan, day, view.today(), ctx, regular, bold);
            }
            y += height + gap;
        }
        int hidden = limited.size() - fit;
        if (hidden > 0 && y + lineHeight <= bottom) {
            List<String> forms = List.of(WasteMessages.get(locale, "more", Integer.toString(hidden)),
                    WasteMessages.get(locale, "more.short", Integer.toString(hidden)));
            int form = firstFit(forms, regularMetrics, bounds.width);
            if (form >= 0) {
                pen.text(Part.MORE, forms.get(form), regular, ctx.palette().dark(), bounds.x,
                        y + regularMetrics.getAscent(), bounds.x, bounds.width);
            }
        }
    }

    /**
     * How the day rows are laid out: one line per day (day label, icons, names) with the day labels in form
     * {@code dayLevel} of {@link WasteMessages#dayForms} for all rows, or, if not even the shortest day labels leave
     * room for the short names, two lines per day ({@code stacked}: the day, then icons and names).
     */
    record RowPlan(boolean stacked, int dayLevel, int labelWidth, int rowHeight, int iconSize, int lineHeight) {
    }

    private static Font dayFont(UpcomingPickups.Day day, LocalDate today, Font regular, Font bold) {
        return !day.date().isAfter(today.plusDays(1)) ? bold : regular;
    }

    private static String dayForm(UpcomingPickups.Day day, LocalDate today, Locale locale, int level) {
        List<String> forms = WasteMessages.dayForms(day.date(), today, locale);
        return forms.get(Math.min(level, forms.size() - 1));
    }

    static RowPlan planRows(Pen pen, List<UpcomingPickups.Day> rows, int width, int rowHeight, int lineHeight,
            LocalDate today, RenderContext ctx, Font regular, Font bold) {
        Locale locale = ctx.locale();
        int iconSize = rowHeight;
        for (int level = 0; level < 3; level++) {
            int labelWidth = 0;
            for (UpcomingPickups.Day day : rows) {
                labelWidth = Math.max(labelWidth, pen.width(dayFont(day, today, regular, bold),
                        dayForm(day, today, locale, level)));
            }
            boolean fits = true;
            for (UpcomingPickups.Day day : rows) {
                int room = width - labelWidth - ctx.px(14) - iconsWidth(typesOf(day).size(), iconSize, ctx);
                if (pen.width(dayFont(day, today, regular, bold), leastNames(day)) > room) {
                    fits = false;
                    break;
                }
            }
            if (fits) {
                return new RowPlan(false, level, labelWidth, rowHeight, iconSize, lineHeight);
            }
        }
        return new RowPlan(true, 0, 0, lineHeight + ctx.px(4) + rowHeight, iconSize, lineHeight);
    }

    /**
     * The least a row must be able to show: the short names, an own label (no shorter form) at least with its first
     * word ("Wertstoffhof…"), so a long own label does not shorten the day labels of all rows.
     */
    static String leastNames(UpcomingPickups.Day day) {
        List<String> names = new ArrayList<>();
        for (UpcomingPickups.Item item : day.items()) {
            String[] words = item.shortLabel().strip().split("\\s+");
            names.add(item.hasShortForm() || words.length == 1 ? item.shortLabel() : words[0] + "…");
        }
        return String.join(", ", names);
    }

    private static void paintRow(Pen pen, int left, int top, int width, RowPlan plan, UpcomingPickups.Day day,
            LocalDate today, RenderContext ctx, Font regular, Font bold) {
        boolean soon = !day.date().isAfter(today.plusDays(1));
        Font font = soon ? bold : regular;
        FontMetrics metrics = pen.metrics(font);
        int baseline = top + (plan.rowHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
        pen.text(Part.DAY, dayForm(day, today, ctx.locale(), plan.dayLevel()), font,
                soon ? ctx.palette().black() : ctx.palette().dark(), left, baseline, left, plan.labelWidth());
        int right = left + width;
        int x = left + plan.labelWidth() + ctx.px(14);
        List<WasteType> types = typesOf(day);
        paintIcons(pen.g, types, x, top, plan.iconSize(), ctx, false);
        x += iconsWidth(types.size(), plan.iconSize(), ctx);
        pen.text(Part.TYPES, typesText(day, metrics, right - x), font, ctx.palette().black(), x, baseline, x,
                right - x, day.items());
    }

    /** Two lines: the day label (the longest form that fits), then the icons and the names. */
    private static void paintStackedRow(Pen pen, int left, int top, int width, RowPlan plan, UpcomingPickups.Day day,
            LocalDate today, RenderContext ctx, Font regular, Font bold) {
        boolean soon = !day.date().isAfter(today.plusDays(1));
        Font font = soon ? bold : regular;
        FontMetrics metrics = pen.metrics(font);
        List<String> forms = WasteMessages.dayForms(day.date(), today, ctx.locale());
        int form = Math.max(0, firstFit(forms, metrics, width));
        pen.text(Part.DAY, forms.get(form), font, soon ? ctx.palette().black() : ctx.palette().dark(), left,
                top + metrics.getAscent(), left, width);
        int lineTop = top + plan.lineHeight() + ctx.px(4);
        int size = plan.iconSize();
        int baseline = lineTop + (size - metrics.getHeight()) / 2 + metrics.getAscent();
        List<WasteType> types = typesOf(day);
        int iconsWidth = iconsWidth(types.size(), size, ctx);
        int room = width - iconsWidth;
        boolean icons = TextPainter.width(metrics, day.shortLabels()) <= room
                || TextPainter.width(metrics, day.shortLabels()) > width;
        int x = left;
        if (icons) {
            paintIcons(pen.g, types, x, lineTop, size, ctx, false);
            x += iconsWidth;
        }
        pen.text(Part.TYPES, typesText(day, metrics, left + width - x), font, ctx.palette().black(), x, baseline, x,
                left + width - x, day.items());
    }

    /**
     * The banner's lines: what to do (the long or the short phrase), then the icons and the names of what to put
     * out (full names, short names, short names over several lines; the names are never dropped).
     */
    record BannerLayout(String phrase, Font phraseFont, boolean icons, int iconSize, List<String> typeLines,
            Font typeFont, int height) {
    }

    static BannerLayout bannerLayout(Pen pen, int width, RenderContext ctx, Highlight highlight, Font bold,
            Font regular) {
        Locale locale = ctx.locale();
        int pad = ctx.px(12);
        int inner = Math.max(1, width - 2 * pad);
        FontMetrics boldMetrics = pen.metrics(bold);
        List<String> phrases = phrases(highlight, locale);
        int phraseForm = firstFit(phrases, boldMetrics, inner);
        String phrase = phrases.get(phraseForm < 0 ? phrases.size() - 1 : phraseForm);
        Font phraseFont = phraseForm >= 0 ? bold
                : TextPainter.fit(pen.g, bold, phrase, inner, bold.getSize2D(), bold.getSize2D() * 0.7f);
        int iconSize = Math.max(pen.metrics(regular).getHeight(), ctx.px(44));
        UpcomingPickups.Day day = highlight.day();
        int iconsWidth = iconsWidth(typesOf(day).size(), iconSize, ctx);
        int room = inner - iconsWidth;
        boolean icons = true;
        List<String> lines;
        if (TextPainter.width(boldMetrics, day.labels()) <= room) {
            lines = List.of(day.labels());
        } else if (TextPainter.width(boldMetrics, day.shortLabels()) <= room) {
            lines = List.of(day.shortLabels());
        } else {
            lines = room >= ctx.px(60) ? byItem(day, boldMetrics, room) : null;
            if (lines == null) {
                icons = false;
                lines = byItem(day, boldMetrics, inner);
                if (lines == null) {
                    lines = TextPainter.wrap(day.shortLabels(), boldMetrics, inner, locale);
                }
            }
        }
        int typesHeight = Math.max(icons ? iconSize : 0, lines.size() * boldMetrics.getHeight());
        int height = pad + pen.metrics(phraseFont).getHeight() + ctx.px(6) + typesHeight + pad;
        return new BannerLayout(phrase, phraseFont, icons, iconSize, lines, bold, height);
    }

    /** The short names over lines of at most {@code room}, every name whole ("Rest," / "Gelb"); null if one does not fit. */
    private static List<String> byItem(UpcomingPickups.Day day, FontMetrics metrics, int room) {
        List<String> lines = new ArrayList<>();
        String line = "";
        List<UpcomingPickups.Item> items = day.items();
        for (int i = 0; i < items.size(); i++) {
            String name = items.get(i).shortLabel() + (i < items.size() - 1 ? "," : "");
            String candidate = line.isEmpty() ? name : line + " " + name;
            if (TextPainter.width(metrics, candidate) <= room) {
                line = candidate;
            } else {
                if (TextPainter.width(metrics, name) > room) {
                    return null;
                }
                lines.add(line);
                line = name;
            }
        }
        if (!line.isEmpty()) {
            lines.add(line);
        }
        return lines;
    }

    private static List<String> phrases(Highlight highlight, Locale locale) {
        String key = highlight.when() == Highlight.When.EVENING ? "highlight.evening" : "highlight.morning";
        return List.of(WasteMessages.get(locale, key), WasteMessages.get(locale, key + ".short"));
    }

    /** The black "put it out" banner: what to do (bold), then icons on white tiles and the names. */
    private static void paintBanner(Pen pen, Rectangle area, RenderContext ctx, Highlight highlight,
            BannerLayout layout) {
        Graphics2D g = pen.g;
        int pad = ctx.px(12);
        int arc = ctx.px(14);
        g.setColor(ctx.palette().black());
        g.fillRoundRect(area.x, area.y, area.width, area.height, arc, arc);
        int inner = area.width - 2 * pad;
        FontMetrics phraseMetrics = pen.metrics(layout.phraseFont());
        pen.text(Part.PHRASE, layout.phrase(), layout.phraseFont(), ctx.palette().white(), area.x + pad,
                area.y + pad + phraseMetrics.getAscent(), area.x + pad, inner);
        int rowTop = area.y + pad + phraseMetrics.getHeight() + ctx.px(6);
        int x = area.x + pad;
        List<WasteType> types = typesOf(highlight.day());
        FontMetrics typeMetrics = pen.metrics(layout.typeFont());
        int textHeight = layout.typeLines().size() * typeMetrics.getHeight();
        int typesHeight = Math.max(layout.icons() ? layout.iconSize() : 0, textHeight);
        if (layout.icons()) {
            paintIcons(g, types, x, rowTop + (typesHeight - layout.iconSize()) / 2, layout.iconSize(), ctx, true);
            x += iconsWidth(types.size(), layout.iconSize(), ctx);
        }
        int y = rowTop + (typesHeight - textHeight) / 2;
        int room = area.x + area.width - pad - x;
        for (String line : layout.typeLines()) {
            pen.text(Part.BANNER_TYPES, line, layout.typeFont(), ctx.palette().white(), x,
                    y + typeMetrics.getAscent(), x, room, highlight.day().items());
            y += typeMetrics.getHeight();
        }
    }

    /** The warning line under the list: "⚠ Abfuhrkalender: Stand Mo 21.12. 05:00", shorter forms when narrow. */
    private static void paintFailing(Pen pen, int x, int top, int width, Font font, RenderContext ctx, View view) {
        FontMetrics metrics = pen.metrics(font);
        int sign = metrics.getAscent();
        NoticeBox.paintWarningSign(pen.g, x, top + (metrics.getHeight() - sign) / 2, sign, ctx);
        Locale locale = ctx.locale();
        List<String> forms = new ArrayList<>();
        if (view.oldestData() == null) {
            forms.add(WasteMessages.get(locale, "failing", "?"));
        } else {
            LocalDate date = view.oldestData().atZone(ctx.zone()).toLocalDate();
            String time = view.oldestData().atZone(ctx.zone()).toLocalTime().format(HH_MM);
            String full = WasteMessages.dateShort(date, locale) + " " + time;
            String numeric = WasteMessages.dateNumeric(date, locale) + " " + time;
            forms.add(WasteMessages.get(locale, "failing", full));
            forms.add(WasteMessages.get(locale, "failing.short", full));
            forms.add(WasteMessages.get(locale, "failing.short", numeric));
            forms.add(numeric);
        }
        int left = x + sign + ctx.px(8);
        int room = Math.max(1, width - sign - ctx.px(8));
        int form = firstFit(forms, metrics, room);
        if (form >= 0) {
            pen.text(Part.FAILING, forms.get(form), font, ctx.palette().dark(), left, top + metrics.getAscent(), left,
                    room);
        }
    }

    // ---- empty ----------------------------------------------------------------------------

    /**
     * The empty text, wrapped at word boundaries: the first of its forms ("Keine Abholung in den nächsten 21 Tagen",
     * "Keine Abholung bis 10.01.", "Keine Abholung") that fits the area, in the first of {@code fonts} that allows it.
     */
    static void paintEmpty(Pen pen, Rectangle area, List<Font> fonts, boolean center, RenderContext ctx,
            View view) {
        List<String> forms = emptyForms(view, ctx.locale());
        // more information beats a bigger font: each form in every font before the next shorter form
        for (String form : forms) {
            for (Font font : fonts) {
                FontMetrics metrics = pen.metrics(font);
                List<String> lines = TextPainter.wrap(form, metrics, area.width, (Hyphenator) null);
                boolean whole = String.join(" ", lines).equals(String.join(" ", form.strip().split("\\s+")));
                if (whole && lines.size() * metrics.getHeight() <= area.height) {
                    int y = area.y + (center ? (area.height - lines.size() * metrics.getHeight()) / 2 : 0);
                    for (String line : lines) {
                        pen.text(Part.EMPTY, line, font, ctx.palette().dark(), area.x, y + metrics.getAscent(),
                                area.x, area.width);
                        y += metrics.getHeight();
                    }
                    return;
                }
            }
        }
        // far below the smallest grid size: the shortest form on one line, cut if it must be
        Font font = fonts.getLast();
        FontMetrics metrics = pen.metrics(font);
        if (metrics.getHeight() <= area.height) {
            pen.text(Part.EMPTY, TextPainter.ellipsize(forms.getLast(), metrics, area.width), font,
                    ctx.palette().dark(), area.x, area.y + metrics.getAscent(), area.x, area.width);
        }
    }

    static List<String> emptyForms(View view, Locale locale) {
        if (view.daysAhead() == 1) {
            return List.of(WasteMessages.get(locale, "empty.one"));
        }
        LocalDate last = view.today().plusDays(view.daysAhead() - 1L);
        return List.of(WasteMessages.get(locale, "empty", Integer.toString(view.daysAhead())),
                WasteMessages.get(locale, "empty.until", WasteMessages.dateNumeric(last, locale)),
                WasteMessages.get(locale, "empty.short"));
    }

    // ---- compact --------------------------------------------------------------------------

    /**
     * One compact form: the lead (what to do, or the day; {@code null}: none) followed by ":" and the names
     * ({@code names}: 0 full, 1 short, 2 short over several lines, every name whole), on one line or on several
     * lines (lead first, smaller font if the widget is flat), with or without the icons on the left.
     */
    private record CompactForm(boolean icons, String lead, int names, boolean multi) {
    }

    /**
     * The banner (black, white text) or the next pickup day in a flat widget. Degrades through whole forms: the
     * long and the short phrase (or the day forms), the full and the short names, one line then several lines, with
     * then without icons; the banner finally shows the names alone (they matter more than the phrase, the black
     * banner says "put it out" on its own). Nothing is cut except an own label without a shorter form as the very
     * last resort.
     */
    static void paintCompact(Pen pen, Rectangle bounds, RenderContext ctx, View view) {
        Graphics2D g = pen.g;
        Locale locale = ctx.locale();
        int vpad = ctx.px(4);
        int oneSize = Math.max(8, Math.min(ctx.px(32), (int) Math.round(bounds.height * 0.5)));
        int multiSize = -1;
        for (int size = Math.min(ctx.px(32), Math.max(8, bounds.height)); size >= Math.max(8, ctx.px(18)); size--) {
            if (2 * g.getFontMetrics(ctx.fonts().bold(size)).getHeight() <= bounds.height - 2 * vpad) {
                multiSize = size;
                break;
            }
        }
        List<Font> emptyFonts = new ArrayList<>(List.of(ctx.fonts().regular(oneSize)));
        if (multiSize > 0 && multiSize != oneSize) {
            emptyFonts.add(ctx.fonts().regular(multiSize));
        }
        boolean banner = view.highlight().isPresent();
        if (!banner && view.days().isEmpty()) {
            paintEmpty(pen, new Rectangle(bounds.x, bounds.y + vpad, bounds.width, bounds.height - 2 * vpad),
                    emptyFonts, true, ctx, view);
            return;
        }
        UpcomingPickups.Day day = banner ? view.highlight().get().day() : view.days().getFirst();
        List<String> leads = banner ? phrases(view.highlight().get(), locale)
                : WasteMessages.dayForms(day.date(), view.today(), locale);
        int pad = banner ? ctx.px(10) : 0;
        if (banner) {
            g.setColor(ctx.palette().black());
            int arc = ctx.px(14);
            g.fillRoundRect(bounds.x, bounds.y, bounds.width, bounds.height, arc, arc);
        }
        int left = bounds.x + pad;
        int inner = bounds.width - 2 * pad;
        List<WasteType> types = typesOf(day);
        int iconSize = Math.max(1, Math.min(bounds.height - 2 * vpad, ctx.px(44)));
        int iconsWidth = iconsWidth(types.size(), iconSize, ctx) + ctx.px(4);

        // one line with icons; several lines with icons before one line without them when the widget is tall
        // enough for several lines in the same font
        List<List<Boolean>> passes = multiSize == oneSize
                ? List.of(List.of(false, true), List.of(true, true), List.of(false, false), List.of(true, false))
                : List.of(List.of(false, true), List.of(false, false), List.of(true, true), List.of(true, false));
        List<CompactForm> candidates = new ArrayList<>();
        for (List<Boolean> pass : passes) {
            boolean multi = pass.get(0);
            boolean icons = pass.get(1);
            for (String lead : leads) {
                for (int names = 0; names <= (multi ? 2 : 1); names++) {
                    candidates.add(new CompactForm(icons, lead, names, multi));
                }
            }
        }
        for (boolean multi : List.of(false, true)) {
            for (boolean icons : List.of(true, false)) {
                for (int names = multi ? 2 : 0; names <= (multi ? 2 : 1); names++) {
                    candidates.add(new CompactForm(icons, null, names, multi));
                }
            }
        }
        if (multiSize < 0) {
            candidates.removeIf(CompactForm::multi);
        }
        Font oneBold = ctx.fonts().bold(oneSize);
        Font oneNames = banner ? oneBold : ctx.fonts().regular(oneSize);
        Font multiBold = multiSize > 0 ? ctx.fonts().bold(multiSize) : oneBold;
        Font multiNames = banner ? multiBold : multiSize > 0 ? ctx.fonts().regular(multiSize) : oneNames;
        CompactForm chosen = null;
        List<String> chosenLines = null;
        for (CompactForm form : candidates) {
            Font leadFont = form.multi() ? multiBold : oneBold;
            Font namesFont = form.multi() ? multiNames : oneNames;
            int room = inner - (form.icons() ? iconsWidth : 0);
            List<String> lines = compactLines(pen, form, day, leadFont, namesFont, room);
            int maxLines = form.multi()
                    ? (bounds.height - 2 * vpad) / Math.max(1, pen.metrics(multiBold).getHeight()) : 1;
            if (lines != null && lines.size() <= Math.max(1, maxLines)) {
                chosen = form;
                chosenLines = lines;
                break;
            }
        }
        boolean cut = chosen == null;
        if (cut) {
            // an own label without a shorter form that is too long even alone: cut with "…" as the last resort
            chosen = new CompactForm(false, null, 1, false);
        }
        Font leadFont = chosen.multi() ? multiBold : oneBold;
        Font namesFont = chosen.multi() ? multiNames : oneNames;
        Color color = banner ? ctx.palette().white() : ctx.palette().black();
        Part leadPart = banner ? Part.PHRASE : Part.DAY;
        Part namesPart = banner ? Part.BANNER_TYPES : Part.TYPES;
        int x = left;
        if (chosen.icons()) {
            paintIcons(g, types, x, bounds.y + (bounds.height - iconSize) / 2, iconSize, ctx, banner);
            x += iconsWidth;
        }
        int room = left + inner - x;
        FontMetrics leadMetrics = pen.metrics(leadFont);
        FontMetrics namesMetrics = pen.metrics(namesFont);
        if (cut) {
            int baseline = bounds.y + (bounds.height - namesMetrics.getHeight()) / 2 + namesMetrics.getAscent();
            pen.text(namesPart, TextPainter.ellipsize(day.shortLabels(), namesMetrics, room), namesFont, color, x,
                    baseline, x, room, day.items());
            return;
        }
        if (!chosen.multi()) {
            int baseline = bounds.y + (bounds.height - leadMetrics.getHeight()) / 2 + leadMetrics.getAscent();
            String names = chosenLines.getFirst();
            if (chosen.lead() != null) {
                String lead = chosen.lead() + ":";
                pen.text(leadPart, lead, leadFont, color, x, baseline, x, room);
                int used = pen.width(leadFont, lead) + pen.width(namesFont, " ");
                x += used;
                room -= used;
                names = names.substring(lead.length() + 1);
            }
            pen.text(namesPart, names, namesFont, color, x, baseline, x, room, day.items());
            return;
        }
        int block = 0;
        for (int i = 0; i < chosenLines.size(); i++) {
            block += (i == 0 && chosen.lead() != null ? leadMetrics : namesMetrics).getHeight();
        }
        int top = bounds.y + (bounds.height - block) / 2;
        for (int i = 0; i < chosenLines.size(); i++) {
            boolean lead = i == 0 && chosen.lead() != null;
            FontMetrics metrics = lead ? leadMetrics : namesMetrics;
            if (lead) {
                pen.text(leadPart, chosenLines.get(i), leadFont, color, x, top + metrics.getAscent(), x, room);
            } else {
                pen.text(namesPart, chosenLines.get(i), namesFont, color, x, top + metrics.getAscent(), x, room,
                        day.items());
            }
            top += metrics.getHeight();
        }
    }

    /**
     * The lines of a compact form if every line fits {@code room}, else {@code null}. One line: "lead: names";
     * several lines: "lead:" (if any), then the names on one line or (form 2) over lines by name.
     */
    private static List<String> compactLines(Pen pen, CompactForm form, UpcomingPickups.Day day, Font leadFont,
            Font namesFont, int room) {
        String names = form.names() == 0 ? day.labels() : day.shortLabels();
        String lead = form.lead() == null ? null : form.lead() + ":";
        if (!form.multi()) {
            int need = (lead == null ? 0 : pen.width(leadFont, lead) + pen.width(namesFont, " "))
                    + pen.width(namesFont, names);
            return need <= room ? List.of(lead == null ? names : lead + " " + names) : null;
        }
        List<String> lines = new ArrayList<>();
        if (lead != null) {
            if (pen.width(leadFont, lead) > room) {
                return null;
            }
            lines.add(lead);
        }
        if (form.names() == 2) {
            List<String> byName = byItem(day, pen.metrics(namesFont), room);
            if (byName == null) {
                return null;
            }
            lines.addAll(byName);
        } else {
            if (pen.width(namesFont, names) > room) {
                return null;
            }
            lines.add(names);
        }
        return lines;
    }

    // ---- texts ----------------------------------------------------------------------------

    static String dayLabel(UpcomingPickups.Day day, LocalDate today, Locale locale) {
        return WasteMessages.relativeDay(day.date(), today, locale);
    }

    static String emptyText(View view, Locale locale) {
        return emptyForms(view, locale).getFirst();
    }
}
