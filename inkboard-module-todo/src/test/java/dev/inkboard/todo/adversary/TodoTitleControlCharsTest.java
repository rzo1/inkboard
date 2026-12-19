package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.todo.domain.TodoContent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary, M4/M6 pre-work round 1 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>{@code TodoContent.normalizeTitle} only collapses {@code \s} and {@code \p{Z}}. Invisible format
 * characters (U+200B, U+2060, U+FEFF) pass the "must not be empty" check, so a title that renders as
 * nothing is accepted; C0 controls (U+0000, U+0007), DEL and an unpaired surrogate are stored as is and
 * end up in JSON, the database and Java2D (tofu boxes on the Kindle).
 *
 * <p>Expected: a title must contain at least one visible character, and control characters
 * ({@code \p{Cc}} other than whitespace) and unpaired surrogates are rejected or removed.
 */
class TodoTitleControlCharsTest {

    @ParameterizedTest
    @ValueSource(strings = {"​", "⁠﻿", "​ ​"})
    void invisibleOnlyTitleIsRejected(String title) {
        assertThat(catchThrowable(() -> TodoContent.of(title))).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Milch\u0000", "Mil\u0007ch", "Milch\u007F", "Milch\uD800"})
    void controlCharactersAndLoneSurrogatesDoNotSurvive(String title) {
        Throwable t = catchThrowable(() -> TodoContent.of(title));
        if (t == null) {
            String stored = TodoContent.of(title).title();
            assertThat(stored.codePoints().noneMatch(cp -> Character.getType(cp) == Character.CONTROL
                    || Character.getType(cp) == Character.SURROGATE))
                    .as("stored title %s", stored.codePoints().mapToObj(Integer::toHexString).toList())
                    .isTrue();
        } else {
            assertThat(t).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
