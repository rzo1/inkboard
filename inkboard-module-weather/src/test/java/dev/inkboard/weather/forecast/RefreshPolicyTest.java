package dev.inkboard.weather.forecast;

import java.util.List;
import dev.inkboard.weather.station.Station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RefreshPolicyTest {

    private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");

    @Test
    void defaults() {
        RefreshPolicy p = RefreshPolicy.defaults();
        assertThat(p.refreshInterval()).isEqualTo(Duration.ofHours(1));
        assertThat(p.retryAfterFailure()).isEqualTo(Duration.ofMinutes(15));
        assertThat(p.staleAfter()).isEqualTo(Duration.ofHours(3));
        assertThat(RefreshPolicy.of(Duration.ofHours(3)).staleAfter()).isEqualTo(Duration.ofHours(5));
    }

    @Test
    void intervalMustBeBetweenOneAndThreeHours() {
        assertThatThrownBy(() -> RefreshPolicy.of(Duration.ofMinutes(59))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RefreshPolicy.of(Duration.ofHours(3).plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(RefreshPolicy.of(Duration.ofMinutes(90)).refreshInterval()).isEqualTo(Duration.ofMinutes(90));
        assertThatThrownBy(() -> new RefreshPolicy(Duration.ofHours(1), Duration.ofHours(2), Duration.ofHours(3)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RefreshPolicy(Duration.ofHours(1), Duration.ZERO, Duration.ofHours(3)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RefreshPolicy(Duration.ofHours(2), Duration.ofMinutes(5), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refreshIsDueWithoutDataAndAfterTheInterval() {
        RefreshPolicy p = RefreshPolicy.of(Duration.ofHours(2));

        assertThat(p.refreshDue(null, null, false, T0)).isTrue();
        assertThat(p.refreshDue(T0, T0, false, T0.plus(Duration.ofMinutes(119)))).isFalse();
        assertThat(p.refreshDue(T0, T0, false, T0.plus(Duration.ofHours(2)))).isTrue();
    }

    @Test
    void theNextRefreshIsExactlyWhenARefreshTurnsDue() {
        RefreshPolicy p = RefreshPolicy.of(Duration.ofHours(2));
        assertThat(p.nextRefresh(null, null, false, T0)).isEqualTo(T0);
        assertThat(p.nextRefresh(T0, T0, false, T0.plusSeconds(60))).isEqualTo(T0.plus(Duration.ofHours(2)));
        Instant failedAt = T0.plus(Duration.ofHours(1));
        assertThat(p.nextRefresh(T0, failedAt, true, failedAt.plusSeconds(60)))
                .isEqualTo(failedAt.plus(p.retryAfterFailure()));
        assertThat(p.nextRefresh(T0, T0, false, T0.minus(Duration.ofHours(1)))).as("clock set back")
                .isEqualTo(T0.minus(Duration.ofHours(1)));
        for (int minutes = -30; minutes <= 180; minutes++) {
            Instant now = T0.plus(Duration.ofMinutes(minutes));
            for (boolean failed : new boolean[] {false, true}) {
                assertThat(p.refreshDue(T0, T0, failed, now))
                        .isEqualTo(!p.nextRefresh(T0, T0, failed, now).isAfter(now));
                assertThat(p.refreshDue(null, T0, failed, now))
                        .isEqualTo(!p.nextRefresh(null, T0, failed, now).isAfter(now));
            }
        }
    }

    @Test
    void afterAFailureRetryEarlier() {
        RefreshPolicy p = RefreshPolicy.defaults();
        Instant failedAt = T0.plus(Duration.ofHours(1));

        assertThat(p.refreshDue(T0, failedAt, true, failedAt.plus(Duration.ofMinutes(14)))).isFalse();
        assertThat(p.refreshDue(T0, failedAt, true, failedAt.plus(Duration.ofMinutes(15)))).isTrue();
        // never succeeded, first attempt failed
        assertThat(p.refreshDue(null, failedAt, true, failedAt.plus(Duration.ofMinutes(1)))).isFalse();
        assertThat(p.refreshDue(null, failedAt, true, failedAt.plus(Duration.ofMinutes(16)))).isTrue();
    }

    @Test
    void clockGoingBackwardsTriggersARefresh() {
        assertThat(RefreshPolicy.defaults().refreshDue(T0, T0, false, T0.minus(Duration.ofHours(5)))).isTrue();
    }

    @Test
    void staleness() {
        RefreshPolicy p = RefreshPolicy.defaults();
        assertThat(p.isStale(T0, false, T0.plus(Duration.ofHours(3)))).isFalse();
        assertThat(p.isStale(T0, false, T0.plus(Duration.ofHours(3)).plusSeconds(1))).isTrue();
        assertThat(p.isStale(T0, true, T0.plusSeconds(1))).isTrue();
    }

    @Test
    void oldRunsAreStaleEvenIfJustConfirmedByA304() {
        RefreshPolicy p = RefreshPolicy.defaults();
        Station station = new Station("Q246", "X", 49.0, 9.0, 0);
        Instant now = Instant.parse("2026-12-06T22:00:00Z");
        List<ForecastStep> steps = List.of(ForecastStep.builder(now.plus(Duration.ofDays(5))).build());

        Forecast current = new Forecast(station, now.minus(Duration.ofHours(12)), now, steps);
        Forecast oldRun = new Forecast(station, now.minus(Duration.ofHours(12)).minusSeconds(1), now, steps);
        Forecast expired = new Forecast(station, now.minus(Duration.ofHours(2)), now,
                List.of(ForecastStep.builder(now.minusSeconds(1)).build()));

        assertThat(p.isStale(current, false, now)).isFalse();
        assertThat(p.isStale(oldRun, false, now)).isTrue();
        assertThat(p.isStale(expired, false, now)).isTrue();
        assertThat(p.isStale(current, true, now)).isTrue();
    }

    @Test
    void clockGoingBackwardsAfterAFailureRetriesAtOnce() {
        RefreshPolicy p = RefreshPolicy.defaults();
        Instant failedAt = T0;
        assertThat(p.refreshDue(null, failedAt, true, failedAt.minus(Duration.ofMinutes(10)))).isFalse();
        assertThat(p.refreshDue(null, failedAt, true, failedAt.minus(Duration.ofMinutes(16)))).isTrue();
    }
}
