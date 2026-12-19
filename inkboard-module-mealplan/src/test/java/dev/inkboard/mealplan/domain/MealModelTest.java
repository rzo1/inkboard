package dev.inkboard.mealplan.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class MealModelTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 9);

    @Test
    void defaultSlotsAreBreakfastLunchDinnerInGermanAndEnglish() {
        assertThat(MealSlot.defaults()).extracting(MealSlot::id).containsExactly("breakfast", "lunch", "dinner");
        assertThat(MealSlot.defaults()).extracting(s -> s.name().in(Locale.GERMAN))
                .containsExactly("Frühstück", "Mittagessen", "Abendessen");
        assertThat(MealSlot.defaults()).extracting(s -> s.name().in(Locale.ENGLISH))
                .containsExactly("Breakfast", "Lunch", "Dinner");
        assertThat(MealSlot.defaults()).allMatch(MealSlot::active);
    }

    @Test
    void localizedNameFallsBackToGerman() {
        LocalizedName name = LocalizedName.of("  Vesper  ", " ");
        assertThat(name.de()).isEqualTo("Vesper");
        assertThat(name.in(Locale.ENGLISH)).isEqualTo("Vesper");
        assertThat(name.in(Locale.FRENCH)).isEqualTo("Vesper");
        assertThat(name.in(null)).isEqualTo("Vesper");
        assertThatThrownBy(() -> LocalizedName.of(" ", "Snack")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void slotIdsAreRestricted() {
        assertThat(MealSlot.isValidId("snack_2")).isTrue();
        assertThat(MealSlot.isValidId("Snack")).isFalse();
        assertThat(MealSlot.isValidId("2nd")).isFalse();
        assertThat(MealSlot.isValidId("a".repeat(33))).isFalse();
        assertThatThrownBy(() -> new MealSlot("x y", LocalizedName.of("X", null), 1, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void entryTextIsOneTrimmedLineAndNotesAreOptional() {
        MealEntry e = new MealEntry(DAY, "lunch", "  Nudeln\n mit   Soße ", "  \n ");
        assertThat(e.text()).isEqualTo("Nudeln mit Soße");
        assertThat(e.notes()).isNull();

        MealEntry withNotes = new MealEntry(DAY, "lunch", "Suppe", " Zeile 1\nZeile 2 ");
        assertThat(withNotes.notes()).isEqualTo("Zeile 1\nZeile 2");
    }

    @Test
    void entryValidation() {
        assertThatThrownBy(() -> MealEntry.of(DAY, "lunch", "   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MealEntry.of(DAY, "lunch", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MealEntry.of(DAY, "lunch", "x".repeat(201))).isInstanceOf(IllegalArgumentException.class);
        assertThat(MealEntry.of(DAY, "lunch", "ä".repeat(200)).text()).hasSize(200);
        assertThatThrownBy(() -> new MealEntry(DAY, "lunch", "x", "n".repeat(2001)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MealEntry.of(DAY, "Lunch", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MealEntry.of(null, "lunch", "x")).isInstanceOf(NullPointerException.class);
    }

    @Test
    void sameContentComparesTextAndNotesOnly() {
        MealEntry a = new MealEntry(DAY, "lunch", "Suppe", "scharf");
        assertThat(a.sameContentAs(a.withDate(DAY.plusDays(7)))).isTrue();
        assertThat(a.sameContentAs(new MealEntry(DAY, "lunch", "Suppe", null))).isFalse();
        assertThat(a.sameContentAs(new MealEntry(DAY, "lunch", "suppe", "scharf"))).isFalse();
        assertThat(a.sameContentAs(null)).isFalse();
    }
}
