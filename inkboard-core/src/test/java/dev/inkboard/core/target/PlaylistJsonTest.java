package dev.inkboard.core.target;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import dev.inkboard.core.web.ApiException;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.time.DayOfWeek;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The playlist JSON of the admin API (frontend contract "Playlist"). */
class PlaylistJsonTest {

    private static JsonObject json(String text) {
        try (var reader = Json.createReader(new StringReader(text.replace('\'', '"')))) {
            return reader.readObject();
        }
    }

    private static List<String> problems(String text, boolean versionRequired) {
        try {
            PlaylistJson.parse(json(text), versionRequired);
        } catch (ApiException e) {
            assertThat(e.status()).isEqualTo(400);
            assertThat(e.code()).isEqualTo("validation_failed");
            return e.details();
        }
        throw new AssertionError("no problem found in " + text);
    }

    @Test
    void parsesAndWritesTheContractShape() {
        PlaylistJson.Input input = PlaylistJson.parse(json("{'version': 3, 'entries': ["
                + "{'pageId': 'p1', 'enabled': true, 'windows': [{'start': '06:00', 'end': '09:00', 'days': ['MON', 'FRI']},"
                + " {'start': '22:00', 'end': '24:00', 'days': ['SUN']}]},"
                + "{'pageId': 'p2', 'enabled': false, 'windows': []}, {'pageId': 'p3'}]}"), true);

        assertThat(input.version()).isEqualTo(3);
        assertThat(input.entries()).containsExactly(
                new Playlist.Entry("p1", true, List.of(
                        new PageWindow(360, 540, EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)),
                        new PageWindow(22 * 60, 1440, EnumSet.of(DayOfWeek.SUNDAY)))),
                new Playlist.Entry("p2", false, List.of()),
                new Playlist.Entry("p3", true, List.of()));
        JsonObject written = PlaylistJson.json(4, input.entries()).build();
        assertThat(written.getInt("version")).isEqualTo(4);
        assertThat(written.getJsonArray("entries").getJsonObject(0).getJsonArray("windows").getJsonObject(1))
                .isEqualTo(json("{'start': '22:00', 'end': '24:00', 'days': ['SUN']}"));
        assertThat(written.getJsonArray("entries").getJsonObject(0).getJsonArray("windows").getJsonObject(0)
                .getJsonArray("days").getValuesAs(jakarta.json.JsonString::getString)).containsExactly("MON", "FRI");
        assertThat(PlaylistJson.parse(written, true).entries()).isEqualTo(input.entries());
    }

    @Test
    void reportsEveryProblemWithItsFieldPath() {
        assertThat(problems("{'entries': []}", true)).containsExactly("version: required");
        assertThat(problems("{'version': 'x', 'entries': []}", true)).containsExactly("version: must be an integer");
        assertThat(problems("{'version': 1}", true)).containsExactly("entries: required");
        assertThat(problems("{'version': 1, 'entries': [{'pageId': 'a', 'windows': ["
                + "{'start': '24:00', 'end': '25:00', 'days': []},"
                + "{'start': '08:00', 'end': '08:00', 'days': ['MON']},"
                + "{'start': '8:00', 'end': '09:00', 'days': ['MO']},"
                + "{'start': '07:00', 'end': '09:00', 'days': ['MON', 'MON']}]},"
                + "{'pageId': 'a', 'enabled': 'yes'}, 'x']}", true))
                .containsExactly(
                        "entries[0].windows[0].start: must be HH:mm (00:00..23:59)",
                        "entries[0].windows[0].end: must be HH:mm (00:00..24:00)",
                        "entries[0].windows[0].days: at least one weekday",
                        "entries[0].windows[1].end: must differ from the start",
                        "entries[0].windows[2].start: must be HH:mm (00:00..23:59)",
                        "entries[0].windows[2].days: weekdays are MON, TUE, WED, THU, FRI, SAT, SUN",
                        "entries[0].windows[3].days: MON is listed twice",
                        "entries[1].pageId: the page is listed twice",
                        "entries[1].enabled: must be true or false",
                        "entries[2]: must be an object");
    }

    @Test
    void anEndOf0000IsTheEndOfTheDayAndIsWrittenAs2400() {
        PlaylistJson.Input input = PlaylistJson.parse(json("{'version': 1, 'entries': [{'pageId': 'a', 'windows': ["
                + "{'start': '22:00', 'end': '00:00', 'days': ['FRI']}]}]}"), true);

        PageWindow window = input.entries().getFirst().windows().getFirst();
        assertThat(window.endMinute()).isEqualTo(PageWindow.END_OF_DAY);
        assertThat(PlaylistJson.json(2, input.entries()).build().getJsonArray("entries").getJsonObject(0)
                .getJsonArray("windows").getJsonObject(0).getString("end")).isEqualTo("24:00");
        // 00:00-00:00 stays empty (start == end), as in the editor's model
        assertThat(problems("{'version': 1, 'entries': [{'pageId': 'a', 'windows': ["
                + "{'start': '00:00', 'end': '00:00', 'days': ['FRI']}]}]}", true))
                .containsExactly("entries[0].windows[0].end: must differ from the start");
    }

    @Test
    void aCheckNeedsNoVersionAndLimitsAreEnforced() {
        assertThat(PlaylistJson.parse(json("{'entries': [{'pageId': 'a'}]}"), false).version()).isNull();
        StringBuilder windows = new StringBuilder();
        for (int i = 0; i <= PlaylistJson.MAX_WINDOWS_PER_ENTRY; i++) {
            windows.append(i == 0 ? "" : ",").append("{'start': '06:00', 'end': '07:00', 'days': ['MON']}");
        }
        assertThat(problems("{'entries': [{'pageId': 'a', 'windows': [" + windows + "]}]}", false))
                .containsExactly("entries[0].windows: at most 20 windows");
        assertThatThrownBy(() -> PlaylistJson.parse(json("{'version': 1, 'entries': {}}"), true))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void parsesAndWritesDateRangesExclusiveFlagsAndRefreshIntervals() {
        PlaylistJson.Input input = PlaylistJson.parse(json("{'version': 1, 'entries': ["
                + "{'pageId': 'visit', 'validFrom': '2026-12-26', 'validUntil': '2026-12-26', 'exclusive': true,"
                + " 'expired': false, 'windows': [{'start': '00:00', 'end': '24:00', 'days': ['SAT'], 'refreshMinutes': 5}]},"
                + "{'pageId': 'start', 'validFrom': null, 'validUntil': '2026-12-31', 'exclusive': false}]}"), true);

        java.time.LocalDate visit = java.time.LocalDate.of(2026, 12, 26);
        assertThat(input.entries()).containsExactly(
                new Playlist.Entry("visit", true, List.of(new PageWindow(0, 1440, EnumSet.of(DayOfWeek.SATURDAY), 5)),
                        visit, visit, true),
                new Playlist.Entry("start", true, List.of(), null, java.time.LocalDate.of(2026, 12, 31), false));
        JsonObject written = PlaylistJson.json(2, input.entries(), visit.plusDays(1)).build();
        JsonObject first = written.getJsonArray("entries").getJsonObject(0);
        assertThat(first.getString("validFrom")).isEqualTo("2026-12-26");
        assertThat(first.getString("validUntil")).isEqualTo("2026-12-26");
        assertThat(first.getBoolean("exclusive")).isTrue();
        assertThat(first.getBoolean("expired")).isTrue();
        assertThat(first.getJsonArray("windows").getJsonObject(0).getInt("refreshMinutes")).isEqualTo(5);
        JsonObject second = written.getJsonArray("entries").getJsonObject(1);
        assertThat(second.isNull("validFrom")).isTrue();
        assertThat(second.getBoolean("expired")).isFalse();
        assertThat(PlaylistJson.parse(written, true).entries()).isEqualTo(input.entries());
        assertThat(PlaylistJson.json(2, input.entries()).build().getJsonArray("entries").getJsonObject(0)
                .containsKey("expired")).as("drafts have no expired flag").isFalse();
    }

    @Test
    void reportsDateRangeExclusiveAndIntervalProblems() {
        assertThat(problems("{'version': 1, 'entries': ["
                + "{'pageId': 'a', 'validFrom': '2026-12-27', 'validUntil': '2026-12-26'},"
                + "{'pageId': 'b', 'validFrom': '2026-01-01', 'validUntil': '2027-01-02'},"
                + "{'pageId': 'c', 'validFrom': '26.12.2026', 'validUntil': '2026-02-30', 'exclusive': 'yes'},"
                + "{'pageId': 'd', 'validFrom': 20261226, 'windows': ["
                + "{'start': '07:00', 'end': '09:00', 'days': ['MON'], 'refreshMinutes': 0},"
                + "{'start': '07:00', 'end': '09:00', 'days': ['MON'], 'refreshMinutes': 31},"
                + "{'start': '07:00', 'end': '09:00', 'days': ['MON'], 'refreshMinutes': 2.5},"
                + "{'start': '07:00', 'end': '09:00', 'days': ['MON'], 'refreshMinutes': '5'}]}]}", true))
                .containsExactly(
                        "entries[0].validUntil: must not be before validFrom",
                        "entries[1].validUntil: the date range is at most 366 days",
                        "entries[2].exclusive: must be true or false",
                        "entries[2].validFrom: must be a date YYYY-MM-DD or null",
                        "entries[2].validUntil: must be a date YYYY-MM-DD or null",
                        "entries[3].validFrom: must be a date YYYY-MM-DD or null",
                        "entries[3].windows[0].refreshMinutes: must be 1..30 minutes or null",
                        "entries[3].windows[1].refreshMinutes: must be 1..30 minutes or null",
                        "entries[3].windows[2].refreshMinutes: must be 1..30 minutes or null",
                        "entries[3].windows[3].refreshMinutes: must be 1..30 minutes or null");
        // a range of exactly 366 days (a leap year) is fine
        assertThat(PlaylistJson.parse(json("{'version': 1, 'entries': [{'pageId': 'a', 'validFrom': '2028-01-01',"
                + " 'validUntil': '2028-12-31'}]}"), true).entries()).hasSize(1);
    }
}
