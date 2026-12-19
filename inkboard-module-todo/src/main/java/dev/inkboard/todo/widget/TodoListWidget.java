package dev.inkboard.todo.widget;

import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigField;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.PersonMarkers;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.DueStatus;
import dev.inkboard.todo.domain.PersonRef;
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
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * {@code todo.list}: the open todos of the chosen persons (and of the shared household list), overdue
 * ones first and highlighted, then high priority, then by deadline; optionally recently done ones
 * struck through. Each row shows the owner's marker (a house for shared items), a check box, the
 * title (up to two lines, shortened at whole characters) and the due date in the target's zone.
 *
 * <p>Only whole rows are drawn; what does not fit is counted in a final "+ N weitere" line. Reads the
 * module's own database tables only (no network); a failing read becomes the error box.
 */
@ApplicationScoped
public class TodoListWidget implements WidgetType {

    public static final String ID = "todo.list";

    /** Source id of the data report; the module's own data is current at every render. */
    public static final String SOURCE_ID = "todo";

    private static final Logger LOG = LogManager.getLogger(TodoListWidget.class);

    /** Text sizes of the {@code textSize} option on the reference device. */
    enum TextSize {
        SMALL("small", 24, 1), MEDIUM("medium", 30, 2), LARGE("large", 38, 2);

        final String value;
        final int fontSize;
        final int titleLines;

        TextSize(String value, int fontSize, int titleLines) {
            this.value = value;
            this.fontSize = fontSize;
            this.titleLines = titleLines;
        }

        static TextSize parse(String value) {
            for (TextSize size : values()) {
                if (size.value.equals(value)) {
                    return size;
                }
            }
            return MEDIUM;
        }
    }

    @Inject
    TodoWidgetSource source;

    public TodoListWidget() {
    }

    /** For the gallery and render tests. */
    public TodoListWidget(TodoWidgetSource source) {
        this.source = source;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return TodoMessages.text("widget.list.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(6, 6);
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .persons("persons", TodoMessages.text("config.persons"), ConfigField.EmptyMeans.ALL, true)
                .bool("includeShared", TodoMessages.text("config.includeShared"), true)
                .integer("maxItems", TodoMessages.text("config.maxItems"), TodoWidgetConfig.DEFAULT_MAX_ITEMS, 1, 100)
                .select("done", TodoMessages.text("config.done"), "hide", List.of(
                        option("hide", "config.done.hide"), option("recent", "config.done.recent")))
                .integer("recentDoneHours", TodoMessages.text("config.recentDoneHours"),
                        TodoWidgetConfig.DEFAULT_RECENT_DONE_HOURS, 1, 336)
                .integer("upcomingDays", TodoMessages.text("config.upcomingDays"), DueStatus.DEFAULT_UPCOMING_DAYS, 0, 60)
                .bool("showDue", TodoMessages.text("config.showDue"), true)
                .bool("showPersonMarker", TodoMessages.text("config.showPersonMarker"), true)
                .bool("showHeading", TodoMessages.text("config.showHeading"), true)
                .select("textSize", TodoMessages.text("config.textSize"), "medium", List.of(
                        option("small", "config.textSize.small"), option("medium", "config.textSize.medium"),
                        option("large", "config.textSize.large")))
                .build();
    }

    private static ConfigOption option(String value, String key) {
        return new ConfigOption(value, TodoMessages.text(key));
    }

    /**
     * The widget configuration of the domain model. An empty person list means everybody; without
     * {@code includeShared} that is every person of the household but not the shared list. The list may
     * contain {@code "shared"} ({@link ConfigField#SHARED}): the household's shared list is shown whatever
     * {@code includeShared} says, so {@code ["shared"]} shows only the shared list. Persons that no longer exist
     * match nothing.
     *
     * @return empty if the configuration selects nobody at all
     */
    public static Optional<TodoWidgetConfig> toConfig(JsonObject config, RenderContext ctx) {
        Set<PersonRef> owners = new LinkedHashSet<>();
        JsonValue persons = config.get("persons");
        boolean sharedChosen = false;
        if (persons instanceof JsonArray array) {
            for (JsonValue value : array) {
                if (value instanceof JsonString text) {
                    if (ConfigField.SHARED.equals(text.getString())) {
                        sharedChosen = true;
                        continue;
                    }
                    dev.inkboard.spi.person.PersonRef.parseId(text.getString())
                            .ifPresent(ref -> owners.add(PersonRef.person(ref.id())));
                }
            }
        }
        boolean includeShared = config.getBoolean("includeShared", true);
        if (sharedChosen) {
            owners.add(PersonRef.SHARED);
        } else if (owners.isEmpty()) {
            if (!includeShared) {
                ctx.persons().forEach(person -> owners.add(PersonRef.person(person.id())));
                if (owners.isEmpty()) {
                    return Optional.empty();
                }
            }
            // empty set and shared included: everybody
        } else if (includeShared) {
            owners.add(PersonRef.SHARED);
        }
        DoneDisplay done = "recent".equals(config.getString("done", "hide")) ? DoneDisplay.SHOW_RECENT : DoneDisplay.HIDE;
        return Optional.of(new TodoWidgetConfig(owners, config.getInt("maxItems", TodoWidgetConfig.DEFAULT_MAX_ITEMS),
                done, config.getInt("recentDoneHours", TodoWidgetConfig.DEFAULT_RECENT_DONE_HOURS),
                config.getInt("upcomingDays", DueStatus.DEFAULT_UPCOMING_DAYS)));
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        Locale locale = ctx.locale();
        Instant now = ctx.clock().instant();
        Optional<TodoWidgetConfig> widgetConfig = toConfig(config, ctx);
        TodoWidgetView view;
        try {
            view = widgetConfig.map(c -> source.view(c, now, ctx.zone())).orElse(new TodoWidgetView(List.of(), 0));
        } catch (RuntimeException e) {
            LOG.warn("Todo widget cannot read its items: {}", e.toString());
            NoticeBox.paint(g, bounds, ctx, TodoMessages.get(locale, "error.title"),
                    TodoMessages.get(locale, "error.detail"));
            return;
        }
        // the module's own data: always current when it is read, so it is never stale
        ctx.reportData(SOURCE_ID, TodoMessages.text("source.label"), now, Duration.ofHours(1));
        paint(g, bounds, config, ctx, view);
    }

    /**
     * One laid-out row.
     *
     * @param title    the title lines (hyphenated, the last one shortened with "…" if needed)
     * @param due      the due label as one whole form of {@link #dueLabels}, never cut; empty = none
     * @param dueBelow the label has its own line under the title (too wide beside it)
     * @param dueX     left edge of the label's text when it is below the title (under the title if it fits
     *                 there, else from the left edge of the rows); unused beside the title
     * @param height   height of the row including the gap below it
     */
    record Line(TodoWidgetView.Row row, List<String> title, String due, boolean dueBelow, int dueX, int height) {
    }

    /**
     * Horizontal geometry shared by the layout and the painting of the rows.
     *
     * @param left left edge of the row content (after the room for the overdue bar)
     */
    record Geometry(int left, int textLeft, int right, int markerSize, int boxSize, int lineHeight, int gap, int pad,
            boolean showMarker) {
    }

    /** The geometry and the laid-out rows of a widget (all rows; painting draws the ones that fit). */
    record RowLayout(Geometry geometry, List<Line> lines) {
    }

    /** "Haushalt" / "Household" for a list of only the shared to-dos, else "Aufgaben" / "To-dos". */
    static String headingKey(JsonObject config) {
        JsonArray persons = config.get("persons") instanceof JsonArray array ? array : JsonValue.EMPTY_JSON_ARRAY;
        return persons.size() == 1 && persons.get(0) instanceof JsonString only
                && ConfigField.SHARED.equals(only.getString()) ? "heading.household" : "heading";
    }

    /** Lays out the rows of {@code view} as {@link #paint} draws them. */
    static RowLayout rowLayout(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx,
            TodoWidgetView view) {
        TextSize size = TextSize.parse(config.getString("textSize", "medium"));
        FontMetrics regularMetrics = g.getFontMetrics(ctx.fonts().regular(ctx.px(size.fontSize)));
        FontMetrics boldMetrics = g.getFontMetrics(ctx.fonts().bold(ctx.px(size.fontSize)));
        int lineHeight = Math.max(regularMetrics.getHeight(), boldMetrics.getHeight());
        int gap = ctx.px(size.fontSize * 0.3);
        Geometry geo = geometry(bounds, ctx, size, config.getBoolean("showPersonMarker", true), regularMetrics,
                lineHeight, gap);
        return new RowLayout(geo, layoutRows(view, geo, config.getBoolean("showDue", true), size, regularMetrics,
                boldMetrics, ctx));
    }

    static void paint(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx, TodoWidgetView view) {
        Locale locale = ctx.locale();
        TextSize size = TextSize.parse(config.getString("textSize", "medium"));
        Font regular = ctx.fonts().regular(ctx.px(size.fontSize));
        Font bold = ctx.fonts().bold(ctx.px(size.fontSize));
        FontMetrics regularMetrics = g.getFontMetrics(regular);
        FontMetrics boldMetrics = g.getFontMetrics(bold);
        int lineHeight = Math.max(regularMetrics.getHeight(), boldMetrics.getHeight());
        int gap = ctx.px(size.fontSize * 0.3);
        int y = bounds.y;
        int bottom = bounds.y + bounds.height;

        if (config.getBoolean("showHeading", true)) {
            Font headingFont = ctx.fonts().bold(ctx.px(size.fontSize * 1.15));
            FontMetrics headingMetrics = g.getFontMetrics(headingFont);
            int headingHeight = headingMetrics.getHeight() + ctx.px(2) + gap;
            if (y + headingHeight + lineHeight <= bottom) {
                int open = (int) view.rows().stream().filter(row -> !row.struckThrough()).count() + view.moreOpen();
                String count = TodoMessages.get(locale, "heading.open", Integer.toString(open));
                g.setFont(regular);
                int countWidth = TextPainter.width(regularMetrics, count);
                if (countWidth > bounds.width / 2) {
                    countWidth = 0; // too narrow for the count: heading only
                } else {
                    g.setColor(ctx.palette().dark());
                    TextPainter.drawString(g, count, bounds.x + bounds.width - countWidth, y + headingMetrics.getAscent());
                }
                g.setFont(headingFont);
                g.setColor(ctx.palette().black());
                TextPainter.drawString(g, GraphemeText.ellipsize(TodoMessages.get(locale, headingKey(config)), headingMetrics,
                        Math.max(1, bounds.width - countWidth - ctx.px(12))), bounds.x, y + headingMetrics.getAscent());
                y += headingMetrics.getHeight();
                g.setColor(ctx.palette().medium());
                g.fillRect(bounds.x, y, bounds.width, ctx.px(2));
                y += ctx.px(2) + gap;
            }
        }

        if (view.isEmpty()) {
            if (y + lineHeight <= bottom) {
                g.setFont(regular);
                g.setColor(ctx.palette().dark());
                TextPainter.drawString(g, GraphemeText.ellipsize(TodoMessages.get(locale, "empty"), regularMetrics, bounds.width),
                        bounds.x, y + regularMetrics.getAscent());
            }
            return;
        }

        RowLayout layout = rowLayout(g, bounds, config, ctx, view);
        Geometry geo = layout.geometry();
        List<Line> lines = layout.lines();
        int openTotal = (int) view.rows().stream().filter(row -> !row.struckThrough()).count() + view.moreOpen();
        int fit = lines.size();
        while (fit > 0) {
            int used = 0;
            for (int i = 0; i < fit; i++) {
                used += lines.get(i).height();
            }
            int shownOpen = (int) lines.subList(0, fit).stream().filter(line -> !line.row().struckThrough()).count();
            boolean more = shownOpen < openTotal;
            if (y + used + (more ? lineHeight : 0) <= bottom) {
                break;
            }
            fit--;
        }
        int shownOpen = (int) lines.subList(0, fit).stream().filter(line -> !line.row().struckThrough()).count();
        int hidden = openTotal - shownOpen;

        for (int i = 0; i < fit; i++) {
            Line line = lines.get(i);
            paintRow(g, line, bounds.x, y, geo, regular, bold, ctx, i == 0 ? y : y - gap / 2);
            y += line.height();
        }
        if (hidden > 0 && y + lineHeight <= bottom) {
            g.setFont(regular);
            g.setColor(ctx.palette().dark());
            TextPainter.drawString(g, GraphemeText.ellipsize(TodoMessages.get(locale, "more", Integer.toString(hidden)),
                    regularMetrics, bounds.width), bounds.x, y + regularMetrics.getAscent());
        }
    }

    static Geometry geometry(Rectangle bounds, RenderContext ctx, TextSize size, boolean showMarker,
            FontMetrics regularMetrics, int lineHeight, int gap) {
        int markerSize = Math.min(lineHeight, ctx.px(size.fontSize * 1.15));
        int boxSize = Math.max(6, (int) Math.round(regularMetrics.getAscent() * 0.85));
        // room on the left for the black bar of highlighted (overdue) rows, so all rows stay aligned
        int inset = ctx.px(14);
        int right = bounds.x + bounds.width;
        boolean marker = showMarker;
        if (marker && right - (bounds.x + inset + markerSize + ctx.px(10) + boxSize + ctx.px(12))
                < TextPainter.width(regularMetrics, "Wäsche")) {
            marker = false; // a very narrow widget: the title needs the room more than the marker
        }
        int textLeft = bounds.x + inset + (marker ? markerSize + ctx.px(10) : 0) + boxSize + ctx.px(12);
        return new Geometry(bounds.x + inset, textLeft, right, markerSize, boxSize, lineHeight, gap, ctx.px(5),
                marker);
    }

    /**
     * Lays out every row: the due label beside the title in the longest form that takes at most half of
     * the text column if that is the full or the short form (or no longer form would fit below), else in
     * the longest form that fits on a line of its own under the title (aligned
     * with the title, or from the left edge of the rows when the title column is too narrow), else none
     * (the overdue highlight stays). A label is never cut. Titles wrap with hyphenation.
     */
    static List<Line> layoutRows(TodoWidgetView view, Geometry geo, boolean showDue, TextSize size,
            FontMetrics regularMetrics, FontMetrics boldMetrics, RenderContext ctx) {
        int column = Math.max(1, geo.right() - geo.textLeft());
        int pad = geo.pad();
        List<Line> lines = new ArrayList<>();
        for (TodoWidgetView.Row row : view.rows()) {
            List<String> forms = showDue && !row.struckThrough() ? dueLabels(row, ctx) : List.of();
            // measured bold: the widest way a label is drawn
            int inline = firstFit(forms, boldMetrics, column / 2 - 2 * pad - ctx.px(10));
            int under = firstFit(forms, boldMetrics, column - 2 * pad);
            int wide = firstFit(forms, boldMetrics, geo.right() - geo.left() - 2 * pad);
            String due = "";
            boolean below = false;
            int dueX = 0;
            if (inline >= 0 && (inline <= 1 || inline == under)) {
                // the full or the short form beside the title, or the same form that would fit below
                due = forms.get(inline);
            } else if (under >= 0) {
                due = forms.get(under);
                below = true;
                dueX = geo.textLeft() + pad;
            } else if (wide >= 0) {
                due = forms.get(wide);
                below = true;
                dueX = geo.left() + pad;
            }
            int dueWidth = due.isEmpty() || below ? 0 : TextPainter.width(boldMetrics, due) + 2 * pad + ctx.px(10);
            int priorityWidth = row.highPriority() && !row.struckThrough() ? TextPainter.width(boldMetrics, "! ") : 0;
            int titleWidth = Math.max(1, column - dueWidth - priorityWidth);
            FontMetrics titleMetrics = row.highlighted() || row.highPriority() ? boldMetrics : regularMetrics;
            List<String> title = new ArrayList<>(GraphemeText.wrap(row.title(), titleMetrics, titleWidth,
                    size.titleLines, ctx.locale()));
            // a single character wider than the line (very narrow widget) is shortened as well
            title.replaceAll(text -> GraphemeText.ellipsize(text, titleMetrics, titleWidth));
            int textLines = title.size() + (below ? 1 : 0);
            lines.add(new Line(row, List.copyOf(title), due, below, dueX,
                    geo.lineHeight() * textLines + geo.gap()));
        }
        return lines;
    }

    /** Index of the first (longest) form at most {@code width} pixels wide, or -1. */
    private static int firstFit(List<String> forms, FontMetrics metrics, int width) {
        for (int i = 0; i < forms.size(); i++) {
            if (TextPainter.width(metrics, forms.get(i)) <= width) {
                return i;
            }
        }
        return -1;
    }

    private static void paintRow(Graphics2D g, Line line, int left, int top, Geometry geo, Font regular, Font bold,
            RenderContext ctx, int bandTop) {
        TodoWidgetView.Row row = line.row();
        int right = geo.right();
        int textLeft = geo.textLeft();
        int markerSize = geo.markerSize();
        int boxSize = geo.boxSize();
        int lineHeight = geo.lineHeight();
        int gap = geo.gap();
        int rowHeight = line.height() - gap;
        if (row.highlighted()) {
            // overdue: light band behind the row and a black bar on the left; text bold
            // the band covers the row and half of the gaps around it, never more than the row's own space
            int bandBottom = top + rowHeight + gap / 2;
            g.setColor(ctx.palette().light());
            g.fillRect(left, bandTop, right - left, bandBottom - bandTop);
            g.setColor(ctx.palette().black());
            g.fillRect(left, bandTop, ctx.px(6), bandBottom - bandTop);
        }
        if (geo.showMarker()) {
            int markerX = textLeft - boxSize - ctx.px(12) - ctx.px(10) - markerSize;
            int markerY = top + (lineHeight - markerSize) / 2;
            Optional<Person> person = ctx.person(spiRef(row.person()));
            if (person.isPresent()) {
                PersonMarkers.paint(g, person.get(), markerX, markerY, markerSize, ctx);
            } else {
                PersonMarkers.paintShared(g, markerX, markerY, markerSize, ctx);
            }
        }
        int x = textLeft - boxSize - ctx.px(12);
        // check box
        FontMetrics regularMetrics = g.getFontMetrics(regular);
        int boxY = top + (lineHeight - boxSize) / 2;
        int stroke = Math.max(1, ctx.px(2.5));
        g.setStroke(new BasicStroke(stroke));
        g.setColor(row.struckThrough() ? ctx.palette().dark() : ctx.palette().black());
        g.drawRect(x + stroke / 2, boxY + stroke / 2, boxSize - stroke, boxSize - stroke);
        if (row.struckThrough()) {
            g.setStroke(new BasicStroke(Math.max(1, ctx.px(3.5)), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawPolyline(new int[] {x + boxSize / 5, x + boxSize * 2 / 5, x + boxSize * 4 / 5},
                    new int[] {boxY + boxSize / 2, boxY + boxSize * 3 / 4, boxY + boxSize / 4}, 3);
        }

        // due label: right-aligned on the first line, or left-aligned on its own line under the title
        Font titleFont = row.highlighted() || row.highPriority() ? bold : regular;
        FontMetrics titleMetrics = g.getFontMetrics(titleFont);
        FontMetrics boldMetrics = g.getFontMetrics(bold);
        int baseline = top + titleMetrics.getAscent();
        if (!line.due().isEmpty()) {
            boolean urgent = row.highlighted();
            g.setFont(urgent ? bold : regular);
            FontMetrics dueMetrics = urgent ? boldMetrics : regularMetrics;
            int dueWidth = TextPainter.width(dueMetrics, line.due());
            int pad = geo.pad();
            int dueTop = line.dueBelow() ? top + lineHeight * line.title().size() : top;
            int dueX = line.dueBelow() ? line.dueX() : right - pad - dueWidth;
            if (urgent) {
                // inverted label: white on black
                g.setColor(ctx.palette().black());
                g.fillRect(dueX - pad, dueTop + ctx.px(2), dueWidth + 2 * pad, lineHeight - ctx.px(4));
                g.setColor(ctx.palette().white());
                TextPainter.drawString(g, line.due(), dueX, dueTop + dueMetrics.getAscent());
            } else {
                g.setColor(row.dueStatus() == DueStatus.DUE_TODAY ? ctx.palette().black() : ctx.palette().dark());
                TextPainter.drawString(g, line.due(), dueX, dueTop + dueMetrics.getAscent());
            }
        }

        int textX = textLeft;
        if (row.highPriority() && !row.struckThrough()) {
            g.setFont(bold);
            g.setColor(ctx.palette().black());
            TextPainter.drawString(g, "!", textX, baseline);
            textX += TextPainter.width(boldMetrics, "! ");
        }
        g.setFont(titleFont);
        g.setColor(row.struckThrough() ? ctx.palette().dark() : ctx.palette().black());
        for (int i = 0; i < line.title().size(); i++) {
            String text = line.title().get(i);
            int lineBaseline = baseline + i * lineHeight;
            TextPainter.drawString(g, text, textX, lineBaseline);
            if (row.struckThrough()) {
                int width = TextPainter.width(titleMetrics, text);
                int strikeY = lineBaseline - titleMetrics.getAscent() * 3 / 10;
                g.fillRect(textX, strikeY, width, Math.max(1, ctx.px(2.5)));
            }
        }
    }

    /** The longest form of the due label: "überfällig seit Di 08.12." / "heute 18:00" / "morgen" / "Mo 21.12.". */
    static String dueLabel(TodoWidgetView.Row row, RenderContext ctx) {
        List<String> forms = dueLabels(row, ctx);
        return forms.isEmpty() ? "" : forms.getFirst();
    }

    /**
     * The forms of the due label from the longest to the shortest, each complete and meaningful on its own
     * (e.g. "überfällig seit Di 08.12." → "überf. 2 T." → "2 T."; "Di 08.12. 18:00" → "Di 18:00" → "Di"; the
     * shortest overdue forms only appear inside the inverted overdue label, which says "overdue" itself). Empty
     * without a due date. The layout picks the first one that fits; it never cuts one.
     */
    static List<String> dueLabels(TodoWidgetView.Row row, RenderContext ctx) {
        DueDate due = row.due();
        if (due == null || row.dueStatus() == DueStatus.NONE) {
            return List.of();
        }
        Locale locale = ctx.locale();
        LocalDate today = ctx.today();
        String time = due.time() == null ? null : hhmm(due.time());
        String day = TodoMessages.dayShort(due.date(), locale);
        List<String> forms = new ArrayList<>();
        switch (row.dueStatus()) {
            case OVERDUE -> {
                if (!due.date().isBefore(today)) {
                    forms.add(TodoMessages.get(locale, "due.overdue") + (time == null ? "" : " " + time));
                    if (time != null) {
                        forms.add(TodoMessages.get(locale, "due.overdueShortAt", time));
                        // last resort inside the inverted overdue label: the highlight already says "overdue"
                        forms.add(time);
                    }
                } else {
                    String since = due.date().equals(today.minusDays(1)) ? TodoMessages.get(locale, "yesterday")
                            : TodoMessages.dateShort(due.date(), locale);
                    String days = Long.toString(ChronoUnit.DAYS.between(due.date(), today));
                    forms.add(TodoMessages.get(locale, "due.overdueSince", since));
                    forms.add(TodoMessages.get(locale, "due.overdueShortDays", days));
                    forms.add(TodoMessages.get(locale, "due.overdueTinyDays", days));
                }
            }
            case DUE_TODAY -> {
                if (time == null) {
                    forms.add(TodoMessages.get(locale, "due.today"));
                } else {
                    forms.add(TodoMessages.get(locale, "due.todayAt", time));
                    forms.add(time);
                }
            }
            case UPCOMING -> {
                if (due.date().equals(today.plusDays(1))) {
                    if (time != null) {
                        forms.add(TodoMessages.get(locale, "due.tomorrowAt", time));
                    }
                    forms.add(TodoMessages.get(locale, "due.tomorrow"));
                } else {
                    String date = TodoMessages.dateShort(due.date(), locale);
                    if (time != null) {
                        forms.add(TodoMessages.get(locale, "due.dayAt", date, time));
                        forms.add(TodoMessages.get(locale, "due.dayAt", day, time));
                    } else {
                        forms.add(date);
                    }
                    // within the upcoming days the weekday alone is unambiguous
                    forms.add(day);
                }
            }
            case LATER -> {
                forms.add(TodoMessages.dateShort(due.date(), locale));
                forms.add(TodoMessages.dateNumeric(due.date(), locale));
            }
            case NONE -> {
            }
        }
        return List.copyOf(new LinkedHashSet<>(forms));
    }

    private static String hhmm(LocalTime time) {
        return TodoMessages.two(time.getHour()) + ":" + TodoMessages.two(time.getMinute());
    }

    static dev.inkboard.spi.person.PersonRef spiRef(PersonRef ref) {
        return ref == null || ref.isShared() ? dev.inkboard.spi.person.PersonRef.SHARED
                : dev.inkboard.spi.person.PersonRef.of(ref.personId());
    }
}
