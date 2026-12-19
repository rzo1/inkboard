package dev.inkboard.mealplan.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MealServicesTest {

    private static final IsoWeek WEEK = IsoWeek.parse("2026-W50");
    private static final LocalDate MON = WEEK.monday();

    private InMemoryMealEntryRepository entries;
    private InMemoryMealSlotRepository slotRepo;
    private MealSlotService slots;
    private MealPlanService plan;

    @BeforeEach
    void setUp() {
        entries = new InMemoryMealEntryRepository();
        slotRepo = new InMemoryMealSlotRepository();
        slots = new MealSlotService(slotRepo, entries);
        plan = new MealPlanService(entries, slotRepo);
    }

    @Test
    void ensureDefaultsSeedsOnlyAnEmptyConfiguration() {
        assertThat(slots.ensureDefaults()).isTrue();
        assertThat(slots.all()).extracting(MealSlot::id).containsExactly("breakfast", "lunch", "dinner");

        slots.setActive("breakfast", false);
        slots.setActive("lunch", false);
        slots.setActive("dinner", false);
        assertThat(slots.ensureDefaults()).isFalse();
        assertThat(slots.active()).isEmpty();
    }

    @Test
    void addReorderAndDeactivateSlots() {
        slots.ensureDefaults();
        slots.save(new MealSlot("snack", LocalizedName.of("Vesper", "Snack"), 25, true));
        assertThat(slots.all()).extracting(MealSlot::id).containsExactly("breakfast", "lunch", "snack", "dinner");

        slots.reorder(List.of("dinner", "snack", "lunch", "breakfast"));
        assertThat(slots.all()).extracting(MealSlot::id).containsExactly("dinner", "snack", "lunch", "breakfast");
        assertThat(slots.all()).extracting(MealSlot::sortOrder).containsExactly(10, 20, 30, 40);

        assertThatThrownBy(() -> slots.reorder(List.of("dinner", "snack"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> slots.reorder(List.of("dinner", "dinner", "lunch", "breakfast")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> slots.setActive("nope", true)).isInstanceOf(MealSlotNotFoundException.class);
    }

    @Test
    void slotWithEntriesCannotBeDeletedOnlyDeactivated() {
        slots.ensureDefaults();
        plan.save(MON, "lunch", "Suppe", null);

        assertThatThrownBy(() -> slots.delete("lunch")).isInstanceOf(MealSlotInUseException.class);
        assertThat(slots.delete("breakfast")).isTrue();
        assertThat(slots.all()).extracting(MealSlot::id).containsExactly("lunch", "dinner");
    }

    @Test
    void saveValidatesTheSlotAndReplacesTheEntryOfTheSameDayAndSlot() {
        slots.ensureDefaults();
        plan.save(MON, "lunch", "Suppe", null);
        plan.save(MON, "lunch", " Eintopf ", "Rest einfrieren");

        assertThat(plan.find(MON, "lunch")).contains(new MealEntry(MON, "lunch", "Eintopf", "Rest einfrieren"));
        assertThat(entries.all()).hasSize(1);

        assertThatThrownBy(() -> plan.save(MON, "brunch", "x", null)).isInstanceOf(MealSlotNotFoundException.class);
        slots.setActive("dinner", false);
        assertThatThrownBy(() -> plan.save(MON, "dinner", "x", null)).isInstanceOf(IllegalArgumentException.class);

        assertThat(plan.delete(MON, "lunch")).isTrue();
        assertThat(plan.delete(MON, "lunch")).isFalse();
    }

    @Test
    void weekPlanHasSevenDaysAndKeepsEntriesOfDeactivatedSlotsVisible() {
        slots.ensureDefaults();
        plan.save(MON, "breakfast", "Müsli", null);
        plan.save(MON.plusDays(6), "dinner", "Brotzeit", null);
        plan.save(MON.plusDays(7), "dinner", "nächste Woche", null);
        slots.setActive("dinner", false);

        WeekPlan week = plan.week(WEEK);
        assertThat(week.days()).extracting(WeekPlan.Day::date).containsExactlyElementsOf(WEEK.days().days());
        assertThat(week.slots()).extracting(MealSlot::id).containsExactly("breakfast", "lunch", "dinner");
        assertThat(week.days().getFirst().entry("breakfast")).map(MealEntry::text).contains("Müsli");
        assertThat(week.days().getLast().entry("dinner")).map(MealEntry::text).contains("Brotzeit");

        plan.delete(MON.plusDays(6), "dinner");
        assertThat(plan.week(WEEK).slots()).extracting(MealSlot::id).containsExactly("breakfast", "lunch");
    }

    @Test
    void suggestUsesThePastMeals() {
        slots.ensureDefaults();
        plan.save(MON, "lunch", "Käsespätzle", null);
        plan.save(MON.plusDays(1), "lunch", "Kartoffelsuppe", null);
        plan.save(MON.plusDays(2), "lunch", "Kartoffelsuppe", null);

        assertThat(plan.suggest("ka", 5)).extracting(MealSuggestion::text)
                .containsExactly("Kartoffelsuppe", "Käsespätzle");
    }
}
