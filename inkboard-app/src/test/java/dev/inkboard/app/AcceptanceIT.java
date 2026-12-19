package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * M1 acceptance over HTTP against the packaged WAR: login, forced password change, create a target,
 * a page with a clock widget, the Kindle PNG (1072 x 1448, 8-bit grayscale, at most 16 levels), a
 * wrong token gives 401. Plus what the admin API promises around it (CSRF, cookies, telemetry,
 * status, previews, module list). The steps build on each other, hence the fixed order.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AcceptanceIT {

    private static final String NEW_PASSWORD = "a-much-better-password";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;
    private static String pageId;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = server.client();
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    @Order(1)
    void withoutASessionTheAdminApiAnswers401() throws Exception {
        HttpResponse<String> response = admin.get("/api/admin/targets");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(ApiClient.json(response).getString("code")).isEqualTo("unauthorized");
        assertThat(ApiClient.json(admin.get("/api/admin/session")).getBoolean("authenticated")).isFalse();
    }

    @Test
    @Order(2)
    void loginNeedsTheCsrfHeaderAndTheRightPassword() throws Exception {
        assertThat(admin.postWithoutCsrf("/api/admin/login",
                Json.createObjectBuilder().add("password", EmbeddedInkboard.BOOTSTRAP_PASSWORD).build()).statusCode())
                .isEqualTo(403);
        HttpResponse<String> wrong = admin.login("wrong-password");
        assertThat(wrong.statusCode()).isEqualTo(401);
        assertThat(ApiClient.json(wrong).getString("code")).isEqualTo("invalid_credentials");
        assertThat(server.output()).doesNotContain("wrong-password");
    }

    @Test
    @Order(3)
    void loginWithTheBootstrapPasswordSetsAStrictHttpOnlyCookieAndForcesAPasswordChange() throws Exception {
        HttpResponse<String> login = admin.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD);

        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        JsonObject state = ApiClient.json(login);
        assertThat(state.getBoolean("authenticated")).isTrue();
        assertThat(state.getBoolean("passwordChangeRequired")).isTrue();
        String cookie = login.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(cookie).startsWith("inkboard_session=").contains("HttpOnly").contains("SameSite=Strict")
                .contains("Path=/");
        // plain HTTP on the LAN: a Secure cookie would be dropped by the browser and login would break
        assertThat(cookie).doesNotContain("Secure");
        assertThat(admin.baseUrl()).startsWith("http://");
        assertThat(login.headers().firstValue("Cache-Control")).contains("no-store");

        // every other admin API refuses until the password was changed
        HttpResponse<String> refused = admin.get("/api/admin/targets");
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(ApiClient.json(refused).getString("code")).isEqualTo("password_change_required");
        assertThat(admin.post("/api/admin/targets", Json.createObjectBuilder().add("name", "x").build()).statusCode())
                .isEqualTo(403);
    }

    @Test
    @Order(4)
    void thePasswordChangeUnlocksTheAdminApi() throws Exception {
        assertThat(admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, "short").statusCode()).isEqualTo(400);
        HttpResponse<String> wrongCurrent = admin.changePassword("not-the-password", NEW_PASSWORD);
        assertThat(wrongCurrent.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(wrongCurrent).getJsonObject("fields").getString("currentPassword"))
                .isEqualTo("invalid_credentials");

        HttpResponse<String> changed = admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, NEW_PASSWORD);

        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        assertThat(ApiClient.json(changed).getBoolean("passwordChangeRequired")).isFalse();
        // the session cookie works over plain HTTP: authenticated call
        assertThat(admin.get("/api/admin/targets").statusCode()).isEqualTo(200);
        assertThat(server.output()).doesNotContain(NEW_PASSWORD).doesNotContain(EmbeddedInkboard.BOOTSTRAP_PASSWORD);

        // the old password is gone, the new one works in a second "browser"
        ApiClient other = server.client();
        assertThat(other.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(401);
        assertThat(other.login(NEW_PASSWORD).statusCode()).isEqualTo(200);
        assertThat(ApiClient.json(other.get("/api/admin/session")).getBoolean("passwordChangeRequired")).isFalse();

        // no proxy is trusted by default: a forged X-Forwarded-Proto does not make the cookie Secure
        ApiClient forging = server.client();
        HttpResponse<String> forged = forging.login(NEW_PASSWORD, "X-Forwarded-Proto", "https");
        assertThat(forged.statusCode()).isEqualTo(200);
        assertThat(forged.headers().firstValue("Set-Cookie").orElseThrow()).doesNotContain("Secure");
        assertThat(forging.get("/api/admin/targets").statusCode()).isEqualTo(200);
    }

    /** A2: session fixation protection; a new session id and a new CSRF token on every login. */
    @Test
    @Order(7)
    void everyLoginIssuesANewSessionIdAndANewCsrfToken() throws Exception {
        ApiClient browser = server.client();
        String anonymousCsrf = ApiClient.json(browser.get("/api/admin/session")).getString("csrfToken");

        HttpResponse<String> first = browser.login(NEW_PASSWORD);
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        String firstCookie = sessionCookie(first);
        String firstCsrf = browser.csrfToken();
        assertThat(firstCsrf).isNotBlank().isNotEqualTo(anonymousCsrf);
        assertThat(browser.getWithCookie("/api/admin/targets", firstCookie).statusCode()).isEqualTo(200);

        // logging in again (e.g. with a planted cookie) replaces the session instead of reusing it
        HttpResponse<String> second = browser.login(NEW_PASSWORD);
        assertThat(second.statusCode()).as(second.body()).isEqualTo(200);
        String secondCookie = sessionCookie(second);
        assertThat(secondCookie).isNotEqualTo(firstCookie);
        assertThat(browser.csrfToken()).isNotEqualTo(firstCsrf);
        assertThat(browser.getWithCookie("/api/admin/targets", firstCookie).statusCode()).isEqualTo(401);
        assertThat(browser.getWithCookie("/api/admin/targets", secondCookie).statusCode()).isEqualTo(200);
        // the old CSRF token is worthless for the new session
        assertThat(ApiClient.json(browser.get("/api/admin/session")).getString("csrfToken"))
                .isEqualTo(browser.csrfToken());
    }

    private static String sessionCookie(HttpResponse<String> login) {
        String header = login.headers().firstValue("Set-Cookie").orElseThrow();
        return header.substring(0, header.indexOf(';'));
    }

    @Test
    @Order(5)
    void mutatingRequestsNeedTheCsrfTokenOfTheSession() throws Exception {
        HttpResponse<String> response = admin.postWithoutCsrf("/api/admin/targets",
                Json.createObjectBuilder().add("name", "csrf").build());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(ApiClient.json(response).getString("code")).isEqualTo("csrf_invalid");
    }

    @Test
    @Order(6)
    void allModulesAreInstalled() throws Exception {
        JsonArray modules = Json.createReader(new java.io.StringReader(admin.get("/api/admin/modules").body()))
                .readArray();

        assertThat(modules.stream().map(module -> module.asJsonObject().getString("id")).toList())
                .containsExactly("core", "calendar", "mealplan", "messages", "photo", "todo", "transit", "waste",
                        "weather", "wifi");
        JsonArray widgetTypes = Json.createReader(new java.io.StringReader(admin.get("/api/admin/widget-types").body()))
                .readArray();
        assertThat(widgetTypes.stream().map(widget -> widget.asJsonObject().getString("id")).toList())
                .containsExactlyInAnyOrder("calendar.agenda", "calendar.today", "calendar.week", "core.battery",
                        "core.clock", "core.text", "mealplan.week", "todo.list",
                        "messages.message", "photo.daily", "transit.departures", "waste.next", "weather.current",
                        "weather.forecast", "weather.hourly", "weather.sunmoon", "weather.warnings", "wifi.qr");
        // the editor's palette has a heading for every module a widget type comes from (review 2026-12-07:
        // "messages" was shown as its raw id)
        for (String lang : List.of("de", "en")) {
            JsonObject bundle = ApiClient.json(admin.get("/editor/messages/" + lang + ".json"));
            for (JsonValue widget : widgetTypes) {
                String module = widget.asJsonObject().getString("module");
                assertThat(bundle.containsKey("module." + module)).as("module.%s in %s.json", module, lang).isTrue();
            }
        }
        JsonObject clock = widgetTypes.stream().map(JsonValue::asJsonObject)
                .filter(widget -> widget.getString("id").equals("core.clock")).findFirst().orElseThrow();
        assertThat(clock.getString("module")).isEqualTo("core");
        assertThat(clock.getJsonObject("name").getString("de")).isEqualTo("Datum und Uhrzeit");
        assertThat(clock.getJsonObject("configSchema").getJsonArray("fields").getJsonObject(0).getString("type"))
                .isEqualTo("boolean");
    }

    @Test
    @Order(10)
    void createATargetWithThePaperwhiteDefaults() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets",
                Json.createObjectBuilder().add("name", "Küche").build());

        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject target = ApiClient.json(created);
        targetId = target.getString("id");
        token = target.getString("accessToken");
        assertThat(target.getString("name")).isEqualTo("Küche");
        assertThat(target.getInt("width")).isEqualTo(1072);
        assertThat(target.getInt("height")).isEqualTo(1448);
        assertThat(target.getInt("grayLevels")).isEqualTo(16);
        assertThat(target.getInt("rotation")).isZero();
        assertThat(target.getString("locale")).isEqualTo("de-DE");
        assertThat(target.getJsonObject("status").getString("state")).isEqualTo("NEVER_SEEN");
        assertThat(target.getBoolean("footerEnabled")).isTrue();
        assertThat(target.getString("footerCorner")).isEqualTo("bottom-right");
        // M9 battery review: every 30 minutes, quiet hours 23:00-05:00, with the device plan and estimate
        assertThat(target.getInt("refreshSeconds")).isEqualTo(1800);
        assertThat(target.getJsonObject("quietHours").toString()).isEqualTo("{\"start\":\"23:00\",\"end\":\"05:00\"}");
        assertThat(target.getJsonObject("refreshPlan").getString("schedule")).isEqualTo("*/30 5-22 * * *");
        assertThat(target.getJsonObject("refreshPlan").getJsonNumber("wakesPerDay").doubleValue()).isEqualTo(36.0);
        assertThat(target.getJsonObject("refreshPlan").getInt("batteryDays")).isEqualTo(30);
        JsonObject grid = target.getJsonObject("grid");
        assertThat(grid.getInt("cols")).isEqualTo(12);
        assertThat(grid.getInt("rows")).isEqualTo(16);
        assertThat(grid.getJsonObject("content").toString())
                .isEqualTo("{\"x\":0,\"y\":0,\"width\":1072,\"height\":1412}");
        assertThat(grid.getJsonObject("footer").toString())
                .isEqualTo("{\"enabled\":true,\"position\":\"bottom\",\"height\":36}");
        assertThat(target.isNull("battery")).isTrue();
        assertThat(target.isNull("lastSeen")).isTrue();
        assertThat(token).hasSizeGreaterThanOrEqualTo(40);
    }

    @Test
    @Order(11)
    void invalidTargetsAreRejectedWithDetails() throws Exception {
        HttpResponse<String> response = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "").add("rotation", 45).add("locale", "fr-FR").add("footerCorner", "middle").build());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(response).getString("code")).isEqualTo("validation_failed");
        assertThat(ApiClient.json(response).getJsonObject("fields").keySet())
                .contains("name", "rotation", "locale", "footerCorner");
    }

    @Test
    @Order(12)
    void withoutPagesTheKindleGetsANoticeImage() throws Exception {
        HttpResponse<byte[]> image = admin.getBytes(imagePath(token, ""));

        assertThat(image.statusCode()).isEqualTo(200);
        assertKindlePng(image.body(), 1072, 1448);
    }

    @Test
    @Order(13)
    void theTokenCanComeInAHeaderWhichWinsOverTheQuery() throws Exception {
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        String base = server.baseUrl() + "/api/targets/" + targetId + "/image.png";
        HttpResponse<byte[]> header = client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base))
                .header("X-Inkboard-Token", token).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(header.statusCode()).isEqualTo(200);
        assertKindlePng(header.body(), 1072, 1448);

        HttpResponse<byte[]> wrongHeader = client.send(java.net.http.HttpRequest.newBuilder(
                java.net.URI.create(base + "?token=" + encode(token))).header("X-Inkboard-Token", "wrong").GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(wrongHeader.statusCode()).as("the header wins over a correct query token").isEqualTo(401);

        HttpResponse<byte[]> wrongQuery = client.send(java.net.http.HttpRequest.newBuilder(
                java.net.URI.create(base + "?token=wrong")).header("X-Inkboard-Token", token).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(wrongQuery.statusCode()).isEqualTo(200);
    }

    @Test
    @Order(20)
    void addAPageWithAClockWidget() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Start")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "core.clock").add("x", 0).add("y", 0).add("w", 12).add("h", 4)
                        .add("config", Json.createObjectBuilder().add("align", "center"))))
                .build());

        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject page = ApiClient.json(created);
        pageId = page.getString("id");
        assertThat(page.getString("name")).isEqualTo("Start");
        assertThat(page.getInt("position")).isZero();
        assertThat(page.getInt("widgetCount")).isEqualTo(1);
        JsonObject layout = ApiClient.json(admin.get("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout"));
        assertThat(layout.getString("pageId")).isEqualTo(pageId);
        assertThat(layout.getInt("version")).isZero();
        assertThat(layout.getInt("columns")).isEqualTo(12);
        assertThat(layout.getInt("rows")).isEqualTo(16);
        assertThat(layout.getJsonObject("grid").getJsonObject("content").getInt("height")).isEqualTo(1412);
        JsonObject widget = layout.getJsonArray("widgets").getJsonObject(0);
        assertThat(widget.getString("type")).isEqualTo("core.clock");
        // stored with the defaults of the widget type completed
        assertThat(widget.getJsonObject("config").getString("align")).isEqualTo("center");
        assertThat(widget.getJsonObject("config").getBoolean("showDate")).isTrue();
    }

    @Test
    @Order(21)
    void widgetsOutsideTheGridOrWithAWrongConfigAreRejected() throws Exception {
        HttpResponse<String> response = admin.put("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout",
                Json.createObjectBuilder().add("version", 0).add("widgets", Json.createArrayBuilder()
                        .add(Json.createObjectBuilder().add("type", "core.clock").add("x", 10).add("y", 0)
                                .add("w", 4).add("h", 2))
                        .add(Json.createObjectBuilder().add("type", "core.text").add("x", 0).add("y", 5)
                                .add("w", 4).add("h", 2).add("config", Json.createObjectBuilder().add("size", "huge")))
                        .add(Json.createObjectBuilder().add("type", "nope.widget"))).build());

        assertThat(response.statusCode()).isEqualTo(400);
        JsonObject fields = ApiClient.json(response).getJsonObject("fields");
        assertThat(fields.getString("widgets[0]")).startsWith("outside of the grid");
        assertThat(fields.keySet()).contains("widgets[1].config.size", "widgets[2].type");
    }

    @Test
    @Order(22)
    void theLayoutIsSavedWithAnOptimisticVersion() throws Exception {
        String path = "/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout";
        JsonObject stored = ApiClient.json(admin.get(path));
        String clockId = stored.getJsonArray("widgets").getJsonObject(0).getString("id");
        JsonArray widgets = Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("type", "core.text").add("x", 0).add("y", 4).add("w", 6)
                        .add("h", 2).add("config", Json.createObjectBuilder().add("text", "Grüße")))
                .add(Json.createObjectBuilder().add("id", clockId).add("type", "core.clock").add("x", 0).add("y", 0)
                        .add("w", 12).add("h", 4).add("config", Json.createObjectBuilder().add("align", "center")))
                .build();

        HttpResponse<String> overlapping = admin.put(path, Json.createObjectBuilder().add("version", 0)
                .add("widgets", Json.createArrayBuilder().add(widgets.get(1)).add(Json.createObjectBuilder()
                        .add("type", "core.text").add("x", 2).add("y", 2).add("w", 4).add("h", 2))).build());
        assertThat(overlapping.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(overlapping).getJsonObject("fields").getString("widgets[1]"))
                .isEqualTo("overlaps widgets[0]");

        HttpResponse<String> saved = admin.put(path, Json.createObjectBuilder().add("version", 0)
                .add("widgets", widgets).build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        JsonObject layout = ApiClient.json(saved);
        assertThat(layout.getInt("version")).isEqualTo(1);
        // in request order, the existing widget keeps its id
        assertThat(layout.getJsonArray("widgets").getJsonObject(0).getString("type")).isEqualTo("core.text");
        assertThat(layout.getJsonArray("widgets").getJsonObject(1).getString("id")).isEqualTo(clockId);

        HttpResponse<String> stale = admin.put(path, Json.createObjectBuilder().add("version", 0)
                .add("widgets", Json.createArrayBuilder()).build());
        assertThat(stale.statusCode()).isEqualTo(409);
        JsonObject conflict = ApiClient.json(stale);
        assertThat(conflict.getString("code")).isEqualTo("conflict");
        assertThat(conflict.getJsonObject("current").getInt("version")).isEqualTo(1);
        assertThat(conflict.getJsonObject("current").getJsonArray("widgets")).hasSize(2);

        HttpResponse<String> renamed = admin.patch("/api/admin/targets/" + targetId + "/pages/" + pageId,
                Json.createObjectBuilder().add("name", "Morgen").build());
        assertThat(ApiClient.json(renamed).getString("name")).isEqualTo("Morgen");
        assertThat(ApiClient.json(renamed).getInt("widgetCount")).isEqualTo(2);
    }

    @Test
    @Order(30)
    void theKindleImageIsA1072x1448GrayscalePngWithAtMost16Levels() throws Exception {
        HttpResponse<byte[]> image = admin.getBytes(imagePath(token,
                "&battery=73&charging=1&wifi=61&fw=5.16.2.1.1&model=PW3&uptime=3600&script=2&temp=24&storage=900"
                        + "&mem=120&sched=1&last=ok&future=param"));

        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).contains("image/png");
        // contract of the Kindle fetch script: refresh hint 1800 s = every 30 minutes outside the quiet hours
        // 23:00-05:00 (M9 defaults), in the target's zone
        assertThat(image.headers().firstValue("X-Inkboard-Schedule")).contains("*/30 5-22 * * *");
        assertThat(image.headers().firstValue("X-Inkboard-Timezone")).contains("Europe/Berlin");
        int refresh = Integer.parseInt(image.headers().firstValue("X-Inkboard-Refresh").orElseThrow());
        int hour = java.time.ZonedDateTime.now(java.time.ZoneId.of("Europe/Berlin")).getHour();
        if (hour >= 5 && hour < 23) {
            assertThat(refresh).isEqualTo(1800);
        } else {
            // inside the quiet hours: the time until they end
            assertThat(refresh).isBetween(1800, 6 * 3600 + 60);
        }
        assertThat(image.headers().firstValue("Cache-Control")).contains("no-store");
        assertKindlePng(image.body(), 1072, 1448);
    }

    @Test
    @Order(31)
    void theVisitIsRecordedWithItsTelemetryAndTheTargetIsOnline() throws Exception {
        JsonObject target = ApiClient.json(admin.get("/api/admin/targets/" + targetId));

        assertThat(target.getJsonObject("status").getString("state")).isEqualTo("ONLINE");
        assertThat(target.getJsonObject("status").getJsonArray("flags")).isEmpty();
        assertThat(target.isNull("lastSeen")).isFalse();
        JsonObject telemetry = target.getJsonObject("telemetry");
        assertThat(telemetry.getInt("battery")).isEqualTo(73);
        assertThat(telemetry.getBoolean("charging")).isTrue();
        assertThat(telemetry.getInt("wifi")).isEqualTo(61);
        assertThat(telemetry.getString("firmware")).isEqualTo("5.16.2.1.1");
        assertThat(telemetry.getInt("temperature")).isEqualTo(24);
        assertThat(telemetry.getInt("storageMiB")).isEqualTo(900);
        assertThat(telemetry.getInt("memoryMiB")).isEqualTo(120);
        assertThat(telemetry.getBoolean("scheduled")).isTrue();
        assertThat(telemetry.getString("lastResult")).isEqualTo("ok");
        assertThat(telemetry.getString("model")).isEqualTo("PW3");
        assertThat(telemetry.getJsonNumber("uptimeSeconds").longValue()).isEqualTo(3600);
        assertThat(telemetry.getInt("script")).isEqualTo(2);  // the current fetch script (M9: version 2)
        JsonArray history = Json.createReader(new java.io.StringReader(
                admin.get("/api/admin/targets/" + targetId + "/battery-history").body())).readArray();
        assertThat(history).hasSize(1);
        assertThat(history.getJsonObject(0).getInt("level")).isEqualTo(73);

        JsonObject status = ApiClient.json(admin.get("/api/admin/status"));
        assertThat(status.getJsonArray("targets").getJsonObject(0).getString("state")).isEqualTo("ONLINE");
        assertThat(status.getJsonArray("dataSources")).isEmpty();
    }

    @Test
    @Order(32)
    void garbageTelemetryAndGarbageParametersNeverBreakTheImage() throws Exception {
        String garbage = "&battery=" + encode("101%") + "&charging=maybe&wifi=" + encode("<script>alert(1)</script>")
                + "&fw=" + encode("x".repeat(500)) + "&model=" + encode("PW3\nX-Injected: 1") + "&uptime=-5"
                + "&script=" + encode("1;rm -rf") + "&action=" + encode("sideways") + "&battery=50"
                + "&last=" + encode("size;x") + "&sched=2&temp=" + encode("1e9");
        HttpResponse<byte[]> image = admin.getBytes(imagePath(token, garbage));

        assertThat(image.statusCode()).isEqualTo(200);
        assertKindlePng(image.body(), 1072, 1448);
        JsonObject telemetry = ApiClient.json(admin.get("/api/admin/targets/" + targetId)).getJsonObject("telemetry");
        // the stored values of the previous visit are kept
        assertThat(telemetry.getInt("battery")).isEqualTo(73);
        assertThat(telemetry.getBoolean("charging")).isTrue();
        assertThat(telemetry.getInt("wifi")).isEqualTo(61);
        assertThat(telemetry.getString("model")).isEqualTo("PW3");
    }

    @Test
    @Order(33)
    void aWrongMissingOrForeignTokenGives401WithoutRevealingWhetherTheTargetExists() throws Exception {
        HttpResponse<byte[]> wrong = admin.getBytes(imagePath("x".repeat(43), ""));
        HttpResponse<byte[]> missing = admin.getBytes("/api/targets/" + targetId + "/image.png");
        HttpResponse<byte[]> unknownTarget = admin.getBytes(
                "/api/targets/00000000-0000-4000-8000-000000000000/image.png?token=" + token);
        HttpResponse<byte[]> notAnId = admin.getBytes("/api/targets/..%2F..%2Fetc/image.png?token=" + token);
        ApiClient anonymous = server.client();
        HttpResponse<byte[]> anonymousWrong = anonymous.getBytes(imagePath("nope", ""));

        for (HttpResponse<byte[]> response : List.of(wrong, missing, unknownTarget, anonymousWrong)) {
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(new String(response.body(), StandardCharsets.UTF_8))
                    .isEqualTo(new String(wrong.body(), StandardCharsets.UTF_8));
        }
        assertThat(notAnId.statusCode()).isIn(400, 401, 404);
        assertThat(server.output()).doesNotContain(token);
    }

    @Test
    @Order(34)
    void previewsUseTheSameRendererAndAreGrayscalePngs() throws Exception {
        HttpResponse<byte[]> page = admin.getBytes("/api/admin/targets/" + targetId + "/pages/" + pageId
                + "/preview.png");
        assertThat(page.statusCode()).isEqualTo(200);
        assertKindlePng(page.body(), 1072, 1448);

        JsonObject stored = ApiClient.json(admin.get("/api/admin/targets/" + targetId + "/pages/" + pageId
                + "/layout"));
        String widgetId = stored.getJsonArray("widgets").getJsonObject(0).getString("id");
        HttpResponse<byte[]> widget = admin.getBytes("/api/admin/targets/" + targetId + "/pages/" + pageId
                + "/widgets/" + widgetId + "/preview.png");
        assertThat(widget.statusCode()).isEqualTo(200);
        PngInfo info = PngInfo.of(widget.body());
        assertThat(info.width()).as("6 of 12 columns").isEqualTo(536);
        assertThat(info.colorType()).isZero();

        // a fixed render clock gives identical images; view=logical equals device for rotation 0
        String at = "&at=" + encode("2026-12-06T08:15:00+01:00");
        String preview = "/api/admin/targets/" + targetId + "/pages/" + pageId + "/preview.png?view=device" + at;
        byte[] first = admin.getBytes(preview).body();
        assertThat(admin.getBytes(preview).body()).isEqualTo(first);
        assertThat(admin.getBytes(preview.replace("view=device", "view=logical")).body()).isEqualTo(first);
        assertThat(admin.getBytes(preview.replace(at, "&at=" + encode("2026-12-06T09:15:00+01:00"))).body())
                .isNotEqualTo(first);
        assertThat(admin.getBytes(preview.replace(at, "&at=yesterday")).statusCode()).isEqualTo(400);
        assertThat(admin.getBytes(preview.replace("view=device", "view=sideways")).statusCode()).isEqualTo(400);

        HttpResponse<byte[]> draft = admin.postBytes("/api/admin/targets/" + targetId + "/pages/" + pageId
                + "/preview.png?view=logical", Json.createObjectBuilder().add("widgets", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("type", "core.clock").add("x", 0).add("y", 0).add("w", 12)
                        .add("h", 4))).build());
        assertThat(draft.statusCode()).isEqualTo(200);
        assertKindlePng(draft.body(), 1072, 1448);

        HttpResponse<byte[]> unsaved = admin.postBytes("/api/admin/targets/" + targetId + "/widget-preview.png",
                Json.createObjectBuilder().add("type", "core.text").add("w", 6).add("h", 2)
                        .add("config", Json.createObjectBuilder().add("text", "Grüße aus der Küche")).build());
        assertThat(unsaved.statusCode()).isEqualTo(200);
        assertThat(PngInfo.of(unsaved.body()).grays()).hasSizeLessThanOrEqualTo(16);
    }

    /**
     * A3: the device preview at an instant is byte-identical to the Kindle image rendered at that
     * instant. The server renders with its own clock; everything on the page has minute resolution,
     * so a preview at the instant the Kindle request started matches unless a minute boundary was
     * crossed in between (then the attempt is repeated).
     */
    @Test
    @Order(35)
    void theDevicePreviewAtAnInstantIsByteIdenticalToTheKindleImage() throws Exception {
        String preview = "/api/admin/targets/" + targetId + "/pages/" + pageId + "/preview.png?view=device&at=";
        for (int attempt = 0; attempt < 3; attempt++) {
            java.time.Instant before = java.time.Instant.now();
            HttpResponse<byte[]> kindle = admin.getBytes(imagePath(token, ""));
            java.time.Instant after = java.time.Instant.now();
            if (!before.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
                    .equals(after.truncatedTo(java.time.temporal.ChronoUnit.MINUTES))) {
                continue;
            }
            assertThat(kindle.statusCode()).isEqualTo(200);
            HttpResponse<byte[]> atPreview = admin.getBytes(preview + encode(before.toString()));
            assertThat(atPreview.statusCode()).isEqualTo(200);
            assertThat(atPreview.body()).isEqualTo(kindle.body());
            return;
        }
        throw new AssertionError("three attempts crossed a minute boundary");
    }

    @Test
    @Order(40)
    void regeneratingTheTokenInvalidatesTheOldOne() throws Exception {
        HttpResponse<String> response = admin.post("/api/admin/targets/" + targetId + "/token", null);

        assertThat(response.statusCode()).isEqualTo(200);
        String fresh = ApiClient.json(response).getString("accessToken");
        assertThat(fresh).isNotEqualTo(token);
        assertThat(admin.getBytes(imagePath(token, "")).statusCode()).isEqualTo(401);
        assertThat(admin.getBytes(imagePath(fresh, "")).statusCode()).isEqualTo(200);
        token = fresh;
    }

    @Test
    @Order(45)
    void theAdminDownloadsABackupOfTheDatabase() throws Exception {
        HttpResponse<byte[]> response = admin.getBytes("/api/admin/backup");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/gzip");
        assertThat(response.headers().firstValue("Content-Disposition").orElseThrow())
                .matches("attachment; filename=\"inkboard-backup-\\d{8}-\\d{6}Z\\.sql\\.gz\"");
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        String script;
        try (var in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(response.body()))) {
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(script).startsWith("-- Inkboard backup").contains("BEGIN;", "COPY core_target ", "COPY core_page ",
                "COPY todo_item ", "COPY calendar_subscription ").endsWith("COMMIT;\n");
        // never without a session
        assertThat(server.client().getBytes("/api/admin/backup").statusCode()).isEqualTo(401);
    }

    @Test
    @Order(50)
    void deletingTheTargetRemovesEverything() throws Exception {
        assertThat(admin.delete("/api/admin/targets/" + targetId).statusCode()).isEqualTo(204);

        assertThat(admin.get("/api/admin/targets/" + targetId).statusCode()).isEqualTo(404);
        assertThat(admin.getBytes(imagePath(token, "")).statusCode()).isEqualTo(401);
    }

    @Test
    @Order(60)
    void logoutEndsTheSession() throws Exception {
        assertThat(admin.post("/api/admin/logout", null).statusCode()).isEqualTo(204);

        assertThat(admin.get("/api/admin/targets").statusCode()).isEqualTo(401);
    }

    private static String imagePath(String accessToken, String more) {
        return "/api/targets/" + targetId + "/image.png?token=" + encode(accessToken) + more;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    static void assertKindlePng(byte[] png, int width, int height) throws Exception {
        PngInfo info = PngInfo.of(png);
        assertThat(info.width()).isEqualTo(width);
        assertThat(info.height()).isEqualTo(height);
        assertThat(info.bitDepth()).as("bit depth").isEqualTo(8);
        assertThat(info.colorType()).as("PNG color type 0 = grayscale").isZero();
        assertThat(info.grays()).as("distinct gray values").hasSizeGreaterThan(1).hasSizeLessThanOrEqualTo(16);
    }
}
