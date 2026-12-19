package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * E2E of playlist date ranges, exclusive pages and per-window refresh intervals (2026-12-19) against the deployed WAR:
 * the playlist API (save, read back, validation, 409), the "what shows when" check, the Kindle endpoint (which page,
 * {@code X-Inkboard-Schedule}, {@code X-Inkboard-Refresh}) and the kindle-dash {@code env.sh}.
 *
 * <p>Clock: the deployed WAR has no test clock (see LayoutEditorIT), so the date is pinned through the target's zone
 * instead: an {@code Etc/GMT} zone in which it is 12:xx now, so "today" of the target cannot change during the test,
 * and the dates of the playlist are that day (on), ten days later (off: beyond the 8-day schedule horizon) and
 * yesterday (expired). The schedule for the fixed date 2026-12-26 is covered with a fixed clock by
 * {@code PlaylistDatesComponentTest} and {@code PlaylistScheduleTest} in the core.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PlaylistDatesIT {

    private static final String NEW_PASSWORD = "a-playlist-password";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static ZoneId zone;
    private static LocalDate today;
    private static String targetId;
    private static String token;
    private static String start;
    private static String visit;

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
        today = LocalDate.now(zone);
    }

    @AfterAll
    static void stop() throws Exception {
        if (server != null) {
            server.close();
        }
    }

    @Test
    @Order(1)
    void createATargetWithAStartAndAVisitPage() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").add("timezone", zone.getId()).add("refreshSeconds", 1800).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        targetId = ApiClient.json(created).getString("id");
        token = ApiClient.json(created).getString("accessToken");
        start = page("Start", "Guten Tag");
        visit = page("Besuch", "Willkommen!");
    }

    @Test
    @Order(2)
    void savingAndReadingDateRangesExclusiveFlagsAndIntervals() throws Exception {
        JsonObject saved = save(today, today);
        JsonObject entry = saved.getJsonArray("entries").getJsonObject(1);
        assertThat(entry.getString("pageId")).isEqualTo(visit);
        assertThat(entry.getString("validFrom")).isEqualTo(today.toString());
        assertThat(entry.getString("validUntil")).isEqualTo(today.toString());
        assertThat(entry.getBoolean("exclusive")).isTrue();
        assertThat(entry.getBoolean("expired")).isFalse();
        assertThat(entry.getJsonArray("windows").getJsonObject(0).getInt("refreshMinutes")).isEqualTo(5);
        JsonObject first = saved.getJsonArray("entries").getJsonObject(0);
        assertThat(first.isNull("validFrom")).isTrue();
        assertThat(first.getBoolean("exclusive")).isFalse();
        assertThat(ApiClient.json(admin.get(targets("/playlist")))).isEqualTo(saved);
    }

    @Test
    @Order(3)
    void invalidRangesAndIntervalsAreFieldErrorsAndAStaleVersionIsAConflict() throws Exception {
        int version = ApiClient.json(admin.get(targets("/playlist"))).getInt("version");
        HttpResponse<String> inverted = admin.put(targets("/playlist"), playlist(version, today.plusDays(1), today, 5));
        assertThat(inverted.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(inverted).getJsonObject("fields").getString("entries[1].validUntil"))
                .isEqualTo("must not be before validFrom");
        HttpResponse<String> interval = admin.put(targets("/playlist"), playlist(version, today, today, 31));
        assertThat(interval.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(interval).getJsonObject("fields").getString("entries[1].windows[0].refreshMinutes"))
                .isEqualTo("must be 1..30 minutes or null");
        HttpResponse<String> tooLong = admin.put(targets("/playlist"), playlist(version, today, today.plusDays(400), 5));
        assertThat(tooLong.statusCode()).isEqualTo(400);

        HttpResponse<String> stale = admin.put(targets("/playlist"), playlist(version - 1, today, today, 5));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(stale).getJsonObject("current").getJsonArray("entries").getJsonObject(1)
                .getBoolean("exclusive")).isTrue();
    }

    @Test
    @Order(4)
    void onItsDateOnlyTheVisitPageIsShownAndTheDeviceFetchesEveryFiveMinutes() throws Exception {
        HttpResponse<byte[]> image = kindle("");
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).hasValue("image/png");
        assertThat(shownBy(image)).isEqualTo("Besuch");
        String schedule = image.headers().firstValue("X-Inkboard-Schedule").orElseThrow();
        assertThat(schedule).contains(dated(today));
        assertThat(image.headers().firstValue("X-Inkboard-Refresh")).hasValue("300");
        assertThat(shownBy(kindle("&action=next"))).as("the only exclusive page").isEqualTo("Besuch");

        JsonObject check = ApiClient.json(admin.post(targets("/playlist/check"), Json.createObjectBuilder()
                .add("at", today.atTime(12, 0).toString()).build()));
        assertThat(check.getJsonArray("pageIds").getValuesAs(JsonString::getString)).containsExactly(visit);
        assertThat(check.getBoolean("exclusive")).isTrue();

        String env = admin.get(targets("/kindle-dash/env.sh")).body();
        assertThat(env).contains(dated(today));
    }

    @Test
    @Order(5)
    void onOtherDatesTheNormalPageAndScheduleApply() throws Exception {
        // ten days ahead: beyond the schedule horizon of 8 days
        save(today.plusDays(10), today.plusDays(10));
        HttpResponse<byte[]> later = kindle("");
        assertThat(shownBy(later)).isEqualTo("Start");
        assertThat(later.headers().firstValue("X-Inkboard-Schedule").orElseThrow())
                .doesNotContain(dated(today)).doesNotContain(dated(today.plusDays(10)));
        assertThat(later.headers().firstValue("X-Inkboard-Refresh")).hasValue("1800");

        // three days ahead: not shown yet, but already in the device schedule
        save(today.plusDays(3), today.plusDays(3));
        HttpResponse<byte[]> soon = kindle("");
        assertThat(shownBy(soon)).isEqualTo("Start");
        assertThat(soon.headers().firstValue("X-Inkboard-Schedule").orElseThrow()).contains(dated(today.plusDays(3)));
        assertThat(soon.headers().firstValue("X-Inkboard-Refresh")).hasValue("1800");

        // yesterday: expired (kept, marked), not shown, not scheduled
        JsonObject expired = save(today.minusDays(1), today.minusDays(1));
        assertThat(expired.getJsonArray("entries").getJsonObject(1).getBoolean("expired")).isTrue();
        HttpResponse<byte[]> after = kindle("");
        assertThat(shownBy(after)).isEqualTo("Start");
        assertThat(after.headers().firstValue("X-Inkboard-Schedule").orElseThrow()).doesNotContain("*/5");
    }

    /** The visit window's expression for one date: every 5 minutes all day. */
    private static String dated(LocalDate date) {
        return "*/5 0-23 " + date.getDayOfMonth() + " " + date.getMonthValue() + " *";
    }

    private static JsonObject save(LocalDate from, LocalDate until) throws Exception {
        int version = ApiClient.json(admin.get(targets("/playlist"))).getInt("version");
        HttpResponse<String> saved = admin.put(targets("/playlist"), playlist(version, from, until, 5));
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(ApiClient.json(saved).getInt("version")).isEqualTo(version + 1);
        return ApiClient.json(saved);
    }

    /** Start (always), visit (exclusive, the range, all day every {@code refresh} minutes). */
    private static JsonObject playlist(int version, LocalDate from, LocalDate until, int refresh) {
        JsonArrayBuilder allDays = Json.createArrayBuilder();
        List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").forEach(allDays::add);
        JsonObjectBuilder visitEntry = Json.createObjectBuilder().add("pageId", visit).add("enabled", true)
                .add("validFrom", from.toString()).add("validUntil", until.toString()).add("exclusive", true)
                .add("windows", Json.createArrayBuilder().add(Json.createObjectBuilder().add("start", "00:00")
                        .add("end", "24:00").add("days", allDays).add("refreshMinutes", refresh)));
        return Json.createObjectBuilder().add("version", version).add("entries", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("pageId", start).add("enabled", true)
                        .add("windows", Json.createArrayBuilder()))
                .add(visitEntry)).build();
    }

    private static String page(String name, String text) throws Exception {
        HttpResponse<String> page = admin.post(targets("/pages"), Json.createObjectBuilder().add("name", name)
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder().add("type", "core.text")
                        .add("x", 0).add("y", 0).add("w", 12).add("h", 4)
                        .add("config", Json.createObjectBuilder().add("text", text))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        return ApiClient.json(page).getString("id");
    }

    private static HttpResponse<byte[]> kindle(String query) throws Exception {
        return admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8) + query);
    }

    /** The page whose device preview at the request's minute (or the next one) equals the Kindle image. */
    private static String shownBy(HttpResponse<byte[]> image) throws Exception {
        assertThat(image.statusCode()).isEqualTo(200);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        for (Instant at : List.of(now, now.minus(1, ChronoUnit.MINUTES))) {
            for (String[] page : List.of(new String[] {"Start", start}, new String[] {"Besuch", visit})) {
                HttpResponse<byte[]> preview = admin.getBytes(targets("/pages/" + page[1]
                        + "/preview.png?view=device&at=" + URLEncoder.encode(at.toString(), StandardCharsets.UTF_8)));
                assertThat(preview.statusCode()).isEqualTo(200);
                if (java.util.Arrays.equals(preview.body(), image.body())) {
                    return page[0];
                }
            }
        }
        return "none";
    }

    private static String targets(String rest) {
        return "/api/admin/targets/" + targetId + rest;
    }
}
