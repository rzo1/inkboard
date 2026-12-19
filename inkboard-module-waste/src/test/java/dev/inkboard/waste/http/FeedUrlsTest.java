package dev.inkboard.waste.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;

class FeedUrlsTest {

    private static String parse(String text) {
        StringBuilder problem = new StringBuilder();
        return FeedUrls.parse(text, problem).map(URI::toString).orElse("problem: " + problem);
    }

    @Test
    void webcalBecomesHttpsAndOtherSchemesAreRefused() {
        assertThat(parse("webcal://abfall.example/ical/123.ics")).isEqualTo("https://abfall.example/ical/123.ics");
        assertThat(parse(" https://abfall.example/a.ics?street=1 ")).isEqualTo("https://abfall.example/a.ics?street=1");
        assertThat(parse("http://abfall.example/a.ics")).isEqualTo("http://abfall.example/a.ics");
        assertThat(parse("ftp://abfall.example/a.ics")).startsWith("problem:");
        assertThat(parse("file:///etc/passwd")).startsWith("problem:");
        assertThat(parse("https://user:pw@abfall.example/a.ics")).startsWith("problem:");
        assertThat(parse("https:///a.ics")).startsWith("problem:");
        assertThat(parse("")).startsWith("problem:");
        assertThat(parse(null)).startsWith("problem:");
        assertThat(parse("https://abfall.example/" + "a".repeat(FeedUrls.MAX_LENGTH))).startsWith("problem:");
    }

    @Test
    void sameOriginComparesSchemeHostAndPort() {
        URI a = URI.create("https://abfall.example/a.ics");
        assertThat(FeedUrls.sameOrigin(a, URI.create("https://ABFALL.example:443/b.ics"))).isTrue();
        assertThat(FeedUrls.sameOrigin(a, URI.create("http://abfall.example/a.ics"))).isFalse();
        assertThat(FeedUrls.sameOrigin(a, URI.create("https://abfall.example:8443/a.ics"))).isFalse();
        assertThat(FeedUrls.sameOrigin(a, URI.create("https://evil.example/a.ics"))).isFalse();
    }
}
