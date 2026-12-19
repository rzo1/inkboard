package dev.inkboard.waste.refresh;

import dev.inkboard.spi.settings.SettingsStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

/**
 * Module settings of the waste module (in the core's settings store, edited in the web UI).
 *
 * <p>{@value #ZONE_KEY}: the time zone that decides the day of a timed pickup given in UTC or another zone (all-day
 * pickups, the usual case, do not depend on it). Default {@value #DEFAULT_ZONE}.
 *
 * <p>The cache window is {@value #DAYS_BEFORE} days before today to {@value #DAYS_AFTER} days after it: the widget
 * looks at most a year ahead, and the margin keeps it complete when the source is unreachable for weeks.
 */
@ApplicationScoped
public class WasteSettings {

    public static final String ZONE_KEY = "waste.timezone";
    public static final String DEFAULT_ZONE = "Europe/Berlin";
    public static final int DAYS_BEFORE = 7;
    public static final int DAYS_AFTER = 400;

    /** The cache window, inclusive. */
    public record Window(LocalDate from, LocalDate to) {
    }

    @Inject
    private SettingsStore settings;

    /** For tests without CDI. */
    public static WasteSettings of(SettingsStore settings) {
        WasteSettings result = new WasteSettings();
        result.settings = settings;
        return result;
    }

    public ZoneId zone() {
        return parse(settings.get(ZONE_KEY).orElse(null)).orElse(ZoneId.of(DEFAULT_ZONE));
    }

    public void setZone(ZoneId zone) {
        settings.put(ZONE_KEY, zone.getId());
    }

    public Window window(Instant now) {
        return window(now, zone());
    }

    public static Window window(Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        return new Window(today.minusDays(DAYS_BEFORE), today.plusDays(DAYS_AFTER));
    }

    /** An IANA region id ({@code Area/Location}) or {@code UTC} the JDK knows; empty otherwise. */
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
