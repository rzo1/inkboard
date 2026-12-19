package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * M7 acceptance over HTTP against the packaged WAR: log in, create a target, save a layout with widgets of
 * several modules (with the 409 of a stale version), draft and saved previews, the playlist with time windows
 * and its "what shows when" check, and the Kindle image: byte-identical to the device preview of the page it
 * shows at the same instant, following the time windows and moving with next/prev.
 *
 * <p>The server renders with its own clock (there is no test clock in the deployed WAR; the Kindle endpoint never
 * takes a time from the client). So the target gets a fixed-offset zone ({@code Etc/GMT±n}) in which it is about
 * noon now, and its windows are placed around that. The shown page is identified by comparing the Kindle PNG with
 * the device previews ({@code view=device&at=}) of every page at the minutes before and after the request.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LayoutEditorIT {

    private static final String NEW_PASSWORD = "an-editor-password";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;
    private static ZoneId zone;
    private static final Map<String, String> PAGES = new LinkedHashMap<>();

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = server.client();
        assertThat(admin.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        assertThat(admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, NEW_PASSWORD).statusCode())
                .isEqualTo(200);
        // a zone in which it is 12:xx now: Etc/GMT-n is UTC+n
        int offset = 12 - ZonedDateTime.now(ZoneOffset.UTC).getHour();
        zone = ZoneId.of(offset == 0 ? "Etc/GMT" : "Etc/GMT" + (offset > 0 ? "-" : "+") + Math.abs(offset));
    }

    @AfterAll
    static void stop() throws Exception {
        if (server != null) {
            server.close();
        }
    }

    @Test
    @Order(1)
    void createATargetWithThreePages() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").add("timezone", zone.getId()).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        targetId = ApiClient.json(created).getString("id");
        token = ApiClient.json(created).getString("accessToken");
        for (String name : List.of("A", "B", "C")) {
            HttpResponse<String> page = admin.post(targets("/pages"), Json.createObjectBuilder().add("name", name)
                    .build());
            assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
            PAGES.put(name, ApiClient.json(page).getString("id"));
        }
        JsonArray pages = Json.createReader(new java.io.StringReader(admin.get(targets("/pages")).body()))
                .readArray();
        assertThat(pages.stream().map(p -> p.asJsonObject().getString("name")).toList()).containsExactly("A", "B",
                "C");
    }

    @Test
    @Order(2)
    void saveALayoutWithWidgetsOfSeveralModules() throws Exception {
        String layoutPath = targets("/pages/" + PAGES.get("A") + "/layout");
        JsonObject layout = ApiClient.json(admin.get(layoutPath));
        assertThat(layout.getInt("version")).isZero();
        assertThat(layout.getJsonObject("grid").getInt("cols")).isEqualTo(12);
        assertThat(layout.getJsonObject("grid").getInt("rows")).isEqualTo(16);

        HttpResponse<String> saved = admin.put(layoutPath, Json.createObjectBuilder().add("version", 0)
                .add("widgets", pageA()).build());

        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        JsonObject stored = ApiClient.json(saved);
        assertThat(stored.getInt("version")).isEqualTo(1);
        assertThat(stored.getJsonArray("widgets").stream().map(w -> w.asJsonObject().getString("type")).toList())
                .containsExactly("core.clock", "core.battery", "core.text", "todo.list", "mealplan.week",
                        "calendar.agenda");
        assertThat(stored.getJsonArray("widgets").getJsonObject(2).getJsonObject("config").getString("text"))
                .isEqualTo("Seite A");
        assertThat(ApiClient.json(admin.get(layoutPath))).isEqualTo(stored);

        // the editor's 409: a stale version gets the current layout
        HttpResponse<String> stale = admin.put(layoutPath, Json.createObjectBuilder().add("version", 0)
                .add("widgets", Json.createArrayBuilder()).build());
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(stale).getString("code")).isEqualTo("conflict");
        assertThat(ApiClient.json(stale).getJsonObject("current")).isEqualTo(stored);

        // the other pages: one text each, so every page looks different
        for (String name : List.of("B", "C")) {
            HttpResponse<String> other = admin.put(targets("/pages/" + PAGES.get(name) + "/layout"),
                    Json.createObjectBuilder().add("version", 0).add("widgets", Json.createArrayBuilder()
                            .add(widget("core.clock", 0, 0, 12, 3, Json.createObjectBuilder()))
                            .add(widget("core.text", 0, 3, 12, 4, Json.createObjectBuilder().add("text",
                                    "Seite " + name)))).build());
            assertThat(other.statusCode()).as(other.body()).isEqualTo(200);
        }
    }

    @Test
    @Order(3)
    void theDraftPreviewOfTheSavedWidgetsIsTheSavedPreview() throws Exception {
        String at = encode(Instant.now().truncatedTo(ChronoUnit.MINUTES).toString());
        String preview = targets("/pages/" + PAGES.get("A") + "/preview.png?view=device&at=" + at);
        HttpResponse<byte[]> saved = admin.getBytes(preview);
        HttpResponse<byte[]> draft = admin.postBytes(preview, Json.createObjectBuilder().add("widgets", pageA())
                .build());

        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(saved.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(draft.body()).isEqualTo(saved.body());
        PngInfo info = PngInfo.of(saved.body());
        assertThat(info.width()).isEqualTo(1072);
        assertThat(info.height()).isEqualTo(1448);
        assertThat(info.grays()).hasSizeLessThanOrEqualTo(16);

        JsonObject layout = ApiClient.json(admin.get(targets("/pages/" + PAGES.get("A") + "/layout")));
        String textId = layout.getJsonArray("widgets").getJsonObject(2).getString("id");
        HttpResponse<byte[]> one = admin.getBytes(targets("/pages/" + PAGES.get("A") + "/widgets/" + textId
                + "/preview.png?at=" + at));
        HttpResponse<byte[]> unsaved = admin.postBytes(targets("/widget-preview.png?at=" + at),
                Json.createObjectBuilder().add("type", "core.text").add("w", 12).add("h", 3)
                        .add("config", Json.createObjectBuilder().add("text", "Seite A")).build());
        assertThat(one.statusCode()).isEqualTo(200);
        assertThat(unsaved.body()).as("the same widget, saved or not").isEqualTo(one.body());
    }

    @Test
    @Order(4)
    void thePlaylistIsSavedWithTimeWindowsAndAStaleVersionIsAConflict() throws Exception {
        JsonObject playlist = ApiClient.json(admin.get(targets("/playlist")));
        int version = playlist.getInt("version");
        assertThat(playlist.getJsonArray("entries").stream().map(e -> e.asJsonObject().getString("pageId")).toList())
                .containsExactlyElementsOf(PAGES.values());

        String today = today();
        // A: around now (12:xx local); B: this evening only; C: always
        JsonObject body = Json.createObjectBuilder().add("version", version).add("entries", Json.createArrayBuilder()
                .add(entry("A", true, window("10:00", "15:00", today)))
                .add(entry("B", true, window("18:00", "24:00", today)))
                .add(entry("C", true))).build();
        HttpResponse<String> saved = admin.put(targets("/playlist"), body);

        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(ApiClient.json(saved).getInt("version")).isEqualTo(version + 1);
        assertThat(ApiClient.json(saved).getJsonArray("entries").getJsonObject(1).getJsonArray("windows")
                .getJsonObject(0)).isEqualTo(Json.createObjectBuilder().add("start", "18:00").add("end", "24:00")
                        .add("days", Json.createArrayBuilder().add(today)).build());
        assertThat(ApiClient.json(admin.get(targets("/playlist")))).isEqualTo(ApiClient.json(saved));

        HttpResponse<String> stale = admin.put(targets("/playlist"), body);
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(stale).getJsonObject("current")).isEqualTo(ApiClient.json(saved));

        HttpResponse<String> invalid = admin.put(targets("/playlist"), Json.createObjectBuilder()
                .add("version", version + 1).add("entries", Json.createArrayBuilder()
                        .add(entry("A", true, window("10:00", "10:00", today))).add(entry("B", true)))
                .build());
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(invalid).getJsonObject("fields").keySet())
                .contains("entries[0].windows[0].end");
        HttpResponse<String> missingPage = admin.put(targets("/playlist"), Json.createObjectBuilder()
                .add("version", version + 1).add("entries", Json.createArrayBuilder()
                        .add(entry("A", true)).add(entry("B", true))).build());
        assertThat(missingPage.statusCode()).isEqualTo(400);
    }

    @Test
    @Order(5)
    void theCheckTellsWhatTheTargetShowsWhen() throws Exception {
        LocalDateTime local = LocalDateTime.now(zone);
        String day = local.toLocalDate().toString();

        assertThat(check(day + "T12:30")).containsExactly(PAGES.get("A"), PAGES.get("C"));
        assertThat(check(day + "T19:00")).containsExactly(PAGES.get("B"), PAGES.get("C"));
        assertThat(check(day + "T08:00")).containsExactly(PAGES.get("C"));
        // an unsaved playlist: C disabled, nothing at 08:00 -> the built-in page
        JsonObject draft = Json.createObjectBuilder().add("at", day + "T08:00").add("entries",
                Json.createArrayBuilder().add(entry("A", true, window("10:00", "15:00", today())))
                        .add(entry("B", true, window("18:00", "24:00", today()))).add(entry("C", false))).build();
        JsonObject builtin = ApiClient.json(admin.post(targets("/playlist/check"), draft));
        assertThat(builtin.getBoolean("builtin")).isTrue();
        assertThat(builtin.getJsonArray("pageIds")).isEmpty();
        assertThat(admin.post(targets("/playlist/check"), Json.createObjectBuilder().add("at", "soon").build())
                .statusCode()).isEqualTo(400);
        assertThat(admin.postWithoutCsrf(targets("/playlist/check"), draft).statusCode()).isEqualTo(403);
    }

    @Test
    @Order(6)
    void theKindleImageIsTheDevicePreviewOfTheEligiblePageAndFollowsNextAndPrev() throws Exception {
        // now (12:xx local) A and C are eligible, B (evening) is not
        assertThat(shown("")).isEqualTo("A");
        assertThat(shown("&action=next")).isEqualTo("C");
        assertThat(shown("&action=next")).as("wraps, B is skipped").isEqualTo("A");
        assertThat(shown("&action=prev")).isEqualTo("C");
        assertThat(shown("&battery=73")).as("no action rotates").isEqualTo("A");
    }

    @Test
    @Order(7)
    void aDisabledPageAndClosedWindowsLeaveTheFallbacks() throws Exception {
        int version = ApiClient.json(admin.get(targets("/playlist"))).getInt("version");
        // nothing eligible now (A's window moved to the evening, C disabled): the built-in page
        HttpResponse<String> saved = admin.put(targets("/playlist"), Json.createObjectBuilder()
                .add("version", version).add("entries", Json.createArrayBuilder()
                        .add(entry("C", false)).add(entry("A", true, window("20:00", "21:00", today())))
                        .add(entry("B", true, window("18:00", "24:00", today())))).build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(shown("&action=next")).isEqualTo("builtin");

        // a disabled page via PATCH also counts, and invalidates the editor's playlist version
        int before = ApiClient.json(admin.get(targets("/playlist"))).getInt("version");
        HttpResponse<String> patched = admin.patch(targets("/pages/" + PAGES.get("C")),
                Json.createObjectBuilder().add("enabled", true).build());
        assertThat(patched.statusCode()).isEqualTo(200);
        assertThat(ApiClient.json(admin.get(targets("/playlist"))).getInt("version")).isGreaterThan(before);
        assertThat(shown("&action=prev")).as("C again, the page order follows the playlist").isEqualTo("C");
        JsonArray pages = Json.createReader(new java.io.StringReader(admin.get(targets("/pages")).body()))
                .readArray();
        assertThat(pages.stream().map(p -> p.asJsonObject().getString("name")).toList()).containsExactly("C", "A",
                "B");
    }

    // ---- helpers -------------------------------------------------------------------------

    /**
     * Fetches the Kindle image and tells which page it shows: the page whose device preview at the minute
     * before or after the request is byte-identical to it ({@code builtin} for the built-in page). Asserts that
     * exactly that kind of match exists, which is the M7 acceptance "preview = Kindle PNG for the same clock".
     */
    private static String shown(String query) throws Exception {
        Instant before = Instant.now();
        HttpResponse<byte[]> kindle = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + encode(token) + query);
        Instant after = Instant.now();
        assertThat(kindle.statusCode()).isEqualTo(200);
        List<String> matches = new ArrayList<>();
        for (Instant at : before.truncatedTo(ChronoUnit.MINUTES).equals(after.truncatedTo(ChronoUnit.MINUTES))
                ? List.of(before) : List.of(before, after)) {
            for (Map.Entry<String, String> page : PAGES.entrySet()) {
                HttpResponse<byte[]> preview = admin.getBytes(targets("/pages/" + page.getValue()
                        + "/preview.png?view=device&at=" + encode(at.toString())));
                assertThat(preview.statusCode()).isEqualTo(200);
                if (java.util.Arrays.equals(preview.body(), kindle.body())) {
                    matches.add(page.getKey());
                }
            }
        }
        if (matches.isEmpty()) {
            // the built-in page has no preview; it never equals a page with a text on it
            PngInfo info = PngInfo.of(kindle.body());
            assertThat(info.width()).isEqualTo(1072);
            return "builtin";
        }
        assertThat(matches).as("exactly one page matches").hasSize(1);
        return matches.getFirst();
    }

    private static List<String> check(String at) throws Exception {
        HttpResponse<String> response = admin.post(targets("/playlist/check"), Json.createObjectBuilder()
                .add("at", at).build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonObject result = ApiClient.json(response);
        assertThat(result.getString("timezone")).isEqualTo(zone.getId());
        return result.getJsonArray("pageIds").getValuesAs(JsonString::getString);
    }

    private static JsonArrayBuilder pageA() {
        return Json.createArrayBuilder()
                .add(widget("core.clock", 0, 0, 9, 3, Json.createObjectBuilder()))
                .add(widget("core.battery", 9, 0, 3, 1, Json.createObjectBuilder()))
                .add(widget("core.text", 0, 3, 12, 3, Json.createObjectBuilder().add("text", "Seite A")))
                .add(widget("todo.list", 0, 6, 6, 5, Json.createObjectBuilder()))
                .add(widget("mealplan.week", 0, 11, 12, 5, Json.createObjectBuilder()))
                .add(widget("calendar.agenda", 6, 6, 6, 5, Json.createObjectBuilder()));
    }

    private static JsonObjectBuilder widget(String type, int x, int y, int w, int h, JsonObjectBuilder config) {
        return Json.createObjectBuilder().add("type", type).add("x", x).add("y", y).add("w", w).add("h", h)
                .add("config", config);
    }

    private static JsonObjectBuilder entry(String page, boolean enabled, JsonObjectBuilder... windows) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (JsonObjectBuilder window : windows) {
            array.add(window);
        }
        return Json.createObjectBuilder().add("pageId", PAGES.get(page)).add("enabled", enabled).add("windows", array);
    }

    private static JsonObjectBuilder window(String start, String end, String day) {
        return Json.createObjectBuilder().add("start", start).add("end", end)
                .add("days", Json.createArrayBuilder().add(day));
    }

    /** Today's weekday in the target's zone, {@code MON}... */
    private static String today() {
        return LocalDateTime.now(zone).getDayOfWeek().name().substring(0, 3).toUpperCase(Locale.ROOT);
    }

    private static String targets(String rest) {
        return "/api/admin/targets/" + targetId + rest;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
