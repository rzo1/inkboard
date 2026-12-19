package dev.inkboard.core.person;

import java.util.Optional;

/**
 * Rules for the texts of a person (name, short label): one line, trimmed, at least one visible
 * character, length in code points, no control characters, no bidirectional controls (they would
 * reorder the rendered text) and no unpaired surrogates (tofu on the Kindle).
 */
final class PersonText {

    private PersonText() {
    }

    /** The value as stored: stripped. */
    static String clean(String value) {
        return value.strip();
    }

    /** What is wrong with the value (English), or empty if it is valid. */
    static Optional<String> problem(String value, int maxCodePoints) {
        if (value == null || value.isBlank()) {
            return Optional.of("required");
        }
        String stripped = value.strip();
        for (int i = 0; i < stripped.length(); i++) {
            char c = stripped.charAt(i);
            if (Character.isISOControl(c)) {
                return Optional.of("must not contain control characters or line breaks");
            }
            if (Character.isSurrogate(c)) {
                boolean paired = Character.isHighSurrogate(c) && i + 1 < stripped.length()
                        && Character.isLowSurrogate(stripped.charAt(i + 1));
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
        if (stripped.codePoints().noneMatch(cp -> Character.isLetterOrDigit(cp)
                || Character.getType(cp) == Character.OTHER_SYMBOL
                || Character.getType(cp) == Character.OTHER_PUNCTUATION
                || Character.getType(cp) == Character.MATH_SYMBOL)) {
            return Optional.of("must contain a visible character");
        }
        if (stripped.codePointCount(0, stripped.length()) > maxCodePoints) {
            return Optional.of("must have at most " + maxCodePoints + " characters");
        }
        return Optional.empty();
    }
}
