package dev.inkboard.mealplan.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.mealplan.domain.MealEntry;
import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary, M4/M6 pre-work round 1 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>{@code MealEntry.normalizeText} (MealEntry.java:52) only collapses {@code \s} and {@code \p{Z}}:
 * a meal text made of zero-width characters passes "must not be empty" and occupies the slot with an
 * invisible meal (it also blocks "copy week" as a conflict); C0 controls and unpaired surrogates are
 * stored as is.
 *
 * <p>Expected: at least one visible character; control characters other than whitespace and unpaired
 * surrogates rejected or removed.
 */
class MealTextControlCharsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 9);

    @ParameterizedTest
    @ValueSource(strings = {"​", "⁠﻿", "​ ​"})
    void invisibleOnlyTextIsRejected(String text) {
        assertThat(catchThrowable(() -> MealEntry.of(DAY, "lunch", text))).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Pizza\u0000", "Piz\u0007za", "Pizza\uD800"})
    void controlCharactersAndLoneSurrogatesDoNotSurvive(String text) {
        Throwable t = catchThrowable(() -> MealEntry.of(DAY, "lunch", text));
        if (t == null) {
            String stored = MealEntry.of(DAY, "lunch", text).text();
            assertThat(stored.codePoints().noneMatch(cp -> Character.getType(cp) == Character.CONTROL
                    || Character.getType(cp) == Character.SURROGATE))
                    .as("stored text %s", stored.codePoints().mapToObj(Integer::toHexString).toList())
                    .isTrue();
        } else {
            assertThat(t).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
