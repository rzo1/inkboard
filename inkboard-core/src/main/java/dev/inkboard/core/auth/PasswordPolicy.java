package dev.inkboard.core.auth;

import java.util.Optional;

/** Rules for a new admin password. */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    /** Upper bound so that a request cannot make the server hash megabytes. */
    public static final int MAX_LENGTH = 200;

    private PasswordPolicy() {
    }

    /**
     * @return an error code ({@code password_too_short}, {@code password_too_long},
     *         {@code password_unchanged}) or empty if the new password is acceptable
     */
    public static Optional<String> problem(String newPassword, String currentPassword) {
        if (newPassword == null || newPassword.codePointCount(0, newPassword.length()) < MIN_LENGTH
                || newPassword.isBlank()) {
            return Optional.of("password_too_short");
        }
        if (newPassword.length() > MAX_LENGTH) {
            return Optional.of("password_too_long");
        }
        if (newPassword.equals(currentPassword)) {
            return Optional.of("password_unchanged");
        }
        return Optional.empty();
    }
}
