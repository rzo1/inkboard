package dev.inkboard.mealplan.demo;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.mealplan.domain.ConflictPolicy;
import dev.inkboard.mealplan.domain.CopyResult;
import dev.inkboard.mealplan.domain.InMemoryMealEntryRepository;
import dev.inkboard.mealplan.domain.InMemoryMealSlotRepository;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealKey;
import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.domain.MealWeeks;
import dev.inkboard.mealplan.widget.MealWidgetConfig;
import dev.inkboard.mealplan.widget.MealWidgetRange;
import dev.inkboard.mealplan.widget.MealWidgetView;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class MealPlanDemoDataTest {

    @Test
    void clockIsWednesdayEveningInWeek50() {
        assertThat(MealWeeks.isoWeek(MealPlanDemoData.NOW, MealPlanDemoData.ZONE)).isEqualTo(MealPlanDemoData.CURRENT_WEEK);
        assertThat(MealPlanDemoData.CLOCK.instant()).isEqualTo(MealPlanDemoData.NOW);
        assertThat(MealWeeks.today(MealPlanDemoData.NOW, MealPlanDemoData.ZONE).getDayOfWeek())
                .isEqualTo(DayOfWeek.WEDNESDAY);
    }

    @Test
    void entriesAreUniquePerDayAndSlotAndUseUmlauts() {
        var keys = new HashSet<MealKey>();
        for (MealEntry e : MealPlanDemoData.entries()) {
            assertThat(keys.add(e.key())).as("duplicate %s", e.key()).isTrue();
        }
        assertThat(MealPlanDemoData.previousWeek()).hasSize(21);
        assertThat(MealPlanDemoData.entries()).anyMatch(e -> e.text().contains("ä"))
                .anyMatch(e -> e.text().contains("ü"))
                .anyMatch(e -> e.text().contains("ö"));
    }

    @Test
    void demoWidgetShowsTheIntendedEdgeCases() {
        var view = service().widget(MealWidgetConfig.DEFAULT, MealPlanDemoData.NOW, MealPlanDemoData.ZONE, Locale.GERMAN);
        assertThat(view.rows()).hasSize(7);
        assertThat(view.rows().get(5).hasMeals()).as("Saturday empty").isFalse();
        assertThat(view.rows().get(4).cells().get(1).truncated()).as("Friday lunch shortened").isTrue();
        assertThat(view.rows().get(2).highlighted()).isTrue();

        var hidden = service().widget(MealWidgetConfig.DEFAULT.withHideEmptyDays(true),
                MealPlanDemoData.NOW, MealPlanDemoData.ZONE, Locale.GERMAN);
        assertThat(hidden.rows()).extracting(MealWidgetView.Row::date)
                .doesNotContain(LocalDate.of(2026, 12, 12))
                .hasSize(6);

        var next7 = service().widget(MealWidgetConfig.DEFAULT.withRange(MealWidgetRange.NEXT_7_DAYS),
                MealPlanDemoData.NOW, MealPlanDemoData.ZONE, Locale.ENGLISH);
        assertThat(next7.rows().getLast().date()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(next7.rows().getLast().hasMeals()).isTrue();
    }

    @Test
    void copyLastWeekOntoTheDemoWeekFillsTheGaps() {
        CopyResult result = service().copyPreviousWeek(MealPlanDemoData.CURRENT_WEEK, ConflictPolicy.SKIP_EXISTING);
        // free in week 50: Thursday breakfast and the whole Saturday
        assertThat(result.copied()).extracting(MealEntry::date).extracting(LocalDate::getDayOfWeek)
                .containsExactly(DayOfWeek.THURSDAY, DayOfWeek.SATURDAY, DayOfWeek.SATURDAY, DayOfWeek.SATURDAY);
        assertThat(result.unchanged()).hasSize(7); // e.g. Monday's "Müsli mit Äpfeln"
        assertThat(result.skippedConflicts()).hasSize(10);
        assertThat(result.copied().size() + result.unchanged().size() + result.skippedConflicts().size()).isEqualTo(21);
    }

    private static MealPlanService service() {
        return new MealPlanService(new InMemoryMealEntryRepository().with(MealPlanDemoData.entries()),
                InMemoryMealSlotRepository.withDefaults());
    }
}
