package dev.inkboard.spi.net.http;

import dev.inkboard.spi.net.OutboundHttp;
import dev.inkboard.spi.net.http.OutboundHttpException.Kind;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.SSLException;

/**
 * {@link OutboundTransport} on the JDK {@link HttpClient}: one exchange, nothing else.
 * <ul>
 *   <li><b>HTTP/1.1 only</b>: no h2c upgrade on plain http, and over HTTP/2 a cancelled body (size cap, dropped
 *       error body) resets the stream and has failed whole exchanges ("Stream N cancelled", e.g. every 304 of
 *       DWD).</li>
 *   <li><b>No redirects</b> of its own ({@link OutboundHttpClient} follows them, guard on every hop) and <b>no
 *       proxy</b>: with a proxy the proxy resolves the name, so neither the guard nor the JVM-wide resolver guard
 *       would see the address that is really contacted.</li>
 *   <li><b>One deadline over the whole exchange including the body</b>: the exchange runs with {@code sendAsync} and
 *       the caller waits at most until the deadline, then cancels it ({@code HttpRequest.timeout} alone only covers
 *       the time until the headers). The JDK's own header timer is set to the same instant and maps to the same
 *       outcome, so a stalled exchange always gives one deterministic error.</li>
 *   <li>Body policy of {@link BoundedBodySubscriber} (2xx capped, other statuses drained or dropped); gzip
 *       ({@code Content-Encoding}) decoded with the same cap (zip bombs).</li>
 *   <li>The neutral {@link OutboundHttp#USER_AGENT} on every request.</li>
 *   <li>{@link #close()} aborts running exchanges ({@code shutdownNow}) instead of waiting for them.</li>
 * </ul>
 */
public final class JdkOutboundTransport implements OutboundTransport {

    /** Default TCP/TLS connect timeout (the deadline of the call bounds it as well). */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    /** Bodies of non-2xx responses are drained and kept up to this size; longer ones are dropped. */
    public static final long ERROR_BODY_BYTES = 16 * 1024;
    /** A non-2xx body that does not finish within this time (or the rest of the deadline) is dropped. */
    public static final Duration ERROR_BODY_TIME = Duration.ofMillis(500);

    /** Headers {@link HttpClient} refuses or that this class sets itself; dropped instead of failing the request. */
    private static final Set<String> RESTRICTED =
            Set.of("connection", "content-length", "expect", "host", "upgrade", "user-agent");

    private final HttpClient client;
    private final Duration connectTimeout;
    private volatile boolean closed;

    public JdkOutboundTransport() {
        this(DEFAULT_CONNECT_TIMEOUT);
    }

    public JdkOutboundTransport(Duration connectTimeout) {
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        if (connectTimeout.isNegative() || connectTimeout.isZero()) {
            throw new IllegalArgumentException("connectTimeout must be positive");
        }
        this.client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .proxy(HttpClient.Builder.NO_PROXY)
                .build();
    }

    @Override
    public OutboundResponse exchange(OutboundRequest request, long deadlineNanos) throws OutboundHttpException {
        if (closed) {
            throw OutboundHttpException.aborted(request);
        }
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw OutboundHttpException.timeout(request);
        }
        HttpRequest jdkRequest = toJdkRequest(request, Duration.ofNanos(remaining));
        Duration drainTime = ERROR_BODY_TIME.toNanos() < remaining ? ERROR_BODY_TIME : Duration.ofNanos(remaining);
        CompletableFuture<HttpResponse<BoundedBodySubscriber.Body>> exchange;
        try {
            exchange = client.sendAsync(jdkRequest, BoundedBodySubscriber.handler(request.maxBodyBytes(), drainTime));
        } catch (RuntimeException e) {
            if (closed) {
                throw OutboundHttpException.aborted(request);
            }
            throw new OutboundHttpException(Kind.NETWORK, request.target() + " could not be started ("
                    + e.getClass().getSimpleName() + ")", e);
        }
        HttpResponse<BoundedBodySubscriber.Body> response;
        try {
            response = exchange.get(Math.max(0, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw OutboundHttpException.timeout(request);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw closed ? OutboundHttpException.aborted(request) : OutboundHttpException.interrupted(request);
        } catch (ExecutionException e) {
            // aborted by close() at shutdown: an expected end, no cause (no stack trace in the log)
            throw closed ? OutboundHttpException.aborted(request) : translate(e.getCause(), request, deadlineNanos);
        }
        BoundedBodySubscriber.Body body = response.body();
        byte[] bytes = body.bytes();
        String encoding = response.headers().firstValue("content-encoding").orElse("").toLowerCase(Locale.ROOT);
        if (encoding.contains("gzip") && bytes.length > 0) {
            bytes = gunzip(bytes, request, response.statusCode());
        }
        return new OutboundResponse(response.statusCode(), request.uri(), response.headers().map(), bytes,
                body.complete());
    }

    /**
     * Builds the JDK request. Invalid header names or values (e.g. a pasted key with a line break) are reported as
     * {@link Kind#INVALID_REQUEST} with the header name only; the JDK's own message would contain the value.
     */
    HttpRequest toJdkRequest(OutboundRequest request, Duration timeout) throws OutboundHttpException {
        HttpRequest.Builder builder;
        try {
            builder = HttpRequest.newBuilder(request.uri());
        } catch (IllegalArgumentException e) {
            throw new OutboundHttpException(Kind.INVALID_REQUEST, "Invalid URL for " + request.target());
        }
        builder.timeout(timeout).setHeader("User-Agent", OutboundHttp.USER_AGENT);
        for (Map.Entry<String, String> header : request.headers().entrySet()) {
            if (RESTRICTED.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                continue;
            }
            try {
                builder.setHeader(header.getKey(), header.getValue());
            } catch (IllegalArgumentException e) {
                throw new OutboundHttpException(Kind.INVALID_REQUEST, "invalid value for request header '"
                        + safeHeaderName(header.getKey()) + "' of " + request.target());
            }
        }
        HttpRequest.BodyPublisher publisher = request.hasBody()
                ? HttpRequest.BodyPublishers.ofByteArray(request.bodyUnsafe())
                : HttpRequest.BodyPublishers.noBody();
        try {
            return builder.method(request.method(), publisher).build();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new OutboundHttpException(Kind.INVALID_REQUEST, "Invalid request " + request.target());
        }
    }

    private static String safeHeaderName(String name) {
        return name != null && name.matches("[A-Za-z0-9-]{1,64}") ? name : "?";
    }

    /** Decodes a gzip body with the cap of its status (2xx: the call's cap, otherwise the error body size). */
    private static byte[] gunzip(byte[] compressed, OutboundRequest request, int status)
            throws OutboundHttpException {
        boolean success = status >= 200 && status < 300;
        long limit = success ? request.maxBodyBytes() : ERROR_BODY_BYTES;
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buffer = new byte[8192];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > limit) {
                    if (!success) {
                        return new byte[0];
                    }
                    throw new OutboundHttpException(Kind.TOO_LARGE, "Response of " + request.target()
                            + " exceeds the limit of " + limit + " bytes after gzip decoding");
                }
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            if (e instanceof OutboundHttpException oe) {
                throw oe;
            }
            if (!success) {
                return new byte[0];
            }
            throw new OutboundHttpException(Kind.INVALID_RESPONSE, "Invalid gzip body from " + request.target());
        }
    }

    /** Maps a transport failure; package-private for tests. */
    OutboundHttpException translate(Throwable failure, OutboundRequest request, long deadlineNanos) {
        String target = request.target();
        // our own size error may arrive wrapped (CompletionException, IOException of the exchange): it wins
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof BoundedBodySubscriber.BodyTooLargeException tooLarge) {
                return new OutboundHttpException(Kind.TOO_LARGE, "Response of " + target + " is larger than "
                        + request.maxBodyBytes() + " bytes" + (tooLarge.declared() >= 0
                                ? " (Content-Length: " + tooLarge.declared() + ")" : "") + "; limit exceeded");
            }
        }
        Throwable c = failure;
        while (c instanceof CompletionException && c.getCause() != null) {
            c = c.getCause();
        }
        if (c instanceof HttpConnectTimeoutException && deadlineNanos - System.nanoTime() > 0) {
            return new OutboundHttpException(Kind.TIMEOUT, "Connect timeout (" + connectTimeout.toMillis()
                    + " ms) for " + target, c);
        }
        if (c instanceof HttpTimeoutException) {
            // the JDK's header timer ends at the same instant as the deadline: whichever fires first, one outcome
            return OutboundHttpException.timeout(request);
        }
        if (c instanceof UnknownHostException) {
            return new OutboundHttpException(Kind.NETWORK, "Unknown host for " + target, c);
        }
        if (c instanceof ConnectException) {
            return new OutboundHttpException(Kind.NETWORK, "Connection for " + target + " failed ("
                    + c.getMessage() + ")", c);
        }
        if (c instanceof SSLException) {
            return new OutboundHttpException(Kind.NETWORK, "TLS error for " + target + " (" + c.getMessage() + ")",
                    c);
        }
        if (c instanceof IOException) {
            // IOException texts describe the connection ("Connection reset"), never headers
            return new OutboundHttpException(Kind.NETWORK, "I/O error for " + target + " ("
                    + c.getClass().getSimpleName() + (c.getMessage() == null ? "" : ": " + c.getMessage()) + ")", c);
        }
        // anything else may carry request data in its message: class name only
        return new OutboundHttpException(Kind.NETWORK, "Request " + target + " failed ("
                + (c == null ? "unknown" : c.getClass().getSimpleName()) + ")", c);
    }

    /** Aborts every exchange still running (their callers fail at once with {@link Kind#ABORTED}); never waits. */
    @Override
    public void close() {
        closed = true;
        client.shutdownNow();
    }
}
