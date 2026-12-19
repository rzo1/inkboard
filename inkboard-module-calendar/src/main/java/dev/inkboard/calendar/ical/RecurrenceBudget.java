package dev.inkboard.calendar.ical;

import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bounds what ical4j may compute for an untrusted RRULE, so that no feed can make expansion
 * slow or exhaust the heap. Everything is checked <em>before</em> ical4j sees the rule:
 *
 * <ol>
 *   <li><b>Strict syntax</b> ({@link #strictParts}): at most {@link #MAX_RULE_LENGTH} characters,
 *       every part at most once (RFC 5545: MUST NOT occur more than once; ical4j appends repeated
 *       {@code BYDAY=} parts), only the RFC 5545 parts (no RSCALE/SKIP; x-name parts such as
 *       {@code X-EVOLUTION-ENDDATE} are dropped, never passed on), every BY list
 *       de-duplicated ({@link #canonical}: ical4j only ever gets the canonical rule) and not longer
 *       than its natural size ({@link #maxListSize}). This removes
 *       unbounded list lengths as a whole class before any estimate.</li>
 *   <li><b>Shape</b>: BYWEEKNO only with {@code FREQ=YEARLY} (RFC 5545 MUST; ical4j's
 *       {@code ByWeekNoRule} expands for every FREQ); per-period set {@link #periodSetSize} at most
 *       {@link #MAX_PERIOD_SET}.</li>
 *   <li><b>Work</b> ({@link #walkWork}): ical4j's {@code RecurDateSpliterator} generates one period
 *       at a time, stops once the period seed is past the range end, after 1,000 consecutive empty
 *       periods, or when COUNT is used up, and keeps every candidate before the range in a set. Work
 *       and memory are therefore at most <em>periods walked x cost per period</em>; a series above
 *       {@link #MAX_SERIES_WORK} is rejected and all series of a payload share
 *       {@link #MAX_PAYLOAD_WORK}.</li>
 * </ol>
 */
final class RecurrenceBudget {

    /** Longest accepted RRULE value; real rules are well under 200 characters. */
    static final int MAX_RULE_LENGTH = 512;

    /** Largest accepted per-period candidate set. Real rules have a few dozen at most. */
    static final long MAX_PERIOD_SET = 10_000;

    /**
     * Largest accepted walk of one series (candidate dates ical4j may generate, times the
     * per-period list work). Memory is the binding constraint: with COUNT, ical4j keeps every
     * candidate before the window in a HashSet (about 110 bytes each). Measured with ical4j 4.5.0:
     * 940,000 candidates took 270 ms but did not fit into a 64 MB heap; 250,000 retain at most
     * about 28 MB and take well under 100 ms.
     */
    static final long MAX_SERIES_WORK = 250_000;

    /**
     * Walk budget shared by all series of one payload. Series run one after another, so memory
     * stays at one series' worth; time is well under a second (about 3.5 million candidates/s).
     */
    static final long MAX_PAYLOAD_WORK = 2_000_000;

    /** ical4j's default {@code maxIncrementCount}: consecutive empty periods before it gives up. */
    static final long MAX_EMPTY_PERIODS = 1_000;

    private static final Set<String> ALLOWED_PARTS = Set.of("FREQ", "INTERVAL", "COUNT", "UNTIL", "WKST",
            "BYSECOND", "BYMINUTE", "BYHOUR", "BYDAY", "BYMONTHDAY", "BYYEARDAY", "BYWEEKNO", "BYMONTH", "BYSETPOS");

    private RecurrenceBudget() {
    }

    /**
     * Natural size of a BY list: the number of distinct values it can have (BYDAY: 7 weekdays
     * without ordinal, 53 x 7 with ordinals, capped at 100).
     */
    static int maxListSize(String part) {
        return switch (part) {
            case "BYSECOND" -> 61;
            case "BYMINUTE" -> 60;
            case "BYHOUR" -> 24;
            case "BYDAY" -> 100;
            case "BYMONTHDAY" -> 62;
            case "BYYEARDAY" -> 732;
            case "BYWEEKNO" -> 106;
            case "BYMONTH" -> 12;
            case "BYSETPOS" -> 366;
            default -> Integer.MAX_VALUE;
        };
    }

    /** Whether a rule part is an experimental x-name ({@code X-...}), which {@link #strictParts} drops. */
    static boolean isExtension(String partName) {
        return partName.startsWith("X-");
    }

    /** The names of the x-name parts of a rule, in order (for a problem note: they are ignored). */
    static java.util.List<String> extensionParts(String rule) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String part : rule.split(";", -1)) {
            int eq = part.indexOf('=');
            String name = (eq < 0 ? part : part.substring(0, eq)).strip().toUpperCase(Locale.ROOT);
            if (isExtension(name)) {
                names.add(ICalValues.shorten(name));
            }
        }
        return names;
    }

    /**
     * Parses a rule strictly (see the class comment). Experimental x-name parts ({@code X-...}) are
     * dropped, not rejected.
     *
     * @return the parts in order, names and values upper case
     * @throws IllegalArgumentException with a readable reason if the rule is not well-formed
     */
    static Map<String, String> strictParts(String rule) {
        if (rule == null || rule.isBlank()) {
            throw new IllegalArgumentException("empty RRULE");
        }
        if (rule.length() > MAX_RULE_LENGTH) {
            throw new IllegalArgumentException("RRULE is " + rule.length() + " characters long (at most "
                    + MAX_RULE_LENGTH + " allowed)");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        for (String part : rule.split(";", -1)) {
            if (part.isBlank()) {
                continue;
            }
            int eq = part.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("RRULE part without value: '" + ICalValues.shorten(part) + "'");
            }
            String name = part.substring(0, eq).strip().toUpperCase(Locale.ROOT);
            String value = part.substring(eq + 1).strip().toUpperCase(Locale.ROOT);
            if (isExtension(name)) {
                // RFC 5545 x-name (e.g. Evolution's X-EVOLUTION-ENDDATE on every COUNT-bounded series): it
                // carries no recurrence semantics for us, so it is dropped and ical4j never sees it
                continue;
            }
            if (!ALLOWED_PARTS.contains(name)) {
                throw new IllegalArgumentException("RRULE part " + ICalValues.shorten(name) + " is not supported: '"
                        + ICalValues.shorten(rule) + "'");
            }
            if (parts.containsKey(name)) {
                throw new IllegalArgumentException("RRULE part " + name + " occurs more than once (RFC 5545): '"
                        + ICalValues.shorten(rule) + "'");
            }
            parts.put(name, name.startsWith("BY") ? checkList(name, value, rule) : value);
        }
        if (!parts.containsKey("FREQ")) {
            throw new IllegalArgumentException("RRULE without FREQ: '" + ICalValues.shorten(rule) + "'");
        }
        periodUnit(parts.get("FREQ"));
        return parts;
    }

    /**
     * Validates a BY list and returns it without duplicate entries ({@code BYHOUR=8,8} means the
     * same as {@code BYHOUR=8}; ical4j would keep and loop over every copy). The natural-size cap
     * applies to the distinct entries.
     */
    private static String checkList(String name, String value, String rule) {
        Set<String> seen = new java.util.LinkedHashSet<>();
        for (String entry : value.split(",", -1)) {
            String e = entry.strip();
            if (e.isEmpty()) {
                throw new IllegalArgumentException(name + " has an empty entry: '" + ICalValues.shorten(rule) + "'");
            }
            seen.add(e.startsWith("+") ? e.substring(1) : e);
        }
        if (seen.size() > maxListSize(name)) {
            throw new IllegalArgumentException(name + " has " + seen.size() + " distinct entries (at most "
                    + maxListSize(name) + " possible): '" + ICalValues.shorten(rule) + "'");
        }
        return String.join(",", seen);
    }

    /**
     * The rule as ical4j gets it: the strictly parsed parts in their order, BY lists without
     * duplicates.
     */
    static String canonical(String rule) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> part : strictParts(rule).entrySet()) {
            if (!out.isEmpty()) {
                out.append(';');
            }
            out.append(part.getKey()).append('=').append(part.getValue());
        }
        return out.toString();
    }

    /**
     * Checks syntax and shape of a rule (everything that does not depend on DTSTART or the window).
     *
     * @throws IllegalArgumentException with a readable reason if the rule is not accepted
     */
    static void check(String rule) {
        Map<String, String> parts = strictParts(rule);
        if (parts.containsKey("BYWEEKNO") && !"YEARLY".equals(parts.get("FREQ"))) {
            throw new IllegalArgumentException("BYWEEKNO is only allowed with FREQ=YEARLY (RFC 5545): '"
                    + ICalValues.shorten(rule) + "'");
        }
        long size = periodSetSize(parts);
        if (size > MAX_PERIOD_SET) {
            String estimate = size == Long.MAX_VALUE ? "an unbounded number of" : "up to " + size;
            throw new IllegalArgumentException("RRULE would generate " + estimate + " dates per period (at most "
                    + MAX_PERIOD_SET + " allowed): '" + ICalValues.shorten(rule) + "'");
        }
    }

    static long periodSetSize(String rule) {
        return periodSetSize(strictParts(rule));
    }

    /**
     * Upper bound of one period's candidate set: the product of <em>all</em> BY lists, whether
     * they expand or only limit for this FREQ (ical4j materializes intermediate sets; counting a
     * limiting part only overstates). A weekday without ordinal counts 53 times per year (5 with
     * BYMONTH, 1 with BYWEEKNO) and 5 times per month; BYWEEKNO without BYDAY counts 7 days per
     * week. BYSETPOS only selects (its list work is charged in {@link #costPerPeriod}).
     * Saturates at {@code Long.MAX_VALUE}.
     */
    static long periodSetSize(Map<String, String> parts) {
        String freq = parts.getOrDefault("FREQ", "");
        long months = count(parts, "BYMONTH");
        long weeks = count(parts, "BYWEEKNO");
        String byDay = parts.get("BYDAY");
        long plainWeekday = switch (freq) {
            case "YEARLY" -> weeks > 0 ? 1 : months > 0 ? 5 : 53;
            case "MONTHLY" -> 5;
            default -> 1;
        };
        long size = 1;
        for (String name : new String[] {"BYSECOND", "BYMINUTE", "BYHOUR", "BYMONTHDAY", "BYYEARDAY"}) {
            size = times(size, Math.max(1, count(parts, name)));
        }
        size = times(size, Math.max(1, months));
        size = times(size, Math.max(1, weeks));
        size = times(size, Math.max(1, weekdays(byDay, plainWeekday)));
        if (weeks > 0 && byDay == null) {
            size = times(size, 7);
        }
        return size;
    }

    /**
     * Work per period: the candidate set times the list loops ical4j runs over it in every period:
     * {@code BySetPosRule} walks its whole list, and for YEARLY/MONTHLY {@code ByDayRule} walks the
     * BYDAY list for every month or year it expands.
     */
    static long costPerPeriod(Map<String, String> parts) {
        long cost = times(periodSetSize(parts), Math.max(1, count(parts, "BYSETPOS")));
        String freq = parts.get("FREQ");
        if ("YEARLY".equals(freq) || "MONTHLY".equals(freq)) {
            cost = times(cost, Math.max(1, count(parts, "BYDAY")));
        }
        return cost;
    }

    /** Unit of one period (one increment of the rule's seed). */
    static ChronoUnit periodUnit(String freq) {
        return switch (freq) {
            case "SECONDLY" -> ChronoUnit.SECONDS;
            case "MINUTELY" -> ChronoUnit.MINUTES;
            case "HOURLY" -> ChronoUnit.HOURS;
            case "DAILY" -> ChronoUnit.DAYS;
            case "WEEKLY" -> ChronoUnit.WEEKS;
            case "MONTHLY" -> ChronoUnit.MONTHS;
            case "YEARLY" -> ChronoUnit.YEARS;
            default -> throw new IllegalArgumentException("Unknown FREQ '" + ICalValues.shorten(freq) + "'");
        };
    }

    /**
     * Upper bound of the work of {@code getDates(seed, rangeStart, rangeEnd)}: periods walked x
     * {@link #costPerPeriod}. Without COUNT ical4j itself jumps to one interval before
     * {@code rangeStart}; with COUNT it walks from the seed, but stops once COUNT candidates are
     * produced: at most COUNT + 1 non-empty periods, each followed by at most
     * {@link #MAX_EMPTY_PERIODS} empty ones (none if the rule can never produce an empty period).
     *
     * @throws IllegalArgumentException if the series' walk exceeds {@link #MAX_SERIES_WORK} or the
     *         FREQ is finer than the value type allows (HOURLY on an all-day date)
     */
    static <T extends Temporal> long walkWork(String rule, T seed, T rangeStart, T rangeEnd) {
        Map<String, String> parts = strictParts(rule);
        ChronoUnit unit = periodUnit(parts.get("FREQ"));
        if (!seed.isSupported(unit)) {
            throw new IllegalArgumentException("FREQ=" + parts.get("FREQ") + " is not supported for all-day events");
        }
        long interval = Math.max(1, parseOr(parts.get("INTERVAL"), 1));
        long count = parseOr(parts.get("COUNT"), 0);
        Temporal from = seed;
        if (count <= 0) {
            @SuppressWarnings("unchecked")
            T jump = (T) rangeStart.minus(2 * interval, unit);
            if (unit.between(seed, jump) > 0) {
                from = jump;
            }
        }
        long periods = Math.max(0, unit.between(from, rangeEnd)) / interval + 2;
        if (count > 0) {
            long gap = neverEmpty(parts) ? 1 : MAX_EMPTY_PERIODS + 2;
            periods = Math.min(periods, times(count + 1, gap) + 2);
        }
        long work = times(periods, costPerPeriod(parts));
        if (work > MAX_SERIES_WORK) {
            throw new IllegalArgumentException("RRULE would generate about " + (work == Long.MAX_VALUE ? "unbounded"
                    : Long.toString(work)) + " candidate dates to reach the window (at most " + MAX_SERIES_WORK
                    + " allowed; COUNT rules are expanded from DTSTART): '" + ICalValues.shorten(rule) + "'");
        }
        return work;
    }

    /**
     * True if every period of the rule has at least one candidate: only parts that expand into
     * values that always exist (times, plain weekdays, months, month days 1..28) and no BYSETPOS.
     */
    static boolean neverEmpty(Map<String, String> parts) {
        int rank = switch (parts.get("FREQ")) {
            case "SECONDLY" -> 0;
            case "MINUTELY" -> 1;
            case "HOURLY" -> 2;
            case "DAILY" -> 3;
            case "WEEKLY" -> 4;
            case "MONTHLY" -> 5;
            default -> 6;
        };
        for (Map.Entry<String, String> part : parts.entrySet()) {
            String name = part.getKey();
            String value = part.getValue();
            boolean safe = switch (name) {
                case "FREQ", "INTERVAL", "COUNT", "UNTIL", "WKST" -> true;
                case "BYSECOND" -> rank > 0 && allInRange(value, 0, 59);
                case "BYMINUTE" -> rank > 1;
                case "BYHOUR" -> rank > 2;
                case "BYDAY" -> rank >= 4 && value.chars().noneMatch(Character::isDigit);
                case "BYMONTHDAY" -> rank >= 5 && allInRange(value, 1, 28);
                case "BYMONTH" -> rank == 6;
                default -> false; // BYYEARDAY, BYWEEKNO, BYSETPOS and every limiting use
            };
            if (!safe) {
                return false;
            }
        }
        return true;
    }

    private static boolean allInRange(String list, int min, int max) {
        for (String entry : list.split(",")) {
            long v = parseOr(entry, Long.MIN_VALUE);
            if (v < min || v > max) {
                return false;
            }
        }
        return true;
    }

    private static long parseOr(String value, long fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Entries of a BYDAY list; one without ordinal ("MO") counts {@code perPlainEntry} times. */
    private static long weekdays(String byDay, long perPlainEntry) {
        if (byDay == null || byDay.isBlank()) {
            return 0;
        }
        long total = 0;
        for (String entry : byDay.split(",")) {
            String e = entry.strip();
            if (e.isEmpty()) {
                continue;
            }
            boolean ordinal = Character.isDigit(e.charAt(0)) || e.charAt(0) == '+' || e.charAt(0) == '-';
            total = plus(total, ordinal ? 1 : perPlainEntry);
        }
        return total;
    }

    private static long count(Map<String, String> parts, String name) {
        String value = parts.get(name);
        if (value == null || value.isBlank()) {
            return 0;
        }
        long n = 0;
        for (String entry : value.split(",")) {
            if (!entry.isBlank()) {
                n++;
            }
        }
        return n;
    }

    static long times(long a, long b) {
        long r = Math.multiplyHigh(a, b) == 0 ? a * b : -1;
        return r < 0 ? Long.MAX_VALUE : r;
    }

    private static long plus(long a, long b) {
        long r = a + b;
        return r < 0 ? Long.MAX_VALUE : r;
    }
}
