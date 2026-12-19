package dev.inkboard.waste.http;

import java.util.Objects;

/**
 * A waste calendar could not be fetched. The message contains method and redacted URL at most (scheme, host, port;
 * a feed URL may carry a private token in its path), never credentials.
 */
public final class WasteFetchException extends Exception {

    private static final long serialVersionUID = 1L;

    private final FetchFailure failure;
    private final int status;

    public WasteFetchException(FetchFailure failure, String message, int status) {
        super(message);
        this.failure = Objects.requireNonNull(failure, "failure");
        this.status = status;
    }

    public FetchFailure failure() {
        return failure;
    }

    /** HTTP status of the failing response, or {@code -1}. */
    public int status() {
        return status;
    }
}
