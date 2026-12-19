package dev.inkboard.calendar.testsupport;

import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import dev.inkboard.spi.net.http.OutboundTransport;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Scripted HTTP: answers from a queue (or a function) and records every request. Usable as the module's
 * {@link CalendarHttp} and as the transport under the shared outbound client ({@link CalendarHttps#guarded}), where it
 * sees every redirect hop.
 */
public final class FakeHttp implements CalendarHttp, OutboundTransport {

    private final Deque<Function<CalendarHttpRequest, CalendarHttpResponse>> answers = new ArrayDeque<>();
    public final List<CalendarHttpRequest> requests = new ArrayList<>();

    public FakeHttp respond(int status, Map<String, List<String>> headers, String body) {
        answers.add(request -> new CalendarHttpResponse(status, request.uri(), headers, body));
        return this;
    }

    public FakeHttp respond(int status, String body) {
        return respond(status, Map.of(), body);
    }

    public FakeHttp redirect(int status, String location) {
        return respond(status, Map.of("Location", List.of(location)), "");
    }

    @Override
    public CalendarHttpResponse execute(CalendarHttpRequest request) {
        requests.add(request);
        if (answers.isEmpty()) {
            throw new AssertionError("Unexpected request " + request);
        }
        return answers.poll().apply(request);
    }

    /** One hop as the shared client sends it, recorded as a {@link CalendarHttpRequest}. */
    @Override
    public OutboundResponse exchange(OutboundRequest request, long deadlineNanos) {
        byte[] body = request.body();
        CalendarHttpResponse response = execute(new CalendarHttpRequest(request.method(), request.uri(),
                request.headers(), body == null ? null : new String(body, StandardCharsets.UTF_8)));
        return new OutboundResponse(response.status(), response.uri(), response.headers(),
                response.body().getBytes(StandardCharsets.UTF_8));
    }

    public CalendarHttpRequest last() {
        return requests.getLast();
    }
}
