package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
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
 * M2 end to end: an ICS subscription against a local stub HTTP server (loopback allowed only through
 * the test switch {@code inkboard.outbound.allow.loopback}), refresh, cached events, the Kindle PNG
 * with the agenda, the connection test, and deleting the owner person (the subscription becomes
 * shared and keeps working).
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CalendarIT {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final AtomicInteger FEED_REQUESTS = new AtomicInteger();
    private static final AtomicInteger NOT_MODIFIED = new AtomicInteger();

    private static HttpServer stub;
    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String feedUrl;
    private static String personId;
    private static String targetId;
    private static String token;
    private static String subscriptionId;
    private static byte[] before;

    @BeforeAll
    static void start() throws Exception {
        stub = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stub.createContext("/family.ics", exchange -> {
            FEED_REQUESTS.incrementAndGet();
            if ("\"v1\"".equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                NOT_MODIFIED.incrementAndGet();
                exchange.sendResponseHeaders(304, -1);
                exchange.close();
                return;
            }
            byte[] body = feed().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/calendar; charset=utf-8");
            exchange.getResponseHeaders().add("ETag", "\"v1\"");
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
        feedUrl = "http://127.0.0.1:" + stub.getAddress().getPort() + "/family.ics";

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

    /** Events relative to today in Berlin, so the agenda of "now" always has something to show. */
    static String feed() {
        LocalDate today = LocalDate.now(BERLIN);
        DateTimeFormatter day = DateTimeFormatter.BASIC_ISO_DATE;
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Inkboard IT//DE\r\n"
                + "BEGIN:VEVENT\r\nUID:muell@it\r\nDTSTAMP:20260101T000000Z\r\nSUMMARY:Müllabfuhr – Gelber Sack\r\n"
                + "DTSTART;VALUE=DATE:" + today.format(day) + "\r\nDTEND;VALUE=DATE:" + today.plusDays(1).format(day)
                + "\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:zahn@it\r\nDTSTAMP:20260101T000000Z\r\nSUMMARY:Zahnärztin Dr. Müßig\r\n"
                + "DTSTART;TZID=Europe/Berlin:" + today.plusDays(1).format(day) + "T100000\r\n"
                + "DTEND;TZID=Europe/Berlin:" + today.plusDays(1).format(day) + "T110000\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:chor@it\r\nDTSTAMP:20260101T000000Z\r\nSUMMARY:Chorprobe\r\n"
                + "DTSTART;TZID=Europe/Berlin:" + today.plusDays(2).format(day) + "T180000\r\n"
                + "DTEND;TZID=Europe/Berlin:" + today.plusDays(2).format(day) + "T193000\r\n"
                + "RRULE:FREQ=WEEKLY;COUNT=4\r\nEND:VEVENT\r\n"
                + "END:VCALENDAR\r\n";
    }

    @Test
    @Order(1)
    void setUpAPersonAndATargetWithAnAgendaPage() throws Exception {
        HttpResponse<String> person = admin.post("/api/admin/persons", Json.createObjectBuilder()
                .add("name", "Anna").build());
        assertThat(person.statusCode()).as(person.body()).isEqualTo(201);
        personId = ApiClient.json(person).getString("id");

        JsonObject target = ApiClient.json(admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").build()));
        targetId = target.getString("id");
        token = target.getString("accessToken");
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Kalender")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "calendar.agenda").add("x", 0).add("y", 0).add("w", 12).add("h", 10)
                        .add("config", Json.createObjectBuilder().add("daysAhead", 7)
                                .add("persons", Json.createArrayBuilder().add(personId)))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);

        before = kindlePng();
    }

    @Test
    @Order(2)
    void invalidSubscriptionsAreRejected() throws Exception {
        HttpResponse<String> response = admin.post("/api/admin/calendar/subscriptions", Json.createObjectBuilder()
                .add("name", "").add("kind", "ftp").add("url", "file:///etc/passwd").add("ownerPersonId", "999")
                .build());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(ApiClient.json(response).getString("code")).isEqualTo("validation_failed");
        assertThat(ApiClient.json(response).getJsonObject("fields").keySet()).contains("name", "kind", "url");
        assertThat(admin.postWithoutCsrf("/api/admin/calendar/subscriptions", Json.createObjectBuilder()
                .add("name", "x").build()).statusCode()).isEqualTo(403);
        assertThat(server.client().get("/api/admin/calendar/subscriptions").statusCode()).isEqualTo(401);
    }

    @Test
    @Order(3)
    void theConnectionTestReportsReachableAndUnreachableSources() throws Exception {
        JsonObject ok = ApiClient.json(admin.post("/api/admin/calendar/test", Json.createObjectBuilder()
                .add("kind", "ics").add("url", feedUrl).build()));
        assertThat(ok.getBoolean("ok")).as(ok.toString()).isTrue();
        assertThat(ok.getInt("eventCount")).isGreaterThanOrEqualTo(6);

        JsonObject missing = ApiClient.json(admin.post("/api/admin/calendar/test", Json.createObjectBuilder()
                .add("kind", "ics").add("url", feedUrl.replace("family", "missing")).build()));
        assertThat(missing.getBoolean("ok")).isFalse();
        assertThat(missing.getString("code")).isEqualTo("NOT_FOUND");
        assertThat(missing.getInt("httpStatus")).isEqualTo(404);

        JsonObject blocked = ApiClient.json(admin.post("/api/admin/calendar/test", Json.createObjectBuilder()
                .add("kind", "ics").add("url", "http://169.254.169.254/latest/meta-data").build()));
        assertThat(blocked.getBoolean("ok")).isFalse();
        assertThat(blocked.getString("code")).isEqualTo("BLOCKED_URL");
    }

    @Test
    @Order(4)
    void aSubscriptionIsFetchedAndItsEventsAreCached() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/calendar/subscriptions", Json.createObjectBuilder()
                .add("name", "Familie Müller").add("kind", "ics").add("url", feedUrl).add("ownerPersonId", personId)
                .add("color", "#3366cc").add("refreshMinutes", 15).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject subscription = ApiClient.json(created);
        subscriptionId = subscription.getString("id");
        assertThat(subscription.getBoolean("hasPassword")).isFalse();
        assertThat(subscription.containsKey("password")).isFalse();
        assertThat(subscription.getString("ownerPersonId")).isEqualTo(personId);

        JsonObject refreshed = ApiClient.json(admin.post("/api/admin/calendar/subscriptions/" + subscriptionId
                + "/refresh", null));
        assertThat(refreshed.getString("result")).isIn("updated", "unchanged");
        JsonObject status = refreshed.getJsonObject("subscription").getJsonObject("status");
        assertThat(status.isNull("lastSuccess")).isFalse();
        assertThat(status.getBoolean("failing")).isFalse();
        assertThat(status.getInt("eventCount")).isGreaterThanOrEqualTo(6);
        // once more: a conditional GET, the source answers 304
        int notModified = NOT_MODIFIED.get();
        JsonObject again = ApiClient.json(admin.post("/api/admin/calendar/subscriptions/" + subscriptionId
                + "/refresh", null));
        assertThat(again.getString("result")).isEqualTo("unchanged");
        assertThat(NOT_MODIFIED.get()).isGreaterThan(notModified);

        JsonObject events = ApiClient.json(admin.get("/api/admin/calendar/events?days=7"));
        assertThat(events.getString("timezone")).isEqualTo("Europe/Berlin");
        assertThat(events.getJsonArray("events").stream().map(e -> e.asJsonObject().getString("title")).toList())
                .contains("Müllabfuhr – Gelber Sack", "Zahnärztin Dr. Müßig", "Chorprobe");

        JsonObject statusPage = ApiClient.json(admin.get("/api/admin/status"));
        assertThat(statusPage.getJsonArray("dataSources").toString()).contains("calendar.sub-" + subscriptionId,
                "Familie Müller");
        // the status page also tells when the source is fetched next: the 15-minute interval after the last fetch
        JsonObject source = statusPage.getJsonArray("dataSources").stream().map(JsonValue::asJsonObject)
                .filter(s -> s.getString("id").equals("calendar.sub-" + subscriptionId)).findFirst().orElseThrow();
        java.time.Instant next = java.time.Instant.parse(source.getString("nextAttempt"));
        java.time.Instant success = java.time.Instant.parse(source.getString("lastSuccess"));
        // (the database keeps microseconds, the registry the clock's full precision)
        assertThat(java.time.Duration.between(success.plus(java.time.Duration.ofMinutes(15)), next).abs())
                .isLessThan(java.time.Duration.ofSeconds(1));
    }

    @Test
    @Order(5)
    void theKindleImageNowContainsTheAgenda() throws Exception {
        byte[] after = kindlePng();

        assertThat(Arrays.equals(before, after)).isFalse();
        PngInfo info = PngInfo.of(after);
        assertThat(info.width()).isEqualTo(1072);
        assertThat(info.grays()).hasSizeLessThanOrEqualTo(16);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(after));
        // text lines of the agenda: many rows with ink in the upper part
        int inkedRows = 0;
        for (int y = 0; y < 880; y++) {
            for (int x = 0; x < 1072; x++) {
                if ((image.getRaster().getSample(x, y, 0)) < 100) {
                    inkedRows++;
                    break;
                }
            }
        }
        assertThat(inkedRows).isGreaterThan(120);
    }

    @Test
    @Order(6)
    void deletingTheOwnerMakesTheSubscriptionSharedAndTheCalendarKeepsWorking() throws Exception {
        JsonObject usage = ApiClient.json(admin.get("/api/admin/persons/" + personId + "/usage"));
        assertThat(usage.getJsonArray("usage")).singleElement().satisfies(entry -> {
            assertThat(entry.asJsonObject().getString("module")).isEqualTo("calendar");
            assertThat(entry.asJsonObject().getInt("count")).isEqualTo(1);
        });

        assertThat(admin.delete("/api/admin/persons/" + personId + "?items=delete").statusCode()).isEqualTo(204);

        JsonObject subscription = ApiClient.json(admin.get("/api/admin/calendar/subscriptions/" + subscriptionId));
        assertThat(subscription.isNull("ownerPersonId")).isTrue();
        assertThat(ApiClient.json(admin.get("/api/admin/calendar/events?days=7")).getJsonArray("events")).isNotEmpty();
        JsonObject refreshed = ApiClient.json(admin.post("/api/admin/calendar/subscriptions/" + subscriptionId
                + "/refresh", null));
        assertThat(refreshed.getString("result")).isIn("updated", "unchanged");
        assertThat(PngInfo.of(kindlePng()).grays()).hasSizeLessThanOrEqualTo(16);
    }

    @Test
    @Order(7)
    void settingsAndDeletion() throws Exception {
        assertThat(ApiClient.json(admin.get("/api/admin/calendar/settings")).getString("timezone"))
                .isEqualTo("Europe/Berlin");
        assertThat(admin.put("/api/admin/calendar/settings", Json.createObjectBuilder().add("timezone", "Mars/Base")
                .build()).statusCode()).isEqualTo(400);

        assertThat(admin.delete("/api/admin/calendar/subscriptions/" + subscriptionId).statusCode()).isEqualTo(204);
        assertThat(admin.get("/api/admin/calendar/subscriptions/" + subscriptionId).statusCode()).isEqualTo(404);
        assertThat(server.output()).doesNotContain("an-e2e-password-for-m2");
    }

    private static byte[] kindlePng() throws IOException, InterruptedException {
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        return image.body();
    }
}
