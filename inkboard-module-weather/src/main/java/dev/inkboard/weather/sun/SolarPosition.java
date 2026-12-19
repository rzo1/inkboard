package dev.inkboard.weather.sun;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * Sun position after the NOAA solar calculator (Meeus-based spreadsheet equations, accuracy about one minute
 * for sunrise/sunset between ±72° latitude). No library. The only solar code of Inkboard: the weather icons'
 * day/night, the sun part of the {@code weather.sunmoon} widget ({@link #day}) and the sun's longitude that the
 * moon's illumination needs ({@link #apparentLongitudeDegrees}) all come from here.
 *
 * <p>"Day" means the upper limb of the sun is above the horizon: geometric elevation above
 * {@value #SUNRISE_ELEVATION_DEG}° (34' refraction plus 16' semi-diameter), the same definition as for
 * sunrise and sunset.
 */
public final class SolarPosition {

    /** Geometric sun elevation at official sunrise/sunset. */
    public static final double SUNRISE_ELEVATION_DEG = -0.833;

    /** Geometric sun elevation at the begin of civil dawn and the end of civil dusk. */
    public static final double CIVIL_TWILIGHT_DEG = -6.0;

    private SolarPosition() {
    }

    /** Geometric (refraction-free) elevation of the sun's centre in degrees. */
    public static double elevationDegrees(double latitude, double longitude, Instant time) {
        Sun sun = Sun.at(julianCentury(time));
        double utcMinutes = minutesOfUtcDay(time);
        double trueSolarTime = utcMinutes + sun.equationOfTimeMinutes + 4 * longitude;
        trueSolarTime = ((trueSolarTime % 1440) + 1440) % 1440;
        double hourAngle = trueSolarTime / 4 - 180;
        double lat = Math.toRadians(latitude);
        double decl = Math.toRadians(sun.declinationDeg);
        double cosZenith = Math.sin(lat) * Math.sin(decl)
                + Math.cos(lat) * Math.cos(decl) * Math.cos(Math.toRadians(hourAngle));
        double zenith = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cosZenith))));
        return 90 - zenith;
    }

    /** Whether the sun is up (upper limb above the horizon) at the given place and time. */
    public static boolean isDaylight(double latitude, double longitude, Instant time) {
        return elevationDegrees(latitude, longitude, time) > SUNRISE_ELEVATION_DEG;
    }

    /**
     * Sunrise and sunset of a local calendar day. Empty sunrise/sunset in polar day or night
     * ({@link SunTimes#polarDay()} tells which).
     */
    public static SunTimes sunTimes(LocalDate date, ZoneId zone, double latitude, double longitude) {
        Optional<ZonedDateTime> rise = crossing(date, zone, latitude, longitude, SUNRISE_ELEVATION_DEG, true);
        Optional<ZonedDateTime> set = crossing(date, zone, latitude, longitude, SUNRISE_ELEVATION_DEG, false);
        boolean polarDay = false;
        if (rise.isEmpty() || set.isEmpty()) {
            polarDay = elevationDegrees(latitude, longitude, solarNoon(date, zone, longitude).toInstant())
                    > SUNRISE_ELEVATION_DEG;
        }
        return new SunTimes(rise, set, polarDay);
    }

    /**
     * The sun's day at a place: civil dawn, sunrise, solar noon, sunset, civil dusk and the day length. "The day"
     * is the solar day around the local noon of {@code date}; the result is in {@code zone}, so a DST switch day
     * (23 or 25 hours) needs no special handling: the instants are computed in UTC and only displayed locally.
     */
    public static SunDay day(LocalDate date, ZoneId zone, double latitude, double longitude) {
        SunTimes times = sunTimes(date, zone, latitude, longitude);
        Optional<ZonedDateTime> dawn = crossing(date, zone, latitude, longitude, CIVIL_TWILIGHT_DEG, true);
        Optional<ZonedDateTime> dusk = crossing(date, zone, latitude, longitude, CIVIL_TWILIGHT_DEG, false);
        return new SunDay(date, dawn, times.sunrise(), solarNoon(date, zone, longitude), times.sunset(), dusk,
                times.polarDay());
    }

    /**
     * The moment the sun's centre crosses {@code elevationDeg} (rising or setting) on the solar day around the
     * local noon of {@code date}; empty if it stays above or below that elevation all day (polar day or night,
     * or no civil twilight in a northern summer night).
     */
    public static Optional<ZonedDateTime> crossing(LocalDate date, ZoneId zone, double latitude, double longitude,
            double elevationDeg, boolean rising) {
        return event(solarDayBase(date, zone, longitude), latitude, longitude, elevationDeg, rising)
                .map(instant -> instant.atZone(zone));
    }

    /** Solar noon (the sun's transit) of the solar day around the local noon of {@code date}. */
    public static ZonedDateTime solarNoon(LocalDate date, ZoneId zone, double longitude) {
        Instant midnight = solarDayBase(date, zone, longitude);
        Instant estimate = meanNoon(midnight, longitude);
        for (int iteration = 0; iteration < 2; iteration++) {
            Sun sun = Sun.at(julianCentury(estimate));
            estimate = midnight.plusMillis(Math.round((720 - 4 * longitude - sun.equationOfTimeMinutes) * 60_000));
        }
        return estimate.atZone(zone);
    }

    /**
     * The sun's apparent geocentric ecliptic longitude in degrees (0..360), NOAA formula. Used for the moon's
     * elongation and illuminated fraction.
     */
    public static double apparentLongitudeDegrees(Instant time) {
        return Sun.normalize(Sun.at(julianCentury(time)).apparentLongitudeDeg);
    }

    /**
     * The UTC midnight from which the NOAA formulas count the minutes of the solar day that belongs to the local
     * date {@code date} in {@code zone}: of the mean solar noons (12:00 local mean solar time) of the UTC dates
     * around it, the one closest to 12:00 civil time of {@code date}. Anchoring at the UTC date itself would pick
     * the next or previous local day in zones far from their meridian (Kiritimati UTC+14 at 157° W, Samoa,
     * Tonga, Chatham).
     */
    static Instant solarDayBase(LocalDate date, ZoneId zone, double longitude) {
        Instant localNoon = date.atTime(12, 0).atZone(zone).toInstant();
        LocalDate utcDate = localNoon.atZone(ZoneOffset.UTC).toLocalDate();
        Instant best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int offset = -1; offset <= 1; offset++) {
            Instant midnight = utcDate.plusDays(offset).atStartOfDay(ZoneOffset.UTC).toInstant();
            long distance = Math.abs(Duration.between(localNoon, meanNoon(midnight, longitude)).toSeconds());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = midnight;
            }
        }
        return best;
    }

    /** 12:00 local mean solar time of the UTC date starting at {@code midnight}. */
    private static Instant meanNoon(Instant midnight, double longitude) {
        return midnight.plusSeconds(Math.round((720 - 4 * longitude) * 60));
    }

    private static Optional<Instant> event(Instant midnight, double latitude, double longitude,
            double elevationDeg, boolean rising) {
        // first estimate around solar noon of that day, then refine the event at its own time
        Instant estimate = meanNoon(midnight, longitude);
        Instant result = null;
        for (int iteration = 0; iteration < 3; iteration++) {
            Sun sun = Sun.at(julianCentury(estimate));
            double lat = Math.toRadians(latitude);
            double decl = Math.toRadians(sun.declinationDeg);
            double cosHa = Math.cos(Math.toRadians(90 - elevationDeg)) / (Math.cos(lat) * Math.cos(decl))
                    - Math.tan(lat) * Math.tan(decl);
            if (cosHa > 1 || cosHa < -1) {
                return Optional.empty();
            }
            double haDeg = Math.toDegrees(Math.acos(cosHa));
            double noonMinutes = 720 - 4 * longitude - sun.equationOfTimeMinutes;
            double minutes = noonMinutes + (rising ? -4 * haDeg : 4 * haDeg);
            result = midnight.plusMillis(Math.round(minutes * 60_000));
            estimate = result;
        }
        return Optional.of(result);
    }

    /** Julian day (UT) of an instant. */
    static double julianDay(Instant t) {
        return t.toEpochMilli() / 86_400_000.0 + 2440587.5;
    }

    /** Julian centuries since J2000.0 (UT; the difference to TT is irrelevant at this accuracy). */
    static double julianCentury(Instant t) {
        return (julianDay(t) - 2451545.0) / 36525.0;
    }

    private static double minutesOfUtcDay(Instant t) {
        long millisOfDay = Math.floorMod(t.toEpochMilli(), 86_400_000L);
        return millisOfDay / 60_000.0;
    }

    /** Declination and equation of time for a Julian century (NOAA spreadsheet formulas). */
    private record Sun(double declinationDeg, double equationOfTimeMinutes, double apparentLongitudeDeg) {
        static Sun at(double t) {
            double l0 = normalize(280.46646 + t * (36000.76983 + t * 0.0003032));
            double m = 357.52911 + t * (35999.05029 - 0.0001537 * t);
            double e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t);
            double mr = Math.toRadians(m);
            double c = Math.sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t))
                    + Math.sin(2 * mr) * (0.019993 - 0.000101 * t)
                    + Math.sin(3 * mr) * 0.000289;
            double trueLong = l0 + c;
            double omega = 125.04 - 1934.136 * t;
            double lambda = trueLong - 0.00569 - 0.00478 * Math.sin(Math.toRadians(omega));
            double eps0 = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60;
            double eps = eps0 + 0.00256 * Math.cos(Math.toRadians(omega));
            double decl = Math.toDegrees(Math.asin(Math.sin(Math.toRadians(eps)) * Math.sin(Math.toRadians(lambda))));
            double y = Math.pow(Math.tan(Math.toRadians(eps / 2)), 2);
            double l0r = Math.toRadians(l0);
            double eot = 4 * Math.toDegrees(y * Math.sin(2 * l0r) - 2 * e * Math.sin(mr)
                    + 4 * e * y * Math.sin(mr) * Math.cos(2 * l0r)
                    - 0.5 * y * y * Math.sin(4 * l0r) - 1.25 * e * e * Math.sin(2 * mr));
            return new Sun(decl, eot, lambda);
        }

        static double normalize(double deg) {
            return ((deg % 360) + 360) % 360;
        }
    }

    /**
     * @param sunrise  local sunrise, empty in polar day/night
     * @param sunset   local sunset, empty in polar day/night
     * @param polarDay if sunrise or sunset is missing: {@code true} = sun up all day, {@code false} = polar night
     */
    public record SunTimes(Optional<ZonedDateTime> sunrise, Optional<ZonedDateTime> sunset, boolean polarDay) {
    }

    /**
     * The sun's day at a place, all times in the requested zone.
     *
     * @param date     the local calendar day
     * @param dawn     begin of civil dawn (sun 6° below the horizon), empty if the sun stays above or below -6°
     * @param sunrise  sunrise, empty in polar day or night
     * @param noon     solar noon (transit)
     * @param sunset   sunset, empty in polar day or night
     * @param dusk     end of civil dusk, empty like {@code dawn}
     * @param polarDay if sunrise or sunset is missing: {@code true} = sun up all day, {@code false} = polar night
     */
    public record SunDay(LocalDate date, Optional<ZonedDateTime> dawn, Optional<ZonedDateTime> sunrise,
            ZonedDateTime noon, Optional<ZonedDateTime> sunset, Optional<ZonedDateTime> dusk, boolean polarDay) {

        /** The sun neither rises nor sets on this day (polar day or polar night). */
        public boolean polar() {
            return sunrise.isEmpty() && sunset.isEmpty();
        }

        /**
         * Time the sun is up during this solar day (solar noon ± 12 h): between sunrise and sunset; 24 h in polar
         * day, 0 in polar night. On the day at the edge of the midnight sun that has only one of the two events,
         * the sun is up on the other side up to the solar midnight: sunset only (the sun has been up since
         * yesterday) counts from the solar midnight before, sunrise only (it does not set tonight) up to the solar
         * midnight after. Always present.
         */
        public Optional<Duration> dayLength() {
            if (sunrise.isPresent() && sunset.isPresent()) {
                return Optional.of(Duration.between(sunrise.get(), sunset.get()));
            }
            if (polar()) {
                return Optional.of(polarDay ? Duration.ofHours(24) : Duration.ZERO);
            }
            Duration length = sunrise.isPresent()
                    ? Duration.between(sunrise.get(), noon.plusHours(12))
                    : Duration.between(noon.minusHours(12), sunset.get());
            return Optional.of(length.isNegative() ? Duration.ZERO
                    : length.compareTo(Duration.ofHours(24)) > 0 ? Duration.ofHours(24) : length);
        }

        /** Only one of sunrise and sunset happens on this solar day (edge of the polar season). */
        public boolean oneEventOnly() {
            return sunrise.isPresent() != sunset.isPresent();
        }
    }
}
