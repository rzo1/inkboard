package dev.inkboard.mealplan.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.mealplan.widget.TextEllipsis;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary, M4/M6 pre-work round 2 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>The grapheme fix allocates {@code new int[maxLength + 1]} up front. The public utility documents
 * any positive limit as valid, but {@code Integer.MAX_VALUE} overflows to a negative array size
 * ({@link NegativeArraySizeException}), {@code Integer.MAX_VALUE - 1} gives "Requested array size
 * exceeds VM limit", and a limit of a few hundred million allocates gigabytes for a three-letter
 * text. Only {@code MealWidgetConfig} caps the limit at 500 today; any other caller (the TODO widget or the renderer reusing the helper once it moves to the SPI) is exposed.
 *
 * <p>Expected: the cost depends on the text, not on the limit (e.g. keep only the last two cluster
 * ends), and a short text is returned unchanged for any limit.
 */
class TextEllipsisHugeLimitTest {

    @ParameterizedTest
    @ValueSource(ints = {Integer.MAX_VALUE, Integer.MAX_VALUE - 1})
    void shortTextFitsForAnyLimit(int limit) {
        // the failure is a NegativeArraySizeException or an OutOfMemoryError ("Requested array size
        // exceeds VM limit", thrown without exhausting the heap); caught so the fork survives
        String[] result = new String[1];
        Throwable thrown = catchThrowable(() -> result[0] = TextEllipsis.truncate("Käse", limit));
        assertThat(thrown).isNull();
        assertThat(result[0]).isEqualTo("Käse");
    }
}
