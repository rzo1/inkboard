package dev.inkboard.transit.provider.efa;

import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.JsonValues;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * M5 check of the {@code PlatformKey} assumption at a large station (live EFA-BW recordings of Heilbronn Hbf,
 * {@code de:08121:26}, 2026-12-06): the last segment of a stop point id is the platform name, the segment before it
 * is a shared area (area 4 holds platforms 4 and 5, area 3 platforms 2 and 3), and EFA also reports departures with
 * the bare stop id plus a planned platform name.
 */
class LargeStationPlatformTest {

    private static final List<Departure> DEPARTURES = EfaResponseParser.parseDepartures(
            JsonValues.parseObject(fixture("efa/efa-bw-dm-heilbronn-hbf-2026-12-06.json")), ZoneId.of("Europe/Berlin"));

    @Test
    void stopFinderFindsTheMainStationAsBestMatch() {
        List<Stop> stops = EfaResponseParser.parseStops(
                JsonValues.parseObject(fixture("efa/efa-bw-stopfinder-heilbronn-hbf-2026-12-06.json")));
        assertThat(stops.getFirst().id()).isEqualTo("de:08121:26");
        assertThat(stops.getFirst().name()).contains("Heilbronn", "Hauptbahnhof");
    }

    @Test
    void theLastSegmentOfEveryStopPointIdIsThePlannedPlatform() {
        List<Departure> withStopPoints = DEPARTURES.stream()
                .filter(d -> d.stopPointId() != null && d.stopPointId().split(":").length == 5).toList();
        assertThat(withStopPoints).hasSizeGreaterThan(30);
        for (Departure d : withStopPoints) {
            String[] segments = d.stopPointId().split(":");
            assertThat(segments[4]).as(d.stopPointId()).isEqualTo(d.plannedPlatform());
        }
    }

    @Test
    void platformFiltersSeparatePlatformsOfOneAreaAndIncludeBareStopIdDepartures() {
        DepartureFilter five = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("5"));
        DepartureFilter fiveByStopPoint = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of("de:08121:26:4:5"));
        DepartureFilter four = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("4"));

        List<Departure> onFive = DEPARTURES.stream().filter(d -> "5".equals(d.plannedPlatform())).toList();
        List<Departure> onFour = DEPARTURES.stream().filter(d -> "4".equals(d.plannedPlatform())).toList();
        assertThat(onFive).isNotEmpty();
        assertThat(onFour).isNotEmpty();
        assertThat(onFive).anyMatch(d -> "de:08121:26".equals(d.stopPointId()));

        assertThat(onFive).allMatch(five::matches);
        assertThat(onFour).noneMatch(five::matches);
        assertThat(onFour).allMatch(four::matches);
        // a stop point id filter follows the platform, not the shared area 4
        assertThat(onFive.stream().filter(d -> d.stopPointId() != null && d.stopPointId().split(":").length == 5))
                .allMatch(fiveByStopPoint::matches);
        assertThat(onFour).noneMatch(fiveByStopPoint::matches);
    }
}
