package dev.inkboard.waste.ical;

import dev.inkboard.waste.ical.IcsReader.Problems;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongSupplier;
import net.fortuna.ical4j.model.Recur;

/**
 * Turns the VEVENTs of a waste calendar into pickups (day + summary) inside a window of days.
 *
 * <p>Covers single events, all-day and timed (with TZID, in UTC or floating; the day is taken in the module's time
 * zone, see {@link IcsTime}), RRULE (the {@linkplain RecurrenceRule supported subset}, expanded by ical4j's
 * {@link Recur} in the series' own wall time, so DST changes do not move a pickup to another day), RDATE, EXDATE,
 * moved or cancelled single occurrences (RECURRENCE-ID overrides), and STATUS:CANCELLED. A pickup is one day: a
 * multi-day event counts on its first day. EXDATE and RECURRENCE-ID are matched by the day of the occurrence (a
 * supported rule produces at most one occurrence per day).
 *
 * <p>Never throws for content problems: a broken DTSTART, an unsupported rule or an unknown time zone become
 * problems and only the affected series is skipped (or, for a zone, read in the module zone). Bounded: at most
 * {@value #MAX_OCCURRENCES_PER_SERIES} pickups per series and {@value #MAX_PICKUPS} per feed; values per EXDATE /
 * RDATE property {@value #MAX_DATE_VALUES}; a repetition starting more than {@value #MAX_SERIES_AGE_YEARS} years
 * before the window is not expanded.
 *
 * <p>CPU bound of the parse gate: the cost of a repetition is the number of candidate days ical4j generates between
 * its start and the window's end, not its age, so a feed of many rules with many BYDAY values per period is
 * expensive even when every series is current. Repetitions are therefore expanded within a per-feed time budget of
 * {@link #EXPANSION_BUDGET}; once it is used up, the remaining repetitions keep only their explicit dates (DTSTART,
 * RDATE, moved occurrences) and one problem is reported. A real municipal feed (tens of series) needs a few
 * milliseconds; one series alone is bounded by the age guard and the supported rule subset (well under a second).
 */
public final class PickupExpander {

    public static final int MAX_SUMMARY_LENGTH = 200;
    static final int MAX_OCCURRENCES_PER_SERIES = 1_000;
    static final int MAX_PICKUPS = 5_000;
    static final int MAX_DATE_VALUES = 1_000;
    /**
     * A repetition whose DTSTART lies more than this many years before the window is not expanded: ical4j walks every
     * period from the start, so a rule seeded in year 1 with many BYDAY/BYSETPOS values costs seconds of CPU per
     * event inside the parse gate. Municipal waste calendars start in the current or previous year.
     */
    static final int MAX_SERIES_AGE_YEARS = 30;

    /** Time a feed's repetitions may take to expand in total (checked before each series). */
    static final Duration EXPANSION_BUDGET = Duration.ofSeconds(1);

    private static final DateTimeFormatter BASIC_DATE = DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT);

    private PickupExpander() {
    }

    /**
     * Reads and expands a document.
     *
     * @throws IcsParseException if the text is no iCalendar document at all
     */
    public static ParsedFeed parse(String text, LocalDate from, LocalDate to, ZoneId zone) throws IcsParseException {
        IcsReader.Result read = IcsReader.read(text);
        return expand(read.events(), read.problems(), from, to, zone);
    }

    /**
     * @param from first day of the window (inclusive)
     * @param to   last day of the window (inclusive)
     * @param zone the module's time zone: the day of timed events
     */
    public static ParsedFeed expand(List<RawEvent> events, List<String> readProblems, LocalDate from, LocalDate to,
            ZoneId zone) {
        return expand(events, readProblems, from, to, zone, System::nanoTime, EXPANSION_BUDGET);
    }

    /** As {@link #expand(List, List, LocalDate, LocalDate, ZoneId)} with an own clock and budget (tests). */
    static ParsedFeed expand(List<RawEvent> events, List<String> readProblems, LocalDate from, LocalDate to,
            ZoneId zone, LongSupplier nanoClock, Duration budget) {
        Problems problems = new Problems();
        readProblems.forEach(problems::add);
        Map<String, List<RawEvent>> overrides = new HashMap<>();
        List<RawEvent> masters = new ArrayList<>();
        for (RawEvent event : events) {
            if (event.first("RECURRENCE-ID") != null && !event.uid().isEmpty()) {
                overrides.computeIfAbsent(event.uid(), uid -> new ArrayList<>()).add(event);
            } else {
                masters.add(event);
            }
        }
        Set<String> masterUids = new HashSet<>();
        for (RawEvent master : masters) {
            if (!master.uid().isEmpty()) {
                masterUids.add(master.uid());
            }
        }
        Set<Pickup> pickups = new LinkedHashSet<>();
        Window window = new Window(from, to, zone);
        Budget expansion = new Budget(nanoClock, nanoClock.getAsLong() + budget.toNanos());
        for (RawEvent master : masters) {
            if (pickups.size() >= MAX_PICKUPS) {
                break;
            }
            try {
                series(master, master.uid().isEmpty() ? List.of() : overrides.getOrDefault(master.uid(), List.of()),
                        window, pickups, problems, expansion);
            } catch (RuntimeException e) {
                // a defect of one event (also inside ical4j) must not cost the others
                problems.add("Skipped an event at line " + master.line() + " (" + e.getClass().getSimpleName() + ")");
            }
        }
        // overrides whose series is not in the feed: plain events
        for (Map.Entry<String, List<RawEvent>> entry : overrides.entrySet()) {
            if (masterUids.contains(entry.getKey())) {
                continue;
            }
            for (RawEvent orphan : entry.getValue()) {
                if (!cancelled(orphan)) {
                    single(orphan, window, pickups, problems);
                }
            }
        }
        if (pickups.size() >= MAX_PICKUPS) {
            problems.add("More than " + MAX_PICKUPS + " pickups in the window; the rest is ignored");
        }
        List<Pickup> sorted = new ArrayList<>(pickups);
        sorted.sort((a, b) -> a.date().equals(b.date()) ? a.summary().compareTo(b.summary())
                : a.date().compareTo(b.date()));
        return new ParsedFeed(sorted.size() > MAX_PICKUPS ? sorted.subList(0, MAX_PICKUPS) : sorted, events.size(),
                problems.list, from, to);
    }

    /** The expansion time budget of one feed; reports its exhaustion once. */
    private static final class Budget {

        private final LongSupplier clock;
        private final long deadline;
        private boolean exhausted;

        Budget(LongSupplier clock, long deadline) {
            this.clock = clock;
            this.deadline = deadline;
        }

        /** Whether another repetition may be expanded; the first refusal adds a problem. */
        boolean allows(Problems problems, int line) {
            if (!exhausted && clock.getAsLong() - deadline >= 0) {
                exhausted = true;
                problems.add("Expanding the repetitions took too long; from the event at line " + line
                        + " on only their explicit dates are used");
            }
            return !exhausted;
        }
    }

    private record Window(LocalDate from, LocalDate to, ZoneId zone) {

        boolean contains(LocalDate date) {
            return !date.isBefore(from) && !date.isAfter(to);
        }
    }

    private static void series(RawEvent master, List<RawEvent> ownOverrides, Window window, Set<Pickup> pickups,
            Problems problems, Budget expansion) {
        if (cancelled(master)) {
            return;
        }
        IcsTime start = start(master, window.zone(), problems);
        if (start == null) {
            return;
        }
        String summary = summary(master);
        TreeSet<LocalDate> dates = new TreeSet<>();
        RawProperty rrule = master.first("RRULE");
        dates.add(start.pickupDate(window.zone()));
        if (rrule != null && start.pickupDate(window.zone()).isBefore(window.from().minusYears(MAX_SERIES_AGE_YEARS))) {
            problems.add("Repetition of the event at line " + master.line() + " ignored: it starts more than "
                    + MAX_SERIES_AGE_YEARS + " years ago");
        } else if (rrule != null && expansion.allows(problems, master.line())) {
            try {
                RecurrenceRule rule = RecurrenceRule.parse(rrule.value());
                dates.addAll(occurrences(start, rule, window, problems, master.line()));
            } catch (RecurrenceRule.Unsupported e) {
                problems.add("Repetition of the event at line " + master.line() + " ignored: " + e.getMessage());
            }
        }
        for (RawProperty rdate : master.all("RDATE")) {
            for (IcsTime value : values(rdate, window.zone(), problems)) {
                dates.add(value.pickupDate(window.zone()));
            }
        }
        for (RawProperty exdate : master.all("EXDATE")) {
            for (IcsTime value : values(exdate, window.zone(), problems)) {
                dates.remove(value.pickupDate(window.zone()));
            }
        }
        List<Pickup> moved = new ArrayList<>();
        for (RawEvent override : ownOverrides) {
            for (IcsTime original : values(override.first("RECURRENCE-ID"), window.zone(), problems)) {
                dates.remove(original.pickupDate(window.zone()));
            }
            if (!cancelled(override)) {
                IcsTime moveTo = start(override, window.zone(), problems);
                if (moveTo != null) {
                    String text = override.first("SUMMARY") != null ? summary(override) : summary;
                    moved.add(new Pickup(moveTo.pickupDate(window.zone()), text));
                }
            }
        }
        for (LocalDate date : dates) {
            if (window.contains(date) && pickups.size() < MAX_PICKUPS) {
                pickups.add(new Pickup(date, summary));
            }
        }
        for (Pickup pickup : moved) {
            if (window.contains(pickup.date()) && pickups.size() < MAX_PICKUPS) {
                pickups.add(pickup);
            }
        }
    }

    private static void single(RawEvent event, Window window, Set<Pickup> pickups, Problems problems) {
        IcsTime start = start(event, window.zone(), problems);
        if (start != null) {
            LocalDate date = start.pickupDate(window.zone());
            if (window.contains(date) && pickups.size() < MAX_PICKUPS) {
                pickups.add(new Pickup(date, summary(event)));
            }
        }
    }

    /** The occurrence days of a rule around the window, computed by ical4j in the start's own representation. */
    private static List<LocalDate> occurrences(IcsTime start, RecurrenceRule rule, Window window, Problems problems,
            int line) {
        List<LocalDate> result = new ArrayList<>();
        // one extra day on each side: a timed occurrence can fall on another day in the module zone
        LocalDate first = window.from().minusDays(1);
        LocalDate last = window.to().plusDays(1);
        List<? extends Temporal> dates;
        if (start.kind() == IcsTime.Kind.DATE) {
            LocalDate end = last;
            if (rule.until() != null) {
                LocalDate until = untilDate(rule.until(), window.zone());
                end = until.isBefore(end) ? until : end;
            }
            if (end.isBefore(first)) {
                return result;
            }
            Recur<LocalDate> recur = new Recur<>(rule.ical4jRule());
            dates = recur.getDates(start.date(), first, end, MAX_OCCURRENCES_PER_SERIES + 1);
        } else {
            LocalDateTime end = last.atTime(LocalTime.MAX);
            if (rule.until() != null) {
                LocalDateTime until = untilWall(rule.until(), start, window.zone());
                end = until.isBefore(end) ? until : end;
            }
            LocalDateTime begin = first.atStartOfDay();
            if (end.isBefore(begin)) {
                return result;
            }
            Recur<LocalDateTime> recur = new Recur<>(rule.ical4jRule());
            dates = recur.getDates(start.wall(), begin, end, MAX_OCCURRENCES_PER_SERIES + 1);
        }
        if (dates.size() > MAX_OCCURRENCES_PER_SERIES) {
            problems.add("The repetition of the event at line " + line + " has more than "
                    + MAX_OCCURRENCES_PER_SERIES + " dates in the window; the rest is ignored");
        }
        for (Temporal date : dates.subList(0, Math.min(dates.size(), MAX_OCCURRENCES_PER_SERIES))) {
            result.add(date instanceof LocalDate day ? day
                    : start.pickupDate((LocalDateTime) date, window.zone()));
        }
        return result;
    }

    /** UNTIL of a DATE series: its day (a DATE-TIME in UTC is taken in the module zone). */
    static LocalDate untilDate(String until, ZoneId zone) {
        LocalDate day = LocalDate.parse(until.substring(0, 8), BASIC_DATE);
        if (until.length() == 16 && Character.toUpperCase(until.charAt(15)) == 'Z') {
            return day.atTime(LocalTime.parse(until.substring(9, 15), DateTimeFormatter.ofPattern("HHmmss")))
                    .atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate();
        }
        return day;
    }

    /** UNTIL of a DATE-TIME series as a wall time of the series' own representation (inclusive). */
    static LocalDateTime untilWall(String until, IcsTime start, ZoneId zone) {
        LocalDate day = LocalDate.parse(until.substring(0, 8), BASIC_DATE);
        if (until.length() == 8) {
            return day.atTime(LocalTime.MAX);
        }
        LocalDateTime wall = day.atTime(LocalTime.parse(until.substring(9, 15), DateTimeFormatter.ofPattern("HHmmss")));
        boolean utc = until.length() == 16 && Character.toUpperCase(until.charAt(15)) == 'Z';
        if (!utc) {
            return wall;
        }
        ZoneId own = switch (start.kind()) {
            case ZONED -> start.zone();
            case UTC -> ZoneOffset.UTC;
            default -> zone;
        };
        return wall.atOffset(ZoneOffset.UTC).atZoneSameInstant(own).toLocalDateTime();
    }

    private static IcsTime start(RawEvent event, ZoneId zone, Problems problems) {
        RawProperty dtstart = event.first("DTSTART");
        if (dtstart == null) {
            problems.add("Skipped an event without start at line " + event.line());
            return null;
        }
        List<IcsTime> values = values(dtstart, zone, problems);
        if (values.isEmpty()) {
            problems.add("Skipped an event with an unreadable start at line " + event.line());
            return null;
        }
        return values.getFirst();
    }

    private static List<IcsTime> values(RawProperty property, ZoneId zone, Problems problems) {
        if (property == null) {
            return List.of();
        }
        try {
            IcsTime.Parsed parsed = IcsTime.parse(property.value(), property.params(), zone, MAX_DATE_VALUES);
            if (parsed.problem() != null) {
                problems.add(parsed.problem());
            }
            return parsed.values();
        } catch (DateTimeException e) {
            return List.of();
        }
    }

    private static boolean cancelled(RawEvent event) {
        RawProperty status = event.first("STATUS");
        return status != null && status.value().strip().equalsIgnoreCase("CANCELLED");
    }

    /** SUMMARY unescaped (RFC 5545 TEXT), one line, without control characters, at most 200 characters. */
    static String summary(RawEvent event) {
        RawProperty property = event.first("SUMMARY");
        if (property == null) {
            return "";
        }
        String raw = property.value();
        StringBuilder text = new StringBuilder(Math.min(raw.length(), 1024));
        for (int i = 0; i < raw.length() && text.length() < 1024; i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length()) {
                char next = raw.charAt(++i);
                text.append(next == 'n' || next == 'N' ? ' ' : next);
            } else {
                text.append(c);
            }
        }
        StringBuilder clean = new StringBuilder(text.length());
        boolean space = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            boolean blank = Character.isWhitespace(cp) || Character.isSpaceChar(cp) || type == Character.CONTROL
                    || type == Character.FORMAT || type == Character.UNASSIGNED || type == Character.PRIVATE_USE
                    || type == Character.SURROGATE || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR;
            if (blank) {
                space = true;
                continue;
            }
            if (space && !clean.isEmpty()) {
                clean.append(' ');
            }
            space = false;
            clean.appendCodePoint(cp);
        }
        String result = clean.toString();
        if (result.codePointCount(0, result.length()) > MAX_SUMMARY_LENGTH) {
            result = result.substring(0, result.offsetByCodePoints(0, MAX_SUMMARY_LENGTH - 1)) + "…";
        }
        return result;
    }
}
