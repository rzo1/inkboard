package dev.inkboard.calendar.http;

/**
 * Fetching a calendar failed. {@link #failure()} is stable and meant for the UI ("Test connection")
 * and for the stale-data marker of the widgets. Messages never contain credentials.
 */
public final class CalendarFetchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** What went wrong, coarse enough to show to a user. */
    public enum Failure {
        /** The SSRF guard refused the URL or a redirect target. */
        BLOCKED_URL,
        /** More redirects than allowed, or a redirect without a usable {@code Location}. */
        REDIRECT,
        /** HTTP 401. */
        UNAUTHORIZED,
        /** HTTP 403. */
        FORBIDDEN,
        /** HTTP 404 / 410. */
        NOT_FOUND,
        /** The server does not support the CalDAV REPORT (e.g. 405, 501) or the URL is no calendar collection. */
        NOT_CALDAV,
        /** Any other unexpected status code. */
        HTTP_STATUS,
        /** The response body exceeds the configured limit. */
        TOO_LARGE,
        /** Connect or response timeout. */
        TIMEOUT,
        /** DNS, connection refused, TLS and other I/O problems. */
        NETWORK,
        /** The response is not what was asked for (no iCalendar data, malformed XML, ...). */
        INVALID_RESPONSE,
        /** The calling thread was interrupted. */
        INTERRUPTED
    }

    private final Failure failure;
    private final int status;

    public CalendarFetchException(Failure failure, String message) {
        this(failure, message, -1, null);
    }

    public CalendarFetchException(Failure failure, String message, Throwable cause) {
        this(failure, message, -1, cause);
    }

    public CalendarFetchException(Failure failure, String message, int status, Throwable cause) {
        super(message, cause);
        this.failure = failure;
        this.status = status;
    }

    public Failure failure() {
        return failure;
    }

    /** HTTP status if the failure came from a response, otherwise {@code -1}. */
    public int status() {
        return status;
    }

    /**
     * Maps a non-success status of a fetch of {@code requested} that ended at {@code answered} (after redirects). A
     * 401/403 from another origin than the configured URL is a {@link Failure#REDIRECT}, not wrong credentials: the
     * outbound client never forwards {@code Authorization} to another origin (Fetch standard), so the typical case,
     * mailcow redirecting {@code http://} to {@code https://}, would otherwise read "wrong password" although the
     * password is right. The message names the final origin so the user can enter that URL instead.
     */
    public static CalendarFetchException forStatus(int status, String what, java.net.URI requested,
            java.net.URI answered) {
        if ((status == 401 || status == 403) && requested != null && answered != null
                && !sameOrigin(requested, answered)) {
            String origin = origin(answered);
            return new CalendarFetchException(Failure.REDIRECT, what + " was redirected to " + origin
                    + ", which answered HTTP " + status + "; credentials are never sent to another address than the "
                    + "configured one. Enter the address on " + origin + " as the URL.", status, null);
        }
        return forStatus(status, what);
    }

    /** {@code scheme://host[:port]} of a URL (no path, query or user info). */
    static String origin(java.net.URI uri) {
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() >= 0 ? ":" + uri.getPort() : "");
    }

    static boolean sameOrigin(java.net.URI a, java.net.URI b) {
        return String.valueOf(a.getScheme()).equalsIgnoreCase(String.valueOf(b.getScheme()))
                && String.valueOf(a.getHost()).equalsIgnoreCase(String.valueOf(b.getHost()))
                && port(a) == port(b);
    }

    private static int port(java.net.URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /** Maps a non-success status to a failure. */
    public static CalendarFetchException forStatus(int status, String what) {
        Failure failure = switch (status) {
            case 401 -> Failure.UNAUTHORIZED;
            case 403 -> Failure.FORBIDDEN;
            case 404, 410 -> Failure.NOT_FOUND;
            default -> Failure.HTTP_STATUS;
        };
        return new CalendarFetchException(failure, what + " failed with HTTP status " + status, status, null);
    }
}
