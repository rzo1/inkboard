package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.calendar.http.OutboundCalendarHttp;
import dev.inkboard.calendar.testsupport.CalendarHttps;
import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.PayloadDocument;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Round-2 MINOR findings; all fixed, so they run by default. */
class Round2MinorFindingsAdversaryTest {

    private static final ExpansionWindow WINDOW =
            ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, ZoneId.of("Europe/Berlin"));

    /**
     * One invalid UTF-8 sequence anywhere (a generator that cut a title in the middle of a
     * multi-byte character) makes BodyDecoder decode the <em>whole</em> body as windows-1252: every
     * correct umlaut of the feed becomes mojibake ("GrÃ¼ÃŸe aus MÃ¼nchen"). Before the fix the same
     * feed lost one character. Expected: valid UTF-8 stays UTF-8 (fallback only for bodies that are
     * not mostly valid UTF-8, or per malformed sequence).
     */
    @Test
    void oneBrokenByteDoesNotTurnTheWholeUtf8FeedIntoMojibake() throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nSUMMARY:Grüße aus München\r\nEND:VEVENT\r\nBEGIN:VEVENT\r\nSUMMARY:Caf"
                .getBytes(StandardCharsets.UTF_8));
        body.write(0xC3); // truncated two-byte sequence
        body.write("\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n".getBytes(StandardCharsets.UTF_8));
        byte[] bytes = body.toByteArray();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread peer = Thread.ofVirtual().start(() -> {
                try (Socket socket = server.accept()) {
                    BufferedReader in = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
                    String line;
                    while ((line = in.readLine()) != null && !line.isEmpty()) {
                        // request head
                    }
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/calendar\r\nContent-Length: " + bytes.length
                            + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    out.write(bytes);
                    out.flush();
                } catch (IOException e) {
                    // test ended
                }
            });
            try (OutboundCalendarHttp http = CalendarHttps.loopback()) {
                CalendarHttpResponse response = http.execute(CalendarHttpRequest.get(
                        URI.create("http://127.0.0.1:" + server.getLocalPort() + "/feed.ics"), Map.of()));
                assertThat(response.body()).contains("Grüße aus München");
            }
            peer.join(5_000);
        }
    }

    /**
     * FeedProblem.source and PayloadDocument.source hold the full private feed URL, and both are
     * records with the generated toString, as are CalendarSnapshot and IcsFetchResult. The first
     * {@code log.warn("problems: {}", snapshot.problems())} in M2 writes the secret token of a
     * private Google/iCloud/Outlook feed to the container log ("no secrets in logs"). Expected:
     * toString of these types redacts the URL (UrlRedaction), keeping the full URL only as data.
     */
    @Test
    void problemReportsDoNotPrintThePrivateFeedUrl() {
        String url = "https://calendar.google.com/calendar/ical/x/private-s3cr3t/basic.ics";
        String ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:broken\r\nSUMMARY:no start\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";
        CalendarSnapshot snapshot = CalendarExpander.expand(
                new CalendarPayload("cal", List.of(new PayloadDocument(url, "", ics)), "", Instant.EPOCH), WINDOW);
        assertThat(snapshot.problems()).isNotEmpty();
        assertThat(snapshot.problems().toString()).doesNotContain("s3cr3t");
        assertThat(snapshot.toString()).doesNotContain("s3cr3t");
    }

    /**
     * The problem list is unbounded: a 1.6 MB feed of 50,000 broken components yields 50,001
     * FeedProblems (one per component), which M2 stores for the status page. A 10 MiB feed gives
     * about 300,000. Expected: problems are capped (e.g. first N plus "and K more").
     */
    @Test
    void problemListIsBounded() {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\n");
        for (int i = 0; i < 50_000; i++) {
            ics.append("BEGIN:VEVENT\r\nUID:e").append(i).append("\r\nBEGIN:X\r\nEND:VEVENT\r\n");
        }
        ics.append("END:VCALENDAR\r\n");
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics.toString(), WINDOW, Instant.EPOCH);
        assertThat(snapshot.problems().size()).isLessThanOrEqualTo(1000);
    }
}
