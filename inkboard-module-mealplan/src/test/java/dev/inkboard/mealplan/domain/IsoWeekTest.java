package dev.inkboard.mealplan.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IsoWeekTest {

    @Test
    void week53Exists2026AndBelongsPartlyToTheNextCalendarYear() {
        assertThat(IsoWeek.weeksIn(2026)).isEqualTo(53);
        assertThat(IsoWeek.weeksIn(2025)).isEqualTo(52);
        assertThat(IsoWeek.weeksIn(2020)).isEqualTo(53);

        IsoWeek w53 = IsoWeek.parse("2026-W53");
        assertThat(w53.monday()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(w53.sunday()).isEqualTo(LocalDate.of(2027, 1, 3));
        assertThat(IsoWeek.of(LocalDate.of(2027, 1, 1))).isEqualTo(w53);
        assertThat(w53.next()).isEqualTo(new IsoWeek(2027, 1));
        assertThat(w53.next().monday()).isEqualTo(LocalDate.of(2027, 1, 4));
        assertThat(new IsoWeek(2027, 1).previous()).isEqualTo(w53);
    }

    @Test
    void week1CanStartInTheOldCalendarYear() {
        assertThat(IsoWeek.of(LocalDate.of(2024, 12, 30))).isEqualTo(new IsoWeek(2025, 1));
        assertThat(new IsoWeek(2025, 1).monday()).isEqualTo(LocalDate.of(2024, 12, 30));
        assertThat(new IsoWeek(2025, 1).previous()).isEqualTo(new IsoWeek(2024, 52));
        assertThat(new IsoWeek(2025, 52).next()).isEqualTo(new IsoWeek(2026, 1));
    }

    @Test
    void rejectsWeeksThatDoNotExist() {
        assertThatThrownBy(() -> new IsoWeek(2025, 53)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IsoWeek(2026, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IsoWeek.parse("2026-53")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IsoWeek.parse(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"2026-W01,2026-W01", "2026-W1,2026-W01", " 2026-W50 ,2026-W50"})
    void parsesAndFormats(String in, String out) {
        assertThat(IsoWeek.parse(in).toString()).isEqualTo(out);
    }

    @Test
    void everyDayOfSeveralYearsMapsToAMondayToSundayWeekContainingIt() {
        for (LocalDate d = LocalDate.of(2019, 12, 1); d.isBefore(LocalDate.of(2032, 2, 1)); d = d.plusDays(1)) {
            IsoWeek w = IsoWeek.of(d);
            assertThat(w.monday().getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
            assertThat(w.days().contains(d)).as("%s in %s", d, w).isTrue();
            assertThat(w.days().length()).isEqualTo(7);
            assertThat(w.next().monday()).isEqualTo(w.monday().plusWeeks(1));
            assertThat(IsoWeek.parse(w.toString())).isEqualTo(w);
        }
    }

    @Test
    void ordersChronologically() {
        assertThat(new IsoWeek(2026, 53)).isLessThan(new IsoWeek(2027, 1));
        assertThat(new IsoWeek(2026, 2)).isGreaterThan(new IsoWeek(2026, 1));
        assertThat(new IsoWeek(2026, 10).plusWeeks(-10)).isEqualTo(new IsoWeek(2025, 52));
    }
}
