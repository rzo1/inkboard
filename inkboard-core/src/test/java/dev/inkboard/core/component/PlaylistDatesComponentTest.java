package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import dev.inkboard.core.target.PageEntity;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Playlist date ranges, exclusive pages and per-window refresh intervals (2026-12-19) through the real services and
 * database: stored and read back with the optimistic version, the Kindle endpoint showing only the visit page on its
 * date, and the device schedule and refresh header dense on that date only (fixed {@link TestClock}).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PlaylistDatesComponentTest extends ComponentTestBase {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalDate VISIT = LocalDate.of(2026, 12, 26);
    private static final String VISIT_EXPRESSION = "*/5 0-23 26 12 *";

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    private String targetId;
    private String token;
    private PageEntity start;
    private PageEntity news;
    private PageEntity visit;

    @BeforeEach
    void createTarget() {
        TestClock.reset();
        token = kindle.newToken();
        targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        start = targets.createPage(targetId, "Start", List.of(text("Start")));
        news = targets.createPage(targetId, "News", List.of(text("News")));
        visit = targets.createPage(targetId, "Besuch", List.of(text("Willkommen")));
    }

    @AfterEach
    void resetClock() {
        TestClock.reset();
    }

    private List<Playlist.Entry> christmas() {
        return List.of(
                new Playlist.Entry(start.getId(), true, List.of(new PageWindow(0, PageWindow.END_OF_DAY,
                        EnumSet.of(DayOfWeek.SATURDAY)))),
                new Playlist.Entry(news.getId(), true, List.of(new PageWindow(6 * 60, 9 * 60,
                        EnumSet.allOf(DayOfWeek.class)))),
                new Playlist.Entry(visit.getId(), true, List.of(new PageWindow(0, PageWindow.END_OF_DAY,
                        EnumSet.allOf(DayOfWeek.class), 5)), VISIT, VISIT, true));
    }

    @Test
    void dateRangesExclusiveFlagsAndIntervalsAreStoredWithTheVersion() {
        TargetService.PlaylistState before = targets.playlist(targetId);
        TargetService.PlaylistState saved = targets.savePlaylist(targetId, before.version(), christmas());

        assertThat(saved.version()).isEqualTo(before.version() + 1);
        assertThat(targets.playlist(targetId).entries()).isEqualTo(christmas());
        assertThat(saved.entries().get(2).validFrom()).isEqualTo(VISIT);
        assertThat(saved.entries().get(2).windows().getFirst().refreshMinutes()).isEqualTo(5);

        // the same rules as every playlist save: a stale version is a conflict and changes nothing
        ApiException stale = api(catchThrowable(() -> targets.savePlaylist(targetId, before.version(),
                List.of(new Playlist.Entry(start.getId(), true, List.of()),
                        new Playlist.Entry(news.getId(), true, List.of()),
                        new Playlist.Entry(visit.getId(), true, List.of())))));
        assertThat(stale.status()).isEqualTo(409);
        assertThat(targets.playlist(targetId).entries()).isEqualTo(christmas());

        // clearing the range and the flag
        TargetService.PlaylistState cleared = targets.savePlaylist(targetId, saved.version(), List.of(
                new Playlist.Entry(start.getId(), true, List.of()), new Playlist.Entry(news.getId(), true, List.of()),
                new Playlist.Entry(visit.getId(), true, List.of())));
        assertThat(cleared.entries().get(2)).isEqualTo(new Playlist.Entry(visit.getId(), true, List.of()));
    }

    @Test
    void theDatabaseRejectsAnInvertedRangeAndAnIntervalOutOfBounds() {
        assertThatThrownBy(() -> database().execute("UPDATE core_page SET valid_from = DATE '2026-12-27',"
                + " valid_until = DATE '2026-12-26' WHERE id = '" + visit.getId() + "'"))
                .hasStackTraceContaining("ck_core_page_valid_range");
        targets.savePlaylist(targetId, targets.playlist(targetId).version(), christmas());
        assertThatThrownBy(() -> database().execute("UPDATE core_page_window SET refresh_minutes = 31"))
                .hasStackTraceContaining("ck_core_page_window_refresh");
    }

    @Test
    void onTheVisitDayOnlyTheVisitPageIsShownAndTheDeviceFetchesEveryFiveMinutes() {
        targets.savePlaylist(targetId, targets.playlist(targetId).version(), christmas());

        // 26.12., 10:00 (a Saturday: the start page's window is active as well)
        TestClock.set(berlin(VISIT.atTime(10, 0)));
        KindleService.Image image = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow();
        assertThat(cursorPage()).isEqualTo("Besuch");
        assertThat(image.schedule().header()).contains(VISIT_EXPRESSION).contains("0 0 27 12 *");
        assertThat(image.refreshSeconds()).isEqualTo(300);
        kindle.fetch(targetId, token, Telemetry.NONE, "next").orElseThrow();
        assertThat(cursorPage()).as("the only exclusive page").isEqualTo("Besuch");
        // inside the quiet hours (23:00-05:00 by default) of that night: still every five minutes
        TestClock.set(berlin(VISIT.atTime(23, 30)));
        assertThat(kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().refreshSeconds()).isEqualTo(300);
    }

    @Test
    void beforeAndAfterTheVisitDayTheNormalPagesAndScheduleApply() {
        targets.savePlaylist(targetId, targets.playlist(targetId).version(), christmas());

        // Saturday a week before: the start page; the coming visit day is already in the schedule
        TestClock.set(berlin(VISIT.minusDays(7).atTime(10, 0)));
        KindleService.Image before = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow();
        assertThat(cursorPage()).isEqualTo("Start");
        assertThat(before.schedule().header()).startsWith("*/30 5-22 * * *").contains(VISIT_EXPRESSION);
        assertThat(before.refreshSeconds()).isEqualTo(1800);

        // the day after: back to normal, and the visit date is not written again
        TestClock.set(berlin(VISIT.plusDays(1).atTime(7, 0)));
        KindleService.Image after = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow();
        assertThat(cursorPage()).isEqualTo("News");
        assertThat(after.schedule().header()).isEqualTo("*/30 5-22 * * *");
        assertThat(after.refreshSeconds()).isEqualTo(1800);
        TestClock.set(berlin(VISIT.plusDays(1).atTime(12, 0)));
        kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow();
        assertThat(targets.target(targetId).getCursorPageId()).as("nothing eligible, the visit page is no fallback")
                .isNotEqualTo(visit.getId());
    }

    private String cursorPage() {
        String pageId = targets.target(targetId).getCursorPageId();
        return targets.pages(targetId).stream().filter(page -> page.getId().equals(pageId)).findFirst()
                .orElseThrow().getName();
    }

    private static Instant berlin(LocalDateTime local) {
        return local.atZone(BERLIN).toInstant();
    }

    private static ApiException api(Throwable thrown) {
        Throwable cause = thrown;
        while (cause != null && !(cause instanceof ApiException)) {
            cause = cause.getCause();
        }
        assertThat(cause).as("ApiException in " + thrown).isNotNull();
        return (ApiException) cause;
    }

    private static WidgetData text(String text) {
        return new WidgetData(null, "core.text", 0, 0, 12, 4,
                Json.createObjectBuilder().add("text", text).build().toString());
    }
}
