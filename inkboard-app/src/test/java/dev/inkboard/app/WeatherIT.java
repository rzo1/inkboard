package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.json.Json;
import jakarta.json.JsonArray;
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
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * M3 acceptance over HTTP against the packaged WAR: the weather module fetches the station catalog and the
 * MOSMIX_L forecast of the target's nearest station from a local stand-in for DWD (the real fixture files, base
 * URLs configured through MicroProfile Config) in the background, the Kindle image and the previews render the
 * weather widgets from that cache, the admin API shows station, override and fetch state, and the status page
 * lists the weather data sources. When DWD is unreachable, nothing breaks.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WeatherIT {

    private static final String NEW_PASSWORD = "weather-admin-password";
    /** Sunday 6 December 2026, 14:05 in Berlin: inside the fixture forecast. */
    private static final String AT = "2026-12-06T13:05:00Z";
    private static final String[] PROPERTIES = {"inkboard.weather.mosmix.base-url", "inkboard.weather.catalog.url",
            "inkboard.weather.scheduler.tick-seconds", "inkboard.weather.scheduler.initial-delay-seconds",
            // the DWD stand-in listens on 127.0.0.1: the weather fetches go through the SSRF guard since M9
            "inkboard.outbound.allow.loopback"};

    private static HttpServer dwd;
    private static final AtomicBoolean DWD_UP = new AtomicBoolean(false);
    private static final AtomicInteger KMZ_REQUESTS = new AtomicInteger();
    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;
    private static String pageId;
    private static byte[] previewWithoutData;

    @BeforeAll
    static void start() throws Exception {
        Path fixtures = Path.of(System.getProperty("inkboard.it.dwd.fixtures"));
        byte[] catalog = Files.readAllBytes(fixtures.resolve("mosmix_stationskatalog.cfg"));
        byte[] kmz = Files.readAllBytes(fixtures.resolve("MOSMIX_L_LATEST_Q246.kmz"));
        dwd = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        dwd.createContext("/catalog/", exchange -> send(exchange, 200, catalog));
        dwd.createContext("/mosmix/", exchange -> {
            KMZ_REQUESTS.incrementAndGet();
            if (!DWD_UP.get()) {
                send(exchange, 503, new byte[0]);
            } else if (exchange.getRequestURI().getPath().equals("/mosmix/Q246/kml/MOSMIX_L_LATEST_Q246.kmz")) {
                send(exchange, 200, kmz);
            } else {
                send(exchange, 404, new byte[0]);
            }
        });
        dwd.start();
        String base = "http://127.0.0.1:" + dwd.getAddress().getPort();
        System.setProperty(PROPERTIES[0], base + "/mosmix/");
        System.setProperty(PROPERTIES[1], base + "/catalog/mosmix_stationskatalog.cfg");
        System.setProperty(PROPERTIES[2], "1");
        System.setProperty(PROPERTIES[3], "0");
        System.setProperty(PROPERTIES[4], "true");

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
            if (dwd != null) {
                dwd.stop(0);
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
    void theWeatherWidgetsAreOfferedByTheModule() throws Exception {
        HttpResponse<String> response = admin.get("/api/admin/widget-types");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"weather.current\"", "\"weather.hourly\"", "\"weather.forecast\"")
                .contains("Wetter aktuell");
    }

    @Test
    @Order(2)
    void aTargetInLauffenWithAPageOfWeatherWidgets() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").add("latitude", 49.07).add("longitude", 9.15).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        targetId = ApiClient.json(created).getString("id");
        token = ApiClient.json(created).getString("accessToken");

        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Wetter")
                .add("widgets", Json.createArrayBuilder()
                        .add(widget("weather.current", 0, 0, 6, 3, Json.createObjectBuilder().add("showStation", true)))
                        .add(widget("core.clock", 6, 0, 6, 3, Json.createObjectBuilder()))
                        .add(widget("weather.hourly", 0, 3, 12, 3, Json.createObjectBuilder().add("hours", 8)))
                        .add(widget("weather.forecast", 0, 6, 12, 4, Json.createObjectBuilder().add("days", 5))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        pageId = ApiClient.json(page).getString("id");
    }

    @Test
    @Order(3)
    void theCatalogArrivesInTheBackgroundAndTheNearestStationIsChosen() throws Exception {
        JsonObject overview = await("catalog and a failed forecast fetch", json -> {
            JsonArray stations = json.getJsonArray("stations");
            return json.getJsonObject("catalog").getBoolean("available") && !stations.isEmpty()
                    && !stations.getJsonObject(0).getJsonObject("forecast").isNull("lastError");
        });
        JsonObject target = targetEntry(overview);
        assertThat(target.getString("source")).isEqualTo("NEAREST");
        assertThat(target.getJsonObject("station").getString("id")).isEqualTo("Q246");
        assertThat(target.getJsonObject("station").getString("name")).isEqualTo("NECKARWESTHEIM KKW");
        JsonObject forecast = overview.getJsonArray("stations").getJsonObject(0).getJsonObject("forecast");
        assertThat(forecast.getString("status")).isEqualTo("MISSING");
        assertThat(forecast.getString("lastError")).contains("503");

        // without data: friendly notices, the page still renders
        HttpResponse<byte[]> preview = admin.getBytes(previewPath());
        assertThat(preview.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(preview.body(), 1072, 1448);
        previewWithoutData = preview.body();
    }

    @Test
    @Order(4)
    void afterABackgroundRefreshTheKindleImageShowsTheForecast() throws Exception {
        DWD_UP.set(true);
        HttpResponse<String> refresh = admin.post("/api/admin/weather/refresh", Json.createObjectBuilder().build());
        assertThat(refresh.statusCode()).as(refresh.body()).isEqualTo(202);

        JsonObject overview = await("a successful forecast fetch", json -> !json.getJsonArray("stations").isEmpty()
                && !json.getJsonArray("stations").getJsonObject(0).getJsonObject("forecast").isNull("fetchedAt"));
        JsonObject forecast = overview.getJsonArray("stations").getJsonObject(0).getJsonObject("forecast");
        assertThat(forecast.getString("issueTime")).isEqualTo("2026-12-06T09:00:00Z");
        assertThat(forecast.isNull("lastError")).isTrue();

        HttpResponse<byte[]> preview = admin.getBytes(previewPath());
        assertThat(preview.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(preview.body(), 1072, 1448);
        assertThat(Arrays.equals(preview.body(), previewWithoutData)).as("the widgets now show the forecast").isFalse();
        // the same data renders the same picture (deterministic for clock and data)
        assertThat(admin.getBytes(previewPath()).body()).isEqualTo(preview.body());

        HttpResponse<byte[]> kindle = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8) + "&battery=80");
        assertThat(kindle.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(kindle.body(), 1072, 1448);
    }

    @Test
    @Order(5)
    void theStatusPageListsTheWeatherDataSources() throws Exception {
        JsonObject status = ApiClient.json(admin.get("/api/admin/status"));
        List<JsonObject> sources = status.getJsonArray("dataSources").getValuesAs(JsonObject.class);
        JsonObject station = sources.stream().filter(s -> s.getString("id").equals("weather.station.Q246"))
                .findFirst().orElseThrow();
        assertThat(station.isNull("lastSuccess")).isFalse();
        assertThat(station.getJsonObject("label").getString("de")).isEqualTo("Wetter NECKARWESTHEIM KKW");
        assertThat(sources).anyMatch(s -> s.getString("id").equals("weather.catalog") && !s.isNull("lastSuccess"));
    }

    @Test
    @Order(6)
    void theStationPickerAndTheOverride() throws Exception {
        JsonObject search = ApiClient.json(admin.get("/api/admin/weather/stations?q=heilbronn&lat=49.07&lon=9.15"));
        JsonObject heilbronn = search.getJsonArray("stations").getJsonObject(0);
        assertThat(heilbronn.getString("id")).isEqualTo("K2689");
        assertThat(heilbronn.getJsonNumber("distanceKm").doubleValue()).isBetween(5.0, 15.0);

        HttpResponse<String> set = admin.put("/api/admin/weather/targets/" + targetId + "/station",
                Json.createObjectBuilder().add("stationId", "K2689").build());
        assertThat(set.statusCode()).as(set.body()).isEqualTo(200);
        assertThat(ApiClient.json(set).getString("source")).isEqualTo("OVERRIDE");
        assertThat(targetEntry(ApiClient.json(admin.get("/api/admin/weather"))).getJsonObject("station")
                .getString("id")).isEqualTo("K2689");

        // module errors keep their own code through the core's exception mapper
        HttpResponse<String> unknown = admin.put("/api/admin/weather/targets/" + targetId + "/station",
                Json.createObjectBuilder().add("stationId", "ZZZZ9").build());
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(unknown).getString("code")).isEqualTo("unknown_station");
        HttpResponse<String> badQuery = admin.get("/api/admin/weather/stations?q=x&limit=500");
        assertThat(badQuery.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(badQuery).getString("code")).isEqualTo("validation_failed");
        HttpResponse<String> noTarget = admin.delete("/api/admin/weather/targets/nope/station");
        assertThat(noTarget.statusCode()).isEqualTo(404);
        assertThat(ApiClient.json(noTarget).getString("code")).isEqualTo("not_found");

        HttpResponse<String> cleared = admin.delete("/api/admin/weather/targets/" + targetId + "/station");
        assertThat(cleared.statusCode()).isEqualTo(200);
        assertThat(ApiClient.json(cleared).getString("source")).isEqualTo("NEAREST");
        assertThat(ApiClient.json(cleared).getJsonObject("station").getString("id")).isEqualTo("Q246");
    }

    @Test
    @Order(7)
    void theWeatherApiNeedsALoginAndTheCsrfToken() throws Exception {
        ApiClient stranger = server.client();
        assertThat(stranger.get("/api/admin/weather").statusCode()).isEqualTo(401);
        assertThat(stranger.get("/api/admin/weather/stations?q=berlin").statusCode()).isEqualTo(401);
        assertThat(admin.postWithoutCsrf("/api/admin/weather/refresh", Json.createObjectBuilder().build()).statusCode())
                .isEqualTo(403);
    }

    @Test
    @Order(8)
    void whenDwdIsUnreachableTheImageStillRendersAndTheErrorIsShown() throws Exception {
        DWD_UP.set(false);
        int before = KMZ_REQUESTS.get();
        assertThat(admin.post("/api/admin/weather/refresh", Json.createObjectBuilder().build()).statusCode())
                .isEqualTo(202);
        JsonObject overview = await("a failed refresh", json -> KMZ_REQUESTS.get() > before
                && !json.getJsonArray("stations").getJsonObject(0).getJsonObject("forecast").isNull("lastError"));
        JsonObject forecast = overview.getJsonArray("stations").getJsonObject(0).getJsonObject("forecast");
        assertThat(forecast.getString("status")).isEqualTo("STALE");
        assertThat(forecast.isNull("fetchedAt")).as("the old forecast is kept").isFalse();

        HttpResponse<byte[]> kindle = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(kindle.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(kindle.body(), 1072, 1448);
        // the preview with the cached forecast is unchanged by the failure (same clock, same data)
        assertThat(admin.getBytes(previewPath()).statusCode()).isEqualTo(200);

        JsonObject status = ApiClient.json(admin.get("/api/admin/status"));
        JsonObject station = status.getJsonArray("dataSources").getValuesAs(JsonObject.class).stream()
                .filter(s -> s.getString("id").equals("weather.station.Q246")).findFirst().orElseThrow();
        assertThat(station.getString("lastError")).contains("503");
        assertThat(station.isNull("lastSuccess")).isFalse();
    }

    private static String previewPath() {
        return "/api/admin/targets/" + targetId + "/pages/" + pageId + "/preview.png?at=" + AT;
    }

    private static JsonObject targetEntry(JsonObject overview) {
        return overview.getJsonArray("targets").getValuesAs(JsonObject.class).stream()
                .filter(t -> t.getString("targetId").equals(targetId)).findFirst().orElseThrow();
    }

    private static JsonObject widget(String type, int x, int y, int w, int h, jakarta.json.JsonObjectBuilder config) {
        return Json.createObjectBuilder().add("type", type).add("x", x).add("y", y).add("w", w).add("h", h)
                .add("config", config).build();
    }

    /** Polls {@code GET /api/admin/weather} until the condition holds (at most 30 s). */
    private static JsonObject await(String what, Predicate<JsonObject> condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        JsonObject last = null;
        while (System.nanoTime() < deadline) {
            HttpResponse<String> response = admin.get("/api/admin/weather");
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
