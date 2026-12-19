package dev.inkboard.todo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/** All expectations are for an explicit zone; nothing depends on the JVM default zone. */
class DueStatusTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 9);

    private static Instant berlin(LocalDate date, int h, int m, int s) {
        return ZonedDateTime.of(date, LocalTime.of(h, m, s), BERLIN).toInstant();
    }

    private static DueStatus status(DueDate due, Instant now) {
        return DueStatus.of(due, now, BERLIN);
    }

    @Test
    void allDayIsDueTodayUntilTheDayEndsThenOverdue() {
        DueDate due = DueDate.on(DAY);
        assertThat(status(due, berlin(DAY.minusDays(1), 23, 59, 59))).isEqualTo(DueStatus.UPCOMING);
        assertThat(status(due, berlin(DAY, 0, 0, 0))).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(status(due, berlin(DAY, 23, 59, 59))).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(status(due, berlin(DAY.plusDays(1), 0, 0, 0))).isEqualTo(DueStatus.OVERDUE);
    }

    @Test
    void timedIsOverdueFromItsTime() {
        DueDate due = DueDate.at(DAY, LocalTime.of(18, 0));
        assertThat(status(due, berlin(DAY, 17, 59, 59))).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(status(due, berlin(DAY, 18, 0, 0))).isEqualTo(DueStatus.OVERDUE);
        assertThat(status(due, berlin(DAY.minusDays(1), 18, 0, 0))).isEqualTo(DueStatus.UPCOMING);
    }

    @Test
    void upcomingWindowAndLater() {
        Instant now = berlin(DAY, 12, 0, 0);
        assertThat(status(DueDate.on(DAY.plusDays(7)), now)).isEqualTo(DueStatus.UPCOMING);
        assertThat(status(DueDate.on(DAY.plusDays(8)), now)).isEqualTo(DueStatus.LATER);
        assertThat(DueStatus.of(DueDate.on(DAY.plusDays(1)), now, BERLIN, 0)).isEqualTo(DueStatus.LATER);
        assertThat(status(null, now)).isEqualTo(DueStatus.NONE);
    }

    @Test
    void todayIsTheTargetZonesDate() {
        // 23:30 UTC on the 9th is already the 10th in Berlin
        Instant now = Instant.parse("2026-12-09T23:30:00Z");
        DueDate due = DueDate.on(DAY);
        assertThat(DueStatus.of(due, now, ZoneOffset.UTC)).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(DueStatus.of(due, now, BERLIN)).isEqualTo(DueStatus.OVERDUE);
        assertThat(DueStatus.of(DueDate.on(DAY.plusDays(1)), now, BERLIN)).isEqualTo(DueStatus.DUE_TODAY);
    }

    @Test
    void springForwardDayHas23HoursAndAllDayBecomesOverdueAtTheNextMidnight() {
        LocalDate dst = LocalDate.of(2026, 3, 29); // 02:00 -> 03:00
        DueDate due = DueDate.on(dst);
        assertThat(due.deadline(BERLIN)).isEqualTo(Instant.parse("2026-03-29T22:00:00Z"));
        assertThat(java.time.Duration.between(dst.atStartOfDay(BERLIN).toInstant(), due.deadline(BERLIN)).toHours())
                .isEqualTo(23);
        assertThat(status(due, Instant.parse("2026-03-29T21:59:59Z"))).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(status(due, Instant.parse("2026-03-29T22:00:00Z"))).isEqualTo(DueStatus.OVERDUE);
    }

    @Test
    void springForwardGapTimeMovesForward() {
        LocalDate dst = LocalDate.of(2026, 3, 29);
        DueDate due = DueDate.at(dst, LocalTime.of(2, 30)); // does not exist in Berlin
        assertThat(due.deadline(BERLIN)).isEqualTo(berlin(dst, 3, 30, 0)).isEqualTo(Instant.parse("2026-03-29T01:30:00Z"));
        assertThat(status(due, Instant.parse("2026-03-29T01:29:59Z"))).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(status(due, Instant.parse("2026-03-29T01:30:00Z"))).isEqualTo(DueStatus.OVERDUE);
    }

    @Test
    void fallBackDayHas25HoursAndAllDayBecomesOverdueAtTheNextMidnight() {
        LocalDate dst = LocalDate.of(2026, 10, 25); // 03:00 -> 02:00
        DueDate due = DueDate.on(dst);
        assertThat(due.deadline(BERLIN)).isEqualTo(Instant.parse("2026-10-25T23:00:00Z"));
        assertThat(java.time.Duration.between(dst.atStartOfDay(BERLIN).toInstant(), due.deadline(BERLIN)).toHours())
                .isEqualTo(25);
        assertThat(status(due, Instant.parse("2026-10-25T22:59:59Z"))).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(status(due, Instant.parse("2026-10-25T23:00:00Z"))).isEqualTo(DueStatus.OVERDUE);
    }

    @Test
    void fallBackAmbiguousTimeUsesTheFirstOccurrence() {
        LocalDate dst = LocalDate.of(2026, 10, 25);
        DueDate due = DueDate.at(dst, LocalTime.of(2, 30));
        Instant first = OffsetDateTime.of(LocalDateTime.of(dst, LocalTime.of(2, 30)), ZoneOffset.ofHours(2)).toInstant();
        assertThat(due.deadline(BERLIN)).isEqualTo(first).isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(status(due, first.minusSeconds(1))).isEqualTo(DueStatus.DUE_TODAY);
        assertThat(status(due, first.plusSeconds(3600))).isEqualTo(DueStatus.OVERDUE); // second 02:30
    }
}
