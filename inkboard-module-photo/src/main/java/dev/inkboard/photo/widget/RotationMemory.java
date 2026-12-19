package dev.inkboard.photo.widget;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Where the photo rotation remembers its round: which photos of the current round were shown already, and which
 * photo the current step (day or device fetch) shows. Keyed by mode, target and selection (see
 * {@link PhotoSelection#pick}).
 */
public interface RotationMemory {

    /**
     * The state of one rotation.
     *
     * @param step    the step the current photo belongs to (epoch day or device-fetch counter)
     * @param current id of the photo of that step
     * @param round   number of the round (the order within a round depends on it)
     * @param shown   ids shown in this round so far, in order (includes {@code current})
     */
    record State(long step, String current, long round, List<String> shown) {

        public State {
            Objects.requireNonNull(current, "current");
            shown = List.copyOf(shown);
        }
    }

    Optional<State> load(String key);

    void store(String key, State state);

    /** A memory in this JVM only (tests, gallery, and the fallback when the database cannot be used). */
    static RotationMemory inMemory() {
        return new InMemory();
    }

    /** Bounded: the least recently used rotations are forgotten beyond {@value #MAX_KEYS}. */
    int MAX_KEYS = 1024;

    /** See {@link #inMemory()}. */
    final class InMemory implements RotationMemory {

        private final Map<String, State> states = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, State> eldest) {
                return size() > MAX_KEYS;
            }
        };

        @Override
        public synchronized Optional<State> load(String key) {
            return Optional.ofNullable(states.get(key));
        }

        @Override
        public synchronized void store(String key, State state) {
            states.put(key, state);
        }
    }
}
