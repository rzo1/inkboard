package dev.inkboard.calendar.widget;

import dev.inkboard.calendar.agenda.AgendaEntry;
import dev.inkboard.calendar.cache.CalendarSource;
import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.cache.SubscriptionView;
import dev.inkboard.calendar.model.CalendarEvent;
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
import jakarta.inject.Inject;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Common part of the calendar widgets: the configuration fields for choosing calendars and persons,
 * the data states (no calendars, nothing fetched yet, unreachable), the data report for the footer's
 * stale marker and the painting of tone bars and person markers.
 *
 * <p>Reads only the cache ({@link CalendarSource}): rendering never waits for the network.
 */
public abstract class CalendarWidget implements WidgetType {

    /** Source id of the footer's stale marker; the oldest data of all shown calendars counts. */
    public static final String SOURCE_ID = "calendar";

    @Inject
    CalendarSource source;

    protected CalendarWidget() {
    }

    protected CalendarWidget(CalendarSource source) {
        this.source = source;
    }

    /** The days whose events this widget needs, in the target's zone: [first, last]. */
    protected abstract DayRange days(JsonObject config, RenderContext ctx);

    /** Fields of the concrete widget, after the common ones. */
    protected abstract void addFields(ConfigSchema.Builder builder);

    /** Draws the events (data exists for at least one chosen calendar). */
    protected abstract void draw(Graphics2D g, Rectangle area, JsonObject config, RenderContext ctx,
            List<CalendarEvent> events, Painter painter);

    /** Inclusive day range. */
    protected record DayRange(LocalDate first, LocalDate last) {
    }

    @Override
    public ConfigSchema configSchema() {
        List<ConfigOption> options = new ArrayList<>();
        try {
            for (SubscriptionView view : source.subscriptions()) {
                options.add(ConfigOption.of(view.calendarId(), view.name(), view.name()));
            }
        } catch (RuntimeException e) {
            // the editor still works with an empty list; rendering reports the database problem itself
        }
        ConfigSchema.Builder builder = ConfigSchema.builder()
                .multiSelect("calendars", CalendarMessages.text("config.calendars"), List.of(), options)
                .persons("persons", CalendarMessages.text("config.persons"), ConfigField.EmptyMeans.ALL, true)
                .bool("includeShared", CalendarMessages.text("config.includeShared"), true)
                .bool("showAllDay", CalendarMessages.text("config.showAllDay"), true)
                .bool("showPersonMarker", CalendarMessages.text("config.showPersonMarker"), true);
        addFields(builder);
        return builder.build();
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        Locale locale = ctx.locale();
        List<SubscriptionView> all = source.subscriptions();
        if (all.isEmpty()) {
            NoticeBox.paintInfo(g, bounds, ctx, CalendarMessages.get(locale, "noCalendars.title"),
                    CalendarMessages.get(locale, "noCalendars.detail"));
            return;
        }
        List<SubscriptionView> chosen = select(all, config);
        if (chosen.isEmpty()) {
            NoticeBox.paintInfo(g, bounds, ctx, CalendarMessages.get(locale, "noMatch.title"),
                    CalendarMessages.get(locale, "noMatch.detail"));
            return;
        }
        List<SubscriptionView> withData = chosen.stream().filter(view -> view.state().hasData()).toList();
        List<SubscriptionView> failing = chosen.stream().filter(view -> view.state().failing()).toList();
        if (withData.isEmpty()) {
            if (failing.isEmpty()) {
                NoticeBox.paintInfo(g, bounds, ctx, CalendarMessages.get(locale, "loading.title"),
                        CalendarMessages.get(locale, "loading.detail"));
            } else {
                FetchState state = failing.get(0).state();
                // the category in the target's language; the technical (English) detail is for the status page
                NoticeBox.paint(g, bounds, ctx, CalendarMessages.get(locale, "unreachable.title"),
                        failing.get(0).name() + ": " + CalendarMessages.failure(state.lastErrorCode()).get(locale));
            }
            return;
        }
        for (SubscriptionView view : withData) {
            FetchState state = view.state();
            Instant dataTime = state.lastSuccess() != null ? state.lastSuccess() : state.dataFetchedAt();
            ctx.reportData(SOURCE_ID, CalendarMessages.text("source.label"), dataTime, view.maxDataAge());
        }
        Rectangle area = new Rectangle(bounds);
        if (!failing.isEmpty()) {
            area = paintFailingLine(g, bounds, ctx, failing.size(), chosen.size());
        }
        DayRange range = days(config, ctx);
        ZoneId zone = ctx.zone();
        Instant from = range.first().atStartOfDay(zone).toInstant();
        Instant to = range.last().plusDays(1).atStartOfDay(zone).toInstant();
        List<CalendarEvent> events = source.events(withData.stream().map(SubscriptionView::id).toList(), from, to,
                zone);
        Map<String, SubscriptionView> byCalendar = new LinkedHashMap<>();
        withData.forEach(view -> byCalendar.put(view.calendarId(), view));
        draw(g, area, config, ctx, events, new Painter(ctx, byCalendar, config.getBoolean("showPersonMarker")));
    }

    /**
     * The enabled subscriptions the configuration asks for: the chosen calendars (all if none is
     * chosen), of the chosen persons (all if none), shared ones with {@code includeShared} or when
     * {@code "shared"} (household) is one of the chosen persons ({@code ["shared"]} alone: only the shared
     * calendars). A person that no longer exists owns nothing; its calendars are shared now.
     */
    static List<SubscriptionView> select(List<SubscriptionView> all, JsonObject config) {
        Set<String> calendars = strings(config.get("calendars"));
        Set<String> persons = strings(config.get("persons"));
        boolean includeShared = !config.containsKey("includeShared") || config.getBoolean("includeShared");
        List<SubscriptionView> chosen = new ArrayList<>();
        for (SubscriptionView view : all) {
            if (!view.enabled()) {
                continue;
            }
            if (!calendars.isEmpty() && !calendars.contains(view.calendarId())) {
                continue;
            }
            PersonRef owner = view.owner();
            if (owner.isShared()) {
                if (!includeShared && !persons.contains(ConfigField.SHARED)) {
                    continue;
                }
            } else if (!persons.isEmpty() && !persons.contains(Long.toString(owner.id()))) {
                continue;
            }
            chosen.add(view);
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

    /** One line at the bottom: "! 1 von 3 Kalendern nicht erreichbar"; returns the area above it. */
    private static Rectangle paintFailingLine(Graphics2D g, Rectangle bounds, RenderContext ctx, int failing,
            int total) {
        g.setFont(ctx.fonts().bold(ctx.px(22)));
        FontMetrics metrics = g.getFontMetrics();
        int height = metrics.getHeight() + ctx.px(4);
        if (bounds.height < height * 3) {
            return bounds;
        }
        int y = bounds.y + bounds.height - height;
        int baseline = y + ctx.px(4) + metrics.getAscent();
        // the shared warning sign, as in the other widgets' stale markers
        int sign = metrics.getAscent();
        NoticeBox.paintWarningSign(g, bounds.x, baseline - sign, sign, ctx);
        int textX = bounds.x + sign + ctx.px(6);
        g.setColor(ctx.palette().black());
        String text = TextPainter.ellipsize(CalendarMessages.get(ctx.locale(), "failing", failing, total), metrics,
                bounds.x + bounds.width - textX);
        TextPainter.drawString(g, text, textX, baseline);
        return new Rectangle(bounds.x, bounds.y, bounds.width, height > bounds.height ? 0 : bounds.height - height);
    }

    /** Paints the per-event decorations of the chosen calendars. */
    protected static final class Painter {

        private final RenderContext ctx;
        private final Map<String, SubscriptionView> byCalendar;
        private final boolean showMarker;

        Painter(RenderContext ctx, Map<String, SubscriptionView> byCalendar, boolean showMarker) {
            this.ctx = ctx;
            this.byCalendar = byCalendar;
            this.showMarker = showMarker;
        }

        public boolean showMarker() {
            return showMarker;
        }

        public Optional<SubscriptionView> calendar(CalendarEvent event) {
            return Optional.ofNullable(byCalendar.get(event.calendarId()));
        }

        /** Vertical bar in the calendar's gray tone with a thin dark frame (light tones stay visible). */
        public void toneBar(Graphics2D g, CalendarEvent event, int x, int y, int width, int height) {
            int tone = calendar(event).map(SubscriptionView::tone).orElse(5);
            g.setColor(ctx.palette().shade(tone / 15.0));
            g.fillRect(x, y, width, height);
            if (tone > 9) {
                g.setColor(ctx.palette().dark());
                g.drawRect(x, y, width - 1, height - 1);
            }
        }

        /** The owner's badge, or the household house for shared calendars. */
        public void marker(Graphics2D g, CalendarEvent event, int x, int y, int size) {
            PersonRef owner = calendar(event).map(SubscriptionView::owner).orElse(PersonRef.SHARED);
            Optional<Person> person = ctx.person(owner);
            if (person.isPresent()) {
                PersonMarkers.paint(g, person.get(), x, y, size, ctx);
            } else {
                PersonMarkers.paintShared(g, x, y, size, ctx);
            }
        }
    }

    // ---- text helpers shared by the widgets -----------------------------------------------

    /** "08:30", "ganztägig", or "bis 10:00" for the later days of a multi-day timed event. */
    protected static String time(AgendaEntry entry, Locale locale) {
        if (entry.allDay()) {
            return CalendarMessages.get(locale, "allDay");
        }
        if (entry.continuesFromBefore()) {
            return entry.continuesAfter() ? CalendarMessages.get(locale, "allDay")
                    : "–" + hhmm(entry.end().getHour(), entry.end().getMinute());
        }
        return hhmm(entry.start().getHour(), entry.start().getMinute());
    }

    /** Whether {@link #time} shows the all-day label for this entry (all-day, or spanning the whole day). */
    protected static boolean isAllDayLabel(AgendaEntry entry) {
        return entry.allDay() || (entry.continuesFromBefore() && entry.continuesAfter());
    }

    protected static String hhmm(int hour, int minute) {
        return (hour < 10 ? "0" : "") + hour + ":" + (minute < 10 ? "0" : "") + minute;
    }

    /** The title, or a dash for events without one. */
    protected static String title(CalendarEvent event) {
        String title = event.title().strip();
        return title.isEmpty() ? "–" : title;
    }
}
