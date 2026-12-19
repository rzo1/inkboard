package dev.inkboard.weather.io;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Input stream that fails with {@link LimitExceededException} as soon as more than {@code limit} bytes
 * have been read from it. Used for HTTP bodies and for decompressed zip entries (zip-bomb guard).
 *
 * <p>The stream does not read ahead: the exception is thrown on the first byte beyond the limit, so the
 * caller never holds more than {@code limit} bytes.
 */
public final class LimitedInputStream extends FilterInputStream {

    private final long limit;
    private final String what;
    private long count;

    /**
     * @param in    the wrapped stream
     * @param limit maximum number of bytes that may be read, {@code >= 0}
     * @param what  human readable name of the content for the error message, e.g. "KML entry"
     */
    public LimitedInputStream(InputStream in, long limit, String what) {
        super(Objects.requireNonNull(in, "in"));
        if (limit < 0) {
            throw new IllegalArgumentException("limit must be >= 0: " + limit);
        }
        this.limit = limit;
        this.what = Objects.requireNonNull(what, "what");
    }

    /** Number of bytes read so far. */
    public long count() {
        return count;
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b >= 0) {
            add(1);
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        // read at most one byte more than allowed, so that exceeding the limit is detected without
        // buffering large amounts beyond it
        long remaining = limit - count;
        int max = (int) Math.min(len, Math.max(remaining + 1, 1));
        int n = super.read(b, off, max);
        if (n > 0) {
            add(n);
        }
        return n;
    }

    @Override
    public long skip(long n) throws IOException {
        // route through read() so that skipped bytes are counted as well
        byte[] buffer = new byte[8192];
        long skipped = 0;
        while (skipped < n) {
            int r = read(buffer, 0, (int) Math.min(buffer.length, n - skipped));
            if (r < 0) {
                break;
            }
            skipped += r;
        }
        return skipped;
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public synchronized void mark(int readlimit) {
        // not supported
    }

    @Override
    public synchronized void reset() throws IOException {
        throw new IOException("mark/reset not supported");
    }

    private void add(long n) throws LimitExceededException {
        count += n;
        if (count > limit) {
            throw new LimitExceededException(what + " exceeds the limit of " + limit + " bytes");
        }
    }

    /** Reads the whole stream into memory, failing if it is larger than {@code limit} bytes. */
    public static byte[] readAll(InputStream in, long limit, String what) throws IOException {
        try (LimitedInputStream limited = new LimitedInputStream(in, limit, what)) {
            return limited.readAllBytes();
        }
    }

    /** Thrown when a {@link LimitedInputStream} exceeds its limit. */
    public static final class LimitExceededException extends IOException {
        private static final long serialVersionUID = 1L;

        public LimitExceededException(String message) {
            super(message);
        }
    }
}
