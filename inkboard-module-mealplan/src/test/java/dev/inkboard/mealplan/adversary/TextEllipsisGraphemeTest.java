package dev.inkboard.mealplan.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.mealplan.widget.TextEllipsis;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Adversary, M4/M6 pre-work round 1 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>{@link TextEllipsis#truncate} (TextEllipsis.java:28) cuts by code points. That keeps surrogate
 * pairs intact but splits grapheme clusters: a decomposed "è" ({@code e + U+0300}) loses its accent
 * ("Cre…" instead of "Cr…"/"Crè…"), a ZWJ family emoji becomes "👨 + dangling ZWJ + …", a flag
 * becomes a lone regional indicator. The milestone brief requires: never split a code point or
 * grapheme.
 *
 * <p>Expected: the text before "…" is a prefix of the input that ends on an extended grapheme cluster
 * boundary ({@code \X}).
 */
class TextEllipsisGraphemeTest {

    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Crème brûlée|4",
            "👨‍👩‍👧 Familienessen|3",
            "🇩🇪🇫🇷 Abend|2",
            "Knödel mit Soße und Rotkohl|8",
    })
    void cutsOnlyOnGraphemeBoundaries(String text, int max) {
        String result = TextEllipsis.truncate(text, max);
        assertThat(result).endsWith(TextEllipsis.ELLIPSIS);
        String head = result.substring(0, result.length() - TextEllipsis.ELLIPSIS.length());
        assertThat(text).startsWith(head);

        Set<Integer> boundaries = new HashSet<>();
        boundaries.add(0);
        Matcher m = GRAPHEME.matcher(text);
        while (m.find()) {
            boundaries.add(m.end());
        }
        assertThat(boundaries).as("head %s of %s must end on a grapheme boundary",
                head.codePoints().mapToObj(Integer::toHexString).toList(), text).contains(head.length());
    }
}
