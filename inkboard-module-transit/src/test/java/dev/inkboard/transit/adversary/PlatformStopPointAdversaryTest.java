package dev.inkboard.transit.adversary;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.efa.EfaResponseParser;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.Set;

import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * ADVERSARY round 2 [MAJOR]: the round-1 fix ignores the stop point id whenever the platform changed, but compares the
 * planned platform ("2") only with the configured value as a whole. A filter configured with a stop point id (a
 * documented form: "short platform name or stop point id ({@code de:08125:1438:2:Hp2})") then matches the moved
 * train on <em>no</em> board: real fixture {@code efa-bw-dm-variant-platform-change.json}, first MEX12 towards
 * Heilbronn, planned platform 2, now 3, stop point {@code de:08125:1438:3:3}. The commuter's train silently disappears
 * exactly in the disruption case.
 *
 * <p>Expected: the moved train stays on the board of its planned platform (platform 2 stop point
 * {@code de:08125:1438:3:2}) with its change marker, and is not on the platform-3 board.
 */
class PlatformStopPointAdversaryTest {

    @Test
    void movedTrainMustStayOnItsPlannedStopPointBoard() {
        Departure moved = EfaResponseParser.parseDepartures(
                JsonValues.parseObject(fixture("efa/efa-bw-dm-variant-platform-change.json")),
                ZoneId.of("Europe/Berlin")).getFirst();
        assertThat(moved.lineNumber()).isEqualTo("MEX12");
        assertThat(moved.plannedPlatform()).isEqualTo("2");
        assertThat(moved.platform()).isEqualTo("3");
        assertThat(moved.stopPointId()).isEqualTo("de:08125:1438:3:3");

        DepartureFilter towardsHeilbronn = new DepartureFilter(Set.of("MEX12", "MEX18"), Set.of(), Set.of(),
                Set.of(), Set.of("de:08125:1438:3:2"));
        DepartureFilter towardsStuttgart = new DepartureFilter(Set.of("MEX12", "MEX18"), Set.of(), Set.of(),
                Set.of(), Set.of("de:08125:1438:3:3"));
        assertThat(towardsStuttgart.matches(moved)).as("not on the opposite direction's board").isFalse();
        assertThat(towardsHeilbronn.matches(moved))
                .as("northbound MEX12 (planned 2, moved to 3) vanished from the 'towards Heilbronn' board")
                .isTrue();
    }
}
