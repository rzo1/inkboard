package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 1: end-to-end findings against the packaged WAR (tomee-embedded).
 *
 * <p>MAJOR findings run always; the MINOR ones too since they were fixed (opt-in removed).
 */
class M1AdversaryIT {

    private static final String NEW_PASSWORD = "adversary-password-1";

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
     * MAJOR. {@code AuthFilter} is meant to be "default refuse" and explicitly tries to block CXF's
     * generated WADL ({@code query.contains("_wadl")} -> 404), but CXF's WADL generator answers
     * before it: {@code GET /api/admin/targets?_wadl} without any session returns 200 with the full
     * description of the admin API (every path, method, query parameter; same for
     * {@code /api/admin/status?_wadl}, ...). Reproduced on the real distribution with curl. The
     * existing check in HealthIT only probes {@code /api?_wadl}.
     */
    @Test
    void theAdminApiDescriptionIsNotServedWithoutASession() throws Exception {
        ApiClient anonymous = server.client();
        for (String path : new String[] {"/api/admin/targets?_wadl", "/api/admin/status?_wadl",
                "/api/admin/targets?_wadl&_type=json", "/api/targets/x/image.png?_wadl"}) {
            HttpResponse<String> response = anonymous.get(path);
            assertThat(response.statusCode()).as("GET %s without a session", path).isIn(401, 404);
            assertThat(response.body()).as("body of GET %s", path).doesNotContain("<resource");
        }
    }

    /**
     * MAJOR. {@code JsonBodies.MAX_BYTES} (1 MiB) is checked only after JAX-RS has read the whole
     * request body into a {@code byte[]}. The login endpoint needs no session (any CSRF header
     * value is accepted), so any client on the LAN can make the server buffer up to CXF's own 1 GiB
     * limit per request. Reproduced on the real distribution: one unauthenticated 1.5 GB POST to
     * {@code /api/admin/login} grew the server from 435 MB to 3.5 GB RSS; with {@code -Xmx384m}
     * a 400 MB POST ends in {@code java.lang.OutOfMemoryError: Java heap space}
     * (ByteArrayOutputStream.ensureCapacity).
     *
     * <p>Expected: the size limit is enforced while reading (or from Content-Length up front), so a
     * client that announces 64 MiB and has sent 2 MiB already gets its 413 (or another 4xx) without
     * the server waiting for, and buffering, the rest.
     */
    @Test
    void anOversizedLoginBodyIsRefusedWithoutBufferingIt() throws Exception {
        URI base = URI.create(server.baseUrl());
        try (Socket socket = new Socket(base.getHost(), base.getPort())) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            String head = "POST /api/admin/login HTTP/1.1\r\n"
                    + "Host: " + base.getHost() + ":" + base.getPort() + "\r\n"
                    + "Content-Type: application/json\r\n"
                    + "X-CSRF-Token: x\r\n"
                    + "Content-Length: " + (64 * 1024 * 1024) + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = new byte[64 * 1024];
            Arrays.fill(chunk, (byte) ' ');
            try {
                for (int i = 0; i < 32; i++) {
                    out.write(chunk);
                }
                out.flush();
            } catch (java.io.IOException closedEarly) {
                // the server may close the connection once it has refused the body: fine
            }
            // ... and now the client stalls: a bounded reader has answered already
            String statusLine;
            try {
                statusLine = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                        StandardCharsets.US_ASCII)).readLine();
            } catch (SocketTimeoutException e) {
                statusLine = "no answer within 10 s (the server is still reading the 64 MiB body)";
            }
            assertThat(statusLine).as("answer to a login request that announces a 64 MiB body")
                    .startsWith("HTTP/1.1 4");
        }
    }

    /**
     * MINOR. A malformed percent escape in the Kindle URL's query
     * ({@code ?token=...&battery=%ZZ}) is a 500 {@code internal_error} with an ERROR stack trace
     * ("Invalid URL encoding") in the server log. The endpoint is unauthenticated, so any client can
     * fill the log with stack traces; it is a client error. Expected: 400, no ERROR log entry.
     */
    @Test
    void aMalformedQueryOnTheKindleEndpointIsAClientError() throws Exception {
        // java.net.URI refuses the malformed escape, so the request line is written by hand
        URI base = URI.create(server.baseUrl());
        try (Socket socket = new Socket(base.getHost(), base.getPort())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET /api/targets/00000000-0000-4000-8000-000000000000/image.png"
                    + "?token=x&battery=%ZZ HTTP/1.1\r\nHost: " + base.getHost() + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            String statusLine = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.US_ASCII)).readLine();
            assertThat(statusLine).startsWith("HTTP/1.1 4");
        }
    }

    /**
     * MINOR. Changing a target's geometry (rotation 0 -> 90: 16 rows become 9) keeps the widgets that
     * no longer fit: the layout JSON then contains widgets outside its own {@code grid}, the
     * renderer silently drops them from the Kindle image (the default page's battery widget at row
     * 15 disappears), and the next editor save of that page is refused with "outside of the grid"
     * for widgets the user did not touch. Expected: the target update is refused or the layouts are
     * kept consistent (every widget inside the grid the server reports).
     */
    @Test
    void changingTheRotationNeverLeavesWidgetsOutsideTheGrid() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Drehbar").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = ApiClient.json(created).getString("id");
        String pageId = Json.createReader(new java.io.StringReader(admin.get("/api/admin/targets/" + id + "/pages")
                .body())).readArray().getJsonObject(0).getString("id");

        HttpResponse<String> rotated = admin.put("/api/admin/targets/" + id,
                Json.createObjectBuilder().add("rotation", 90).build());
        if (rotated.statusCode() >= 400) {
            return; // refusing the change is an acceptable answer
        }
        JsonObject layout = ApiClient.json(admin.get("/api/admin/targets/" + id + "/pages/" + pageId + "/layout"));
        int rows = layout.getJsonObject("grid").getInt("rows");
        for (JsonValue value : layout.getJsonArray("widgets")) {
            JsonObject widget = value.asJsonObject();
            assertThat(widget.getInt("y") + widget.getInt("h"))
                    .as("bottom of widget %s (%s) vs. %d rows", widget.getString("id"), widget.getString("type"), rows)
                    .isLessThanOrEqualTo(rows);
            assertThat(widget.getInt("x") + widget.getInt("w")).isLessThanOrEqualTo(12);
        }
    }

    /**
     * MINOR. iOS home-screen web clip: {@code <link rel="apple-touch-icon" href="icons/icon.svg">}.
     * Safari does not use SVG touch icons, so "Add to Home Screen" on the iPhone gets a generic
     * icon; the manifest also only has an SVG icon. Expected: a PNG apple-touch-icon (180x180).
     */
    @Test
    void theIosTouchIconIsAPng() throws Exception {
        String index = server.get("/").body();
        java.util.regex.Matcher link = java.util.regex.Pattern
                .compile("<link[^>]*rel=\"apple-touch-icon\"[^>]*href=\"([^\"]+)\"").matcher(index);
        assertThat(link.find()).as("apple-touch-icon link in index.html").isTrue();
        assertThat(link.group(1)).endsWith(".png");
    }
}
