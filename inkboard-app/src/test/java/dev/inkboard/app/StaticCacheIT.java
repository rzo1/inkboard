package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * E2E: static web-app files are always revalidated by browsers and their validator changes whenever their content
 * changes (production bug 2026-12-19: Tomcat's default {@code Last-Modified} of the reproducible WAR was 1980 and its
 * weak ETag only depended on length and that mtime, so browsers kept the old web app for years).
 */
class StaticCacheIT {

    private static final List<String> STATIC = List.of("/", "/index.html", "/js/app.js", "/lib/api.js",
            "/css/app.css", "/i18n/de.json", "/editor/", "/editor/editor.js", "/pwa/sw-routes.js", "/sw.js",
            "/manifest.webmanifest", "/vendor/gridstack/gridstack-all.js");

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static EmbeddedInkboard server;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    private static HttpResponse<byte[]> get(String path, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(server.baseUrl() + path))
                .timeout(Duration.ofSeconds(20)).GET();
        if (headers.length > 0) {
            builder.headers(headers);
        }
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String sha256Etag(byte[] body) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(body);
        return "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest) + "\"";
    }

    @Test
    void staticFilesAreAlwaysRevalidatedAndCarryAStrongContentHashEtag() throws Exception {
        for (String path : STATIC) {
            HttpResponse<byte[]> response = get(path);
            System.out.println("StaticCacheIT " + path + " -> " + response.statusCode() + " " + response.headers().map());
        }
        Set<String> etags = new HashSet<>();
        for (String path : STATIC) {
            HttpResponse<byte[]> response = get(path);
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control")).as(path).hasValue("no-cache");
            assertThat(response.headers().firstValue("Last-Modified")).as(path).isEmpty();
            String etag = response.headers().firstValue("ETag").orElseThrow(() -> new AssertionError("no ETag: " + path));
            assertThat(etag).as(path).doesNotStartWith("W/").isEqualTo(sha256Etag(response.body()));
            etags.add(etag);
        }
        // "/" and "/index.html" are the same file, so are "/editor/" and "/editor/index.html" (not in the list)
        assertThat(etags).hasSize(STATIC.size() - 1);
    }

    @Test
    void aMatchingIfNoneMatchGets304AndAStaleOneTheFullFile() throws Exception {
        for (String path : List.of("/", "/js/app.js", "/lib/api.js")) {
            HttpResponse<byte[]> first = get(path);
            String etag = first.headers().firstValue("ETag").orElseThrow();

            HttpResponse<byte[]> revalidated = get(path, "If-None-Match", etag);
            assertThat(revalidated.statusCode()).as(path).isEqualTo(304);
            assertThat(revalidated.body()).as(path).isEmpty();
            assertThat(revalidated.headers().firstValue("ETag")).as(path).hasValue(etag);
            assertThat(revalidated.headers().firstValue("Cache-Control")).as(path).hasValue("no-cache");

            assertThat(get(path, "If-None-Match", "W/" + etag).statusCode()).as(path + " weak comparison").isEqualTo(304);
            assertThat(get(path, "If-None-Match", "\"other\", " + etag).statusCode()).as(path + " list").isEqualTo(304);

            // what browsers cached before the fix: Tomcat's weak length/mtime ETag and the 1980 Last-Modified
            HttpResponse<byte[]> stale = get(path, "If-None-Match", "W/\"" + first.body().length + "-318211200000\"",
                    "If-Modified-Since", "Fri, 01 Feb 1980 00:00:00 GMT");
            assertThat(stale.statusCode()).as(path).isEqualTo(200);
            assertThat(stale.body()).as(path).isEqualTo(first.body());

            HttpResponse<byte[]> sinceOnly = get(path, "If-Modified-Since", "Fri, 01 Feb 2999 00:00:00 GMT");
            assertThat(sinceOnly.statusCode()).as(path + " If-Modified-Since is ignored").isEqualTo(200);
        }
    }

    @Test
    void aRangeIsOnlyPartialWhenIfRangeNamesTheCurrentContent() throws Exception {
        HttpResponse<byte[]> full = get("/js/app.js");
        String etag = full.headers().firstValue("ETag").orElseThrow();

        HttpResponse<byte[]> current = get("/js/app.js", "Range", "bytes=0-9", "If-Range", etag);
        assertThat(current.statusCode()).isEqualTo(206);
        assertThat(current.body()).hasSize(10);

        HttpResponse<byte[]> stale = get("/js/app.js", "Range", "bytes=0-9",
                "If-Range", "W/\"" + full.body().length + "-318211200000\"");
        assertThat(stale.statusCode()).isEqualTo(200);
        assertThat(stale.body()).isEqualTo(full.body());

        HttpResponse<byte[]> byDate = get("/js/app.js", "Range", "bytes=0-9", "If-Range", "Fri, 01 Feb 1980 00:00:00 GMT");
        assertThat(byDate.statusCode()).isEqualTo(200);
    }

    @Test
    void theAppShellNamesNoContentVersionedUrls() throws Exception {
        String shell = new String(get("/").body(), StandardCharsets.UTF_8);
        // nothing is content-versioned (no "?v=" or hashed file names), so nothing may be cached for long
        assertThat(shell).doesNotContain("?v=");
    }

    @Test
    void protectedFilesStayUnreachableAndUnhashed() throws Exception {
        for (String path : List.of("/WEB-INF/web.xml", "/META-INF/MANIFEST.MF", "/WEB-INF/resources.xml")) {
            HttpResponse<byte[]> response = get(path, "If-None-Match", "*");
            assertThat(response.statusCode()).as(path).isEqualTo(404);
            assertThat(response.headers().firstValue("ETag")).as(path).isEmpty();
        }
    }

    @Test
    void theApiAndHealthAreLeftAlone() throws Exception {
        for (String path : List.of("/health/live", "/api/admin/session")) {
            HttpResponse<byte[]> response = get(path);
            assertThat(response.headers().firstValue("ETag")).as(path).isEmpty();
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).as(path).isNotEqualTo("no-cache");
        }
    }
}
