package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Playlist date ranges and exclusive pages (2026-12-19): a page is eligible only on local dates inside its range
 * (the wall-clock date in the target's zone, so the edges are local midnight whatever DST does), and while an
 * exclusive page is eligible only the eligible exclusive pages rotate.
 */
class PlaylistDatesTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** DST starts at 24:00 (Saturday night): local midnight of that Sunday does not exist. */
    private static final ZoneId SANTIAGO = ZoneId.of("America/Santiago");
    private static final LocalDate VISIT = LocalDate.of(2026, 12, 26);
    private static final PageWindow SATURDAY = new PageWindow(0, PageWindow.END_OF_DAY, EnumSet.of(DayOfWeek.SATURDAY));

    private static Playlist.Entry dated(String id, LocalDate from, LocalDate until, boolean exclusive,
            PageWindow... windows) {
        return new Playlist.Entry(id, true, List.of(windows), from, until, exclusive);
    }

    private static LocalDateTime local(Instant instant, ZoneId zone) {
        return LocalDateTime.ofInstant(instant, zone);
    }

    @Test
    void theRangeStartsAndEndsAtLocalMidnightAcrossTheDstChangesInBerlin() {
        Playlist.Entry summer = dated("s", LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25), false);
        Instant springMidnight = LocalDate.of(2026, 3, 29).atStartOfDay(BERLIN).toInstant();
        assertThat(summer.eligibleAt(local(springMidnight.minusSeconds(60), BERLIN))).isFalse();
        assertThat(summer.eligibleAt(local(springMidnight, BERLIN))).isTrue();
        // the last day is 25 hours long (fall back): still eligible in its last minute, not one minute later
        Instant autumnEnd = LocalDate.of(2026, 10, 26).atStartOfDay(BERLIN).toInstant();
        assertThat(summer.eligibleAt(local(autumnEnd.minusSeconds(60), BERLIN))).isTrue();
        assertThat(summer.eligibleAt(local(autumnEnd, BERLIN))).isFalse();
        // both passes of the repeated hour of the last day are inside
        Instant repeated = LocalDateTime.of(2026, 10, 25, 2, 30).atZone(BERLIN).withLaterOffsetAtOverlap().toInstant();
        assertThat(summer.eligibleAt(local(repeated, BERLIN))).isTrue();
        assertThat(summer.eligibleAt(local(repeated.minusSeconds(3600), BERLIN))).isTrue();
    }

    @Test
    void aRangeStartingOnADayWithoutMidnightStartsAtItsFirstInstant() {
        LocalDate dstDay = LocalDate.of(2026, 9, 6);
        Instant first = dstDay.atStartOfDay(SANTIAGO).toInstant();
        assertThat(local(first, SANTIAGO)).as("00:00 is skipped").isEqualTo(dstDay.atTime(1, 0));
        Playlist.Entry entry = dated("d", dstDay, dstDay, false);
        assertThat(entry.eligibleAt(local(first.minusSeconds(1), SANTIAGO))).isFalse();
        assertThat(entry.eligibleAt(local(first, SANTIAGO))).isTrue();
        Instant next = dstDay.plusDays(1).atStartOfDay(SANTIAGO).toInstant();
        assertThat(entry.eligibleAt(local(next.minusSeconds(1), SANTIAGO))).isTrue();
        assertThat(entry.eligibleAt(local(next, SANTIAGO))).isFalse();
    }

    @Test
    void aRangeOverNewYear() {
        Playlist.Entry entry = dated("ny", LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1), false);
        assertThat(entry.eligibleAt(LocalDateTime.of(2026, 12, 30, 23, 59))).isFalse();
        assertThat(entry.eligibleAt(LocalDateTime.of(2026, 12, 31, 0, 0))).isTrue();
        assertThat(entry.eligibleAt(LocalDateTime.of(2027, 1, 1, 23, 59))).isTrue();
        assertThat(entry.eligibleAt(LocalDateTime.of(2027, 1, 2, 0, 0))).isFalse();
        // never again in a later year
        assertThat(entry.eligibleAt(LocalDateTime.of(2027, 12, 31, 12, 0))).isFalse();
        assertThat(entry.expired(LocalDate.of(2027, 1, 1))).isFalse();
        assertThat(entry.expired(LocalDate.of(2027, 1, 2))).isTrue();
    }

    @Test
    void openEndsAreUnbounded() {
        Playlist.Entry from = dated("f", VISIT, null, false);
        Playlist.Entry until = dated("u", null, VISIT, false);
        assertThat(from.eligibleAt(VISIT.minusDays(1).atTime(12, 0))).isFalse();
        assertThat(from.eligibleAt(LocalDateTime.of(2030, 1, 1, 0, 0))).isTrue();
        assertThat(from.expired(LocalDate.of(2030, 1, 1))).isFalse();
        assertThat(until.eligibleAt(LocalDateTime.of(2020, 1, 1, 0, 0))).isTrue();
        assertThat(until.eligibleAt(VISIT.plusDays(1).atStartOfDay())).isFalse();
    }

    @Test
    void anOvernightWindowStopsAtTheEndOfTheRangeNotAtTheEndOfTheWindow() {
        PageWindow lateNight = new PageWindow(22 * 60, 2 * 60, EnumSet.of(DayOfWeek.SATURDAY));
        Playlist.Entry entry = dated("n", VISIT, VISIT, false, lateNight);
        assertThat(entry.eligibleAt(VISIT.atTime(23, 59))).isTrue();
        assertThat(entry.eligibleAt(VISIT.plusDays(1).atTime(0, 30))).as("27.12. is outside the range").isFalse();
        // 26.12. 01:00 would belong to a window started on Friday 25.12.: the window starts on Saturdays only
        assertThat(entry.eligibleAt(VISIT.atTime(1, 0))).isFalse();
    }

    @Test
    void anEligibleExclusivePageShowsAloneWhileANormalPageWouldAlsoBeEligible() {
        List<Playlist.Entry> entries = List.of(
                new Playlist.Entry("start", true, List.of(SATURDAY)),
                new Playlist.Entry("news", true, List.of()),
                dated("visit", VISIT, VISIT, true),
                dated("photos", VISIT, VISIT, true, new PageWindow(14 * 60, 18 * 60, EnumSet.allOf(DayOfWeek.class))));

        Playlist.Eligibility morning = Playlist.eligible(entries, VISIT.atTime(9, 0));
        assertThat(morning.pageIds()).containsExactly("visit");
        assertThat(morning.exclusive()).isTrue();
        assertThat(Playlist.eligible(entries, VISIT.atTime(15, 0)).pageIds()).containsExactly("visit", "photos");
        // the Saturday before and after: the normal pages
        assertThat(Playlist.eligible(entries, VISIT.minusDays(7).atTime(9, 0)))
                .isEqualTo(new Playlist.Eligibility(List.of("start", "news"), false, false, false));
        assertThat(Playlist.eligible(entries, VISIT.plusDays(7).atTime(9, 0)).pageIds()).containsExactly("start", "news");
        // the cursor rotates over the exclusive pages only
        assertThat(Playlist.choose(entries, VISIT.atTime(15, 0), "visit", 0, Playlist.Action.NEXT).pageId())
                .isEqualTo("photos");
        assertThat(Playlist.choose(entries, VISIT.atTime(15, 0), "photos", 1, Playlist.Action.NEXT).pageId())
                .isEqualTo("visit");
        assertThat(Playlist.choose(entries, VISIT.atTime(15, 0), "start", 0, Playlist.Action.ROTATE).pageId())
                .as("the page shown last is not among them: its old position").isEqualTo("visit");
    }

    @Test
    void aNonExclusiveDatedPageJoinsTheRotation() {
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("start", true, List.of(SATURDAY)),
                dated("visit", VISIT, VISIT, false));
        assertThat(Playlist.eligible(entries, VISIT.atTime(9, 0)).pageIds()).containsExactly("start", "visit");
        assertThat(Playlist.eligible(entries, VISIT.atTime(9, 0)).exclusive()).isFalse();
    }

    @Test
    void aDisabledOrNotEligibleExclusivePageDoesNotPushTheOthersAside() {
        PageWindow afternoon = new PageWindow(14 * 60, 18 * 60, EnumSet.allOf(DayOfWeek.class));
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("start", true, List.of()),
                new Playlist.Entry("off", false, List.of(), VISIT, VISIT, true),
                dated("later", VISIT, VISIT, true, afternoon));
        assertThat(Playlist.eligible(entries, VISIT.atTime(9, 0)).pageIds()).containsExactly("start");
        assertThat(Playlist.eligible(entries, VISIT.atTime(14, 0)).pageIds()).containsExactly("later");
        assertThat(Playlist.eligible(entries, VISIT.atTime(18, 0)).pageIds()).containsExactly("start");
    }

    @Test
    void aPageOutsideItsRangeIsNeverTheFallback() {
        PageWindow mornings = new PageWindow(6 * 60, 9 * 60, EnumSet.allOf(DayOfWeek.class));
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("start", true, List.of(mornings)),
                dated("visit", VISIT, VISIT, true));
        // 27.12. noon: nothing eligible; the visit page has no windows but its date is over
        Playlist.Eligibility after = Playlist.eligible(entries, VISIT.plusDays(1).atTime(12, 0));
        assertThat(after.builtin()).isTrue();
        assertThat(Playlist.choose(entries, VISIT.plusDays(1).atTime(12, 0), "visit", 1, Playlist.Action.ROTATE)
                .pageId()).isNull();
        // a page without windows and without a range stays the fallback, as before
        List<Playlist.Entry> withFallback = List.of(new Playlist.Entry("start", true, List.of(mornings)),
                dated("visit", VISIT, VISIT, true), new Playlist.Entry("always", true, List.of()));
        assertThat(Playlist.eligible(withFallback, VISIT.plusDays(1).atTime(12, 0)).pageIds())
                .containsExactly("always");
        assertThat(Playlist.eligible(withFallback, VISIT.atTime(12, 0)).pageIds()).containsExactly("visit");
    }

    @Test
    void theEntryRejectsAnInvertedOrTooLongRange() {
        assertThatThrownBy(() -> dated("x", VISIT, VISIT.minusDays(1), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dated("x", VISIT, VISIT.plusDays(Playlist.Entry.MAX_RANGE_DAYS), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(dated("x", VISIT, VISIT.plusDays(Playlist.Entry.MAX_RANGE_DAYS - 1), false).validUntil())
                .isEqualTo(LocalDate.of(2027, 12, 26));
        assertThatThrownBy(() -> new PageWindow(0, 60, EnumSet.of(DayOfWeek.MONDAY), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageWindow(0, 60, EnumSet.of(DayOfWeek.MONDAY), 31))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new PageWindow(0, 60, EnumSet.of(DayOfWeek.MONDAY), 30).refreshMinutes()).isEqualTo(30);
    }
}
