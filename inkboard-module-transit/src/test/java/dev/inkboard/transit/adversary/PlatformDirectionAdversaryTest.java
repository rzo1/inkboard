package dev.inkboard.transit.adversary;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.ProductClass;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * For the Lauffen commute the destination filter cannot express "towards Heilbronn" (MEX18 ends in
 * Osterburken; the design and the DepartureFilter javadoc send the user to the platform filter instead:
 * platform 2 = towards Heilbronn, platform 3 = towards Stuttgart/Tübingen). But the platform filter matches the
 * <em>current</em> platform as well as the planned one. On a platform change (exactly the disruption case) a train in
 * the opposite direction appears on the wrong person's board, with a "leave in X min" for it, and a train moved
 * away from its planned platform appears on both boards.
 *
 * <p>Expected: when the platform filter is used as the direction proxy, the planned platform decides (if known);
 * the current platform is only a fallback when no planned platform exists.
 */
class PlatformDirectionAdversaryTest {

    private static final DepartureFilter TOWARDS_HEILBRONN =
            new DepartureFilter(Set.of("MEX12", "MEX18"), Set.of(), Set.of(), Set.of(), Set.of("2"));
    private static final DepartureFilter TOWARDS_STUTTGART =
            new DepartureFilter(Set.of("MEX12", "MEX18"), Set.of(), Set.of(), Set.of(), Set.of("3"));

    private static Departure mex12(String destination, String planned, String actual) {
        return Departure.builder()
                .plannedTime(Instant.parse("2026-12-07T06:03:00Z"))
                .estimatedTime(Instant.parse("2026-12-07T06:05:00Z"))
                .realtime(true)
                .lineNumber("MEX12").lineName("R-Bahn MEX12").product(ProductClass.REGIONAL_TRAIN)
                .destination(destination)
                .plannedPlatform(planned).platform(actual)
                .stopPointId("de:08125:1438:3:" + actual)
                .build();
    }

    @Test
    void tuebingenTrainMovedToPlatform2MustNotShowOnTheHeilbronnBoard() {
        Departure southbound = mex12("Tübingen Hauptbahnhof", "3", "2");
        assertThat(TOWARDS_HEILBRONN.matches(southbound))
                .as("southbound MEX12 (planned 3, moved to 2) on the 'towards Heilbronn' board")
                .isFalse();
        assertThat(TOWARDS_STUTTGART.matches(southbound)).isTrue();
    }

    @Test
    void heilbronnTrainMovedToPlatform3ShowsOnlyOnTheHeilbronnBoard() {
        Departure northbound = mex12("Heilbronn Hauptbahnhof", "2", "3");
        assertThat(TOWARDS_HEILBRONN.matches(northbound)).isTrue();
        assertThat(TOWARDS_STUTTGART.matches(northbound))
                .as("northbound MEX12 (planned 2, moved to 3) on the 'towards Stuttgart' board")
                .isFalse();
    }
}
