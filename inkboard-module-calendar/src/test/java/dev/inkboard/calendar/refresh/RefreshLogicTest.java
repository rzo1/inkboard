package dev.inkboard.calendar.refresh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.cache.SubscriptionView;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.subscription.Subscription;
import dev.inkboard.spi.person.PersonRef;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Pure logic of the refresh: when is a subscription due, the parse gate, settings, tones. */
class RefreshLogicTest {

    private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");

    private static FetchState state(Instant attempt, Instant success, Instant failure, int failures) {
        return new FetchState(null, null, attempt, success, failure, failure == null ? null : "x", null, failures, null,
                success, 0, 0, List.of());
    }

    @Test
    void aSubscriptionIsDueWhenNeverTriedOrItsIntervalIsOver() {
        assertThat(CalendarRefresher.due(FetchState.NONE, 30, NOW)).isTrue();
        Instant tenAgo = NOW.minus(Duration.ofMinutes(10));
        assertThat(CalendarRefresher.due(state(tenAgo, tenAgo, null, 0), 30, NOW)).isFalse();
        Instant thirtyAgo = NOW.minus(Duration.ofMinutes(30));
        assertThat(CalendarRefresher.due(state(thirtyAgo, thirtyAgo, null, 0), 30, NOW)).isTrue();
        // clock set back: the last attempt lies in the future
        assertThat(CalendarRefresher.due(state(NOW.plusSeconds(3600), NOW, null, 0), 30, NOW)).isTrue();
    }

    @Test
    void afterFailuresItRetriesSoonerWithBackoffButNeverLaterThanTheInterval() {
        Instant sixAgo = NOW.minus(Duration.ofMinutes(6));
        assertThat(CalendarRefresher.due(state(sixAgo, null, sixAgo, 1), 120, NOW)).as("5 min after 1st").isTrue();
        assertThat(CalendarRefresher.due(state(sixAgo, null, sixAgo, 2), 120, NOW)).as("10 min after 2nd").isFalse();
        Instant elevenAgo = NOW.minus(Duration.ofMinutes(11));
        assertThat(CalendarRefresher.due(state(elevenAgo, null, elevenAgo, 2), 120, NOW)).isTrue();
        Instant hourAgo = NOW.minus(Duration.ofMinutes(61));
        assertThat(CalendarRefresher.due(state(hourAgo, null, hourAgo, 50), 60, NOW)).as("capped at interval")
                .isTrue();
        // a success after the failure ends the backoff
        assertThat(CalendarRefresher.due(state(sixAgo, sixAgo, sixAgo.minusSeconds(60), 0), 120, NOW)).isFalse();
    }

    @Test
    void theNextAttemptIsExactlyWhenTheSubscriptionTurnsDue() {
        assertThat(CalendarRefresher.nextAttempt(FetchState.NONE, 30, NOW)).isEqualTo(NOW);
        Instant tenAgo = NOW.minus(Duration.ofMinutes(10));
        assertThat(CalendarRefresher.nextAttempt(state(tenAgo, tenAgo, null, 0), 30, NOW))
                .isEqualTo(tenAgo.plus(Duration.ofMinutes(30)));
        Instant sixAgo = NOW.minus(Duration.ofMinutes(6));
        assertThat(CalendarRefresher.nextAttempt(state(sixAgo, null, sixAgo, 2), 120, NOW))
                .as("10 min after the 2nd failure").isEqualTo(sixAgo.plus(Duration.ofMinutes(10)));
        assertThat(CalendarRefresher.nextAttempt(state(NOW.plusSeconds(3600), NOW, null, 0), 30, NOW))
                .as("clock set back").isEqualTo(NOW);
        // consistent with due() around the boundary
        for (int failures = 0; failures < 6; failures++) {
            for (int minutesAgo = 0; minutesAgo <= 130; minutesAgo += 1) {
                Instant at = NOW.minus(Duration.ofMinutes(minutesAgo));
                FetchState state = failures == 0 ? state(at, at, null, 0) : state(at, null, at, failures);
                assertThat(CalendarRefresher.due(state, 120, NOW))
                        .isEqualTo(!CalendarRefresher.nextAttempt(state, 120, NOW).isAfter(NOW));
            }
        }
    }

    @Test
    void theParseGateLetsOneThroughAndOthersGiveUpAfterTheirBound() throws Exception {
        ParseGate gate = new ParseGate();
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofVirtual().start(() -> gate.run(Duration.ofSeconds(1), () -> {
            inside.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(gate.available()).isZero();

        long start = System.nanoTime();
        assertThatThrownBy(() -> gate.run(Duration.ofMillis(200), () -> "never"))
                .isInstanceOf(ParseGate.BusyException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));

        release.countDown();
        holder.join(5000);
        assertThat(gate.run(Duration.ofSeconds(1), () -> "ok")).isEqualTo("ok");
        assertThat(gate.available()).isEqualTo(1);
        // the permit comes back also when the work fails
        assertThatThrownBy(() -> gate.run(Duration.ofSeconds(1), () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(gate.available()).isEqualTo(1);
    }

    @Test
    void theCacheWindowStartsAWeekBackAndCoversTenWeeks() {
        ExpansionWindow window = CalendarSettings.window(NOW, ZoneId.of("Europe/Berlin"));
        assertThat(window.firstDay()).isEqualTo(LocalDate.of(2026, 11, 29));
        assertThat(window.endDay()).isEqualTo(LocalDate.of(2027, 2, 7));
    }

    @Test
    void onlyRealZoneIdsAreAccepted() {
        assertThat(CalendarSettings.parse("Europe/Berlin")).contains(ZoneId.of("Europe/Berlin"));
        assertThat(CalendarSettings.parse("UTC")).contains(ZoneId.of("UTC"));
        assertThat(CalendarSettings.parse("America/Argentina/Buenos_Aires")).isPresent();
        assertThat(CalendarSettings.parse("Mars/Olympus")).isEmpty();
        assertThat(CalendarSettings.parse("+02:00")).isEmpty();
        assertThat(CalendarSettings.parse("GMT+2")).isEmpty();
        assertThat(CalendarSettings.parse(null)).isEmpty();
        assertThat(CalendarSettings.parse("Europe/" + "x".repeat(80))).isEmpty();
    }

    @Test
    void tonesComeFromTheExplicitValueTheColorOrTheDefault() {
        assertThat(Subscription.effectiveTone(7, "#000000")).isEqualTo(7);
        assertThat(Subscription.effectiveTone(null, "#000000")).isZero();
        assertThat(Subscription.effectiveTone(null, "#ffffff")).isEqualTo(Subscription.MAX_DERIVED_TONE);
        assertThat(Subscription.effectiveTone(null, "#3366cc")).isBetween(4, 7);
        assertThat(Subscription.effectiveTone(null, null)).isEqualTo(Subscription.DEFAULT_TONE);
        assertThat(Subscription.effectiveTone(null, "red")).isEqualTo(Subscription.DEFAULT_TONE);
    }

    @Test
    void sameOriginComparesSchemeHostAndEffectivePort() {
        assertThat(Subscription.sameOrigin(URI.create("https://A.example/x"), URI.create("https://a.example:443/y")))
                .isTrue();
        assertThat(Subscription.sameOrigin(URI.create("https://a.example/x"), URI.create("http://a.example/x")))
                .isFalse();
        assertThat(Subscription.sameOrigin(URI.create("https://a.example/x"), URI.create("https://a.example:8443/x")))
                .isFalse();
        assertThat(Subscription.sameOrigin(URI.create("https://a.example/x"), URI.create("https://b.example/x")))
                .isFalse();
    }

    @Test
    void staleThresholdIsTwiceTheIntervalButAtLeast45Minutes() {
        assertThat(new SubscriptionView(1, "a", PersonRef.SHARED, 5, true, 10, 0, FetchState.NONE).maxDataAge())
                .isEqualTo(Duration.ofMinutes(45));
        assertThat(new SubscriptionView(1, "a", PersonRef.SHARED, 5, true, 120, 0, FetchState.NONE).maxDataAge())
                .isEqualTo(Duration.ofMinutes(240));
    }
}
