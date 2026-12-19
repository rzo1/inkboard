package dev.inkboard.calendar.caldav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.testsupport.Fixtures;
import java.net.URI;
import org.junit.jupiter.api.Test;

class MultistatusParserTest {

    private static final URI COLLECTION =
            URI.create("https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/");

    @Test
    void parsesTheSogoAnswer() {
        MultistatusParser.Parsed parsed =
                MultistatusParser.parse(Fixtures.text("sogo/calendar-query-personal.xml"), COLLECTION);

        assertThat(parsed.resources()).extracting(r -> r.href().toString(), CalDavResource::etag).containsExactly(
                org.assertj.core.groups.Tuple.tuple(
                        "https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/1F0D-6747A980-3-5E5E4B00.ics",
                        "\"gcs00000003\""),
                // relative href, resolved against the collection
                org.assertj.core.groups.Tuple.tuple(
                        "https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/2A3B-6747B100-1-4C1D2E00.ics",
                        "\"gcs00000001\""),
                // absolute URL, other prefixes (default namespace), CDATA, status after prop
                org.assertj.core.groups.Tuple.tuple(
                        "https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/3C4D-6747C200-5-7A8B9C00.ics",
                        "\"gcs00000005\""));

        CalDavResource first = parsed.resources().getFirst();
        assertThat(first.calendarData()).startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0").contains("LOCATION:Büro 2.17");
        assertThat(parsed.resources().get(2).calendarData()).contains("SUMMARY:Größe prüfen – Müßiggang vermeiden");

        // 404 propstat for calendar-data and a 404 response: reported, not fatal
        assertThat(parsed.skipped()).extracting(FeedProblem::source).containsExactly(
                "https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/4D5E-6747D300-2-1A2B3C00.ics",
                "https://mail.example.org/SOGo/dav/max.mustermann%40example.org/Calendar/personal/5E6F-gone.ics");
        assertThat(parsed.skipped()).extracting(FeedProblem::message)
                .containsExactly("No calendar-data in the answer", "Status 404");
    }

    @Test
    void theCollectionItselfWithoutDataIsIgnoredSilently() {
        String xml = """
                <d:multistatus xmlns:d="DAV:"><d:response><d:href>/cal/</d:href><d:propstat>
                <d:prop><d:getetag>"x"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                </d:response></d:multistatus>""";

        MultistatusParser.Parsed parsed = MultistatusParser.parse(xml, URI.create("https://dav.example.org/cal/"));

        assertThat(parsed.resources()).isEmpty();
        assertThat(parsed.skipped()).isEmpty();
    }

    @Test
    void unencodedHrefsAreAccepted() {
        String xml = """
                <multistatus xmlns="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav"><response>
                <href>/dav/max@example.org/My Calendar/a b.ics</href>
                <propstat><prop><C:calendar-data>BEGIN:VCALENDAR
                END:VCALENDAR</C:calendar-data></prop><status>HTTP/1.1 200 OK</status></propstat>
                </response></multistatus>""";

        MultistatusParser.Parsed parsed = MultistatusParser.parse(xml, URI.create("https://dav.example.org/dav/"));

        assertThat(parsed.resources()).singleElement().satisfies(r -> {
            assertThat(r.href().getPath()).isEqualTo("/dav/max@example.org/My Calendar/a b.ics");
            assertThat(r.href().getHost()).isEqualTo("dav.example.org");
            assertThat(r.etag()).isEmpty();
        });
    }

    @Test
    void elementsInTheWrongNamespaceAreNotMistakenForDavElements() {
        String xml = """
                <D:multistatus xmlns:D="DAV:" xmlns:X="urn:other"><D:response><D:href>/a.ics</D:href>
                <D:propstat><D:prop><X:calendar-data>BEGIN:VCALENDAR</X:calendar-data></D:prop>
                <D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>""";

        MultistatusParser.Parsed parsed = MultistatusParser.parse(xml, URI.create("https://dav.example.org/"));

        assertThat(parsed.resources()).isEmpty();
        assertThat(parsed.skipped()).hasSize(1);
    }

    @Test
    void notAMultistatusIsAnInvalidResponse() {
        assertThatThrownBy(() -> MultistatusParser.parse("<html><body>Login</body></html>", COLLECTION))
                .isInstanceOf(CalendarFetchException.class)
                .extracting(e -> ((CalendarFetchException) e).failure())
                .isEqualTo(Failure.INVALID_RESPONSE);
        assertThatThrownBy(() -> MultistatusParser.parse("not xml at all", COLLECTION))
                .isInstanceOf(CalendarFetchException.class)
                .hasMessageContaining("not well-formed XML");
        assertThatThrownBy(() -> MultistatusParser.parse("", COLLECTION)).isInstanceOf(CalendarFetchException.class);
    }

    @Test
    void doctypesAndExternalEntitiesAreRejected() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE m [<!ENTITY x SYSTEM "file:///etc/passwd">]>
                <D:multistatus xmlns:D="DAV:"><D:response><D:href>&x;</D:href></D:response></D:multistatus>""";

        assertThatThrownBy(() -> MultistatusParser.parse(xxe, COLLECTION))
                .isInstanceOf(CalendarFetchException.class)
                .extracting(e -> ((CalendarFetchException) e).failure())
                .isEqualTo(Failure.INVALID_RESPONSE);
    }

    @Test
    void statusLinesAreParsed() {
        assertThat(MultistatusParser.statusCode("HTTP/1.1 200 OK")).isEqualTo(200);
        assertThat(MultistatusParser.statusCode("  HTTP/2 404 Not Found ")).isEqualTo(404);
        assertThat(MultistatusParser.statusCode("garbage")).isEqualTo(-1);
        assertThat(MultistatusParser.statusCode(null)).isEqualTo(-1);
    }
}
