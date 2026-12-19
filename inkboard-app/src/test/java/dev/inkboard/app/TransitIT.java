package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * M5 end to end: a provider pointing to a loopback EFA stub (recorded Lauffen departures shifted to "now"), a commute
 * whose window covers the current time, a page with the departures widget. The Kindle PNG shows the board, the
 * refresh hint and schedule are denser inside the window than outside, secrets never come back, the stop search
 * works through the REST API, and the JVM-wide resolver guard is active in the server JVM.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TransitIT {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** Recording time of the departures fixture (Monday 06:25 Berlin). */
    private static final Instant RECORDED = Instant.parse("2026-12-07T05:25:00Z");
    private static final Pattern TIMESTAMP = Pattern.compile("\"(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z)\"");
    private static final AtomicInteger DEPARTURE_REQUESTS = new AtomicInteger();

    private static HttpServer stub;
    private static String departuresJson;
    private static String stopsJson;
    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String providerId;
    private static String commuteId;
    private static String targetId;
    private static String token;
    private static String personId;

    @BeforeAll
    static void start() throws Exception {
        departuresJson = resource("/transit/efa-bw-dm-lauffen-bahnhof-mon-0630.json");
        stopsJson = resource("/transit/efa-bw-stopfinder-lauffen.json");
        stub = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stub.createContext("/nvbw/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body;
            if (path.endsWith("XML_DM_REQUEST")) {
                DEPARTURE_REQUESTS.incrementAndGet();
                body = shiftedToNow(departuresJson);
            } else if (path.endsWith("XML_STOPFINDER_REQUEST")) {
                body = stopsJson;
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        stub.start();
        System.setProperty("inkboard.outbound.allow.loopback", "true");
        server = EmbeddedInkboard.start();
        admin = PersonsIT.loggedIn(server);
    }

    @AfterAll
    static void stop() {
        try {
            if (server != null) {
                server.close();
            }
        } finally {
            System.clearProperty("inkboard.outbound.allow.loopback");
            if (stub != null) {
                stub.stop(0);
            }
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = TransitIT.class.getResourceAsStream(name)) {
            assertThat(in).as(name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The recorded departures moved so that the recording time is now (so they lie ahead of the clock). */
    static String shiftedToNow(String json) {
        Duration shift = Duration.between(RECORDED, Instant.now());
        Matcher matcher = TIMESTAMP.matcher(json);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, "\"" + Instant.parse(matcher.group(1)).plus(shift).toString()
                    .replaceAll("\\.\\d+Z$", "Z") + "\"");
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String hhmm(LocalTime time) {
        return time.format(DateTimeFormatter.ofPattern("HH:mm"));
    }

    @Test
    @Order(1)
    void aProviderWithSecretsIsStoredButTheSecretsNeverComeBack() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/transit/providers", Json.createObjectBuilder()
                .add("name", "EFA Stub").add("kind", "efa")
                .add("baseUrl", "http://127.0.0.1:" + stub.getAddress().getPort() + "/nvbw")
                .add("apiKeyHeader", "X-Api-Key").add("apiKey", "an-e2e-transit-key").build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject provider = ApiClient.json(created);
        providerId = provider.getString("id");
        assertThat(provider.getBoolean("hasApiKey")).isTrue();
        assertThat(created.body()).doesNotContain("an-e2e-transit-key");
        assertThat(admin.get("/api/admin/transit/providers").body()).doesNotContain("an-e2e-transit-key")
                .contains("efa-bw");

        HttpResponse<String> metadata = admin.post("/api/admin/transit/providers", Json.createObjectBuilder()
                .add("name", "Evil").add("kind", "efa").add("baseUrl", "file:///etc").build());
        assertThat(metadata.statusCode()).isEqualTo(400);
        assertThat(server.client().get("/api/admin/transit/providers").statusCode()).isEqualTo(401);
    }

    @Test
    @Order(2)
    void stopSearchGoesThroughTheProvider() throws Exception {
        HttpResponse<String> stops = admin.get("/api/admin/transit/providers/" + providerId + "/stops?q="
                + URLEncoder.encode("Lauffen", StandardCharsets.UTF_8));
        assertThat(stops.statusCode()).as(stops.body()).isEqualTo(200);
        assertThat(stops.body()).contains("de:08125:1438");
        assertThat(admin.get("/api/admin/transit/providers/" + providerId + "/stops?q=La").statusCode())
                .isEqualTo(400);
    }

    @Test
    @Order(3)
    void aCommuteInsideItsWindowAppearsOnTheKindleImage() throws Exception {
        personId = ApiClient.json(admin.post("/api/admin/persons", Json.createObjectBuilder().add("name", "Anna")
                .build())).getString("id");
        LocalTime now = LocalTime.now(BERLIN);
        HttpResponse<String> commute = admin.post("/api/admin/transit/commutes", Json.createObjectBuilder()
                .add("name", "Zur Arbeit").add("personIds", Json.createArrayBuilder().add(personId))
                .add("providerId", providerId).add("stopId", "de:08125:1438")
                .add("stopName", "Lauffen (Neckar), Bahnhof").add("walkingMinutes", 0).add("maxRows", 5)
                .add("refreshMinutes", 2).add("leadMinutes", 0)
                .add("windows", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("days", Json.createArrayBuilder().add("MON").add("TUE").add("WED").add("THU").add("FRI")
                                .add("SAT").add("SUN"))
                        .add("start", hhmm(now.minusMinutes(30))).add("end", hhmm(now.plusMinutes(90)))))
                .build());
        assertThat(commute.statusCode()).as(commute.body()).isEqualTo(201);
        commuteId = ApiClient.json(commute).getString("id");
        assertThat(ApiClient.json(commute).getBoolean("active")).isTrue();

        // the M5 setting this test was written for: every 5 minutes around the clock (M9 defaults: 30 min, quiet hours)
        JsonObject target = ApiClient.json(admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").add("refreshSeconds", 300).addNull("quietHours").build()));
        targetId = target.getString("id");
        token = target.getString("accessToken");
        assertThat(target.getInt("refreshSeconds")).isEqualTo(300);
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Morgens")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "transit.departures").add("x", 0).add("y", 0).add("w", 12).add("h", 8)
                        .add("config", Json.createObjectBuilder().add("style", "large"))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);

        // the live preview fetches now and fills the cache the renderer reads
        JsonObject preview = ApiClient.json(admin.post("/api/admin/transit/commutes/" + commuteId + "/preview",
                null));
        assertThat(preview.isNull("error")).as(preview.toString()).isTrue();
        JsonArray departures = preview.getJsonArray("departures");
        assertThat(departures).hasSize(5);
        assertThat(departures.getJsonObject(0).getString("leave")).isEqualTo("LEAVE_IN");
        assertThat(DEPARTURE_REQUESTS.get()).isGreaterThanOrEqualTo(1);

        HttpResponse<byte[]> image = kindle();
        PngInfo info = PngInfo.of(image.body());
        assertThat(info.width()).isEqualTo(1072);
        assertThat(info.grays()).hasSizeLessThanOrEqualTo(16);
        BufferedImage png = ImageIO.read(new ByteArrayInputStream(image.body()));
        int inkedRows = 0;
        for (int y = 0; y < 1300; y++) {
            for (int x = 0; x < 1072; x++) {
                if (png.getRaster().getSample(x, y, 0) < 100) {
                    inkedRows++;
                    break;
                }
            }
        }
        // header + 5 large rows + attribution, not just a "loading" line
        assertThat(inkedRows).isGreaterThan(150);

        // inside the window: refresh every 2 min instead of the target's 5 min
        assertThat(image.headers().firstValue("X-Inkboard-Refresh")).hasValue("120");
        String schedule = image.headers().firstValue("X-Inkboard-Schedule").orElseThrow();
        assertThat(schedule.split(";")).hasSizeBetween(2, 16);
        assertThat(schedule).startsWith("*/5 * * * *");
    }

    @Test
    @Order(4)
    void outsideTheWindowTheRefreshIsSparseAgain() throws Exception {
        String denseSchedule = kindle().headers().firstValue("X-Inkboard-Schedule").orElseThrow();
        LocalTime now = LocalTime.now(BERLIN);
        HttpResponse<String> moved = admin.put("/api/admin/transit/commutes/" + commuteId, Json.createObjectBuilder()
                .add("version", commuteVersion())
                .add("windows", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("days", Json.createArrayBuilder().add("MON"))
                        .add("start", hhmm(now.plusHours(3))).add("end", hhmm(now.plusHours(4)))))
                .build());
        assertThat(moved.statusCode()).as(moved.body()).isEqualTo(200);
        assertThat(ApiClient.json(moved).getBoolean("active")).isFalse();

        HttpResponse<byte[]> image = kindle();
        assertThat(image.headers().firstValue("X-Inkboard-Refresh")).hasValue("300");
        String schedule = image.headers().firstValue("X-Inkboard-Schedule").orElseThrow();
        assertThat(schedule).startsWith("*/5 * * * *").isNotEqualTo(denseSchedule);
        assertThat(PngInfo.of(image.body()).grays()).hasSizeLessThanOrEqualTo(16);

        // with the commute disabled, nothing asks for dense refreshes: the baseline alone
        assertThat(admin.put("/api/admin/transit/commutes/" + commuteId, Json.createObjectBuilder()
                .add("version", commuteVersion()).add("enabled", false).build()).statusCode()).isEqualTo(200);
        assertThat(kindle().headers().firstValue("X-Inkboard-Schedule")).hasValue("*/5 * * * *");
    }

    /** The commute's current optimistic version (sent back with every PUT). */
    private int commuteVersion() throws Exception {
        return ApiClient.json(admin.get("/api/admin/transit/commutes/" + commuteId)).getInt("version");
    }

    @Test
    @Order(5)
    void statusPersonDeletionAndCleanup() throws Exception {
        JsonObject status = ApiClient.json(admin.get("/api/admin/transit/status"));
        assertThat(status.getBoolean("resolverGuard")).as("inkboard-resolver.jar on the JVM class path").isTrue();
        assertThat(status.getJsonArray("providers").toString()).contains(providerId, "lastSuccess");
        assertThat(server.output()).contains("Outbound resolver guard active");

        JsonObject usage = ApiClient.json(admin.get("/api/admin/persons/" + personId + "/usage"));
        assertThat(usage.getJsonArray("usage").toString()).contains("transit");
        assertThat(admin.delete("/api/admin/persons/" + personId + "?items=shared").statusCode()).isEqualTo(204);
        JsonObject commute = ApiClient.json(admin.get("/api/admin/transit/commutes/" + commuteId));
        assertThat(commute.getJsonArray("personIds")).isEmpty();

        assertThat(admin.delete("/api/admin/transit/providers/" + providerId).statusCode()).isEqualTo(409);
        assertThat(admin.delete("/api/admin/transit/commutes/" + commuteId).statusCode()).isEqualTo(204);
        assertThat(admin.delete("/api/admin/transit/providers/" + providerId).statusCode()).isEqualTo(204);
        assertThat(server.output()).doesNotContain("an-e2e-transit-key");
    }

    private static HttpResponse<byte[]> kindle() throws IOException, InterruptedException {
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        return image;
    }
}
