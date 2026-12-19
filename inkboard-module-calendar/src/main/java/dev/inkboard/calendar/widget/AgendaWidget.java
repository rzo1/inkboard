package dev.inkboard.calendar.widget;

import dev.inkboard.calendar.agenda.AgendaDay;
import dev.inkboard.calendar.agenda.AgendaEntry;
import dev.inkboard.calendar.agenda.AgendaOptions;
import dev.inkboard.calendar.agenda.AgendaQueries;
import dev.inkboard.calendar.agenda.AgendaView;
import dev.inkboard.calendar.cache.CalendarSource;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** {@code calendar.agenda}: the events of the next N days, grouped by day, ended ones left out. */
@ApplicationScoped
public class AgendaWidget extends CalendarWidget {

    public static final String ID = "calendar.agenda";

    public AgendaWidget() {
    }

    public AgendaWidget(CalendarSource source) {
        super(source);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return CalendarMessages.text("widget.agenda.name");
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 2);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 6);
    }

    @Override
    protected void addFields(ConfigSchema.Builder builder) {
        builder.integer("daysAhead", CalendarMessages.text("config.daysAhead"), 7, 1, 31)
                .integer("maxItems", CalendarMessages.text("config.maxItems"), 0, 0, 100)
                .bool("showLocation", CalendarMessages.text("config.showLocation"), false);
    }

    @Override
    protected DayRange days(JsonObject config, RenderContext ctx) {
        LocalDate today = ctx.today();
        return new DayRange(today, today.plusDays(config.getInt("daysAhead") - 1L));
    }

    @Override
    protected void draw(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx, List<CalendarEvent> events,
            Painter painter) {
        int daysAhead = config.getInt("daysAhead");
        AgendaView view = AgendaQueries.upcoming(events, ctx.now(), daysAhead,
                new AgendaOptions(config.getInt("maxItems"), config.getBoolean("showAllDay"), true));
        if (view.days().isEmpty()) {
            g.setFont(ctx.fonts().regular(ctx.px(28)));
            g.setColor(ctx.palette().dark());
            String text = daysAhead == 1 ? CalendarMessages.get(ctx.locale(), "noEvents")
                    : CalendarMessages.get(ctx.locale(), "noEventsDays", daysAhead);
            TextPainter.drawLines(g, TextPainter.wrap(text, g.getFontMetrics(), area.width, ctx.locale()), area,
                    TextPainter.Align.LEFT);
            return;
        }
        LocalDate today = ctx.today();
        List<EntryRows.Row> rows = new ArrayList<>();
        for (AgendaDay day : view.days()) {
            String heading = CalendarMessages.relativeDay(day.date(), today, ctx.locale());
            if (day.date().equals(today) || day.date().equals(today.plusDays(1))) {
                heading += ", " + CalendarMessages.dateShort(day.date(), ctx.locale());
            }
            rows.add(new EntryRows.Heading(heading));
            for (AgendaEntry entry : day.entries()) {
                rows.add(new EntryRows.Entry(entry));
            }
        }
        EntryRows.paint(g, area, ctx, rows, view.hiddenCount(), painter,
                new EntryRows.Style(28, 1, config.getBoolean("showLocation")));
    }
}
