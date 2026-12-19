package dev.inkboard.weather.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.weather.MutableClock;
import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.dwd.DwdEndpoints;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.FetchResult;
import dev.inkboard.weather.http.HttpFetcher;
import dev.inkboard.weather.station.Station;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class MosmixForecastSourceTest {

    private static final CacheValidators V1 = new CacheValidators("\"6b1535a8-4697\"", "Sun, 06 Dec 2026 10:15:04 GMT");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-06T10:20:00Z"));
    private final Station q246 = TestFixtures.q246();
    private final List<URI> uris = new ArrayList<>();
    private final List<CacheValidators> sent = new ArrayList<>();
    private final Deque<FetchResult> responses = new ArrayDeque<>();
    private final HttpFetcher fake = (uri, validators) -> {
        uris.add(uri);
        sent.add(validators);
        return responses.removeFirst();
    };

    @Test
    void downloadsAndParsesTheLatestFile() throws IOException {
        responses.add(new FetchResult.Body(TestFixtures.bytes(TestFixtures.KMZ_Q246), V1));

        CachedForecast result = new MosmixForecastSource(fake, clock).fetch(q246, null);

        assertThat(uris).containsExactly(DwdEndpoints.mosmixLatest("Q246"));
        assertThat(sent).containsExactly(CacheValidators.NONE);
        assertThat(result.validators()).isEqualTo(V1);
        Forecast f = result.forecast();
        assertThat(f.station()).isEqualTo(q246);
        assertThat(f.issueTime()).isEqualTo(Instant.parse("2026-12-06T09:00:00Z"));
        assertThat(f.fetchedAt()).isEqualTo(clock.instant());
        assertThat(f.steps()).hasSize(247);
        assertThat(f.validUntil()).isEqualTo(Instant.parse("2026-12-16T16:00:00Z"));
    }

    @Test
    void sendsValidatorsAndKeepsTheForecastOnNotModified() throws IOException {
        responses.add(new FetchResult.Body(TestFixtures.bytes(TestFixtures.KMZ_Q246), V1));
        MosmixForecastSource source = new MosmixForecastSource(fake, clock);
        CachedForecast first = source.fetch(q246, null);

        clock.advance(Duration.ofHours(1));
        responses.add(new FetchResult.NotModified(V1));
        CachedForecast second = source.fetch(q246, first);

        assertThat(sent).containsExactly(CacheValidators.NONE, V1);
        assertThat(second.forecast().steps()).isEqualTo(first.forecast().steps());
        assertThat(second.forecast().issueTime()).isEqualTo(first.forecast().issueTime());
        assertThat(second.forecast().fetchedAt()).isEqualTo(Instant.parse("2026-12-06T11:20:00Z"));
    }

    @Test
    void doesNotSendValidatorsOfAnotherStation() throws IOException {
        responses.add(new FetchResult.Body(TestFixtures.bytes(TestFixtures.KMZ_Q246), V1));
        CachedForecast q246Forecast = new MosmixForecastSource(fake, clock).fetch(q246, null);
        Station other = TestFixtures.catalog().byId("10389").orElseThrow();

        responses.add(new FetchResult.NotModified(V1));
        assertThatThrownBy(() -> new MosmixForecastSource(fake, clock).fetch(other, q246Forecast))
                .isInstanceOf(IOException.class).hasMessageContaining("304");
        assertThat(sent.getLast()).isEqualTo(CacheValidators.NONE);
    }

    @Test
    void fileOfAnotherStationIsRejected() {
        Station other = TestFixtures.catalog().byId("10389").orElseThrow();
        responses.add(new FetchResult.Body(TestFixtures.bytes(TestFixtures.KMZ_Q246), V1));

        assertThatThrownBy(() -> new MosmixForecastSource(fake, clock).fetch(other, null))
                .isInstanceOf(MosmixParseException.class).hasMessageContaining("Q246");
    }

    @Test
    void brokenDownloadsAndHttpErrorsPropagate() {
        responses.add(new FetchResult.Body("<html>Not Found</html>".getBytes(), CacheValidators.NONE));
        assertThatThrownBy(() -> new MosmixForecastSource(fake, clock).fetch(q246, null))
                .isInstanceOf(MosmixParseException.class);

        HttpFetcher failing = (uri, v) -> {
            throw new FetchException("HTTP 404 for " + uri, 404);
        };
        assertThatThrownBy(() -> new MosmixForecastSource(failing, clock).fetch(q246, null))
                .isInstanceOf(FetchException.class);
    }

    @Test
    void customUriFunction() throws IOException {
        responses.add(new FetchResult.Body(TestFixtures.bytes(TestFixtures.KMZ_Q246), V1));
        URI mirror = URI.create("https://mirror.example/Q246.kmz");
        new MosmixForecastSource(fake, id -> mirror, clock).fetch(q246, null);
        assertThat(uris).containsExactly(mirror);
    }
}
