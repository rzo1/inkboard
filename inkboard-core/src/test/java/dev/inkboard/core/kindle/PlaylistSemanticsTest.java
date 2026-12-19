package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.Playlist.Action;
import dev.inkboard.core.kindle.Playlist.Choice;
import dev.inkboard.core.kindle.Playlist.Eligibility;
import dev.inkboard.core.kindle.Playlist.Entry;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The playlist rules as the editor's check and the Kindle endpoint apply them: local
 * wall time, 24:00, overnight windows tied to the start day (also across DST and the week end), the DST gap
 * and the repeated hour, the fallbacks and the cursor of next/prev over the eligible pages only.
 */
class PlaylistSemanticsTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Set<DayOfWeek> ALL = EnumSet.allOf(DayOfWeek.class);

    private static PageWindow window(String start, String end, Set<DayOfWeek> days) {
        return new PageWindow(PageWindow.parseTime(start, false), PageWindow.parseTime(end, true), days);
    }

    private static LocalDateTime wall(String instant) {
        return LocalDateTime.ofInstant(Instant.parse(instant), BERLIN);
    }

    @Test
    void anOvernightWindowAcrossTheSpringForwardNightBelongsToItsStartDay() {
        // Saturday 2026-03-28 22:00 CET to Sunday 04:00 CEST; the night is one hour shorter
        PageWindow night = window("22:00", "04:00", EnumSet.of(DayOfWeek.SATURDAY));

        assertThat(night.activeAt(wall("2026-03-28T21:00:00Z"))).as("Sat 22:00 CET").isTrue();
        assertThat(night.activeAt(wall("2026-03-29T00:59:59Z"))).as("Sun 01:59:59 CET").isTrue();
        assertThat(night.activeAt(wall("2026-03-29T01:00:00Z"))).as("Sun 03:00 CEST").isTrue();
        assertThat(night.activeAt(wall("2026-03-29T01:59:59Z"))).as("Sun 03:59:59 CEST").isTrue();
        assertThat(night.activeAt(wall("2026-03-29T02:00:00Z"))).as("Sun 04:00 CEST").isFalse();
        // the same window does not start on Sunday
        assertThat(night.activeAt(wall("2026-03-29T21:00:00Z"))).as("Sun 23:00 CEST").isFalse();
    }

    @Test
    void anOvernightWindowFromSundayEndsOnMonday() {
        PageWindow night = window("23:00", "01:00", EnumSet.of(DayOfWeek.SUNDAY));

        assertThat(night.activeAt(LocalDateTime.parse("2026-12-06T23:30"))).as("Sunday").isTrue();
        assertThat(night.activeAt(LocalDateTime.parse("2026-12-07T00:30"))).as("Monday, started Sunday").isTrue();
        assertThat(night.activeAt(LocalDateTime.parse("2026-12-07T23:30"))).as("Monday night").isFalse();
        assertThat(night.activeAt(LocalDateTime.parse("2026-12-06T00:30"))).as("Sunday early, Saturday start")
                .isFalse();
    }

    @Test
    void anAllDayWindowCoversTheWholeDayAlsoOnTheLongAndTheShortDay() {
        PageWindow sunday = window("00:00", "24:00", EnumSet.of(DayOfWeek.SUNDAY));

        // 25 hours on 2026-10-25, 23 hours on 2026-03-29: every instant of the local day is inside
        assertThat(sunday.activeAt(wall("2026-10-24T22:00:00Z"))).as("00:00 CEST").isTrue();
        assertThat(sunday.activeAt(wall("2026-10-25T00:30:00Z"))).as("02:30 CEST").isTrue();
        assertThat(sunday.activeAt(wall("2026-10-25T01:30:00Z"))).as("02:30 CET").isTrue();
        assertThat(sunday.activeAt(wall("2026-10-25T22:59:59Z"))).as("23:59:59 CET").isTrue();
        assertThat(sunday.activeAt(wall("2026-10-25T23:00:00Z"))).as("Monday 00:00").isFalse();
        assertThat(sunday.activeAt(wall("2026-03-28T23:00:00Z"))).as("00:00 CET").isTrue();
        assertThat(sunday.activeAt(wall("2026-03-29T21:59:59Z"))).as("23:59:59 CEST").isTrue();
        assertThat(sunday.activeAt(wall("2026-03-28T22:59:59Z"))).as("Saturday 23:59:59").isFalse();
    }

    @Test
    void aWindowEndingAt2400OnTheFallBackDayEndsAtLocalMidnight() {
        PageWindow evening = window("20:00", "24:00", EnumSet.of(DayOfWeek.SUNDAY));

        assertThat(evening.activeAt(wall("2026-10-25T18:59:59Z"))).as("19:59:59 CET").isFalse();
        assertThat(evening.activeAt(wall("2026-10-25T19:00:00Z"))).as("20:00 CET").isTrue();
        assertThat(evening.activeAt(wall("2026-10-25T22:59:59Z"))).as("23:59:59 CET").isTrue();
        assertThat(evening.activeAt(wall("2026-10-25T23:00:00Z"))).as("Monday 00:00 CET").isFalse();
    }

    @Test
    void aWindowInsideTheRepeatedHourIsActiveTwice() {
        PageWindow repeated = window("02:10", "02:50", ALL);
        int active = 0;
        // every minute of the night from 00:00 CEST to 04:00 CET
        for (Instant t = Instant.parse("2026-10-24T22:00:00Z"); t.isBefore(Instant.parse("2026-10-25T03:00:00Z"));
                t = t.plusSeconds(60)) {
            if (repeated.activeAt(LocalDateTime.ofInstant(t, BERLIN))) {
                active++;
            }
        }
        assertThat(active).as("40 minutes in each occurrence of the hour").isEqualTo(80);
    }

    @Test
    void aWindowInsideTheSkippedHourOnlyStartsAfterTheGap() {
        // 02:10-02:50 does not exist on 2026-03-29: no instant of that night is inside it
        PageWindow skipped = window("02:10", "02:50", ALL);
        // but 02:30-03:30 starts at the first instant after the gap and ends at 03:30 CEST
        PageWindow startsInGap = window("02:30", "03:30", ALL);
        int skippedMinutes = 0;
        int startsInGapMinutes = 0;
        for (Instant t = Instant.parse("2026-03-28T23:00:00Z"); t.isBefore(Instant.parse("2026-03-29T03:00:00Z"));
                t = t.plusSeconds(60)) {
            LocalDateTime local = LocalDateTime.ofInstant(t, BERLIN);
            skippedMinutes += skipped.activeAt(local) ? 1 : 0;
            startsInGapMinutes += startsInGap.activeAt(local) ? 1 : 0;
        }
        assertThat(skippedMinutes).isZero();
        assertThat(startsInGapMinutes).as("03:00-03:30 CEST").isEqualTo(30);
    }

    @Test
    void theCheckTimeOfAWallTimeInTheGapIsTheFirstInstantAfterIt() {
        CheckTime gap = CheckTime.ofWall(LocalDateTime.parse("2026-03-29T02:30"), BERLIN);
        CheckTime overlap = CheckTime.ofWall(LocalDateTime.parse("2026-10-25T02:30"), BERLIN);
        CheckTime normal = CheckTime.ofWall(LocalDateTime.parse("2026-12-07T07:30"), BERLIN);

        assertThat(gap.gap()).isTrue();
        assertThat(gap.instant()).isEqualTo(Instant.parse("2026-03-29T01:00:00Z"));
        assertThat(LocalDateTime.ofInstant(gap.instant(), BERLIN)).isEqualTo(LocalDateTime.parse("2026-03-29T03:00"));
        assertThat(overlap.overlap()).isTrue();
        assertThat(overlap.gap()).isFalse();
        assertThat(overlap.instant()).as("first occurrence").isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(normal).isEqualTo(new CheckTime(Instant.parse("2026-12-07T06:30:00Z"), false, false));
    }

    @Test
    void eligibilityReportsTheRotationOrTheFallbacks() {
        PageWindow morning = window("06:00", "09:00", ALL);
        LocalDateTime sevenAm = LocalDateTime.parse("2026-12-07T07:00");
        LocalDateTime noon = LocalDateTime.parse("2026-12-07T12:00");
        List<Entry> entries = List.of(new Entry("a", true, List.of(morning)), new Entry("b", false, List.of()),
                new Entry("c", true, List.of(morning)));

        assertThat(Playlist.eligible(entries, sevenAm)).isEqualTo(new Eligibility(List.of("a", "c"), false, false));
        assertThat(Playlist.eligible(entries, noon)).isEqualTo(new Eligibility(List.of(), true, true));
        List<Entry> withFallback = List.of(new Entry("a", true, List.of(morning)), new Entry("b", true, List.of()));
        assertThat(Playlist.eligible(withFallback, noon)).isEqualTo(new Eligibility(List.of("b"), false, false));
        assertThat(Playlist.eligible(List.of(), noon).builtin()).isTrue();
        // the cursor agrees with the check
        for (LocalDateTime at : List.of(sevenAm, noon)) {
            Eligibility check = Playlist.eligible(entries, at);
            Choice choice = Playlist.choose(entries, at, null, 0, Action.ROTATE);
            assertThat(choice.pageId()).isEqualTo(check.builtin() ? null : check.pageIds().getFirst());
        }
    }

    @Test
    void nextAndPrevMoveOverTheEligiblePagesOnlyAndWrap() {
        PageWindow morning = window("06:00", "09:00", ALL);
        List<Entry> entries = List.of(new Entry("a", true, List.of()), new Entry("b", true, List.of(morning)),
                new Entry("c", true, List.of()), new Entry("d", false, List.of()));
        LocalDateTime noon = LocalDateTime.parse("2026-12-07T12:00");
        LocalDateTime morningTime = LocalDateTime.parse("2026-12-07T07:00");

        Choice first = Playlist.choose(entries, noon, null, 0, Action.ROTATE);
        Choice next = Playlist.choose(entries, noon, first.pageId(), first.cursorPosition(), Action.NEXT);
        Choice wrapped = Playlist.choose(entries, noon, next.pageId(), next.cursorPosition(), Action.NEXT);
        Choice back = Playlist.choose(entries, noon, wrapped.pageId(), wrapped.cursorPosition(), Action.PREVIOUS);
        assertThat(List.of(first.pageId(), next.pageId(), wrapped.pageId(), back.pageId()))
                .containsExactly("a", "c", "a", "c");

        // in the morning "b" joins the rotation between "a" and "c"
        Choice fromA = Playlist.choose(entries, morningTime, "a", 0, Action.NEXT);
        assertThat(fromA.pageId()).isEqualTo("b");
        assertThat(Playlist.choose(entries, morningTime, "a", 0, Action.PREVIOUS).pageId()).isEqualTo("c");
        // when its window closes, the cursor on "b" continues with the page at its old position
        assertThat(Playlist.choose(entries, noon, "b", fromA.cursorPosition(), Action.NEXT).pageId()).isEqualTo("c");
        assertThat(Playlist.choose(entries, noon, "b", fromA.cursorPosition(), Action.PREVIOUS).pageId())
                .isEqualTo("a");
        // no action rotates like next
        assertThat(Playlist.choose(entries, noon, "a", 0, Action.parse(null)).pageId()).isEqualTo("c");
    }
}
