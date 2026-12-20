package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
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

    private static final List<String> STATIC = List.of("/", "/index.html", "/ui/core/router.js", "/lib/api.js",
            "/ui/shell.css", "/ui/messages/common.en.json", "/editor/", "/editor/editor.js", "/pwa/sw-routes.js", "/sw.js",
            "/manifest.webmanifest", "/vendor/gridstack/gridstack-all.js", "/ui/", "/ui/app.js",
            "/ui/messages/common.de.json");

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
        for (String path : List.of("/", "/ui/app.js", "/lib/api.js")) {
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
        HttpResponse<byte[]> full = get("/ui/app.js");
        String etag = full.headers().firstValue("ETag").orElseThrow();

        HttpResponse<byte[]> current = get("/ui/app.js", "Range", "bytes=0-9", "If-Range", etag);
        assertThat(current.statusCode()).isEqualTo(206);
        assertThat(current.body()).hasSize(10);

        HttpResponse<byte[]> stale = get("/ui/app.js", "Range", "bytes=0-9",
                "If-Range", "W/\"" + full.body().length + "-318211200000\"");
        assertThat(stale.statusCode()).isEqualTo(200);
        assertThat(stale.body()).isEqualTo(full.body());

        HttpResponse<byte[]> byDate = get("/ui/app.js", "Range", "bytes=0-9", "If-Range", "Fri, 01 Feb 1980 00:00:00 GMT");
        assertThat(byDate.statusCode()).isEqualTo(200);
    }

    private static byte[] gunzip(byte[] body) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return in.readAllBytes();
        }
    }

    @Test
    void textFilesAreGzippedForClientsThatAcceptItAndKeepTheirContentHashAsAWeakEtag() throws Exception {
        for (String path : List.of("/ui/app.js", "/ui/components.css", "/vendor/bootstrap/css/bootstrap.min.css",
                "/ui/core/router.js", "/ui/messages/common.de.json", "/vendor/bootstrap-icons/sprite.svg", "/")) {
            HttpResponse<byte[]> plain = get(path);
            HttpResponse<byte[]> zipped = get(path, "Accept-Encoding", "gzip, deflate, br");
            assertThat(zipped.statusCode()).as(path).isEqualTo(200);
            assertThat(zipped.headers().firstValue("Content-Encoding")).as(path).hasValue("gzip");
            byte[] content = gunzip(zipped.body());
            assertThat(content).as(path).isEqualTo(plain.body());
            assertThat(zipped.body().length).as(path + " is smaller").isLessThan(content.length);
            String strong = sha256Etag(content);
            // Tomcat does not compress responses with a strong ETag: the same content hash goes out weak
            assertThat(zipped.headers().firstValue("ETag")).as(path).hasValue("W/" + strong);
            assertThat(plain.headers().firstValue("ETag")).as(path).hasValue(strong);
            assertThat(zipped.headers().firstValue("Cache-Control")).as(path).hasValue("no-cache");
            assertThat(zipped.headers().firstValue("Last-Modified")).as(path).isEmpty();
            for (HttpResponse<byte[]> r : List.of(plain, zipped)) {
                List<String> vary = r.headers().allValues("Vary").stream()
                        .flatMap(v -> List.of(v.split(",")).stream()).map(String::trim).map(String::toLowerCase).toList();
                assertThat(vary).as(path + " Vary").containsOnlyOnce("accept-encoding");
            }

            // revalidation works with either validator, also across encodings (weak comparison)
            for (String validator : List.of("W/" + strong, strong)) {
                HttpResponse<byte[]> revalidated = get(path, "Accept-Encoding", "gzip", "If-None-Match", validator);
                assertThat(revalidated.statusCode()).as(path + " " + validator).isEqualTo(304);
                assertThat(revalidated.headers().firstValue("ETag")).as(path).hasValue("W/" + strong);
                assertThat(get(path, "If-None-Match", validator).statusCode()).as(path).isEqualTo(304);
            }
        }
    }

    @Test
    void filesBelowTheConnectorsMinimumSizeAreSentAsIsWithTheWeakEtag() throws Exception {
        // a text file below Tomcat's compressionMinSize (2048 bytes) is not compressed and still revalidates
        String path = "/ui/theme-init.js";
        HttpResponse<byte[]> small = get(path, "Accept-Encoding", "gzip");
        assertThat(small.statusCode()).isEqualTo(200);
        assertThat(small.body().length).as(path + " must stay a small file for this test").isLessThan(2048);
        assertThat(small.headers().firstValue("Content-Encoding")).isEmpty();
        String strong = sha256Etag(small.body());
        assertThat(small.headers().firstValue("ETag")).hasValue("W/" + strong);
        assertThat(get(path, "Accept-Encoding", "gzip", "If-None-Match", strong).statusCode()).isEqualTo(304);
    }

    @Test
    void binaryFilesAndClientsWithoutGzipStayUncompressedWithStrongEtags() throws Exception {
        HttpResponse<byte[]> png = get("/icons/icon-192.png", "Accept-Encoding", "gzip");
        assertThat(png.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(png.headers().firstValue("ETag").orElseThrow()).doesNotStartWith("W/").isEqualTo(sha256Etag(png.body()));

        HttpResponse<byte[]> refused = get("/ui/app.js", "Accept-Encoding", "gzip;q=0, identity");
        assertThat(refused.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(refused.headers().firstValue("ETag").orElseThrow()).doesNotStartWith("W/");
    }

    @Test
    void aRangeOfACompressedTypeIsAnsweredWithTheWholeFileWhenGzipIsAccepted() throws Exception {
        HttpResponse<byte[]> full = get("/ui/app.js");
        HttpResponse<byte[]> ranged = get("/ui/app.js", "Accept-Encoding", "gzip", "Range", "bytes=0-9");
        assertThat(ranged.statusCode()).isEqualTo(200);
        assertThat(ranged.headers().firstValue("Content-Range")).isEmpty();
        assertThat(gunzip(ranged.body())).isEqualTo(full.body());
    }

    private static String sha256Base64(String text) throws Exception {
        return Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String version(byte[] body) throws Exception {
        return sha256Etag(body).replace("\"", "").substring(0, 12);
    }

    private static String between(String text, String start, String end) {
        int from = text.indexOf(start);
        assertThat(from).as("missing " + start).isNotNegative();
        from += start.length();
        return text.substring(from, text.indexOf(end, from));
    }

    /**
     * Production bug 2026-12-20: after the deploy of 1.0.0 Safari reused a stale editor/playlist-model.js from its
     * module cache (no-cache and the ETag did not help), so the new sections/devices/playlist.js failed with
     * "Importing binding name 'validateEntry' is not found" and the devices list showed "Unerwarteter Fehler". Every
     * page that loads modules now maps each module to a content-versioned URL.
     */
    @Test
    void thePagesMapEveryModuleToAContentVersionedUrl() throws Exception {
        for (String page : List.of("/", "/editor/")) {
            HttpResponse<byte[]> response = get(page);
            String html = new String(response.body(), StandardCharsets.UTF_8);
            String map = between(html, "<script type=\"importmap\">", "</script>");
            // before every other script of the page
            assertThat(html.indexOf("<script type=\"importmap\">")).as(page).isEqualTo(html.indexOf("<script"));
            // the CSP allows exactly this inline script by its hash; no 'unsafe-inline'
            String csp = response.headers().firstValue("Content-Security-Policy").orElseThrow();
            assertThat(csp).as(page).contains("script-src 'self' 'sha256-" + sha256Base64(map) + "'")
                    .doesNotContain("unsafe-inline").contains("frame-ancestors 'none'");
            assertThat(response.headers().firstValue("X-Frame-Options")).as(page).hasValue("DENY");
            String build = response.headers().firstValue("X-Inkboard-Build").orElseThrow();
            assertThat(html).as(page).contains("<meta name=\"inkboard-build\" content=\"" + build + "\">");

            jakarta.json.JsonObject imports;
            try (jakarta.json.JsonReader reader = jakarta.json.Json.createReader(new java.io.StringReader(map))) {
                imports = reader.readObject().getJsonObject("imports");
            }
            for (String module : List.of("/ui/app.js", "/ui/sections/devices.js", "/ui/sections/devices/playlist.js",
                    "/editor/playlist-model.js", "/lib/api.js", "/editor/editor.js")) {
                byte[] content = get(module).body();
                String versioned = module + "?v=" + version(content);
                assertThat(imports.getString(module)).as(page + " " + module).isEqualTo(versioned);
                // the versioned URL serves the same file with the same validators
                HttpResponse<byte[]> byVersion = get(versioned);
                assertThat(byVersion.statusCode()).as(versioned).isEqualTo(200);
                assertThat(byVersion.body()).as(versioned).isEqualTo(content);
                assertThat(byVersion.headers().firstValue("Cache-Control")).as(versioned).hasValue("no-cache");
                assertThat(byVersion.headers().firstValue("ETag")).as(versioned).hasValue(sha256Etag(content));
            }
            assertThat(imports.keySet()).as(page).noneMatch(k -> k.startsWith("/vendor/") || k.contains("/tests/")
                    || k.startsWith("/WEB-INF/"));
        }
        String index = new String(get("/").body(), StandardCharsets.UTF_8);
        assertThat(index).contains("<script type=\"module\" src=\"/ui/app.js?v=" + version(get("/ui/app.js").body()) + "\">");
        String editor = new String(get("/editor/").body(), StandardCharsets.UTF_8);
        assertThat(editor).contains("<script type=\"module\" src=\"editor.js?v=" + version(get("/editor/editor.js").body()) + "\">");
        // the build id is the same on every page and answers a HEAD (the client's "new version?" check)
        HttpResponse<Void> head = HTTP.send(HttpRequest.newBuilder(URI.create(server.baseUrl() + "/"))
                .timeout(Duration.ofSeconds(20)).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.discarding());
        assertThat(head.statusCode()).isEqualTo(200);
        assertThat(head.headers().firstValue("X-Inkboard-Build")).isEqualTo(get("/editor/").headers().firstValue("X-Inkboard-Build"));
    }

    @Test
    void aModuleUrlOfAnotherReleaseIsNotFoundInsteadOfServingNewContentUnderIt() throws Exception {
        HttpResponse<byte[]> stale = get("/editor/playlist-model.js?v=OldRelease01");
        assertThat(stale.statusCode()).isEqualTo(404);
        assertThat(stale.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(stale.headers().firstValue("ETag")).isEmpty();
        // without a version (mock-mode checks, the service worker's precache) the file is served as before
        assertThat(get("/editor/playlist-model.js").statusCode()).isEqualTo(200);
        // the parameter means nothing for files that are no modules
        assertThat(get("/ui/shell.css?v=anything").statusCode()).isEqualTo(200);
    }

    @Test
    void pagesWithoutModulesAreServedAsTheyAre() throws Exception {
        HttpResponse<byte[]> redirect = get("/ui/");
        String html = new String(redirect.body(), StandardCharsets.UTF_8);
        assertThat(html).doesNotContain("importmap").doesNotContain("?v=");
        assertThat(redirect.headers().firstValue("Content-Security-Policy").orElseThrow()).doesNotContain("script-src");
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
