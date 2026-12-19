package dev.inkboard.mealplan.widget;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TextEllipsisTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Pizza|5|Pizza",
            "Pizza|10|Pizza",
            "Pizzabrötchen|6|Pizza…",
            "Nudeln, Salat|8|Nudeln…",
            "Brot mit Käse|6|Brot…",
            "Spätzle|1|…",
            "Spätzle|0|Spätzle",
    })
    void truncatesToCharactersWithEllipsis(String in, int max, String expected) {
        assertThat(TextEllipsis.truncate(in, max)).isEqualTo(expected);
    }

    @Test
    void neverSplitsSurrogatePairs() {
        String text = "Pizza 🍕🍕🍕 Abend";
        String cut = TextEllipsis.truncate(text, 8);
        assertThat(cut).isEqualTo("Pizza 🍕…");
        assertThat(cut.codePoints().noneMatch(cp -> cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE))
                .isTrue();
    }

    @Test
    void countsUserPerceivedCharactersNotCodePoints() {
        String decomposed = "Cre\u0300me bru\u0302le\u0301e";
        assertThat(TextEllipsis.truncate(decomposed, 4)).isEqualTo("Cre\u0300…");
        assertThat(TextEllipsis.truncate(decomposed, 12)).isEqualTo(decomposed);
        String family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67";
        assertThat(TextEllipsis.truncate(family + " Familienessen", 3)).isEqualTo(family + "…");
        assertThat(TextEllipsis.truncate("\uD83C\uDDE9\uD83C\uDDEA\uD83C\uDDEB\uD83C\uDDF7 Abend", 2))
                .isEqualTo("\uD83C\uDDE9\uD83C\uDDEA…");
    }

    @Test
    void nullStaysNull() {
        assertThat(TextEllipsis.truncate(null, 5)).isNull();
    }
}
