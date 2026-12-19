package dev.inkboard.calendar.ical;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Interpretation of raw iCalendar values (RFC 5545 section 3.3). */
final class ICalValues {

    private static final Pattern DATE = Pattern.compile("(\\d{4})(\\d{2})(\\d{2})");
    private static final Pattern DATE_TIME = Pattern.compile("(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})?(Z)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DURATION = Pattern.compile(
            "([+-])?P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?", Pattern.CASE_INSENSITIVE);

    private ICalValues() {
    }

    /**
     * A duration as iCalendar defines it: days are nominal (a day across a DST change is 23 or 25
     * hours), the time part is exact.
     */
    record NominalDuration(long days, Duration exact) {

        static final NominalDuration ZERO = new NominalDuration(0, Duration.ZERO);

        boolean isNegative() {
            return days < 0 || (days == 0 && exact.isNegative());
        }
    }

    /**
     * Parses a single DATE or DATE-TIME value of a property.
     *
     * @throws IllegalArgumentException with a readable message if the value is not a date
     */
    static ICalTime parse(RawProperty property, TimeZoneResolver zones) {
        return parse(property.value().trim(), property, zones);
    }

    /** All values of a list property (EXDATE, RDATE), PERIOD values reduced to their start. */
    static List<ICalTime> parseList(RawProperty property, TimeZoneResolver zones) {
        List<ICalTime> values = new ArrayList<>();
        for (String part : property.value().split(",")) {
            String value = part.trim();
            if (value.isEmpty()) {
                continue;
            }
            int slash = value.indexOf('/');
            if (slash > 0) {
                value = value.substring(0, slash);
            }
            values.add(parse(value, property, zones));
        }
        return values;
    }

    /**
     * One RDATE value. A PERIOD (RFC 5545 3.3.9) carries the instance's own end, either explicit
     * ({@code end}) or as {@code duration}; plain DATE/DATE-TIME values have neither.
     */
    record RDate(ICalTime start, ICalTime end, NominalDuration duration) {
    }

    /** All values of an RDATE property, PERIOD values with their end or duration. */
    static List<RDate> parseRDates(RawProperty property, TimeZoneResolver zones) {
        List<RDate> values = new ArrayList<>();
        for (String part : property.value().split(",")) {
            String value = part.trim();
            if (value.isEmpty()) {
                continue;
            }
            int slash = value.indexOf('/');
            if (slash <= 0) {
                values.add(new RDate(parse(value, property, zones), null, null));
                continue;
            }
            ICalTime start = parse(value.substring(0, slash), property, zones);
            String second = value.substring(slash + 1).trim();
            if (second.startsWith("P") || second.startsWith("p") || second.startsWith("+") || second.startsWith("-")) {
                values.add(new RDate(start, null, parseDuration(second)));
            } else {
                values.add(new RDate(start, parse(second, property, zones), null));
            }
        }
        return values;
    }

    private static ICalTime parse(String value, RawProperty property, TimeZoneResolver zones) {
        Matcher dateTime = DATE_TIME.matcher(value);
        if (dateTime.matches()) {
            LocalDateTime local = toLocalDateTime(dateTime, property, value);
            String valueType = property.param("VALUE");
            if (valueType != null && valueType.equalsIgnoreCase("DATE")) {
                // VALUE=DATE with a time part: keep the date, as most clients do
                return new ICalTime.DateValue(local.toLocalDate());
            }
            if (dateTime.group(7) != null) {
                return new ICalTime.DateTimeValue(local, ResolvedZone.UTC, false);
            }
            String tzid = property.param("TZID");
            if (tzid != null && !tzid.isBlank()) {
                return new ICalTime.DateTimeValue(local, zones.resolve(tzid), false);
            }
            return new ICalTime.DateTimeValue(local, zones.floating(), true);
        }
        Matcher date = DATE.matcher(value);
        if (date.matches()) {
            try {
                return new ICalTime.DateValue(LocalDate.of(Integer.parseInt(date.group(1)),
                        Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3))));
            } catch (java.time.DateTimeException e) {
                throw new IllegalArgumentException("Invalid date in " + property.name() + ": '" + value + "'", e);
            }
        }
        throw new IllegalArgumentException("Invalid date/time in " + property.name() + ": '" + shorten(value) + "'");
    }

    private static LocalDateTime toLocalDateTime(Matcher m, RawProperty property, String value) {
        try {
            LocalDate day = LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)));
            int hour = Integer.parseInt(m.group(4));
            int minute = Integer.parseInt(m.group(5));
            int second = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
            if (second == 60) {
                second = 59; // leap second
            }
            if (hour == 24 && minute == 0 && second == 0) {
                return day.plusDays(1).atStartOfDay();
            }
            return LocalDateTime.of(day, LocalTime.of(hour, minute, second));
        } catch (java.time.DateTimeException e) {
            throw new IllegalArgumentException("Invalid date/time in " + property.name() + ": '" + value + "'", e);
        }
    }

    /**
     * Parses a DURATION value such as {@code PT1H30M}, {@code P1D}, {@code P2W}, {@code -PT15M}.
     *
     * @throws IllegalArgumentException if the value is not a duration
     */
    static NominalDuration parseDuration(String raw) {
        String value = raw == null ? "" : raw.trim();
        Matcher m = DURATION.matcher(value);
        if (value.isEmpty() || !m.matches() || value.toUpperCase(Locale.ROOT).endsWith("T")
                || value.equalsIgnoreCase("P") || value.equalsIgnoreCase("+P") || value.equalsIgnoreCase("-P")) {
            throw new IllegalArgumentException("Invalid DURATION: '" + shorten(value) + "'");
        }
        long weeks = number(m.group(2));
        long days = number(m.group(3)) + weeks * 7;
        Duration exact = Duration.ofHours(number(m.group(4)))
                .plusMinutes(number(m.group(5)))
                .plusSeconds(number(m.group(6)));
        if ("-".equals(m.group(1))) {
            return new NominalDuration(-days, exact.negated());
        }
        return new NominalDuration(days, exact);
    }

    private static long number(String group) {
        try {
            return group == null ? 0 : Long.parseLong(group);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Number too large in DURATION: " + group, e);
        }
    }

    /**
     * TEXT unescaping ({@code \\}, {@code \;}, {@code \,}, {@code \n}/{@code \N}) and reduction to one
     * line: line breaks and tabs become single spaces, the result is trimmed and cut to
     * {@code maxCodePoints} (with a trailing ellipsis).
     */
    static String singleLineText(String raw, int maxCodePoints) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length()) {
                char next = raw.charAt(++i);
                switch (next) {
                    case 'n', 'N' -> out.append('\n');
                    default -> out.append(next);
                }
            } else {
                out.append(c);
            }
        }
        String text = out.toString().replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").strip();
        if (text.codePointCount(0, text.length()) > maxCodePoints) {
            int end = text.offsetByCodePoints(0, maxCodePoints - 1);
            text = text.substring(0, end).stripTrailing() + "…";
        }
        return text;
    }

    static String shorten(String value) {
        return value.length() > 60 ? value.substring(0, 60) + "..." : value;
    }
}
