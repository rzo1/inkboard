package dev.inkboard.weather.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.service.ForecastService;
import dev.inkboard.weather.service.StationService;
import dev.inkboard.weather.service.WeatherScheduler;
import jakarta.inject.Inject;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The scheduler's timer on TomEE's {@code ManagedScheduledExecutorService} starts by itself when the
 * application starts and refreshes in the background, without anybody rendering or calling REST.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WeatherSchedulerTimerTest extends WeatherComponentBase {

    @Inject
    private WeatherScheduler scheduler;

    @Inject
    private StationService stations;

    @Inject
    private ForecastService forecasts;

    @Override
    protected int[] schedulerSeconds() {
        return new int[] {0, 1};
    }

    @Test
    void theTimerFetchesInTheBackground() throws Exception {
        TestDoubles.targets(TestDoubles.target("t-1", "Lauffen", 49.07, 9.15));

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        // wait for every postcondition asserted below: the scheduler publishes the snapshot (ForecastService)
        // before it reports the status row, so "data visible" alone does not imply "status written"
        while (System.nanoTime() < deadline && (stations.catalog().isEmpty()
                || stations.byId("Q246").map(s -> forecasts.snapshot(s).forecast().isEmpty()).orElse(true)
                || TestDoubles.status("weather.station.Q246").isEmpty())) {
            Thread.sleep(50);
        }

        assertThat(stations.catalog()).isPresent();
        assertThat(forecasts.snapshot(stations.byId("Q246").orElseThrow()).hasData()).isTrue();
        assertThat(TestDoubles.status("weather.station.Q246")).isPresent();
        long ticks = scheduler.ticks();
        Thread.sleep(2500);
        assertThat(scheduler.ticks()).as("ticks keep coming").isGreaterThan(ticks);
    }
}
