package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.sun.SolarPosition;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * Adversary round 1 of {@code weather.sunmoon} ({@code feat/sunmoon}).
 */
class SunMoonAdversaryTest {

    /**
     * {@link SolarPosition#day} anchors "the day" at the UTC date plus 12:00 mean solar time of the longitude, not at
     * the local date of the zone. Where the zone's offset is more than 12 h away from the longitude (Kiritimati
     * UTC+14 at 157° W, Samoa/Tonga UTC+13 at ~172-175° W, Chatham +13:45, Chukotka +12 west of 180°) every time the
     * widget shows (sunrise, sunset, twilight, solar noon) belongs to tomorrow's local date.
     */
    @Test
    void sunTimesBelongToTheRequestedLocalDateEvenFarFromTheZoneMeridian() {
        LocalDate date = LocalDate.of(2026, 12, 19);
        record Place(String zone, double lat, double lon) {
        }
        for (Place place : new Place[] {new Place("Pacific/Kiritimati", 1.87, -157.4),
                new Place("Pacific/Apia", -13.83, -171.76), new Place("Pacific/Tongatapu", -21.14, -175.2)}) {
            SolarPosition.SunDay day = SolarPosition.day(date, ZoneId.of(place.zone()), place.lat(), place.lon());
            assertThat(day.sunrise().orElseThrow().toLocalDate()).as("sunrise %s", place.zone()).isEqualTo(date);
            assertThat(day.noon().toLocalDate()).as("solar noon %s", place.zone()).isEqualTo(date);
        }
    }

    /**
     * On the first/last day of the midnight sun only one of sunrise/sunset is found (e.g. Tromsø 2027-07-26: no
     * sunrise, "sunset" 00:18 of the next date; 72° N 2026-05-08: sunrise 01:10, no sunset). {@code dayLength()} is
     * then empty, so the widget drops the day-length and change lines and shows "– 00:18" with no explanation,
     * neither the time nor the "Sonne geht nicht unter" text the spec asks for on such days.
     */
    @Test
    void transitionDaysOfTheMidnightSunStillHaveADayLength() {
        ZoneId oslo = ZoneId.of("Europe/Oslo");
        assertThat(SolarPosition.day(LocalDate.of(2027, 7, 26), oslo, 69.65, 18.96).dayLength())
                .as("Tromsø 2027-07-26").isPresent();
        assertThat(SolarPosition.day(LocalDate.of(2026, 5, 8), oslo, 72.0, 18.96).dayLength())
                .as("72° N 2026-05-08").isPresent();
    }
}
