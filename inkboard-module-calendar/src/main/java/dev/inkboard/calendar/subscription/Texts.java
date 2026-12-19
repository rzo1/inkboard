package dev.inkboard.calendar.subscription;

import java.util.Optional;

/**
 * Rules for user texts of the calendar module (names, user names): one line, trimmed, at least one
 * visible character, a length in code points, no control characters, no bidirectional controls, no
 * unpaired surrogates.
 */
final class Texts {

    private Texts() {
    }

    /** What is wrong with the value (English), or empty if it is valid. {@code null} counts as missing. */
    static Optional<String> problem(String value, int maxCodePoints) {
        if (value == null || value.isBlank()) {
            return Optional.of("required");
        }
        Optional<String> characters = characterProblem(value.strip());
        if (characters.isPresent()) {
            return characters;
        }
        String stripped = value.strip();
        if (stripped.codePointCount(0, stripped.length()) > maxCodePoints) {
            return Optional.of("must have at most " + maxCodePoints + " characters");
        }
        return Optional.empty();
    }

    /** Control characters, bidirectional controls and unpaired surrogates are refused. */
    static Optional<String> characterProblem(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c)) {
                return Optional.of("must not contain control characters or line breaks");
            }
            if (Character.isSurrogate(c)) {
                boolean paired = Character.isHighSurrogate(c) && i + 1 < value.length()
                        && Character.isLowSurrogate(value.charAt(i + 1));
                if (!paired) {
                    return Optional.of("contains an invalid character");
                }
                i++;
                continue;
            }
            if ((c >= '‪' && c <= '‮') || (c >= '⁦' && c <= '⁩') || c == '‎'
                    || c == '‏' || c == '؜') {
                return Optional.of("must not contain bidirectional control characters");
            }
        }
        return Optional.empty();
    }
}
