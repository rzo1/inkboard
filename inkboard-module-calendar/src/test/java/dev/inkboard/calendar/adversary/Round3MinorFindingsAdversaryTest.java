package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.caldav.MultistatusParser;
import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.calendar.http.OutboundCalendarHttp;
import dev.inkboard.calendar.testsupport.CalendarHttps;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.calendar.testsupport.FakeResolver;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Round-3 MINOR findings; all fixed, so they run by default. */
class Round3MinorFindingsAdversaryTest {

    /**
     * windows-1252 feed without charset whose only non-ASCII text is a German quotation
     * {@code „Spaß“}: 0x84 is one invalid UTF-8 sequence, {@code ß“} (0xDF 0x93) is a <em>valid</em>
     * two-byte sequence (U+07D3, an NKo letter). invalid (1) <= multi-byte (1), so BodyDecoder picks
     * UTF-8 and the title becomes "�Spaߓ". Any umlaut or ß directly before a closing
     * quote, ellipsis or degree sign (0x80..0xBF in windows-1252) counts as "valid UTF-8".
     * Expected: the title reads „Spaß“ (e.g. treat a body as UTF-8 only if its valid multi-byte
     * sequences clearly dominate, or decide per line/property).
     */
    @Test
    void shortWindows1252FeedWithGermanQuotesIsNotDecodedAsUtf8() throws Exception {
        Charset cp1252 = Charset.forName("windows-1252");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nSUMMARY:„Spaß“ beim Grillen\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
                .getBytes(cp1252));
        assertThat(serve(body.toByteArray())).contains("„Spaß“ beim Grillen");
    }

    /**
     * {@code UrlGuard.CheckedUrl} is a public result record with the generated toString, which
     * prints the full URI including the secret path/query of a private feed. Every other result
     * record redacts since round 2. Expected: toString uses UrlRedaction.
     */
    @Test
    void checkedUrlToStringDoesNotPrintTheSecret() throws Exception {
        UrlGuard guard = new UrlGuard(UrlGuardPolicy.DEFAULT, new FakeResolver().answer("calendar.example", "93.184.216.34"));
        UrlGuard.CheckedUrl checked = guard.check(URI.create("https://calendar.example/ical/private-s3cr3t/basic.ics"));
        assertThat(checked.toString()).doesNotContain("s3cr3t");
    }

    /**
     * A CalDAV href that cannot be parsed ends up verbatim in the FeedProblem <em>message</em>
     * ("Response with invalid href '...'"); FeedProblem.toString redacts only {@code source}, so
     * the raw href (SOGo: {@code /SOGo/dav/<login e-mail>/...}, or a full URL with path secrets)
     * reaches the log. Expected: the message does not repeat the href, or redacts it.
     */
    @Test
    void invalidHrefIsNotRepeatedInTheProblemMessage() {
        String xml = "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\"><D:response>"
                + "<D:href>https://x y.example/SOGo/dav/max.private@example.org/private-s3cr3t.ics</D:href>"
                + "<D:status>HTTP/1.1 200 OK</D:status></D:response></D:multistatus>";
        MultistatusParser.Parsed parsed = MultistatusParser.parse(xml,
                URI.create("https://mail.example.org/SOGo/dav/max/Calendar/personal/"));
        assertThat(parsed.skipped()).isNotEmpty();
        assertThat(parsed.skipped().toString()).doesNotContain("s3cr3t").doesNotContain("max.private");
    }

    private static String serve(byte[] bytes) throws Exception {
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
                peer.join(5_000);
                return response.body();
            }
        }
    }
}
