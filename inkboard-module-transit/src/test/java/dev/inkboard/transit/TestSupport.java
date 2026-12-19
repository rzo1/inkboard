package dev.inkboard.transit;

import dev.inkboard.transit.http.HttpRequestData;
import dev.inkboard.transit.http.HttpResponseData;
import dev.inkboard.transit.http.TransitHttpClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Fixtures, a controllable clock and a fake HTTP client (no network in tests). */
public final class TestSupport {

    public static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private TestSupport() {
    }

    public static String fixture(String path) {
        try (InputStream in = TestSupport.class.getResourceAsStream("/fixtures/" + path)) {
            if (in == null) {
                throw new IllegalArgumentException("fixture not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A clock that only moves when told to. */
    public static final class MutableClock extends Clock {
        private volatile Instant now;
        private final ZoneId zone;

        public MutableClock(Instant start) {
            this(start, BERLIN);
        }

        public MutableClock(Instant start, ZoneId zone) {
            this.now = start;
            this.zone = zone;
        }

        public void advance(Duration d) {
            now = now.plus(d);
        }

        public void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Records requests and answers them with a function (default: 200 with a fixed body). */
    public static final class FakeHttp implements TransitHttpClient {
        public final List<HttpRequestData> requests = new ArrayList<>();
        private final Function<HttpRequestData, HttpResponseData> answer;

        public FakeHttp(Function<HttpRequestData, HttpResponseData> answer) {
            this.answer = answer;
        }

        public static FakeHttp ok(String body) {
            return new FakeHttp(r -> new HttpResponseData(200, "application/json", body.getBytes(StandardCharsets.UTF_8)));
        }

        public static FakeHttp status(int status, String body) {
            return new FakeHttp(r -> new HttpResponseData(status, "application/json",
                    body.getBytes(StandardCharsets.UTF_8)));
        }

        @Override
        public synchronized HttpResponseData send(HttpRequestData request) {
            requests.add(request);
            return answer.apply(request);
        }

        public HttpRequestData last() {
            return requests.getLast();
        }
    }
}
