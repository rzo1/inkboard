package dev.inkboard.mealplan.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.mealplan.domain.MealEntry;
import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary, M4/M6 pre-work round 2 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>Same gap as in the TODO module (the sanitizer is duplicated): meal texts consisting only of a
 * non-spacing mark, a variation selector, a blank letter (U+3164, U+115F, U+2800) or private-use
 * characters pass "at least one visible character"; bidi overrides/isolates inside the text and
 * noncharacters are stored and later drawn on the Kindle (Java2D applies bidi reordering for U+202A–E).
 *
 * <p>Expected: rejected, or the offending characters removed.
 */
class InvisibleAndSpoofingMealTextTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 9);

    @ParameterizedTest
    @ValueSource(strings = {"́", "️", "ㅤ", "ᅟ", "⠀", ""})
    void invisibleOrGlyphlessTextIsRejected(String text) {
        Throwable thrown = catchThrowable(() -> MealEntry.of(DAY, "abendessen", text));
        assertThat(thrown).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nudeln ‮esußoS", "Nudeln ⁧mit Soße", "Nudeln￾"})
    void bidiOverridesAndNoncharactersAreNotStored(String text) {
        Throwable thrown = catchThrowable(() -> MealEntry.of(DAY, "abendessen", text));
        if (thrown == null) {
            String stored = MealEntry.of(DAY, "abendessen", text).text();
            assertThat(stored.codePoints().filter(cp -> (cp >= 0x202A && cp <= 0x202E)
                    || (cp >= 0x2066 && cp <= 0x2069) || (cp & 0xFFFE) == 0xFFFE).count()).isZero();
        } else {
            assertThat(thrown).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
