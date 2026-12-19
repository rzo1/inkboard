package dev.inkboard.weather.sun;

import java.time.Instant;

/**
 * Instants of the moon's principal phases (new moon, first quarter, full moon, last quarter) after Jean Meeus,
 * <i>Astronomical Algorithms</i>, 2nd ed., chapter 49: the mean phase from the lunation number {@code k} plus the
 * periodic corrections of the Sun's and the Moon's anomalies, the Moon's argument of latitude and the ascending
 * node, plus the fourteen small planetary terms {@code A1..A14}; accurate to well under a minute (Meeus: a few
 * seconds against the full theory), far within what a dashboard shows (a date). Meeus' result is in Terrestrial
 * Time; it is converted to UT with a constant {@link #DELTA_T_SECONDS}.
 */
public final class LunarPhases {

    /** TT - UT around 2026 (IERS: 69.2 s); changes by well under a second per year. */
    static final double DELTA_T_SECONDS = 69.0;

    private static final double SYNODIC_MONTH = 29.530588861;
    private static final double JDE_K0 = 2451550.09766;

    /** A principal phase; {@link #offset} is the fraction of the lunation number. */
    public enum Phase {
        NEW(0.0), FIRST_QUARTER(0.25), FULL(0.5), LAST_QUARTER(0.75);

        private final double offset;

        Phase(double offset) {
            this.offset = offset;
        }
    }

    private LunarPhases() {
    }

    /** The first instant of {@code phase} strictly after {@code after}. */
    public static Instant next(Phase phase, Instant after) {
        double jd = SolarPosition.julianDay(after);
        // one lunation before the estimate, then forward: the corrections move a phase by at most about 14 h
        double k = Math.floor((jd - JDE_K0) / SYNODIC_MONTH) - 1 + phase.offset;
        for (int guard = 0; guard < 8; guard++, k += 1) {
            Instant instant = instant(k, phase);
            if (instant.isAfter(after)) {
                return instant;
            }
        }
        throw new IllegalStateException("no " + phase + " after " + after);
    }

    /** The last instant of {@code phase} at or before {@code atOrBefore}. */
    public static Instant previous(Phase phase, Instant atOrBefore) {
        double jd = SolarPosition.julianDay(atOrBefore);
        double k = Math.ceil((jd - JDE_K0) / SYNODIC_MONTH) + 1 + phase.offset;
        for (int guard = 0; guard < 8; guard++, k -= 1) {
            Instant instant = instant(k, phase);
            if (!instant.isAfter(atOrBefore)) {
                return instant;
            }
        }
        throw new IllegalStateException("no " + phase + " before " + atOrBefore);
    }

    /** Meeus 49.1 with the corrections of table 49.A for lunation {@code k} (integer + phase offset). */
    static Instant instant(double k, Phase phase) {
        double t = k / 1236.85;
        double t2 = t * t;
        double t3 = t2 * t;
        double t4 = t3 * t;
        double jde = JDE_K0 + SYNODIC_MONTH * k + 0.00015437 * t2 - 0.000000150 * t3 + 0.00000000073 * t4;
        double e = 1 - 0.002516 * t - 0.0000074 * t2;
        double m = rad(2.5534 + 29.10535670 * k - 0.0000014 * t2 - 0.00000011 * t3);
        double mp = rad(201.5643 + 385.81693528 * k + 0.0107582 * t2 + 0.00001238 * t3 - 0.000000058 * t4);
        double f = rad(160.7108 + 390.67050284 * k - 0.0016118 * t2 - 0.00000227 * t3 + 0.000000011 * t4);
        double omega = rad(124.7746 - 1.56375588 * k + 0.0020672 * t2 + 0.00000215 * t3);

        double c;
        switch (phase) {
            case NEW, FULL -> {
                boolean full = phase == Phase.FULL;
                c = (full ? -0.40614 : -0.40720) * Math.sin(mp)
                        + (full ? 0.17302 : 0.17241) * e * Math.sin(m)
                        + (full ? 0.01614 : 0.01608) * Math.sin(2 * mp)
                        + (full ? 0.01043 : 0.01039) * Math.sin(2 * f)
                        + (full ? 0.00734 : 0.00739) * e * Math.sin(mp - m)
                        + (full ? -0.00515 : -0.00514) * e * Math.sin(mp + m)
                        + (full ? 0.00209 : 0.00208) * e * e * Math.sin(2 * m)
                        - 0.00111 * Math.sin(mp - 2 * f)
                        - 0.00057 * Math.sin(mp + 2 * f)
                        + 0.00056 * e * Math.sin(2 * mp + m)
                        - 0.00042 * Math.sin(3 * mp)
                        + 0.00042 * e * Math.sin(m + 2 * f)
                        + 0.00038 * e * Math.sin(m - 2 * f)
                        - 0.00024 * e * Math.sin(2 * mp - m)
                        - 0.00017 * Math.sin(omega)
                        - 0.00007 * Math.sin(mp + 2 * m)
                        + 0.00004 * Math.sin(2 * mp - 2 * f)
                        + 0.00004 * Math.sin(3 * m)
                        + 0.00003 * Math.sin(mp + m - 2 * f)
                        + 0.00003 * Math.sin(2 * mp + 2 * f)
                        - 0.00003 * Math.sin(mp + m + 2 * f)
                        + 0.00003 * Math.sin(mp - m + 2 * f)
                        - 0.00002 * Math.sin(mp - m - 2 * f)
                        - 0.00002 * Math.sin(3 * mp + m)
                        + 0.00002 * Math.sin(4 * mp);
            }
            default -> {
                c = -0.62801 * Math.sin(mp)
                        + 0.17172 * e * Math.sin(m)
                        - 0.01183 * e * Math.sin(mp + m)
                        + 0.00862 * Math.sin(2 * mp)
                        + 0.00804 * Math.sin(2 * f)
                        + 0.00454 * e * Math.sin(mp - m)
                        + 0.00204 * e * e * Math.sin(2 * m)
                        - 0.00180 * Math.sin(mp - 2 * f)
                        - 0.00070 * Math.sin(mp + 2 * f)
                        - 0.00040 * Math.sin(3 * mp)
                        - 0.00034 * e * Math.sin(2 * mp - m)
                        + 0.00032 * e * Math.sin(m + 2 * f)
                        + 0.00032 * e * Math.sin(m - 2 * f)
                        - 0.00028 * e * e * Math.sin(mp + 2 * m)
                        + 0.00027 * e * Math.sin(2 * m)
                        - 0.00017 * Math.sin(omega)
                        - 0.00005 * Math.sin(mp - m - 2 * f)
                        + 0.00004 * Math.sin(2 * mp + 2 * f)
                        - 0.00004 * Math.sin(mp + m + 2 * f)
                        + 0.00004 * Math.sin(mp - 2 * m)
                        + 0.00003 * Math.sin(mp + m - 2 * f)
                        + 0.00003 * Math.sin(3 * m)
                        + 0.00002 * Math.sin(2 * mp - 2 * f)
                        + 0.00002 * Math.sin(mp - m + 2 * f)
                        - 0.00002 * Math.sin(3 * mp + m);
                double w = 0.00306 - 0.00038 * e * Math.cos(m) + 0.00026 * Math.cos(mp)
                        - 0.00002 * Math.cos(mp - m) + 0.00002 * Math.cos(mp + m) + 0.00002 * Math.cos(2 * f);
                c += phase == Phase.FIRST_QUARTER ? w : -w;
            }
        }
        double jdUt = jde + c + planetary(k, t2) - DELTA_T_SECONDS / 86_400.0;
        return Instant.ofEpochMilli(Math.round((jdUt - 2440587.5) * 86_400_000.0));
    }

    /** The additional corrections for all phases (Meeus ch. 49, planetary arguments A1..A14). */
    private static double planetary(double k, double t2) {
        double[] coefficients = {0.000325, 0.000165, 0.000164, 0.000126, 0.000110, 0.000062, 0.000060, 0.000056,
                0.000047, 0.000042, 0.000040, 0.000037, 0.000035, 0.000023};
        double[] arguments = {299.77 + 0.107408 * k - 0.009173 * t2, 251.88 + 0.016321 * k, 251.83 + 26.651886 * k,
                349.42 + 36.412478 * k, 84.66 + 18.206239 * k, 141.74 + 53.303771 * k, 207.14 + 2.453732 * k,
                154.84 + 7.306860 * k, 34.52 + 27.261239 * k, 207.19 + 0.121824 * k, 291.34 + 1.844379 * k,
                161.72 + 24.198154 * k, 239.56 + 25.513099 * k, 331.55 + 3.592518 * k};
        double sum = 0;
        for (int i = 0; i < coefficients.length; i++) {
            sum += coefficients[i] * Math.sin(rad(arguments[i]));
        }
        return sum;
    }

    private static double rad(double degrees) {
        return Math.toRadians(degrees % 360);
    }
}
