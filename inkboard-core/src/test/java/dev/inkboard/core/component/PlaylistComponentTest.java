package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.PageEntity;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.transaction.TransactionManager;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.OpenEJB;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * M7 playlist through the real services and database: saving with the optimistic version, page changes
 * invalidating an editor's playlist, and the Kindle endpoint following the saved windows (DST included) and
 * moving its cursor with next/prev over the eligible pages only.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PlaylistComponentTest extends ComponentTestBase {


    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private RenderService render;

    @Inject
    private SecretCipher cipher;

    private String targetId;
    private String token;
    private PageEntity a;
    private PageEntity b;
    private PageEntity c;

    @BeforeEach
    void createTarget() {
        TestClock.reset();
        token = kindle.newToken();
        targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        a = targets.createPage(targetId, "A", List.of(text("Seite A")));
        b = targets.createPage(targetId, "B", List.of(text("Seite B")));
        c = targets.createPage(targetId, "C", List.of(text("Seite C")));
    }

    @Test
    void aSaveReplacesOrderEnabledFlagsAndWindowsAndIncrementsTheVersion() {
        TargetService.PlaylistState before = targets.playlist(targetId);
        assertThat(before.entries()).extracting(Playlist.Entry::pageId).containsExactly(a.getId(), b.getId(),
                c.getId());
        PageWindow morning = new PageWindow(6 * 60, 9 * 60, EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
        PageWindow evening = new PageWindow(22 * 60, PageWindow.END_OF_DAY, EnumSet.of(DayOfWeek.SUNDAY));

        TargetService.PlaylistState saved = targets.savePlaylist(targetId, before.version(), List.of(
                new Playlist.Entry(c.getId(), true, List.of(morning, evening)),
                new Playlist.Entry(a.getId(), false, List.of()),
                new Playlist.Entry(b.getId(), true, List.of())));

        assertThat(saved.version()).isEqualTo(before.version() + 1);
        assertThat(targets.playlist(targetId)).isEqualTo(saved);
        assertThat(saved.entries()).containsExactly(
                new Playlist.Entry(c.getId(), true, List.of(morning, evening)),
                new Playlist.Entry(a.getId(), false, List.of()),
                new Playlist.Entry(b.getId(), true, List.of()));
        assertThat(targets.pages(targetId)).extracting(PageEntity::getName).containsExactly("C", "A", "B");
    }

    @Test
    void aStaleVersionIsAConflictAndChangesNothing() {
        int version = targets.playlist(targetId).version();
        targets.savePlaylist(targetId, version, entries(a, b, c));

        Throwable stale = catchThrowable(() -> targets.savePlaylist(targetId, version, entries(c, b, a)));

        assertThat(api(stale).status()).isEqualTo(409);
        assertThat(targets.pages(targetId)).extracting(PageEntity::getName).containsExactly("A", "B", "C");
    }

    @Test
    void everyPageChangeInvalidatesAPlaylistTheEditorStillHolds() {
        int v0 = targets.playlist(targetId).version();
        PageEntity d = targets.createPage(targetId, "D", null);
        int v1 = targets.playlist(targetId).version();
        targets.orderPages(targetId, List.of(d.getId(), a.getId(), b.getId(), c.getId()));
        int v2 = targets.playlist(targetId).version();
        targets.updatePage(targetId, d.getId(), null, false, null);
        int v3 = targets.playlist(targetId).version();
        targets.updatePage(targetId, d.getId(), "D2", null, null);
        int v4 = targets.playlist(targetId).version();
        targets.deletePage(targetId, d.getId());
        int v5 = targets.playlist(targetId).version();

        assertThat(List.of(v1, v2, v3, v5)).doesNotHaveDuplicates().allSatisfy(v -> assertThat(v).isGreaterThan(v0));
        assertThat(v4).as("a rename is not a playlist change").isEqualTo(v3);
        assertThat(api(catchThrowable(() -> targets.savePlaylist(targetId, v0, entries(a, b, c)))).status())
                .isEqualTo(409);
    }

    @Test
    void theEntriesMustBeExactlyThePagesOfTheTarget() {
        int version = targets.playlist(targetId).version();

        ApiException missing = api(catchThrowable(() -> targets.savePlaylist(targetId, version, entries(a, b))));
        assertThat(missing.status()).isEqualTo(400);
        String other = targets.createTarget(TargetData.defaults("Andere"), cipher.encrypt(kindle.newToken())).getId();
        PageEntity foreign = targets.createPage(other, "X", null);
        assertThat(api(catchThrowable(() -> targets.savePlaylist(targetId, version, entries(a, b, foreign))))
                .status()).isEqualTo(400);
        assertThat(targets.playlist(targetId).version()).as("rolled back").isEqualTo(version);
    }

    @Test
    void twoConcurrentSavesOfTheSameVersionNeverBothSucceed() throws Exception {
        int version = targets.playlist(targetId).version();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (List<Playlist.Entry> order : List.of(entries(c, b, a), entries(b, a, c))) {
                Callable<Boolean> save = () -> {
                    try {
                        targets.savePlaylist(targetId, version, order);
                        return true;
                    } catch (RuntimeException e) {
                        int status = api(e).status();
                        assertThat(status).isEqualTo(409);
                        return false;
                    }
                };
                results.add(pool.submit(save));
            }
            int succeeded = 0;
            for (Future<Boolean> result : results) {
                succeeded += result.get() ? 1 : 0;
            }
            assertThat(succeeded).isEqualTo(1);
            assertThat(targets.playlist(targetId).version()).isEqualTo(version + 1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void enablingAPageComparesWithThePlaylistCommittedMeanwhileNotWithAStaleRead() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch saved = new CountDownLatch(1);
        try {
            // a page request reads page A (enabled) into its persistence context ...
            Future<Boolean> enable = pool.submit(() -> {
                TransactionManager tm = OpenEJB.getTransactionManager();
                tm.begin();
                try {
                    assertThat(targets.page(targetId, a.getId()).isEnabled()).isTrue();
                    read.countDown();
                    assertThat(saved.await(20, TimeUnit.SECONDS)).isTrue();
                    // ... and asks for "enabled" only after a playlist save disabled A
                    boolean enabled = targets.updatePage(targetId, a.getId(), null, true, null).isEnabled();
                    tm.commit();
                    return enabled;
                } catch (Exception | Error e) {
                    read.countDown();
                    if (tm.getTransaction() != null) {
                        tm.rollback();
                    }
                    throw e;
                }
            });
            assertThat(read.await(20, TimeUnit.SECONDS)).isTrue();
            int version = targets.playlist(targetId).version();
            targets.savePlaylist(targetId, version, List.of(new Playlist.Entry(a.getId(), false, List.of()),
                    new Playlist.Entry(b.getId(), true, List.of()), new Playlist.Entry(c.getId(), true, List.of())));
            saved.countDown();

            assertThat(enable.get(30, TimeUnit.SECONDS)).isTrue();
            TargetService.PlaylistState after = targets.playlist(targetId);
            assertThat(after.entries().getFirst().enabled()).as("the later request wins").isTrue();
            assertThat(after.version()).as("an editor holding the saved playlist must reload").isEqualTo(version + 2);
        } finally {
            saved.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void aRotationThatDoesNotMoveAPageKeepsItsVersionButNotItsGridStamp() {
        // page A's widget (0,0,12x4) fits both grids: the rotation does not move it
        TargetData before = TargetData.of(targets.target(targetId));
        dev.inkboard.core.render.GridGeometry oldGrid = dev.inkboard.core.render.RenderService.layout(before).grid();
        int version = targets.page(targetId, a.getId()).getLayoutVersion();
        assertThat(targets.page(targetId, a.getId()).getLayoutGrid()).isEqualTo(TargetService.gridKey(oldGrid));
        TargetData turned = TargetData.merge(before, Json.createObjectBuilder().add("rotation", 90).build());
        assertThat(targets.updateTarget(targetId, turned).adjustedPages()).as("nothing moved").isEmpty();
        assertThat(targets.page(targetId, a.getId()).getLayoutVersion()).isEqualTo(version);
        dev.inkboard.core.render.GridGeometry newGrid =
                dev.inkboard.core.render.RenderService.layout(TargetData.of(targets.target(targetId))).grid();
        assertThat(targets.page(targetId, a.getId()).getLayoutGrid())
                .as("the version was made on the old grid (the resource's check for saves without a grid)")
                .isEqualTo(TargetService.gridKey(oldGrid)).isNotEqualTo(TargetService.gridKey(newGrid));
        List<WidgetData> lower = List.of(new WidgetData(null, "core.text", 0, 12, 12, 4,
                Json.createObjectBuilder().add("text", "unten").build().toString()));

        // widgets validated against the portrait grid, the rotation committed before the save: the grid check under
        // the target lock catches it
        ApiException raced = api(catchThrowable(() -> targets.saveLayout(targetId, a.getId(), version, lower, oldGrid)));
        assertThat(raced.status()).isEqualTo(409);
        assertThat(raced.code()).isEqualTo("conflict");
        assertThat(targets.widgets(a.getId())).extracting(WidgetData::y).containsExactly(0);

        // a save on the new grid stamps the page with it
        targets.saveLayout(targetId, a.getId(), version, List.of(text("quer")), newGrid);
        assertThat(targets.page(targetId, a.getId()).getLayoutGrid()).isEqualTo(TargetService.gridKey(newGrid));
    }

    @Test
    void aPageCreatedWithWidgetsValidatedBeforeARotationIsAConflict() {
        TargetData before = TargetData.of(targets.target(targetId));
        dev.inkboard.core.render.GridGeometry oldGrid = dev.inkboard.core.render.RenderService.layout(before).grid();
        targets.updateTarget(targetId, TargetData.merge(before, Json.createObjectBuilder().add("rotation", 90).build()));
        int pages = targets.pages(targetId).size();

        ApiException stale = api(catchThrowable(() -> targets.createPage(targetId, "D", List.of(text("unten")),
                oldGrid)));

        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("conflict");
        assertThat(targets.pages(targetId)).as("rolled back").hasSize(pages);
        dev.inkboard.core.render.GridGeometry newGrid =
                dev.inkboard.core.render.RenderService.layout(TargetData.of(targets.target(targetId))).grid();
        assertThat(targets.createPage(targetId, "D", List.of(text("quer")), newGrid).getLayoutGrid())
                .isEqualTo(TargetService.gridKey(newGrid));
    }

    @Test
    void changesOfADeletedPageOrTargetAreNotFound() {
        targets.deletePage(targetId, c.getId());
        for (Runnable change : List.<Runnable>of(
                () -> targets.updatePage(targetId, c.getId(), "x", true, null),
                () -> targets.deletePage(targetId, c.getId()),
                () -> targets.replaceWindows(targetId, c.getId(), List.of()))) {
            assertThat(api(catchThrowable(change::run)).status()).isEqualTo(404);
        }
        targets.deleteTarget(targetId);
        for (Runnable change : List.<Runnable>of(
                () -> targets.deleteTarget(targetId),
                () -> targets.replaceToken(targetId, "y"),
                () -> targets.updateTarget(targetId, current -> current),
                () -> targets.createPage(targetId, "x", null),
                () -> targets.orderPages(targetId, List.of()),
                () -> targets.savePlaylist(targetId, 0, List.of()))) {
            assertThat(api(catchThrowable(change::run)).status()).isEqualTo(404);
        }
    }

    @Test
    void theKindleFollowsTheSavedWindowsAndMovesItsCursorOverTheEligiblePages() {
        // TestClock.START is Sunday 2026-12-06 14:05 in Europe/Berlin
        PageWindow sundayAfternoon = new PageWindow(14 * 60, 15 * 60, EnumSet.of(DayOfWeek.SUNDAY));
        PageWindow mornings = new PageWindow(6 * 60, 9 * 60, EnumSet.allOf(DayOfWeek.class));
        targets.savePlaylist(targetId, targets.playlist(targetId).version(), List.of(
                new Playlist.Entry(a.getId(), true, List.of(sundayAfternoon)),
                new Playlist.Entry(b.getId(), true, List.of(mornings)),
                new Playlist.Entry(c.getId(), true, List.of())));

        assertThat(shown(null)).isEqualTo("A");
        assertThat(shown("next")).isEqualTo("C");
        assertThat(shown("next")).isEqualTo("A");
        assertThat(shown("prev")).isEqualTo("C");
        assertThat(shown(null)).as("no action rotates").isEqualTo("A");

        // 15:00: A's window is over, B's not open: only C
        TestClock.set(Instant.parse("2026-12-06T14:00:00Z"));
        assertThat(shown("next")).isEqualTo("C");
        assertThat(shown("prev")).isEqualTo("C");

        // Monday 07:00: B joins
        TestClock.set(Instant.parse("2026-12-07T06:00:00Z"));
        assertThat(shown("next")).isEqualTo("B");
        assertThat(shown("next")).isEqualTo("C");
        assertThat(shown("next")).isEqualTo("B");
    }

    @Test
    void windowsAreLocalWallTimeAcrossTheSpringForwardGap() {
        // 2027-03-28: 02:00 CET jumps to 03:00 CEST in Berlin; a window from 02:30 starts at 03:00 CEST
        PageWindow startsInGap = new PageWindow(2 * 60 + 30, 4 * 60, EnumSet.allOf(DayOfWeek.class));
        targets.savePlaylist(targetId, targets.playlist(targetId).version(), List.of(
                new Playlist.Entry(a.getId(), true, List.of(startsInGap)),
                new Playlist.Entry(b.getId(), false, List.of()),
                new Playlist.Entry(c.getId(), false, List.of())));

        TestClock.set(Instant.parse("2027-03-28T00:59:00Z"));
        assertThat(shown(null)).as("01:59 CET").isNull();
        TestClock.set(Instant.parse("2027-03-28T01:00:00Z"));
        assertThat(shown(null)).as("03:00 CEST").isEqualTo("A");
        TestClock.set(Instant.parse("2027-03-28T02:00:00Z"));
        assertThat(shown(null)).as("04:00 CEST").isNull();
    }

    @Test
    void theDevicePreviewOfTheShownPageIsTheKindleImage() {
        targets.savePlaylist(targetId, targets.playlist(targetId).version(), entries(b, a, c));

        byte[] image = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();

        TargetEntity target = targets.target(targetId);
        assertThat(target.getCursorPageId()).isEqualTo(b.getId());
        byte[] preview = render.pagePng(targets.widgets(b.getId()),
                render.context(target, Clock.fixed(TestClock.clock().instant(), ZoneOffset.UTC)),
                TargetData.of(target).footer(), true);
        assertThat(preview).isEqualTo(image);
    }

    /** The name of the page the Kindle shows now (null: the built-in page). */
    private String shown(String action) {
        kindle.fetch(targetId, token, Telemetry.NONE, action).orElseThrow();
        TargetEntity target = targets.target(targetId);
        String pageId = target.getCursorPageId();
        // the built-in page does not move the cursor: tell it apart by what is eligible now
        java.time.LocalDateTime local = java.time.LocalDateTime.ofInstant(TestClock.clock().instant(),
                TargetData.zoneOrDefault(target.getTimezone()));
        if (Playlist.eligible(targets.entries(targetId), local).builtin()) {
            return null;
        }
        return targets.pages(targetId).stream().filter(page -> page.getId().equals(pageId)).findFirst()
                .orElseThrow().getName();
    }

    private static List<Playlist.Entry> entries(PageEntity... pages) {
        List<Playlist.Entry> entries = new ArrayList<>();
        for (PageEntity page : pages) {
            entries.add(new Playlist.Entry(page.getId(), true, List.of()));
        }
        return entries;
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
