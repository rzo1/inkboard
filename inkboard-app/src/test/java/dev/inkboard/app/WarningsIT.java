package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * DWD weather warnings end to end against the packaged WAR: a target in Lauffen with a page holding
 * {@code weather.warnings}; the module fetches the warnings of the target's point in the background from a local
 * stand-in for DWD's GeoServer WFS (the fixture, URL configured through MicroProfile Config), the Kindle endpoint and
 * the preview render the widget from that cache, the admin API and the status page show the fetch state, and a
 * failing DWD breaks nothing.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WarningsIT {

    private static final String NEW_PASSWORD = "warnings-admin-password";
    /** Tuesday 8 December 2026, 13:30 in Berlin: the clock of the demo fixture. */
    private static final String AT = "2026-12-08T12:30:00Z";
    private static final String SOURCE = "weather.warnings.49.070_9.150";
    private static final String[] PROPERTIES = {"inkboard.weather.warnings.wfs-url",
            "inkboard.weather.scheduler.tick-seconds", "inkboard.weather.scheduler.initial-delay-seconds",
            // the stand-in listens on 127.0.0.1: the fetches go through the SSRF guard
            "inkboard.outbound.allow.loopback"};

    private static HttpServer wfs;
    private static final AtomicBoolean UP = new AtomicBoolean(true);
    private static final AtomicInteger REQUESTS = new AtomicInteger();
    private static final AtomicReference<String> QUERY = new AtomicReference<>();
    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;
    private static String pageId;
    private static byte[] previewBeforeData;

    @BeforeAll
    static void start() throws Exception {
        byte[] demo = Files.readAllBytes(Path.of(System.getProperty("inkboard.it.dwd.fixtures"))
                .resolve("warnings").resolve("wfs_demo_levels.json"));
        wfs = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        wfs.createContext("/geoserver/dwd/ows", exchange -> {
            REQUESTS.incrementAndGet();
            QUERY.set(exchange.getRequestURI().getQuery());
            if (UP.get()) {
                exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
                send(exchange, 200, demo);
            } else {
                send(exchange, 503, new byte[0]);
            }
        });
        wfs.start();
        System.setProperty(PROPERTIES[0], "http://127.0.0.1:" + wfs.getAddress().getPort() + "/geoserver/dwd/ows");
        System.setProperty(PROPERTIES[1], "1");
        System.setProperty(PROPERTIES[2], "0");
        System.setProperty(PROPERTIES[3], "true");

        server = EmbeddedInkboard.start();
        admin = server.client();
        assertThat(admin.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        assertThat(admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, NEW_PASSWORD).statusCode()).isEqualTo(200);
    }

    @AfterAll
    static void stop() {
        try {
            if (server != null) {
                server.close();
            }
        } finally {
            if (wfs != null) {
                wfs.stop(0);
            }
            for (String property : PROPERTIES) {
                System.clearProperty(property);
            }
        }
    }

    private static void send(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    @Test
    @Order(1)
    void theWidgetIsOfferedWithItsSchema() throws Exception {
        HttpResponse<String> response = admin.get("/api/admin/widget-types");
        assertThat(response.statusCode()).isEqualTo(200);
        JsonObject widget = Json.createReader(new java.io.StringReader(response.body())).readArray().stream()
                .map(value -> value.asJsonObject()).filter(value -> value.getString("id").equals("weather.warnings"))
                .findFirst().orElseThrow();
        assertThat(widget.getString("module")).isEqualTo("weather");
        assertThat(widget.getJsonObject("name").getString("de")).isEqualTo("Wetterwarnungen");
        assertThat(widget.getJsonObject("name").getString("en")).isEqualTo("Weather warnings");
        assertThat(widget.getJsonObject("configSchema").toString()).contains("minLevel", "maxItems",
                "showInstruction", "whenEmpty", "style");
    }

    @Test
    @Order(2)
    void aTargetWithAWarningsPageNothingFetchedBefore() throws Exception {
        assertThat(REQUESTS.get()).as("no target shows warnings yet").isZero();
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").add("latitude", 49.07).add("longitude", 9.15).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        targetId = ApiClient.json(created).getString("id");
        token = ApiClient.json(created).getString("accessToken");
        UP.set(false);
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Warnungen")
                .add("widgets", Json.createArrayBuilder()
                        .add(widget("core.clock", 0, 0, 12, 2, Json.createObjectBuilder()))
                        .add(widget("weather.warnings", 0, 2, 12, 8, Json.createObjectBuilder()
                                .add("showInstruction", true).add("showArea", true)))
                        .add(widget("weather.warnings", 0, 10, 12, 4, Json.createObjectBuilder()
                                .add("style", "compact").add("minLevel", "2"))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        pageId = ApiClient.json(page).getString("id");
        // DWD down: the first attempt fails, the page renders with the notice
        await("a failed first fetch", json -> !json.getJsonArray("locations").isEmpty()
                && !json.getJsonArray("locations").getJsonObject(0).isNull("lastError"));
        HttpResponse<byte[]> preview = admin.getBytes(previewPath());
        assertThat(preview.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(preview.body(), 1072, 1448);
        previewBeforeData = preview.body();
    }

    @Test
    @Order(3)
    void afterTheBackgroundFetchTheKindleImageShowsTheWarnings() throws Exception {
        UP.set(true);
        assertThat(admin.post("/api/admin/weather/warnings/refresh", Json.createObjectBuilder().build()).statusCode())
                .isEqualTo(202);
        JsonObject overview = await("a successful fetch", json -> !json.getJsonArray("locations").isEmpty()
                && !json.getJsonArray("locations").getJsonObject(0).isNull("fetchedAt")
                && json.getJsonArray("locations").getJsonObject(0).isNull("lastError"));
        assertThat(QUERY.get()).contains("POINT(49.070 9.150)");
        JsonObject location = overview.getJsonArray("locations").getJsonObject(0);
        assertThat(location.getString("id")).isEqualTo("49.070_9.150");
        assertThat(location.getString("areaName")).isEqualTo("Lauffen am Neckar");
        assertThat(location.getJsonArray("targets").getJsonObject(0).getString("targetId")).isEqualTo(targetId);

        HttpResponse<byte[]> preview = admin.getBytes(previewPath());
        assertThat(preview.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(preview.body(), 1072, 1448);
        assertThat(Arrays.equals(preview.body(), previewBeforeData)).as("the widget now shows the warnings").isFalse();
        assertThat(admin.getBytes(previewPath()).body()).as("deterministic").isEqualTo(preview.body());

        HttpResponse<byte[]> kindle = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8) + "&battery=80");
        assertThat(kindle.statusCode()).isEqualTo(200);
        assertThat(kindle.headers().firstValue("Cache-Control")).contains("no-store");
        AcceptanceIT.assertKindlePng(kindle.body(), 1072, 1448);
    }

    @Test
    @Order(4)
    void theStatusPageListsTheLocation() throws Exception {
        JsonObject status = ApiClient.json(admin.get("/api/admin/status"));
        List<JsonObject> sources = status.getJsonArray("dataSources").getValuesAs(JsonObject.class);
        JsonObject entry = sources.stream().filter(s -> s.getString("id").equals(SOURCE)).findFirst().orElseThrow();
        assertThat(entry.isNull("lastSuccess")).isFalse();
        assertThat(entry.getJsonObject("label").getString("de")).isEqualTo("Wetterwarnungen Flur");
    }

    @Test
    @Order(5)
    void theIntervalIsSavedOverHttpWithCsrfAndLogin() throws Exception {
        HttpResponse<String> saved = admin.put("/api/admin/weather/warnings/settings",
                Json.createObjectBuilder().add("intervalMinutes", 15).build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(ApiClient.json(saved).getInt("intervalMinutes")).isEqualTo(15);
        assertThat(ApiClient.json(admin.get("/api/admin/weather/warnings")).getJsonObject("settings")
                .getInt("intervalMinutes")).isEqualTo(15);
        HttpResponse<String> invalid = admin.put("/api/admin/weather/warnings/settings",
                Json.createObjectBuilder().add("intervalMinutes", 3).build());
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(invalid).getString("code")).isEqualTo("validation_failed");

        ApiClient stranger = server.client();
        assertThat(stranger.get("/api/admin/weather/warnings").statusCode()).isEqualTo(401);
        assertThat(admin.postWithoutCsrf("/api/admin/weather/warnings/refresh", Json.createObjectBuilder().build())
                .statusCode()).isEqualTo(403);
        // the forecast API next to it still answers (no path clash between the two resources)
        assertThat(admin.get("/api/admin/weather").statusCode()).isEqualTo(200);
    }

    @Test
    @Order(6)
    void whenDwdFailsTheImageStillRendersAndTheErrorIsShown() throws Exception {
        UP.set(false);
        int before = REQUESTS.get();
        assertThat(admin.post("/api/admin/weather/warnings/refresh", Json.createObjectBuilder().build()).statusCode())
                .isEqualTo(202);
        JsonObject overview = await("a failed refresh", json -> REQUESTS.get() > before
                && !json.getJsonArray("locations").getJsonObject(0).isNull("lastError"));
        JsonObject location = overview.getJsonArray("locations").getJsonObject(0);
        assertThat(location.getString("lastError")).contains("503");
        assertThat(location.isNull("fetchedAt")).as("the last warnings are kept").isFalse();

        HttpResponse<byte[]> kindle = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(kindle.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(kindle.body(), 1072, 1448);

        JsonObject status = ApiClient.json(admin.get("/api/admin/status"));
        JsonObject entry = status.getJsonArray("dataSources").getValuesAs(JsonObject.class).stream()
                .filter(s -> s.getString("id").equals(SOURCE)).findFirst().orElseThrow();
        assertThat(entry.getString("lastError")).contains("503");
        assertThat(entry.isNull("lastSuccess")).isFalse();
    }

    private static String previewPath() {
        return "/api/admin/targets/" + targetId + "/pages/" + pageId + "/preview.png?at=" + AT;
    }

    private static JsonObject widget(String type, int x, int y, int w, int h, jakarta.json.JsonObjectBuilder config) {
        return Json.createObjectBuilder().add("type", type).add("x", x).add("y", y).add("w", w).add("h", h)
                .add("config", config).build();
    }

    /** Polls {@code GET /api/admin/weather/warnings} until the condition holds (at most 30 s). */
    private static JsonObject await(String what, Predicate<JsonObject> condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        JsonObject last = null;
        while (System.nanoTime() < deadline) {
            HttpResponse<String> response = admin.get("/api/admin/weather/warnings");
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            last = ApiClient.json(response);
            if (condition.test(last)) {
                return last;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Timed out waiting for " + what + "; last state: " + last);
    }
}
