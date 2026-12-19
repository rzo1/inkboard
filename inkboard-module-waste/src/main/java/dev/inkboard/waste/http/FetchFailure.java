package dev.inkboard.waste.http;

/** Stable categories of a failed fetch (stored as the failure code, shown translated in widget and web UI). */
public enum FetchFailure {
    BLOCKED_URL, REDIRECT, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, HTTP_STATUS, TOO_LARGE, TIMEOUT, NETWORK,
    INVALID_RESPONSE, INTERRUPTED;

    /** The category of an HTTP error status. */
    public static FetchFailure forStatus(int status) {
        return switch (status) {
            case 401 -> UNAUTHORIZED;
            case 403 -> FORBIDDEN;
            case 404, 410 -> NOT_FOUND;
            default -> HTTP_STATUS;
        };
    }
}
