package dev.inkboard.spi.net;

/** A user-supplied URL was refused by {@link UrlGuard}. The message never contains credentials. */
public final class BlockedUrlException extends Exception {

    private static final long serialVersionUID = 1L;

    private final BlockReason reason;

    public BlockedUrlException(BlockReason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public BlockedUrlException(BlockReason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public BlockReason reason() {
        return reason;
    }
}
