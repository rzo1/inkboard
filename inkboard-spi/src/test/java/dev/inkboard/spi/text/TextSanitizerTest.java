package dev.inkboard.spi.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TextSanitizerTest {

    @Test
    void singleLineCollapsesWhitespaceIncludingLineBreaksAndTrimsFormatCharacters() {
        assertThat(TextSanitizer.singleLine("﻿​  Nudeln\r\n\tmit Soße ⁠", "t", 50))
                .isEqualTo("Nudeln mit Soße");
    }

    @Test
    void formatCharactersInsideTheTextStaySoEmojiSequencesSurvive() {
        String family = "👨‍👩‍👧";
        assertThat(TextSanitizer.singleLine(family + " Essen", "t", 50)).isEqualTo(family + " Essen");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "​", "­", "﻿ ⁠"})
    void invisibleSingleLineIsRejected(String text) {
        assertThatThrownBy(() -> TextSanitizer.singleLine(text, "t", 50)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\u0000", "a\u001B[31m", "a\u007F", "a\u0085b", "\uDC00a", "a\uD83D"})
    void controlsAndUnpairedSurrogatesAreRejected(String text) {
        assertThatThrownBy(() -> TextSanitizer.singleLine(text, "t", 50)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TextSanitizer.multiLineOptional(text, "n", 50)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"́", "️", "⃝", "ㅤ", "ᅟᅠ", "⠀", "ﾠ", "　",
            "󠄀", "͸"})
    void marksSelectorsBlankLettersAndUnassignedAloneAreNotVisible(String text) {
        assertThatThrownBy(() -> TextSanitizer.singleLine(text, "t", 50)).isInstanceOf(IllegalArgumentException.class);
        assertThat(TextSanitizer.multiLineOptional(text, "n", 50)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a‮b", "a‪b", "a⁦b", "a⁩", "a‎b", "‏a", "a؜b",
            "a", "a󰀀", "a﷐", "a￾", "a￿", "a🿾"})
    void bidiControlsNoncharactersAndPrivateUseAreRejectedAnywhere(String text) {
        assertThatThrownBy(() -> TextSanitizer.singleLine(text, "t", 50)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TextSanitizer.multiLineOptional(text, "n", 50)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ordinaryTextWithMarksSelectorsAndEmojiSequencesIsKept() {
        assertThat(TextSanitizer.singleLine("❤️ Pizza", "t", 50)).isEqualTo("❤️ Pizza");
        assertThat(TextSanitizer.singleLine("Crème brûlée", "t", 50)).isEqualTo("Crème brûlée");
        assertThat(TextSanitizer.singleLine("🇩🇪 Abend", "t", 50)).isEqualTo("🇩🇪 Abend");
        assertThat(TextSanitizer.singleLine("مرحبا Salat", "t", 50)).isEqualTo("مرحبا Salat");
    }

    @Test
    void multiLineKeepsLineFeedsAndTabsAndNormalizesCarriageReturns() {
        assertThat(TextSanitizer.multiLineOptional(" Zeile 1\r\n\tZeile 2\rZeile 3 \n", "n", 50))
                .isEqualTo("Zeile 1\n\tZeile 2\nZeile 3");
        assertThat(TextSanitizer.multiLineOptional("​\n ", "n", 50)).isNull();
        assertThat(TextSanitizer.multiLineOptional(null, "n", 50)).isNull();
    }

    @Test
    void lengthIsCountedInCodePointsAfterNormalization() {
        assertThat(TextSanitizer.singleLine("  " + "🍕".repeat(5) + "  ", "t", 5)).hasSize(10);
        assertThatThrownBy(() -> TextSanitizer.singleLine("x".repeat(6), "t", 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TextSanitizer.multiLineOptional("x".repeat(6), "n", 5)).isInstanceOf(IllegalArgumentException.class);
    }
}
