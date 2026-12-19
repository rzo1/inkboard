package dev.inkboard.spi.net.http;

import dev.inkboard.spi.net.BlockReason;
import java.io.IOException;

/**
 * An outbound fetch failed before a usable response arrived. {@link #kind()} is stable and meant for mapping to a
 * module's own failure types. Messages contain method and redacted URL only (scheme, host, port), never header
 * values, path or query.
 */
public final class OutboundHttpException extends IOException {

    private static final long serialVersionUID = 1L;

    /** What went wrong. */
    public enum Kind {
        /** The SSRF guard refused the URL or a redirect target ({@link #blockReason()}). */
        BLOCKED,
        /** More redirects than allowed, a redirect without a usable {@code Location}. */
        REDIRECT,
        /** The one deadline of the fetch passed (DNS, connect, headers or body), or the connect timeout. */
        TIMEOUT,
        /** The 2xx body (or its gzip-decoded form) exceeds the size cap of the call. */
        TOO_LARGE,
        /** DNS, connection refused, TLS, reset and other I/O problems. */
        NETWORK,
        /** The request cannot be sent as it is (invalid header name or value); nothing was sent. */
        INVALID_REQUEST,
        /** The response cannot be decoded (invalid gzip body). */
        INVALID_RESPONSE,
        /** The calling thread was interrupted; its interrupt flag is set again. */
        INTERRUPTED,
        /** The client was closed (application stopping); the fetch was aborted or never started. */
        ABORTED
    }

    private final Kind kind;
    private final int status;
    private final transient BlockReason blockReason;

    public OutboundHttpException(Kind kind, String message) {
        this(kind, message, -1, null, null);
    }

    public OutboundHttpException(Kind kind, String message, Throwable cause) {
        this(kind, message, -1, null, cause);
    }

    public OutboundHttpException(Kind kind, String message, int status, BlockReason blockReason, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.status = status;
        this.blockReason = blockReason;
    }

    public Kind kind() {
        return kind;
    }

    /** HTTP status of the response that caused the failure (a redirect), otherwise {@code -1}. */
    public int status() {
        return status;
    }

    /** Why the guard refused the URL ({@link Kind#BLOCKED}), otherwise {@code null}. */
    public BlockReason blockReason() {
        return blockReason;
    }

    static OutboundHttpException timeout(OutboundRequest request) {
        return new OutboundHttpException(Kind.TIMEOUT, request.target() + " did not complete within "
                + request.timeout().toMillis() + " ms (timeout of the whole exchange)");
    }

    static OutboundHttpException aborted(OutboundRequest request) {
        return new OutboundHttpException(Kind.ABORTED, request.target() + " aborted: server stopping");
    }

    static OutboundHttpException interrupted(OutboundRequest request) {
        return new OutboundHttpException(Kind.INTERRUPTED, "Interrupted while fetching " + request.target());
    }
}
