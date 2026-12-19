package dev.inkboard.photo.widget;

import dev.inkboard.spi.render.RenderContext;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * State of the photo rotation "on every refresh" (same rules as the messages widget): one counter per target and
 * widget (the widget instance id when the core renders a stored layout, else configuration and size), advanced by
 * that target's own device fetches only.
 *
 * <ul>
 *   <li>Only renders with {@link RenderContext#deviceRender()} (the Kindle endpoint) advance a
 *       counter. Previews and admin renders read it (they show what the device shows now) and never
 *       create or evict anything, so they can neither advance nor push out a device's state.</li>
 *   <li>Per target ({@link RenderContext#targetId()}): two Kindles with the same model and layout
 *       rotate independently.</li>
 *   <li>A counter steps at most once per {@link #MIN_INTERVAL}: one fetch renders a page once (and outside a
 *       stored layout, two identical widgets share a key without stepping twice).</li>
 *   <li>In memory: after a restart the rotation begins again at the first photo. Bounded: at most
 *       {@value #MAX_TARGETS} targets and {@value #MAX_KEYS_PER_TARGET} widget keys per target (least
 *       recently fetched out), only device fetches touch the bounds.</li>
 * </ul>
 */
@ApplicationScoped
public class RefreshCounter {

    static final Duration MIN_INTERVAL = Duration.ofSeconds(5);
    static final int MAX_TARGETS = 256;
    static final int MAX_KEYS_PER_TARGET = 64;

    private record State(long counter, Instant advanced) {
    }

    private final Map<String, Map<String, State>> targets = new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Map<String, State>> eldest) {
            return size() > MAX_TARGETS;
        }
    };

    /** The counter for a widget at this render; advances it for a device fetch. */
    public synchronized long next(String widgetKey, RenderContext ctx) {
        String target = ctx.targetId().orElse("");
        if (!ctx.deviceRender()) {
            // read only: no entry is created or reordered
            Map<String, State> states = targets.containsKey(target) ? peek(target) : null;
            State state = states == null ? null : states.get(widgetKey);
            return state == null ? 0 : state.counter();
        }
        Instant now = ctx.clock().instant();
        Map<String, State> states = targets.computeIfAbsent(target, id -> new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, State> eldest) {
                return size() > MAX_KEYS_PER_TARGET;
            }
        });
        State state = states.get(widgetKey);
        if (state == null) {
            state = new State(0, now);
        } else if (!now.isBefore(state.advanced().plus(MIN_INTERVAL))) {
            state = new State(state.counter() + 1, now);
        }
        states.put(widgetKey, state);
        return state.counter();
    }

    /** The target's states without touching the access order of the target map. */
    private Map<String, State> peek(String target) {
        for (Map.Entry<String, Map<String, State>> entry : targets.entrySet()) {
            if (entry.getKey().equals(target)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Number of targets with state (tests). */
    synchronized int targetCount() {
        return targets.size();
    }
}
