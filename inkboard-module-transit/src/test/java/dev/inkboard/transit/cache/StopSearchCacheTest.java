package dev.inkboard.transit.cache;

import dev.inkboard.transit.TestSupport.FakeHttp;
import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import dev.inkboard.transit.provider.efa.EfaConfig;
import dev.inkboard.transit.provider.efa.EfaProvider;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StopSearchCacheTest {

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-06T12:00:00Z"));
    final FakeHttp http = FakeHttp.ok(fixture("efa/efa-bw-stopfinder-lauffen-2026-12-06.json"));
    final EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), http);

    @Test
    void identicalQueriesAreServedFromMemoryWithinTheTtl() {
        StopSearchCache cache = StopSearchCache.withDefaults(clock);
        assertThat(cache.search(efa, "Lauffen (Neckar)")).hasSize(46);
        assertThat(cache.search(efa, "  lauffen   (neckar) ")).hasSize(46);
        assertThat(http.requests).hasSize(1);

        clock.advance(Duration.ofMinutes(10));
        cache.search(efa, "Lauffen (Neckar)");
        assertThat(http.requests).as("after the TTL").hasSize(2);
    }

    @Test
    void blankQueriesMakeNoRequest() {
        StopSearchCache cache = StopSearchCache.withDefaults(clock);
        assertThat(cache.search(efa, " ")).isEmpty();
        assertThat(cache.search(efa, null)).isEmpty();
        assertThat(http.requests).isEmpty();
    }

    @Test
    void differentQueriesAreRateLimited() {
        StopSearchCache cache = new StopSearchCache(clock, Duration.ofMinutes(10),
                new RateLimiters(clock, 3, 1, Duration.ofSeconds(10)), 100);
        cache.search(efa, "L");
        cache.search(efa, "La");
        cache.search(efa, "Lau");
        assertThatThrownBy(() -> cache.search(efa, "Lauf"))
                .isInstanceOfSatisfying(TransitProviderException.class,
                        e -> assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED));
        assertThat(http.requests).hasSize(3);
        assertThat(cache.search(efa, "La")).as("cached queries still work").isNotEmpty();
        clock.advance(Duration.ofSeconds(10));
        assertThat(cache.search(efa, "Lauf")).isNotEmpty();
        assertThat(http.requests).hasSize(4);
    }

    @Test
    void errorsAreNotCachedAndSizeIsCapped() {
        FakeHttp failing = FakeHttp.status(500, "");
        EfaProvider down = new EfaProvider(EfaConfig.efaBw("efa-bw"), failing);
        StopSearchCache cache = new StopSearchCache(clock, Duration.ofMinutes(10),
                new RateLimiters(clock, 100, 100, Duration.ofSeconds(10)), 2);
        assertThatThrownBy(() -> cache.search(down, "x")).isInstanceOf(TransitProviderException.class);
        assertThatThrownBy(() -> cache.search(down, "x")).isInstanceOf(TransitProviderException.class);
        assertThat(failing.requests).hasSize(2);
        assertThat(cache.size()).isZero();

        for (String q : new String[]{"a", "b", "c"}) {
            cache.search(efa, q);
            clock.advance(Duration.ofSeconds(1));
        }
        assertThat(cache.size()).isEqualTo(2);
    }
}
