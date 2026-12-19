package dev.inkboard.mealplan.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Week arithmetic for a moment in a zone. "Today" is always the local date of {@code now} in the
 * given zone (the target's timezone), never the JVM default zone.
 */
public final class MealWeeks {

    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Berlin");

    private MealWeeks() {
    }

    public static LocalDate today(Instant now, ZoneId zone) {
        return LocalDate.ofInstant(Objects.requireNonNull(now, "now"), zoneOrDefault(zone));
    }

    /** The ISO week (Monday to Sunday) containing today. */
    public static IsoWeek isoWeek(Instant now, ZoneId zone) {
        return IsoWeek.of(today(now, zone));
    }

    /** Monday to Sunday of the current week. */
    public static DateRange currentWeek(Instant now, ZoneId zone) {
        return isoWeek(now, zone).days();
    }

    /** Today and the six following days. */
    public static DateRange nextSevenDays(Instant now, ZoneId zone) {
        LocalDate today = today(now, zone);
        return new DateRange(today, today.plusDays(6));
    }

    public static ZoneId zoneOrDefault(ZoneId zone) {
        return zone == null ? DEFAULT_ZONE : zone;
    }
}
