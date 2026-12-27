package dev.inkboard.calendar.widget;

import dev.inkboard.calendar.agenda.AgendaDay;
import dev.inkboard.calendar.agenda.AgendaEntry;
import dev.inkboard.calendar.agenda.AgendaOptions;
import dev.inkboard.calendar.agenda.AgendaQueries;
import dev.inkboard.calendar.cache.CalendarSource;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/**
 * {@code calendar.week}: seven days, either Monday to Sunday of the current week (default) or today and the six
 * following days ({@code range = next7Days}, which also leaves out today's events that have already ended). Wide
 * areas get seven columns, tall or narrow ones seven rows; today is highlighted (inverted heading, resp. a gray row).
 */
@ApplicationScoped
public class WeekWidget extends CalendarWidget {

    public static final String ID = "calendar.week";
    public static final String RANGE_CURRENT_WEEK = "currentWeek";
    public static final String RANGE_NEXT_7_DAYS = "next7Days";

    public WeekWidget() {
    }

    public WeekWidget(CalendarSource source) {
        super(source);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return CalendarMessages.text("widget.week.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(4, 3);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 5);
    }

    @Override
    protected void addFields(ConfigSchema.Builder builder) {
        builder.select("range", CalendarMessages.text("config.range"), RANGE_CURRENT_WEEK, List.of(
                new ConfigOption(RANGE_CURRENT_WEEK, CalendarMessages.text("config.range.currentWeek")),
                new ConfigOption(RANGE_NEXT_7_DAYS, CalendarMessages.text("config.range.next7Days"))));
        builder.integer("maxItemsPerDay", CalendarMessages.text("config.maxItemsPerDay"), 0, 0, 20);
    }

    static boolean upcoming(JsonObject config) {
        return RANGE_NEXT_7_DAYS.equals(config.getString("range", RANGE_CURRENT_WEEK));
    }

    @Override
    protected DayRange days(JsonObject config, RenderContext ctx) {
        LocalDate first = upcoming(config) ? ctx.today()
                : ctx.today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return new DayRange(first, first.plusDays(6));
    }

    /** Seven columns when each is at least ~120 px (reference) wide and the area is wider than tall. */
    static boolean columns(Rectangle area, RenderContext ctx) {
        return area.width >= area.height && area.width / 7 >= ctx.px(120);
    }

    @Override
    protected void draw(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, List<CalendarEvent> events,
            Painter painter) {
        boolean upcoming = upcoming(config);
        AgendaOptions options = new AgendaOptions(config.getInt("maxItemsPerDay"), config.getBoolean("showAllDay"),
                upcoming);
        List<AgendaDay> week = upcoming ? AgendaQueries.nextSevenDays(events, ctx.now(), options)
                : AgendaQueries.week(events, ctx.now(), options);
        if (columns(area, ctx)) {
            for (int i = 0; i < 7; i++) {
                int left = area.x + Math.floorDiv(i * area.width, 7);
                int right = area.x + Math.floorDiv((i + 1) * area.width, 7);
                Rectangle column = new Rectangle(left, area.y, right - left - (i < 6 ? ctx.px(6) : 0), area.height);
                drawColumn(g, column, ctx, week.get(i), painter);
            }
        } else {
            for (int j = 0; j < 7; j++) {
                int top = area.y + Math.floorDiv(j * area.height, 7);
                int bottom = area.y + Math.floorDiv((j + 1) * area.height, 7);
                drawRow(g, new Rectangle(area.x, top, area.width, bottom - top), ctx, week.get(j), painter);
            }
        }
    }

    private void drawColumn(Graphics2D g, Rectangle column, RenderContext ctx, AgendaDay day, Painter painter) {
        boolean today = day.date().equals(ctx.today());
        int right = column.x + column.width;
        int bottom = column.y + column.height;
        Font headingFont = fitting(g, ctx.fonts().bold(1f), ctx.px(24), column.height - ctx.px(8));
        if (headingFont == null) {
            return;
        }
        FontMetrics heading = g.getFontMetrics(headingFont);
        int headingHeight = heading.getHeight() + ctx.px(8);
        String label = CalendarMessages.weekColumn(day.date(), ctx.locale());
        g.setColor(today ? ctx.palette().black() : ctx.palette().light());
        g.fillRect(column.x, column.y, column.width, headingHeight);
        g.setColor(today ? ctx.palette().white() : ctx.palette().black());
        g.setFont(headingFont);
        TextPainter.drawLine(g, TextPainter.ellipsize(label, heading, column.width - ctx.px(8)), column.x + ctx.px(4),
                column.y + ctx.px(4) + heading.getAscent(), column.width - ctx.px(8), TextPainter.Align.CENTER);

        int top = column.y + headingHeight + ctx.px(6);
        Font textFont = fitting(g, ctx.fonts().regular(1f), ctx.px(20), bottom - top);
        if (textFont == null) {
            return;
        }
        Font timeFont = ctx.fonts().bold(textFont.getSize2D());
        FontMetrics time = g.getFontMetrics(timeFont);
        FontMetrics text = g.getFontMetrics(textFont);
        int lineHeight = Math.max(time.getHeight(), text.getHeight());
        int bar = ctx.px(4);
        int inner = column.x + bar + ctx.px(5);
        int innerWidth = Math.max(1, right - inner);
        int markerSize = Math.min(lineHeight, ctx.px(22));
        int y = top;
        List<AgendaEntry> entries = day.entries();
        int hidden = day.hiddenCount();
        for (int k = 0; k < entries.size(); k++) {
            AgendaEntry entry = entries.get(k);
            List<String> titleLines = EntryRows.titleLines(title(entry.event()), text, innerWidth, 2, ctx.locale());
            int height = lineHeight * (1 + titleLines.size()) + ctx.px(6);
            boolean last = k == entries.size() - 1 && hidden == 0;
            if (y + height - ctx.px(6) + (last ? 0 : lineHeight) > bottom) {
                hidden += entries.size() - k;
                break;
            }
            painter.toneBar(g, entry.event(), column.x, y, bar, height - ctx.px(6));
            g.setFont(timeFont);
            g.setColor(ctx.palette().black());
            int timeRoom = innerWidth - (painter.showMarker() ? markerSize + ctx.px(4) : 0);
            TextPainter.drawString(g, TextPainter.ellipsize(time(entry, ctx.locale()), time, Math.max(0, timeRoom)), inner,
                    y + time.getAscent());
            if (painter.showMarker() && right - markerSize - 1 >= inner) {
                painter.marker(g, entry.event(), right - markerSize - 1, y + (lineHeight - markerSize) / 2, markerSize);
            }
            g.setFont(textFont);
            for (int line = 0; line < titleLines.size(); line++) {
                TextPainter.drawString(g, titleLines.get(line), inner, y + lineHeight * (line + 1) + text.getAscent());
            }
            y += height;
        }
        drawMore(g, ctx, text, textFont, hidden, inner, innerWidth, Math.min(y, bottom - lineHeight), top, lineHeight);
    }

    private void drawRow(Graphics2D g, Rectangle row, RenderContext ctx, AgendaDay day, Painter painter) {
        boolean today = day.date().equals(ctx.today());
        int right = row.x + row.width;
        if (today) {
            g.setColor(ctx.palette().light());
            g.fillRect(row.x, row.y, row.width, row.height);
            g.setColor(ctx.palette().black());
            g.fillRect(row.x, row.y, Math.min(ctx.px(6), row.width), row.height);
        }
        g.setColor(ctx.palette().medium());
        g.fillRect(row.x, row.y + row.height - 1, row.width, 1);

        int top = row.y + Math.min(ctx.px(4), row.height / 8);
        int bottom = row.y + row.height - Math.min(ctx.px(2), row.height / 8) - 1;
        // fonts shrink with the row; a row too low for even small text keeps only its separator
        Font dayFont = fitting(g, ctx.fonts().bold(1f), ctx.px(24), bottom - top);
        Font textFont = fitting(g, ctx.fonts().regular(1f), ctx.px(22), bottom - top);
        if (dayFont == null || textFont == null) {
            return;
        }
        FontMetrics dayMetrics = g.getFontMetrics(dayFont);
        int labelWidth = Math.min(ctx.px(96), row.width / 4);
        int pad = Math.min(ctx.px(10), Math.max(1, row.width / 30));
        int labelRoom = labelWidth - pad;
        g.setColor(ctx.palette().black());
        g.setFont(dayFont);
        TextPainter.drawString(g, TextPainter.ellipsize(CalendarMessages.dayShort(day.date(), ctx.locale()), dayMetrics,
                Math.max(0, labelRoom)), row.x + pad, top + dayMetrics.getAscent());
        Font dateFont = ctx.fonts().regular(Math.min(ctx.px(20), dayFont.getSize2D()));
        FontMetrics dateMetrics = g.getFontMetrics(dateFont);
        if (top + dayMetrics.getHeight() + dateMetrics.getHeight() <= bottom) {
            g.setFont(dateFont);
            TextPainter.drawString(g, TextPainter.ellipsize(CalendarMessages.dayMonth(day.date(), ctx.locale()), dateMetrics, Math.max(0, labelRoom)), row.x + pad,
                    top + dayMetrics.getHeight() + dateMetrics.getAscent());
        }

        Font timeFont = ctx.fonts().bold(textFont.getSize2D());
        FontMetrics time = g.getFontMetrics(timeFont);
        FontMetrics text = g.getFontMetrics(textFont);
        int lineHeight = Math.max(time.getHeight(), text.getHeight());
        int markerSize = Math.min(lineHeight - ctx.px(2), ctx.px(24));
        int left = row.x + labelWidth + pad;
        int timeWidth = Math.max(TextPainter.width(time, CalendarMessages.get(ctx.locale(), "allDay")),
                TextPainter.width(time, "–00:00"));
        int y = top;
        List<AgendaEntry> entries = day.entries();
        int hidden = day.hiddenCount();
        for (int k = 0; k < entries.size(); k++) {
            boolean last = k == entries.size() - 1 && hidden == 0;
            if (y + lineHeight * (last ? 1 : 2) > bottom) {
                hidden += entries.size() - k;
                break;
            }
            AgendaEntry entry = entries.get(k);
            int x = left;
            if (x + ctx.px(5) > right) {
                hidden += entries.size() - k;
                break;
            }
            painter.toneBar(g, entry.event(), x, y + ctx.px(2), ctx.px(5), Math.max(1, lineHeight - ctx.px(4)));
            x += ctx.px(5) + ctx.px(8);
            if (painter.showMarker() && markerSize >= 6 && x + markerSize + 1 <= right) {
                painter.marker(g, entry.event(), x, y + (lineHeight - markerSize) / 2, markerSize);
                x += markerSize + ctx.px(8);
            }
            g.setFont(timeFont);
            g.setColor(ctx.palette().black());
            String timeText = TextPainter.ellipsize(time(entry, ctx.locale()), time, Math.max(0, right - x));
            TextPainter.drawString(g, timeText, x, y + time.getAscent());
            x += timeWidth + ctx.px(10);
            if (right - x > TextPainter.width(text, "…")) {
                g.setFont(textFont);
                TextPainter.drawString(g, TextPainter.ellipsize(title(entry.event()), text, right - x), x, y + text.getAscent());
            }
            y += lineHeight;
        }
        drawMore(g, ctx, text, textFont, hidden, left, right - left, Math.min(y, bottom - lineHeight), top, lineHeight);
    }

    /** "+ n weitere" as a whole line inside [top, top + room], or nothing. */
    private static void drawMore(Graphics2D g, RenderContext ctx, FontMetrics metrics, Font font, int hidden, int x,
            int width, int y, int top, int lineHeight) {
        if (hidden <= 0 || y < top || width <= TextPainter.width(metrics, "…")) {
            return;
        }
        g.setFont(font);
        g.setColor(ctx.palette().dark());
        TextPainter.drawString(g, TextPainter.ellipsize(CalendarMessages.get(ctx.locale(), "more", hidden), metrics, width), x,
                y + metrics.getAscent());
    }

    /**
     * {@code base} at {@code maxSize} or smaller, so that one line is at most {@code maxLineHeight} high;
     * {@code null} if not even {@value #MIN_FONT_PX} px fit.
     */
    static Font fitting(Graphics2D g, Font base, float maxSize, int maxLineHeight) {
        for (float size = maxSize; size >= MIN_FONT_PX; size -= 1f) {
            Font font = base.deriveFont(size);
            if (g.getFontMetrics(font).getHeight() <= maxLineHeight) {
                return font;
            }
        }
        return null;
    }

    /** Smallest text size the week widget uses before it leaves a day empty. */
    static final float MIN_FONT_PX = 9f;
}
