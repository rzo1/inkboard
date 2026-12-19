package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 2: end-to-end findings against the packaged WAR (tomee-embedded).
 *
 * <p>MAJOR findings always run; MINOR ones only with {@code -Dinkboard.adversary.minor=true}.
 */
class M1Adversary2IT {

    private static final String NEW_PASSWORD = "adversary2-password-1";

    private static EmbeddedInkboard server;
    private static ApiClient admin;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = server.client();
        assertThat(admin.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        assertThat(admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, NEW_PASSWORD).statusCode())
                .isEqualTo(200);
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    /**
     * MAJOR (round-1 finding 2 not fixed). {@code RequestGuardFilter} matches {@code _wadl} in the
     * <em>raw</em> query string (and {@code AuthFilter} does the same), but CXF decodes the query
     * before it looks for {@code _wadl}. {@code GET /api/admin/targets?%5Fwadl} (also
     * {@code ?_w%61dl}, {@code ?%5Fwadl&_type=json}) without any session answers 200 with the full
     * description of the admin API: every path, method and parameter of
     * {@code /admin/targets/{id}/pages/{pageId}/layout}, {@code /{id}/token}, previews, ...
     * Reproduced with curl on the real distribution.
     *
     * <p>Expected: 401/404 without a description of the API for every spelling.
     */
    @Test
    void theAdminApiDescriptionIsNotServedForAPercentEncodedWadlParameter() throws Exception {
        ApiClient anonymous = server.client();
        for (String path : new String[] {"/api/admin/targets?%5Fwadl", "/api/admin/targets?%5fwadl",
                "/api/admin/targets?_w%61dl", "/api/admin/targets?%5Fwadl&_type=json",
                "/api/admin/status?%5Fwadl"}) {
            HttpResponse<String> response = anonymous.get(path);
            assertThat(response.statusCode()).as("GET %s without a session", path).isIn(401, 404);
            assertThat(response.body()).as("body of GET %s", path)
                    .doesNotContain("<resource").doesNotContain("\"resource\"");
        }
    }

    /**
     * MINOR. Any request with an unknown charset in its {@code Content-Type}
     * ({@code GET /api/admin/session} with {@code Content-Type: text/plain; charset=x-nope}, no
     * session needed; also the Kindle endpoint) is a 500: CXF throws
     * {@code IOException: Invalid character set x-nope in request} before any JAX-RS code, Tomcat's
     * ErrorReportValve answers with an HTML page that contains the stack trace (class names of
     * {@code RequestGuardFilter}, {@code SecurityHeadersFilter}, CXF, Tomcat version), and the log gets
     * an ERROR with a stack trace. Same class of problem as round-1 finding 6 ({@code %ZZ}).
     *
     * <p>Expected: a 4xx JSON error, no stack trace in the response.
     */
    @Test
    void anUnknownCharsetIsAClientError() throws Exception {
        URI base = URI.create(server.baseUrl());
        try (Socket socket = new Socket(base.getHost(), base.getPort())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET /api/admin/session HTTP/1.1\r\nHost: " + base.getHost()
                    + "\r\nContent-Type: text/plain; charset=x-nope\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            String answer = readAll(socket.getInputStream());
            assertThat(answer).startsWith("HTTP/1.1 4");
            assertThat(answer).doesNotContain("RequestGuardFilter").doesNotContain("org.apache.cxf");
        }
    }

    /**
     * MINOR. {@code LayoutFitter} is one-way: rotating a target 0 -> 90 -> 0 (e.g. trying out the
     * other orientation in the targets form) permanently moves the default page's battery widget from
     * row 15 to row 8 of 16 (and shrinks/moves whatever did not fit), with no warning in the
     * response and no way back. Reproduced on the real distribution.
     *
     * <p>Expected: rotating back restores the layout (e.g. the fit is kept apart from the stored
     * layout, or the user confirms the lossy change).
     */
    @Test
    void rotatingBackAndForthKeepsTheLayout() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Hin und her").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = ApiClient.json(created).getString("id");
        String pageId = Json.createReader(new StringReader(admin.get("/api/admin/targets/" + id + "/pages").body()))
                .readArray().getJsonObject(0).getString("id");
        String layoutPath = "/api/admin/targets/" + id + "/pages/" + pageId + "/layout";
        JsonObject before = ApiClient.json(admin.get(layoutPath));

        assertThat(admin.put("/api/admin/targets/" + id, Json.createObjectBuilder().add("rotation", 90).build())
                .statusCode()).isEqualTo(200);
        assertThat(admin.put("/api/admin/targets/" + id, Json.createObjectBuilder().add("rotation", 0).build())
                .statusCode()).isEqualTo(200);

        JsonObject after = ApiClient.json(admin.get(layoutPath));
        assertThat(after.getJsonArray("widgets").toString())
                .as("widgets after rotating 0 -> 90 -> 0").isEqualTo(before.getJsonArray("widgets").toString());
    }

    /**
     * MINOR. Device contract: the Kindle fetch script stores {@code X-Inkboard-Tz-Posix} next to
     * the zone, and deletes a stored rule when the server sends {@code X-Inkboard-Timezone}
     * without it ({@code kindle/fetch-dashboard.sh.tmpl:725-729} in the device worktree). Kindle
     * firmware 5.x has no zoneinfo files, so without the rule the next-wakeup wrapper cannot apply
     * its DST fall-back fix: in the hour before the fall-back the stock cron-parser resolves the
     * repeated hour to the later instant and the device sleeps up to 65 min instead of 5. The
     * server's {@code CronSchedule.next} evaluates the first pass of the repeated hour, so with
     * {@code sched=1} the target is shown LATE/OFFLINE during that time. The server never sends the
     * header.
     *
     * <p>Expected: {@code X-Inkboard-Tz-Posix} with the POSIX rule of the target's zone (for
     * Europe/Berlin {@code CET-1CEST,M3.5.0,M10.5.0/3}).
     */
    @Test
    void theKindleResponseCarriesThePosixRuleOfTheTimezone() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Posix").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject target = ApiClient.json(created);
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + target.getString("id") + "/image.png?token="
                + target.getString("accessToken") + "&sched=1");
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("X-Inkboard-Timezone")).contains("Europe/Berlin");
        assertThat(image.headers().firstValue("X-Inkboard-Tz-Posix")).contains("CET-1CEST,M3.5.0,M10.5.0/3");
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        in.transferTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }
}
