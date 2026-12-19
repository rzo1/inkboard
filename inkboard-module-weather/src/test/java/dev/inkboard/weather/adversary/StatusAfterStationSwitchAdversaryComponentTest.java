package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.component.DwdStub;
import dev.inkboard.weather.component.TestDoubles;
import dev.inkboard.weather.component.WeatherComponentBase;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.rest.WeatherResource;
import dev.inkboard.weather.service.ForecastService;
import dev.inkboard.weather.service.StationService;
import dev.inkboard.weather.service.WeatherScheduler;
import dev.inkboard.weather.station.Station;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary M6c round 1: deterministic reproducer of the intermittent {@code WeatherIT} #8 failure
 * ("the status entry has no lastSuccess").
 *
 * <p>Not a PostgreSQL race: the status registry is in memory. {@code WeatherScheduler.tickLocked} removes the
 * status entry of every station that is not used in a round ({@code status.remove(...)}), and
 * {@code report()} on a failure records only {@code recordFailure}, which keeps the <em>previous entry's</em>
 * {@code lastSuccess}. After a station was briefly unused (override to another station and back, exactly what
 * {@code WeatherIT} #6 does; every PUT/DELETE of an override queues a forced round), a failed fetch therefore
 * reports "never successful", although the forecast cache still holds the old forecast with its
 * {@code fetchedAt} (and the widgets render it). In {@code WeatherIT} the forced round queued by the DELETE of
 * #6 is sometimes still pending when #8 turns DWD off; #8's refresh request is merged into it, and the
 * round then fails with no status entry left.
 *
 * <p>Expected: a failure report of a station whose cached forecast exists carries that forecast's
 * {@code fetchedAt} as last success (status page "last successful fetch"), independent of an earlier removal.
 * MINOR (status page wrong after a station switch; build flake). Runs by default since the fix.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StatusAfterStationSwitchAdversaryComponentTest extends WeatherComponentBase {

    private static final String LAUFFEN = "00000000-0000-4000-8000-0000000000c6";

    @Inject
    private WeatherScheduler scheduler;

    @Inject
    private StationService stations;

    @Inject
    private ForecastService forecasts;

    @Inject
    private WeatherResource resource;

    @Override
    protected int[] schedulerSeconds() {
        return new int[] {3600, 3600};
    }

    @Test
    void aFailedFetchAfterAStationSwitchStillReportsTheLastSuccess() throws Exception {
        TestDoubles.targets(TestDoubles.target(LAUFFEN, "Lauffen", 49.07, 9.15));
        scheduler.tick(false);
        Station q246 = stations.byId("Q246").orElseThrow();
        Instant fetchedAt = forecasts.snapshot(q246).forecast().orElseThrow().fetchedAt();
        assertThat(TestDoubles.status("weather.station.Q246").orElseThrow().lastSuccess()).isEqualTo(fetchedAt);

        // override to Heilbronn: a round in which Q246 is not used removes its status entry
        resource.setStation(LAUFFEN, "{\"stationId\":\"K2689\"}".getBytes(StandardCharsets.UTF_8));
        scheduler.tick(false);
        assertThat(TestDoubles.status("weather.station.Q246")).isEmpty();

        // back to the nearest station; the next (forced) round fails: DWD is down
        resource.clearStation(LAUFFEN);
        STUB.mode(DwdStub.Mode.ERROR);
        try {
            TestDoubles.advance(Duration.ofMinutes(61));
            scheduler.tick(true);
        } finally {
            STUB.mode(DwdStub.Mode.OK);
        }

        ForecastSnapshot snapshot = forecasts.snapshot(q246);
        assertThat(snapshot.forecast()).as("the old forecast is still cached and rendered").isPresent();
        TestDoubles.Entry status = TestDoubles.status("weather.station.Q246").orElseThrow();
        assertThat(status.lastError()).contains("503");
        assertThat(status.lastSuccess())
                .as("status page 'last successful fetch' while the cached forecast of %s is shown", fetchedAt)
                .isEqualTo(fetchedAt);
    }
}
