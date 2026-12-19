package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.todo.domain.TodoContent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary, M4/M6 pre-work round 2 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>{@code TextSanitizer.isVisible} counts everything that is not whitespace, control, format, surrogate
 * or unassigned as visible. Titles consisting only of a non-spacing mark (U+0301, variation selector
 * U+FE0F), a blank letter (Hangul filler U+3164, U+115F, Braille blank U+2800) or private-use
 * characters (no glyph in the bundled font, tofu on the Kindle) pass the "at least one visible
 * character" rule, which was introduced precisely against invisible titles and tofu.
 * Bidi overrides/isolates (U+202A–U+202E, U+2066–U+2069) inside the text are kept (only edges are
 * trimmed): Java2D applies the Unicode bidi algorithm for them, so an unterminated RLO renders the rest
 * of the title (and anything the renderer appends in the same {@code drawString}) reversed. Noncharacters
 * (U+FFFE, U+FFFF) are stored as they are.
 *
 * <p>Expected: such titles are rejected (or the offending characters removed) by the sanitizer.
 */
class InvisibleAndSpoofingTitleTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "́",            // combining acute accent alone
            "️",            // variation selector 16 alone
            "️️́", // only marks
            "ㅤ",            // Hangul filler (Lo, renders blank)
            "ᅟ",            // Hangul choseong filler
            "⠀",            // Braille pattern blank
            "",            // private use, tofu
            "󰀀",      // supplementary private use U+F0000
    })
    void invisibleOrGlyphlessTitleIsRejected(String title) {
        Throwable thrown = catchThrowable(() -> TodoContent.of(title));
        assertThat(thrown).as("title %s", codepoints(title)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Milch ‮neufak",        // RLO, unterminated
            "Milch ‭kaufen",        // LRO
            "Milch ⁧kaufen",        // RLI, unterminated isolate
            "Milch￾",               // noncharacter
            "Milch￿ kaufen",        // noncharacter
    })
    void bidiOverridesAndNoncharactersAreNotStored(String title) {
        Throwable thrown = catchThrowable(() -> TodoContent.of(title));
        if (thrown == null) {
            String stored = TodoContent.of(title).title();
            assertThat(stored.codePoints().filter(InvisibleAndSpoofingTitleTest::forbidden).count())
                    .as("forbidden code points kept in %s", codepoints(stored)).isZero();
        } else {
            assertThat(thrown).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static boolean forbidden(int cp) {
        return (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069)
                || (cp & 0xFFFE) == 0xFFFE || (cp >= 0xFDD0 && cp <= 0xFDEF);
    }

    private static String codepoints(String s) {
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(cp -> sb.append(String.format("U+%04X ", cp)));
        return sb.toString().trim();
    }
}
