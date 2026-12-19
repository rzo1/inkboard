package dev.inkboard.calendar.ics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.testsupport.FakeHttp;
import dev.inkboard.calendar.testsupport.Fixtures;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class IcsClientTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final URI FEED = URI.create("https://calendar.example.org/feeds/familie.ics");

    private final FakeHttp http = new FakeHttp();
    private final IcsClient client = new IcsClient(http, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void firstFetchIsUnconditionalAndReturnsBodyAndValidators() {
        http.respond(200, Map.of("ETag", List.of("\"v1\""), "Last-Modified", List.of("Sat, 05 Dec 2026 08:00:00 GMT"),
                "Content-Type", List.of("text/calendar; charset=utf-8")), Fixtures.text("ics/all-day.ics"));

        IcsFetchResult result = client.fetch(FEED, null, null, null);

        assertThat(http.last().method()).isEqualTo("GET");
        assertThat(http.last().header("If-None-Match")).isNull();
        assertThat(http.last().header("If-Modified-Since")).isNull();
        assertThat(http.last().header("Authorization")).isNull();
        assertThat(result).isInstanceOfSatisfying(IcsFetchResult.Modified.class, modified -> {
            assertThat(modified.etag()).isEqualTo("\"v1\"");
            assertThat(modified.lastModified()).isEqualTo("Sat, 05 Dec 2026 08:00:00 GMT");
            assertThat(modified.fetchedAt()).isEqualTo(NOW);
            assertThat(modified.body()).contains("Skiurlaub");
        });
    }

    @Test
    void conditionalGetWith304MeansUnchanged() {
        http.respond(304, "");

        IcsFetchResult result = client.fetch(FEED, null, "\"v1\"", "Sat, 05 Dec 2026 08:00:00 GMT");

        assertThat(http.last().header("If-None-Match")).isEqualTo("\"v1\"");
        assertThat(http.last().header("If-Modified-Since")).isEqualTo("Sat, 05 Dec 2026 08:00:00 GMT");
        assertThat(result).isEqualTo(new IcsFetchResult.NotModified(FEED, "\"v1\"", "Sat, 05 Dec 2026 08:00:00 GMT", NOW));
    }

    @Test
    void a304WithANewEtagKeepsTheNewOne() {
        http.respond(304, Map.of("ETag", List.of("W/\"v2\"")), "");

        IcsFetchResult result = client.fetch(FEED, null, "\"v1\"", null);

        assertThat(result.etag()).isEqualTo("W/\"v2\"");
        assertThat(result.lastModified()).isEmpty();
    }

    @Test
    void webcalIsFetchedOverHttps() {
        http.respond(200, Fixtures.text("ics/all-day.ics"));

        IcsFetchResult result = client.fetch(URI.create("webcal://calendar.example.org/feeds/familie.ics"), null, "", "");

        assertThat(http.last().uri()).isEqualTo(FEED);
        assertThat(result.url()).isEqualTo(FEED);
    }

    @Test
    void optionalBasicAuth() {
        http.respond(200, Fixtures.text("ics/all-day.ics"));
        Credentials credentials = new Credentials("familie", "geheim");

        client.fetch(FEED, credentials, null, null);

        assertThat(http.last().header("Authorization")).isEqualTo(credentials.basicAuthorization());
    }

    @Test
    void anHtmlLoginPageIsRejected() {
        http.respond(200, Map.of("Content-Type", List.of("text/html")), Fixtures.text("ics/not-ical.html"));

        assertThatThrownBy(() -> client.fetch(FEED, null, null, null))
                .isInstanceOf(CalendarFetchException.class)
                .hasMessageContaining("not an iCalendar feed")
                .hasMessageContaining("text/html")
                .extracting(e -> ((CalendarFetchException) e).failure())
                .isEqualTo(Failure.INVALID_RESPONSE);
    }

    @Test
    void httpErrorsAreMapped() {
        http.respond(401, "").respond(404, "").respond(503, "");

        assertThatThrownBy(() -> client.fetch(FEED, null, null, null))
                .extracting(e -> ((CalendarFetchException) e).failure()).isEqualTo(Failure.UNAUTHORIZED);
        assertThatThrownBy(() -> client.fetch(FEED, null, null, null))
                .extracting(e -> ((CalendarFetchException) e).failure()).isEqualTo(Failure.NOT_FOUND);
        assertThatThrownBy(() -> client.fetch(FEED, null, null, null))
                .extracting(e -> ((CalendarFetchException) e).status()).isEqualTo(503);
    }

    @Test
    void modifiedResultBecomesAPayloadForTheCache() {
        http.respond(200, Map.of("ETag", List.of("\"v3\"")), Fixtures.text("ics/all-day.ics"));
        IcsFetchResult.Modified modified = (IcsFetchResult.Modified) client.fetch(FEED, null, null, null);

        CalendarPayload payload = modified.toPayload("familie");
        CalendarSnapshot snapshot = CalendarExpander.expand(payload,
                ExpansionWindow.days(LocalDate.of(2026, 12, 24), 1, ZoneId.of("Europe/Berlin")));

        assertThat(payload.etag()).isEqualTo("\"v3\"");
        assertThat(payload.fetchedAt()).isEqualTo(NOW);
        assertThat(payload.documents()).singleElement().satisfies(d -> {
            assertThat(d.source()).isEqualTo(FEED.toString());
            assertThat(d.etag()).isEqualTo("\"v3\"");
        });
        assertThat(snapshot.etag()).isEqualTo("\"v3\"");
        assertThat(snapshot.events()).extracting(e -> e.title()).containsExactly("Heiligabend");
    }

    @Test
    void subscriptionUrlsAreNormalized() {
        assertThat(SubscriptionUrls.parse("  webcal://example.org/a.ics ")).isEqualTo(URI.create("https://example.org/a.ics"));
        assertThat(SubscriptionUrls.parse("WEBCALS://example.org/a.ics")).isEqualTo(URI.create("https://example.org/a.ics"));
        assertThat(SubscriptionUrls.parse("http://example.org/a.ics")).isEqualTo(URI.create("http://example.org/a.ics"));
        assertThatThrownBy(() -> SubscriptionUrls.parse(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SubscriptionUrls.parse("https://exa mple.org/")).isInstanceOf(IllegalArgumentException.class);
    }
}
