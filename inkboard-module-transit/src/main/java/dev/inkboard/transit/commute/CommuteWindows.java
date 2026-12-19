package dev.inkboard.transit.commute;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Pure window arithmetic for commutes. All instants are absolute; windows are interpreted in the given zone
 * (the target's zone, normally Europe/Berlin) as wall times, with the semantics of the playlist windows, see
 * {@link #occurrences(DisplayWindow, LocalDate, LocalDate, ZoneId)} and {@link DisplayWindow}.
 */
public final class CommuteWindows {

    /** How far {@link #nextWindowStart} looks ahead: one week plus the day a window may spill into. */
    private static final int LOOKAHEAD_DAYS = 8;

    private CommuteWindows() {
    }

    /**
     * Occurrences of {@code window} that start on a date in [{@code from}, {@code to}] (inclusive), sorted.
     *
     * <p>Wall-time semantics, the same as the playlist windows: an occurrence is the set of instants whose local
     * date-time lies in [start, end). A boundary in the spring gap therefore takes effect at the first instant
     * after the gap (02:15 on the change day = 03:00 CEST), and in the repeated autumn hour the window is active
     * in both passes (a window 02:30-03:30 gives two intervals: 02:30-03:00 CEST and 02:30-03:30 CET). A window
     * whose wall times do not exist at all (02:30-03:00 on the spring change day) does not occur.
     */
    public static List<WindowOccurrence> occurrences(DisplayWindow window, LocalDate from, LocalDate to,
                                                     ZoneId zone) {
        List<WindowOccurrence> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (!window.days().contains(d.getDayOfWeek())) {
                continue;
            }
            LocalDateTime start = d.atTime(window.start());
            LocalDateTime end = window.endsAtMidnight() ? d.plusDays(1).atStartOfDay()
                    : (window.crossesMidnight() ? d.plusDays(1) : d).atTime(window.end());
            for (Instant[] interval : wallTimeIntervals(start, end, zone)) {
                out.add(new WindowOccurrence(window, interval[0], interval[1]));
            }
        }
        return out;
    }

    /**
     * The instants whose local date-time in {@code zone} lies in [{@code start}, {@code end}), as disjoint,
     * sorted intervals (more than one only if the range contains a repeated hour).
     */
    static List<Instant[]> wallTimeIntervals(LocalDateTime start, LocalDateTime end, ZoneId zone) {
        ZoneRules rules = zone.getRules();
        Instant from = start.minusDays(1).toInstant(ZoneOffset.UTC);
        Instant to = end.plusDays(1).toInstant(ZoneOffset.UTC);
        List<Instant> bounds = new ArrayList<>();
        bounds.add(from);
        ZoneOffsetTransition next = rules.nextTransition(from);
        while (next != null && next.getInstant().isBefore(to)) {
            bounds.add(next.getInstant());
            next = rules.nextTransition(next.getInstant());
        }
        bounds.add(to);
        List<Instant[]> out = new ArrayList<>();
        for (int i = 0; i + 1 < bounds.size(); i++) {
            Instant segmentStart = bounds.get(i);
            Instant segmentEnd = bounds.get(i + 1);
            ZoneOffset offset = rules.getOffset(segmentStart);
            Instant lo = max(segmentStart, start.toInstant(offset));
            Instant hi = min(segmentEnd, end.toInstant(offset));
            if (!lo.isBefore(hi)) {
                continue;
            }
            if (!out.isEmpty() && !out.getLast()[1].isBefore(lo)) {
                out.getLast()[1] = max(out.getLast()[1], hi);
            } else {
                out.add(new Instant[] {lo, hi});
            }
        }
        return out;
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    /** All occurrences of all windows of the commute starting in [{@code from}, {@code to}], sorted by start. */
    public static List<WindowOccurrence> occurrences(Commute commute, LocalDate from, LocalDate to, ZoneId zone) {
        List<WindowOccurrence> out = new ArrayList<>();
        for (DisplayWindow w : commute.windows()) {
            out.addAll(occurrences(w, from, to, zone));
        }
        out.sort(Comparator.comparing(WindowOccurrence::start).thenComparing(WindowOccurrence::end));
        return out;
    }

    /** The window occurrence containing {@code now}, if any (the one ending last if several overlap). */
    public static Optional<WindowOccurrence> activeOccurrence(Commute commute, Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        return occurrences(commute, today.minusDays(1), today, zone).stream()
                .filter(o -> o.contains(now))
                .max(Comparator.comparing(WindowOccurrence::end));
    }

    /** True if {@code now} lies inside one of the commute's display windows. */
    public static boolean isActive(Commute commute, Instant now, ZoneId zone) {
        return activeOccurrence(commute, now, zone).isPresent();
    }

    /**
     * True if departures may be fetched now: inside a window or within the lead time before one.
     * Outside of that, nothing is fetched.
     */
    public static boolean shouldFetch(Commute commute, Instant now, ZoneId zone) {
        Duration lead = commute.leadTime();
        LocalDate today = now.atZone(zone).toLocalDate();
        for (WindowOccurrence o : occurrences(commute, today.minusDays(1), today.plusDays(1), zone)) {
            if (!now.isBefore(o.start().minus(lead)) && now.isBefore(o.end())) {
                return true;
            }
        }
        return false;
    }

    /** Start of the next window occurrence strictly after {@code now}, in {@code zone}; empty if none in 8 days. */
    public static Optional<ZonedDateTime> nextWindowStart(Commute commute, Instant now, ZoneId zone) {
        return nextOccurrence(commute, now, zone).map(o -> o.start().atZone(zone));
    }

    /** Next window occurrence starting strictly after {@code now}. */
    public static Optional<WindowOccurrence> nextOccurrence(Commute commute, Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        return occurrences(commute, today, today.plusDays(LOOKAHEAD_DAYS), zone).stream()
                .filter(o -> o.start().isAfter(now))
                .findFirst();
    }

    /**
     * The next instant after {@code now} at which the fetch state of the commute changes: a lead time begins,
     * a window begins or a window ends. Empty if nothing changes within the look-ahead.
     */
    public static Optional<Instant> nextBoundary(Commute commute, Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        Instant best = null;
        for (WindowOccurrence o : occurrences(commute, today.minusDays(1), today.plusDays(LOOKAHEAD_DAYS), zone)) {
            for (Instant t : List.of(o.start().minus(commute.leadTime()), o.start(), o.end())) {
                if (t.isAfter(now) && (best == null || t.isBefore(best))) {
                    best = t;
                }
            }
        }
        return Optional.ofNullable(best);
    }
}
