package dev.inkboard.transit.widget;

import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigField;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.PersonMarkers;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.commute.CommuteBoard;
import dev.inkboard.transit.commute.CommuteView;
import dev.inkboard.transit.commute.CommuteWindows;
import dev.inkboard.transit.commute.LeaveInfo;
import dev.inkboard.transit.commute.WindowLabels;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.runtime.TransitSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * {@code transit.departures}: the departure boards of the chosen commutes. Per commute a header (person markers,
 * name, stale marker) and rows: planned time, delay, line, direction, platform (inverted when changed) and "leave
 * in X min" (departure − walking time − now). Direction ({@code showDestination}) and "leave in" ({@code
 * showLeaveIn}) can be switched off; then the platform moves to the right edge, which keeps a half-width board
 * readable (two boards side by side). Cancelled departures stay and are struck through. Outside the
 * windows the widget is empty or shows a compact "next: Mon 06:30" line per commute. A provider failure without
 * data is an error box, old data gets a stale marker (and the footer's, via {@link RenderContext#reportData}).
 * The provider's attribution is the last line.
 *
 * <p>Reads only the cache ({@link TransitSource}): rendering never waits for the network. Deterministic for a
 * given clock and cache state.
 */
@ApplicationScoped
public class DeparturesWidget implements WidgetType {

    public static final String ID = "transit.departures";
    /** Source id of the footer's stale marker. */
    public static final String SOURCE_ID = "transit";
    /** Data older than this gets the footer's stale marker (cache TTL 60 s + prefetch period 30 s + slack). */
    public static final Duration EXPECTED_MAX_AGE = Duration.ofMinutes(5);
    /** The widget's own stale marker in the header: data at least this old (or the last fetch failed). */
    static final Duration STALE_AFTER = Duration.ofMinutes(3);

    @Inject
    TransitSource source;

    public DeparturesWidget() {
    }

    public DeparturesWidget(TransitSource source) {
        this.source = source;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return TransitMessages.text("widget.departures.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(4, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 4);
    }

    @Override
    public ConfigSchema configSchema() {
        List<ConfigOption> options = new ArrayList<>();
        try {
            for (CommuteRecord commute : source.commutes()) {
                options.add(ConfigOption.of(Long.toString(commute.id()), commute.name(), commute.name()));
            }
        } catch (RuntimeException e) {
            // the editor still works with an empty list; rendering reports the database problem itself
        }
        return ConfigSchema.builder()
                .multiSelect("commutes", TransitMessages.text("config.commutes"), List.of(), options)
                .persons("persons", TransitMessages.text("config.persons"), ConfigField.EmptyMeans.ALL, true)
                .bool("includeShared", TransitMessages.text("config.includeShared"), true)
                .integer("maxRows", TransitMessages.text("config.maxRows"), 0, 0, 20)
                .bool("showInLeadTime", TransitMessages.text("config.showInLeadTime"), false)
                .select("outside", TransitMessages.text("config.outside"), "next", List.of(
                        option("next", "config.outside.next"), option("empty", "config.outside.empty")))
                .select("style", TransitMessages.text("config.style"), "compact", List.of(
                        option("compact", "config.style.compact"), option("large", "config.style.large")))
                .bool("showPersonMarker", TransitMessages.text("config.showPersonMarker"), true)
                .bool("showLeaveIn", TransitMessages.text("config.showLeaveIn"), true)
                .bool("showDestination", TransitMessages.text("config.showDestination"), true)
                .build();
    }

    private static ConfigOption option(String value, String key) {
        return new ConfigOption(value, TransitMessages.text(key));
    }

    /** One commute on the widget: a board (inside a window or lead time) or the compact "next" line. */
    private record Section(CommuteRecord commute, CommuteView view, boolean board) {
    }

    /** Which optional row texts are drawn ({@code showLeaveIn}, {@code showDestination}). */
    record RowOptions(boolean leaveIn, boolean destination) {

        static final RowOptions ALL = new RowOptions(true, true);

        static RowOptions of(JsonObject config) {
            return new RowOptions(flag(config, "showLeaveIn"), flag(config, "showDestination"));
        }

        private static boolean flag(JsonObject config, String key) {
            return config.get(key) == null || config.get(key).getValueType() != JsonValue.ValueType.FALSE;
        }
    }

    /** Sizes of one style, in pixels of the target. */
    private record Style(Font regular, Font bold, Font small, int rowHeight, int gap, int marker) {
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        Locale locale = ctx.locale();
        List<CommuteRecord> all = source.commutes();
        if (all.isEmpty()) {
            NoticeBox.paintInfo(g, bounds, ctx, TransitMessages.get(locale, "noCommutes.title"),
                    TransitMessages.get(locale, "noCommutes.detail"));
            return;
        }
        List<CommuteRecord> chosen = select(all, config);
        if (chosen.isEmpty()) {
            NoticeBox.paintInfo(g, bounds, ctx, TransitMessages.get(locale, "noMatch.title"),
                    TransitMessages.get(locale, "noMatch.detail"));
            return;
        }
        // the board appears inside the windows; with showInLeadTime already in the lead time before them (the
        // prefetch fetches then anyway). Outside both nothing is fetched, so there is no board to show.
        boolean showInLeadTime = config.getBoolean("showInLeadTime");
        boolean showNext = "next".equals(config.getString("outside"));
        ZoneId zone = ctx.zone();
        Instant now = ctx.clock().instant();
        List<Section> sections = new ArrayList<>();
        for (CommuteRecord commute : chosen) {
            CommuteView view = source.view(commute, zone, now);
            boolean board = view instanceof CommuteView.Board b && (b.active() || showInLeadTime);
            if (board || showNext) {
                sections.add(new Section(commute, view, board));
            }
        }
        if (sections.isEmpty()) {
            return; // outside all windows, configured to stay empty
        }
        Style style = style(config, ctx);
        g.setColor(ctx.palette().white());
        g.fill(bounds);

        Set<String> attributions = new LinkedHashSet<>();
        for (Section section : sections) {
            if (section.view() instanceof CommuteView.Board board && section.board()) {
                if (board.attribution() != null) {
                    attributions.add(attribution(board.attribution(), ctx.locale()));
                }
                DepartureSnapshot snapshot = board.snapshot();
                if (snapshot.hasData()) {
                    ctx.reportData(SOURCE_ID, TransitMessages.text("source.label"), snapshot.fetchedAt(),
                            EXPECTED_MAX_AGE);
                }
            }
        }
        Rectangle area = new Rectangle(bounds);
        if (!attributions.isEmpty()) {
            area = paintAttribution(g, bounds, ctx, String.join(" · ", attributions));
        }
        int configuredRows = config.getInt("maxRows");
        boolean markers = config.getBoolean("showPersonMarker");
        RowOptions options = RowOptions.of(config);
        int[] rows = plan(sections, configuredRows, area.height, style);
        int y = area.y;
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            if (rows[i] < 0) {
                break; // no room left
            }
            if (!section.board()) {
                paintNextLine(g, new Rectangle(area.x, y, area.width, style.rowHeight()), section, ctx, style,
                        markers);
                y += style.rowHeight() + style.gap();
                continue;
            }
            int height = style.rowHeight() * (1 + rows[i]);
            paintBoard(g, new Rectangle(area.x, y, area.width, height), section, rows[i], ctx, style, markers,
                    options);
            y += height + style.gap();
        }
    }

    /**
     * Rows per section so everything fits {@code height}: each board shows its wanted rows (commute or widget
     * setting), reduced one by one from the largest down to one; sections that still do not fit get {@code -1}.
     */
    private static int[] plan(List<Section> sections, int configuredRows, int height, Style style) {
        int[] rows = new int[sections.size()];
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            rows[i] = section.board() ? Math.max(1, wanted(section, configuredRows)) : 0;
        }
        while (needed(rows, sections, style) > height) {
            int largest = -1;
            for (int i = 0; i < rows.length; i++) {
                if (sections.get(i).board() && rows[i] > 1 && (largest < 0 || rows[i] > rows[largest])) {
                    largest = i;
                }
            }
            if (largest < 0) {
                break;
            }
            rows[largest]--;
        }
        int used = 0;
        for (int i = 0; i < rows.length; i++) {
            int section = (sections.get(i).board() ? 1 + rows[i] : 1) * style.rowHeight();
            if (used + section > height) {
                for (int j = i; j < rows.length; j++) {
                    rows[j] = -1;
                }
                break;
            }
            used += section + style.gap();
        }
        // failed boards all get the same room, so they all show the same error look (box or line), never one each
        int failedRows = Integer.MAX_VALUE;
        for (int i = 0; i < rows.length; i++) {
            if (rows[i] >= 0 && failed(sections.get(i))) {
                failedRows = Math.min(failedRows, rows[i]);
            }
        }
        for (int i = 0; i < rows.length; i++) {
            if (rows[i] >= 0 && failed(sections.get(i))) {
                rows[i] = failedRows;
            }
        }
        return rows;
    }

    /** A board whose provider failed with nothing cached: it shows the error (box or line), no departures. */
    private static boolean failed(Section section) {
        return section.board() && section.view() instanceof CommuteView.Board board && board.snapshot().failed();
    }

    private static int wanted(Section section, int configuredRows) {
        int max = configuredRows > 0 ? configuredRows : section.commute().maxRows();
        if (section.view() instanceof CommuteView.Board board && board.snapshot().hasData()
                && !board.rows().isEmpty()) {
            return Math.min(max, board.rows().size());
        }
        if (section.view() instanceof CommuteView.Board board && board.snapshot().failed()) {
            return 2; // room for the error box (the shared NoticeBox scales down to two rows)
        }
        return section.board() ? 1 : 0;
    }

    private static int needed(int[] rows, List<Section> sections, Style style) {
        int total = 0;
        for (int i = 0; i < rows.length; i++) {
            total += (sections.get(i).board() ? 1 + rows[i] : 1) * style.rowHeight();
        }
        return total + Math.max(0, rows.length - 1) * style.gap();
    }

    private static Style style(JsonObject config, RenderContext ctx) {
        boolean large = "large".equals(config.getString("style"));
        float size = ctx.px(large ? 34 : 26);
        int row = Math.round(size * 1.45f);
        return new Style(ctx.fonts().regular(size), ctx.fonts().bold(size), ctx.fonts().regular(ctx.px(large ? 22 : 19)),
                row, ctx.px(large ? 14 : 10), Math.min(PersonMarkers.size(ctx), row - ctx.px(4)));
    }

    // ---- selection --------------------------------------------------------------------------

    /**
     * The enabled commutes the configuration asks for: the chosen ones (all if none is chosen), travelled by one
     * of the chosen persons (all if none), shared ones with {@code includeShared} or when {@code "shared"}
     * (household) is one of the chosen persons ({@code ["shared"]} alone: only the shared commutes).
     */
    public static List<CommuteRecord> select(List<CommuteRecord> all, JsonObject config) {
        Set<String> commutes = strings(config.get("commutes"));
        Set<String> persons = strings(config.get("persons"));
        boolean includeShared = !config.containsKey("includeShared") || config.getBoolean("includeShared");
        List<CommuteRecord> chosen = new ArrayList<>();
        for (CommuteRecord commute : all) {
            if (!commute.enabled() || (!commutes.isEmpty() && !commutes.contains(Long.toString(commute.id())))) {
                continue;
            }
            if (commute.shared()) {
                if (!includeShared && !persons.contains(ConfigField.SHARED)) {
                    continue;
                }
            } else if (!persons.isEmpty() && commute.persons().stream()
                    .noneMatch(p -> persons.contains(Long.toString(p.id())))) {
                continue;
            }
            chosen.add(commute);
        }
        return chosen;
    }

    private static Set<String> strings(JsonValue value) {
        Set<String> result = new HashSet<>();
        if (value instanceof JsonArray array) {
            for (JsonValue element : array) {
                if (element instanceof JsonString text) {
                    result.add(text.getString());
                }
            }
        }
        return result;
    }

    // ---- painting ---------------------------------------------------------------------------

    /** Small attribution line at the bottom; returns the area above it. */
    private static Rectangle paintAttribution(Graphics2D g, Rectangle bounds, RenderContext ctx, String text) {
        g.setFont(ctx.fonts().regular(ctx.px(17)));
        FontMetrics metrics = g.getFontMetrics();
        int height = metrics.getHeight();
        if (bounds.height < height * 3) {
            return bounds;
        }
        g.setColor(ctx.palette().dark());
        TextPainter.drawLine(g, TextPainter.ellipsize(text, metrics, bounds.width), bounds.x,
                bounds.y + bounds.height - metrics.getDescent(), bounds.width, TextPainter.Align.RIGHT);
        return new Rectangle(bounds.x, bounds.y, bounds.width, bounds.height - height - ctx.px(4));
    }

    /** Person markers of the commute (household house for shared ones); returns the x after them. */
    private static int paintMarkers(Graphics2D g, CommuteRecord commute, int x, int y, Style style, RenderContext ctx) {
        int size = style.marker();
        int top = y + (style.rowHeight() - size) / 2;
        if (commute.shared()) {
            PersonMarkers.paintShared(g, x, top, size, ctx);
            return x + size + ctx.px(8);
        }
        int count = 0;
        for (PersonRef ref : commute.persons()) {
            Optional<Person> person = ctx.person(ref);
            if (person.isEmpty()) {
                continue;
            }
            if (count == 3) {
                break;
            }
            PersonMarkers.paint(g, person.get(), x, top, size, ctx);
            x += size + ctx.px(4);
            count++;
        }
        if (count == 0) {
            PersonMarkers.paintShared(g, x, top, size, ctx);
            x += size + ctx.px(4);
        }
        return x + ctx.px(4);
    }

    /** "● Arbeit Heilbronn   nächste: Mo 06:30". */
    private static void paintNextLine(Graphics2D g, Rectangle line, Section section, RenderContext ctx, Style style,
            boolean markers) {
        Locale locale = ctx.locale();
        int x = markers ? paintMarkers(g, section.commute(), line.x, line.y, style, ctx) : line.x;
        // outside: the view knows the next start; in the lead time (board hidden) it is the coming window
        Optional<ZonedDateTime> start = section.view() instanceof CommuteView.Inactive inactive
                ? inactive.nextWindowStart()
                : CommuteWindows.nextWindowStart(section.commute().toCommute(), ctx.clock().instant(), ctx.zone());
        String next = start.map(s -> TransitMessages.get(locale, "next", WindowLabels.compact(s, locale)))
                .orElse(TransitMessages.get(locale, "noWindow"));
        g.setFont(style.regular());
        FontMetrics metrics = g.getFontMetrics();
        int baseline = line.y + (line.height - metrics.getHeight()) / 2 + metrics.getAscent();
        int nextWidth = Math.min(metrics.stringWidth(next), line.width / 2);
        g.setColor(ctx.palette().dark());
        String nextText = TextPainter.ellipsize(next, metrics, nextWidth);
        g.drawString(nextText, line.x + line.width - metrics.stringWidth(nextText), baseline);
        g.setFont(style.bold());
        g.setColor(ctx.palette().black());
        int nameWidth = line.x + line.width - nextWidth - ctx.px(12) - x;
        if (nameWidth > 0) {
            g.drawString(TextPainter.ellipsize(section.commute().name(), g.getFontMetrics(), nameWidth), x, baseline);
        }
    }

    private static void paintBoard(Graphics2D g, Rectangle area, Section section, int rowCount, RenderContext ctx,
            Style style, boolean markers, RowOptions options) {
        Locale locale = ctx.locale();
        CommuteView.Board board = (CommuteView.Board) section.view();
        DepartureSnapshot snapshot = board.snapshot();
        int rowHeight = style.rowHeight();

        // header: markers, name, stale marker
        int x = markers ? paintMarkers(g, section.commute(), area.x, area.y, style, ctx) : area.x;
        g.setFont(style.bold());
        FontMetrics bold = g.getFontMetrics();
        int baseline = area.y + (rowHeight - bold.getHeight()) / 2 + bold.getAscent();
        int right = area.x + area.width;
        boolean stale = snapshot.hasData() && (snapshot.stale() || snapshot.error() != null
                || (snapshot.age() != null && snapshot.age().compareTo(STALE_AFTER) >= 0));
        if (stale) {
            g.setFont(style.small());
            FontMetrics small = g.getFontMetrics();
            ZonedDateTime fetched = snapshot.fetchedAt().atZone(ctx.zone());
            String text = TransitMessages.get(locale, "stale", hhmm(fetched));
            int sign = small.getAscent();
            int width = Math.min(small.stringWidth(text) + sign + ctx.px(6), area.width / 2);
            int left = right - width;
            NoticeBox.paintWarningSign(g, left, baseline - sign, sign, ctx);
            g.setColor(ctx.palette().black());
            g.drawString(TextPainter.ellipsize(text, small, width - sign - ctx.px(6)), left + sign + ctx.px(6),
                    baseline);
            right = left - ctx.px(10);
        }
        g.setFont(style.bold());
        g.setColor(ctx.palette().black());
        if (right - x > 0) {
            g.drawString(TextPainter.ellipsize(section.commute().name(), bold, right - x), x, baseline);
        }
        g.setColor(ctx.palette().medium());
        g.fillRect(area.x, area.y + rowHeight - ctx.px(3), area.width, Math.max(1, ctx.px(2)));

        Rectangle rowsArea = new Rectangle(area.x, area.y + rowHeight, area.width, rowHeight * rowCount);
        if (snapshot.failed()) {
            // user-facing, localized; the developer message (may contain the provider URL) stays in the log and status
            String detail = TransitMessages.get(locale, "error." + snapshot.error().kind().name());
            if (rowsArea.height >= 2 * rowHeight) {
                NoticeBox.paint(g, rowsArea, ctx, TransitMessages.get(locale, "unreachable.title"), detail);
            } else {
                paintErrorLine(g, rowsArea, TransitMessages.get(locale, "unreachable.title"), style, ctx);
            }
            return;
        }
        if (snapshot.loading()) {
            paintMessage(g, rowsArea, TransitMessages.get(locale, "loading"), style, ctx);
            return;
        }
        List<CommuteBoard.Row> rows = board.rows();
        if (rows.isEmpty()) {
            paintMessage(g, rowsArea, TransitMessages.get(locale, "noDepartures"), style, ctx);
            return;
        }
        paintRows(g, rowsArea, rows.subList(0, Math.min(rowCount, rows.size())), ctx, style, options);
    }

    /** One line: warning sign and the error title, for boards with little room. */
    private static void paintErrorLine(Graphics2D g, Rectangle area, String text, Style style, RenderContext ctx) {
        g.setFont(style.bold());
        FontMetrics metrics = g.getFontMetrics();
        int baseline = area.y + (style.rowHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
        int sign = metrics.getAscent();
        NoticeBox.paintWarningSign(g, area.x, baseline - sign, sign, ctx);
        g.setColor(ctx.palette().black());
        int x = area.x + sign + ctx.px(8);
        if (area.x + area.width - x > 0) {
            g.drawString(TextPainter.ellipsize(text, metrics, area.x + area.width - x), x, baseline);
        }
    }

    private static void paintMessage(Graphics2D g, Rectangle area, String text, Style style, RenderContext ctx) {
        g.setFont(style.regular());
        g.setColor(ctx.palette().dark());
        FontMetrics metrics = g.getFontMetrics();
        int baseline = area.y + (style.rowHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
        g.drawString(TextPainter.ellipsize(text, metrics, area.width), area.x, baseline);
    }

    /**
     * Column layout of the rows; narrow widgets drop the platform column first. Without the destination the
     * platform is right-aligned before the "leave in" column (or at the right edge).
     */
    private static void paintRows(Graphics2D g, Rectangle area, List<CommuteBoard.Row> rows, RenderContext ctx,
            Style style, RowOptions options) {
        Locale locale = ctx.locale();
        FontMetrics regular = g.getFontMetrics(style.regular());
        FontMetrics bold = g.getFontMetrics(style.bold());
        FontMetrics small = g.getFontMetrics(style.small());
        int pad = ctx.px(10);
        int timeWidth = bold.stringWidth("00:00");
        // the delay column only as wide as the delays shown (none: no column)
        int delayWidth = 0;
        int lineWidth = 0;
        int platformWidth = 0;
        int leaveWidth = 0;
        for (CommuteBoard.Row row : rows) {
            lineWidth = Math.max(lineWidth, small.stringWidth(row.departure().label()) + 2 * ctx.px(6));
            String platform = platform(row.departure(), locale);
            if (platform != null) {
                platformWidth = Math.max(platformWidth, regular.stringWidth(platform) + 2 * ctx.px(5));
            }
            leaveWidth = Math.max(leaveWidth, bold.stringWidth(leaveColumn(row, locale, options)));
            String delay = delay(row);
            if (delay != null) {
                delayWidth = Math.max(delayWidth, small.stringWidth(delay));
            }
        }
        Columns columns = columns(area.width, timeWidth, delayWidth, lineWidth, platformWidth, leaveWidth, pad,
                Math.max(small.stringWidth("Abc…"), area.width / 6), small.stringWidth("…") + 2 * ctx.px(6),
                options.destination());
        boolean showDelay = columns.delay();
        boolean showPlatform = columns.platform();
        lineWidth = columns.line();
        int directionWidth = columns.direction();

        int y = area.y;
        for (CommuteBoard.Row row : rows) {
            Departure departure = row.departure();
            boolean cancelled = row.leave().status() == LeaveInfo.Status.CANCELLED || departure.cancelled();
            int baseline = y + (style.rowHeight() - regular.getHeight()) / 2 + regular.getAscent();
            int x = area.x;

            g.setFont(style.bold());
            g.setColor(cancelled ? ctx.palette().medium() : ctx.palette().black());
            g.drawString(hhmm(departure.plannedTime().atZone(ctx.zone())), x, baseline);
            if (cancelled) {
                strike(g, x, baseline, timeWidth, regular, ctx);
            }
            x += timeWidth + pad;

            if (showDelay) {
                String delay = delay(row);
                if (delay != null) {
                    g.setFont(style.small());
                    g.setColor(ctx.palette().black());
                    g.drawString(delay, x, baseline);
                }
                x += delayWidth + pad;
            }

            // line: framed label
            g.setFont(style.small());
            int boxHeight = small.getHeight();
            int boxTop = y + (style.rowHeight() - boxHeight) / 2;
            g.setColor(cancelled ? ctx.palette().medium() : ctx.palette().black());
            g.setStroke(new BasicStroke(Math.max(1, ctx.px(2))));
            g.drawRoundRect(x, boxTop, lineWidth - 1, boxHeight - 1, ctx.px(8), ctx.px(8));
            String label = TextPainter.ellipsize(departure.label(), small, lineWidth - 2 * ctx.px(6));
            g.drawString(label, x + (lineWidth - small.stringWidth(label)) / 2, boxTop
                    + (boxHeight - small.getHeight()) / 2 + small.getAscent());
            x += lineWidth + pad;

            // direction
            g.setFont(style.regular());
            g.setColor(cancelled ? ctx.palette().medium() : ctx.palette().black());
            String destination = departure.destination() == null || !options.destination() ? ""
                    : departure.destination();
            if (directionWidth > 0 && !destination.isEmpty()) {
                // too long: first a smaller size (down to the small font), then "…"
                g.setFont(TextPainter.fit(g, style.regular(), destination, directionWidth,
                        style.regular().getSize2D(), style.small().getSize2D()));
                FontMetrics direction = g.getFontMetrics();
                String shown = TextPainter.ellipsize(destination, direction, directionWidth);
                g.drawString(shown, x, baseline);
                if (cancelled && !shown.isEmpty()) {
                    strike(g, x, baseline, direction.stringWidth(shown), direction, ctx);
                }
            }
            x += options.destination() ? directionWidth + pad : 0;
            if (cancelled && cancelledInMiddle(options)) {
                // neither destination nor "leave in": "fällt aus" takes the free middle, the platform stays right
                int end = area.x + area.width - (showPlatform ? platformWidth + pad : 0);
                g.setFont(style.bold());
                g.setColor(ctx.palette().black());
                String text = TextPainter.ellipsize(TransitMessages.get(locale, "cancelled"), bold,
                        Math.max(0, end - x));
                g.drawString(text, x, baseline);
            }

            if (showPlatform) {
                String platform = platform(departure, locale);
                if (!options.destination()) {
                    // right-aligned column before "leave in" (its width with the gap, 0 without the column)
                    x = area.x + area.width - (leaveWidth > 0 ? leaveWidth + pad : 0) - platformWidth;
                }
                if (platform != null) {
                    int boxWidth = regular.stringWidth(platform) + 2 * ctx.px(5);
                    if (!options.destination()) {
                        x += platformWidth - boxWidth;
                    }
                    int top = y + (style.rowHeight() - regular.getHeight()) / 2;
                    if (departure.platformChanged() && !cancelled) {
                        g.setColor(ctx.palette().black());
                        g.fillRect(x, top, boxWidth, regular.getHeight());
                        g.setColor(ctx.palette().white());
                    } else {
                        g.setColor(cancelled ? ctx.palette().medium() : ctx.palette().dark());
                    }
                    g.setFont(style.regular());
                    g.drawString(platform, x + ctx.px(5), baseline);
                }
                x += platformWidth + pad;
            }

            // leave in
            String leave = leaveColumn(row, locale, options);
            if (!leave.isEmpty()) {
                g.setFont(style.bold());
                g.setColor(ctx.palette().black());
                String leaveText = TextPainter.ellipsize(leave, bold, Math.max(0, area.x + area.width - x));
                g.drawString(leaveText, area.x + area.width - bold.stringWidth(leaveText), baseline);
            }

            y += style.rowHeight();
        }
    }

    /** Column decisions of the rows: delay and platform shown, widths of the line label and the destination. */
    record Columns(boolean delay, boolean platform, int line, int direction) {
    }

    /**
     * The column layout of a board: the line label is never shortened before the destination. The platform gives
     * way first (if the destination would get less than a fifth), then the delay (if the destination would get less
     * than {@code minDirection}); the destination takes the rest (it shrinks and is shortened when drawn). Only when
     * not even that leaves room is the label cut, down to {@code minLine} (an ellipsis in its frame).
     *
     * @param delayWidth widest delay label shown, 0 without delays (then there is no delay column)
     */
    static Columns columns(int width, int timeWidth, int delayWidth, int lineWidth, int platformWidth, int leaveWidth,
            int pad, int minDirection, int minLine) {
        return columns(width, timeWidth, delayWidth, lineWidth, platformWidth, leaveWidth, pad, minDirection, minLine,
                true);
    }

    /**
     * As {@link #columns(int, int, int, int, int, int, int, int, int)}; without the destination ({@code
     * destination = false}) there is no direction column to protect: the delay and the platform stay as long as
     * they fit next to the line label (the delay first), and {@link Columns#direction()} is 0.
     *
     * @param leaveWidth widest "leave in" text, 0 when none is shown (then that column and its gap are left out)
     */
    static Columns columns(int width, int timeWidth, int delayWidth, int lineWidth, int platformWidth, int leaveWidth,
            int pad, int minDirection, int minLine, boolean destination) {
        if (!destination) {
            return columnsWithoutDestination(width, timeWidth, delayWidth, lineWidth, platformWidth, leaveWidth, pad,
                    minLine);
        }
        int fixed = timeWidth + lineWidth + leaveWidth + 3 * pad;
        boolean showDelay = delayWidth > 0;
        if (showDelay) {
            fixed += delayWidth + pad;
        }
        boolean showPlatform = platformWidth > 0 && width - fixed - platformWidth - pad >= width / 5;
        if (showPlatform) {
            fixed += platformWidth + pad;
        }
        if (showDelay && width - fixed < minDirection) {
            showDelay = false;
            fixed -= delayWidth + pad;
        }
        int line = lineWidth;
        if (width - fixed < 0) {
            int cut = Math.max(0, Math.min(lineWidth - minLine, fixed - width));
            line -= cut;
            fixed -= cut;
        }
        return new Columns(showDelay, showPlatform, line, Math.max(0, width - fixed));
    }

    private static Columns columnsWithoutDestination(int width, int timeWidth, int delayWidth, int lineWidth,
            int platformWidth, int leaveWidth, int pad, int minLine) {
        int fixed = timeWidth + pad + lineWidth + (leaveWidth > 0 ? leaveWidth + pad : 0);
        // the delay (real-time information) before the platform
        boolean showDelay = delayWidth > 0 && fixed + delayWidth + pad <= width;
        if (showDelay) {
            fixed += delayWidth + pad;
        }
        boolean showPlatform = platformWidth > 0 && fixed + pad + platformWidth <= width;
        if (showPlatform) {
            fixed += pad + platformWidth;
        }
        int line = lineWidth;
        if (width - fixed < 0) {
            int cut = Math.max(0, Math.min(lineWidth - minLine, fixed - width));
            line -= cut;
        }
        return new Columns(showDelay, showPlatform, line, 0);
    }

    /** "+3" for a delay of a departure that is not cancelled, {@code null} for none. */
    private static String delay(CommuteBoard.Row row) {
        Departure departure = row.departure();
        boolean cancelled = row.leave().status() == LeaveInfo.Status.CANCELLED || departure.cancelled();
        Integer delay = departure.delayMinutes();
        return !cancelled && delay != null && delay > 0 ? "+" + delay : null;
    }

    private static void strike(Graphics2D g, int x, int baseline, int width, FontMetrics metrics, RenderContext ctx) {
        int thickness = Math.max(1, ctx.px(2));
        g.fillRect(x, baseline - metrics.getAscent() * 2 / 5 - thickness / 2, width, thickness);
    }

    /**
     * "Gl. 3" of the current (else planned) platform; bus stop points as given ("Hp2"); {@code null} if unknown.
     */
    private static String platform(Departure departure, Locale locale) {
        String platform = departure.platform() != null ? departure.platform() : departure.plannedPlatform();
        if (platform == null || platform.isBlank()) {
            return null;
        }
        return Character.isDigit(platform.charAt(0)) ? TransitMessages.get(locale, "platform", platform) : platform;
    }

    /**
     * The attribution line on the image: localized prefix ("Daten:" / "Data:") plus the provider and licence part,
     * verbatim.
     */
    static String attribution(dev.inkboard.transit.model.Attribution attribution, Locale locale) {
        return TransitMessages.get(locale, "attribution.prefix") + " " + attribution.source();
    }

    /**
     * Text of the right-most column: "leave in" (or "fällt aus"); empty when "fällt aus" goes to the middle of the
     * row (see {@link #cancelledInMiddle}).
     */
    private static String leaveColumn(CommuteBoard.Row row, Locale locale, RowOptions options) {
        return cancelledInMiddle(options) ? "" : leave(row.leave(), locale, options);
    }

    /**
     * Without destination and "leave in" the middle of a row is empty: "fällt aus" is drawn there, so the platform
     * column stays at the right edge on every board (boards side by side line up).
     */
    private static boolean cancelledInMiddle(RowOptions options) {
        return !options.leaveIn() && !options.destination();
    }

    /** "in 7 min", "jetzt los", "fällt aus". */
    static String leave(LeaveInfo leave, Locale locale) {
        return leave(leave, locale, RowOptions.ALL);
    }

    /** As {@link #leave(LeaveInfo, Locale)}; with {@code showLeaveIn} off only "fällt aus" remains. */
    static String leave(LeaveInfo leave, Locale locale, RowOptions options) {
        if (!options.leaveIn() && leave.status() != LeaveInfo.Status.CANCELLED) {
            return "";
        }
        return switch (leave.status()) {
            case CANCELLED -> TransitMessages.get(locale, "cancelled");
            case LEAVE_IN -> leave.minutes() <= 0 ? TransitMessages.get(locale, "leaveNow")
                    : TransitMessages.get(locale, "leaveIn", Long.toString(leave.minutes()));
            case MISSED, DEPARTED -> "";
        };
    }

    private static String hhmm(ZonedDateTime time) {
        return String.format(Locale.ROOT, "%02d:%02d", time.getHour(), time.getMinute());
    }
}
