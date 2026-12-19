package dev.inkboard.weather.warnings;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Deduplicates the warnings of one location (pure logic):
 * <ol>
 *   <li>the same CAP identifier more than once (a point on the border of two municipalities hits both warn cells)
 *       is kept once;</li>
 *   <li>warnings of the same event, kind and level whose periods overlap or touch (DWD splits or extends a warning
 *       with a new message, e.g. frost 18-01 h and 00-09 h) become one warning from the earliest onset to the
 *       latest end (open end wins), with the texts of the most recently sent one.</li>
 * </ol>
 * The result is ordered by {@link #ORDER}.
 */
public final class WarningMerger {

    /**
     * Display order: {@linkplain Warning#rank() rank} descending (a Vorabinformation ranks as level 3), then onset,
     * then event and id (deterministic).
     */
    public static final Comparator<Warning> ORDER = Comparator.comparingInt(Warning::rank).reversed()
            .thenComparing(Warning::onset)
            .thenComparing(Warning::event)
            .thenComparing(Warning::id);

    private WarningMerger() {
    }

    public static List<Warning> merge(List<Warning> warnings) {
        Map<String, Warning> byId = new LinkedHashMap<>();
        for (Warning warning : warnings) {
            byId.putIfAbsent(warning.id(), warning);
        }
        List<Warning> sorted = new ArrayList<>(byId.values());
        sorted.sort(Comparator.comparing(WarningMerger::mergeKey).thenComparing(Warning::onset)
                .thenComparing(Warning::id));
        List<Warning> merged = new ArrayList<>();
        Warning current = null;
        for (Warning next : sorted) {
            if (current != null && mergeKey(current).equals(mergeKey(next)) && overlapsOrTouches(current, next)) {
                current = combine(current, next);
            } else {
                if (current != null) {
                    merged.add(current);
                }
                current = next;
            }
        }
        if (current != null) {
            merged.add(current);
        }
        merged.sort(ORDER);
        return List.copyOf(merged);
    }

    /**
     * Same hazard: kind, level and event; for a preliminary information also the announced hazard, because DWD
     * gives all of them the generic event "VORABINFORMATION UNWETTER" and names the hazard only in the headline
     * (two Vorabinformationen for gusts and rain at the same time are two warnings).
     */
    private static String mergeKey(Warning warning) {
        String key = warning.kind() + "|" + warning.level() + "|" + warning.event().toUpperCase(Locale.GERMAN);
        if (warning.kind() == WarningKind.PRELIMINARY) {
            key += "|" + WarningTexts.hazardKey(warning);
        }
        return key;
    }

    /** {@code next} starts no later than {@code current} ends (sorted by onset, so it does not start before). */
    private static boolean overlapsOrTouches(Warning current, Warning next) {
        return current.expires() == null || !next.onset().isAfter(current.expires());
    }

    private static Warning combine(Warning a, Warning b) {
        Instant onset = a.onset().isBefore(b.onset()) ? a.onset() : b.onset();
        Instant expires = a.expires() == null || b.expires() == null ? null
                : a.expires().isAfter(b.expires()) ? a.expires() : b.expires();
        Warning newest = b.sent().isAfter(a.sent()) ? b : a;
        return newest.withPeriod(onset, expires);
    }
}
