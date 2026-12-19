package dev.inkboard.calendar.refresh;

import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.spi.settings.SettingsStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

/**
 * Module settings of the calendar (in the core's settings store, edited in the web UI).
 *
 * <p>{@value #ZONE_KEY}: the time zone in which events are expanded and cached. Events with a time
 * zone or in UTC are independent of it; it decides only for "floating" times (no TZID) and for the
 * day boundaries of the cache window. Default {@value #DEFAULT_ZONE}.
 *
 * <p>The cache window is {@value #DAYS_BEFORE} days before today to {@value #WINDOW_DAYS} days in total:
 * the week view needs the current week from Monday, the agenda up to 31 days ahead, and the margin keeps
 * the widgets complete when the source cannot be reached for a few days.
 */
@ApplicationScoped
public class CalendarSettings {

    public static final String ZONE_KEY = "calendar.timezone";
    public static final String DEFAULT_ZONE = "Europe/Berlin";
    public static final int DAYS_BEFORE = 7;
    public static final int WINDOW_DAYS = 70;

    @Inject
    private SettingsStore settings;

    /** For tests without CDI. */
    public static CalendarSettings of(SettingsStore settings) {
        CalendarSettings result = new CalendarSettings();
        result.settings = settings;
        return result;
    }

    public ZoneId zone() {
        return parse(settings.get(ZONE_KEY).orElse(null)).orElse(ZoneId.of(DEFAULT_ZONE));
    }

    public void setZone(ZoneId zone) {
        settings.put(ZONE_KEY, zone.getId());
    }

    /** The cache window that contains {@code now}. */
    public ExpansionWindow window(Instant now) {
        return window(now, zone());
    }

    public static ExpansionWindow window(Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        return ExpansionWindow.days(today.minusDays(DAYS_BEFORE), WINDOW_DAYS, zone);
    }

    /** An IANA zone id the JDK knows ({@code Area/Location} or {@code UTC}); empty otherwise. */
    public static Optional<ZoneId> parse(String text) {
        if (text == null || text.isBlank() || text.length() > 64) {
            return Optional.empty();
        }
        String id = text.strip();
        if (!id.equals("UTC") && !id.matches("[A-Za-z]+(/[A-Za-z0-9_+\\-]+)+")) {
            return Optional.empty();
        }
        try {
            return Optional.of(ZoneId.of(id));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }
}
