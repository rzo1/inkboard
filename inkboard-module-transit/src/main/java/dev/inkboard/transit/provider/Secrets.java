package dev.inkboard.transit.provider;

import java.util.Optional;

/**
 * Checks for credentials that are sent as HTTP header values. Messages name the field, never the value.
 *
 * <p>Provider configs accept any stored value (a config is built from the database at startup; one bad row must
 * not break the whole provider registry). The providers call {@link #problem} before every request and fail with
 * {@code NOT_CONFIGURED} instead of sending, and the M5 REST layer validates user input with
 * {@link #requireValidHeaderValue} so a bad value is rejected when it is entered.
 */
public final class Secrets {

    private Secrets() {
    }

    /** A problem description (without the value) if the value cannot be sent as a header value, else empty. */
    public static Optional<String> problem(String field, String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                return Optional.of(field + " contains control characters (line breaks or tabs); please enter it again");
            }
            if (c > 0x7E) {
                return Optional.of(field + " contains non-ASCII characters; please enter it again");
            }
        }
        return Optional.empty();
    }

    /** For input validation: throws {@link IllegalArgumentException} with a message that does not contain the value. */
    public static void requireValidHeaderValue(String field, String value) {
        problem(field, value).ifPresent(p -> {
            throw new IllegalArgumentException(p);
        });
    }
}
