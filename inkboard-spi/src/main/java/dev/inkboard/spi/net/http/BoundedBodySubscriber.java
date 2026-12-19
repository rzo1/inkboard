package dev.inkboard.spi.net.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/**
 * Collects a response body with the body policy of {@link JdkOutboundTransport}:
 * <ul>
 *   <li><b>2xx:</b> collected up to the size cap of the call. A declared {@code Content-Length} above the cap fails
 *       at once without reading; otherwise the bytes are counted as they arrive and the subscription is cancelled
 *       as soon as the cap is exceeded ({@link BodyTooLargeException}).</li>
 *   <li><b>Any other status</b> (3xx, 304, 4xx, 5xx): the status is what counts. A short body (up to
 *       {@link JdkOutboundTransport#ERROR_BODY_BYTES}) is drained, so the keep-alive connection stays reusable, and
 *       kept for diagnostics (e.g. a provider's JSON error text). A body that is announced or turns out longer, or
 *       that does not finish within the drain time, is dropped (empty, {@code complete=false}); on HTTP/1.1 that
 *       closes this one connection only. So the status is reported at once even if the error body stalls.</li>
 * </ul>
 * The result is always completed <em>before</em> the subscription is cancelled: cancelling may call
 * {@link #onError} synchronously with a transport error, which must not win over the size error.
 */
final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<BoundedBodySubscriber.Body> {

    /** A collected body; {@code complete=false} if a non-2xx body was dropped. */
    record Body(byte[] bytes, boolean complete) {
    }

    /** The 2xx body exceeds the cap (failure of the body future). */
    static final class BodyTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        private final long declared;

        BodyTooLargeException(long limit, long declared) {
            super("Response body exceeds the limit of " + limit + " bytes"
                    + (declared >= 0 ? " (Content-Length: " + declared + ")" : ""));
            this.declared = declared;
        }

        long declared() {
            return declared;
        }
    }

    private static final Body DROPPED = new Body(new byte[0], false);

    private final CompletableFuture<Body> result = new CompletableFuture<>();
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private final boolean collect;
    private final long limit;
    private final long declared;
    private final Duration drainTime;
    private Flow.Subscription subscription;

    /**
     * @param status    status code of the response
     * @param declared  declared {@code Content-Length}, or {@code -1}
     * @param maxBytes  cap of a 2xx body
     * @param drainTime how long a non-2xx body may take before it is dropped
     */
    BoundedBodySubscriber(int status, long declared, long maxBytes, Duration drainTime) {
        this.collect = status >= 200 && status < 300;
        this.limit = collect ? maxBytes : JdkOutboundTransport.ERROR_BODY_BYTES;
        this.declared = declared;
        this.drainTime = drainTime;
    }

    /** Body handler for one exchange. */
    static HttpResponse.BodyHandler<Body> handler(long maxBytes, Duration drainTime) {
        return info -> {
            OptionalLong length = info.headers().firstValueAsLong("content-length");
            return new BoundedBodySubscriber(info.statusCode(), length.orElse(-1L), maxBytes, drainTime);
        };
    }

    @Override
    public CompletionStage<Body> getBody() {
        return result;
    }

    @Override
    public void onSubscribe(Flow.Subscription s) {
        subscription = s;
        if (declared > limit) {
            if (collect) {
                result.completeExceptionally(new BodyTooLargeException(limit, declared));
            } else {
                result.complete(DROPPED); // announced as too long to drain: drop it right away
            }
            s.cancel();
            return;
        }
        if (!collect) {
            long millis = Math.max(1, drainTime.toMillis());
            CompletableFuture.delayedExecutor(millis, TimeUnit.MILLISECONDS).execute(() -> {
                if (result.complete(DROPPED)) {
                    s.cancel(); // still running after the drain time: drop it
                }
            });
        }
        s.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(List<ByteBuffer> items) {
        if (result.isDone()) {
            return;
        }
        for (ByteBuffer item : items) {
            int remaining = item.remaining();
            if ((long) buffer.size() + remaining > limit) {
                if (collect) {
                    result.completeExceptionally(new BodyTooLargeException(limit, -1));
                } else {
                    result.complete(DROPPED);
                }
                subscription.cancel();
                return;
            }
            byte[] chunk = new byte[remaining];
            item.get(chunk);
            buffer.write(chunk, 0, chunk.length);
        }
    }

    @Override
    public void onError(Throwable throwable) {
        if (collect) {
            result.completeExceptionally(throwable);
        } else {
            result.complete(DROPPED); // the body of a non-2xx status does not matter
        }
    }

    @Override
    public void onComplete() {
        result.complete(new Body(buffer.toByteArray(), true));
    }
}
