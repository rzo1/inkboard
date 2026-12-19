package dev.inkboard.spi.net.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The body policy without sockets: 2xx capped, other statuses drained or dropped, the size error always wins. */
class BoundedBodySubscriberTest {

    private static final class FakeSubscription implements Flow.Subscription {
        long requested;
        boolean cancelled;

        @Override
        public void request(long n) {
            requested += n;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }
    }

    private static BoundedBodySubscriber.Body body(BoundedBodySubscriber s) throws Exception {
        return s.getBody().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    @Test
    void aSuccessBodyIsCollectedUpToTheCap() throws Exception {
        BoundedBodySubscriber s = new BoundedBodySubscriber(200, -1, 10, Duration.ofSeconds(1));
        FakeSubscription sub = new FakeSubscription();
        s.onSubscribe(sub);
        s.onNext(List.of(ByteBuffer.wrap("hello".getBytes()), ByteBuffer.wrap(" you".getBytes())));
        s.onNext(List.of(ByteBuffer.wrap("!".getBytes())));
        s.onComplete();

        assertThat(body(s).bytes()).asString().isEqualTo("hello you!");
        assertThat(body(s).complete()).isTrue();
        assertThat(sub.cancelled).isFalse();
    }

    @Test
    void aSuccessBodyAboveTheCapIsAbortedAsSoonAsItIsExceeded() {
        BoundedBodySubscriber s = new BoundedBodySubscriber(207, -1, 8, Duration.ofSeconds(1));
        FakeSubscription sub = new FakeSubscription();
        s.onSubscribe(sub);
        s.onNext(List.of(ByteBuffer.wrap("12345".getBytes())));
        s.onNext(List.of(ByteBuffer.wrap("6789".getBytes())));
        // a transport error caused by the cancel must not win over the size error
        s.onError(new java.io.IOException("cancelled"));

        assertThat(sub.cancelled).isTrue();
        assertThatThrownBy(() -> body(s)).isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(BoundedBodySubscriber.BodyTooLargeException.class);
    }

    @Test
    void aDeclaredLengthAboveTheCapIsRejectedWithoutReading() {
        BoundedBodySubscriber s = new BoundedBodySubscriber(200, 11, 10, Duration.ofSeconds(1));
        FakeSubscription sub = new FakeSubscription();
        s.onSubscribe(sub);

        assertThat(sub.cancelled).isTrue();
        assertThat(sub.requested).isZero();
        assertThatThrownBy(() -> body(s)).hasCauseInstanceOf(BoundedBodySubscriber.BodyTooLargeException.class)
                .hasMessageContaining("Content-Length: 11");
    }

    @Test
    void aShortErrorBodyIsDrainedWithoutCancellingAndKept() throws Exception {
        // a cancel resets the stream on HTTP/2 and closes the connection on HTTP/1.1: short bodies are read instead
        BoundedBodySubscriber s = new BoundedBodySubscriber(503, 120, 10, Duration.ofSeconds(1));
        FakeSubscription sub = new FakeSubscription();
        s.onSubscribe(sub);
        assertThat(sub.requested).isPositive();
        s.onNext(List.of(ByteBuffer.wrap(new byte[120])));
        s.onComplete();

        assertThat(body(s).bytes()).hasSize(120);
        assertThat(body(s).complete()).isTrue();
        assertThat(sub.cancelled).isFalse();
    }

    @Test
    void aStalledErrorBodyIsDroppedAfterTheDrainTime() throws Exception {
        BoundedBodySubscriber s = new BoundedBodySubscriber(404, -1, 10, Duration.ofMillis(100));
        FakeSubscription sub = new FakeSubscription();
        s.onSubscribe(sub);
        s.onNext(List.of(ByteBuffer.wrap(new byte[3])));

        assertThat(body(s).bytes()).isEmpty();
        assertThat(body(s).complete()).isFalse();
        assertThat(sub.cancelled).isTrue();
    }

    @Test
    void aLongErrorBodyIsDroppedAnnouncedOrNot() throws Exception {
        BoundedBodySubscriber announced = new BoundedBodySubscriber(404, 999_999, 10, Duration.ofSeconds(1));
        FakeSubscription sub = new FakeSubscription();
        announced.onSubscribe(sub);
        // cancelled right after the headers, nothing requested, completed without waiting for the body
        assertThat(sub.cancelled).isTrue();
        assertThat(sub.requested).isZero();
        assertThat(body(announced).complete()).isFalse();

        BoundedBodySubscriber chunked = new BoundedBodySubscriber(500, -1, 10, Duration.ofSeconds(1));
        FakeSubscription sub2 = new FakeSubscription();
        chunked.onSubscribe(sub2);
        chunked.onNext(List.of(ByteBuffer.wrap(new byte[(int) JdkOutboundTransport.ERROR_BODY_BYTES + 1])));
        assertThat(sub2.cancelled).isTrue();
        assertThat(body(chunked).bytes()).isEmpty();
        // a later error of the dropped body changes nothing
        chunked.onError(new java.io.IOException("reset"));
        assertThat(body(chunked).complete()).isFalse();
    }
}
