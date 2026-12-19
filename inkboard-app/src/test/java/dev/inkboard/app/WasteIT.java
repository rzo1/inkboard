package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Waste collection end to end: an ICS feed of a made-up municipality on a local stub server (loopback allowed only
 * through the test switch {@code inkboard.outbound.allow.loopback}), subscription with Basic auth, refresh with a
 * conditional GET, keyword rules, a manual pickup, the upcoming list, the connection test (also of a blocked
 * address), and the Kindle PNG with the {@code waste.next} widget.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WasteIT {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final String PASSWORD = "an-e2e-password-for-waste";
    private static final AtomicInteger NOT_MODIFIED = new AtomicInteger();

    private static HttpServer stub;
    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String feedUrl;
    private static String targetId;
    private static String token;
    private static String subscriptionId;
    private static byte[] before;

    @BeforeAll
    static void start() throws Exception {
        stub = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stub.createContext("/abfall.ics", exchange -> {
            String expected = "Basic " + java.util.Base64.getEncoder().encodeToString(("musterstrasse:" + PASSWORD)
                    .getBytes(StandardCharsets.UTF_8));
            if (!expected.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.sendResponseHeaders(401, -1);
                exchange.close();
                return;
            }
            if ("\"w1\"".equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                NOT_MODIFIED.incrementAndGet();
                exchange.sendResponseHeaders(304, -1);
                exchange.close();
                return;
            }
            byte[] body = feed().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/calendar; charset=utf-8");
            exchange.getResponseHeaders().add("ETag", "\"w1\"");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        stub.createContext("/", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        stub.start();
        feedUrl = "http://127.0.0.1:" + stub.getAddress().getPort() + "/abfall.ics";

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

    /** Pickups relative to today in Berlin: residual waste weekly from tomorrow, paper in three days. */
    static String feed() {
        LocalDate today = LocalDate.now(BERLIN);
        DateTimeFormatter day = DateTimeFormatter.BASIC_ISO_DATE;
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Inkboard IT//Abfall//DE\r\n"
                + "BEGIN:VEVENT\r\nUID:rest@it\r\nDTSTAMP:20260101T000000Z\r\nSUMMARY:Restmüll\r\n"
                + "DTSTART;VALUE=DATE:" + today.plusDays(1).format(day) + "\r\nRRULE:FREQ=WEEKLY;COUNT=10\r\n"
                + "END:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:papier@it\r\nDTSTAMP:20260101T000000Z\r\nSUMMARY:Altpapier\r\n"
                + "DTSTART;VALUE=DATE:" + today.plusDays(3).format(day) + "\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:tonne-x@it\r\nDTSTAMP:20260101T000000Z\r\nSUMMARY:Tonne X\r\n"
                + "DTSTART;VALUE=DATE:" + today.plusDays(4).format(day) + "\r\nEND:VEVENT\r\n"
                + "END:VCALENDAR\r\n";
    }

    @Test
    @Order(1)
    void setUpATargetWithAWastePage() throws Exception {
        JsonObject target = ApiClient.json(admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Küche").build()));
        targetId = target.getString("id");
        token = target.getString("accessToken");
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Müll")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "waste.next").add("x", 0).add("y", 0).add("w", 12).add("h", 8)
                        .add("config", Json.createObjectBuilder().add("daysAhead", 14).add("highlight", false))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        before = kindlePng();
    }

    @Test
    @Order(2)
    void invalidInputIsRejectedAndTheApiIsProtected() throws Exception {
        HttpResponse<String> response = admin.post("/api/admin/waste/subscriptions", Json.createObjectBuilder()
                .add("name", "").add("url", "file:///etc/passwd").add("refreshHours", 0).build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(ApiClient.json(response).getJsonObject("fields").keySet()).contains("name", "url",
                "refreshHours");
        assertThat(admin.postWithoutCsrf("/api/admin/waste/entries", Json.createObjectBuilder()
                .add("date", "2026-12-24").add("type", "bulky").build()).statusCode()).isEqualTo(403);
        assertThat(server.client().get("/api/admin/waste/subscriptions").statusCode()).isEqualTo(401);
    }

    @Test
    @Order(3)
    void theConnectionTestReportsAuthAndBlockedAddresses() throws Exception {
        JsonObject ok = ApiClient.json(admin.post("/api/admin/waste/test", Json.createObjectBuilder()
                .add("url", feedUrl).add("username", "musterstrasse").add("password", PASSWORD).build()));
        assertThat(ok.getBoolean("ok")).as(ok.toString()).isTrue();
        assertThat(ok.getJsonArray("next")).isNotEmpty();

        JsonObject denied = ApiClient.json(admin.post("/api/admin/waste/test", Json.createObjectBuilder()
                .add("url", feedUrl).build()));
        assertThat(denied.getBoolean("ok")).isFalse();
        assertThat(denied.getString("code")).isEqualTo("UNAUTHORIZED");

        JsonObject blocked = ApiClient.json(admin.post("/api/admin/waste/test", Json.createObjectBuilder()
                .add("url", "http://169.254.169.254/latest/meta-data").build()));
        assertThat(blocked.getBoolean("ok")).isFalse();
        assertThat(blocked.getString("code")).isEqualTo("BLOCKED_URL");
    }

    @Test
    @Order(4)
    void aSubscriptionIsFetchedAndConditionallyRefreshed() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/waste/subscriptions", Json.createObjectBuilder()
                .add("name", "Abfuhrkalender").add("url", feedUrl).add("username", "musterstrasse")
                .add("password", PASSWORD).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject subscription = ApiClient.json(created);
        subscriptionId = subscription.getString("id");
        assertThat(subscription.getBoolean("hasPassword")).isTrue();
        assertThat(subscription.containsKey("password")).isFalse();
        assertThat(subscription.getInt("refreshHours")).isEqualTo(24);

        JsonObject refreshed = ApiClient.json(admin.post("/api/admin/waste/subscriptions/" + subscriptionId
                + "/refresh", null));
        assertThat(refreshed.getString("result")).isIn("updated", "unchanged");
        JsonObject status = refreshed.getJsonObject("subscription").getJsonObject("status");
        assertThat(status.getBoolean("failing")).isFalse();
        assertThat(status.getInt("pickupCount")).isGreaterThanOrEqualTo(12);

        int notModified = NOT_MODIFIED.get();
        JsonObject again = ApiClient.json(admin.post("/api/admin/waste/subscriptions/" + subscriptionId
                + "/refresh", null));
        assertThat(again.getString("result")).isEqualTo("unchanged");
        assertThat(NOT_MODIFIED.get()).isGreaterThan(notModified);

        JsonObject statusPage = ApiClient.json(admin.get("/api/admin/status"));
        assertThat(statusPage.getJsonArray("dataSources").toString()).contains("waste.sub-" + subscriptionId,
                "Abfuhrkalender");
    }

    @Test
    @Order(5)
    void rulesManualEntriesAndTheUpcomingList() throws Exception {
        JsonObject rules = ApiClient.json(admin.get("/api/admin/waste/rules"));
        JsonArray list = rules.getJsonArray("rules");
        HttpResponse<String> put = admin.put("/api/admin/waste/rules", Json.createObjectBuilder()
                .add("revision", rules.getInt("revision"))
                .add("rules", Json.createArrayBuilder(list).add(Json.createObjectBuilder().add("keyword", "Tonne X")
                        .add("type", "organic")))
                .build());
        assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
        HttpResponse<String> stale = admin.put("/api/admin/waste/rules", Json.createObjectBuilder()
                .add("revision", rules.getInt("revision")).add("rules", Json.createArrayBuilder()).build());
        assertThat(stale.statusCode()).isEqualTo(409);

        LocalDate today = LocalDate.now(BERLIN);
        HttpResponse<String> entry = admin.post("/api/admin/waste/entries", Json.createObjectBuilder()
                .add("date", today.plusDays(2).toString()).add("type", "bulky").add("note", "Sofa").build());
        assertThat(entry.statusCode()).as(entry.body()).isEqualTo(201);

        JsonObject upcoming = ApiClient.json(admin.get("/api/admin/waste/upcoming?days=7&locale=de"));
        String days = upcoming.getJsonArray("days").toString();
        assertThat(days).contains("\"relative\":\"Morgen\"", "\"type\":\"residual\"", "\"type\":\"paper\"",
                "\"type\":\"bulky\"", "\"type\":\"organic\"");
    }

    @Test
    @Order(6)
    void theKindleImageShowsThePickups() throws Exception {
        byte[] after = kindlePng();

        assertThat(Arrays.equals(before, after)).isFalse();
        PngInfo info = PngInfo.of(after);
        assertThat(info.width()).isEqualTo(1072);
        assertThat(info.grays()).hasSizeLessThanOrEqualTo(16);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(after));
        int inkedRows = 0;
        for (int y = 0; y < 900; y++) {
            for (int x = 0; x < 1072; x++) {
                if (image.getRaster().getSample(x, y, 0) < 100) {
                    inkedRows++;
                    break;
                }
            }
        }
        assertThat(inkedRows).isGreaterThan(120);

        HttpResponse<byte[]> preview = admin.getBytes("/api/admin/waste/preview.png?w=6&h=3&style=compact");
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(PngInfo.of(preview.body()).grays()).hasSizeLessThanOrEqualTo(16);
    }

    @Test
    @Order(7)
    void deletionAndNoSecretsInTheLog() throws Exception {
        assertThat(admin.delete("/api/admin/waste/subscriptions/" + subscriptionId).statusCode()).isEqualTo(204);
        assertThat(admin.get("/api/admin/waste/subscriptions/" + subscriptionId).statusCode()).isEqualTo(404);
        assertThat(server.output()).doesNotContain(PASSWORD);
        assertThat(PngInfo.of(kindlePng()).grays()).hasSizeLessThanOrEqualTo(16);
    }

    private static byte[] kindlePng() throws IOException, InterruptedException {
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        return image.body();
    }
}
