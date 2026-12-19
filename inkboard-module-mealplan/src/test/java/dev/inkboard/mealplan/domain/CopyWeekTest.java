package dev.inkboard.mealplan.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CopyWeekTest {

    private static final IsoWeek SOURCE = IsoWeek.parse("2026-W49");
    private static final IsoWeek TARGET = IsoWeek.parse("2026-W50");
    private static final LocalDate S_MON = SOURCE.monday();
    private static final LocalDate T_MON = TARGET.monday();

    private InMemoryMealEntryRepository entries;
    private InMemoryMealSlotRepository slots;
    private MealPlanService service;

    @BeforeEach
    void setUp() {
        entries = new InMemoryMealEntryRepository();
        slots = InMemoryMealSlotRepository.withDefaults();
        service = new MealPlanService(entries, slots);
        entries.with(List.of(
                MealEntry.of(S_MON, "breakfast", "Müsli"),
                new MealEntry(S_MON, "lunch", "Linsensuppe", "mit Würstchen"),
                MealEntry.of(S_MON.plusDays(2), "dinner", "Flammkuchen"),
                MealEntry.of(S_MON.plusDays(6), "lunch", "Sauerbraten")));
    }

    @Test
    void copiesToTheSameWeekdayAndSlotIncludingNotes() {
        CopyResult result = service.copyPreviousWeek(TARGET, ConflictPolicy.FAIL);

        assertThat(result.source()).isEqualTo(SOURCE);
        assertThat(result.copied()).hasSize(4);
        assertThat(result.written()).isEqualTo(4);
        assertThat(entries.find(T_MON, "lunch")).contains(new MealEntry(T_MON, "lunch", "Linsensuppe", "mit Würstchen"));
        assertThat(entries.find(T_MON.plusDays(2), "dinner").orElseThrow().date().getDayOfWeek())
                .isEqualTo(DayOfWeek.WEDNESDAY);
        assertThat(entries.find(T_MON.plusDays(6), "lunch")).map(MealEntry::text).contains("Sauerbraten");
        // the source week is untouched
        assertThat(entries.findBetween(S_MON, SOURCE.sunday())).hasSize(4);
    }

    @Test
    void skipExistingKeepsDifferentTargetEntries() {
        entries.save(MealEntry.of(T_MON, "breakfast", "Rührei"));

        CopyResult result = service.copyWeek(SOURCE, TARGET, ConflictPolicy.SKIP_EXISTING);

        assertThat(result.copied()).hasSize(3);
        assertThat(result.skippedConflicts()).singleElement().satisfies(c -> {
            assertThat(c.existing().text()).isEqualTo("Rührei");
            assertThat(c.incoming().text()).isEqualTo("Müsli");
            assertThat(c.key()).isEqualTo(new MealKey(T_MON, "breakfast"));
        });
        assertThat(entries.find(T_MON, "breakfast")).map(MealEntry::text).contains("Rührei");
    }

    @Test
    void overwriteReplacesDifferentTargetEntries() {
        entries.save(MealEntry.of(T_MON, "breakfast", "Rührei"));

        CopyResult result = service.copyWeek(SOURCE, TARGET, ConflictPolicy.OVERWRITE);

        assertThat(result.copied()).hasSize(3);
        assertThat(result.overwritten()).singleElement().extracting(c -> c.existing().text()).isEqualTo("Rührei");
        assertThat(result.written()).isEqualTo(4);
        assertThat(entries.find(T_MON, "breakfast")).map(MealEntry::text).contains("Müsli");
    }

    @Test
    void failReportsAllConflictsAndWritesNothing() {
        entries.save(MealEntry.of(T_MON, "breakfast", "Rührei"));
        entries.save(new MealEntry(T_MON, "lunch", "Linsensuppe", "ohne Würstchen")); // notes differ
        int writesBefore = entries.writes.get();
        List<MealEntry> before = entries.all();

        assertThatThrownBy(() -> service.copyWeek(SOURCE, TARGET, ConflictPolicy.FAIL))
                .isInstanceOfSatisfying(CopyConflictException.class, ex -> assertThat(ex.conflicts())
                        .extracting(MealConflict::key)
                        .containsExactly(new MealKey(T_MON, "breakfast"), new MealKey(T_MON, "lunch")));

        assertThat(entries.writes.get()).isEqualTo(writesBefore);
        assertThat(entries.all()).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(ConflictPolicy.class)
    void copyingTwiceIsIdempotentForEveryPolicy(ConflictPolicy policy) {
        entries.save(MealEntry.of(T_MON.plusDays(4), "dinner", "Pizza")); // target-only entry, never touched
        service.copyWeek(SOURCE, TARGET, policy);
        List<MealEntry> afterFirst = entries.all();
        int writes = entries.writes.get();

        CopyResult second = service.copyWeek(SOURCE, TARGET, policy);

        assertThat(second.written()).isZero();
        assertThat(second.unchanged()).hasSize(4);
        assertThat(entries.writes.get()).isEqualTo(writes);
        assertThat(entries.all()).isEqualTo(afterFirst);
        assertThat(entries.find(T_MON.plusDays(4), "dinner")).map(MealEntry::text).contains("Pizza");
    }

    @Test
    void skipExistingIsIdempotentWithConflictsToo() {
        entries.save(MealEntry.of(T_MON, "breakfast", "Rührei"));
        service.copyWeek(SOURCE, TARGET, ConflictPolicy.SKIP_EXISTING);
        List<MealEntry> afterFirst = entries.all();

        CopyResult second = service.copyWeek(SOURCE, TARGET, ConflictPolicy.SKIP_EXISTING);

        assertThat(second.written()).isZero();
        assertThat(second.skippedConflicts()).hasSize(1);
        assertThat(entries.all()).isEqualTo(afterFirst);
    }

    @Test
    void inactiveAndUnknownSlotsAreSkipped() {
        slots.save(slots.find("dinner").orElseThrow().withActive(false));
        entries.save(MealEntry.of(S_MON.plusDays(1), "snack", "Obst")); // slot was deleted

        CopyResult result = service.copyWeek(SOURCE, TARGET, ConflictPolicy.FAIL);

        assertThat(result.skippedInactive()).extracting(MealEntry::slotId).containsExactly("snack", "dinner");
        assertThat(result.copied()).extracting(MealEntry::slotId).containsExactly("breakfast", "lunch", "lunch");
        assertThat(entries.findBetween(T_MON, TARGET.sunday())).noneMatch(e -> e.slotId().equals("dinner"));
    }

    @Test
    void copiesAcrossTheYearBoundaryIntoWeek53AndOut() {
        IsoWeek w52 = IsoWeek.parse("2026-W52");
        IsoWeek w53 = IsoWeek.parse("2026-W53");
        IsoWeek w01 = IsoWeek.parse("2027-W01");
        entries.save(MealEntry.of(w52.monday().plusDays(3), "dinner", "Raclette")); // Thu 2026-12-24

        service.copyWeek(w52, w53, ConflictPolicy.FAIL);
        service.copyWeek(w53, w01, ConflictPolicy.FAIL);

        assertThat(entries.find(LocalDate.of(2026, 12, 31), "dinner")).map(MealEntry::text).contains("Raclette");
        assertThat(entries.find(LocalDate.of(2027, 1, 7), "dinner")).map(MealEntry::text).contains("Raclette");
    }

    @Test
    void copiesAnyEarlierWeekAndRejectsCopyingAWeekOntoItself() {
        CopyResult result = service.copyWeek(SOURCE, SOURCE.plusWeeks(3), ConflictPolicy.FAIL);
        assertThat(result.copied()).extracting(MealEntry::date).allMatch(d -> IsoWeek.of(d).equals(SOURCE.plusWeeks(3)));

        assertThatThrownBy(() -> service.copyWeek(SOURCE, SOURCE, ConflictPolicy.OVERWRITE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void emptySourceWeekCopiesNothing() {
        CopyResult result = service.copyWeek(IsoWeek.parse("2026-W10"), TARGET, ConflictPolicy.FAIL);
        assertThat(result.written()).isZero();
        assertThat(result.unchanged()).isEmpty();
    }
}
