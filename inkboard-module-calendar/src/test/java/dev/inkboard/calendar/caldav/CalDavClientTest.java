package dev.inkboard.calendar.caldav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.RecurrenceInfo;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.calendar.testsupport.FakeHttp;
import dev.inkboard.calendar.testsupport.FakeResolver;
import dev.inkboard.calendar.testsupport.Fixtures;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class CalDavClientTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final URI COLLECTION =
            URI.create("https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/");
    private static final Credentials APP_PASSWORD = new Credentials("max.mustermann@example.org", "app-pw-123");

    private final FakeHttp http = new FakeHttp();
    private final CalDavClient client = new CalDavClient(http, Clock.fixed(NOW, ZoneOffset.UTC));

    private static Failure failureOf(Runnable action) {
        try {
            action.run();
            return null;
        } catch (CalendarFetchException e) {
            return e.failure();
        }
    }

    @Test
    void sendsACalendarQueryReportWithDepthOneAndBasicAuth() {
        http.respond(207, Fixtures.text("sogo/calendar-query-personal.xml"));

        client.query(COLLECTION, APP_PASSWORD, Instant.parse("2026-12-06T23:00:00Z"), Instant.parse("2026-12-20T23:00:00Z"));

        CalendarHttpRequest request = http.last();
        assertThat(request.method()).isEqualTo("REPORT");
        assertThat(request.uri()).isEqualTo(COLLECTION);
        assertThat(request.header("Depth")).isEqualTo("1");
        assertThat(request.header("Content-Type")).startsWith("application/xml");
        assertThat(request.header("Authorization")).isEqualTo(APP_PASSWORD.basicAuthorization());
        assertThat(request.body())
                .contains("<C:calendar-query xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\">")
                .contains("<D:getetag/>", "<C:calendar-data/>")
                .contains("<C:comp-filter name=\"VCALENDAR\">", "<C:comp-filter name=\"VEVENT\">")
                .contains("<C:time-range start=\"20261206T230000Z\" end=\"20261220T230000Z\"/>");
    }

    @Test
    void withoutCredentialsNoAuthorizationHeaderIsSent() {
        http.respond(207, Fixtures.text("sogo/calendar-query-personal.xml"));

        client.query(COLLECTION, null, NOW, NOW.plusSeconds(3600));

        assertThat(http.last().header("Authorization")).isNull();
    }

    @Test
    void sogoAnswerEndToEndGivesTheExpectedEvents() {
        http.respond(207, Fixtures.text("sogo/calendar-query-personal.xml"));
        ExpansionWindow window = new ExpansionWindow(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 21), BERLIN);

        CalDavResult result = client.query(COLLECTION, APP_PASSWORD, window.from(), window.to());
        CalendarPayload payload = result.toPayload("sogo-personal");
        CalendarSnapshot snapshot = CalendarExpander.expand(payload, window);

        assertThat(result.fetchedAt()).isEqualTo(NOW);
        assertThat(result.resources()).hasSize(3);
        assertThat(result.skipped()).hasSize(2);
        assertThat(payload.documents()).extracting(d -> d.etag())
                .containsExactly("\"gcs00000003\"", "\"gcs00000001\"", "\"gcs00000005\"");
        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.events()).extracting(CalendarEvent::title, CalendarEvent::start, CalendarEvent::allDay)
                .containsExactly(
                        // weekly Monday meeting: Dec 14 is excluded, Dec 21 is outside the window
                        tuple("Teammeeting", ZonedDateTime.of(2026, 12, 7, 9, 30, 0, 0, BERLIN), false),
                        tuple("Geburtstag Oma Müller", ZonedDateTime.of(2026, 12, 10, 0, 0, 0, 0, BERLIN), true),
                        tuple("Größe prüfen – Müßiggang vermeiden", ZonedDateTime.of(2026, 12, 15, 14, 0, 0, 0, BERLIN),
                                false));
        CalendarEvent meeting = snapshot.events().getFirst();
        assertThat(meeting.location()).isEqualTo("Büro 2.17");
        assertThat(meeting.end()).isEqualTo(ZonedDateTime.of(2026, 12, 7, 10, 30, 0, 0, BERLIN));
        assertThat(meeting.recurrence().kind()).isEqualTo(RecurrenceInfo.Kind.OCCURRENCE);
        assertThat(snapshot.events().get(2).location()).isEqualTo("Café Kränzchen, Hauptstraße 5");
        assertThat(snapshot.events()).allSatisfy(e -> assertThat(e.calendarId()).isEqualTo("sogo-personal"));
    }

    @Test
    void aMissingTrailingSlashIsAdded() {
        assertThat(CalDavClient.collectionUri(URI.create("https://mail.example.org/SOGo/dav/max/Calendar/personal")))
                .isEqualTo(URI.create("https://mail.example.org/SOGo/dav/max/Calendar/personal/"));
        assertThat(CalDavClient.collectionUri(URI.create("https://dav.example.org/cal?x=1")))
                .isEqualTo(URI.create("https://dav.example.org/cal/?x=1"));
        assertThat(CalDavClient.collectionUri(URI.create("https://dav.example.org")))
                .isEqualTo(URI.create("https://dav.example.org/"));
        assertThat(CalDavClient.collectionUri(COLLECTION)).isEqualTo(COLLECTION);
    }

    @Test
    void httpErrorsAreMappedToFailures() {
        http.respond(401, "").respond(403, "").respond(404, "").respond(405, "").respond(501, "").respond(500, "");

        assertThat(failureOf(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60))))
                .isEqualTo(Failure.UNAUTHORIZED);
        assertThat(failureOf(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60))))
                .isEqualTo(Failure.FORBIDDEN);
        assertThat(failureOf(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60))))
                .isEqualTo(Failure.NOT_FOUND);
        assertThat(failureOf(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60))))
                .isEqualTo(Failure.NOT_CALDAV);
        assertThat(failureOf(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60))))
                .isEqualTo(Failure.NOT_CALDAV);
        assertThat(failureOf(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60))))
                .isEqualTo(Failure.HTTP_STATUS);
    }

    @Test
    void anHtmlPageWithStatus200IsNotACalendar() {
        http.respond(200, Fixtures.text("ics/not-ical.html"));

        assertThatThrownBy(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60)))
                .isInstanceOf(CalendarFetchException.class)
                .hasMessageContaining("calendar collection")
                .extracting(e -> ((CalendarFetchException) e).failure())
                .isEqualTo(Failure.NOT_CALDAV);
    }

    @Test
    void errorMessagesNeverContainThePassword() {
        http.respond(401, "");

        assertThatThrownBy(() -> client.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(60)))
                .hasMessageNotContaining("app-pw-123")
                .hasMessageNotContaining(APP_PASSWORD.basicAuthorization().substring(6));
    }

    @Test
    void invalidRangeIsRejected() {
        assertThatThrownBy(() -> client.query(COLLECTION, null, NOW, NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reportFollowsASameOriginRedirectWithBodyAndCredentials() {
        FakeResolver dns = new FakeResolver().answer("mail.example.org", "192.168.178.20");
        FakeHttp transport = new FakeHttp()
                .redirect(301, "/SOGo/dav/max.mustermann@example.org/Calendar/personal/")
                .respond(207, Fixtures.text("sogo/calendar-query-personal.xml"));
        CalDavClient guarded = new CalDavClient(
                dev.inkboard.calendar.testsupport.CalendarHttps.guarded(transport, new UrlGuard(UrlGuardPolicy.DEFAULT, dns)),
                Clock.fixed(NOW, ZoneOffset.UTC));

        CalDavResult result = guarded.query(COLLECTION, APP_PASSWORD, NOW, NOW.plusSeconds(3600));

        assertThat(result.resources()).hasSize(3);
        CalendarHttpRequest second = transport.requests.get(1);
        assertThat(second.method()).isEqualTo("REPORT");
        assertThat(second.body()).contains("calendar-query");
        assertThat(second.header("Authorization")).isNotNull();
    }
}
