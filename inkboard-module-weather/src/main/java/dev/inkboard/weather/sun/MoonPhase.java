package dev.inkboard.weather.sun;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * The eight names of the moon's phase. A principal phase (new moon, first quarter, full moon, last quarter) names
 * the whole local calendar day on which its instant falls, as calendars and almanacs do; the days in between get
 * the intermediate name from the elongation (waxing/waning) and the illuminated fraction (crescent below half,
 * gibbous above).
 */
public enum MoonPhase {
    NEW_MOON, WAXING_CRESCENT, FIRST_QUARTER, WAXING_GIBBOUS, FULL_MOON, WANING_GIBBOUS, LAST_QUARTER,
    WANING_CRESCENT;

    /** The phase name of the local day of {@code now} in {@code zone}. */
    public static MoonPhase of(Instant now, ZoneId zone) {
        LocalDate date = now.atZone(zone).toLocalDate();
        Instant start = date.atStartOfDay(zone).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
        for (LunarPhases.Phase principal : LunarPhases.Phase.values()) {
            // the first instant at or after the start of the day
            Instant instant = LunarPhases.next(principal, start.minusMillis(1));
            if (instant.isBefore(end)) {
                return principal(principal);
            }
        }
        boolean waxing = LunarPosition.waxing(now);
        boolean gibbous = LunarPosition.illuminatedFraction(now) >= 0.5;
        if (waxing) {
            return gibbous ? WAXING_GIBBOUS : WAXING_CRESCENT;
        }
        return gibbous ? WANING_GIBBOUS : WANING_CRESCENT;
    }

    private static MoonPhase principal(LunarPhases.Phase phase) {
        return switch (phase) {
            case NEW -> NEW_MOON;
            case FIRST_QUARTER -> FIRST_QUARTER;
            case FULL -> FULL_MOON;
            case LAST_QUARTER -> LAST_QUARTER;
        };
    }
}
