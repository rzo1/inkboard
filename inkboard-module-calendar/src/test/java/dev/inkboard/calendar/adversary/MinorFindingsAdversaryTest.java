package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.OutboundCalendarHttp;
import dev.inkboard.calendar.testsupport.CalendarHttps;
import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.ics.IcsClient;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.calendar.testsupport.FakeHttp;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** MINOR findings; all fixed, so they run by default. */
class MinorFindingsAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ExpansionWindow DEC = ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, BERLIN);

    private static String cal(String... lines) {
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Adversary//EN\r\n" + String.join("\r\n", lines)
                + "\r\nEND:VCALENDAR\r\n";
    }

    private static CalendarSnapshot expand(String ics, ExpansionWindow window) {
        return CalendarExpander.expand("cal", ics, window, Instant.EPOCH);
    }

    /** RFC 5545 3.8.5.2: an RDATE PERIOD defines the instance's own end; it is reduced to its start. */
    @Test
    void rdatePeriodKeepsItsOwnDuration() {
        CalendarSnapshot s = expand(cal("BEGIN:VEVENT", "UID:p", "SUMMARY:P", "DTSTART:20261201T100000Z",
                "DTEND:20261201T110000Z", "RDATE;VALUE=PERIOD:20261203T100000Z/20261203T150000Z", "END:VEVENT"), DEC);

        CalendarEvent rdate = s.events().stream()
                .filter(e -> e.start().toInstant().equals(Instant.parse("2026-12-03T10:00:00Z"))).findFirst().orElseThrow();
        assertThat(rdate.end().toInstant()).isEqualTo(Instant.parse("2026-12-03T15:00:00Z"));
    }

    /** Property and component names are case-insensitive (RFC 5545 3.1); the event vanishes without a FeedProblem. */
    @Test
    void lowerCaseComponentNamesAreReadOrReported() {
        CalendarSnapshot s = expand("begin:vcalendar\nversion:2.0\nbegin:vevent\nuid:x\nsummary:lower\n"
                + "dtstart:20261202T100000Z\nend:vevent\nend:vcalendar\n", DEC);

        assertThat(s.events()).extracting(CalendarEvent::uid).containsExactly("x");
    }

    /** FREQ=SECONDLY series that started a while ago: the candidate limit is used up before the window, 0 events. */
    @Test
    void highFrequencySeriesStillShowsTheCappedOccurrencesInTheWindow() {
        CalendarSnapshot s = expand(cal("BEGIN:VEVENT", "UID:s", "SUMMARY:S", "DTSTART:20261101T090000Z",
                "RRULE:FREQ=SECONDLY", "END:VEVENT"), ExpansionWindow.days(LocalDate.of(2026, 12, 6), 1, BERLIN));

        assertThat(s.events()).isNotEmpty();
    }

    /**
     * A floating RECURRENCE-ID on a series with TZID is matched in the window zone instead of the
     * series zone: the original occurrence stays and the override shows as well (duplicate).
     */
    @Test
    void floatingRecurrenceIdOfAZonedSeriesReplacesItsOccurrence() {
        CalendarSnapshot s = expand(cal("BEGIN:VEVENT", "UID:a", "SUMMARY:A",
                "DTSTART;TZID=America/New_York:20261201T100000", "RRULE:FREQ=DAILY;COUNT=3", "END:VEVENT",
                "BEGIN:VEVENT", "UID:a", "SUMMARY:moved", "RECURRENCE-ID:20261202T100000",
                "DTSTART;TZID=America/New_York:20261202T140000", "END:VEVENT"), DEC);

        assertThat(s.events()).hasSize(3);
    }

    /** Same for a floating EXDATE on a zoned series. */
    @Test
    void floatingExdateOfAZonedSeriesRemovesItsOccurrence() {
        CalendarSnapshot s = expand(cal("BEGIN:VEVENT", "UID:a", "SUMMARY:A",
                "DTSTART;TZID=America/New_York:20261201T100000", "RRULE:FREQ=DAILY;COUNT=3",
                "EXDATE:20261202T100000", "END:VEVENT"), DEC);

        assertThat(s.events()).hasSize(2);
    }

    /**
     * Secret ICS URLs (Google "private-...", Outlook/iCloud publish links) carry the secret in the
     * path; CalendarFetchException messages embed the full URL and end up in logs and UI.
     */
    @Test
    void fetchErrorMessagesDoNotContainTheSecretPartOfThePrivateFeedUrl() {
        FakeHttp http = new FakeHttp().respond(404, "");
        IcsClient client = new IcsClient(http, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

        CalendarFetchException e = catchThrowableOfType(CalendarFetchException.class, () -> client.fetch(
                URI.create("https://calendar.google.com/calendar/ical/x%40gmail.com/private-0123456789abcdef/basic.ics?token=s3cr3t"),
                null, null, null));

        assertThat(e.getMessage()).doesNotContain("private-0123456789abcdef").doesNotContain("s3cr3t");
    }

    /** IPv4-translated (::ffff:0:0/96, RFC 2765) and local-use NAT64 (64:ff9b:1::/48, RFC 8215) embed IPv4 too. */
    @Test
    void otherIpv6FormsWithEmbeddedLoopbackAreBlocked() {
        assertThat(UrlGuard.classify(InetAddress.ofLiteral("::ffff:0:7f00:1"))).isPresent();
        assertThat(UrlGuard.classify(InetAddress.ofLiteral("64:ff9b:1::a9fe:a9fe"))).isPresent();
    }

    /** An ISO-8859-1 feed without charset parameter is decoded as UTF-8: umlauts become U+FFFD. */
    @Test
    void latin1FeedWithoutCharsetKeepsItsUmlauts() throws Exception {
        byte[] body = "BEGIN:VCALENDAR\r\nSUMMARY:Grüße\r\nEND:VCALENDAR\r\n".getBytes(StandardCharsets.ISO_8859_1);
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
                OutboundCalendarHttp http = CalendarHttps.loopback(Duration.ofSeconds(5), 10_000)) {
            Thread t = new Thread(() -> {
                try (Socket s = server.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                    String line;
                    while ((line = in.readLine()) != null && !line.isEmpty()) {
                        // request head
                    }
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/calendar\r\nContent-Length: " + body.length
                            + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(body);
                    out.flush();
                } catch (Exception ignored) {
                    // test server
                }
            });
            t.setDaemon(true);
            t.start();

            String text = http.execute(CalendarHttpRequest.get(
                    URI.create("http://127.0.0.1:" + server.getLocalPort() + "/latin1.ics"), Map.of())).body();

            assertThat(text).contains("Grüße");
        }
    }
}
