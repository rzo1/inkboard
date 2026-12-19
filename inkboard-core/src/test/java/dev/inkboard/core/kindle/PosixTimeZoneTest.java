package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PosixTimeZoneTest {

    private static final Instant NOW = Instant.parse("2026-12-06T13:05:00Z");
    /** The device's {@code tz_posix} validator. */
    private static final Pattern DEVICE = Pattern.compile("(?=.*[0-9])[A-Za-z<][A-Za-z0-9<>+,./:-]{3,63}");

    private static String posix(String zone) {
        String rule = PosixTimeZone.of(ZoneId.of(zone), NOW);
        assertThat(rule).as(zone).matches(DEVICE);
        return rule;
    }

    @Test
    void zonesWithDst() {
        assertThat(posix("Europe/Berlin")).isEqualTo("CET-1CEST,M3.5.0,M10.5.0/3");
        assertThat(posix("Europe/London")).isEqualTo("GMT0BST,M3.5.0/1,M10.5.0");
        assertThat(posix("America/New_York")).isEqualTo("EST5EDT,M3.2.0,M11.1.0");
        assertThat(posix("Australia/Sydney")).isEqualTo("AEST-10AEDT,M10.1.0,M4.1.0/3");
    }

    @Test
    void zonesWithoutDstGetAFixedOffset() {
        assertThat(posix("UTC")).isEqualTo("UTC0");
        assertThat(posix("Asia/Kolkata")).isEqualTo("IST-5:30");
        assertThat(posix("Asia/Tokyo")).isEqualTo("JST-9");
        assertThat(posix("Etc/GMT-3")).isEqualTo("<+03>-3");
    }
}
