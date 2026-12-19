package dev.inkboard.calendar.widget;

import dev.inkboard.calendar.agenda.AgendaDay;
import dev.inkboard.calendar.agenda.AgendaEntry;
import dev.inkboard.calendar.agenda.AgendaOptions;
import dev.inkboard.calendar.agenda.AgendaQueries;
import dev.inkboard.calendar.cache.CalendarSource;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code calendar.today}: today's events in a larger font with the date as heading; ended events stay
 * (the whole day at a glance), long titles wrap to two lines.
 *
 * <p>When the widget is too low for the heading and one event (the minimum height of 2 rows), it drops
 * the heading and lists the events that have not ended yet, one line each, so at least the next event
 * is always visible.
 */
@ApplicationScoped
public class TodayWidget extends CalendarWidget {

    public static final String ID = "calendar.today";

    public TodayWidget() {
    }

    public TodayWidget(CalendarSource source) {
        super(source);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return CalendarMessages.text("widget.today.name");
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
    protected void addFields(ConfigSchema.Builder builder) {
        builder.integer("maxItems", CalendarMessages.text("config.maxItems"), 0, 0, 50)
                .bool("showLocation", CalendarMessages.text("config.showLocation"), true);
    }

    @Override
    protected DayRange days(JsonObject config, RenderContext ctx) {
        return new DayRange(ctx.today(), ctx.today());
    }

    @Override
    protected void draw(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, List<CalendarEvent> events,
            Painter painter) {
        int maxItems = config.getInt("maxItems");
        boolean showAllDay = config.getBoolean("showAllDay");
        boolean showLocation = config.getBoolean("showLocation");
        AgendaDay day = AgendaQueries.today(events, ctx.now(), new AgendaOptions(maxItems, showAllDay, false));
        Font headingFont = ctx.fonts().bold(ctx.px(36));
        FontMetrics metrics = g.getFontMetrics(headingFont);
        int top = metrics.getHeight() + ctx.px(6) + ctx.px(14); // heading, rule (inside the 14 px), space
        Rectangle list = new Rectangle(area.x, area.y + top, area.width, Math.max(0, area.height - top));
        EntryRows.Style style = new EntryRows.Style(32, 2, showLocation);
        // Too low for the heading plus two entries (or the only one): the events get the room, not the date
        // (at h=2 the heading left one all-day item and "+ 3 weitere", the next appointment was hidden).
        if (!day.isEmpty() && EntryRows.entriesThatFit(g, list, ctx, rows(day), day.hiddenCount(), painter, style)
                < Math.min(2, day.entries().size())) {
            drawCompact(g, area, ctx, events, painter, day, new AgendaOptions(maxItems, showAllDay, true),
                    showLocation);
            return;
        }
        LocalDate today = ctx.today();
        g.setFont(headingFont);
        g.setColor(ctx.palette().black());
        TextPainter.drawString(g, TextPainter.ellipsize(CalendarMessages.dateLong(today, ctx.locale()), metrics, area.width), area.x,
                area.y + metrics.getAscent());
        g.fillRect(area.x, area.y + metrics.getHeight() + ctx.px(6), area.width, Math.max(1, ctx.px(3)));
        if (day.isEmpty()) {
            g.setFont(ctx.fonts().regular(ctx.px(30)));
            g.setColor(ctx.palette().dark());
            TextPainter.drawLines(g, List.of(CalendarMessages.get(ctx.locale(), "noEvents")), list,
                    TextPainter.Align.LEFT);
            return;
        }
        EntryRows.paint(g, list, ctx, rows(day), day.hiddenCount(), painter, style);
    }

    /**
     * Minimum height: no date heading, the events that have not ended yet (all of today's if every one has
     * ended), one line per title; the font shrinks a little if even one line does not fit otherwise.
     */
    private static void drawCompact(Graphics2D g, Rectangle area, RenderContext ctx, List<CalendarEvent> events,
            Painter painter, AgendaDay wholeDay, AgendaOptions upcomingOptions, boolean showLocation) {
        AgendaDay upcoming = AgendaQueries.today(events, ctx.now(), upcomingOptions);
        AgendaDay day = upcoming.isEmpty() ? wholeDay : upcoming;
        List<EntryRows.Row> rows = rows(day);
        EntryRows.Style style = null;
        for (double size : new double[] {32, 28, 24}) {
            style = new EntryRows.Style(size, 1, showLocation);
            if (EntryRows.entriesThatFit(g, area, ctx, rows, day.hiddenCount(), painter, style) > 0) {
                break;
            }
        }
        EntryRows.paint(g, area, ctx, rows, day.hiddenCount(), painter, style);
    }

    private static List<EntryRows.Row> rows(AgendaDay day) {
        List<EntryRows.Row> rows = new ArrayList<>();
        for (AgendaEntry entry : day.entries()) {
            rows.add(new EntryRows.Entry(entry));
        }
        return rows;
    }
}
