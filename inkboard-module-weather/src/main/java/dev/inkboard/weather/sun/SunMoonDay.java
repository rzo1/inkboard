package dev.inkboard.weather.sun;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

/**
 * Everything the {@code weather.sunmoon} widget shows for one moment at one place, computed offline from the
 * location and the time zone: today's sun (with yesterday's day length for the change), the moon's phase,
 * illuminated fraction, waxing/waning, today's moonrise/moonset and the next full and new moon.
 *
 * @param sun          today's sun
 * @param yesterday    yesterday's sun (only its day length is shown)
 * @param phase        phase name of today
 * @param illuminated  illuminated fraction 0..1 at {@code now}
 * @param waxing       whether the moon is waxing at {@code now}
 * @param moon         today's moonrise and moonset
 * @param nextFullMoon first full moon after {@code now}
 * @param nextNewMoon  first new moon after {@code now}
 */
public record SunMoonDay(SolarPosition.SunDay sun, SolarPosition.SunDay yesterday, MoonPhase phase,
        double illuminated, boolean waxing, LunarPosition.MoonTimes moon, Instant nextFullMoon, Instant nextNewMoon) {

    public static SunMoonDay compute(Instant now, ZoneId zone, double latitude, double longitude) {
        LocalDate today = now.atZone(zone).toLocalDate();
        return new SunMoonDay(SolarPosition.day(today, zone, latitude, longitude),
                SolarPosition.day(today.minusDays(1), zone, latitude, longitude), MoonPhase.of(now, zone),
                LunarPosition.illuminatedFraction(now), LunarPosition.waxing(now),
                LunarPosition.moonTimes(today, zone, latitude, longitude),
                LunarPhases.next(LunarPhases.Phase.FULL, now), LunarPhases.next(LunarPhases.Phase.NEW, now));
    }

    /** Day length today minus yesterday; empty if either is unknown. */
    public Optional<Duration> dayLengthChange() {
        Optional<Duration> todayLength = sun.dayLength();
        Optional<Duration> yesterdayLength = yesterday.dayLength();
        if (todayLength.isEmpty() || yesterdayLength.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(todayLength.get().minus(yesterdayLength.get()));
    }
}
