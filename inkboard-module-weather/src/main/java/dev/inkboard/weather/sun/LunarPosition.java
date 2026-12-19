package dev.inkboard.weather.sun;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * The moon's position, illuminated fraction and rise/set, no library.
 *
 * <p>Position: the low-precision lunar theory "MiniMoon" of O. Montenbruck and T. Pfleger, <i>Astronomy on the
 * Personal Computer</i> (the main periodic terms of Brown's theory as in Meeus ch. 47, truncated), geocentric
 * ecliptic longitude within a few arc minutes. Illuminated fraction from the elongation to the sun (whose
 * longitude comes from {@link SolarPosition}): phase angle {@code i ≈ 180° - ψ}, {@code k = (1 + cos i) / 2}
 * (Meeus 48.1/48.3 with the moon/sun distance ratio neglected, below 0.2 % in {@code k}). Rise/set: the moment
 * the centre's geocentric altitude passes {@value #RISE_SET_ALTITUDE_DEG}° (34' refraction, 15.5' semi-diameter
 * and the mean horizontal parallax of 57', Meeus ch. 15), found by scanning the local day in 10-minute steps and
 * bisecting each sign change; accurate to a few minutes.
 */
public final class LunarPosition {

    /** Geocentric altitude of the moon's centre at rise and set (Meeus: 0.7275 · parallax - 0°34'). */
    public static final double RISE_SET_ALTITUDE_DEG = 0.133;

    private static final double ARCSEC_PER_RAD = 206264.806;
    private static final Duration SCAN_STEP = Duration.ofMinutes(10);

    private LunarPosition() {
    }

    /** Geocentric ecliptic longitude and latitude (degrees, mean equinox of date). */
    record Ecliptic(double longitudeDeg, double latitudeDeg) {
    }

    /** Equatorial coordinates (degrees). */
    record Equatorial(double rightAscensionDeg, double declinationDeg) {
    }

    static Ecliptic ecliptic(Instant time) {
        double t = SolarPosition.julianCentury(time);
        double l0 = frac(0.606433 + 1336.855225 * t);
        double l = 2 * Math.PI * frac(0.374897 + 1325.552410 * t);
        double ls = 2 * Math.PI * frac(0.993133 + 99.997361 * t);
        double d = 2 * Math.PI * frac(0.827361 + 1236.853086 * t);
        double f = 2 * Math.PI * frac(0.259086 + 1342.227825 * t);
        double dl = 22640 * Math.sin(l) - 4586 * Math.sin(l - 2 * d) + 2370 * Math.sin(2 * d)
                + 769 * Math.sin(2 * l) - 668 * Math.sin(ls) - 412 * Math.sin(2 * f)
                - 212 * Math.sin(2 * l - 2 * d) - 206 * Math.sin(l + ls - 2 * d) + 192 * Math.sin(l + 2 * d)
                - 165 * Math.sin(ls - 2 * d) - 125 * Math.sin(d) - 110 * Math.sin(l + ls)
                + 148 * Math.sin(l - ls) - 55 * Math.sin(2 * f - 2 * d);
        double s = f + (dl + 412 * Math.sin(2 * f) + 541 * Math.sin(ls)) / ARCSEC_PER_RAD;
        double h = f - 2 * d;
        double n = -526 * Math.sin(h) + 44 * Math.sin(l + h) - 31 * Math.sin(-l + h) - 23 * Math.sin(ls + h)
                + 11 * Math.sin(-ls + h) - 25 * Math.sin(-2 * l + f) + 21 * Math.sin(-l + f);
        double longitude = 360 * frac(l0 + dl / 1296.0e3);
        double latitude = Math.toDegrees((18520.0 * Math.sin(s) + n) / ARCSEC_PER_RAD);
        return new Ecliptic(longitude, latitude);
    }

    static Equatorial equatorial(Instant time) {
        Ecliptic ecl = ecliptic(time);
        double t = SolarPosition.julianCentury(time);
        double eps = Math.toRadians(23.43929111 - 0.0130042 * t);
        double lambda = Math.toRadians(ecl.longitudeDeg());
        double beta = Math.toRadians(ecl.latitudeDeg());
        double x = Math.cos(beta) * Math.cos(lambda);
        double y = Math.cos(eps) * Math.cos(beta) * Math.sin(lambda) - Math.sin(eps) * Math.sin(beta);
        double z = Math.sin(eps) * Math.cos(beta) * Math.sin(lambda) + Math.cos(eps) * Math.sin(beta);
        double ra = Math.toDegrees(Math.atan2(y, x));
        double dec = Math.toDegrees(Math.atan2(z, Math.hypot(x, y)));
        return new Equatorial((ra + 360) % 360, dec);
    }

    /** Elongation of the moon east of the sun along the ecliptic, 0..360° (0 new, 90 first quarter, 180 full). */
    public static double elongationDegrees(Instant time) {
        double diff = ecliptic(time).longitudeDeg() - SolarPosition.apparentLongitudeDegrees(time);
        return ((diff % 360) + 360) % 360;
    }

    /** True from new moon to full moon (the lit part grows). */
    public static boolean waxing(Instant time) {
        return elongationDegrees(time) < 180;
    }

    /** Illuminated fraction of the disc, 0.0 (new) to 1.0 (full). */
    public static double illuminatedFraction(Instant time) {
        Ecliptic moon = ecliptic(time);
        double sunLongitude = SolarPosition.apparentLongitudeDegrees(time);
        double cosPsi = Math.cos(Math.toRadians(moon.latitudeDeg()))
                * Math.cos(Math.toRadians(moon.longitudeDeg() - sunLongitude));
        double psi = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cosPsi))));
        double phaseAngle = 180 - psi;
        return (1 + Math.cos(Math.toRadians(phaseAngle))) / 2;
    }

    /** Geocentric altitude of the moon's centre in degrees (no refraction, no parallax). */
    public static double altitudeDegrees(double latitude, double longitude, Instant time) {
        Equatorial eq = equatorial(time);
        double hourAngle = Math.toRadians(greenwichSiderealDegrees(time) + longitude - eq.rightAscensionDeg());
        double lat = Math.toRadians(latitude);
        double dec = Math.toRadians(eq.declinationDeg());
        double sinAlt = Math.sin(lat) * Math.sin(dec) + Math.cos(lat) * Math.cos(dec) * Math.cos(hourAngle);
        return Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, sinAlt))));
    }

    /**
     * Moonrise and moonset within the local calendar day {@code date} (from its start to the start of the next
     * day in {@code zone}, so 23 or 25 hours on DST switch days). The moon rises about 50 minutes later each day,
     * so roughly once a month a day has no moonrise and once a month none without moonset: then that value is
     * empty. Near the poles the moon may also stay up or down all day ({@link MoonTimes#alwaysUp()}).
     */
    public static MoonTimes moonTimes(LocalDate date, ZoneId zone, double latitude, double longitude) {
        Instant start = date.atStartOfDay(zone).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
        Instant rise = null;
        Instant set = null;
        Instant previous = start;
        double previousAlt = altitudeDegrees(latitude, longitude, start) - RISE_SET_ALTITUDE_DEG;
        boolean anyAbove = previousAlt > 0;
        while (previous.isBefore(end) && (rise == null || set == null)) {
            Instant next = previous.plus(SCAN_STEP);
            if (next.isAfter(end)) {
                next = end;
            }
            double alt = altitudeDegrees(latitude, longitude, next) - RISE_SET_ALTITUDE_DEG;
            anyAbove |= alt > 0;
            if (previousAlt <= 0 && alt > 0 && rise == null) {
                rise = bisect(previous, next, latitude, longitude, true);
            } else if (previousAlt > 0 && alt <= 0 && set == null) {
                set = bisect(previous, next, latitude, longitude, false);
            }
            previous = next;
            previousAlt = alt;
        }
        return new MoonTimes(Optional.ofNullable(rise).map(i -> i.atZone(zone)),
                Optional.ofNullable(set).map(i -> i.atZone(zone)), rise == null && set == null && anyAbove);
    }

    private static Instant bisect(Instant below, Instant above, double latitude, double longitude, boolean rising) {
        // invariant: f(lo) has the sign before the crossing, f(hi) the sign after it
        Instant lo = below;
        Instant hi = above;
        while (Duration.between(lo, hi).toMillis() > 1000) {
            Instant mid = lo.plusMillis(Duration.between(lo, hi).toMillis() / 2);
            boolean up = altitudeDegrees(latitude, longitude, mid) - RISE_SET_ALTITUDE_DEG > 0;
            if (up == rising) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
        return Instant.ofEpochSecond(Math.round((lo.toEpochMilli() + hi.toEpochMilli()) / 2000.0));
    }

    /** Greenwich mean sidereal time in degrees (Meeus 12.4). */
    static double greenwichSiderealDegrees(Instant time) {
        double jd = SolarPosition.julianDay(time);
        double t = (jd - 2451545.0) / 36525.0;
        double gmst = 280.46061837 + 360.98564736629 * (jd - 2451545.0) + 0.000387933 * t * t
                - t * t * t / 38710000.0;
        return ((gmst % 360) + 360) % 360;
    }

    private static double frac(double x) {
        return x - Math.floor(x);
    }

    /**
     * Moonrise and moonset of a local calendar day.
     *
     * @param rise     empty if the moon does not rise that day
     * @param set      empty if the moon does not set that day
     * @param alwaysUp neither event and the moon above the horizon (otherwise, without events, it stays down)
     */
    public record MoonTimes(Optional<ZonedDateTime> rise, Optional<ZonedDateTime> set, boolean alwaysUp) {
    }
}
