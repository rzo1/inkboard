package dev.inkboard.waste.ical;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * One DATE or DATE-TIME value of an iCalendar property and the pickup date it stands for.
 *
 * <ul>
 *   <li>{@link Kind#DATE}: an all-day value ({@code VALUE=DATE} or 8 digits): the date itself.</li>
 *   <li>{@link Kind#ZONED}: a wall time with a TZID: the date of that moment in the module's time zone (for the
 *       usual German feeds, TZID Europe/Berlin and the module zone Europe/Berlin, simply the wall date).</li>
 *   <li>{@link Kind#UTC}: a time with {@code Z}: the date of that moment in the module's time zone.</li>
 *   <li>{@link Kind#FLOATING}: a wall time without zone: its own date.</li>
 * </ul>
 * Recurrences are expanded in the value's own wall time ({@link #wall()}), so a weekly 06:00 pickup stays at 06:00
 * across the DST change.
 *
 * @param kind  see above
 * @param date  the value of a DATE
 * @param wall  the wall time of a DATE-TIME (UTC wall time for {@link Kind#UTC})
 * @param zone  the zone of a {@link Kind#ZONED} value
 */
public record IcsTime(Kind kind, LocalDate date, LocalDateTime wall, ZoneId zone) {

    /** How the value is anchored in time. */
    public enum Kind { DATE, ZONED, UTC, FLOATING }

    private static final Pattern DATE = Pattern.compile("\\d{8}");
    private static final Pattern DATE_TIME = Pattern.compile("(\\d{8})T(\\d{6})(Z?)", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter BASIC_DATE = DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT);
    private static final DateTimeFormatter BASIC_TIME = DateTimeFormatter.ofPattern("HHmmss", Locale.ROOT);

    /** Windows time zone names (Outlook / Exchange exports) of the region, to IANA ids. */
    private static final Map<String, String> WINDOWS = Map.ofEntries(
            Map.entry("w. europe standard time", "Europe/Berlin"),
            Map.entry("central europe standard time", "Europe/Budapest"),
            Map.entry("central european standard time", "Europe/Warsaw"),
            Map.entry("romance standard time", "Europe/Paris"),
            Map.entry("gmt standard time", "Europe/London"),
            Map.entry("greenwich standard time", "Atlantic/Reykjavik"),
            Map.entry("utc", "UTC"),
            Map.entry("coordinated universal time", "UTC"),
            Map.entry("mitteleuropäische zeit", "Europe/Berlin"),
            Map.entry("mitteleuropaeische zeit", "Europe/Berlin"));

    /** The date this value stands for, see the class comment. */
    public LocalDate pickupDate(ZoneId moduleZone) {
        return switch (kind) {
            case DATE -> date;
            case FLOATING -> wall.toLocalDate();
            case UTC -> wall.atOffset(ZoneOffset.UTC).atZoneSameInstant(moduleZone).toLocalDate();
            case ZONED -> wall.atZone(zone).withZoneSameInstant(moduleZone).toLocalDate();
        };
    }

    /** The pickup date of a wall time produced by expanding this value's recurrence. */
    public LocalDate pickupDate(LocalDateTime occurrence, ZoneId moduleZone) {
        return new IcsTime(kind == Kind.DATE ? Kind.FLOATING : kind, null, occurrence, zone).pickupDate(moduleZone);
    }

    /** The result of {@link #parse}: values, plus a problem text if a TZID was unknown. */
    public record Parsed(List<IcsTime> values, String problem) {
    }

    /**
     * Parses a property value (a comma-separated list for EXDATE and RDATE; at most {@code maxValues}).
     *
     * @param params   the property's parameters (VALUE, TZID)
     * @param fallback zone for an unknown TZID (the module's zone)
     * @return the values; a value that is no DATE or DATE-TIME (e.g. a PERIOD) is skipped
     */
    public static Parsed parse(String value, Map<String, String> params, ZoneId fallback, int maxValues) {
        List<IcsTime> result = new ArrayList<>();
        String problem = null;
        String tzid = params.get("TZID");
        ZoneId zone = null;
        if (tzid != null && !tzid.isBlank()) {
            Optional<ZoneId> resolved = zone(tzid);
            if (resolved.isPresent()) {
                zone = resolved.get();
            } else {
                zone = fallback;
                problem = "Unknown time zone '" + shorten(tzid) + "', " + fallback.getId() + " assumed";
            }
        }
        boolean dateOnly = "DATE".equalsIgnoreCase(params.getOrDefault("VALUE", ""));
        for (String part : value.split(",", maxValues + 1)) {
            if (result.size() >= maxValues) {
                break;
            }
            String text = part.strip();
            try {
                if (DATE.matcher(text).matches()) {
                    result.add(new IcsTime(Kind.DATE, LocalDate.parse(text, BASIC_DATE), null, null));
                    continue;
                }
                var matcher = DATE_TIME.matcher(text);
                if (!matcher.matches()) {
                    continue;
                }
                LocalDate day = LocalDate.parse(matcher.group(1), BASIC_DATE);
                if (dateOnly) {
                    result.add(new IcsTime(Kind.DATE, day, null, null));
                    continue;
                }
                LocalDateTime wall = day.atTime(java.time.LocalTime.parse(matcher.group(2), BASIC_TIME));
                if (!matcher.group(3).isEmpty()) {
                    result.add(new IcsTime(Kind.UTC, null, wall, ZoneOffset.UTC));
                } else if (zone != null) {
                    result.add(new IcsTime(Kind.ZONED, null, wall, zone));
                } else {
                    result.add(new IcsTime(Kind.FLOATING, null, wall, null));
                }
            } catch (DateTimeParseException e) {
                // invalid date (Feb 30, hour 25): skipped
            }
        }
        return new Parsed(result, problem);
    }

    /**
     * An IANA zone for a TZID: the id itself, vendor prefixes removed ({@code /mozilla.org/20050126_1/Europe/Berlin},
     * {@code /citadel.org/.../Europe/Berlin}), or a known Windows name.
     */
    public static Optional<ZoneId> zone(String tzid) {
        String id = tzid.strip();
        if (id.length() > 100) {
            return Optional.empty();
        }
        Optional<ZoneId> direct = of(id);
        if (direct.isPresent()) {
            return direct;
        }
        String windows = WINDOWS.get(id.toLowerCase(Locale.ROOT));
        if (windows != null) {
            return of(windows);
        }
        String[] segments = id.split("/");
        for (int take = Math.min(3, segments.length); take >= 2; take--) {
            String tail = String.join("/", java.util.Arrays.copyOfRange(segments, segments.length - take,
                    segments.length));
            Optional<ZoneId> zone = of(tail);
            if (zone.isPresent()) {
                return zone;
            }
        }
        return Optional.empty();
    }

    private static Optional<ZoneId> of(String id) {
        // region ids only (Area/Location, UTC): no offsets such as "+02:00" or "GMT+2" from untrusted feeds
        if (!id.equals("UTC") && !id.matches("[A-Za-z]+(/[A-Za-z0-9_+\\-]+){1,2}")) {
            return Optional.empty();
        }
        try {
            return Optional.of(ZoneId.of(id));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static String shorten(String text) {
        String flat = text.replaceAll("[^\\p{Print}]", "?");
        return flat.length() > 40 ? flat.substring(0, 40) + "…" : flat;
    }
}
