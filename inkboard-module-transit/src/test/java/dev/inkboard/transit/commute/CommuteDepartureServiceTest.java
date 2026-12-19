package dev.inkboard.transit.commute;

import dev.inkboard.transit.TestSupport.FakeHttp;
import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.http.HttpResponseData;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import dev.inkboard.transit.provider.efa.EfaConfig;
import dev.inkboard.transit.provider.efa.EfaProvider;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static dev.inkboard.transit.TestSupport.BERLIN;
import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end through provider, fake HTTP, cache and window gate, on the real Lauffen recording. */
class CommuteDepartureServiceTest {

    // the recording was made at 13:47 local on Sunday 2026-12-06; the windows below include Sunday afternoon
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-06T12:00:00Z"));
    final AtomicBoolean providerDown = new AtomicBoolean();
    final FakeHttp http = new FakeHttp(r -> providerDown.get()
            ? new HttpResponseData(503, "text/html", "<html>down</html>".getBytes(StandardCharsets.UTF_8))
            : new HttpResponseData(200, "application/json",
            fixture("efa/efa-bw-dm-lauffen-bahnhof-2026-12-06.json").getBytes(StandardCharsets.UTF_8)));
    final EfaProvider efa = new EfaProvider(EfaConfig.efaBw("efa-bw"), http);
    final CommuteDepartureService service = new CommuteDepartureService(
            id -> id.equals("efa-bw") ? Optional.<DepartureProvider>of(efa) : Optional.empty(),
            DepartureCache.withDefaults(clock, Runnable::run), clock); // direct executor: refresh completes inline

    final Commute heilbronn = new Commute("c1", "Heilbronn", List.of("anna"), "efa-bw", "de:08125:1438",
            new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("2")), 5, 3,
            List.of(DisplayWindow.of(DisplayWindow.EVERY_DAY, "13:45", "15:00")), Duration.ofMinutes(10));

    @Test
    void outsideWindowsNothingIsFetched() {
        CommuteView view = service.view(heilbronn, BERLIN, false); // 13:00 local
        assertThat(view).isInstanceOfSatisfying(CommuteView.Inactive.class, v ->
                assertThat(v.nextWindowStart()).contains(ZonedDateTime.of(2026, 12, 6, 13, 45, 0, 0, BERLIN)));
        assertThat(http.requests).isEmpty();

        clock.set(Instant.parse("2026-12-06T14:00:00Z")); // 15:00 local, window just ended
        assertThat(service.view(heilbronn, BERLIN, false)).isInstanceOf(CommuteView.Inactive.class);
        assertThat(http.requests).isEmpty();
    }

    @Test
    void leadTimeFetchesButIsNotActive() {
        clock.set(Instant.parse("2026-12-06T12:36:00Z")); // 13:36 local, lead time starts 13:35
        CommuteView view = service.view(heilbronn, BERLIN, false);
        assertThat(view).isInstanceOfSatisfying(CommuteView.Board.class, b -> {
            assertThat(b.active()).isFalse();
            assertThat(b.rows()).isNotEmpty();
        });
        assertThat(http.requests).hasSize(1);
    }

    @Test
    void insideTheWindowTheBoardHasRowsAndAttribution() {
        clock.set(Instant.parse("2026-12-06T12:50:00Z")); // 13:50 local
        CommuteView.Board board = (CommuteView.Board) service.view(heilbronn, BERLIN, false);

        assertThat(board.active()).isTrue();
        assertThat(board.attribution()).isEqualTo(Attributions.EFA_BW);
        assertThat(board.snapshot().stale()).isFalse();
        assertThat(board.rows()).extracting(r -> r.departure().label() + " " + r.leave().minutes())
                .containsExactly("MEX12 4", "MEX18 23", "MEX12 57");

        // a second widget on the same stop within the TTL does not cause a second request
        service.view(heilbronn, BERLIN, true);
        assertThat(http.requests).hasSize(1);
    }

    @Test
    void providerDownGivesStaleMarkerThenErrorButNeverThrows() {
        clock.set(Instant.parse("2026-12-06T12:50:00Z"));
        service.view(heilbronn, BERLIN, false);
        providerDown.set(true);
        clock.advance(Duration.ofMinutes(2));

        CommuteView.Board stale = (CommuteView.Board) service.view(heilbronn, BERLIN, false);
        assertThat(stale.snapshot().stale()).isTrue();
        assertThat(stale.snapshot().age()).isEqualTo(Duration.ofMinutes(2));
        assertThat(stale.snapshot().error().kind()).isEqualTo(Kind.HTTP_STATUS);
        assertThat(stale.rows()).isNotEmpty();
    }

    @Test
    void unknownProviderIsAnErrorBoard() {
        clock.set(Instant.parse("2026-12-06T12:50:00Z"));
        Commute other = new Commute("c2", "x", List.of(), "db", "de:08125:1438", null, 0, 3,
                heilbronn.windows(), Duration.ZERO);
        CommuteView.Board board = (CommuteView.Board) service.view(other, BERLIN, false);
        assertThat(board.snapshot().failed()).isTrue();
        assertThat(board.snapshot().error().kind()).isEqualTo(Kind.NOT_CONFIGURED);
        assertThat(board.rows()).isEmpty();
        assertThat(board.attribution()).isNull();
    }

    @Test
    void renderNeverRunsTheFetchItself() {
        java.util.ArrayDeque<Runnable> queued = new java.util.ArrayDeque<>();
        CommuteDepartureService held = new CommuteDepartureService(
                id -> Optional.<DepartureProvider>of(efa), DepartureCache.withDefaults(clock, queued::add), clock);
        clock.set(Instant.parse("2026-12-06T12:50:00Z"));

        CommuteView.Board cold = (CommuteView.Board) held.view(heilbronn, BERLIN, false);
        assertThat(cold.snapshot().loading()).isTrue();
        assertThat(cold.snapshot().refreshing()).isTrue();
        assertThat(cold.rows()).isEmpty();
        assertThat(http.requests).as("fetch only queued, not run on the render thread").isEmpty();
        held.view(heilbronn, BERLIN, false);
        assertThat(queued).as("single flight").hasSize(1);

        queued.poll().run();
        CommuteView.Board warm = (CommuteView.Board) held.view(heilbronn, BERLIN, false);
        assertThat(warm.snapshot().refreshing()).isFalse();
        assertThat(warm.rows()).isNotEmpty();

        clock.advance(Duration.ofSeconds(61));
        CommuteView.Board due = (CommuteView.Board) held.view(heilbronn, BERLIN, false);
        assertThat(due.snapshot().refreshing()).isTrue();
        assertThat(due.rows()).as("last known state while refreshing").isNotEmpty();
        assertThat(http.requests).hasSize(1);
        assertThat(queued).hasSize(1);
    }

    @Test
    void prefetchOnlyInsideLeadTimeOrWindow() {
        java.util.ArrayDeque<Runnable> queued = new java.util.ArrayDeque<>();
        CommuteDepartureService held = new CommuteDepartureService(
                id -> Optional.<DepartureProvider>of(efa), DepartureCache.withDefaults(clock, queued::add), clock);
        assertThat(held.prefetch(heilbronn, BERLIN)).as("13:00 local, outside").isFalse();
        assertThat(queued).isEmpty();

        clock.set(Instant.parse("2026-12-06T12:36:00Z")); // lead time
        assertThat(held.prefetch(heilbronn, BERLIN)).isTrue();
        queued.poll().run();
        CommuteView.Board board = (CommuteView.Board) held.view(heilbronn, BERLIN, false);
        assertThat(board.snapshot().refreshing()).isFalse();
        assertThat(board.rows()).as("render finds the prefetched data").isNotEmpty();
        assertThat(http.requests).hasSize(1);
    }

    @Test
    void failingProviderWithoutDataIsAnErrorBox() {
        clock.set(Instant.parse("2026-12-06T12:50:00Z"));
        providerDown.set(true);
        CommuteView.Board board = (CommuteView.Board) service.view(heilbronn, BERLIN, false);
        assertThat(board.snapshot().failed()).isTrue();
        assertThat(board.rows()).isEmpty();
    }
}
