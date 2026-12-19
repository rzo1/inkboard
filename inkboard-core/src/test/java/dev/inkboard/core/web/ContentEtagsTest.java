package dev.inkboard.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Strong content ETags of the static web-app files. */
class ContentEtagsTest {

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void sameLengthDifferentContentGivesDifferentEtags() {
        // what Tomcat's W/"<length>-<mtime>" could not tell apart (same length, same 1980 mtime)
        String a = ContentEtags.of(bytes("export const VERSION = 1;"));
        String b = ContentEtags.of(bytes("export const VERSION = 2;"));

        assertThat(a).isNotEqualTo(b);
        assertThat(a).startsWith("\"").endsWith("\"").doesNotStartWith("W/");
        assertThat(ContentEtags.of(bytes("export const VERSION = 1;"))).isEqualTo(a);
    }

    @Test
    void theEtagIsTheBase64UrlSha256OfTheContent() {
        // SHA-256 of the empty input: e3b0c442 98fc1c14 ...
        assertThat(ContentEtags.of(new byte[0])).isEqualTo("\"47DEQpj8HBSa-_TImW-5JCeuQeRkm5NMpJWZG3hSuFU\"");
    }

    @Test
    void computedOncePerPathAndOnlyForExistingFiles() {
        Map<String, String> files = Map.of("/js/app.js", "one", "/lib/api.js", "two");
        AtomicInteger opened = new AtomicInteger();
        ContentEtags etags = ContentEtags.from(path -> {
            opened.incrementAndGet();
            String content = files.get(path);
            return content == null ? null : (InputStream) new ByteArrayInputStream(bytes(content));
        });

        String app = etags.etag("/js/app.js").orElseThrow();
        assertThat(etags.etag("/js/app.js")).hasValue(app);
        assertThat(etags.etag("/lib/api.js")).hasValueSatisfying(api -> assertThat(api).isNotEqualTo(app));
        assertThat(etags.etag("/missing.js")).isEmpty();
        assertThat(etags.etag("/missing.js")).isEmpty();

        assertThat(app).isEqualTo(ContentEtags.of(bytes("one")));
        assertThat(opened).hasValue(4); // app once, api once, missing twice (misses are not cached)
    }

    @Test
    void ifNoneMatchComparesWeaklyAndAcceptsListsAndStar() {
        String etag = ContentEtags.of(bytes("x"));

        assertThat(ContentEtags.noneMatchHits(etag, etag)).isTrue();
        assertThat(ContentEtags.noneMatchHits("W/" + etag, etag)).isTrue();
        assertThat(ContentEtags.noneMatchHits("\"a\", " + etag + " ,\"b\"", etag)).isTrue();
        assertThat(ContentEtags.noneMatchHits("*", etag)).isTrue();

        assertThat(ContentEtags.noneMatchHits(null, etag)).isFalse();
        assertThat(ContentEtags.noneMatchHits("W/\"1-318211200000\"", etag)).isFalse();
        assertThat(ContentEtags.noneMatchHits(ContentEtags.of(bytes("y")), etag)).isFalse();
        assertThat(ContentEtags.noneMatchHits("", etag)).isFalse();
    }
}
