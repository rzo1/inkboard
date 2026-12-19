package dev.inkboard.calendar.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.spi.net.UrlRedaction;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundHttpException.Kind;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Decoding, credentials and error mapping of the calendar's HTTP layer, without any network. */
class HttpPrimitivesTest {

    @Test
    void failuresOfTheSharedClientAreMappedToCalendarFailures() {
        Map<Kind, Failure> expected = Map.of(Kind.BLOCKED, Failure.BLOCKED_URL, Kind.REDIRECT, Failure.REDIRECT,
                Kind.TIMEOUT, Failure.TIMEOUT, Kind.TOO_LARGE, Failure.TOO_LARGE, Kind.NETWORK, Failure.NETWORK,
                Kind.INVALID_REQUEST, Failure.NETWORK, Kind.INVALID_RESPONSE, Failure.INVALID_RESPONSE,
                Kind.INTERRUPTED, Failure.INTERRUPTED, Kind.ABORTED, Failure.NETWORK);
        assertThat(expected.keySet()).containsExactlyInAnyOrder(Kind.values());
        expected.forEach((kind, failure) -> {
            CalendarFetchException e = OutboundCalendarHttp.translate(
                    new OutboundHttpException(kind, "GET https://cal.example.org/… failed", 302, null, null));
            assertThat(e.failure()).as(kind.name()).isEqualTo(failure);
            assertThat(e.status()).isEqualTo(302);
            assertThat(e).hasMessage("GET https://cal.example.org/… failed");
        });
    }

    @Test
    void requestToStringNeverContainsPathQueryOrHeaderValues() {
        CalendarHttpRequest request = CalendarHttpRequest.get(
                URI.create("https://calendar.google.com/calendar/ical/private-abc123/basic.ics?token=s3cr3t"),
                Map.of("Authorization", "Basic c2VjcmV0"));
        assertThat(request.toString()).doesNotContain("private-abc123").doesNotContain("s3cr3t")
                .doesNotContain("c2VjcmV0");
    }

    @Test
    void redactionKeepsSchemeHostAndPortOnly() {
        assertThat(UrlRedaction.redact(URI.create("https://h.example.org:8443/a/b?c=d#e")))
                .isEqualTo("https://h.example.org:8443/…");
        assertThat(UrlRedaction.redact(URI.create("http://h.example.org/"))).isEqualTo("http://h.example.org/");
        assertThat(UrlRedaction.redact(URI.create("http://h.example.org"))).isEqualTo("http://h.example.org/");
        assertThat(UrlRedaction.redact(URI.create("http://h.example.org/?k=v"))).isEqualTo("http://h.example.org/…");
        assertThat(UrlRedaction.redact(URI.create("mailto:secret@example.org"))).isEqualTo("mailto:…");
        assertThat(UrlRedaction.redact(URI.create("relative/secret"))).isEqualTo("(relative URL)");
        assertThat(UrlRedaction.redact((URI) null)).isEqualTo("(no URL)");
        assertThat(UrlRedaction.redact("https://h.example.org/private-x?t=1")).isEqualTo("https://h.example.org/…");
        assertThat(UrlRedaction.redact("not a url with spaces")).isEqualTo("(invalid URL)");
        assertThat(UrlRedaction.redact("")).isEmpty();
    }

    @Test
    void bodyWithoutDeclaredCharsetFallsBackToWindows1252OnlyIfItIsNotUtf8() {
        String text = "BEGIN:VCALENDAR\r\nSUMMARY:Grüße – €\r\nEND:VCALENDAR\r\n";

        assertThat(BodyDecoder.decode(text.getBytes(StandardCharsets.UTF_8), "text/calendar")).isEqualTo(text);
        assertThat(BodyDecoder.decode(text.getBytes(java.nio.charset.Charset.forName("windows-1252")),
                "text/calendar")).isEqualTo(text);
        // mostly UTF-8 with one cut-off sequence: stays UTF-8, only the bad byte becomes U+FFFD
        byte[] good = "SUMMARY:Grüße\r\nSUMMARY:Caf".getBytes(StandardCharsets.UTF_8);
        byte[] mixed = java.util.Arrays.copyOf(good, good.length + 1);
        mixed[good.length] = (byte) 0xC3;
        assertThat(BodyDecoder.decode(mixed, "text/calendar")).isEqualTo("SUMMARY:Grüße\r\nSUMMARY:Caf�");
        // Latin-1 with more umlauts than accidental UTF-8 look-alikes stays windows-1252
        assertThat(BodyDecoder.decode("Ã© Grüße Öl".getBytes(java.nio.charset.Charset.forName("windows-1252")),
                "text/calendar")).isEqualTo("Ã© Grüße Öl");
        // windows-1252: an umlaut or ß right before a quote, dash or ellipsis forms a valid but implausible
        // UTF-8 sequence (C1 control, U+0180..U+036F, U+0500..U+07FF); it is no evidence for UTF-8
        java.nio.charset.Charset cp1252 = java.nio.charset.Charset.forName("windows-1252");
        for (String quoted : List.of("„Spaß“ beim Grillen", "Maß…", "Grüß– dich", "„Ö“ und „Ü“")) {
            assertThat(BodyDecoder.decode(quoted.getBytes(cp1252), "text/calendar")).as(quoted).isEqualTo(quoted);
        }
        // real UTF-8 non-Latin text is still UTF-8
        assertThat(BodyDecoder.decode("Привет – 東京 😀".getBytes(StandardCharsets.UTF_8), "text/calendar"))
                .isEqualTo("Привет – 東京 😀");
        // a declared charset is honoured even if the bytes would also be valid UTF-8
        assertThat(BodyDecoder.decode("Ã¤".getBytes(StandardCharsets.ISO_8859_1), "text/calendar; charset=ISO-8859-1"))
                .isEqualTo("Ã¤");
        // invalid UTF-8 with an explicit UTF-8 declaration stays UTF-8 (replacement characters)
        assertThat(BodyDecoder.decode(new byte[] {'a', (byte) 0xfc}, "text/calendar; charset=utf-8"))
                .isEqualTo("a�");
    }

    @Test
    void clientCanBeCreatedAndClosedWithoutNetwork() {
        try (OutboundCalendarHttp http = dev.inkboard.calendar.testsupport.CalendarHttps.loopback()) {
            assertThat(http).isNotNull();
        }
        assertThat(OutboundCalendarHttp.MAX_BODY_BYTES).isEqualTo(4L * 1024 * 1024);
        assertThat(OutboundCalendarHttp.TIMEOUT).isEqualTo(java.time.Duration.ofSeconds(30));
    }

    @Test
    void bodyIsDecodedWithTheDeclaredCharsetAndWithoutBom() {
        byte[] latin1 = "Größe".getBytes(StandardCharsets.ISO_8859_1);
        assertThat(BodyDecoder.decode(latin1, "text/calendar; charset=ISO-8859-1")).isEqualTo("Größe");
        byte[] bom = new byte[] {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'A'};
        assertThat(BodyDecoder.decode(bom, "text/plain")).isEqualTo("A");
        assertThat(BodyDecoder.decode("Müßiggang".getBytes(StandardCharsets.UTF_8), null)).isEqualTo("Müßiggang");
        assertThat(BodyDecoder.decode("x".getBytes(), "text/plain; charset=no-such-charset")).isEqualTo("x");
        assertThat(BodyDecoder.decode(new byte[0], null)).isEmpty();
    }

    @Test
    void iCalendarIsUnfoldedOnTheByteLevelSoThatSplitUmlautsSurvive() {
        byte[] summary = "SUMMARY:Größe".getBytes(StandardCharsets.UTF_8);
        // fold right after the first byte of 'ö' (0xC3 0xB6)
        int split = "SUMMARY:Gr".getBytes(StandardCharsets.UTF_8).length + 1;
        byte[] head = "BEGIN:VCALENDAR\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] folded = new byte[head.length + summary.length + 3];
        System.arraycopy(head, 0, folded, 0, head.length);
        System.arraycopy(summary, 0, folded, head.length, split);
        folded[head.length + split] = '\r';
        folded[head.length + split + 1] = '\n';
        folded[head.length + split + 2] = ' ';
        System.arraycopy(summary, split, folded, head.length + split + 3, summary.length - split);

        assertThat(BodyDecoder.decode(folded, "text/calendar")).isEqualTo("BEGIN:VCALENDAR\r\nSUMMARY:Größe");
        // other content is left alone
        assertThat(BodyDecoder.decode("<a>\r\n b</a>".getBytes(), "application/xml")).isEqualTo("<a>\r\n b</a>");
    }

    @Test
    void credentialsBuildABasicHeaderAndHideThePassword() {
        Credentials credentials = new Credentials("max.mustermann@example.org", "äpp-pässwort");

        assertThat(credentials.basicAuthorization()).isEqualTo("Basic "
                + java.util.Base64.getEncoder().encodeToString(
                        "max.mustermann@example.org:äpp-pässwort".getBytes(StandardCharsets.UTF_8)));
        assertThat(credentials.toString()).doesNotContain("pässwort").contains("***");
        assertThatThrownBy(() -> new Credentials("a:b", "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void responseHeadersAreCaseInsensitive() {
        CalendarHttpResponse response = new CalendarHttpResponse(304, URI.create("https://x.example/"),
                Map.of("ETag", List.of("\"abc\""), "Location", List.of("/y")), null);

        assertThat(response.header("etag")).isEqualTo("\"abc\"");
        assertThat(response.header("LOCATION")).isEqualTo("/y");
        assertThat(response.body()).isEmpty();
        assertThat(response.isRedirect()).isFalse();
    }

    @Test
    void statusCodesMapToFailures() {
        assertThat(CalendarFetchException.forStatus(401, "x").failure()).isEqualTo(Failure.UNAUTHORIZED);
        assertThat(CalendarFetchException.forStatus(403, "x").failure()).isEqualTo(Failure.FORBIDDEN);
        assertThat(CalendarFetchException.forStatus(404, "x").failure()).isEqualTo(Failure.NOT_FOUND);
        assertThat(CalendarFetchException.forStatus(410, "x").failure()).isEqualTo(Failure.NOT_FOUND);
        assertThat(CalendarFetchException.forStatus(500, "x")).hasMessageContaining("500")
                .extracting(CalendarFetchException::status).isEqualTo(500);
    }
}
