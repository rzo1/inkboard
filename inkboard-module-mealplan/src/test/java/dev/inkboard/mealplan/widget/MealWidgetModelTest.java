package dev.inkboard.mealplan.widget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealSlot;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class MealWidgetModelTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** Wednesday 2026-12-09 17:30 Berlin; week Mon 07.12. – Sun 13.12. */
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 17, 30, 0, 0, BERLIN).toInstant();
    private static final LocalDate MON = LocalDate.of(2026, 12, 7);

    private final List<MealSlot> slots = new ArrayList<>(MealSlot.defaults());
    private final List<MealEntry> entries = List.of(
            MealEntry.of(MON, "lunch", "Schupfnudeln"),
            MealEntry.of(MON.plusDays(2), "breakfast", "Müsli"),
            new MealEntry(MON.plusDays(2), "dinner", "Flammkuchen", "Teig kaufen"),
            MealEntry.of(MON.plusDays(4), "dinner", "Pizza"),
            MealEntry.of(MON.plusDays(8), "lunch", "Linsen"), // next week (Tue 15.12.)
            MealEntry.of(MON.minusDays(1), "lunch", "Braten")); // last week

    private MealWidgetView build(MealWidgetConfig config) {
        return MealWidgetModel.build(entries, slots, config, NOW, BERLIN, Locale.GERMAN);
    }

    @Test
    void currentWeekShowsMondayToSundayWithAllActiveSlots() {
        MealWidgetView view = build(MealWidgetConfig.DEFAULT);

        assertThat(view.rows()).extracting(MealWidgetView.Row::date).containsExactlyElementsOf(
                MON.datesUntil(MON.plusDays(7)).toList());
        assertThat(view.columns()).extracting(MealWidgetView.Column::label)
                .containsExactly("Frühstück", "Mittagessen", "Abendessen");
        MealWidgetView.Row wed = view.rows().get(2);
        assertThat(wed.dayOfWeek()).isEqualTo(DayOfWeek.WEDNESDAY);
        assertThat(wed.cells()).extracting(MealWidgetView.Cell::text).containsExactly("Müsli", null, "Flammkuchen");
        assertThat(wed.cells().get(2).hasNotes()).isTrue();
        assertThat(view.isEmpty()).isFalse();
    }

    @Test
    void hideEmptyDaysDropsDaysWithoutAnyMealInTheShownSlots() {
        MealWidgetView all = build(MealWidgetConfig.DEFAULT.withHideEmptyDays(false));
        MealWidgetView hidden = build(MealWidgetConfig.DEFAULT.withHideEmptyDays(true));

        assertThat(all.rows()).hasSize(7);
        assertThat(hidden.rows()).extracting(MealWidgetView.Row::date)
                .containsExactly(MON, MON.plusDays(2), MON.plusDays(4));
        assertThat(hidden.rows()).allMatch(MealWidgetView.Row::hasMeals);

        // a day counts as empty if it only has meals in slots that are not shown
        MealWidgetView dinnerOnly = build(MealWidgetConfig.DEFAULT.withHideEmptyDays(true).withSlotIds(List.of("dinner")));
        assertThat(dinnerOnly.rows()).extracting(MealWidgetView.Row::date).containsExactly(MON.plusDays(2), MON.plusDays(4));
        assertThat(dinnerOnly.columns()).extracting(MealWidgetView.Column::slotId).containsExactly("dinner");
    }

    @Test
    void hideEmptyDaysOnAnEmptyWeekGivesNoRows() {
        MealWidgetView view = MealWidgetModel.build(List.of(), slots,
                MealWidgetConfig.DEFAULT.withHideEmptyDays(true), NOW, BERLIN, Locale.GERMAN);
        assertThat(view.rows()).isEmpty();
        assertThat(view.isEmpty()).isTrue();
        assertThat(view.range().length()).isEqualTo(7);

        assertThat(MealWidgetModel.build(List.of(), slots, MealWidgetConfig.DEFAULT, NOW, BERLIN, Locale.GERMAN).isEmpty())
                .isTrue();
    }

    @Test
    void nextSevenDaysStartsTodayAndReachesIntoNextWeek() {
        MealWidgetView view = build(MealWidgetConfig.DEFAULT.withRange(MealWidgetRange.NEXT_7_DAYS));

        assertThat(view.rows()).hasSize(7);
        assertThat(view.rows().getFirst().date()).isEqualTo(MON.plusDays(2));
        assertThat(view.rows().getFirst().today()).isTrue();
        assertThat(view.rows().getLast().date()).isEqualTo(MON.plusDays(8));
        assertThat(view.rows().getLast().cells().get(1).text()).isEqualTo("Linsen");
        assertThat(view.rows()).noneMatch(MealWidgetView.Row::past);
    }

    @Test
    void highlightsTodayOnlyWhenConfigured() {
        MealWidgetView on = build(MealWidgetConfig.DEFAULT.withHighlightToday(true));
        MealWidgetView off = build(MealWidgetConfig.DEFAULT.withHighlightToday(false));

        assertThat(on.rows()).filteredOn(MealWidgetView.Row::highlighted).extracting(MealWidgetView.Row::date)
                .containsExactly(MON.plusDays(2));
        assertThat(off.rows()).noneMatch(MealWidgetView.Row::highlighted);
        assertThat(off.rows()).filteredOn(MealWidgetView.Row::today).hasSize(1);
        assertThat(on.rows()).filteredOn(MealWidgetView.Row::past).extracting(MealWidgetView.Row::date)
                .containsExactly(MON, MON.plusDays(1));
    }

    @Test
    void todayFollowsTheTargetZone() {
        // Monday 00:30 in Berlin is still Sunday 23:30 in UTC
        Instant mondayEarlyInBerlin = ZonedDateTime.of(2026, 12, 14, 0, 30, 0, 0, BERLIN).toInstant();
        MealWidgetView berlin = MealWidgetModel.build(entries, slots, MealWidgetConfig.DEFAULT,
                mondayEarlyInBerlin, BERLIN, Locale.GERMAN);
        MealWidgetView utc = MealWidgetModel.build(entries, slots, MealWidgetConfig.DEFAULT,
                mondayEarlyInBerlin, ZoneOffset.UTC, Locale.GERMAN);

        assertThat(berlin.range().start()).isEqualTo(MON.plusDays(7));
        assertThat(berlin.rows().getFirst().today()).isTrue();
        assertThat(utc.range().start()).isEqualTo(MON);
        assertThat(utc.rows().getLast().today()).isTrue();
    }

    @Test
    void slotSelectionFollowsSlotOrderAndIgnoresUnknownAndInactiveSlots() {
        slots.add(new MealSlot("snack", LocalizedName.of("Vesper", "Snack"), 15, false));
        MealWidgetView view = build(MealWidgetConfig.DEFAULT.withSlotIds(List.of("dinner", "deleted", "breakfast", "snack")));

        assertThat(view.columns()).extracting(MealWidgetView.Column::slotId).containsExactly("breakfast", "dinner");
        assertThat(build(MealWidgetConfig.DEFAULT).columns()).extracting(MealWidgetView.Column::slotId)
                .containsExactly("breakfast", "lunch", "dinner");
    }

    @Test
    void columnLabelsFollowTheLocale() {
        MealWidgetView en = MealWidgetModel.build(entries, slots, MealWidgetConfig.DEFAULT, NOW, BERLIN, Locale.ENGLISH);
        assertThat(en.columns()).extracting(MealWidgetView.Column::label).containsExactly("Breakfast", "Lunch", "Dinner");
    }

    @Test
    void longTextsAreShortenedWithAnEllipsis() {
        List<MealEntry> longOne = List.of(MealEntry.of(MON, "lunch", "Käsespätzle mit Röstzwiebeln und Salat"));
        MealWidgetView view = MealWidgetModel.build(longOne, slots, MealWidgetConfig.DEFAULT.withMaxTextLength(17),
                NOW, BERLIN, Locale.GERMAN);
        MealWidgetView.Cell cell = view.rows().getFirst().cells().get(1);
        assertThat(cell.text()).isEqualTo("Käsespätzle mit…");
        assertThat(cell.truncated()).isTrue();

        MealWidgetView unlimited = MealWidgetModel.build(longOne, slots, MealWidgetConfig.DEFAULT.withMaxTextLength(0),
                NOW, BERLIN, Locale.GERMAN);
        assertThat(unlimited.rows().getFirst().cells().get(1).text()).isEqualTo(longOne.getFirst().text());
        assertThat(unlimited.rows().getFirst().cells().get(1).truncated()).isFalse();
    }

    @Test
    void configDefaultsAndValidation() {
        MealWidgetConfig c = new MealWidgetConfig(null, null, false, false, 0);
        assertThat(c.slotIds()).isEmpty();
        assertThat(c.range()).isEqualTo(MealWidgetRange.CURRENT_WEEK);
        assertThatThrownBy(() -> MealWidgetConfig.DEFAULT.withMaxTextLength(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
