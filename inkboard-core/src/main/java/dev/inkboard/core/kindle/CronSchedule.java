package dev.inkboard.core.kindle;

import java.time.Instant;
import java.time.ZoneId;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The refresh schedule sent to the Kindle in {@code X-Inkboard-Schedule}. Pure logic.
 *
 * <p><b>Grammar = the device's validator</b> ({@code schedule_list}/{@code cron_expr} in the
 * Kindle scripts, the subset that the device's cron-parser 0.7.7 evaluates correctly): 1..16
 * expressions separated by {@code ;} (a trailing {@code ;} is allowed), at most
 * {@value #MAX_HEADER} characters of {@code 0-9 A-Z a-z * , / ; - space}; 5 fields separated by
 * spaces (minute 0-59, hour 0-23, day of month 1-31, month 1-12, day of week 0-6); each field is a
 * comma list (no empty elements) of {@code *}, {@code * /N} (written without the space; N from 1 to
 * the field maximum), {@code N} or {@code A-B} with {@code A <= B}; numbers have at most 9 digits;
 * weekday names {@code SUN..SAT} (any case) only in the day-of-week field; no month names, no
 * {@code 7} for Sunday, no {@code A-B/N}. Additionally the server always sends a baseline
 * expression with {@code *} for day of month and day of week.
 *
 * <p><b>Evaluation = the device</b>, ported literally, not re-derived: per expression the stock
 * binary (cron-parser 0.7.7, see {@code kindle/test/next_wakeup_stub.py}: naive local time from the
 * next minute; month, day, hour, minute, then day of week, which on a mismatch adds one day and
 * <em>keeps</em> hour and minute; day of month AND day of week; gap minutes skipped; ambiguous
 * times resolve to the later instant), corrected by the wrapper {@code kindle/next-wakeup} with an
 * evaluation in the current fixed whole-hour offset (taken if earlier, at most 1 h earlier, and the
 * zone still has that offset then); the earliest expression wins. Consequence (as on the device):
 * from inside the first pass of a repeated hour the second pass is not visited.
 * Pinned by device vectors generated with the Python reference ({@code cron-device-vectors.txt}).
 */
public final class CronSchedule {

    public static final int MAX_EXPRESSIONS = 16;
    public static final int MAX_HEADER = 1024;
    private static final Pattern CHARSET = Pattern.compile("[0-9A-Za-z*,/; -]+");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,9}");
    private static final String[] DAYS = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
    /** cron-parser gives up after 4 years. */
    private static final int HORIZON_YEARS = 4;

    private record Expression(BitSet minutes, BitSet hours, BitSet days, BitSet months, BitSet weekdays) {
    }

    private final String header;
    private final List<Expression> expressions;

    private CronSchedule(String header, List<Expression> expressions) {
        this.header = header;
        this.expressions = expressions;
    }

    /** @throws IllegalArgumentException if the device would not accept the schedule */
    public static CronSchedule of(List<String> expressions) {
        String header = String.join(";", expressions);
        CronSchedule schedule = parse(header);
        if (expressions.stream().noneMatch(CronSchedule::isBaseline)) {
            throw new IllegalArgumentException(
                    "a baseline expression with * for day-of-month and day-of-week is required");
        }
        return schedule;
    }

    /** True if the device's validator accepts the header value ({@code schedule_list}). */
    public static boolean deviceAccepts(String header) {
        try {
            parse(header);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isBaseline(String expression) {
        String[] fields = expression.strip().split(" +");
        return fields.length == 5 && "*".equals(fields[2]) && "*".equals(fields[4]);
    }

    /**
     * A schedule as the device accepts it, without the server's baseline rule (e.g. one sent
     * earlier, or device test vectors).
     *
     * @throws IllegalArgumentException if the device would not accept it
     */
    public static CronSchedule device(String header) {
        return parse(header);
    }

    /** Device validation only, without the baseline rule (tests use it for device vectors). */
    static CronSchedule parse(String header) {
        if (header == null || header.isEmpty() || header.length() > MAX_HEADER || !CHARSET.matcher(header).matches()) {
            throw new IllegalArgumentException("schedule empty, too long or with invalid characters");
        }
        List<String> parts = new ArrayList<>(List.of(header.split(";", -1)));
        if (parts.size() > 1 && parts.getLast().isEmpty()) {
            parts.removeLast();
        }
        if (parts.isEmpty() || parts.size() > MAX_EXPRESSIONS) {
            throw new IllegalArgumentException("1.." + MAX_EXPRESSIONS + " expressions");
        }
        List<Expression> parsed = new ArrayList<>();
        for (String expression : parts) {
            String trimmed = expression.strip();
            String[] fields = trimmed.isEmpty() ? new String[0] : trimmed.split(" +");
            if (fields.length != 5) {
                throw new IllegalArgumentException("five fields expected: '" + expression + "'");
            }
            parsed.add(new Expression(field(fields[0], 0, 59, false), field(fields[1], 0, 23, false),
                    field(fields[2], 1, 31, false), field(fields[3], 1, 12, false), field(fields[4], 0, 6, true)));
        }
        return new CronSchedule(header, List.copyOf(parsed));
    }

    /** The value of {@code X-Inkboard-Schedule}. */
    public String header() {
        return header;
    }

    /**
     * When the device wakes up next after {@code after} for this schedule in {@code zone}: exactly
     * what the Kindle computes, see the class comment.
     *
     * @return the wake-up instant, or {@code null} if no expression has a match within 4 years
     *         (the device then falls back to its fixed interval)
     */
    public Instant next(Instant after, ZoneId zone) {
        // kindle/next-wakeup: per expression, the earliest of all
        Instant best = null;
        for (Expression expression : expressions) {
            Instant candidate = deviceNext(expression, after, zone);
            if (candidate != null && (best == null || candidate.isBefore(best))) {
                best = candidate;
            }
        }
        return best;
    }

    /**
     * The wrapper's DST fall-back fix around the stock binary: also evaluate in the current fixed
     * UTC offset (only whole hours, like {@code Etc/GMT-N}) and take that result if it is earlier, at
     * most one hour earlier, and the zone still has the current offset at that instant.
     */
    private static Instant deviceNext(Expression expression, Instant now, ZoneId zone) {
        Instant regular = cronParserNext(expression, now, zone);
        if (regular == null) {
            return null; // binary failed: the wrapper skips the expression
        }
        ZoneOffset offsetNow = zone.getRules().getOffset(now);
        if (offsetNow.getTotalSeconds() % 3600 != 0) {
            return regular;
        }
        Instant fixed = cronParserNext(expression, now, offsetNow);
        if (fixed != null && fixed.isBefore(regular)
                && Duration.between(fixed, regular).compareTo(Duration.ofHours(1)) <= 0
                && zone.getRules().getOffset(fixed).equals(offsetNow)) {
            return fixed;
        }
        return regular;
    }

    /**
     * Literal port of cron-parser 0.7.7 {@code parse} (via {@code kindle/test/next_wakeup_stub.py}):
     * walks the naive local time from the next full minute; a day-of-week mismatch adds one day and
     * keeps hour and minute; a local time in a DST gap is skipped minute by minute; an ambiguous
     * local time resolves to the later instant; gives up when more than 4 years ahead.
     */
    private static Instant cronParserNext(Expression expression, Instant now, ZoneId zone) {
        LocalDateTime start = LocalDateTime.ofInstant(now, zone);
        LocalDateTime next = start.plusMinutes(1).withSecond(0).withNano(0);
        while (true) {
            if (next.getYear() - start.getYear() > HORIZON_YEARS) {
                return null;
            }
            if (!expression.months().get(next.getMonthValue())) {
                next = next.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay();
                continue;
            }
            if (!expression.days().get(next.getDayOfMonth())) {
                next = next.toLocalDate().plusDays(1).atStartOfDay();
                continue;
            }
            if (!expression.hours().get(next.getHour())) {
                next = next.plusHours(1).withMinute(0);
                continue;
            }
            if (!expression.minutes().get(next.getMinute())) {
                next = next.plusMinutes(1);
                continue;
            }
            if (!expression.weekdays().get(next.getDayOfWeek().getValue() % 7)) {
                next = next.plusDays(1);
                continue;
            }
            List<ZoneOffset> offsets = zone.getRules().getValidOffsets(next);
            if (!offsets.isEmpty()) {
                // chrono .latest(): the later instant = the smaller offset
                ZoneOffset latest = offsets.stream().min(java.util.Comparator.comparingInt(ZoneOffset::getTotalSeconds))
                        .orElseThrow();
                return next.toInstant(latest);
            }
            next = next.plusMinutes(1);
        }
    }

    private static BitSet field(String field, int min, int max, boolean weekday) {
        if (field.isEmpty() || field.startsWith(",") || field.endsWith(",") || field.contains(",,")) {
            throw new IllegalArgumentException("empty list element: " + field);
        }
        BitSet set = new BitSet(max + 1);
        for (String element : field.split(",")) {
            if ("*".equals(element)) {
                set.set(min, max + 1);
            } else if (element.startsWith("*/")) {
                String step = element.substring(2);
                if (!NUMBER.matcher(step).matches() || Integer.parseInt(step) < 1 || Integer.parseInt(step) > max) {
                    throw new IllegalArgumentException("step must be 1.." + max + ": " + element);
                }
                for (int value = min; value <= max; value += Integer.parseInt(step)) {
                    set.set(value);
                }
            } else if (element.contains("/") || element.chars().filter(c -> c == '-').count() > 1) {
                throw new IllegalArgumentException("not in the device's dialect: " + element);
            } else if (element.contains("-")) {
                String[] range = element.split("-", -1);
                int from = value(range[0], min, max, weekday);
                int to = value(range[1], min, max, weekday);
                if (from > to) {
                    throw new IllegalArgumentException("descending range: " + element);
                }
                set.set(from, to + 1);
            } else {
                set.set(value(element, min, max, weekday));
            }
        }
        return set;
    }

    private static int value(String text, int min, int max, boolean weekday) {
        if (weekday) {
            for (int i = 0; i < DAYS.length; i++) {
                if (DAYS[i].equals(text.toUpperCase(Locale.ROOT))) {
                    return i;
                }
            }
        }
        if (!NUMBER.matcher(text).matches()) {
            throw new IllegalArgumentException("not a number: '" + text + "'");
        }
        int value = Integer.parseInt(text);
        if (value < min || value > max) {
            throw new IllegalArgumentException("value out of range " + min + ".." + max + ": " + text);
        }
        return value;
    }
}
