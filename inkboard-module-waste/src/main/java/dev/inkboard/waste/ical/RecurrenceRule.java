package dev.inkboard.waste.ical;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The subset of RRULE that waste calendars use, checked before ical4j sees it: {@code FREQ} DAILY, WEEKLY, MONTHLY
 * or YEARLY; {@code INTERVAL}; {@code COUNT} (at most {@value #MAX_COUNT}); {@code UNTIL}; {@code BYDAY},
 * {@code BYMONTHDAY}, {@code BYMONTH}, {@code BYSETPOS} (short lists); {@code WKST}. Anything else (SECONDLY to
 * HOURLY, BYHOUR, BYMINUTE, BYSECOND, BYWEEKNO, BYYEARDAY, RSCALE, ...) is refused: a pickup happens at most once a
 * day, and the refused parts are exactly those that let one rule generate millions of candidates (the expansion runs
 * on the server for an untrusted feed).
 *
 * <p>{@code UNTIL} is taken out of the rule ({@link #until()}) and applied by the expander in the representation of
 * the series' DTSTART, which avoids ical4j's type mismatch between a DATE start and a DATE-TIME until.
 *
 * @param ical4jRule the canonical rule without UNTIL, for {@code net.fortuna.ical4j.model.Recur}
 * @param until      the raw UNTIL value, or {@code null}
 */
public record RecurrenceRule(String ical4jRule, String until) {

    static final int MAX_COUNT = 3_000;
    static final int MAX_INTERVAL = 1_000;

    private static final Set<String> FREQUENCIES = Set.of("DAILY", "WEEKLY", "MONTHLY", "YEARLY");
    private static final Pattern WEEKDAY = Pattern.compile("([+-]?[1-5])?(MO|TU|WE|TH|FR|SA|SU)");
    private static final Pattern WKST = Pattern.compile("MO|TU|WE|TH|FR|SA|SU");
    private static final Pattern UNTIL = Pattern.compile("\\d{8}(T\\d{6}Z?)?", Pattern.CASE_INSENSITIVE);

    /** The rule cannot be used; the message says why (no URL, no secret). */
    public static final class Unsupported extends Exception {

        private static final long serialVersionUID = 1L;

        Unsupported(String message) {
            super(message);
        }
    }

    /** @throws Unsupported if the rule is malformed or uses a part outside the supported subset */
    public static RecurrenceRule parse(String text) throws Unsupported {
        if (text == null || text.isBlank() || text.length() > 500) {
            throw new Unsupported("empty or overlong RRULE");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        for (String part : text.strip().split(";")) {
            if (part.isBlank()) {
                continue;
            }
            int eq = part.indexOf('=');
            if (eq <= 0) {
                throw new Unsupported("malformed RRULE part '" + shorten(part) + "'");
            }
            String key = part.substring(0, eq).strip().toUpperCase(Locale.ROOT);
            String value = part.substring(eq + 1).strip().toUpperCase(Locale.ROOT);
            if (parts.put(key, value) != null) {
                throw new Unsupported("RRULE part " + shorten(key) + " given twice");
            }
        }
        String freq = parts.remove("FREQ");
        if (freq == null || !FREQUENCIES.contains(freq)) {
            throw new Unsupported("RRULE frequency " + (freq == null ? "missing" : shorten(freq))
                    + " not supported (DAILY, WEEKLY, MONTHLY or YEARLY)");
        }
        List<String> canonical = new ArrayList<>();
        canonical.add("FREQ=" + freq);
        String until = null;
        for (Map.Entry<String, String> entry : parts.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            switch (key) {
                case "INTERVAL" -> canonical.add("INTERVAL=" + number(key, value, 1, MAX_INTERVAL));
                case "COUNT" -> canonical.add("COUNT=" + number(key, value, 1, MAX_COUNT));
                case "UNTIL" -> {
                    if (!UNTIL.matcher(value).matches()) {
                        throw new Unsupported("malformed UNTIL");
                    }
                    until = value;
                }
                case "BYDAY" -> canonical.add("BYDAY=" + list(key, value, 7, item -> {
                    var matcher = WEEKDAY.matcher(item);
                    if (!matcher.matches()) {
                        return false;
                    }
                    // ordinals only where they mean "the n-th weekday of the period"
                    return matcher.group(1) == null || freq.equals("MONTHLY") || freq.equals("YEARLY");
                }));
                case "BYMONTHDAY" -> canonical.add("BYMONTHDAY=" + list(key, value, 31,
                        item -> inRange(item, -31, 31) && !item.equals("0")));
                case "BYMONTH" -> canonical.add("BYMONTH=" + list(key, value, 12, item -> inRange(item, 1, 12)));
                case "BYSETPOS" -> canonical.add("BYSETPOS=" + list(key, value, 10,
                        item -> inRange(item, -366, 366) && !item.equals("0")));
                case "WKST" -> {
                    if (!WKST.matcher(value).matches()) {
                        throw new Unsupported("malformed WKST");
                    }
                    canonical.add("WKST=" + value);
                }
                default -> throw new Unsupported("RRULE part " + shorten(key) + " not supported");
            }
        }
        return new RecurrenceRule(String.join(";", canonical), until);
    }

    private static String number(String key, String value, int min, int max) throws Unsupported {
        if (!inRange(value, min, max)) {
            throw new Unsupported(key + " must be between " + min + " and " + max);
        }
        return Integer.toString(Integer.parseInt(value.startsWith("+") ? value.substring(1) : value));
    }

    private interface Check {
        boolean ok(String item);
    }

    private static String list(String key, String value, int maxItems, Check check) throws Unsupported {
        String[] items = value.split(",", -1);
        if (items.length > maxItems) {
            throw new Unsupported(key + " has more than " + maxItems + " values");
        }
        List<String> kept = new ArrayList<>();
        for (String item : items) {
            String trimmed = item.strip();
            if (!check.ok(trimmed)) {
                throw new Unsupported("invalid " + key + " value '" + shorten(trimmed) + "'");
            }
            kept.add(trimmed.startsWith("+") ? trimmed.substring(1) : trimmed);
        }
        return String.join(",", kept);
    }

    private static boolean inRange(String text, int min, int max) {
        if (text == null || !text.matches("[+-]?\\d{1,6}")) {
            return false;
        }
        int value = Integer.parseInt(text.startsWith("+") ? text.substring(1) : text);
        return value >= min && value <= max;
    }

    private static String shorten(String text) {
        String flat = text.replaceAll("[^\\p{Print}]", "?");
        return flat.length() > 20 ? flat.substring(0, 20) + "…" : flat;
    }
}
