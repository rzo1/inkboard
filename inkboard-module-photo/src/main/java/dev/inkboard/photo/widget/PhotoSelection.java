package dev.inkboard.photo.widget;

import dev.inkboard.photo.store.Photo;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which photo a widget shows.
 *
 * <p>Rotation without repeats ("one per day" and "on every refresh"): a <em>round</em> shows every eligible photo
 * once. The rotation remembers (in a {@link RotationMemory}) which photos of the current round were shown and which
 * photo the current step (the day, or the device-fetch counter) shows. On a new step the next photo is the one of
 * the photos not shown yet in this round with the smallest rank, a hash of the seed (target and selection), the round
 * number and the photo id: a fixed pseudo-random order per round and target. So:
 * <ul>
 *   <li>a photo uploaded (or enabled, or newly matching) in the middle of a round simply joins the photos still to
 *       come, and nothing already shown in the round comes back before all were shown;</li>
 *   <li>a photo deleted or disabled in the middle of a round drops out without disturbing the others;</li>
 *   <li>when every photo was shown the next round begins, and never with the photo shown last;</li>
 *   <li>the same step always shows the same photo (previews, several renders a day), unless that photo is gone.</li>
 * </ul>
 * A stateless order derived from the day number cannot do this: when the number of photos changes, every cycle
 * boundary and the permutation change with it, and photos of the current round come back early.
 *
 * <p>Deterministic: the same photos, configuration, seed and sequence of steps give the same photos.
 */
public final class PhotoSelection {

    /** The memory of {@link #pick(List, PhotoWidgetConfig, LocalDate, long, String)}: this JVM only. */
    private static final RotationMemory SHARED = RotationMemory.inMemory();

    private PhotoSelection() {
    }

    /** The photos the widget may show: enabled and matching album, tags and persons. */
    public static List<Photo> eligible(List<Photo> photos, PhotoWidgetConfig config) {
        return photos.stream()
                .filter(Photo::enabled)
                .filter(photo -> config.album().isEmpty() || config.album().equals(photo.album()))
                .filter(photo -> config.tags().isEmpty() || photo.tags().stream().anyMatch(config.tags()::contains))
                .filter(photo -> config.persons().isEmpty()
                        || photo.persons().stream().anyMatch(config.persons()::contains))
                .toList();
    }

    /** {@link #pick(List, PhotoWidgetConfig, LocalDate, long, String, RotationMemory)} with a memory of this JVM. */
    public static Optional<Photo> pick(List<Photo> eligible, PhotoWidgetConfig config, LocalDate today, long counter,
            String seed) {
        return pick(eligible, config, today, counter, seed, SHARED);
    }

    /** A pick that advances and stores the rotation (a device fetch), keyed by mode and seed. */
    public static Optional<Photo> pick(List<Photo> eligible, PhotoWidgetConfig config, LocalDate today, long counter,
            String seed, RotationMemory memory) {
        return pick(eligible, config, today, counter, seed, config.mode().name() + '|' + seed, memory, true);
    }

    /**
     * @param eligible the photos that may be shown ({@link #eligible})
     * @param today    the target's local date ({@link PhotoWidgetConfig.Mode#DAY})
     * @param counter  the device-fetch counter ({@link PhotoWidgetConfig.Mode#REFRESH})
     * @param seed     target id plus the selection key of the configuration: the order of the rounds
     * @param key      where the rotation is remembered (target, widget instance, mode, selection)
     * @param memory   where the round is remembered
     * @param advance  {@code true} only for the device's own fetch: a new step is stored. Otherwise (previews,
     *                 admin renders) nothing is stored: the photo the device shows for the remembered step, or for
     *                 a later step the photo it would show then, computed from the remembered round in memory.
     */
    public static Optional<Photo> pick(List<Photo> eligible, PhotoWidgetConfig config, LocalDate today, long counter,
            String seed, String key, RotationMemory memory, boolean advance) {
        if (config.mode() == PhotoWidgetConfig.Mode.FIXED) {
            return eligible.stream().filter(photo -> photo.id().equals(config.photoId())).findFirst();
        }
        if (eligible.isEmpty()) {
            return Optional.empty();
        }
        long step = config.mode() == PhotoWidgetConfig.Mode.DAY ? today.toEpochDay() : counter;
        Map<String, Photo> byId = new LinkedHashMap<>();
        eligible.forEach(photo -> byId.putIfAbsent(photo.id(), photo));
        RotationMemory.State state = memory.load(key).orElse(null);
        if (state != null && state.step() == step && byId.containsKey(state.current())) {
            return Optional.of(byId.get(state.current()));
        }
        if (!advance) {
            return Optional.of(byId.get(preview(state, byId, step, seed).current()));
        }
        RotationMemory.State next = advance(state, byId, step, seed);
        memory.store(key, next);
        return Optional.of(byId.get(next.current()));
    }

    /** Most steps a preview looks ahead (a year of days); beyond that the order of later rounds is shown. */
    static final int MAX_PREVIEW_STEPS = 366;

    /**
     * What a step shows without changing the stored rotation: for a step after the remembered one, the rotation is
     * advanced in memory once per step in between (as if the device fetched on each of them, at most
     * {@value #MAX_PREVIEW_STEPS}); for an earlier step the remembered photo; without a remembered step the first
     * photo of a fresh rotation.
     *
     * <p>A prediction, assuming the device fetches on every step in between (a Kindle on the normal refresh
     * interval fetches many times a day). If it does not (device offline, page not in the playlist on some days),
     * the device later advances only one step from its stored state and shows an earlier photo of the round than
     * the preview did. Simulating a single advance instead would show the same photo for every later day, which
     * hides the order the editor wants to see. Nothing is stored either way.
     */
    static RotationMemory.State preview(RotationMemory.State state, Map<String, Photo> byId, long step, String seed) {
        if (state != null && step <= state.step() && byId.containsKey(state.current())) {
            return state;
        }
        if (state == null || step <= state.step()) {
            return advance(state, byId, step, seed);
        }
        long steps = Math.min(step - state.step(), MAX_PREVIEW_STEPS);
        RotationMemory.State current = state;
        for (long i = steps - 1; i >= 0; i--) {
            current = advance(current, byId, step - i, seed);
        }
        return current;
    }

    /** The state after choosing the photo of {@code step}. */
    static RotationMemory.State advance(RotationMemory.State state, Map<String, Photo> byId, long step, String seed) {
        long round = state == null ? 0 : state.round();
        String previous = state == null ? null : state.current();
        Set<String> shown = new LinkedHashSet<>();
        if (state != null) {
            // photos deleted, disabled or no longer matching drop out of the round
            state.shown().stream().filter(byId::containsKey).forEach(shown::add);
        }
        List<String> remaining = new ArrayList<>();
        byId.keySet().stream().filter(id -> !shown.contains(id)).forEach(remaining::add);
        if (remaining.isEmpty()) {
            round++;
            shown.clear();
            remaining.addAll(byId.keySet());
            if (remaining.size() > 1) {
                // a new round never begins with the photo shown last
                remaining.remove(previous);
            }
        }
        long base = fnv(seed) ^ mix(round * 0x9E3779B97F4A7C15L);
        String chosen = null;
        long best = 0;
        for (String id : remaining) {
            long rank = mix(base ^ fnv(id));
            if (chosen == null || Long.compareUnsigned(rank, best) < 0
                    || (rank == best && id.compareTo(chosen) < 0)) {
                chosen = id;
                best = rank;
            }
        }
        shown.add(chosen);
        return new RotationMemory.State(step, chosen, round, new ArrayList<>(shown));
    }

    /** FNV-1a over the UTF-8 bytes: a fixed hash (String.hashCode is fixed too, but only 32 bits). */
    static long fnv(String text) {
        long hash = 0xcbf29ce484222325L;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xFF;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    /** SplitMix64 finalizer. */
    static long mix(long value) {
        long z = value;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
