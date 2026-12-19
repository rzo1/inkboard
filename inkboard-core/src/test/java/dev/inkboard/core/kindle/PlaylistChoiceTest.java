package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.Playlist.Action;
import dev.inkboard.core.kindle.Playlist.Choice;
import dev.inkboard.core.kindle.Playlist.Entry;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/** P1: the cursor runs over eligible entries; fallbacks when nothing is eligible. */
class PlaylistChoiceTest {

    private static final LocalDateTime MONDAY_NOON = LocalDateTime.parse("2026-12-07T12:00");
    private static final PageWindow MORNING = new PageWindow(6 * 60, 9 * 60, EnumSet.allOf(DayOfWeek.class));
    private static final PageWindow NOON = new PageWindow(11 * 60, 13 * 60, EnumSet.allOf(DayOfWeek.class));

    @Test
    void theCursorSkipsEntriesOutsideTheirWindowsAndDisabledOnes() {
        List<Entry> entries = List.of(new Entry("a", true, List.of(MORNING)), new Entry("b", true, List.of()),
                new Entry("c", false, List.of()), new Entry("d", true, List.of(NOON)));

        Choice first = Playlist.choose(entries, MONDAY_NOON, null, 0, Action.ROTATE);
        Choice second = Playlist.choose(entries, MONDAY_NOON, first.pageId(), first.cursorPosition(), Action.NEXT);
        Choice third = Playlist.choose(entries, MONDAY_NOON, second.pageId(), second.cursorPosition(), Action.NEXT);

        assertThat(List.of(first.pageId(), second.pageId(), third.pageId())).containsExactly("b", "d", "b");
        assertThat(second.cursorPosition()).isEqualTo(1);
    }

    @Test
    void withAllWindowsClosedOnlyAWindowlessEnabledEntryRemains() {
        List<Entry> entries = List.of(new Entry("a", true, List.of(MORNING)), new Entry("b", false, List.of()),
                new Entry("c", true, List.of()));
        assertThat(Playlist.choose(entries, MONDAY_NOON, "a", 0, Action.NEXT).pageId()).isEqualTo("c");

        List<Entry> onlyWindows = List.of(new Entry("a", true, List.of(MORNING)), new Entry("b", false, List.of()));
        assertThat(Playlist.choose(onlyWindows, MONDAY_NOON, null, 0, Action.ROTATE).pageId())
                .as("no enabled entry without windows: built-in page").isNull();
    }

    @Test
    void aDisabledWindowlessEntryIsNoFallbackButAnEnabledOneIs() {
        List<Entry> entries = List.of(new Entry("a", true, List.of(MORNING)), new Entry("b", true, List.of(NOON)));
        LocalDateTime evening = LocalDateTime.parse("2026-12-07T20:00");

        assertThat(Playlist.choose(entries, evening, "b", 1, Action.NEXT).pageId()).isNull();
        assertThat(Playlist.choose(List.of(new Entry("x", true, List.of(MORNING)), new Entry("y", true, List.of())),
                evening, null, 0, Action.NEXT).pageId()).isEqualTo("y");
    }

    @Test
    void allDisabledOrNoPagesShowTheBuiltInPage() {
        assertThat(Playlist.choose(List.of(), MONDAY_NOON, null, 0, Action.ROTATE).pageId()).isNull();
        assertThat(Playlist.choose(List.of(new Entry("a", false, List.of()), new Entry("b", false, List.of())),
                MONDAY_NOON, "a", 0, Action.NEXT).pageId()).isNull();
    }
}
