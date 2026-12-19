package dev.inkboard.calendar.ical;

import dev.inkboard.calendar.model.FeedProblem;
import java.io.StringReader;
import java.time.ZoneId;
import java.time.zone.ZoneRules;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.fortuna.ical4j.data.CalendarBuilder;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.ZoneRulesBuilder;
import net.fortuna.ical4j.model.component.VTimeZone;

/**
 * Maps the TZIDs of one iCalendar document to offset rules. Order:
 * <ol>
 *   <li>an IANA id known to the JDK ({@code Europe/Berlin});</li>
 *   <li>a Windows/Exchange name ({@code W. Europe Standard Time}), via the CLDR table;</li>
 *   <li>an IANA id at the end of a vendor prefix ({@code /mozilla.org/20050126_1/Europe/Berlin});</li>
 *   <li>the document's own VTIMEZONE with that TZID: its {@code X-LIC-LOCATION} if that is an IANA
 *       id, otherwise its observances converted by ical4j ({@link ZoneRulesBuilder});</li>
 *   <li>otherwise the floating zone, with a {@link FeedProblem}.</li>
 * </ol>
 * The JDK's tz database is preferred over a VTIMEZONE because feeds often ship truncated
 * definitions (only the current rules).
 */
final class TimeZoneResolver {

    /** {@link ZoneId#getAvailableZoneIds()} copies the set on every call. */
    private static final java.util.Set<String> IANA_IDS = java.util.Set.copyOf(ZoneId.getAvailableZoneIds());

    private final Map<String, RawComponent> vtimezones;
    private final ResolvedZone floating;
    private final String source;
    private final List<FeedProblem> problems;
    private final Map<String, ResolvedZone> cache = new HashMap<>();

    /**
     * @param vtimezones VTIMEZONE components of the document, by TZID
     * @param floating   zone for floating times and unknown TZIDs
     * @param problems   sink for unknown TZIDs (one entry per TZID)
     */
    TimeZoneResolver(Map<String, RawComponent> vtimezones, ZoneId floating, String source, List<FeedProblem> problems) {
        this.vtimezones = Map.copyOf(vtimezones);
        this.floating = ResolvedZone.of(floating);
        this.source = source;
        this.problems = problems;
    }

    ResolvedZone floating() {
        return floating;
    }

    ResolvedZone resolve(String rawTzid) {
        String tzid = rawTzid.strip();
        return cache.computeIfAbsent(tzid, this::lookup);
    }

    private ResolvedZone lookup(String tzid) {
        Optional<ZoneId> zone = ianaZone(tzid)
                .or(() -> WindowsZones.lookup(tzid))
                .or(() -> prefixedIanaZone(tzid));
        if (zone.isPresent()) {
            return new ResolvedZone(tzid, zone.get().getRules());
        }
        RawComponent vtimezone = vtimezones.get(tzid);
        if (vtimezone != null) {
            Optional<ZoneId> location = ianaZone(vtimezone.value("X-LIC-LOCATION").strip());
            if (location.isPresent()) {
                return new ResolvedZone(tzid, location.get().getRules());
            }
            Optional<String> rejected = rejectObservances(vtimezone);
            if (rejected.isPresent()) {
                problems.add(new FeedProblem(source, "", "Unsupported VTIMEZONE '" + ICalValues.shorten(tzid) + "' ("
                        + rejected.get() + "), using " + floating.id()));
                return floating;
            }
            Optional<ZoneRules> rules = rulesOf(vtimezone);
            if (rules.isPresent()) {
                return new ResolvedZone(tzid, rules.get());
            }
        }
        problems.add(new FeedProblem(source, "", "Unknown time zone '" + ICalValues.shorten(tzid)
                + "', using " + floating.id()));
        return floating;
    }

    static Optional<ZoneId> ianaZone(String id) {
        if (id == null || id.isEmpty()) {
            return Optional.empty();
        }
        if (IANA_IDS.contains(id)) {
            return Optional.of(ZoneId.of(id));
        }
        if (id.equalsIgnoreCase("UTC") || id.equalsIgnoreCase("GMT") || id.equalsIgnoreCase("Z")) {
            return Optional.of(ZoneId.of("UTC"));
        }
        return Optional.empty();
    }

    /** {@code /mozilla.org/20050126_1/Europe/Berlin} and similar: the longest IANA suffix wins. */
    static Optional<ZoneId> prefixedIanaZone(String tzid) {
        String[] parts = tzid.split("/");
        for (int start = 1; start < parts.length; start++) {
            String candidate = String.join("/", java.util.Arrays.copyOfRange(parts, start, parts.length));
            Optional<ZoneId> zone = ianaZone(candidate);
            if (zone.isPresent()) {
                return zone;
            }
        }
        return Optional.empty();
    }

    /** Observances (STANDARD/DAYLIGHT) per VTIMEZONE; historic tzdata exports have a few dozen. */
    static final int MAX_OBSERVANCES = 100;

    /** RDATE values per VTIMEZONE (historic transitions). */
    static final int MAX_OBSERVANCE_RDATES = 1_000;

    /** COUNT of an observance RRULE. */
    static final int MAX_OBSERVANCE_COUNT = 1_000;

    /** Observance DTSTART years before this are not accepted (ical4j walks yearly from DTSTART). */
    static final int MIN_OBSERVANCE_YEAR = 1600;

    /**
     * Allowlist for what ical4j's {@code ZoneRulesBuilder} gets: it expands every observance RRULE
     * from its DTSTART without any budget. Accepted: STANDARD/DAYLIGHT children only, at most one
     * RRULE each, of the form {@code FREQ=YEARLY} with optional BYMONTH (one month), BYDAY (one entry
     * with ordinal, or one plain weekday together with BYMONTHDAY), BYMONTHDAY (at most 7, the
     * "Sunday on or after the 8th" style), UNTIL or COUNT
     * (at most 1,000), passing the strict RRULE syntax; DTSTART year at least 1600. Harmless parts are
     * accepted too: {@code INTERVAL=1} (Outlook/Exchange write {@code FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;
     * BYMONTH=10}), any {@code WKST}, and single-valued {@code BYHOUR}/{@code BYMINUTE} equal to the
     * observance's DTSTART time (Lotus Notes). Real VTIMEZONEs (Outlook, Google, Apple, tzurl, Notes) all
     * have this form; anything else means "unknown zone".
     *
     * @return the reason if the VTIMEZONE is rejected
     */
    static Optional<String> rejectObservances(RawComponent vtimezone) {
        if (vtimezone.children().size() > MAX_OBSERVANCES) {
            return Optional.of("more than " + MAX_OBSERVANCES + " observances");
        }
        int rdates = 0;
        for (RawComponent observance : vtimezone.children()) {
            if (!observance.name().equals("STANDARD") && !observance.name().equals("DAYLIGHT")) {
                return Optional.of("unexpected component " + ICalValues.shorten(observance.name()));
            }
            if (!observance.children().isEmpty()) {
                return Optional.of("nested components in " + observance.name());
            }
            String start = observance.value("DTSTART").strip();
            if (start.length() < 4 || !start.substring(0, 4).chars().allMatch(Character::isDigit)
                    || Integer.parseInt(start.substring(0, 4)) < MIN_OBSERVANCE_YEAR) {
                return Optional.of("observance DTSTART '" + ICalValues.shorten(start) + "' missing or before "
                        + MIN_OBSERVANCE_YEAR);
            }
            for (RawProperty rdate : observance.all("RDATE")) {
                rdates += rdate.value().split(",").length;
            }
            if (rdates > MAX_OBSERVANCE_RDATES) {
                return Optional.of("more than " + MAX_OBSERVANCE_RDATES + " RDATE values");
            }
            List<RawProperty> rules = observance.all("RRULE");
            if (rules.size() > 1) {
                return Optional.of("more than one RRULE in " + observance.name());
            }
            if (!observance.all("EXRULE").isEmpty()) {
                return Optional.of("EXRULE in " + observance.name());
            }
            if (rules.size() == 1) {
                Optional<String> reason = rejectObservanceRule(rules.getFirst().value().strip().toUpperCase(Locale.ROOT),
                        start);
                if (reason.isPresent()) {
                    return reason;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<String> rejectObservanceRule(String rule, String start) {
        Map<String, String> parts;
        try {
            parts = RecurrenceBudget.strictParts(rule);
        } catch (IllegalArgumentException e) {
            return Optional.of(e.getMessage());
        }
        if (!"YEARLY".equals(parts.get("FREQ"))) {
            return Optional.of("observance RRULE must be FREQ=YEARLY");
        }
        for (Map.Entry<String, String> part : parts.entrySet()) {
            String value = part.getValue();
            boolean ok = switch (part.getKey()) {
                case "FREQ", "UNTIL" -> true;
                // Outlook/Exchange; any other interval would skip years
                case "INTERVAL" -> value.matches("0*1");
                case "WKST" -> value.matches("MO|TU|WE|TH|FR|SA|SU");
                // Lotus Notes repeats the DTSTART time; a different time would be ignored by ical4j
                case "BYHOUR" -> sameNumber(value, start, 9);
                case "BYMINUTE" -> sameNumber(value, start, 11);
                case "BYMONTH" -> !value.contains(",");
                // one entry with ordinal ("-1SU"), or a plain weekday together with BYMONTHDAY
                // ("BYDAY=SU;BYMONTHDAY=8,9,10,11,12,13,14", old US and tzurl rules)
                case "BYDAY" -> !value.contains(",") && (value.matches("[+-]?[1-5][A-Z]{2}")
                        || (value.matches("[A-Z]{2}") && parts.containsKey("BYMONTHDAY")));
                case "BYMONTHDAY" -> value.split(",").length <= 7;
                case "COUNT" -> value.matches("\\d{1,4}") && Integer.parseInt(value) <= MAX_OBSERVANCE_COUNT;
                default -> false;
            };
            if (!ok) {
                return Optional.of("observance RRULE part " + part.getKey() + "=" + ICalValues.shorten(value)
                        + " is not supported");
            }
        }
        return Optional.empty();
    }

    /** Whether {@code value} is one number equal to the two digits of the DTSTART at {@code offset}. */
    private static boolean sameNumber(String value, String start, int offset) {
        if (!value.matches("\\d{1,2}") || start.length() < offset + 2 || start.charAt(8) != 'T') {
            return false;
        }
        String digits = start.substring(offset, offset + 2);
        return digits.chars().allMatch(Character::isDigit) && Integer.parseInt(digits) == Integer.parseInt(value);
    }

    private static Optional<ZoneRules> rulesOf(RawComponent vtimezone) {
        String ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Inkboard//EN\r\n" + vtimezone.toIcs()
                + "END:VCALENDAR\r\n";
        try {
            Calendar calendar = new CalendarBuilder().build(new StringReader(ics));
            for (var component : calendar.getComponents()) {
                if (component instanceof VTimeZone tz) {
                    return Optional.of(new ZoneRulesBuilder().vTimeZone(tz).build());
                }
            }
        } catch (Exception e) {
            // a broken VTIMEZONE ends up as an unknown zone (floating, with a problem entry)
            return Optional.empty();
        }
        return Optional.empty();
    }
}
