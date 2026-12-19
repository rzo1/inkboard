package dev.inkboard.weather.http;

import java.io.IOException;

/** An HTTP fetch failed: transport error, timeout, size limit or a non-success status code. */
public class FetchException extends IOException {

    private static final long serialVersionUID = 1L;

    /** HTTP status code, or {@code -1} if the failure happened before a status was received. */
    private final int statusCode;

    public FetchException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public FetchException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = -1;
    }

    public int statusCode() {
        return statusCode;
    }
}
