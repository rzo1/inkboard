package dev.inkboard.waste.testsupport;

import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import dev.inkboard.waste.http.WasteHttp;
import jakarta.enterprise.context.ApplicationScoped;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/** Answers waste feed requests from a queue of scripted responses (no network). */
@ApplicationScoped
public class ScriptedWasteHttp implements WasteHttp {

    /** One scripted answer. */
    @FunctionalInterface
    public interface Answer {
        OutboundResponse answer(OutboundRequest request) throws OutboundHttpException;
    }

    private final Deque<Answer> answers = new ArrayDeque<>();
    private final List<OutboundRequest> requests = Collections.synchronizedList(new ArrayList<>());

    public List<OutboundRequest> requests() {
        return requests;
    }

    public synchronized ScriptedWasteHttp reset() {
        answers.clear();
        requests.clear();
        return this;
    }

    public synchronized ScriptedWasteHttp then(Answer answer) {
        answers.add(answer);
        return this;
    }

    public ScriptedWasteHttp then(int status, Map<String, List<String>> headers, String body) {
        return then(request -> new OutboundResponse(status, request.uri(), headers,
                body.getBytes(StandardCharsets.UTF_8)));
    }

    public ScriptedWasteHttp ics(String etag, String body) {
        return then(200, etag == null ? Map.of("Content-Type", List.of("text/calendar; charset=utf-8"))
                : Map.of("Content-Type", List.of("text/calendar; charset=utf-8"), "ETag", List.of(etag)), body);
    }

    @Override
    public OutboundResponse execute(OutboundRequest request) throws OutboundHttpException {
        Answer answer;
        synchronized (this) {
            requests.add(request);
            answer = answers.poll();
        }
        if (answer == null) {
            throw new AssertionError("Unexpected request " + request.method() + " " + request.uri());
        }
        return answer.answer(request);
    }
}
